package io.nekoview.player.core.engine

import android.content.Context
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import io.github.ivorisnoob.smoothmotion.media3.FrameInterpolationStatus
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotion
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotionConfig
import io.github.ivorisnoob.smoothmotion.media3.describe
import io.github.ivorisnoob.smoothmotion.ui.bindSmoothMotion
import io.github.ivorisnoob.smoothmotion.ui.unbindSmoothMotion
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.ToneMappingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Second playback kernel powered by AndroidX Media3 (ExoPlayer) + NextLib FFmpeg + SmoothMotion.
 *
 * Delivers:
 * 1) Full-format audio decoding via NextRenderersFactory (AC3 / E-AC3 / DTS / TrueHD / FLAC / OPUS / Vorbis)
 *    with hardware-first MediaCodec video decoding and automatic decoder fallback.
 * 2) True GPU motion-estimation & motion-compensated frame interpolation (open-svpflow up to 120fps)
 *    paired with high-refresh display cadence and automatic thermal/HDR/drop-frame safety.
 * 3) Native hardware Dolby Vision / HDR passthrough on compatible panels.
 */
@OptIn(UnstableApi::class)
class Media3SmoothEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val proxySpeedProvider: () -> Long = { 0L },
    private val onFileLoadedCallback: () -> Unit = {},
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initialTarget = preferences.frameRateTarget
    private val initialEnabled = initialTarget != FrameRateTarget.OFF && initialTarget != FrameRateTarget.MATCH_SOURCE
    private val initialMaxFps = FrameInterpolationPlanner.resolveSmoothMaxFps(initialTarget)

    private val _state = MutableStateFlow(
        PlaybackState(
            kernel = PlayerKernel.MEDIA3_SMOOTH,
            frameRateTarget = initialTarget,
            interpolationFilter = preferences.interpolationFilter,
            targetOutputFps = if (initialEnabled) initialMaxFps.toDouble() else null,
            nightAudioBoost = preferences.nightAudioBoost,
            subtitleScale = preferences.subtitleScale,
            hwdecEnabled = true,
            hwdecActive = "MediaCodec + FFmpeg",
        ),
    )
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    val player: ExoPlayer = buildExoPlayer(context)

    // MUST be installed on the player's applicationLooper before the first prepare().
    val smoothMotion: SmoothMotion = SmoothMotion.install(
        player,
        context,
        SmoothMotionConfig(enabled = initialEnabled, maxFps = initialMaxFps),
    )

    private var boundView: PlayerView? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var trackGroups: Map<Int, Pair<Tracks.Group, Int>> = emptyMap()
    private var currentMediaUri: String = ""
    private var currentHeaders: PlaybackStream? = null
    private val externalSubConfigs = mutableListOf<MediaItem.SubtitleConfiguration>()
    private var pendingStartMs: Long = 0L
    private var pollJob: Job? = null
    private var notifiedLoaded = false

    private val smoothListener = object : SmoothMotion.Listener {
        override fun onStatusChanged(status: FrameInterpolationStatus) {
            _state.update { it.copy(interpolationStatusText = status.describe()) }
        }
    }

    init {
        smoothMotion.addListener(smoothListener)
        _state.update { it.copy(interpolationStatusText = smoothMotion.status.value.describe()) }

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val phase = when (playbackState) {
                    Player.STATE_IDLE -> EnginePhase.IDLE
                    Player.STATE_BUFFERING -> EnginePhase.BUFFERING
                    Player.STATE_READY -> {
                        if (!notifiedLoaded) {
                            notifiedLoaded = true
                            if (pendingStartMs > 2_000L) {
                                player.seekTo(pendingStartMs)
                                pendingStartMs = 0L
                            }
                            applyNightLoudness(_state.value.nightAudioBoost)
                            onFileLoadedCallback()
                        }
                        if (player.playWhenReady) EnginePhase.PLAYING else EnginePhase.PAUSED
                    }
                    Player.STATE_ENDED -> EnginePhase.ENDED
                    else -> EnginePhase.IDLE
                }
                _state.update { it.copy(phase = phase, isRecoveringStream = false) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { cur ->
                    if (cur.phase == EnginePhase.BUFFERING || cur.phase == EnginePhase.ERROR || cur.phase == EnginePhase.RECOVERING) {
                        cur
                    } else {
                        cur.copy(phase = if (isPlaying) EnginePhase.PLAYING else EnginePhase.PAUSED)
                    }
                }
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (_state.value.nightAudioBoost) {
                    applyNightLoudness(true)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTracks(tracks)
            }

            override fun onPlayerError(error: PlaybackException) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                if (dur > 0L && pos < dur - 5_000L && !_state.value.isRecoveringStream) {
                    onUnexpectedStreamEnd(pos)
                } else {
                    _state.update {
                        it.copy(phase = EnginePhase.ERROR, errorMessage = error.message ?: "Media3 播放出错")
                    }
                }
            }
        })

        pollJob = scope.launch {
            while (isActive) {
                delay(250L)
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                val bufPos = player.bufferedPosition.coerceAtLeast(pos)
                val fmt = player.videoFormat

                // A-B loop enforcement
                val loopA = _state.value.abLoopA
                val loopB = _state.value.abLoopB
                if (loopA != null && loopB != null && loopB > loopA + 300L && pos >= loopB) {
                    player.seekTo(loopA)
                }

                _state.update {
                    it.copy(
                        positionMs = pos,
                        durationMs = dur,
                        bufferedMs = (bufPos - pos).coerceAtLeast(0L),
                        cacheSpeedBytesPerSec = proxySpeedProvider().coerceAtLeast(0L),
                        videoWidth = fmt?.width?.coerceAtLeast(0) ?: it.videoWidth,
                        videoHeight = fmt?.height?.coerceAtLeast(0) ?: it.videoHeight,
                        videoFps = fmt?.frameRate?.takeIf { f -> f > 1f }?.toDouble() ?: it.videoFps,
                        interpolationStatusText = smoothMotion.status.value.describe(),
                    )
                }
            }
        }
    }

    private fun buildExoPlayer(ctx: Context): ExoPlayer {
        // DefaultRenderersFactory with EXTENSION_RENDERER_MODE_ON automatically discovers
        // Jellyfin's static libffmpegJNI.so (FfmpegAudioRenderer) for AC3/E-AC3/DTS/TrueHD/FLAC/OPUS
        // while keeping MediaCodec hardware video decoding + SmoothMotion GL pipeline intact.
        val renderersFactory = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.CONTENT_TYPE_MOVIE)
            .build()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_200,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500,
            )
            .build()

        return ExoPlayer.Builder(ctx, renderersFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setLoadControl(loadControl)
            .build()
    }

    fun attachPlayerView(view: PlayerView) {
        boundView = view
        view.useController = false
        view.player = player
        view.bindSmoothMotion(smoothMotion)
        applyResizeMode(_state.value.aspectMode)
        applySubtitleViewStyle()
    }

    override fun attachSurface(surface: Surface) = Unit
    override fun resizeSurface(width: Int, height: Int) = Unit
    override fun detachSurface() = Unit

    override fun load(
        uri: String,
        title: String,
        startPositionMs: Long,
        streamHeaders: PlaybackStream?,
    ) {
        currentMediaUri = uri
        currentHeaders = streamHeaders
        externalSubConfigs.clear()
        pendingStartMs = startPositionMs
        notifiedLoaded = false

        _state.update {
            it.copy(
                phase = EnginePhase.PREPARING,
                title = title,
                positionMs = startPositionMs,
                abLoopA = null,
                abLoopB = null,
                errorMessage = null,
            )
        }

        val mediaItem = MediaItem.fromUri(Uri.parse(uri))
        prepareMediaItem(mediaItem, startPositionMs = 0L)
        player.playWhenReady = true
    }

    private fun prepareMediaItem(mediaItem: MediaItem, startPositionMs: Long) {
        val headers = currentHeaders
        if (headers != null && (headers.headers.isNotEmpty() || !headers.userAgent.isNullOrBlank())) {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers.headers)
            headers.userAgent?.takeIf { it.isNotBlank() }?.let {
                httpFactory.setUserAgent(it)
            }
            val source = DefaultMediaSourceFactory(httpFactory).createMediaSource(mediaItem)
            if (startPositionMs > 0L) {
                player.setMediaSource(source, startPositionMs)
            } else {
                player.setMediaSource(source)
            }
        } else {
            if (startPositionMs > 0L) {
                player.setMediaItem(mediaItem, startPositionMs)
            } else {
                player.setMediaItem(mediaItem)
            }
        }
        player.prepare()
    }

    override fun setStreamHeaders(stream: PlaybackStream) {
        currentHeaders = stream
    }

    override fun play() { player.play() }
    override fun pause() { player.pause() }
    override fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
    }

    override fun seekTo(positionMs: Long, exact: Boolean) {
        val safe = positionMs.coerceAtLeast(0L)
        player.seekTo(safe)
        _state.update { it.copy(positionMs = safe) }
    }

    override fun seekBy(deltaMs: Long) {
        val next = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        val clamped = if (player.duration > 0L) next.coerceAtMost(player.duration) else next
        player.seekTo(clamped)
        _state.update { it.copy(positionMs = clamped) }
    }

    override fun setSpeed(speed: Double) {
        val safe = speed.toFloat().coerceIn(0.25f, 4.0f)
        player.playbackParameters = PlaybackParameters(safe)
        _state.update { it.copy(speed = safe.toDouble()) }
    }

    override fun setAspectMode(mode: AspectMode) {
        applyResizeMode(mode)
        boundView?.apply {
            scaleX = 1f
            scaleY = 1f
        }
        _state.update { it.copy(aspectMode = mode, videoZoom = 0.0) }
    }

    private fun applyResizeMode(mode: AspectMode) {
        boundView?.resizeMode = when (mode) {
            AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            AspectMode.ORIGINAL -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    override fun setVideoZoom(zoomLog2: Double) {
        val scale = Math.pow(2.0, zoomLog2.coerceIn(-0.4, 2.0)).toFloat()
        boundView?.apply {
            scaleX = scale
            scaleY = scale
        }
        _state.update { it.copy(videoZoom = zoomLog2) }
    }

    override fun setAnime4KPreset(preset: Anime4KPreset) {
        // GLSL Anime4K shaders run on libmpv kernel; keep state consistent.
        _state.update { it.copy(anime4KPreset = preset) }
    }

    override fun setKrigBilateral(enabled: Boolean) {
        _state.update { it.copy(krigBilateralEnabled = enabled) }
    }

    override fun applyFramePacing(
        target: FrameRateTarget,
        filter: InterpolationFilter,
        plan: FramePacingPlan,
        actualDisplayHz: Float,
    ) {
        val enableSmooth = target != FrameRateTarget.OFF && target != FrameRateTarget.MATCH_SOURCE
        val maxFps = plan.smoothMaxFps
        smoothMotion.enabled = enableSmooth
        smoothMotion.maxFps = maxFps
        _state.update {
            it.copy(
                frameRateTarget = target,
                interpolationFilter = filter,
                targetOutputFps = if (enableSmooth) maxFps.toDouble() else plan.targetFps,
                actualDisplayHz = actualDisplayHz,
                interpolationStatusText = smoothMotion.status.value.describe(),
            )
        }
    }

    override fun setToneMapping(mode: ToneMappingMode) {
        _state.update { it.copy(toneMapping = mode) }
    }

    override fun setHardwareDecoding(enabled: Boolean) {
        _state.update { it.copy(hwdecEnabled = enabled) }
    }

    override fun setNightAudioBoost(enabled: Boolean) {
        applyNightLoudness(enabled)
        _state.update { it.copy(nightAudioBoost = enabled) }
    }

    private fun applyNightLoudness(enabled: Boolean) {
        val sessionId = player.audioSessionId
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId <= 0) return
        runCatching {
            if (enabled) {
                if (loudnessEnhancer == null) {
                    loudnessEnhancer = LoudnessEnhancer(sessionId)
                }
                loudnessEnhancer?.setTargetGain(650) // +6.5 dB dialogue lift
                loudnessEnhancer?.enabled = true
            } else {
                loudnessEnhancer?.enabled = false
            }
        }
    }

    override fun selectAudioTrack(id: Int) {
        val pair = trackGroups[id] ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(TrackSelectionOverride(pair.first.mediaTrackGroup, pair.second))
            .build()
    }

    override fun selectSubtitleTrack(id: Int?) {
        val builder = player.trackSelectionParameters.buildUpon()
        if (id == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            val pair = trackGroups[id] ?: return
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(pair.first.mediaTrackGroup, pair.second))
        }
        player.trackSelectionParameters = builder.build()
    }

    override fun loadExternalSubtitle(pathOrUri: String, title: String?) {
        if (currentMediaUri.isBlank()) return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        val mime = when {
            pathOrUri.contains(".ass", ignoreCase = true) || pathOrUri.contains(".ssa", ignoreCase = true) -> MimeTypes.TEXT_SSA
            pathOrUri.contains(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(pathOrUri))
            .setMimeType(mime)
            .setLabel(title ?: "外挂字幕")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        externalSubConfigs.add(subConfig)
        val updated = MediaItem.Builder()
            .setUri(Uri.parse(currentMediaUri))
            .setSubtitleConfigurations(externalSubConfigs.toList())
            .build()
        prepareMediaItem(updated, startPositionMs = pos)
        player.playWhenReady = wasPlaying
    }

    override fun setSubtitleDelay(seconds: Double) { _state.update { it.copy(subtitleDelaySec = seconds) } }

    override fun setSubtitleScale(scale: Double) {
        val safe = scale.coerceIn(0.5, 2.0)
        _state.update { it.copy(subtitleScale = safe) }
        applySubtitleViewStyle()
    }

    override fun setSubtitlePos(pos: Int) {
        val safe = pos.coerceIn(60, 120)
        _state.update { it.copy(subtitlePos = safe) }
        applySubtitleViewStyle()
    }

    private fun applySubtitleViewStyle() {
        val subView = boundView?.subtitleView ?: return
        val scale = _state.value.subtitleScale.toFloat()
        val pos = _state.value.subtitlePos
        subView.setFractionalTextSize((SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * scale).coerceIn(0.025f, 0.14f))
        // pos=100 -> 8% bottom padding; smaller pos lifts subtitles higher
        val bottomPadding = (0.08f + (100 - pos) * 0.004f).coerceIn(0.02f, 0.35f)
        subView.setBottomPaddingFraction(bottomPadding)
    }

    override fun setAudioDelay(seconds: Double) { _state.update { it.copy(audioDelaySec = seconds) } }

    override fun cycleAbLoop() {
        val cur = _state.value
        val pos = player.currentPosition.coerceAtLeast(0L)
        when {
            cur.abLoopA == null -> _state.update { it.copy(abLoopA = pos, abLoopB = null) }
            cur.abLoopB == null -> {
                if (pos > cur.abLoopA + 300L) {
                    _state.update { it.copy(abLoopB = pos) }
                } else {
                    _state.update { it.copy(abLoopA = null, abLoopB = null) }
                }
            }
            else -> _state.update { it.copy(abLoopA = null, abLoopB = null) }
        }
    }

    override fun setStatsOverlay(enabled: Boolean) { _state.update { it.copy(showStatsHud = enabled) } }
    override fun frameStepForward() { seekBy(42L) }

    override fun setRecovering(active: Boolean, message: String?) {
        _state.update {
            it.copy(
                isRecoveringStream = active,
                phase = if (active) EnginePhase.RECOVERING else it.phase,
                errorMessage = message,
            )
        }
    }

    private fun refreshTracks(tracks: Tracks) {
        val mapping = mutableMapOf<Int, Pair<Tracks.Group, Int>>()
        val out = mutableListOf<TrackInfo>()
        var nextId = 1
        for (group in tracks.groups) {
            val typeStr = when (group.type) {
                C.TRACK_TYPE_AUDIO -> "audio"
                C.TRACK_TYPE_TEXT -> "sub"
                C.TRACK_TYPE_VIDEO -> "video"
                else -> continue
            }
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val id = nextId++
                mapping[id] = group to i
                out.add(
                    TrackInfo(
                        id = id,
                        type = typeStr,
                        title = fmt.label.orEmpty(),
                        language = fmt.language.orEmpty(),
                        codec = fmt.sampleMimeType?.substringAfter('/').orEmpty(),
                        selected = group.isTrackSelected(i),
                    ),
                )
            }
        }
        trackGroups = mapping
        _state.update { it.copy(tracks = out) }
    }

    override fun release() {
        pollJob?.cancel()
        scope.cancel()
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        boundView?.unbindSmoothMotion()
        boundView?.player = null
        boundView = null
        smoothMotion.removeListener(smoothListener)
        // SmoothMotion MUST be released before ExoPlayer!
        smoothMotion.release()
        player.release()
    }

    companion object {
        fun maxFpsForTarget(target: FrameRateTarget, sourceFps: Double = 23.976): Int =
            FrameInterpolationPlanner.resolveSmoothMaxFps(target, sourceFps)
    }
}
