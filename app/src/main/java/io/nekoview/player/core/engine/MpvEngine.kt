package io.nekoview.player.core.engine

import android.content.Context
import android.os.Build
import android.view.Surface
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.prop
import `is`.xyz.mpv.propFlow
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Primary libmpv playback engine powered by mpv-android-lib 0.2 (Vulkan / gpu-next / libass / HTTP2).
 */
class MpvEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val shaderManager: ShaderManager,
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        PlaybackState(
            anime4KPreset = preferences.defaultAnime4K,
            showStatsHud = preferences.showStatsByDefault,
        ),
    )
    override val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val mpv: MPV
    private val voInUse: String = if (preferences.useGpuNext) "gpu-next" else "gpu"
    private var hasSurface = false
    private var pendingLoad: PendingLoad? = null
    private var savedVid: String? = null
    private var pollJob: Job? = null
    private var lastEndWasError = false
    private var currentTitle: String = ""
    private var statsEnabled = false

    private data class PendingLoad(
        val uri: String,
        val title: String,
        val startPositionMs: Long,
        val stream: PlaybackStream?,
    )

    init {
        Utils.copyAssets(context)
        mpv = MPV(context)
        mpv.setConfigDir(context.filesDir.path)
        mpv.setCacheDir(context.cacheDir.path)
        initOptions()
        observeMpv()
        startMetadataPoller()
    }

    private fun initOptions() {
        mpv.setOptionString("vo", voInUse)
        mpv.setOptionString("profile", "fast")
        mpv.setOptionString("hwdec", if (preferences.useHardwareDecoding) "auto" else "no")
        mpv.setOptionString("force-window", "no")
        mpv.setPropertyBoolean("keep-open", true)
        mpv.setPropertyBoolean("input-default-bindings", false)
        mpv.setOptionString("msg-level", "all=warn")

        // TLS & HTTP resilience for cloud drive streams
        mpv.setOptionString("tls-verify", "yes")
        mpv.setOptionString("tls-ca-file", "${context.filesDir.path}/cacert.pem")
        mpv.setOptionString("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5")

        // Balanced mobile demuxer buffer (64MB forward / 32MB back)
        val forwardMb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) 64 else 32
        mpv.setOptionString("demuxer-max-bytes", "${forwardMb * 1024 * 1024}")
        mpv.setOptionString("demuxer-max-back-bytes", "${32 * 1024 * 1024}")
        mpv.setOptionString("cache", "yes")

        // Full ASS/SSA fidelity + custom font directory support
        mpv.setOptionString("sub-ass-override", "no")
        mpv.setOptionString("sub-ass-vsfilter-aspect-compat", "yes")
        mpv.setOptionString("slang", preferences.preferredSubLang)
        mpv.setOptionString("alang", preferences.preferredAudioLang)
        val fontDir = preferences.customFontsDir.ifBlank { "${context.cacheDir.path}/fonts/" }
        mpv.setOptionString("sub-fonts-dir", fontDir)

        // Workaround for upstream mpv film-grain stability on some mobile GPUs
        mpv.setOptionString("vd-lavc-film-grain", "cpu")
        mpv.setOptionString("audio-pitch-correction", "yes")

        // Apply initial Anime4K shader chain if configured
        val chain = shaderManager.resolveShaderChain(preferences.defaultAnime4K)
        if (chain.isNotEmpty()) {
            mpv.setOptionString("glsl-shaders", chain)
        }
        if (preferences.showStatsByDefault) {
            setStatsOverlay(true)
        }
    }

    private fun observeMpv() {
        mpv.propFlow<Boolean>("pause")
            .onEach { isPaused ->
                if (isPaused == null) return@onEach
                _state.update { current ->
                    if (current.phase == EnginePhase.ERROR || current.phase == EnginePhase.RECOVERING) {
                        current
                    } else {
                        current.copy(phase = if (isPaused) EnginePhase.PAUSED else EnginePhase.PLAYING)
                    }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Boolean>("paused-for-cache")
            .onEach { buffering ->
                if (buffering == true) {
                    _state.update { it.copy(phase = EnginePhase.BUFFERING) }
                } else if (buffering == false) {
                    val isPaused = mpv.prop["pause"] ?: false
                    _state.update { it.copy(phase = if (isPaused) EnginePhase.PAUSED else EnginePhase.PLAYING) }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Long>("time-pos")
            .onEach { sec ->
                if (sec != null) {
                    _state.update { it.copy(positionMs = (sec * 1000L).coerceAtLeast(0L)) }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Long>("duration")
            .onEach { sec ->
                if (sec != null) {
                    _state.update { it.copy(durationMs = (sec * 1000L).coerceAtLeast(0L)) }
                }
            }
            .launchIn(scope)

        mpv.eventFlow
            .onEach { (eventId, _) ->
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                        lastEndWasError = false
                        _state.update { it.copy(phase = EnginePhase.PREPARING, errorMessage = null) }
                    }
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                        refreshTracks()
                        val pending = pendingLoad
                        if (pending != null && pending.startPositionMs > 2_000L) {
                            seekTo(pending.startPositionMs, exact = false)
                        }
                        pendingLoad = null
                        val isPaused = mpv.prop["pause"] ?: false
                        _state.update {
                            it.copy(
                                phase = if (isPaused) EnginePhase.PAUSED else EnginePhase.PLAYING,
                                isRecoveringStream = false,
                                errorMessage = null,
                            )
                        }
                    }
                    MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                        val pos = _state.value.positionMs
                        val dur = _state.value.durationMs
                        if (dur > 0L && pos < dur - 5_000L && !_state.value.isRecoveringStream) {
                            lastEndWasError = true
                            onUnexpectedStreamEnd(pos)
                        } else if (!lastEndWasError) {
                            _state.update { it.copy(phase = EnginePhase.ENDED) }
                        }
                    }
                }
            }
            .launchIn(scope)
    }

    private fun startMetadataPoller() {
        pollJob = scope.launch {
            while (isActive) {
                delay(750L)
                val hw = mpv.getPropertyString("hwdec-current").orEmpty()
                val w = mpv.getPropertyInt("width") ?: 0
                val h = mpv.getPropertyInt("height") ?: 0
                val fps = mpv.getPropertyDouble("estimated-vf-fps")
                    ?: mpv.getPropertyDouble("container-fps")
                    ?: 0.0
                val bufferedSec = mpv.getPropertyDouble("demuxer-cache-time") ?: 0.0
                val posMs = ((mpv.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong()
                val durMs = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong()
                _state.update {
                    it.copy(
                        hwdecActive = hw,
                        videoWidth = w,
                        videoHeight = h,
                        videoFps = fps,
                        bufferedMs = (bufferedSec * 1000.0).toLong().coerceAtLeast(0L),
                        positionMs = if (posMs > 0L) posMs else it.positionMs,
                        durationMs = if (durMs > 0L) durMs else it.durationMs,
                    )
                }
            }
        }
    }

    override fun attachSurface(surface: Surface) {
        hasSurface = true
        mpv.attachSurface(surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", voInUse)
        savedVid?.let { mpv.setPropertyString("vid", it) }
        savedVid = null
        pendingLoad?.let { loadNow(it) }
    }

    override fun resizeSurface(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            mpv.setPropertyString("android-surface-size", "${width}x$height")
        }
    }

    override fun detachSurface() {
        savedVid = mpv.getPropertyString("vid")
        mpv.setPropertyString("vid", "no")
        hasSurface = false
        mpv.setPropertyString("vo", "null")
        mpv.setPropertyString("force-window", "no")
        mpv.detachSurface()
    }

    override fun load(
        uri: String,
        title: String,
        startPositionMs: Long,
        streamHeaders: PlaybackStream?,
    ) {
        currentTitle = title
        val req = PendingLoad(uri, title, startPositionMs, streamHeaders)
        pendingLoad = req
        _state.update {
            it.copy(
                phase = EnginePhase.PREPARING,
                title = title,
                positionMs = startPositionMs,
                errorMessage = null,
            )
        }
        if (hasSurface) {
            loadNow(req)
        }
    }

    private fun loadNow(req: PendingLoad) {
        req.stream?.let(::setStreamHeaders)
        mpv.command("loadfile", req.uri)
    }

    override fun setStreamHeaders(stream: PlaybackStream) {
        stream.userAgent?.takeIf { it.isNotBlank() }?.let {
            mpv.setPropertyString("user-agent", it)
        }
        val fields = stream.headers.entries.joinToString(",") { (k, v) -> "$k: $v" }
        if (fields.isNotBlank()) {
            mpv.setPropertyString("http-header-fields", fields)
        }
    }

    override fun play() {
        mpv.prop("pause", false)
    }

    override fun pause() {
        mpv.prop("pause", true)
    }

    override fun togglePlayPause() {
        val currentlyPaused = mpv.prop["pause"] ?: true
        mpv.prop("pause", !currentlyPaused)
    }

    override fun seekTo(positionMs: Long, exact: Boolean) {
        val targetSec = (positionMs.coerceAtLeast(0L) / 1000.0)
        mpv.command("seek", targetSec.toString(), if (exact) "absolute+exact" else "absolute")
        _state.update { it.copy(positionMs = positionMs.coerceAtLeast(0L)) }
    }

    override fun seekBy(deltaMs: Long) {
        val target = (_state.value.positionMs + deltaMs).coerceAtLeast(0L)
        val clamped = if (_state.value.durationMs > 0L) target.coerceAtMost(_state.value.durationMs) else target
        mpv.command("seek", (deltaMs / 1000.0).toString(), "relative")
        _state.update { it.copy(positionMs = clamped) }
    }

    override fun setSpeed(speed: Double) {
        val safe = speed.coerceIn(0.25, 4.0)
        mpv.setPropertyString("speed", safe.toString())
        _state.update { it.copy(speed = safe) }
    }

    override fun setAspectMode(mode: AspectMode) {
        when (mode) {
            AspectMode.FIT -> {
                mpv.setPropertyString("panscan", "0")
                mpv.setPropertyString("video-unscaled", "no")
                mpv.setPropertyString("keepaspect", "yes")
            }
            AspectMode.FILL -> {
                mpv.setPropertyString("keepaspect", "yes")
                mpv.setPropertyString("video-unscaled", "no")
                mpv.setPropertyString("panscan", "1.0")
            }
            AspectMode.STRETCH -> {
                mpv.setPropertyString("panscan", "0")
                mpv.setPropertyString("video-unscaled", "no")
                mpv.setPropertyString("keepaspect", "no")
            }
            AspectMode.ORIGINAL -> {
                mpv.setPropertyString("panscan", "0")
                mpv.setPropertyString("keepaspect", "yes")
                mpv.setPropertyString("video-unscaled", "yes")
            }
        }
        _state.update { it.copy(aspectMode = mode) }
    }

    override fun setAnime4KPreset(preset: Anime4KPreset) {
        val chain = shaderManager.resolveShaderChain(preset)
        if (chain.isEmpty()) {
            mpv.command("change-list", "glsl-shaders", "clr", "")
        } else {
            mpv.setPropertyString("glsl-shaders", chain)
        }
        _state.update { it.copy(anime4KPreset = preset) }
    }

    override fun selectAudioTrack(id: Int) {
        mpv.setPropertyString("aid", id.toString())
        refreshTracks()
    }

    override fun selectSubtitleTrack(id: Int?) {
        mpv.setPropertyString("sid", id?.toString() ?: "no")
        refreshTracks()
    }

    override fun loadExternalSubtitle(pathOrUri: String) {
        mpv.command("sub-add", pathOrUri, "select")
        refreshTracks()
    }

    override fun setSubtitleDelay(seconds: Double) {
        mpv.setPropertyString("sub-delay", seconds.toString())
        _state.update { it.copy(subtitleDelaySec = seconds) }
    }

    override fun setAudioDelay(seconds: Double) {
        mpv.setPropertyString("audio-delay", seconds.toString())
        _state.update { it.copy(audioDelaySec = seconds) }
    }

    override fun setStatsOverlay(enabled: Boolean) {
        if (statsEnabled != enabled) {
            mpv.command("script-binding", "stats/display-stats-toggle")
            statsEnabled = enabled
        }
        _state.update { it.copy(showStatsHud = enabled) }
    }

    override fun frameStepForward() {
        mpv.command("frame-step")
    }

    override fun setRecovering(active: Boolean, message: String?) {
        _state.update {
            it.copy(
                isRecoveringStream = active,
                phase = if (active) EnginePhase.RECOVERING else it.phase,
                errorMessage = message,
            )
        }
    }

    private fun refreshTracks() {
        val count = mpv.getPropertyInt("track-list/count") ?: 0
        val parsed = mutableListOf<TrackInfo>()
        for (i in 0 until count) {
            val type = mpv.getPropertyString("track-list/$i/type").orEmpty()
            val id = mpv.getPropertyInt("track-list/$i/id") ?: continue
            val title = mpv.getPropertyString("track-list/$i/title").orEmpty()
            val lang = mpv.getPropertyString("track-list/$i/lang").orEmpty()
            val codec = mpv.getPropertyString("track-list/$i/codec").orEmpty()
            val selected = mpv.getPropertyBoolean("track-list/$i/selected") == true
            val external = mpv.getPropertyBoolean("track-list/$i/external") == true
            parsed.add(
                TrackInfo(
                    id = id,
                    type = type,
                    title = title,
                    language = lang,
                    codec = codec,
                    selected = selected,
                    isExternal = external,
                ),
            )
        }
        _state.update { it.copy(tracks = parsed) }
    }

    override fun release() {
        pollJob?.cancel()
        scope.cancel()
        mpv.close()
    }
}
