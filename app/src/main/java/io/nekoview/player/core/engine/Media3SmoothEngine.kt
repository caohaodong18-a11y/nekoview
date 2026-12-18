package io.nekoview.player.core.engine

import android.content.Context
import android.net.Uri
import android.view.Surface
import androidx.annotation.OptIn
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
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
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
 * Second playback kernel powered by AndroidX Media3 (ExoPlayer) + open-svpflow SmoothMotion.
 *
 * Delivers:
 * 1) True GPU motion-estimation & motion-compensated frame interpolation (60 / 90 / 120 fps)
 *    with automatic thermal, battery-saver, HDR, and dropped-frame backoff.
 * 2) Native hardware Dolby Vision / HDR passthrough on compatible panels.
 */
@OptIn(UnstableApi::class)
class Media3SmoothEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val onFileLoadedCallback: () -> Unit = {},
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initialTarget = preferences.frameRateTarget
    private val initialEnabled = initialTarget != FrameRateTarget.OFF && initialTarget != FrameRateTarget.MATCH_SOURCE
    private val initialMaxFps = maxFpsForTarget(initialTarget)

    private val _state = MutableStateFlow(
        PlaybackState(
            kernel = PlayerKernel.MEDIA3_SMOOTH,
            frameRateTarget = initialTarget,
            interpolationFilter = preferences.interpolationFilter,
            targetOutputFps = if (initialEnabled) initialMaxFps.toDouble() else null,
            hwdecEnabled = true,
            hwdecActive = "MediaCodec",
        ),
    )
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    val player: ExoPlayer = ExoPlayer.Builder(context).build()

    // MUST be installed before the first prepare().
    val smoothMotion: SmoothMotion = SmoothMotion.install(
        player,
        context,
        SmoothMotionConfig(enabled = initialEnabled, maxFps = initialMaxFps),
    )

    private var boundView: PlayerView? = null
    private var trackGroups: Map<Int, Pair<Tracks.Group, Int>> = emptyMap()
    private var currentMediaUri: String = ""
    private var currentHeaders: PlaybackStream? = null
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
                delay(400L)
                val pos = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration.coerceAtLeast(0L)
                val bufPos = player.bufferedPosition.coerceAtLeast(pos)
                val fmt = player.videoFormat
                _state.update {
                    it.copy(
                        positionMs = pos,
                        durationMs = dur,
                        bufferedMs = (bufPos - pos).coerceAtLeast(0L),
                        videoWidth = fmt?.width?.coerceAtLeast(0) ?: it.videoWidth,
                        videoHeight = fmt?.height?.coerceAtLeast(0) ?: it.videoHeight,
                        videoFps = fmt?.frameRate?.takeIf { f -> f > 1f }?.toDouble() ?: it.videoFps,
                        interpolationStatusText = smoothMotion.status.value.describe(),
                    )
                }
            }
        }
    }

    fun attachPlayerView(view: PlayerView) {
        boundView = view
        view.useController = false
        view.player = player
        view.bindSmoothMotion(smoothMotion)
        applyResizeMode(_state.value.aspectMode)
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
        pendingStartMs = startPositionMs
        notifiedLoaded = false

        _state.update {
            it.copy(
                phase = EnginePhase.PREPARING,
                title = title,
                positionMs = startPositionMs,
                errorMessage = null,
            )
        }

        val mediaItem = MediaItem.fromUri(Uri.parse(uri))
        if (streamHeaders != null && (streamHeaders.headers.isNotEmpty() || !streamHeaders.userAgent.isNullOrBlank())) {
            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(streamHeaders.headers)
            streamHeaders.userAgent?.takeIf { it.isNotBlank() }?.let {
                httpFactory.setUserAgent(it)
            }
            val source = DefaultMediaSourceFactory(httpFactory).createMediaSource(mediaItem)
            player.setMediaSource(source)
        } else {
            player.setMediaItem(mediaItem)
        }
        player.prepare()
        player.playWhenReady = true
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
        player.seekTo(positionMs.coerceAtLeast(0L))
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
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
        val maxFps = maxFpsForTarget(target)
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
        _state.update { it.copy(nightAudioBoost = enabled) }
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
        val pos = player.currentPosition.coerceAtLeast(0L)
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
        val updated = MediaItem.Builder()
            .setUri(Uri.parse(currentMediaUri))
            .setSubtitleConfigurations(listOf(subConfig))
            .build()
        player.setMediaItem(updated, pos)
        player.prepare()
    }

    override fun setSubtitleDelay(seconds: Double) { _state.update { it.copy(subtitleDelaySec = seconds) } }
    override fun setSubtitleScale(scale: Double) { _state.update { it.copy(subtitleScale = scale) } }
    override fun setSubtitlePos(pos: Int) { _state.update { it.copy(subtitlePos = pos) } }
    override fun setAudioDelay(seconds: Double) { _state.update { it.copy(audioDelaySec = seconds) } }
    override fun cycleAbLoop() = Unit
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
        boundView?.unbindSmoothMotion()
        boundView?.player = null
        boundView = null
        smoothMotion.removeListener(smoothListener)
        // SmoothMotion MUST be released before ExoPlayer!
        smoothMotion.release()
        player.release()
    }

    companion object {
        fun maxFpsForTarget(target: FrameRateTarget): Int = when (target) {
            FrameRateTarget.MULT_2X -> 60
            FrameRateTarget.MULT_3X -> 90
            FrameRateTarget.FIXED_60 -> 60
            FrameRateTarget.FIXED_90 -> 90
            FrameRateTarget.FIXED_120 -> 120
            FrameRateTarget.OFF, FrameRateTarget.MATCH_SOURCE -> 60
        }
    }
}
