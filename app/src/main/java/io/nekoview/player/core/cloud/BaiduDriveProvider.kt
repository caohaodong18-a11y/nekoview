package io.nekoview.player.core.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Baidu Netdisk direct provider using user's own WebView login session cookie.
 * Supports directory browsing and direct download link resolution for libmpv.
 */
class BaiduDriveProvider(
    private val cookieProvider: () -> String,
    private val cookieUpdater: (String) -> Unit,
    private val client: OkHttpClient = SharedHttp.noRedirectClient,
    private val fastRedirectClient: OkHttpClient = SharedHttp.fastRedirectClient,
    private val cache: CloudCache? = null,
) : CloudProvider {

    override val providerId: String = "baidu"
    override val displayName: String = "百度网盘"
    override val isAuthenticated: Boolean
        get() = cookieProvider().isNotBlank()

    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var lastReqMs = 0L

    override suspend fun listDirectory(
        folderId: String,
        page: Int,
        pageSize: Int,
    ): Result<List<CloudFileEntry>> = withContext(Dispatchers.IO) {
        val cookie = cookieProvider()
        if (cookie.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请先登录百度网盘"))
        }
        val dirPath = if (folderId == "0" || folderId.isBlank()) "/" else folderId
        cache?.getDirectory(providerId, dirPath, page)?.let { cached ->
            return@withContext Result.success(cached)
        }
        val encoded = URLEncoder.encode(dirPath, "UTF-8")
        val url = "https://pan.baidu.com/api/list?order=name&desc=0&showempty=0&web=1&page=$page&num=$pageSize&dir=$encoded"

        val req = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", WEB_USER_AGENT)
            .header("Referer", "https://pan.baidu.com/disk/main")
            .header("Cookie", cookie)
            .build()

        executeRequest(req, throttled = false).mapCatching { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val errno = root["errno"]?.jsonPrimitive?.intOrNull ?: -1
            if (errno != 0) {
                throw IOException("百度网盘接口返回错误 ($errno)，请重新登录试试")
            }
            val list = (root["list"] as? JsonArray) ?: return@mapCatching emptyList()
            list.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val path = obj["path"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val name = obj["server_filename"]?.jsonPrimitive?.contentOrNull ?: path.substringAfterLast('/')
                val isDir = obj["isdir"]?.jsonPrimitive?.intOrNull == 1
                val thumbs = obj["thumbs"] as? JsonObject
                CloudFileEntry(
                    id = path,
                    name = name,
                    isDirectory = isDir,
                    sizeBytes = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                    updatedAtMs = (obj["server_mtime"]?.jsonPrimitive?.longOrNull ?: 0L) * 1000L,
                    thumbnailUrl = thumbs?.get("url3")?.jsonPrimitive?.contentOrNull
                        ?: thumbs?.get("url2")?.jsonPrimitive?.contentOrNull,
                    parentId = dirPath,
                )
            }.sortedWith(compareByDescending<CloudFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                .also { entries -> cache?.putDirectory(providerId, dirPath, entries, page) }
        }
    }

    override suspend fun resolvePlaybackStream(fileId: String): Result<PlaybackStream> {
        val resolver: suspend () -> Result<PlaybackStream> = {
            withContext(Dispatchers.IO) {
                val cookie = cookieProvider()
                if (cookie.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("请先登录百度网盘"))
                }
                val targetJson = buildJsonArray { add(fileId) }.toString()
                val encodedTarget = URLEncoder.encode(targetJson, "UTF-8")
                val url = "https://pan.baidu.com/api/filemetas?dlink=1&target=$encodedTarget"
                val req = Request.Builder()
                    .url(url)
                    .get()
                    .header("User-Agent", DOWNLOAD_USER_AGENT)
                    .header("Referer", "https://pan.baidu.com/disk/main")
                    .header("Cookie", cookie)
                    .build()

                executeRequest(req, throttled = false).mapCatching { body ->
                    val root = json.parseToJsonElement(body).jsonObject
                    val errno = root["errno"]?.jsonPrimitive?.intOrNull ?: -1
                    if (errno != 0) {
                        throw IOException("获取百度网盘直链失败 ($errno)")
                    }
                    val info = (root["info"] as? JsonArray)?.firstOrNull() as? JsonObject
                        ?: throw IOException("未找到该文件的直链信息")
                    val dlink = info["dlink"]?.jsonPrimitive?.contentOrNull
                        ?: throw IOException("百度网盘未返回 dlink（请确认账号状态）")
                    val sizeBytes = info["size"]?.jsonPrimitive?.longOrNull ?: -1L

                    // Follow one redirect hop with Baidu UA to capture the final signed CDN URL when possible.
                    val finalUrl = resolveRedirectOnce(dlink, cookie) ?: dlink
                    PlaybackStream(
                        url = finalUrl,
                        headers = mapOf(
                            "Referer" to "https://pan.baidu.com/",
                            "Cookie" to cookie,
                        ),
                        userAgent = DOWNLOAD_USER_AGENT,
                        expiresAtMs = System.currentTimeMillis() + 30L * 60L * 1000L,
                        fallbackUrls = if (finalUrl != dlink) listOf(dlink) else emptyList(),
                        providerId = providerId,
                        knownSizeBytes = sizeBytes,
                    )
                }
            }
        }
        return cache?.getOrResolveStream(providerId, fileId, forceRefresh = false, resolver = resolver) ?: resolver()
    }

    private fun resolveRedirectOnce(dlink: String, cookie: String): String? = runCatching {
        val req = Request.Builder()
            .url(dlink)
            .get()
            .header("Range", "bytes=0-0")
            .header("User-Agent", DOWNLOAD_USER_AGENT)
            .header("Referer", "https://pan.baidu.com/")
            .header("Cookie", cookie)
            .build()
        fastRedirectClient.newCall(req).execute().use { resp ->
            if (resp.isRedirect) resp.header("Location") else null
        }
    }.getOrNull()

    private suspend fun executeRequest(req: Request, throttled: Boolean = true): Result<String> {
        if (throttled) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                val gap = now - lastReqMs
                if (gap < 280L) delay(280L - gap)
                lastReqMs = System.currentTimeMillis()
            }
        }
        return runCatching {
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("百度网盘请求失败 (HTTP ${resp.code})")
                }
                body
            }
        }
    }

    override fun logout() {
        cookieUpdater("")
        cache?.clearProvider(providerId)
    }

    companion object {
        const val BAIDU_WEB_URL = "https://pan.baidu.com/"
        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        const val DOWNLOAD_USER_AGENT = "pan.baidu.com"
    }
}
