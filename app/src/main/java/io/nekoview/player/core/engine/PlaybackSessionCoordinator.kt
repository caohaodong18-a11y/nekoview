package io.nekoview.player.core.engine

import io.nekoview.player.NekoviewApp
import io.nekoview.player.core.cloud.CloudProvider
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.cloud.SharedHttp
import io.nekoview.player.core.media.SubtitleMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates cloud/local playback loading, click-to-prewarm session handoff,
 * LocalRangeProxyServer lifecycle, seamless stream-expiry renewal (invalidating stale cached links
 * and preserving proxy acceleration), and authenticated cloud subtitle downloading + attachment.
 */
class PlaybackSessionCoordinator(
    private val app: NekoviewApp,
    private val scope: CoroutineScope,
    private val sourceType: String,
    private val sourceUri: String,
    private val mediaTitle: String,
    private val cloudFileRef: String?,
    private val parentFolderId: String?,
) {
    private var activeProxyUrl: String? = null
    private var refreshAttempts = 0
    private var subtitleAttachScheduled = false
    private val released = AtomicBoolean(false)

    fun start(
        engine: PlayerEngine,
        resumePosMs: Long,
        onFatalError: (String) -> Unit,
    ) {
        val cloudProvider = app.providerById(sourceType)
        if (cloudProvider == null) {
            engine.load(uri = sourceUri, title = mediaTitle, startPositionMs = resumePosMs)
            return
        }

        val ref = cloudFileRef
        if (ref.isNullOrBlank()) {
            onFatalError("网盘文件引用缺失")
            return
        }

        // Fast path: adopt already-prewarmed proxy session (head+tail already primed in RAM).
        if (app.preferences.proxyConcurrency > 1) {
            val prewarmed = app.claimPrewarmedProxySession(sourceType, ref)
            if (prewarmed != null) {
                refreshAttempts = 0
                app.rangeProxy.unregisterSessionByUrl(activeProxyUrl)
                activeProxyUrl = prewarmed.first
                engine.load(
                    uri = prewarmed.first,
                    title = mediaTitle,
                    startPositionMs = resumePosMs,
                    streamHeaders = null,
                )
                return
            }
        }

        engine.setRecovering(true, "正在获取原画直链…")
        scope.launch {
            cloudProvider.resolvePlaybackStream(ref)
                .onSuccess { stream ->
                    if (released.get()) return@onSuccess
                    refreshAttempts = 0
                    engine.setRecovering(false)
                    loadCloudStream(engine, cloudProvider, ref, stream, resumePosMs)
                }
                .onFailure { err ->
                    if (released.get()) return@onFailure
                    engine.setRecovering(false, err.message)
                    onFatalError(err.message ?: "获取直链失败")
                }
        }
    }

    fun onFileLoaded(engine: PlayerEngine) {
        if (released.get() ||
            subtitleAttachScheduled ||
            !app.preferences.autoMatchCloudSubtitles ||
            parentFolderId.isNullOrBlank()
        ) return
        val cloudProvider = app.providerById(sourceType) ?: return
        subtitleAttachScheduled = true
        scope.launch {
            autoAttachCloudSubtitle(engine, cloudProvider, parentFolderId, mediaTitle)
        }
    }

    fun handlePossibleStreamExpiry(engine: PlayerEngine, interruptedPosMs: Long) {
        if (released.get()) return
        val cloudProvider = app.providerById(sourceType) ?: return
        val ref = cloudFileRef ?: return
        if (refreshAttempts >= MAX_STREAM_REFRESH_ATTEMPTS) return
        refreshAttempts++
        app.cloudCache.invalidateStream(sourceType, ref)
        engine.setRecovering(true, "正在续期直链…")
        scope.launch {
            cloudProvider.resolvePlaybackStream(ref)
                .onSuccess { stream ->
                    if (released.get()) return@onSuccess
                    engine.setRecovering(false)
                    // Preserve multi-connection Range proxy on renewal as well!
                    loadCloudStream(engine, cloudProvider, ref, stream, interruptedPosMs)
                }
                .onFailure { err ->
                    if (released.get()) return@onFailure
                    engine.setRecovering(false, err.message)
                }
        }
    }

    fun release() {
        released.set(true)
        app.rangeProxy.unregisterSessionByUrl(activeProxyUrl)
        activeProxyUrl = null
    }

    private fun loadCloudStream(
        engine: PlayerEngine,
        cloudProvider: CloudProvider,
        ref: String,
        stream: PlaybackStream,
        startPositionMs: Long,
    ) {
        app.rangeProxy.unregisterSessionByUrl(activeProxyUrl)
        activeProxyUrl = null

        val concurrency = app.preferences.proxyConcurrency
        if (concurrency > 1) {
            val proxyUrl = app.rangeProxy.registerSession(
                stream = stream,
                refreshStream = {
                    if (released.get()) {
                        null
                    } else {
                        app.cloudCache.invalidateStream(sourceType, ref)
                        runBlocking {
                            cloudProvider.resolvePlaybackStream(ref).getOrNull()
                        }
                    }
                },
            )
            activeProxyUrl = proxyUrl
            app.rangeProxy.prewarmSession(proxyUrl)
            engine.load(
                uri = proxyUrl,
                title = mediaTitle,
                startPositionMs = startPositionMs,
                streamHeaders = null,
            )
        } else {
            engine.load(
                uri = stream.url,
                title = mediaTitle,
                startPositionMs = startPositionMs,
                streamHeaders = stream,
            )
        }
    }

    private suspend fun autoAttachCloudSubtitle(
        engine: PlayerEngine,
        provider: CloudProvider,
        folderId: String,
        videoName: String,
    ) {
        // Reuses CloudCache's cached directory entries when browsed recently (0 extra network RTT).
        val entries = provider.listDirectory(folderId = folderId).getOrNull() ?: return
        if (released.get()) return
        val best = SubtitleMatcher.findMatches(videoName, entries).firstOrNull() ?: return
        val subStream = provider.resolvePlaybackStream(best.entry.id).getOrNull() ?: return
        if (released.get()) return

        // Download cloud subtitle locally with full Cookie/Referer/UA headers so libmpv never hits HTTP 403.
        val localPath = downloadSubtitleToCache(subStream, best.entry.name) ?: return
        if (released.get()) return
        engine.loadExternalSubtitle(localPath, "[${best.languageHint}] ${best.entry.name}")
    }

    private suspend fun downloadSubtitleToCache(
        stream: PlaybackStream,
        fileName: String,
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder().url(stream.url).get()
            stream.userAgent?.takeIf { it.isNotBlank() }?.let {
                reqBuilder.header("User-Agent", it)
            }
            stream.headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    reqBuilder.header(k, v)
                }
            }
            val ext = fileName.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..5 } ?: "ass"
            val subDir = File(app.cacheDir, "subs").apply { mkdirs() }
            pruneOldSubtitles(subDir)
            val target = File(subDir, "cloud_${stream.url.hashCode().toUInt().toString(16)}.$ext")
            SharedHttp.apiClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.byteStream() ?: return@runCatching null
                target.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = body.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_SUBTITLE_BYTES) return@runCatching null
                        out.write(buf, 0, n)
                    }
                }
            }
            if (target.length() > 0L) target.absolutePath else null
        }.getOrNull()
    }

    private fun pruneOldSubtitles(subDir: File) {
        val files = subDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        if (files.size > MAX_CACHED_SUBTITLES) {
            files.drop(MAX_CACHED_SUBTITLES).forEach { runCatching { it.delete() } }
        }
    }

    companion object {
        private const val MAX_STREAM_REFRESH_ATTEMPTS = 2
        private const val MAX_SUBTITLE_BYTES = 10L * 1024L * 1024L
        private const val MAX_CACHED_SUBTITLES = 20
    }
}
