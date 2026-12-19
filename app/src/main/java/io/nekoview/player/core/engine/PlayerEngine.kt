package io.nekoview.player.core.engine

import android.view.Surface
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import kotlinx.coroutines.flow.StateFlow

enum class AspectMode(val label: String) {
    FIT("适应"),
    FILL("铺满"),
    STRETCH("拉伸"),
    ORIGINAL("原始"),
}

enum class EnginePhase {
    IDLE,
    RESOLVING,
    PREPARING,
    PLAYING,
    PAUSED,
    BUFFERING,
    RECOVERING,
    ENDED,
    ERROR,
}

data class TrackInfo(
    val id: Int,
    val type: String, // "video" | "audio" | "sub"
    val title: String,
    val language: String,
    val codec: String,
    val selected: Boolean,
    val isExternal: Boolean = false,
) {
    val displayLabel: String
        get() = buildList {
            if (title.isNotBlank()) add(title)
            if (language.isNotBlank()) add(language.uppercase())
            if (codec.isNotBlank()) add(codec.uppercase())
        }.joinToString(" · ").ifBlank { "轨道 #$id" }
}

data class PlaybackState(
    val phase: EnginePhase = EnginePhase.IDLE,
    val title: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val cacheSpeedBytesPerSec: Long = 0L,
    val speed: Double = 1.0,
    val aspectMode: AspectMode = AspectMode.FIT,
    val videoZoom: Double = 0.0, // log2 zoom scale for pinch-to-zoom (0.0 == 100%)
    val anime4KPreset: Anime4KPreset = Anime4KPreset.OFF,
    val chromaUpscaler: ChromaUpscaler = ChromaUpscaler.CFL_PREDICTION,
    val frameRateTarget: FrameRateTarget = FrameRateTarget.MATCH_SOURCE,
    val actualDisplayHz: Float = 0f,
    val toneMapping: ToneMappingMode = ToneMappingMode.SPLINE,
    val hdrOutputMode: HdrOutputMode = HdrOutputMode.P3_BRIGHT,
    val sdrOutputMode: SdrOutputMode = SdrOutputMode.NATIVE_PASSTHROUGH,
    val inverseHdrRoute: InverseHdrRoute = InverseHdrRoute.P3_FALLBACK,
    val hdrContrastRecovery: Float = 0.35f,
    val videoQualityProfile: VideoQualityProfile = VideoQualityProfile.BALANCED_HQ,
    val debandMode: DebandMode = DebandMode.AUTO,
    val debandActuallyActive: Boolean = false,
    val videoBitDepth: Int = 0,
    val isHdrContent: Boolean = false,
    val droppedFrames: Long = 0L,
    val videoContrast: Int = 0,
    val videoSaturation: Int = 0,
    val videoGamma: Int = 0,
    val videoSharpen: Float = 0f,
    val nightAudioBoost: Boolean = false,
    val hwdecActive: String = "",
    val hwdecEnabled: Boolean = true,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoFps: Double = 0.0,
    val subtitleDelaySec: Double = 0.0,
    val subtitleScale: Double = 1.0,
    val subtitlePos: Int = 100,
    val audioDelaySec: Double = 0.0,
    val abLoopA: Long? = null,
    val abLoopB: Long? = null,
    val tracks: List<TrackInfo> = emptyList(),
    val showStatsHud: Boolean = false,
    val showMiniPerfOverlay: Boolean = false,
    val errorMessage: String? = null,
    val isRecoveringStream: Boolean = false,
) {
    val isPlaying: Boolean get() = phase == EnginePhase.PLAYING
    val audioTracks: List<TrackInfo> get() = tracks.filter { it.type == "audio" }
    val subtitleTracks: List<TrackInfo> get() = tracks.filter { it.type == "sub" }
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedProgress: Float
        get() = if (durationMs > 0L) ((positionMs + bufferedMs).toFloat() / durationMs.toFloat()).coerceIn(progress, 1f) else 0f
}

/**
 * Engine abstraction allowing libmpv today and an optional Media3/ExoPlayer engine later
 * for hardware Dolby Vision passthrough without touching player UI or gestures.
 */
interface PlayerEngine {
    val state: StateFlow<PlaybackState>

    fun attachSurface(surface: Surface)
    fun resizeSurface(width: Int, height: Int)
    fun detachSurface()

    /**
     * Re-creates the video output swapchain on the same Surface after an Android window.colorMode
     * transition (WCG <-> HDR) without reloading the media or disrupting active playback.
     */
    fun rebindSurfaceForColorMode(surface: Surface) {}

    fun load(
        uri: String,
        title: String,
        startPositionMs: Long = 0L,
        streamHeaders: PlaybackStream? = null,
    )

    fun setStreamHeaders(stream: PlaybackStream)
    fun play()
    fun pause()
    fun togglePlayPause()
    fun seekTo(positionMs: Long, exact: Boolean = false)
    fun seekBy(deltaMs: Long)
    fun setSpeed(speed: Double)
    fun setAspectMode(mode: AspectMode)
    fun setVideoZoom(zoomLog2: Double)
    fun setAnime4KPreset(preset: Anime4KPreset)
    fun setChromaUpscaler(upscaler: ChromaUpscaler)
    fun applyFramePacing(target: FrameRateTarget, plan: FramePacingPlan, actualDisplayHz: Float)
    fun updateObservedDisplayHz(actualDisplayHz: Float)
    fun setToneMapping(mode: ToneMappingMode)
    fun setHdrOutputMode(mode: HdrOutputMode)
    fun setSdrOutputMode(mode: SdrOutputMode)
    fun setHdrContrastRecovery(value: Float)
    fun setVideoQualityProfile(profile: VideoQualityProfile)
    fun setDebandMode(mode: DebandMode)
    fun setVideoContrast(value: Int)
    fun setVideoSaturation(value: Int)
    fun setVideoGamma(value: Int)
    fun setVideoSharpen(value: Float)
    fun resetVideoColor()
    fun setHardwareDecoding(enabled: Boolean)
    fun setNightAudioBoost(enabled: Boolean)
    fun selectAudioTrack(id: Int)
    fun selectSubtitleTrack(id: Int?)
    fun loadExternalSubtitle(pathOrUri: String, title: String? = null)
    fun setSubtitleDelay(seconds: Double)
    fun setSubtitleScale(scale: Double)
    fun setSubtitlePos(pos: Int)
    fun setAudioDelay(seconds: Double)
    fun cycleAbLoop()
    fun setStatsOverlay(enabled: Boolean)
    fun setMiniPerfOverlay(enabled: Boolean)
    fun setHudVisible(visible: Boolean)
    fun snapshotPositionMs(): Long
    fun frameStepForward()
    fun setRecovering(active: Boolean, message: String? = null)
    fun release()
}
