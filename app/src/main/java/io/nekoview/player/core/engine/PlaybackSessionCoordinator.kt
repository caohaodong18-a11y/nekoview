package io.nekoview.player.core.engine

import io.nekoview.player.NekoviewApp
import io.nekoview.player.core.cloud.CloudProvider
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.media.SubtitleMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Coordinates cloud/local playback loading, LocalRangeProxyServer session lifecycle,
 * seamless stream-expiry renewal (always preserving proxy acceleration), and cloud subtitle matching.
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

        engine.setRecovering(true, "正在获取原画直链…")
        scope.launch {
            cloudProvider.resolvePlaybackStream(ref)
                .onSuccess { stream ->
                    refreshAttempts = 0
                    engine.setRecovering(false)
                    loadCloudStream(engine, cloudProvider, ref, stream, resumePosMs)
                }
                .onFailure { err ->
                    engine.setRecovering(false, err.message)
                    onFatalError(err.message ?: "获取直链失败")
                }
        }
    }

    fun onFileLoaded(engine: PlayerEngine) {
        if (subtitleAttachScheduled ||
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
        val cloudProvider = app.providerById(sourceType) ?: return
        val ref = cloudFileRef ?: return
        if (refreshAttempts >= MAX_STREAM_REFRESH_ATTEMPTS) return
        refreshAttempts++
        engine.setRecovering(true, "正在续期直链…")
        scope.launch {
            cloudProvider.resolvePlaybackStream(ref)
                .onSuccess { stream ->
                    engine.setRecovering(false)
                    // Preserve multi-connection Range proxy on renewal as well!
                    loadCloudStream(engine, cloudProvider, ref, stream, interruptedPosMs)
                }
                .onFailure { err ->
                    engine.setRecovering(false, err.message)
                }
        }
    }

    fun release() {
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
        // Clean up any previous proxy session before registering a fresh one.
        app.rangeProxy.unregisterSessionByUrl(activeProxyUrl)
        activeProxyUrl = null

        val concurrency = app.preferences.proxyConcurrency
        if (concurrency > 1) {
            val proxyUrl = app.rangeProxy.registerSession(
                stream = stream,
                refreshStream = {
                    runBlocking {
                        cloudProvider.resolvePlaybackStream(ref).getOrNull()
                    }
                },
            )
            activeProxyUrl = proxyUrl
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
        val entries = provider.listDirectory(folderId = folderId).getOrNull() ?: return
        val best = SubtitleMatcher.findMatches(videoName, entries).firstOrNull() ?: return
        val subStream = provider.resolvePlaybackStream(best.entry.id).getOrNull() ?: return
        engine.loadExternalSubtitle(subStream.url, "[${best.languageHint}] ${best.entry.name}")
    }

    companion object {
        private const val MAX_STREAM_REFRESH_ATTEMPTS = 2
    }
}
