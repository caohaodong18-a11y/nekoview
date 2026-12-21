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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Quark Cloud Drive direct adapter following the user-self-login pattern (like AfuseKt):
 * - Uses user's own session cookies harvested from in-app WebView login.
 * - Merges Set-Cookie updates automatically to keep the session fresh.
 * - Rate-limits API requests and backs off on HTTP 429/5xx to reduce account risk control.
 * - Resolves original-quality download URLs bound with required Referer/UA/Cookie headers.
 */
class QuarkDriveProvider(
    private val cookieProvider: () -> String,
    private val cookieUpdater: (String) -> Unit,
    private val client: OkHttpClient = SharedHttp.apiClient,
    private val cache: CloudCache? = null,
) : CloudProvider {

    override val providerId: String = "quark"
    override val displayName: String = "夸克网盘"
    override val isAuthenticated: Boolean
        get() = cookieProvider().isNotBlank()

    private val json = Json { ignoreUnknownKeys = true }
    private val requestMutex = Mutex()
    private var lastRequestAtMs = 0L

    override suspend fun listDirectory(
        folderId: String,
        page: Int,
        pageSize: Int,
    ): Result<List<CloudFileEntry>> = listDirectoryInternal(folderId, page, pageSize, throttled = false)

    private suspend fun listDirectoryInternal(
        folderId: String,
        page: Int,
        pageSize: Int,
        throttled: Boolean,
    ): Result<List<CloudFileEntry>> = withContext(Dispatchers.IO) {
        val cookie = cookieProvider()
        if (cookie.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请先登录夸克网盘"))
        }
        cache?.getDirectory(providerId, folderId, page)?.let { cached ->
            return@withContext Result.success(cached)
        }

        val url = "$API_BASE/file/sort?pr=ucpro&fr=pc&pdir_fid=$folderId&_page=$page&_size=$pageSize&_fetch_total=1&_sort=file_type:asc,file_name:asc"
        val request = Request.Builder()
            .url(url)
            .get()
            .applyQuarkHeaders(cookie)
            .build()

        executeWithBackoff(request, throttled = throttled).mapCatching { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
            if (code != 0) {
                val message = root["message"]?.jsonPrimitive?.contentOrNull ?: "夸克接口返回错误码 $code"
                throw IOException(message)
            }
            val dataObj = root["data"] as? JsonObject
            val list: JsonArray = (dataObj?.get("list") as? JsonArray) ?: JsonArray(emptyList())
            list.mapNotNull { elem ->
                val obj: JsonObject = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["fid"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val name = obj["file_name"]?.jsonPrimitive?.contentOrNull ?: "未命名"
                val isDir = obj["dir"]?.jsonPrimitive?.booleanOrNull == true ||
                    obj["file_type"]?.jsonPrimitive?.intOrNull == 0
                CloudFileEntry(
                    id = id,
                    name = name,
                    isDirectory = isDir,
                    sizeBytes = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                    updatedAtMs = obj["updated_at"]?.jsonPrimitive?.longOrNull ?: 0L,
                    thumbnailUrl = obj["big_thumbnail"]?.jsonPrimitive?.contentOrNull
                        ?: obj["thumbnail"]?.jsonPrimitive?.contentOrNull,
                    parentId = folderId,
                )
            }.also { entries ->
                cache?.putDirectory(providerId, folderId, entries, page)
            }
        }
    }

    override suspend fun resolvePlaybackStream(fileId: String): Result<PlaybackStream> {
        val resolver: suspend () -> Result<PlaybackStream> = {
            withContext(Dispatchers.IO) {
                val cookie = cookieProvider()
                if (cookie.isBlank()) {
                    return@withContext Result.failure(IllegalStateException("请先登录夸克网盘"))
                }

                val payload = buildJsonObject {
                    putJsonArray("fids") { add(fileId) }
                }.toString()
                val request = Request.Builder()
                    .url("$API_BASE/file/download?pr=ucpro&fr=pc")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .applyQuarkHeaders(cookie)
                    .build()

                executeWithBackoff(request, throttled = false).mapCatching { body ->
                    val root = json.parseToJsonElement(body).jsonObject
                    val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
                    if (code != 0) {
                        val message = root["message"]?.jsonPrimitive?.contentOrNull ?: "获取直链失败 ($code)"
                        throw IOException(message)
                    }
                    val item = (root["data"] as? JsonArray)?.firstOrNull() as? JsonObject
                        ?: throw IOException("未返回可播放的直链地址")
                    val downloadUrl = item["download_url"]?.jsonPrimitive?.contentOrNull
                        ?: throw IOException("直链字段为空，请检查登录状态或会员权限")
                    val knownSize = item["size"]?.jsonPrimitive?.longOrNull ?: -1L

                    val freshCookie = cookieProvider().ifBlank { cookie }
                    PlaybackStream(
                        url = downloadUrl,
                        headers = mapOf(
                            "Referer" to QUARK_REFERER,
                            "Cookie" to freshCookie,
                        ),
                        userAgent = QUARK_USER_AGENT,
                        // Conservatively treat links as needing refresh after 25 minutes.
                        expiresAtMs = System.currentTimeMillis() + 25L * 60L * 1000L,
                        providerId = providerId,
                        knownSizeBytes = knownSize,
                    )
                }
            }
        }
        return cache?.getOrResolveStream(providerId, fileId, forceRefresh = false, resolver = resolver) ?: resolver()
    }

    override fun logout() {
        cookieUpdater("")
        cache?.clearProvider(providerId)
    }

    /**
     * Rate-limited recursive scan for media library scraping (guards against HTTP 429).
     */
    suspend fun scanVideosRecursively(
        rootFolderId: String = "0",
        maxDepth: Int = 3,
        maxFiles: Int = 250,
        onProgress: (scannedFolders: Int, foundVideos: Int) -> Unit = { _, _ -> },
    ): Result<List<CloudFileEntry>> = runCatching {
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootFolderId to 0)
        val visited = mutableSetOf<String>()
        val results = mutableListOf<CloudFileEntry>()
        var foldersScanned = 0

        while (queue.isNotEmpty() && results.size < maxFiles) {
            val (folderId, depth) = queue.removeFirst()
            if (!visited.add(folderId)) continue
            foldersScanned++
            val entries = listDirectoryInternal(folderId = folderId, page = 1, pageSize = 100, throttled = true).getOrThrow()
            for (entry in entries) {
                if (entry.isDirectory) {
                    if (depth < maxDepth) {
                        queue.add(entry.id to depth + 1)
                    }
                } else if (io.nekoview.player.core.media.FilenameParser.isVideoFile(entry.name)) {
                    results.add(entry)
                    if (results.size >= maxFiles) break
                }
            }
            onProgress(foldersScanned, results.size)
        }
        results
    }

    private suspend fun executeWithBackoff(request: Request, throttled: Boolean = true): Result<String> {
        var lastError: Throwable? = null
        val backoffs = longArrayOf(0L, 600L, 1400L)
        for (waitMs in backoffs) {
            if (waitMs > 0L) delay(waitMs)
            if (throttled) throttle()
            try {
                client.newCall(request).execute().use { response ->
                    mergeSetCookies(response.headers("Set-Cookie"))
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        return Result.success(body)
                    }
                    if (response.code == 401 || response.code == 403) {
                        return Result.failure(IOException("夸克登录态已失效 (${response.code})，请重新登录"))
                    }
                    val httpErr = IOException("网络请求失败 (HTTP ${response.code})")
                    lastError = httpErr
                    if (response.code != 429 && response.code < 500) {
                        return Result.failure(httpErr)
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }
        return Result.failure(lastError ?: IOException("夸克请求重试后仍失败"))
    }

    private suspend fun throttle() {
        requestMutex.withLock {
            val now = System.currentTimeMillis()
            val gap = now - lastRequestAtMs
            if (gap < MIN_REQUEST_INTERVAL_MS) {
                delay(MIN_REQUEST_INTERVAL_MS - gap)
            }
            lastRequestAtMs = System.currentTimeMillis()
        }
    }

    private fun mergeSetCookies(setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val merged = linkedMapOf<String, String>()
        cookieProvider().split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                merged[part.substring(0, idx).trim()] = part.substring(idx + 1).trim()
            }
        }
        for (header in setCookies) {
            val pair = header.substringBefore(';').trim()
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val key = pair.substring(0, idx).trim()
                val value = pair.substring(idx + 1).trim()
                if (value.isNotEmpty() && !value.equals("deleted", ignoreCase = true)) {
                    merged[key] = value
                }
            }
        }
        if (merged.isNotEmpty()) {
            cookieUpdater(merged.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
    }

    private fun Request.Builder.applyQuarkHeaders(cookie: String): Request.Builder = this
        .header("User-Agent", QUARK_USER_AGENT)
        .header("Referer", QUARK_REFERER)
        .header("Origin", "https://pan.quark.cn")
        .header("Accept", "application/json, text/plain, */*")
        .header("Cookie", cookie)

    companion object {
        const val API_BASE = "https://drive-pc.quark.cn/1/clouddrive"
        const val QUARK_WEB_URL = "https://pan.quark.cn/"
        const val QUARK_REFERER = "https://pan.quark.cn/"
        const val QUARK_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/2.5.20 Chrome/100.0.4896.160 Electron/18.3.5.4-b478491100 Safari/537.36 Channel/pckk_other_ch"
        private const val MIN_REQUEST_INTERVAL_MS = 100L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
