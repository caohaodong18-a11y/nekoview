package io.nekoview.player.core.cloud

import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.store.ThunderStreamMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Serializable
data class ThunderSession(
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenType: String = "Bearer",
    val clientId: String = ThunderDriveProvider.DEFAULT_WEB_CLIENT_ID,
    val clientSecret: String = "",
    val deviceId: String = "",
    val captchaToken: String = "",
    val userId: String = "",
    val expiresAtMs: Long = 0L,
    val clientVersion: String = ThunderDriveProvider.DEFAULT_WEB_CLIENT_VERSION,
    val packageName: String = ThunderDriveProvider.DEFAULT_WEB_PACKAGE_NAME,
    val userAgent: String = "",
    val downloadUserAgent: String = "",
) {
    val isUsable: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()

    val authorizationHeader: String
        get() = "${tokenType.ifBlank { "Bearer" }} $accessToken"

    val effectiveUserAgent: String
        get() = userAgent.ifBlank { ThunderDriveProvider.WEB_USER_AGENT }

    val effectiveDownloadUserAgent: String
        get() = downloadUserAgent.ifBlank { effectiveUserAgent }
}

data class ThunderApiError(
    val errorCode: Int,
    val error: String,
    val description: String,
    val httpCode: Int = 0,
) : IOException(
    buildString {
        append(description.ifBlank { error.ifBlank { "迅雷接口错误" } })
        if (errorCode != 0) append(" ($errorCode)")
        else if (httpCode != 0) append(" (HTTP $httpCode)")
    },
)

/**
 * Xunlei (Thunder) Cloud Drive adapter using user's own session extracted from
 * official WebView login on pan.xunlei.com (or manually pasted credentials/refresh_token).
 *
 * - Lists directories via https://api-pan.xunlei.com/drive/v1/files
 * - Resolves original web_content_link (falling back to medias[].link.url when empty)
 * - Auto-refreshes expired OAuth access tokens via Single-Flight mutex
 * - Attempts silent captcha_token renewal on error_code=9, surfacing a clear prompt if human verification is required
 */
class ThunderDriveProvider(
    private val sessionJsonProvider: () -> String,
    private val sessionJsonUpdater: (String) -> Unit,
    private val httpClient: OkHttpClient = SharedHttp.apiClient,
    private val cache: CloudCache? = null,
    private val streamModeProvider: () -> ThunderStreamMode = { ThunderStreamMode.ORIGINAL_FILE },
) : CloudProvider {

    override val providerId: String = "thunder"
    override val displayName: String = "迅雷云盘"
    override val isAuthenticated: Boolean
        get() = currentSession()?.isUsable == true

    private val requestMutex = Mutex()
    private val authMutex = Mutex()
    private val pageTokenMutex = Mutex()
    private var lastRequestAtMs = 0L

    // Maps "folderId:page" -> next_page_token for sequential page browsing through CloudProvider.
    private val pageTokenCache = ConcurrentHashMap<String, String>()

    fun currentSession(): ThunderSession? {
        val raw = sessionJsonProvider()
        if (raw.isBlank()) return null
        return runCatching { JSON.decodeFromString<ThunderSession>(raw) }.getOrNull()
    }

    fun saveSession(session: ThunderSession) {
        val normalized = session.copy(
            deviceId = normalizeDeviceId(session.deviceId).ifBlank { generateDeviceId() },
            clientId = session.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID },
            tokenType = session.tokenType.ifBlank { "Bearer" },
            clientVersion = session.clientVersion.ifBlank { DEFAULT_WEB_CLIENT_VERSION },
        )
        sessionJsonUpdater(JSON.encodeToString(normalized))
    }

    override suspend fun listDirectory(
        folderId: String,
        page: Int,
        pageSize: Int,
    ): Result<List<CloudFileEntry>> = withContext(Dispatchers.IO) {
        try {
            val normalizedParent = if (folderId == "0") "" else folderId
            val displayParent = if (normalizedParent.isEmpty()) "0" else normalizedParent
            if (page == 1) {
                cache?.getDirectory(providerId, displayParent, page)?.let { cached ->
                    return@withContext Result.success(cached)
                }
            }
            val limit = pageSize.coerceIn(1, 100)
            val pageToken = if (page <= 1) {
                pageTokenMutex.withLock {
                    pageTokenCache.keys.removeAll { it.startsWith("$normalizedParent:") }
                }
                ""
            } else {
                pageTokenMutex.withLock { pageTokenCache["$normalizedParent:$page"].orEmpty() }
            }

            if (page > 1 && pageToken.isBlank()) {
                return@withContext Result.success(emptyList())
            }

            val (entries, nextToken) = fetchFilesPage(
                parentId = normalizedParent,
                pageToken = pageToken,
                limit = limit,
                displayParentId = displayParent,
                throttled = false,
            )

            if (nextToken.isNotBlank()) {
                pageTokenMutex.withLock {
                    pageTokenCache["$normalizedParent:${page + 1}"] = nextToken
                }
            }
            if (page == 1) {
                cache?.putDirectory(providerId, displayParent, entries, page)
            }

            Result.success(entries)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun resolvePlaybackStream(fileId: String): Result<PlaybackStream> {
        val preferVod = streamModeProvider() == ThunderStreamMode.VOD_HIGH_SPEED
        val cacheKeyId = if (preferVod) "$fileId#vod" else fileId
        val resolver: suspend () -> Result<PlaybackStream> = {
            withContext(Dispatchers.IO) {
                try {
                    val session = requireValidSession()
                    val url = "$FILE_API_URL/$fileId"
                    val body = executeAuthorizedRequest(url = url, method = "GET", throttled = false)
                    val includeWebReferer = session.packageName != ThunderAccountAuth.ANDROID_PACKAGE_NAME
                    Result.success(
                        parsePlaybackStream(
                            body = body,
                            userAgent = session.effectiveDownloadUserAgent,
                            includeWebReferer = includeWebReferer,
                            preferVodStream = preferVod,
                        ),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    Result.failure(t)
                }
            }
        }
        return cache?.getOrResolveStream(providerId, cacheKeyId, forceRefresh = false, resolver = resolver) ?: resolver()
    }

    /**
     * Rate-limited recursive scan for media library scraping (follows real next_page_token).
     */
    suspend fun scanVideosRecursively(
        rootFolderId: String = "0",
        maxDepth: Int = 3,
        maxFiles: Int = 250,
        onProgress: (scannedFolders: Int, foundVideos: Int) -> Unit = { _, _ -> },
    ): Result<List<CloudFileEntry>> = withContext(Dispatchers.IO) {
        try {
            val queue = ArrayDeque<Pair<String, Int>>()
            queue.add(rootFolderId to 0)
            val visited = mutableSetOf<String>()
            val results = mutableListOf<CloudFileEntry>()
            var foldersScanned = 0

            while (queue.isNotEmpty() && results.size < maxFiles) {
                val (folderId, depth) = queue.removeFirst()
                if (!visited.add(folderId)) continue
                foldersScanned++

                val normalizedParent = if (folderId == "0") "" else folderId
                var pageToken = ""
                var pageGuard = 0
                do {
                    pageGuard++
                    val (entries, nextToken) = fetchFilesPage(
                        parentId = normalizedParent,
                        pageToken = pageToken,
                        limit = 100,
                        displayParentId = if (normalizedParent.isEmpty()) "0" else normalizedParent,
                    )
                    for (entry in entries) {
                        if (entry.isDirectory) {
                            if (depth < maxDepth) {
                                queue.add(entry.id to depth + 1)
                            }
                        } else if (FilenameParser.isVideoFile(entry.name)) {
                            results.add(entry)
                            if (results.size >= maxFiles) break
                        }
                    }
                    pageToken = nextToken
                } while (pageToken.isNotBlank() && results.size < maxFiles && pageGuard < 20)

                onProgress(foldersScanned, results.size)
            }
            Result.success(results)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override fun logout() {
        sessionJsonUpdater("")
        pageTokenCache.clear()
        cache?.clearProvider(providerId)
    }

    private suspend fun fetchFilesPage(
        parentId: String,
        pageToken: String,
        limit: Int,
        displayParentId: String,
        throttled: Boolean = true,
    ): Pair<List<CloudFileEntry>, String> {
        val url = FILE_API_URL.toHttpUrl().newBuilder()
            .addQueryParameter("parent_id", parentId)
            .addQueryParameter("page_token", pageToken)
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("with_audit", "true")
            .addQueryParameter("thumbnail_size", "SIZE_MEDIUM")
            .addQueryParameter("filters", LIST_FILTERS_JSON)
            .build()
            .toString()

        val body = executeAuthorizedRequest(url = url, method = "GET", throttled = throttled)
        return parseFileListResponse(body = body, displayParentId = displayParentId)
    }

    private suspend fun executeAuthorizedRequest(
        url: String,
        method: String,
        jsonBody: String? = null,
        throttled: Boolean = true,
    ): String {
        var session = requireValidSession()
        if (session.captchaToken.isBlank()) {
            // Best-effort silent bootstrap matching live xluser-ssl /v1/shield/captcha/init behavior.
            runCatching {
                session = refreshCaptchaTokenSingleFlight(session, buildCaptchaAction(method, url))
            }
        }
        var refreshedToken = false
        var refreshedCaptcha = false

        repeat(4) {
            val req = buildApiRequest(url, method, jsonBody, session)
            val (httpCode, body) = executeRequest(req, throttled = throttled)
            val apiError = parseApiError(body, httpCode)
            if (apiError == null && httpCode in 200..299) {
                return body
            }

            val code = apiError?.errorCode ?: 0
            when {
                (httpCode == 401 || code in TOKEN_EXPIRED_CODES) && !refreshedToken -> {
                    refreshedToken = true
                    session = refreshAccessTokenSingleFlight(session)
                }
                code == CAPTCHA_EXPIRED_CODE && !refreshedCaptcha -> {
                    refreshedCaptcha = true
                    val action = buildCaptchaAction(method, url)
                    session = refreshCaptchaTokenSingleFlight(session, action)
                }
                httpCode == 429 || httpCode >= 500 -> {
                    delay(600L)
                }
                else -> {
                    throw apiError ?: IOException("迅雷请求失败 (HTTP $httpCode)")
                }
            }
        }
        throw IOException("迅雷请求重试后仍失败，请检查登录状态")
    }

    private suspend fun requireValidSession(): ThunderSession {
        val session = currentSession()
            ?: throw IllegalStateException("请先登录迅雷云盘")
        if (!session.isUsable) {
            throw IllegalStateException("请先登录迅雷云盘")
        }
        val needsRefresh = session.accessToken.isBlank() ||
            (session.expiresAtMs > 0L && System.currentTimeMillis() >= session.expiresAtMs - TOKEN_REFRESH_SKEW_MS)
        return if (needsRefresh) {
            refreshAccessTokenSingleFlight(session)
        } else {
            session
        }
    }

    private suspend fun refreshAccessTokenSingleFlight(stale: ThunderSession): ThunderSession =
        authMutex.withLock {
            val latest = currentSession()
            if (latest != null &&
                latest.accessToken.isNotBlank() &&
                latest.accessToken != stale.accessToken &&
                (latest.expiresAtMs == 0L || System.currentTimeMillis() < latest.expiresAtMs - TOKEN_REFRESH_SKEW_MS)
            ) {
                return@withLock latest
            }

            val refreshToken = (latest?.refreshToken?.takeIf { it.isNotBlank() } ?: stale.refreshToken)
            if (refreshToken.isBlank()) {
                throw IOException("迅雷登录态已失效，请重新登录")
            }

            val active = latest ?: stale
            val payload = buildJsonObject {
                put("grant_type", "refresh_token")
                put("refresh_token", refreshToken)
                put("client_id", active.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID })
                if (active.clientSecret.isNotBlank()) {
                    put("client_secret", active.clientSecret)
                }
            }.toString()

            val req = Request.Builder()
                .url("$XLUSER_API_URL/auth/token")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", active.effectiveUserAgent)
                .header("Accept", "application/json;charset=UTF-8")
                .header("x-device-id", active.deviceId)
                .header("x-client-id", active.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID })
                .header("x-client-version", active.clientVersion.ifBlank { DEFAULT_WEB_CLIENT_VERSION })
                .build()

            val (httpCode, body) = executeThrottled(req)
            val err = parseApiError(body, httpCode)
            if (err != null || httpCode !in 200..299) {
                throw IOException(err?.message ?: "迅雷 Token 刷新失败 (HTTP $httpCode)，请重新登录")
            }

            val updated = parseTokenRefreshResponse(body, active)
            saveSession(updated)
            updated
        }

    private suspend fun refreshCaptchaTokenSingleFlight(
        stale: ThunderSession,
        action: String,
    ): ThunderSession = authMutex.withLock {
        val latest = currentSession() ?: stale
        if (latest.captchaToken.isNotBlank() && latest.captchaToken != stale.captchaToken) {
            return@withLock latest
        }

        if (latest.packageName == ThunderAccountAuth.ANDROID_PACKAGE_NAME ||
            latest.clientId == ThunderAccountAuth.ANDROID_CLIENT_ID
        ) {
            val freshCaptcha = ThunderAccountAuth.requestAndroidCaptchaToken(
                action = action,
                deviceId = latest.deviceId,
                existingCaptcha = latest.captchaToken,
                userId = latest.userId,
            ).getOrThrow()
            val updated = latest.copy(captchaToken = freshCaptcha)
            saveSession(updated)
            return@withLock updated
        }

        val payload = buildJsonObject {
            put("action", action)
            put("captcha_token", latest.captchaToken)
            put("client_id", latest.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID })
            put("device_id", latest.deviceId)
            put("meta", buildJsonObject {
                put("client_version", latest.clientVersion.ifBlank { DEFAULT_WEB_CLIENT_VERSION })
                put("package_name", DEFAULT_WEB_PACKAGE_NAME)
                if (latest.userId.isNotBlank()) put("user_id", latest.userId)
            })
        }.toString()

        val req = Request.Builder()
            .url("$XLUSER_API_URL/shield/captcha/init")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json;charset=UTF-8")
            .header("Origin", THUNDER_WEB_ORIGIN)
            .header("Referer", THUNDER_WEB_URL)
            .header("x-device-id", latest.deviceId)
            .header("x-client-id", latest.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID })
            .build()

        val (httpCode, body) = executeThrottled(req)
        if (httpCode !in 200..299) {
            throw IOException("迅雷安全校验已过期，请点击右上角「重登」重新完成验证")
        }

        val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw IOException("迅雷安全校验响应异常，请重新登录")
        val verifyUrl = root["url"]?.jsonPrimitive?.contentOrNull
        if (!verifyUrl.isNullOrBlank()) {
            throw IOException("迅雷触发安全验证，请点击右上角「重登」在网页内完成验证")
        }
        val nextCaptcha = root["captcha_token"]?.jsonPrimitive?.contentOrNull
        if (nextCaptcha.isNullOrBlank()) {
            throw IOException("未能续签迅雷校验凭证，请点击右上角「重登」")
        }
        val updated = latest.copy(captchaToken = nextCaptcha)
        saveSession(updated)
        updated
    }

    private fun buildApiRequest(
        url: String,
        method: String,
        jsonBody: String?,
        session: ThunderSession,
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", session.authorizationHeader)
            .header("User-Agent", session.effectiveUserAgent)
            .header("Accept", "application/json;charset=UTF-8")
            .header("x-device-id", session.deviceId)
            .header("x-client-id", session.clientId.ifBlank { DEFAULT_WEB_CLIENT_ID })
            .header("x-client-version", session.clientVersion.ifBlank { DEFAULT_WEB_CLIENT_VERSION })
        if (session.packageName != ThunderAccountAuth.ANDROID_PACKAGE_NAME) {
            builder.header("Origin", THUNDER_WEB_ORIGIN)
            builder.header("Referer", THUNDER_WEB_URL)
        }
        if (session.captchaToken.isNotBlank()) {
            builder.header("x-captcha-token", session.captchaToken)
        }
        return when (method.uppercase()) {
            "POST" -> builder.post((jsonBody ?: "{}").toRequestBody(JSON_MEDIA_TYPE)).build()
            else -> builder.get().build()
        }
    }

    private suspend fun executeRequest(request: Request, throttled: Boolean = true): Pair<Int, String> {
        if (throttled) {
            requestMutex.withLock {
                val now = System.currentTimeMillis()
                val gap = now - lastRequestAtMs
                if (gap < MIN_REQUEST_INTERVAL_MS) {
                    delay(MIN_REQUEST_INTERVAL_MS - gap)
                }
                lastRequestAtMs = System.currentTimeMillis()
            }
        }
        httpClient.newCall(request).execute().use { resp ->
            return resp.code to resp.body?.string().orEmpty()
        }
    }

    private suspend fun executeThrottled(request: Request): Pair<Int, String> =
        executeRequest(request, throttled = true)

    companion object {
        const val THUNDER_WEB_ORIGIN = "https://pan.xunlei.com"
        const val THUNDER_WEB_URL = "https://pan.xunlei.com/"
        const val API_URL = "https://api-pan.xunlei.com/drive/v1"
        const val FILE_API_URL = "$API_URL/files"
        const val XLUSER_API_BASE_URL = "https://xluser-ssl.xunlei.com"
        const val XLUSER_API_URL = "$XLUSER_API_BASE_URL/v1"

        const val DEFAULT_WEB_CLIENT_ID = "Xqp0kJBXWhwaTpB6"
        const val DEFAULT_WEB_CLIENT_VERSION = "1.0.0"
        const val DEFAULT_WEB_PACKAGE_NAME = "pan.xunlei.com"
        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private const val FOLDER_KIND = "drive#folder"
        private const val CAPTCHA_EXPIRED_CODE = 9
        private const val MIN_REQUEST_INTERVAL_MS = 180L
        private const val TOKEN_REFRESH_SKEW_MS = 60_000L
        private const val DEFAULT_STREAM_TTL_MS = 25L * 60L * 1000L
        private const val LIST_FILTERS_JSON = """{"phase":{"eq":"PHASE_TYPE_COMPLETE"},"trashed":{"eq":false}}"""

        private val TOKEN_EXPIRED_CODES = setOf(4121, 4122, 10, 16)
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HEX_REGEX = Regex("^[0-9a-fA-F]{32,}")
        private val EXPIRE_QUERY_REGEX = Regex("""[?&]e=(\d{10,})""")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * JavaScript snippet injected into the pan.xunlei.com WebView to harvest
         * credentials_*, deviceid, and captcha_* from localStorage without manual copy-paste.
         */
        const val WEB_EXTRACT_LOCAL_STORAGE_JS = """
            (function() {
              try {
                var credKey = null;
                var credVal = null;
                var keys = Object.keys(localStorage);
                for (var i = 0; i < keys.length; i++) {
                  var k = keys[i];
                  if (k.indexOf('credentials_') === 0 && localStorage.getItem(k)) {
                    credKey = k;
                    credVal = localStorage.getItem(k);
                    break;
                  }
                }
                if (!credVal) return '';
                var clientId = credKey.substring('credentials_'.length);
                var captchaVal = localStorage.getItem('captcha_' + clientId) || '';
                var deviceId = localStorage.getItem('deviceid') || '';
                return JSON.stringify({
                  client_id: clientId,
                  device_id: deviceId,
                  credentials: credVal,
                  captcha: captchaVal
                });
              } catch (e) {
                return '';
              }
            })();
        """

        fun normalizeDeviceId(raw: String): String {
            val cleaned = raw.trim().removePrefix("wdi10.").removePrefix("WDI10.").trim()
            if (cleaned.isEmpty()) return ""
            val beforeDot = cleaned.substringBefore('.')
            val hexMatch = HEX_REGEX.find(beforeDot)
            return when {
                hexMatch != null -> hexMatch.value.take(32).lowercase()
                else -> beforeDot.take(64)
            }
        }

        fun generateDeviceId(): String {
            val bytes = MessageDigest.getInstance("MD5")
                .digest("nekoview-thunder-${UUID.randomUUID()}".toByteArray())
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun buildCaptchaAction(method: String, url: String): String {
            val path = runCatching { url.toHttpUrl().encodedPath }.getOrElse {
                url.substringAfter("://").substringAfter('/').substringBefore('?')
                    .let { if (it.startsWith('/')) it else "/$it" }
            }
            return "${method.uppercase()}:$path"
        }

        /**
         * Accepts:
         * 1) WebView bundle JSON ({ client_id, device_id, credentials, captcha })
         * 2) Direct credentials JSON ({ access_token, refresh_token, token_type, expires_in, sub })
         * 3) Bare refresh_token string
         */
        fun parseLoginPayload(raw: String, nowMs: Long = System.currentTimeMillis()): Result<ThunderSession> =
            runCatching {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    throw IllegalArgumentException("凭证不能为空")
                }

                // Bare refresh_token fallback
                if (!trimmed.startsWith("{")) {
                    if (trimmed.length < 12 || trimmed.contains(' ')) {
                        throw IllegalArgumentException("未识别的迅雷凭证格式，请粘贴完整 JSON 或 refresh_token")
                    }
                    return@runCatching ThunderSession(
                        accessToken = "",
                        refreshToken = trimmed,
                        clientId = DEFAULT_WEB_CLIENT_ID,
                        deviceId = generateDeviceId(),
                    )
                }

                val root = JSON.parseToJsonElement(trimmed).jsonObject
                val credentialsObj: JsonObject = when (val credElem = root["credentials"]) {
                    is JsonObject -> credElem
                    null -> root
                    else -> {
                        val inner = credElem.jsonPrimitive.contentOrNull
                            ?: throw IllegalArgumentException("credentials 字段为空")
                        JSON.parseToJsonElement(inner).jsonObject
                    }
                }

                val captchaToken = when (val capElem = root["captcha"]) {
                    is JsonObject -> capElem["token"]?.jsonPrimitive?.contentOrNull
                        ?: capElem["captcha_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    null -> root["captcha_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    else -> {
                        val capStr = capElem.jsonPrimitive.contentOrNull.orEmpty()
                        if (capStr.startsWith("{")) {
                            runCatching {
                                val obj = JSON.parseToJsonElement(capStr).jsonObject
                                obj["token"]?.jsonPrimitive?.contentOrNull
                                    ?: obj["captcha_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            }.getOrDefault("")
                        } else {
                            capStr
                        }
                    }
                }

                val accessToken = credentialsObj["access_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val refreshToken = credentialsObj["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (accessToken.isBlank() && refreshToken.isBlank()) {
                    throw IllegalArgumentException("凭证中缺少 access_token 和 refresh_token")
                }

                val expiresInSec = credentialsObj["expires_in"]?.jsonPrimitive?.longOrNull
                    ?: credentialsObj["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                    ?: 0L
                val deviceId = normalizeDeviceId(
                    root["device_id"]?.jsonPrimitive?.contentOrNull
                        ?: credentialsObj["device_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                ).ifBlank { generateDeviceId() }

                ThunderSession(
                    accessToken = accessToken,
                    refreshToken = refreshToken,
                    tokenType = credentialsObj["token_type"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Bearer" } ?: "Bearer",
                    clientId = root["client_id"]?.jsonPrimitive?.contentOrNull?.ifBlank { DEFAULT_WEB_CLIENT_ID }
                        ?: DEFAULT_WEB_CLIENT_ID,
                    deviceId = deviceId,
                    captchaToken = captchaToken,
                    userId = credentialsObj["sub"]?.jsonPrimitive?.contentOrNull
                        ?: credentialsObj["user_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    expiresAtMs = if (expiresInSec > 0L) nowMs + expiresInSec * 1000L else 0L,
                )
            }

        fun parseTokenRefreshResponse(
            body: String,
            previous: ThunderSession,
            nowMs: Long = System.currentTimeMillis(),
        ): ThunderSession {
            val root = JSON.parseToJsonElement(body).jsonObject
            val newAccess = root["access_token"]?.jsonPrimitive?.contentOrNull
                ?: throw IOException("刷新响应缺少 access_token")
            val newRefresh = root["refresh_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: previous.refreshToken
            val tokenType = root["token_type"]?.jsonPrimitive?.contentOrNull?.ifBlank { "Bearer" }
                ?: previous.tokenType.ifBlank { "Bearer" }
            val expiresIn = root["expires_in"]?.jsonPrimitive?.longOrNull
                ?: root["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                ?: 0L
            val userId = root["sub"]?.jsonPrimitive?.contentOrNull
                ?: root["user_id"]?.jsonPrimitive?.contentOrNull
                ?: previous.userId

            return previous.copy(
                accessToken = newAccess,
                refreshToken = newRefresh,
                tokenType = tokenType,
                userId = userId,
                expiresAtMs = if (expiresIn > 0L) nowMs + expiresIn * 1000L else 0L,
            )
        }

        fun parseApiError(body: String, httpCode: Int): ThunderApiError? {
            if (body.isBlank()) {
                return if (httpCode in 200..299) null else ThunderApiError(0, "", "", httpCode)
            }
            val root = runCatching { JSON.parseToJsonElement(body).jsonObject }.getOrNull()
                ?: return if (httpCode in 200..299) null else ThunderApiError(0, "", "", httpCode)

            val code = root["error_code"]?.jsonPrimitive?.intOrNull ?: 0
            val err = root["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = root["error_description"]?.jsonPrimitive?.contentOrNull.orEmpty()

            val isErr = code != 0 || (err.isNotEmpty() && !err.equals("success", ignoreCase = true)) || desc.isNotEmpty()
            return when {
                isErr -> ThunderApiError(code, err, desc, httpCode)
                httpCode in 200..299 -> null
                else -> ThunderApiError(0, "", "", httpCode)
            }
        }

        fun parseFileListResponse(
            body: String,
            displayParentId: String = "0",
        ): Pair<List<CloudFileEntry>, String> {
            val root = JSON.parseToJsonElement(body) as? JsonObject
                ?: return emptyList<CloudFileEntry>() to ""
            val nextPageToken = (root["next_page_token"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val files = (root["files"] as? JsonArray) ?: return emptyList<CloudFileEntry>() to nextPageToken

            val entries = files.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: "未命名"
                val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val sizePrim = obj["size"] as? JsonPrimitive
                val size = sizePrim?.contentOrNull?.toLongOrNull()
                    ?: sizePrim?.longOrNull
                    ?: 0L
                val modifiedMs = parseIsoTimeMs(
                    (obj["modified_time"] as? JsonPrimitive)?.contentOrNull
                        ?: (obj["created_time"] as? JsonPrimitive)?.contentOrNull,
                )
                CloudFileEntry(
                    id = id,
                    name = name,
                    isDirectory = kind == FOLDER_KIND,
                    sizeBytes = size,
                    updatedAtMs = modifiedMs,
                    thumbnailUrl = (obj["thumbnail_link"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                    parentId = displayParentId,
                )
            }.sortedWith(compareByDescending<CloudFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })

            return entries to nextPageToken
        }

        private data class MediaCandidate(
            val url: String,
            val expireMs: Long,
            val isOrigin: Boolean,
            val mediaName: String,
            val bitrate: Long,
        )

        fun parsePlaybackStream(
            body: String,
            userAgent: String,
            nowMs: Long = System.currentTimeMillis(),
            includeWebReferer: Boolean = true,
            preferVodStream: Boolean = false,
        ): PlaybackStream {
            val root = JSON.parseToJsonElement(body) as? JsonObject
                ?: throw IOException("迅雷返回了非 JSON 对象响应")
            val webLink = (root["web_content_link"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val sizePrim = root["size"] as? JsonPrimitive
            val fileSize = sizePrim?.contentOrNull?.toLongOrNull()
                ?: sizePrim?.longOrNull
                ?: -1L

            // Thunder frequently returns `"medias": null` or entries with `"link": null` (JsonNull)
            // for pending/non-transcoded streams; always safe-cast instead of throwing on JsonNull.
            val medias = (root["medias"] as? JsonArray).orEmpty()
            val mediaCandidates = mutableListOf<MediaCandidate>()
            for (elem in medias) {
                val m = elem as? JsonObject ?: continue
                val linkObj = m["link"] as? JsonObject ?: continue
                val linkUrl = (linkObj["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val expireMs = parseIsoTimeMs((linkObj["expire"] as? JsonPrimitive)?.contentOrNull)
                val isOrigin = (m["is_origin"] as? JsonPrimitive)?.booleanOrNull == true
                val mediaName = (m["media_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val videoObj = m["video"] as? JsonObject
                val bitrate = (videoObj?.get("bit_rate") as? JsonPrimitive)?.let { p ->
                    p.longOrNull ?: p.contentOrNull?.toLongOrNull()
                } ?: 0L
                mediaCandidates.add(MediaCandidate(linkUrl, expireMs, isOrigin, mediaName, bitrate))
            }

            // Rank VIP VOD candidates: true is_origin -> "原始"/"原画" label -> highest video bitrate.
            val rankedVod = mediaCandidates.sortedWith(
                compareByDescending<MediaCandidate> { it.isOrigin }
                    .thenByDescending { it.mediaName.contains("原始") || it.mediaName.contains("原画") }
                    .thenByDescending { it.bitrate },
            )

            val selectedUrl: String
            val mediaExpireMs: Long
            val fallbacks: List<String>
            val resolvedProviderId: String
            val resolvedKnownSize: Long

            if (preferVodStream && rankedVod.isNotEmpty()) {
                // High-speed VIP VOD CDN (same stream Xunlei official app plays; 4 conn -> ~10 MB/s, 0 HTTP 503).
                // Never mix web_content_link into fallbacks because VOD file byte length differs from raw file.
                val bestVod = rankedVod.first()
                selectedUrl = bestVod.url
                mediaExpireMs = bestVod.expireMs
                fallbacks = emptyList()
                resolvedProviderId = "thunder_vod"
                resolvedKnownSize = -1L
            } else {
                // Lossless original file path: web_content_link -> true is_origin media -> best available media.
                val orderedCandidates = linkedMapOf<String, Long>()
                if (!webLink.isNullOrBlank()) {
                    orderedCandidates[webLink] = 0L
                }
                for (c in mediaCandidates) {
                    if (c.isOrigin) orderedCandidates.putIfAbsent(c.url, c.expireMs)
                }
                if (orderedCandidates.isEmpty()) {
                    for (c in rankedVod) {
                        orderedCandidates.putIfAbsent(c.url, c.expireMs)
                    }
                }
                selectedUrl = orderedCandidates.keys.firstOrNull()
                    ?: throw IOException("迅雷未返回可播放的直链地址（可能还在审核或需要重新登录）")
                mediaExpireMs = orderedCandidates[selectedUrl] ?: 0L
                fallbacks = orderedCandidates.keys.drop(1)
                resolvedProviderId = "thunder"
                resolvedKnownSize = if (selectedUrl == webLink) fileSize else -1L
            }

            val queryExpireMs = EXPIRE_QUERY_REGEX.find(selectedUrl)
                ?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?.let { it * 1000L }
                ?: 0L
            val resolvedExpire = when {
                mediaExpireMs > nowMs -> mediaExpireMs
                queryExpireMs > nowMs -> queryExpireMs
                else -> nowMs + DEFAULT_STREAM_TTL_MS
            }

            val headers = if (includeWebReferer) {
                mapOf("Referer" to THUNDER_WEB_URL)
            } else {
                emptyMap()
            }

            return PlaybackStream(
                url = selectedUrl,
                headers = headers,
                userAgent = userAgent,
                expiresAtMs = resolvedExpire,
                fallbackUrls = fallbacks,
                providerId = resolvedProviderId,
                knownSizeBytes = resolvedKnownSize,
            )
        }

        private fun parseIsoTimeMs(raw: String?): Long {
            if (raw.isNullOrBlank()) return 0L
            return runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
        }
    }
}
