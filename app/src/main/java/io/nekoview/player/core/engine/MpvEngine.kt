package io.nekoview.player.core.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.Surface
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.prop
import `is`.xyz.mpv.propFlow
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * Pure, unit-testable video pipeline tuning presets for libmpv gpu-next / libplacebo.
 */
object MpvVideoTuning {

    fun optionsFor(
        profile: VideoQualityProfile,
        debandEnabled: Boolean,
    ): List<Pair<String, String>> = buildList {
        when (profile) {
            VideoQualityProfile.PERFORMANCE -> {
                add("scale" to "spline36")
                add("cscale" to "bilinear")
                add("dscale" to "bilinear")
                add("correct-downscaling" to "no")
                add("linear-downscaling" to "no")
                add("sigmoid-upscaling" to "no")
                add("gamut-mapping-mode" to "auto")
                add("hdr-compute-peak" to "auto")
            }
            VideoQualityProfile.BALANCED_HQ -> {
                add("scale" to "ewa_lanczos")
                add("cscale" to "catmull_rom")
                add("dscale" to "mitchell")
                add("correct-downscaling" to "yes")
                add("linear-downscaling" to "yes")
                add("sigmoid-upscaling" to "yes")
                add("gamut-mapping-mode" to "perceptual")
                add("hdr-compute-peak" to "yes")
            }
            VideoQualityProfile.REFERENCE -> {
                add("scale" to "ewa_lanczossharp")
                add("cscale" to "ewa_lanczos")
                add("dscale" to "mitchell")
                add("correct-downscaling" to "yes")
                // SSimDownscaler requires linear-downscaling=no per upstream igv specification.
                add("linear-downscaling" to "no")
                add("sigmoid-upscaling" to "yes")
                add("gamut-mapping-mode" to "perceptual")
                add("hdr-compute-peak" to "yes")
            }
        }
        // Always keep dithering enabled to eliminate 8-bit/10-bit gradient banding.
        add("dither-depth" to "auto")
        add("dither" to "fruit")

        if (debandEnabled) {
            add("deband" to "yes")
            add("deband-iterations" to "2")
            add("deband-threshold" to "42")
            add("deband-range" to "16")
            add("deband-grain" to "16")
        } else {
            add("deband" to "no")
        }
    }

    fun shouldUseSSimDownscaler(profile: VideoQualityProfile): Boolean =
        profile == VideoQualityProfile.REFERENCE

    fun hdrOptionsFor(
        mode: HdrOutputMode,
        contrastRecovery: Float = 0.35f,
    ): List<Pair<String, String>> {
        val safeRecovery = "%.2f".format(java.util.Locale.ROOT, contrastRecovery.coerceIn(0f, 1.0f))
        val common = listOf(
            // Ignore top 0.2% specular outliers / bright subtitles so dark faces never get crushed.
            "hdr-peak-percentile" to "99.8",
            "hdr-contrast-recovery" to safeRecovery,
            "hdr-contrast-smoothness" to "3.5",
        )
        val specific = when (mode) {
            HdrOutputMode.P3_BRIGHT -> listOf(
                "target-colorspace-hint" to "no",
                "target-prim" to "display-p3",
                "target-trc" to "gamma2.2",
                "target-peak" to "140",
                "tone-mapping-max-boost" to "1.5",
            )
            HdrOutputMode.P3_CINEMA -> listOf(
                "target-colorspace-hint" to "no",
                "target-prim" to "display-p3",
                "target-trc" to "gamma2.2",
                "target-peak" to "203",
                "tone-mapping-max-boost" to "1.0",
            )
            HdrOutputMode.HDR_PASSTHROUGH -> listOf(
                "target-colorspace-hint" to "yes",
                "target-colorspace-hint-mode" to "source",
                "target-prim" to "auto",
                "target-trc" to "auto",
                "target-peak" to "auto",
                "tone-mapping-max-boost" to "1.2",
            )
        }
        return specific + common
    }

    fun gpuBackendOptions(useGpuNext: Boolean, hwdecEnabled: Boolean): List<Pair<String, String>> = buildList {
        if (useGpuNext) {
            add("vo" to "gpu-next")
            add("gpu-api" to "vulkan")
            add("gpu-context" to "androidvk")
            add("hwdec" to if (hwdecEnabled) "mediacodec,mediacodec-copy" else "no")
        } else {
            add("vo" to "gpu")
            add("gpu-context" to "android")
            add("hwdec" to if (hwdecEnabled) "auto" else "no")
        }
    }
}

/**
 * Primary libmpv playback engine powered by mpv-android-lib 0.2 (Vulkan / gpu-next / libass / HTTP2).
 */
class MpvEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val shaderManager: ShaderManager,
    private val proxySpeedProvider: () -> Long = { 0L },
    private val onFileLoadedCallback: () -> Unit = {},
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        PlaybackState(
            anime4KPreset = preferences.defaultAnime4K,
            krigBilateralEnabled = preferences.enableKrigBilateral,
            frameRateTarget = preferences.frameRateTarget,
            toneMapping = preferences.toneMapping,
            hdrOutputMode = preferences.hdrOutputMode,
            hdrContrastRecovery = preferences.hdrContrastRecovery,
            videoQualityProfile = preferences.videoQualityProfile,
            debandEnabled = preferences.enableDeband,
            videoContrast = preferences.videoContrast,
            videoSaturation = preferences.videoSaturation,
            videoGamma = preferences.videoGamma,
            videoSharpen = preferences.videoSharpen,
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
    private var hasActiveFile = false
    private var expectingFileReplacement = false
    private var lastEndWasError = false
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
        MpvVideoTuning.gpuBackendOptions(
            useGpuNext = preferences.useGpuNext,
            hwdecEnabled = preferences.useHardwareDecoding,
        ).forEach { (k, v) ->
            mpv.setOptionString(k, v)
        }
        mpv.setOptionString("force-window", "no")
        mpv.setPropertyBoolean("keep-open", true)
        mpv.setPropertyBoolean("input-default-bindings", false)
        mpv.setOptionString("msg-level", "all=warn")

        // High-fidelity libplacebo / Vulkan rendering & HDR output pipeline
        mpv.setOptionString("video-sync", "audio")
        mpv.setOptionString("tone-mapping", preferences.toneMapping.id)
        MpvVideoTuning.optionsFor(
            profile = preferences.videoQualityProfile,
            debandEnabled = preferences.enableDeband,
        ).forEach { (k, v) ->
            mpv.setOptionString(k, v)
        }
        MpvVideoTuning.hdrOptionsFor(
            mode = preferences.hdrOutputMode,
            contrastRecovery = preferences.hdrContrastRecovery,
        ).forEach { (k, v) ->
            mpv.setOptionString(k, v)
        }

        // Real-time GPU color & sharpness adjustments
        if (preferences.videoContrast != 0) mpv.setOptionString("contrast", preferences.videoContrast.toString())
        if (preferences.videoSaturation != 0) mpv.setOptionString("saturation", preferences.videoSaturation.toString())
        if (preferences.videoGamma != 0) mpv.setOptionString("gamma", preferences.videoGamma.toString())
        if (preferences.videoSharpen > 0.001f) mpv.setOptionString("sharpen", preferences.videoSharpen.toString())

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

        // Full ASS/SSA fidelity rendered at native display resolution + custom font directory
        mpv.setOptionString("sub-ass-override", "no")
        mpv.setOptionString("sub-ass-vsfilter-aspect-compat", "yes")
        mpv.setOptionString("sub-fix-timing", "yes")
        mpv.setOptionString("blend-subtitles", "no")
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

        // Apply initial super-resolution / downscaler shader chain
        val chain = shaderManager.resolveShaderChain(
            preset = preferences.defaultAnime4K,
            enableKrigBilateral = preferences.enableKrigBilateral,
            enableSSimDownscaler = MpvVideoTuning.shouldUseSSimDownscaler(preferences.videoQualityProfile),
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

        mpv.propFlow<Long>("duration")
            .onEach { sec ->
                if (sec != null && sec > 0L) {
                    _state.update { it.copy(durationMs = sec * 1000L) }
                }
            }
            .launchIn(scope)

        mpv.eventFlow
            .onEach { (eventId, _) ->
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                        expectingFileReplacement = false
                        hasActiveFile = true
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
                        if (expectingFileReplacement) {
                            expectingFileReplacement = false
                            return@onEach
                        }
                        hasActiveFile = false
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
                delay(450L)
                val hw = mpv.getPropertyString("hwdec-current").orEmpty()
                val w = mpv.getPropertyInt("width") ?: 0
                val h = mpv.getPropertyInt("height") ?: 0
                val fps = mpv.getPropertyDouble("estimated-vf-fps")
                    ?: mpv.getPropertyDouble("container-fps")
                    ?: 0.0
                val bufferedSec = mpv.getPropertyDouble("demuxer-cache-duration")
                    ?: mpv.getPropertyDouble("demuxer-cache-time")
                    ?: 0.0
                val mpvCacheSpeed = mpv.getPropertyLong("cache-speed")
                    ?: mpv.getPropertyDouble("cache-speed")?.toLong()
                    ?: 0L
                val proxySpeed = proxySpeedProvider()
                val effectiveSpeed = if (proxySpeed > 0L) proxySpeed else mpvCacheSpeed
                val posMs = ((mpv.getPropertyDouble("time-pos") ?: -1.0) * 1000.0).toLong()
                val durMs = ((mpv.getPropertyDouble("duration") ?: 0.0) * 1000.0).toLong()
                _state.update {
                    it.copy(
                        hwdecActive = hw,
                        videoWidth = w,
                        videoHeight = h,
                        videoFps = fps,
                        bufferedMs = (bufferedSec * 1000.0).toLong().coerceAtLeast(0L),
                        cacheSpeedBytesPerSec = effectiveSpeed.coerceAtLeast(0L),
                        positionMs = if (posMs >= 0L) posMs else it.positionMs,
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
        val vidToRestore = savedVid?.takeIf { it.isNotBlank() && it != "no" } ?: "auto"
        mpv.setPropertyString("vid", vidToRestore)
        savedVid = null
        pendingLoad?.let { loadNow(it) }
    }

    override fun resizeSurface(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            mpv.setPropertyString("android-surface-size", "${width}x$height")
        }
    }

    override fun detachSurface() {
        val currentVid = mpv.getPropertyString("vid")
        if (!currentVid.isNullOrBlank() && currentVid != "no") {
            savedVid = currentVid
        }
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
                durationMs = 0L,
                videoWidth = 0,
                videoHeight = 0,
                videoFps = 0.0,
                errorMessage = null,
            )
        }
        if (hasSurface) {
            loadNow(req)
        }
    }

    private fun loadNow(req: PendingLoad) {
        if (hasActiveFile) {
            expectingFileReplacement = true
        }
        if (req.stream != null) {
            setStreamHeaders(req.stream)
        } else {
            clearStreamHeaders()
        }
        val playableUri = resolvePlayableUri(req.uri)
        mpv.command("loadfile", playableUri, "replace")
    }

    /**
     * Bridges Android SAF content:// URIs into libmpv's native fdclose:// protocol so
     * local videos picked via Storage Access Framework always open reliably.
     */
    private fun resolvePlayableUri(uri: String): String {
        if (!uri.startsWith("content://", ignoreCase = true)) return uri
        return runCatching {
            val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r") ?: return uri
            val fd = pfd.detachFd()
            "fdclose://$fd"
        }.getOrDefault(uri)
    }

    private fun clearStreamHeaders() {
        mpv.command("change-list", "http-header-fields", "clr", "")
        mpv.setPropertyString("user-agent", "libmpv")
    }

    override fun setStreamHeaders(stream: PlaybackStream) {
        if (!stream.userAgent.isNullOrBlank()) {
            mpv.setPropertyString("user-agent", stream.userAgent)
        } else {
            mpv.setPropertyString("user-agent", "libmpv")
        }
        // Use change-list append per header so commas inside Cookies/Referer are never split or mangled.
        mpv.command("change-list", "http-header-fields", "clr", "")
        stream.headers.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                mpv.command("change-list", "http-header-fields", "append", "$k: $v")
            }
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

    private fun applyShaderChain(
        preset: Anime4KPreset = _state.value.anime4KPreset,
        krigBilateral: Boolean = _state.value.krigBilateralEnabled,
        qualityProfile: VideoQualityProfile = _state.value.videoQualityProfile,
    ) {
        val chain = shaderManager.resolveShaderChain(
            preset = preset,
            enableKrigBilateral = krigBilateral,
            enableSSimDownscaler = MpvVideoTuning.shouldUseSSimDownscaler(qualityProfile),
            customShaderFile = preferences.customShaderPath,
        )
        if (chain.isEmpty()) {
            mpv.command("change-list", "glsl-shaders", "clr", "")
        } else {
            mpv.setPropertyString("glsl-shaders", chain)
        }
    }

    override fun setAnime4KPreset(preset: Anime4KPreset) {
        applyShaderChain(preset = preset)
        _state.update { it.copy(anime4KPreset = preset) }
    }

    override fun setKrigBilateral(enabled: Boolean) {
        applyShaderChain(krigBilateral = enabled)
        _state.update { it.copy(krigBilateralEnabled = enabled) }
    }

    override fun applyFramePacing(
        target: FrameRateTarget,
        plan: FramePacingPlan,
        actualDisplayHz: Float,
    ) {
        mpv.setPropertyString("video-sync", plan.videoSync)
        mpv.setPropertyString("interpolation", "no")
        syncDisplayFpsOverride(target, actualDisplayHz)
        _state.update {
            it.copy(
                frameRateTarget = target,
                actualDisplayHz = actualDisplayHz,
            )
        }
    }

    override fun updateObservedDisplayHz(actualDisplayHz: Float) {
        if (actualDisplayHz <= 20f) return
        val target = _state.value.frameRateTarget
        syncDisplayFpsOverride(target, actualDisplayHz)
        _state.update { it.copy(actualDisplayHz = actualDisplayHz) }
    }

    private fun syncDisplayFpsOverride(target: FrameRateTarget, displayHz: Float) {
        if (target == FrameRateTarget.OFF) {
            mpv.setPropertyString("display-fps-override", "0")
            return
        }
        val reportedMpvHz = mpv.getPropertyDouble("display-fps") ?: 0.0
        val needsOverride = displayHz > 20f && (reportedMpvHz <= 1.0 || abs(reportedMpvHz - displayHz) > 0.5)
        if (needsOverride) {
            mpv.setPropertyString("display-fps-override", displayHz.toDouble().toString())
        } else {
            mpv.setPropertyString("display-fps-override", "0")
        }
    }

    override fun setToneMapping(mode: ToneMappingMode) {
        mpv.setPropertyString("tone-mapping", mode.id)
        _state.update { it.copy(toneMapping = mode) }
    }

    override fun setHdrOutputMode(mode: HdrOutputMode) {
        MpvVideoTuning.hdrOptionsFor(mode, _state.value.hdrContrastRecovery).forEach { (k, v) ->
            mpv.setPropertyString(k, v)
        }
        _state.update { it.copy(hdrOutputMode = mode) }
    }

    override fun setHdrContrastRecovery(value: Float) {
        val safe = value.coerceIn(0f, 1.0f)
        mpv.setPropertyString("hdr-contrast-recovery", "%.2f".format(java.util.Locale.ROOT, safe))
        _state.update { it.copy(hdrContrastRecovery = safe) }
    }

    override fun setVideoQualityProfile(profile: VideoQualityProfile) {
        val deband = _state.value.debandEnabled
        MpvVideoTuning.optionsFor(profile, deband).forEach { (k, v) ->
            mpv.setPropertyString(k, v)
        }
        applyShaderChain(qualityProfile = profile)
        _state.update { it.copy(videoQualityProfile = profile) }
    }

    override fun setDeband(enabled: Boolean) {
        MpvVideoTuning.optionsFor(_state.value.videoQualityProfile, enabled)
            .filter { (k, _) -> k.startsWith("deband") }
            .forEach { (k, v) -> mpv.setPropertyString(k, v) }
        _state.update { it.copy(debandEnabled = enabled) }
    }

    override fun setVideoContrast(value: Int) {
        val safe = value.coerceIn(-25, 25)
        mpv.setPropertyString("contrast", safe.toString())
        _state.update { it.copy(videoContrast = safe) }
    }

    override fun setVideoSaturation(value: Int) {
        val safe = value.coerceIn(-25, 25)
        mpv.setPropertyString("saturation", safe.toString())
        _state.update { it.copy(videoSaturation = safe) }
    }

    override fun setVideoGamma(value: Int) {
        val safe = value.coerceIn(-25, 25)
        mpv.setPropertyString("gamma", safe.toString())
        _state.update { it.copy(videoGamma = safe) }
    }

    override fun setVideoSharpen(value: Float) {
        val safe = value.coerceIn(0f, 1.0f)
        mpv.setPropertyString("sharpen", safe.toString())
        _state.update { it.copy(videoSharpen = safe) }
    }

    override fun resetVideoColor() {
        mpv.setPropertyString("contrast", "0")
        mpv.setPropertyString("saturation", "0")
        mpv.setPropertyString("gamma", "0")
        mpv.setPropertyString("sharpen", "0")
        _state.update {
            it.copy(
                videoContrast = 0,
                videoSaturation = 0,
                videoGamma = 0,
                videoSharpen = 0f,
            )
        }
    }

    override fun setHardwareDecoding(enabled: Boolean) {
        val hwValue = if (!enabled) "no" else if (preferences.useGpuNext) "mediacodec,mediacodec-copy" else "auto"
        mpv.setPropertyString("hwdec", hwValue)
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
        if (pathOrUri.startsWith("content://", ignoreCase = true)) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    copyContentSubtitleToCache(Uri.parse(pathOrUri))
                } ?: return@launch
                addSubtitleDirect(copied.first, title ?: copied.second)
            }
        } else {
            addSubtitleDirect(pathOrUri, title)
        }
    }

    private fun addSubtitleDirect(path: String, title: String?) {
        if (!title.isNullOrBlank()) {
            mpv.command("sub-add", path, "select", title)
        } else {
            mpv.command("sub-add", path, "select")
        }
        refreshTracks()
    }

    private fun copyContentSubtitleToCache(uri: Uri): Pair<String, String?>? = runCatching {
        val displayName = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        val ext = displayName?.substringAfterLast('.', "")?.lowercase()?.takeIf { it.length in 2..5 } ?: "ass"
        val subDir = File(context.cacheDir, "subs").apply { mkdirs() }
        val target = File(subDir, "local_${uri.toString().hashCode().toUInt().toString(16)}.$ext")
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_SUBTITLE_BYTES) break
                    output.write(buf, 0, n)
                }
            }
        } ?: return null
        if (target.length() <= 0L) return null
        target.absolutePath to displayName
    }.getOrNull()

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

    companion object {
        private const val MAX_SUBTITLE_BYTES = 10L * 1024L * 1024L
    }
}
