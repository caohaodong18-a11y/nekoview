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
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import java.io.File
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Primary libmpv playback engine powered by mpv-android-lib 0.2 (Vulkan / gpu-next / libass / HTTP2).
 */
class MpvEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val shaderManager: ShaderManager,
    private val onFileLoadedCallback: () -> Unit = {},
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        PlaybackState(
            anime4KPreset = preferences.defaultAnime4K,
            krigBilateralEnabled = preferences.enableKrigBilateral,
            frameRateTarget = preferences.frameRateTarget,
            svpAvailable = SvpBridge.isAvailable,
            toneMapping = preferences.toneMapping,
            nightAudioBoost = preferences.nightAudioBoost,
            hwdecEnabled = preferences.useHardwareDecoding,
            subtitleScale = preferences.subtitleScale,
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
    private var statsEnabled = false

    private data class PendingLoad(
        val uri: String,
        val title: String,
        val startPositionMs: Long,
        val stream: PlaybackStream?,
    )

    init {
        val svpReady = SvpBridge.initialize(context)
        if (svpReady) {
            _state.update { it.copy(svpAvailable = true) }
        }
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

        // Smooth frame pacing & HDR / Display P3 wide-gamut tone mapping (ideal for OLED/144Hz tablets)
        mpv.setOptionString("video-sync", "audio")
        mpv.setOptionString("target-colorspace-hint", "yes")
        mpv.setOptionString("hdr-compute-peak", "auto")
        mpv.setOptionString("tone-mapping", preferences.toneMapping.id)

        // Persistent GPU shader cache avoids recompiling FSRCNNX/Anime4K on every launch
        val shaderCacheDir = File(context.cacheDir, "gpu-shaders").apply { mkdirs() }
        mpv.setOptionString("gpu-shader-cache", "yes")
        mpv.setOptionString("gpu-shader-cache-dir", shaderCacheDir.absolutePath)

        // Fast-start network & cloud drive streaming tuning (show first frame ASAP)
        mpv.setOptionString("ytdl", "no")
        mpv.setOptionString("network-timeout", "15")
        mpv.setOptionString("tls-verify", "yes")
        val caFile = File(context.filesDir, "cacert.pem")
        if (caFile.exists() && caFile.length() > 0L) {
            mpv.setOptionString("tls-ca-file", caFile.absolutePath)
        }
        mpv.setOptionString("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=3")
        mpv.setOptionString("demuxer-lavf-probesize", "1048576")
        mpv.setOptionString("demuxer-lavf-analyzeduration", "1.5")

        // Responsive demuxer cache: start playing immediately, keep 30s ahead in RAM
        val forwardMb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) 64 else 32
        mpv.setOptionString("cache", "yes")
        mpv.setOptionString("cache-pause-initial", "no")
        mpv.setOptionString("cache-pause-wait", "1")
        mpv.setOptionString("demuxer-seekable-cache", "yes")
        mpv.setOptionString("demuxer-readahead-secs", "30")
        mpv.setOptionString("demuxer-max-bytes", "${forwardMb * 1024 * 1024}")
        mpv.setOptionString("demuxer-max-back-bytes", "${24 * 1024 * 1024}")

        // Full ASS/SSA fidelity + custom font directory support
        mpv.setOptionString("sub-ass-override", "no")
        mpv.setOptionString("sub-ass-vsfilter-aspect-compat", "yes")
        mpv.setOptionString("sub-scale", preferences.subtitleScale.toString())
        mpv.setOptionString("slang", preferences.preferredSubLang)
        mpv.setOptionString("alang", preferences.preferredAudioLang)
        val fontDir = preferences.customFontsDir.ifBlank { "${context.cacheDir.path}/fonts/" }
        mpv.setOptionString("sub-fonts-dir", fontDir)

        // Workaround for upstream mpv film-grain stability on some mobile GPUs
        mpv.setOptionString("vd-lavc-film-grain", "cpu")
        mpv.setOptionString("audio-pitch-correction", "yes")

        if (preferences.nightAudioBoost) {
            applyNightAudioFilter(true)
        }

        // Apply initial super-resolution shader chain if configured
        val chain = shaderManager.resolveShaderChain(
            preset = preferences.defaultAnime4K,
            enableKrigBilateral = preferences.enableKrigBilateral,
            customShaderFile = preferences.customShaderPath,
        )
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
                        onFileLoadedCallback()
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
                delay(700L)
                val hw = mpv.getPropertyString("hwdec-current").orEmpty()
                val w = mpv.getPropertyInt("width") ?: 0
                val h = mpv.getPropertyInt("height") ?: 0
                val fps = mpv.getPropertyDouble("estimated-vf-fps")
                    ?: mpv.getPropertyDouble("container-fps")
                    ?: 0.0
                val bufferedSec = mpv.getPropertyDouble("demuxer-cache-duration")
                    ?: mpv.getPropertyDouble("demuxer-cache-time")
                    ?: 0.0
                val cacheSpeed = mpv.getPropertyLong("cache-speed")
                    ?: mpv.getPropertyDouble("cache-speed")?.toLong()
                    ?: 0L
                val posMs = ((mpv.getPropertyDouble("time-pos") ?: 0.0) * 1000.0).toLong()
                val durMs = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong()
                _state.update {
                    it.copy(
                        hwdecActive = hw,
                        videoWidth = w,
                        videoHeight = h,
                        videoFps = fps,
                        bufferedMs = (bufferedSec * 1000.0).toLong().coerceAtLeast(0L),
                        cacheSpeedBytesPerSec = cacheSpeed.coerceAtLeast(0L),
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
        // Pass headers safely; replace stray commas inside values so mpv doesn't split a Cookie header.
        val fields = stream.headers.entries.joinToString(",") { (k, v) ->
            val safeVal = v.replace(",", "%2C")
            "$k: $safeVal"
        }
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
        mpv.setPropertyString("video-zoom", "0")
        _state.update { it.copy(aspectMode = mode, videoZoom = 0.0) }
    }

    override fun setVideoZoom(zoomLog2: Double) {
        val clamped = zoomLog2.coerceIn(-0.5, 2.0)
        mpv.setPropertyString("video-zoom", clamped.toString())
        _state.update { it.copy(videoZoom = clamped) }
    }

    override fun setAnime4KPreset(preset: Anime4KPreset) {
        val chain = shaderManager.resolveShaderChain(
            preset = preset,
            enableKrigBilateral = _state.value.krigBilateralEnabled,
            customShaderFile = preferences.customShaderPath,
        )
        if (chain.isEmpty()) {
            mpv.command("change-list", "glsl-shaders", "clr", "")
        } else {
            mpv.setPropertyString("glsl-shaders", chain)
        }
        _state.update { it.copy(anime4KPreset = preset) }
    }

    override fun setKrigBilateral(enabled: Boolean) {
        val chain = shaderManager.resolveShaderChain(
            preset = _state.value.anime4KPreset,
            enableKrigBilateral = enabled,
            customShaderFile = preferences.customShaderPath,
        )
        if (chain.isEmpty()) {
            mpv.command("change-list", "glsl-shaders", "clr", "")
        } else {
            mpv.setPropertyString("glsl-shaders", chain)
        }
        _state.update { it.copy(krigBilateralEnabled = enabled) }
    }

    override fun applyFramePacing(
        target: FrameRateTarget,
        plan: FramePacingPlan,
        actualDisplayHz: Float,
    ) {
        mpv.setPropertyString("video-sync", plan.videoSync)
        mpv.setPropertyString("interpolation", "no")
        // Only override display-fps when our requested physical Hz was honored or diverges slightly.
        val reportedMpvHz = mpv.getPropertyDouble("display-fps") ?: 0.0
        val effectiveHz = when {
            actualDisplayHz > 20f && (reportedMpvHz <= 1.0 || kotlin.math.abs(reportedMpvHz - actualDisplayHz) > 1.5) ->
                actualDisplayHz.toDouble()
            else -> null
        }
        if (effectiveHz != null) {
            mpv.setPropertyString("display-fps-override", effectiveHz.toString())
        } else {
            mpv.setPropertyString("display-fps-override", "0")
        }
        _state.update {
            it.copy(
                frameRateTarget = target,
                actualDisplayHz = actualDisplayHz,
            )
        }
    }

    override fun setSvpPreset(preset: SvpPreset) {
        if (!SvpBridge.isAvailable && preset != SvpPreset.OFF) return
        runCatching { mpv.command("vf", "remove", "@svp") }
        if (preset == SvpPreset.OFF) {
            mpv.setPropertyString("hwdec", if (_state.value.hwdecEnabled) "auto" else "no")
            _state.update { it.copy(svpPreset = SvpPreset.OFF) }
            return
        }
        val scriptPath = SvpBridge.writeScript(preset) ?: return
        if (_state.value.hwdecEnabled) {
            mpv.setPropertyString("hwdec", "auto-copy")
        }
        mpv.command("vf", "add", "@svp:vapoursynth=$scriptPath:buffered-frames=4:concurrent-frames=4")
        _state.update { it.copy(svpPreset = preset) }
    }

    override fun setToneMapping(mode: ToneMappingMode) {
        mpv.setPropertyString("tone-mapping", mode.id)
        _state.update { it.copy(toneMapping = mode) }
    }

    override fun setHardwareDecoding(enabled: Boolean) {
        mpv.setPropertyString("hwdec", if (enabled) "auto" else "no")
        _state.update { it.copy(hwdecEnabled = enabled) }
    }

    override fun setNightAudioBoost(enabled: Boolean) {
        applyNightAudioFilter(enabled)
        _state.update { it.copy(nightAudioBoost = enabled) }
    }

    private fun applyNightAudioFilter(enabled: Boolean) {
        if (enabled) {
            // Dynamic range compression: lifts quiet dialogue while taming sudden loud explosions.
            mpv.setPropertyString("af", "acompressor=ratio=4:threshold=-20dB:attack=15:release=180:makeup=2")
        } else {
            mpv.setPropertyString("af", "")
        }
    }

    override fun selectAudioTrack(id: Int) {
        mpv.setPropertyString("aid", id.toString())
        refreshTracks()
    }

    override fun selectSubtitleTrack(id: Int?) {
        mpv.setPropertyString("sid", id?.toString() ?: "no")
        refreshTracks()
    }

    override fun loadExternalSubtitle(pathOrUri: String, title: String?) {
        if (!title.isNullOrBlank()) {
            mpv.command("sub-add", pathOrUri, "select", title)
        } else {
            mpv.command("sub-add", pathOrUri, "select")
        }
        refreshTracks()
    }

    override fun setSubtitleDelay(seconds: Double) {
        mpv.setPropertyString("sub-delay", seconds.toString())
        _state.update { it.copy(subtitleDelaySec = seconds) }
    }

    override fun setSubtitleScale(scale: Double) {
        val safe = scale.coerceIn(0.5, 2.0)
        mpv.setPropertyString("sub-scale", safe.toString())
        _state.update { it.copy(subtitleScale = safe) }
    }

    override fun setSubtitlePos(pos: Int) {
        val safe = pos.coerceIn(60, 120)
        mpv.setPropertyString("sub-pos", safe.toString())
        _state.update { it.copy(subtitlePos = safe) }
    }

    override fun setAudioDelay(seconds: Double) {
        mpv.setPropertyString("audio-delay", seconds.toString())
        _state.update { it.copy(audioDelaySec = seconds) }
    }

    override fun cycleAbLoop() {
        val cur = _state.value
        when {
            cur.abLoopA == null -> {
                val aSec = cur.positionMs / 1000.0
                mpv.setPropertyString("ab-loop-a", aSec.toString())
                _state.update { it.copy(abLoopA = cur.positionMs, abLoopB = null) }
            }
            cur.abLoopB == null -> {
                val bSec = cur.positionMs / 1000.0
                mpv.setPropertyString("ab-loop-b", bSec.toString())
                _state.update { it.copy(abLoopB = cur.positionMs) }
            }
            else -> {
                mpv.setPropertyString("ab-loop-a", "no")
                mpv.setPropertyString("ab-loop-b", "no")
                _state.update { it.copy(abLoopA = null, abLoopB = null) }
            }
        }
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
