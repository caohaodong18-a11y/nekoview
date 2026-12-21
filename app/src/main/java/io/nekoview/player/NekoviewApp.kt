package io.nekoview.player

import android.app.Application
import io.nekoview.player.core.cloud.BaiduDriveProvider
import io.nekoview.player.core.cloud.CloudCache
import io.nekoview.player.core.cloud.CloudProvider
import io.nekoview.player.core.cloud.LocalRangeProxyServer
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.cloud.QuarkDriveProvider
import io.nekoview.player.core.cloud.ThunderDriveProvider
import io.nekoview.player.core.cloud.WebDavProvider
import io.nekoview.player.core.engine.MpvEngine
import io.nekoview.player.core.scraper.DualSourceScraper
import io.nekoview.player.core.scraper.MediaLibraryStore
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class NekoviewApp : Application() {

    private data class PrewarmedProxySession(
        val proxyUrl: String,
        val stream: PlaybackStream,
        val createdAtMs: Long,
    )

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var preferences: AppPreferences
        private set

    lateinit var cloudCache: CloudCache
        private set

    lateinit var quarkProvider: QuarkDriveProvider
        private set

    lateinit var baiduProvider: BaiduDriveProvider
        private set

    lateinit var thunderProvider: ThunderDriveProvider
        private set

    lateinit var webDavProvider: WebDavProvider
        private set

    lateinit var scraper: DualSourceScraper
        private set

    lateinit var mediaLibrary: MediaLibraryStore
        private set

    lateinit var shaderManager: ShaderManager
        private set

    lateinit var rangeProxy: LocalRangeProxyServer
        private set

    private val prewarmedSessions = ConcurrentHashMap<String, PrewarmedProxySession>()

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        cloudCache = CloudCache()
        quarkProvider = QuarkDriveProvider(
            cookieProvider = { preferences.quarkCookie },
            cookieUpdater = { preferences.quarkCookie = it },
            cache = cloudCache,
        )
        baiduProvider = BaiduDriveProvider(
            cookieProvider = { preferences.baiduCookie },
            cookieUpdater = { preferences.baiduCookie = it },
            cache = cloudCache,
        )
        thunderProvider = ThunderDriveProvider(
            sessionJsonProvider = { preferences.thunderSessionJson },
            sessionJsonUpdater = { preferences.thunderSessionJson = it },
            cache = cloudCache,
            streamModeProvider = { preferences.thunderStreamMode },
        )
        webDavProvider = WebDavProvider(
            configProvider = { preferences.webDavConfig },
            cache = cloudCache,
        )
        scraper = DualSourceScraper(
            tmdbCredentialProvider = { preferences.tmdbCredential },
        )
        mediaLibrary = MediaLibraryStore(File(filesDir, "media_library_v1.json"))
        shaderManager = ShaderManager(this)
        rangeProxy = LocalRangeProxyServer(
            defaultConcurrency = { preferences.proxyConcurrency },
        )
        rangeProxy.start()
        // Extract bundled GLSL shaders and mpv assets off the main thread so PlayerActivity opens faster.
        appScope.launch {
            shaderManager.ensureShadersExtracted()
            runCatching { MpvEngine.ensureAssetsCopied(this@NekoviewApp) }
        }
    }

    fun providerById(sourceType: String): CloudProvider? = when (sourceType) {
        "quark" -> quarkProvider
        "baidu" -> baiduProvider
        "thunder" -> thunderProvider
        "webdav" -> webDavProvider
        else -> null
    }

    /**
     * Click-to-prewarm pipeline: kicked off right as the user taps a cloud movie so direct-link
     * resolution, post-302 CDN pinning, and head+tail byte priming overlap with Activity/mpv startup.
     */
    fun prewarmCloudPlayback(sourceType: String, fileRef: String) {
        val provider = providerById(sourceType) ?: return
        if (fileRef.isBlank()) return
        val key = "$sourceType:$fileRef"
        pruneStalePrewarms()
        if (prewarmedSessions.containsKey(key)) return

        appScope.launch {
            val stream = provider.resolvePlaybackStream(fileRef).getOrNull() ?: return@launch
            if (preferences.proxyConcurrency <= 1) return@launch
            val proxyUrl = rangeProxy.registerSession(
                stream = stream,
                refreshStream = {
                    cloudCache.invalidateStream(sourceType, fileRef)
                    runBlocking { provider.resolvePlaybackStream(fileRef).getOrNull() }
                },
            )
            val prev = prewarmedSessions.put(
                key,
                PrewarmedProxySession(
                    proxyUrl = proxyUrl,
                    stream = stream,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
            if (prev != null && prev.proxyUrl != proxyUrl) {
                rangeProxy.unregisterSessionByUrl(prev.proxyUrl)
            }
            rangeProxy.prewarmSession(proxyUrl)
        }
    }

    fun claimPrewarmedProxySession(sourceType: String, fileRef: String): Pair<String, PlaybackStream>? {
        pruneStalePrewarms()
        val entry = prewarmedSessions.remove("$sourceType:$fileRef") ?: return null
        if (System.currentTimeMillis() - entry.createdAtMs > PREWARM_TTL_MS) {
            rangeProxy.unregisterSessionByUrl(entry.proxyUrl)
            return null
        }
        return entry.proxyUrl to entry.stream
    }

    fun clearPrewarmedProvider(sourceType: String) {
        val prefix = "$sourceType:"
        val it = prewarmedSessions.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key.startsWith(prefix)) {
                it.remove()
                rangeProxy.unregisterSessionByUrl(e.value.proxyUrl)
            }
        }
    }

    private fun pruneStalePrewarms() {
        val now = System.currentTimeMillis()
        val it = prewarmedSessions.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (now - e.value.createdAtMs > PREWARM_TTL_MS) {
                it.remove()
                rangeProxy.unregisterSessionByUrl(e.value.proxyUrl)
            }
        }
        while (prewarmedSessions.size > MAX_PREWARM_SESSIONS) {
            val oldest = prewarmedSessions.entries.minByOrNull { it.value.createdAtMs } ?: break
            if (prewarmedSessions.remove(oldest.key, oldest.value)) {
                rangeProxy.unregisterSessionByUrl(oldest.value.proxyUrl)
            }
        }
    }

    companion object {
        private const val PREWARM_TTL_MS = 25_000L
        private const val MAX_PREWARM_SESSIONS = 3
    }
}
