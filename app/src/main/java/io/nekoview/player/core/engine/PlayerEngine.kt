package io.nekoview.player.core.engine

import android.view.Surface
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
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
    val speed: Double = 1.0,
    val aspectMode: AspectMode = AspectMode.FIT,
    val anime4KPreset: Anime4KPreset = Anime4KPreset.OFF,
    val hwdecActive: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoFps: Double = 0.0,
    val subtitleDelaySec: Double = 0.0,
    val audioDelaySec: Double = 0.0,
    val tracks: List<TrackInfo> = emptyList(),
    val showStatsHud: Boolean = false,
    val errorMessage: String? = null,
    val isRecoveringStream: Boolean = false,
) {
    val isPlaying: Boolean get() = phase == EnginePhase.PLAYING
    val audioTracks: List<TrackInfo> get() = tracks.filter { it.type == "audio" }
    val subtitleTracks: List<TrackInfo> get() = tracks.filter { it.type == "sub" }
    val progress: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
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
    fun setAnime4KPreset(preset: Anime4KPreset)
    fun selectAudioTrack(id: Int)
    fun selectSubtitleTrack(id: Int?)
    fun loadExternalSubtitle(pathOrUri: String)
    fun setSubtitleDelay(seconds: Double)
    fun setAudioDelay(seconds: Double)
    fun setStatsOverlay(enabled: Boolean)
    fun frameStepForward()
    fun setRecovering(active: Boolean, message: String? = null)
    fun release()
}
