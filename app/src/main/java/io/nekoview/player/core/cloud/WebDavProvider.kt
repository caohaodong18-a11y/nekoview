package io.nekoview.player.core.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

data class WebDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
) {
    val isConfigured: Boolean
        get() = serverUrl.trim().startsWith("http://", ignoreCase = true) ||
            serverUrl.trim().startsWith("https://", ignoreCase = true)
}

/**
 * Universal WebDAV provider compatible with OpenList, AList, Synology NAS, Nextcloud, etc.
 * Uses pure regex/stream XML parsing so it is 100% unit-testable on the JVM without Android XmlPullParser stubs.
 */
class WebDavProvider(
    private val configProvider: () -> WebDavConfig,
    private val client: OkHttpClient = SharedHttp.apiClient,
    private val cache: CloudCache? = null,
) : CloudProvider {

    override val providerId: String = "webdav"
    override val displayName: String = "WebDAV / Alist"
    override val isAuthenticated: Boolean
        get() = configProvider().isConfigured

    override suspend fun listDirectory(
        folderId: String,
        page: Int,
        pageSize: Int,
    ): Result<List<CloudFileEntry>> = withContext(Dispatchers.IO) {
        val cfg = configProvider()
        if (!cfg.isConfigured) {
            return@withContext Result.failure(IllegalStateException("请先在设置中配置 WebDAV 服务器地址"))
        }

        val targetUrl = resolveFolderUrl(cfg.serverUrl, folderId)
        cache?.getDirectory(providerId, targetUrl, page)?.let { cached ->
            return@withContext Result.success(cached)
        }
        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML_MEDIA_TYPE))
            .header("Depth", "1")
            .header("Accept", "application/xml, text/xml, */*")

        if (cfg.username.isNotBlank()) {
            requestBuilder.header("Authorization", Credentials.basic(cfg.username, cfg.password))
        }

        runCatching {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful && response.code != 207) {
                    throw IOException("WebDAV 请求失败 (HTTP ${response.code})")
                }
                parseMultiStatusXml(
                    xml = body,
                    baseUrl = cfg.serverUrl,
                    currentFolderUrl = targetUrl,
                ).also { entries ->
                    cache?.putDirectory(providerId, targetUrl, entries, page)
                }
            }
        }
    }

    override suspend fun resolvePlaybackStream(fileId: String): Result<PlaybackStream> =
        withContext(Dispatchers.IO) {
            val cfg = configProvider()
            if (!cfg.isConfigured) {
                return@withContext Result.failure(IllegalStateException("WebDAV 未配置"))
            }
            val url = resolveFolderUrl(cfg.serverUrl, fileId)
            val headers = buildMap {
                if (cfg.username.isNotBlank()) {
                    put("Authorization", Credentials.basic(cfg.username, cfg.password))
                }
            }
            Result.success(
                PlaybackStream(
                    url = url,
                    headers = headers,
                    expiresAtMs = Long.MAX_VALUE,
                    providerId = providerId,
                ),
            )
        }

    override fun logout() {
        cache?.clearProvider(providerId)
    }

    companion object {
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8" ?>
<D:propfind xmlns:D="DAV:">
  <D:prop>
    <D:displayname/>
    <D:getcontentlength/>
    <D:resourcetype/>
    <D:getlastmodified/>
  </D:prop>
</D:propfind>"""

        private val RESPONSE_BLOCK = Regex("""(?is)<(?:\w+:)?response\b[^>]*>(.*?)</(?:\w+:)?response>""")
        private val HREF_TAG = Regex("""(?is)<(?:\w+:)?href\b[^>]*>(.*?)</(?:\w+:)?href>""")
        private val DISPLAYNAME_TAG = Regex("""(?is)<(?:\w+:)?displayname\b[^>]*>(.*?)</(?:\w+:)?displayname>""")
        private val CONTENT_LENGTH_TAG = Regex("""(?is)<(?:\w+:)?getcontentlength\b[^>]*>(.*?)</(?:\w+:)?getcontentlength>""")
        private val COLLECTION_TAG = Regex("""(?is)<(?:\w+:)?collection\b\s*/?>""")

        fun resolveFolderUrl(serverUrl: String, folderId: String): String {
            val cleanBase = serverUrl.trim().trimEnd('/')
            if (folderId == "0" || folderId.isBlank() || folderId == "/") {
                return "$cleanBase/"
            }
            if (folderId.startsWith("http://", ignoreCase = true) ||
                folderId.startsWith("https://", ignoreCase = true)
            ) {
                return folderId
            }
            val origin = runCatching {
                val uri = URI(cleanBase)
                val port = if (uri.port > 0) ":${uri.port}" else ""
                "${uri.scheme}://${uri.host}$port"
            }.getOrDefault(cleanBase)
            val normalizedPath = if (folderId.startsWith('/')) folderId else "/$folderId"
            return "$origin$normalizedPath"
        }

        /**
         * Pure XML parser for RFC 4918 WebDAV Multi-Status (207) responses.
         */
        fun parseMultiStatusXml(
            xml: String,
            baseUrl: String,
            currentFolderUrl: String,
        ): List<CloudFileEntry> {
            val currentPath = normalizePath(percentDecodePath(extractPath(currentFolderUrl)))
            return RESPONSE_BLOCK.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val rawHref = HREF_TAG.find(block)?.groupValues?.get(1)?.trim()?.let(::unescapeXml)
                    ?: return@mapNotNull null
                val decodedHrefPath = normalizePath(percentDecodePath(extractPath(rawHref)))
                // Skip the directory itself in Depth: 1 responses.
                if (decodedHrefPath == currentPath) return@mapNotNull null

                val isDir = COLLECTION_TAG.containsMatchIn(block) || rawHref.endsWith("/")
                val displayName = DISPLAYNAME_TAG.find(block)?.groupValues?.get(1)?.trim()
                    ?.let(::unescapeXml)
                    ?.takeIf { it.isNotBlank() }
                    ?: decodedHrefPath.trimEnd('/').substringAfterLast('/').ifBlank { rawHref }

                val sizeBytes = CONTENT_LENGTH_TAG.find(block)?.groupValues?.get(1)?.trim()?.toLongOrNull() ?: 0L
                val entryId = if (rawHref.startsWith("http://", ignoreCase = true) ||
                    rawHref.startsWith("https://", ignoreCase = true)
                ) {
                    rawHref
                } else {
                    resolveFolderUrl(baseUrl, rawHref)
                }

                CloudFileEntry(
                    id = entryId,
                    name = displayName,
                    isDirectory = isDir,
                    sizeBytes = sizeBytes,
                    parentId = currentFolderUrl,
                )
            }
                .sortedWith(compareByDescending<CloudFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
                .toList()
        }

        private val URL_PATH_FALLBACK = Regex("""^https?://[^/]+(/.*)$""", RegexOption.IGNORE_CASE)

        private fun extractPath(urlOrPath: String): String =
            runCatching { URI(urlOrPath).rawPath }.getOrNull()
                ?: URL_PATH_FALLBACK.find(urlOrPath)?.groupValues?.get(1)
                ?: urlOrPath

        /**
         * RFC 3986 percent-decoder for URL paths that preserves literal '+' characters
         * (unlike URLDecoder.decode which corrupts '+' into spaces).
         */
        private fun percentDecodePath(path: String): String {
            if (!path.contains('%')) return path
            val out = ByteArrayOutputStream(path.length)
            var i = 0
            while (i < path.length) {
                val ch = path[i]
                if (ch == '%' && i + 2 < path.length) {
                    val hi = Character.digit(path[i + 1], 16)
                    val lo = Character.digit(path[i + 2], 16)
                    if (hi >= 0 && lo >= 0) {
                        out.write((hi shl 4) or lo)
                        i += 3
                        continue
                    }
                }
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes)
                i++
            }
            return out.toString(Charsets.UTF_8.name())
        }

        private fun normalizePath(path: String): String =
            path.trimEnd('/').ifBlank { "/" }

        private fun unescapeXml(value: String): String = value
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
    }
}
