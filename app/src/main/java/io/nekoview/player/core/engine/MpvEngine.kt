package io.nekoview.player.core.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.view.Display
import android.view.Surface
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.Utils
import `is`.xyz.mpv.prop
import `is`.xyz.mpv.propFlow
import io.nekoview.player.core.cloud.PlaybackStream
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

enum class EffectiveDeband {
    OFF,
    LIGHT_1PASS,
    STRONG_2PASS,
}

enum class InverseHdrRoute(val label: String) {
    /** Android 14+/15+ EDR displays with real hdrSdrRatio >= 1.35x (OLED / local-dimming HDR). */
    EDR_PQ("EDR·PQ"),
    /** Hardware HDR displays supporting HLG without per-layer hdrSdrRatio (e.g. 900 nit HBM HDR LCD). */
    HARDWARE_HLG("硬件·HLG"),
    /** Rare HDR displays exposing HDR10/PQ only without HLG or EDR ratio. */
    HARDWARE_PQ("硬件·PQ"),
    /** Non-HDR displays: stay in Display P3 SDR without sending raw PQ/HLG signals. */
    P3_FALLBACK("P3·直出"),
}

data class DisplayHdrProfile(
    val supportsHdr: Boolean = false,
    val supportsPq: Boolean = false,
    val supportsHlg: Boolean = false,
    val maxLuminanceNits: Float = 0f,
    val hdrSdrRatioAvailable: Boolean = false,
    val hdrSdrRatio: Float = 1.0f,
) {
    fun resolveInverseHdrRoute(): InverseHdrRoute = when {
        !supportsHdr -> InverseHdrRoute.P3_FALLBACK
        supportsPq && hdrSdrRatioAvailable && hdrSdrRatio.isFinite() && hdrSdrRatio >= 1.35f ->
            InverseHdrRoute.EDR_PQ
        supportsHlg -> InverseHdrRoute.HARDWARE_HLG
        supportsPq -> InverseHdrRoute.HARDWARE_PQ
        else -> InverseHdrRoute.P3_FALLBACK
    }

    fun resolvedInverseHdrPeakNits(): Int = when (resolveInverseHdrRoute()) {
        InverseHdrRoute.EDR_PQ -> (203f * hdrSdrRatio).toInt().coerceIn(350, 800)
        InverseHdrRoute.HARDWARE_HLG -> {
            val reported = if (maxLuminanceNits.isFinite() && maxLuminanceNits >= 300f) maxLuminanceNits else 600f
            reported.toInt().coerceIn(450, 800)
        }
        InverseHdrRoute.HARDWARE_PQ -> {
            val reported = if (maxLuminanceNits.isFinite() && maxLuminanceNits >= 300f) maxLuminanceNits else 500f
            reported.toInt().coerceIn(400, 700)
        }
        InverseHdrRoute.P3_FALLBACK -> 203
    }

    val requiresHdrWindow: Boolean
        get() = resolveInverseHdrRoute() != InverseHdrRoute.P3_FALLBACK

    fun summaryLabel(): String = when (resolveInverseHdrRoute()) {
        InverseHdrRoute.EDR_PQ ->
            "EDR 逐层 HDR 屏 · PQ %.1fx (%d nit)".format(java.util.Locale.ROOT, hdrSdrRatio, resolvedInverseHdrPeakNits())
        InverseHdrRoute.HARDWARE_HLG ->
            "硬件 HDR 屏 · HLG 高亮通道 (%d+ nit)".format(java.util.Locale.ROOT, resolvedInverseHdrPeakNits())
        InverseHdrRoute.HARDWARE_PQ ->
            "硬件 HDR10 屏 · PQ 通道 (%d nit)".format(java.util.Locale.ROOT, resolvedInverseHdrPeakNits())
        InverseHdrRoute.P3_FALLBACK ->
            "标准广色域屏 · P3 安全直出"
    }

    companion object {
        val UNKNOWN_SDR = DisplayHdrProfile()

        fun fromDisplay(display: Display?): DisplayHdrProfile {
            if (display == null) return UNKNOWN_SDR
            val caps = runCatching { display.hdrCapabilities }.getOrNull()
            val supportedTypes = buildSet {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching { display.mode.supportedHdrTypes }.getOrNull()?.forEach { add(it) }
                }
                @Suppress("DEPRECATION")
                caps?.supportedHdrTypes?.forEach { add(it) }
            }
            val supportsPq = Display.HdrCapabilities.HDR_TYPE_HDR10 in supportedTypes ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in supportedTypes)
            val supportsHlg = Display.HdrCapabilities.HDR_TYPE_HLG in supportedTypes
            val isHdr = runCatching { display.isHdr }.getOrDefault(false) || supportedTypes.isNotEmpty()
            val maxLum = caps?.desiredMaxLuminance?.takeIf { it.isFinite() && it > 0f } ?: 0f
            val ratioAvail = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                runCatching { display.isHdrSdrRatioAvailable }.getOrDefault(false)
            val ratio = if (ratioAvail && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { display.hdrSdrRatio }.getOrDefault(1.0f)
                    .takeIf { it.isFinite() && it >= 1.0f } ?: 1.0f
            } else {
                1.0f
            }
            return DisplayHdrProfile(
                supportsHdr = isHdr,
                supportsPq = supportsPq,
                supportsHlg = supportsHlg,
                maxLuminanceNits = maxLum,
                hdrSdrRatioAvailable = ratioAvail,
                hdrSdrRatio = ratio,
            )
        }
    }
}

/**
 * Pure, unit-testable video pipeline tuning presets for libmpv gpu-next / libplacebo.
 */
object MpvVideoTuning {

    fun optionsFor(
        profile: VideoQualityProfile,
        effectiveDeband: EffectiveDeband,
        usesCustomChromaShader: Boolean = false,
    ): List<Pair<String, String>> = buildList {
        when (profile) {
            VideoQualityProfile.PERFORMANCE -> {
                add("scale" to "spline36")
                add("cscale" to "bilinear")
                add("dscale" to "hermite")
                add("correct-downscaling" to "yes")
                add("linear-downscaling" to "yes")
                add("sigmoid-upscaling" to "no")
                add("gamut-mapping-mode" to "auto")
                add("hdr-compute-peak" to "auto")
            }
            VideoQualityProfile.BALANCED_HQ -> {
                // 1D separable spline36 saves ~70% texture bandwidth vs 2D ewa_lanczos while
                // SSimDownscaler preserves 4K->3K and 2x->3K micro-contrast with linear-downscaling=no.
                add("scale" to "spline36")
                add("cscale" to "catmull_rom")
                add("dscale" to "mitchell")
                add("correct-downscaling" to "yes")
                add("linear-downscaling" to "no")
                add("sigmoid-upscaling" to "yes")
                add("gamut-mapping-mode" to "perceptual")
                add("hdr-compute-peak" to "yes")
            }
            VideoQualityProfile.REFERENCE -> {
                add("scale" to "ewa_lanczossharp")
                // Keep 1D separable chroma fallback (spline36) even when CfL/Krig is off to avoid 4K 2D EWA stalls.
                add("cscale" to if (usesCustomChromaShader) "catmull_rom" else "spline36")
                add("dscale" to "mitchell")
                add("correct-downscaling" to "yes")
                // SSimDownscaler requires linear-downscaling=no per upstream igv specification.
                add("linear-downscaling" to "no")
                add("sigmoid-upscaling" to "yes")
                add("gamut-mapping-mode" to "perceptual")
                add("hdr-compute-peak" to "yes")
            }
        }
        // Keep zero-overhead blue-noise fruit dithering across all tiers:
        // compute-based error-diffusion (sierra-lite) breaks Adreno TBDR tile merging and causes severe 4K frame drops
        // with virtually indistinguishable quality at 300+ PPI.
        add("dither-depth" to "auto")
        add("dither" to "fruit")
        addAll(debandOptionsFor(effectiveDeband))
    }

    fun debandOptionsFor(effectiveDeband: EffectiveDeband): List<Pair<String, String>> = when (effectiveDeband) {
        EffectiveDeband.OFF -> listOf("deband" to "no")
        EffectiveDeband.LIGHT_1PASS -> listOf(
            "deband" to "yes",
            "deband-iterations" to "1",
            "deband-threshold" to "35",
            "deband-range" to "16",
            "deband-grain" to "12",
        )
        EffectiveDeband.STRONG_2PASS -> listOf(
            "deband" to "yes",
            "deband-iterations" to "2",
            "deband-threshold" to "42",
            "deband-range" to "16",
            "deband-grain" to "16",
        )
    }

    fun resolveEffectiveDeband(
        mode: DebandMode,
        bitDepth: Int,
        isHdrContent: Boolean = false,
        is10BitEncoded: Boolean = false,
    ): EffectiveDeband = when (mode) {
        DebandMode.OFF -> EffectiveDeband.OFF
        DebandMode.ON -> EffectiveDeband.STRONG_2PASS
        DebandMode.AUTO -> if (bitDepth >= 10 || isHdrContent || is10BitEncoded) {
            EffectiveDeband.OFF
        } else {
            EffectiveDeband.LIGHT_1PASS
        }
    }

    /**
     * Detects 10-bit/12-bit encoded source profiles even when mediacodec-copy falls back to 8-bit nv12.
     */
    fun is10BitCodecProfile(videoCodec: String?, videoFormat: String? = null): Boolean {
        val text = listOfNotNull(videoCodec, videoFormat)
            .joinToString(" ")
            .lowercase(java.util.Locale.ROOT)
        if (text.isBlank()) return false
        return text.contains("main 10") ||
            text.contains("main10") ||
            text.contains("high 10") ||
            text.contains("high10") ||
            text.contains("profile 2") ||
            text.contains("profile 3") ||
            text.contains("10-bit") ||
            text.contains("10bit") ||
            text.contains("12-bit") ||
            text.contains("12bit") ||
            text.contains("rext")
    }

    fun parseBitDepth(pixelFormat: String?, hwPixelFormat: String?): Int {
        val candidates = listOfNotNull(hwPixelFormat, pixelFormat)
            .map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.isNotEmpty() && it != "mediacodec" }
        for (fmt in candidates) {
            if (fmt.contains("p12") || fmt.contains("p012") || fmt.contains("p212") || fmt.contains("p412") ||
                fmt.endsWith("12le") || fmt.endsWith("12be")
            ) {
                return 12
            }
            if (fmt.contains("p10") || fmt.contains("p010") || fmt.contains("p210") || fmt.contains("p410") ||
                fmt.contains("p016") || fmt.contains("p16") ||
                fmt.endsWith("10le") || fmt.endsWith("10be") || fmt.endsWith("16le") || fmt.endsWith("16be")
            ) {
                return 10
            }
        }
        for (fmt in candidates) {
            if (fmt.startsWith("nv12") || fmt.startsWith("nv21") || fmt.startsWith("yuv420p") ||
                fmt.startsWith("yuvj") || fmt.startsWith("yuv422p") || fmt.startsWith("yuv444p") ||
                fmt.contains("rgba") || fmt.contains("bgra") || fmt.contains("rgb0")
            ) {
                return 8
            }
        }
        return 0
    }

    fun isHdrTransfer(gamma: String?, primaries: String? = null): Boolean {
        val g = gamma?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        if (g == "pq" || g == "hlg" || g == "smpte2084" || g == "arib-std-b67" ||
            g == "dolbyvision" || g == "st2084" || g == "v-log" || g == "s-log1" || g == "s-log2"
        ) {
            return true
        }
        val p = primaries?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        return p == "bt.2020" && (g.contains("pq") || g.contains("hlg"))
    }

    fun shouldUseSSimDownscaler(profile: VideoQualityProfile): Boolean =
        profile == VideoQualityProfile.BALANCED_HQ || profile == VideoQualityProfile.REFERENCE

    fun nightAudioFilter(enabled: Boolean): String =
        if (enabled) "lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=5]" else ""

    /**
     * Shared hardware-aware HDR target negotiation for both native HDR passthrough and SDR->HDR expansion.
     * Avoids passing bogus 0/10000 cd/m² mastering metadata verbatim and keeps target-contrast=inf
     * to prevent mpv/libplacebo #10558 raised gray black floor on PQ/HLG output.
     */
    private fun routedHdrTargetOptions(displayHdr: DisplayHdrProfile): List<Pair<String, String>> {
        val route = displayHdr.resolveInverseHdrRoute()
        val peakStr = displayHdr.resolvedInverseHdrPeakNits().toString()
        return when (route) {
            InverseHdrRoute.EDR_PQ, InverseHdrRoute.HARDWARE_PQ -> listOf(
                "target-colorspace-hint" to "yes",
                "target-colorspace-hint-mode" to "target",
                "target-colorspace-hint-strict" to "yes",
                "target-prim" to "bt.2020",
                "target-trc" to "pq",
                "target-peak" to peakStr,
                // Prevent mpv/libplacebo #10558 raised gray black floor in PQ output.
                "target-contrast" to "inf",
            )
            InverseHdrRoute.HARDWARE_HLG -> listOf(
                "target-colorspace-hint" to "yes",
                "target-colorspace-hint-mode" to "target",
                "target-colorspace-hint-strict" to "yes",
                "target-prim" to "bt.2020",
                "target-trc" to "hlg",
                "target-peak" to peakStr,
                "target-contrast" to "inf",
            )
            InverseHdrRoute.P3_FALLBACK -> listOf(
                "target-colorspace-hint" to "no",
                "target-colorspace-hint-strict" to "yes",
                "target-prim" to "display-p3",
                "target-trc" to "gamma2.2",
                "target-peak" to "auto",
                "target-contrast" to "auto",
            )
        }
    }

    fun sdrOptionsFor(
        mode: SdrOutputMode,
        displayHdr: DisplayHdrProfile = DisplayHdrProfile.UNKNOWN_SDR,
        userToneMapping: ToneMappingMode = ToneMappingMode.SPLINE,
    ): List<Pair<String, String>> = when (mode) {
        SdrOutputMode.NATIVE_PASSTHROUGH -> listOf(
            "inverse-tone-mapping" to "no",
            "hdr-compute-peak" to "no",
            "tone-mapping" to userToneMapping.id,
            "target-colorspace-hint" to "yes",
            "target-colorspace-hint-mode" to "source",
            "target-colorspace-hint-strict" to "yes",
            "target-prim" to "auto",
            "target-trc" to "auto",
            "target-peak" to "auto",
            "target-contrast" to "auto",
            "tone-mapping-max-boost" to "1.0",
        )
        SdrOutputMode.CINEMA_BT1886 -> listOf(
            "inverse-tone-mapping" to "no",
            "hdr-compute-peak" to "no",
            "tone-mapping" to userToneMapping.id,
            "target-colorspace-hint" to "auto",
            "target-colorspace-hint-strict" to "yes",
            "target-prim" to "auto",
            "target-trc" to "bt.1886",
            "target-peak" to "auto",
            "target-contrast" to "auto",
            "tone-mapping-max-boost" to "1.0",
        )
        SdrOutputMode.INVERSE_HDR -> {
            val isHdrTarget = displayHdr.resolveInverseHdrRoute() != InverseHdrRoute.P3_FALLBACK
            listOf(
                "inverse-tone-mapping" to if (isHdrTarget) "yes" else "no",
                "hdr-compute-peak" to "no",
                "tone-mapping" to if (isHdrTarget) "bt.2446a" else userToneMapping.id,
            ) + routedHdrTargetOptions(displayHdr) + listOf(
                "tone-mapping-max-boost" to "1.0",
            )
        }
    }

    fun hdrOptionsFor(
        mode: HdrOutputMode,
        contrastRecovery: Float = 0.35f,
        profile: VideoQualityProfile = VideoQualityProfile.BALANCED_HQ,
        userToneMapping: ToneMappingMode = ToneMappingMode.SPLINE,
        displayHdr: DisplayHdrProfile = DisplayHdrProfile.UNKNOWN_SDR,
    ): List<Pair<String, String>> {
        if (mode == HdrOutputMode.HDR_PASSTHROUGH) {
            return listOf(
                "inverse-tone-mapping" to "no",
                "hdr-compute-peak" to "no",
                "tone-mapping" to userToneMapping.id,
                "tone-mapping-max-boost" to "1.0",
            ) + routedHdrTargetOptions(displayHdr)
        }
        val safeRecovery = "%.2f".format(java.util.Locale.ROOT, contrastRecovery.coerceIn(0f, 1.0f))
        // PERFORMANCE explicitly disables per-frame compute histogram; BALANCED/REFERENCE keep it
        // so HDR10 streams with bogus 0/10000 static metadata are never crushed in P3 tone-mapping.
        val computePeak = if (profile == VideoQualityProfile.PERFORMANCE) "no" else "yes"
        val common = listOf(
            "inverse-tone-mapping" to "no",
            "hdr-compute-peak" to computePeak,
            "tone-mapping" to userToneMapping.id,
            "target-colorspace-hint-strict" to "yes",
            "target-contrast" to "auto",
            // Ignore top 0.2% specular outliers / bright subtitles so dark faces never get crushed.
            "hdr-peak-percentile" to "99.8",
            "hdr-peak-decay-rate" to "20",
            // Instant reset on hard bright/dark scene cuts while keeping smooth tracking within a scene.
            "hdr-scene-threshold-low" to "1.0",
            "hdr-scene-threshold-high" to "6.0",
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
            HdrOutputMode.HDR_PASSTHROUGH -> emptyList()
        }
        return specific + common
    }

    /**
     * Strictly separates SDR and HDR color output pipelines so HDR P3 tone-mapping parameters
     * never double-compress or wash out SDR movies.
     */
    fun colorOutputOptionsFor(
        isHdrContent: Boolean,
        hdrMode: HdrOutputMode,
        sdrMode: SdrOutputMode,
        contrastRecovery: Float = 0.35f,
        displayHdr: DisplayHdrProfile = DisplayHdrProfile.UNKNOWN_SDR,
        profile: VideoQualityProfile = VideoQualityProfile.BALANCED_HQ,
        userToneMapping: ToneMappingMode = ToneMappingMode.SPLINE,
    ): List<Pair<String, String>> = if (isHdrContent) {
        hdrOptionsFor(hdrMode, contrastRecovery, profile, userToneMapping, displayHdr)
    } else {
        sdrOptionsFor(sdrMode, displayHdr, userToneMapping)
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

    /**
     * Network & demuxer cache tuning paired with LocalRangeProxyServer v2:
     * - `multiple_requests=1` enables HTTP/1.1 Keep-Alive reuse against the local proxy.
     * - `cache-pause-initial=no` displays the first frame ASAP.
     * - `cache-pause-wait=2.5` ensures that if a high-bitrate Thunder/Quark stream temporarily
     *   underruns, mpv refills a 2.5s cushion before resuming—eliminating sawtooth re-buffering
     *   loops and A/V clock catch-up frame drops under `display-resample`.
     */
    fun streamingOptions(isHighRamDevice: Boolean): List<Pair<String, String>> {
        val forwardMb = if (isHighRamDevice) 96 else 48
        val backMb = if (isHighRamDevice) 32 else 16
        return listOf(
            "ytdl" to "no",
            "network-timeout" to "20",
            "tls-verify" to "yes",
            "stream-lavf-o" to "reconnect=1,reconnect_streamed=1,reconnect_delay_max=2,multiple_requests=1",
            "demuxer-lavf-probesize" to "2097152",
            "demuxer-lavf-analyzeduration" to "2.0",
            "cache" to "yes",
            "cache-pause-initial" to "no",
            "cache-pause-wait" to "2.5",
            "demuxer-seekable-cache" to "yes",
            "demuxer-readahead-secs" to "45",
            "demuxer-max-bytes" to "${forwardMb * 1024 * 1024}",
            "demuxer-max-back-bytes" to "${backMb * 1024 * 1024}",
        )
    }

    /**
     * Formats an initial resume timestamp for libmpv's `start` option so resumed cloud movies
     * jump directly to the saved position on open instead of buffering 00:00 and seeking twice.
     */
    fun formatStartPositionOption(startPositionMs: Long): String =
        if (startPositionMs > 2_000L) {
            "+%.3f".format(java.util.Locale.ROOT, startPositionMs / 1000.0)
        } else {
            "none"
        }
}

/**
 * Primary libmpv playback engine powered by mpv-android-lib 0.2 (Vulkan / gpu-next / libass / HTTP2).
 */
class MpvEngine(
    private val context: Context,
    private val preferences: AppPreferences,
    private val shaderManager: ShaderManager,
    private val displayHdrProfile: DisplayHdrProfile = DisplayHdrProfile.UNKNOWN_SDR,
    private val proxySpeedProvider: () -> Long = { 0L },
    private val onFileLoadedCallback: () -> Unit = {},
    private val onUnexpectedStreamEnd: (positionMs: Long) -> Unit = {},
) : PlayerEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(
        PlaybackState(
            anime4KPreset = preferences.defaultAnime4K,
            chromaUpscaler = preferences.chromaUpscaler,
            frameRateTarget = preferences.frameRateTarget,
            toneMapping = preferences.toneMapping,
            hdrOutputMode = preferences.hdrOutputMode,
            sdrOutputMode = preferences.sdrOutputMode,
            inverseHdrRoute = displayHdrProfile.resolveInverseHdrRoute(),
            hdrContrastRecovery = preferences.hdrContrastRecovery,
            videoQualityProfile = preferences.videoQualityProfile,
            debandMode = preferences.debandMode,
            debandActuallyActive = MpvVideoTuning.resolveEffectiveDeband(preferences.debandMode, 0) != EffectiveDeband.OFF,
            videoContrast = preferences.videoContrast,
            videoSaturation = preferences.videoSaturation,
            videoGamma = preferences.videoGamma,
            videoSharpen = preferences.videoSharpen,
            nightAudioBoost = preferences.nightAudioBoost,
            hwdecEnabled = preferences.useHardwareDecoding,
            subtitleScale = preferences.subtitleScale,
            showStatsHud = preferences.showStatsByDefault,
            showMiniPerfOverlay = preferences.showMiniPerfOverlay,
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
    private var lastAppliedEffectiveDeband: EffectiveDeband =
        MpvVideoTuning.resolveEffectiveDeband(preferences.debandMode, 0)
    private var is10BitSourceEncoded: Boolean = false
    private var lastAppliedColorKey: String = ""
    private val hudVisibleFlow = MutableStateFlow(true)
    private val miniPerfFlow = MutableStateFlow(preferences.showMiniPerfOverlay)
    private val needsActivePollingFlow = MutableStateFlow(true)

    private data class PendingLoad(
        val uri: String,
        val title: String,
        val startPositionMs: Long,
        val stream: PlaybackStream?,
    )

    init {
        ensureAssetsCopied(context)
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
        val initialDeband = MpvVideoTuning.resolveEffectiveDeband(preferences.debandMode, bitDepth = 0)
        lastAppliedEffectiveDeband = initialDeband
        MpvVideoTuning.optionsFor(
            profile = preferences.videoQualityProfile,
            effectiveDeband = initialDeband,
            usesCustomChromaShader = preferences.chromaUpscaler != ChromaUpscaler.OFF,
        ).forEach { (k, v) ->
            mpv.setOptionString(k, v)
        }
        // Start cleanly in SDR color pipeline; syncVideoFormatMetadata() dynamically switches to HDR if detected.
        val initialColorOpts = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = false,
            hdrMode = preferences.hdrOutputMode,
            sdrMode = preferences.sdrOutputMode,
            contrastRecovery = preferences.hdrContrastRecovery,
            displayHdr = displayHdrProfile,
            profile = preferences.videoQualityProfile,
            userToneMapping = preferences.toneMapping,
        )
        initialColorOpts.forEach { (k, v) -> mpv.setOptionString(k, v) }
        lastAppliedColorKey = colorKey(
            isHdr = false,
            hdrMode = preferences.hdrOutputMode,
            sdrMode = preferences.sdrOutputMode,
            contrastRecovery = preferences.hdrContrastRecovery,
            profile = preferences.videoQualityProfile,
            toneMapping = preferences.toneMapping,
        )

        // Real-time GPU color & sharpness adjustments
        if (preferences.videoContrast != 0) mpv.setOptionString("contrast", preferences.videoContrast.toString())
        if (preferences.videoSaturation != 0) mpv.setOptionString("saturation", preferences.videoSaturation.toString())
        if (preferences.videoGamma != 0) mpv.setOptionString("gamma", preferences.videoGamma.toString())
        if (preferences.videoSharpen > 0.001f) mpv.setOptionString("sharpen", preferences.videoSharpen.toString())

        // Persistent GPU shader cache avoids recompiling FSRCNNX/Anime4K on every launch
        val shaderCacheDir = File(context.cacheDir, "gpu-shaders").apply { mkdirs() }
        mpv.setOptionString("gpu-shader-cache", "yes")
        mpv.setOptionString("gpu-shader-cache-dir", shaderCacheDir.absolutePath)

        // Fast-start network & cloud drive streaming tuning (show first frame ASAP & prevent sawtooth frame drops)
        MpvVideoTuning.streamingOptions(
            isHighRamDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1,
        ).forEach { (k, v) ->
            mpv.setOptionString(k, v)
        }
        val caFile = File(context.filesDir, "cacert.pem")
        if (caFile.exists() && caFile.length() > 0L) {
            mpv.setOptionString("tls-ca-file", caFile.absolutePath)
        }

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

        // Apply initial super-resolution / chroma / downscaler shader chain
        val chain = shaderManager.resolveShaderChain(
            preset = preferences.defaultAnime4K,
            chromaUpscaler = preferences.chromaUpscaler,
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
                    needsActivePollingFlow.value = true
                    _state.update { it.copy(phase = EnginePhase.BUFFERING) }
                } else if (buffering == false) {
                    needsActivePollingFlow.value = false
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

        // Event-driven static/low-frequency stream metadata (eliminates wasteful 450ms JNI polling)
        mpv.propFlow<String>("hwdec-current")
            .onEach { hw ->
                if (hw != null) {
                    _state.update { it.copy(hwdecActive = hw) }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Long>("width")
            .onEach { w ->
                if (w != null && w > 0L) {
                    _state.update { it.copy(videoWidth = w.toInt()) }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Long>("height")
            .onEach { h ->
                if (h != null && h > 0L) {
                    _state.update { it.copy(videoHeight = h.toInt()) }
                }
            }
            .launchIn(scope)

        mpv.propFlow<Double>("container-fps")
            .onEach { fps ->
                if (fps != null && fps > 1.0) {
                    _state.update { it.copy(videoFps = fps) }
                }
            }
            .launchIn(scope)

        listOf(
            "video-params/pixelformat",
            "video-params/hw-pixelformat",
            "video-params/gamma",
            "video-params/primaries",
            "video-codec",
            "video-format",
        ).forEach { propName ->
            mpv.propFlow<String>(propName)
                .onEach { syncVideoFormatMetadata() }
                .launchIn(scope)
        }

        mpv.eventFlow
            .onEach { (eventId, _) ->
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                        expectingFileReplacement = false
                        hasActiveFile = true
                        lastEndWasError = false
                        needsActivePollingFlow.value = true
                        _state.update { it.copy(phase = EnginePhase.PREPARING, errorMessage = null) }
                    }
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED -> {
                        // Reset one-shot resume `start` option so subsequent files start at 00:00 unless specified.
                        mpv.setPropertyString("start", "none")
                        refreshTracks()
                        syncVideoFormatMetadata()
                        pendingLoad = null
                        needsActivePollingFlow.value = false
                        val isPaused = mpv.prop["pause"] ?: false
                        _state.update {
                            it.copy(
                                phase = if (isPaused) EnginePhase.PAUSED else EnginePhase.PLAYING,
                                isRecoveringStream = false,
                                errorMessage = null,
                            )
                        }
                        pollDynamicMetricsOnce()
                        onFileLoadedCallback()
                    }
                    MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                        if (expectingFileReplacement) {
                            expectingFileReplacement = false
                            return@onEach
                        }
                        hasActiveFile = false
                        needsActivePollingFlow.value = false
                        val pos = snapshotPositionMs()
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

    private fun syncVideoFormatMetadata() {
        val pixFmt = mpv.getPropertyString("video-params/pixelformat")
        val hwPixFmt = mpv.getPropertyString("video-params/hw-pixelformat")
        val gamma = mpv.getPropertyString("video-params/gamma")
        val primaries = mpv.getPropertyString("video-params/primaries")
        val videoCodec = mpv.getPropertyString("video-codec")
        val videoFormat = mpv.getPropertyString("video-format")
        val bitDepth = MpvVideoTuning.parseBitDepth(pixFmt, hwPixFmt)
        val isHdr = MpvVideoTuning.isHdrTransfer(gamma, primaries)
        val is10BitEncoded = MpvVideoTuning.is10BitCodecProfile(videoCodec, videoFormat)
        is10BitSourceEncoded = is10BitEncoded
        val hw = mpv.getPropertyString("hwdec-current").orEmpty()
        val w = mpv.getPropertyInt("width") ?: _state.value.videoWidth
        val h = mpv.getPropertyInt("height") ?: _state.value.videoHeight
        val fps = mpv.getPropertyDouble("estimated-vf-fps")
            ?: mpv.getPropertyDouble("container-fps")
            ?: _state.value.videoFps

        val mode = _state.value.debandMode
        val effectiveDeband = MpvVideoTuning.resolveEffectiveDeband(
            mode = mode,
            bitDepth = bitDepth,
            isHdrContent = isHdr,
            is10BitEncoded = is10BitEncoded,
        )
        if (effectiveDeband != lastAppliedEffectiveDeband) {
            MpvVideoTuning.debandOptionsFor(effectiveDeband).forEach { (k, v) ->
                mpv.setPropertyString(k, v)
            }
            lastAppliedEffectiveDeband = effectiveDeband
        }

        applyColorOutputPipeline(
            isHdrContent = isHdr,
            hdrMode = _state.value.hdrOutputMode,
            sdrMode = _state.value.sdrOutputMode,
            contrastRecovery = _state.value.hdrContrastRecovery,
            profile = _state.value.videoQualityProfile,
            toneMapping = _state.value.toneMapping,
        )

        _state.update {
            it.copy(
                hwdecActive = if (hw.isNotBlank()) hw else it.hwdecActive,
                videoWidth = if (w > 0) w else it.videoWidth,
                videoHeight = if (h > 0) h else it.videoHeight,
                videoFps = if (fps > 1.0) fps else it.videoFps,
                videoBitDepth = if (bitDepth > 0) bitDepth else it.videoBitDepth,
                isHdrContent = isHdr,
                debandActuallyActive = effectiveDeband != EffectiveDeband.OFF,
            )
        }
    }

    /**
     * Demand-driven poller: completely suspends (0 JNI calls / 0 Compose recompositions)
     * during fullscreen immersive playback when HUD and mini-perf overlay are both hidden.
     */
    private fun startMetadataPoller() {
        pollJob = scope.launch {
            combine(hudVisibleFlow, miniPerfFlow, needsActivePollingFlow) { hud, miniPerf, active ->
                hud || miniPerf || active
            }
                .distinctUntilChanged()
                .collectLatest { shouldPoll ->
                    if (!shouldPoll) return@collectLatest
                    while (isActive) {
                        pollDynamicMetricsOnce()
                        delay(500L)
                    }
                }
        }
    }

    private fun pollDynamicMetricsOnce() {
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
        val dropped = (mpv.getPropertyLong("frame-drop-count") ?: 0L) +
            (mpv.getPropertyLong("decoder-frame-drop-count") ?: 0L)
        val estFps = mpv.getPropertyDouble("estimated-vf-fps")
            ?: mpv.getPropertyDouble("container-fps")
            ?: 0.0
        _state.update {
            it.copy(
                videoFps = if (estFps > 1.0) estFps else it.videoFps,
                bufferedMs = (bufferedSec * 1000.0).toLong().coerceAtLeast(0L),
                cacheSpeedBytesPerSec = effectiveSpeed.coerceAtLeast(0L),
                positionMs = if (posMs >= 0L) posMs else it.positionMs,
                durationMs = if (durMs > 0L) durMs else it.durationMs,
                droppedFrames = dropped.coerceAtLeast(0L),
            )
        }
    }

    override fun setHudVisible(visible: Boolean) {
        hudVisibleFlow.value = visible
    }

    override fun setMiniPerfOverlay(enabled: Boolean) {
        miniPerfFlow.value = enabled
        _state.update { it.copy(showMiniPerfOverlay = enabled) }
    }

    override fun snapshotPositionMs(): Long {
        val posMs = ((mpv.getPropertyDouble("time-pos") ?: -1.0) * 1000.0).toLong()
        if (posMs >= 0L) {
            _state.update { it.copy(positionMs = posMs) }
            return posMs
        }
        return _state.value.positionMs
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

    override fun rebindSurfaceForColorMode(surface: Surface) {
        if (!hasSurface) return
        val wasPaused = mpv.prop["pause"] ?: false
        val currentVid = mpv.getPropertyString("vid")?.takeIf { it.isNotBlank() && it != "no" }
        // Recreate androidvk swapchain under the updated window.colorMode while keeping the file,
        // demuxer buffer, audio clock, and active video track intact.
        mpv.setPropertyString("vo", "null")
        mpv.detachSurface()
        mpv.attachSurface(surface)
        mpv.setOptionString("force-window", "yes")
        mpv.setPropertyString("vo", voInUse)
        if (currentVid != null) {
            mpv.setPropertyString("vid", currentVid)
        }
        // Re-assert color pipeline invariants after vo re-initialization.
        val st = _state.value
        applyColorOutputPipeline(
            isHdrContent = st.isHdrContent,
            hdrMode = st.hdrOutputMode,
            sdrMode = st.sdrOutputMode,
            contrastRecovery = st.hdrContrastRecovery,
            profile = st.videoQualityProfile,
            toneMapping = st.toneMapping,
            force = true,
        )
        if (wasPaused) {
            mpv.prop("pause", true)
        }
    }

    override fun load(
        uri: String,
        title: String,
        startPositionMs: Long,
        streamHeaders: PlaybackStream?,
    ) {
        val req = PendingLoad(uri, title, startPositionMs, streamHeaders)
        pendingLoad = req
        is10BitSourceEncoded = false
        _state.update {
            it.copy(
                phase = EnginePhase.PREPARING,
                title = title,
                positionMs = startPositionMs,
                durationMs = 0L,
                videoWidth = 0,
                videoHeight = 0,
                videoFps = 0.0,
                videoBitDepth = 0,
                isHdrContent = false,
                droppedFrames = 0L,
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
        // Pass saved resume position directly into mpv's `start` property so FFmpeg jumps once
        // after reading container headers instead of downloading 00:00 and re-seeking.
        mpv.setPropertyString("start", MpvVideoTuning.formatStartPositionOption(req.startPositionMs))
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
        val current = snapshotPositionMs()
        val target = (current + deltaMs).coerceAtLeast(0L)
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
        chromaUpscaler: ChromaUpscaler = _state.value.chromaUpscaler,
        qualityProfile: VideoQualityProfile = _state.value.videoQualityProfile,
    ) {
        val chain = shaderManager.resolveShaderChain(
            preset = preset,
            chromaUpscaler = chromaUpscaler,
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

    override fun setChromaUpscaler(upscaler: ChromaUpscaler) {
        val profile = _state.value.videoQualityProfile
        if (profile == VideoQualityProfile.REFERENCE) {
            mpv.setPropertyString(
                "cscale",
                if (upscaler != ChromaUpscaler.OFF) "catmull_rom" else "spline36",
            )
        }
        applyShaderChain(chromaUpscaler = upscaler)
        _state.update { it.copy(chromaUpscaler = upscaler) }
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
        val st = _state.value
        _state.update { it.copy(toneMapping = mode) }
        applyColorOutputPipeline(
            isHdrContent = st.isHdrContent,
            hdrMode = st.hdrOutputMode,
            sdrMode = st.sdrOutputMode,
            contrastRecovery = st.hdrContrastRecovery,
            profile = st.videoQualityProfile,
            toneMapping = mode,
        )
    }

    private fun colorKey(
        isHdr: Boolean,
        hdrMode: HdrOutputMode,
        sdrMode: SdrOutputMode,
        contrastRecovery: Float,
        profile: VideoQualityProfile,
        toneMapping: ToneMappingMode,
    ): String = "$isHdr|${hdrMode.id}|${sdrMode.id}|${profile.id}|${toneMapping.id}|%.2f"
        .format(java.util.Locale.ROOT, contrastRecovery)

    private fun applyColorOutputPipeline(
        isHdrContent: Boolean,
        hdrMode: HdrOutputMode,
        sdrMode: SdrOutputMode,
        contrastRecovery: Float,
        profile: VideoQualityProfile,
        toneMapping: ToneMappingMode,
        force: Boolean = false,
    ) {
        val key = colorKey(isHdrContent, hdrMode, sdrMode, contrastRecovery, profile, toneMapping)
        if (!force && key == lastAppliedColorKey) return
        lastAppliedColorKey = key
        MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = isHdrContent,
            hdrMode = hdrMode,
            sdrMode = sdrMode,
            contrastRecovery = contrastRecovery,
            displayHdr = displayHdrProfile,
            profile = profile,
            userToneMapping = toneMapping,
        ).forEach { (k, v) ->
            mpv.setPropertyString(k, v)
        }
    }

    override fun setHdrOutputMode(mode: HdrOutputMode) {
        val st = _state.value
        applyColorOutputPipeline(
            isHdrContent = st.isHdrContent,
            hdrMode = mode,
            sdrMode = st.sdrOutputMode,
            contrastRecovery = st.hdrContrastRecovery,
            profile = st.videoQualityProfile,
            toneMapping = st.toneMapping,
        )
        _state.update { it.copy(hdrOutputMode = mode) }
    }

    override fun setSdrOutputMode(mode: SdrOutputMode) {
        val st = _state.value
        applyColorOutputPipeline(
            isHdrContent = st.isHdrContent,
            hdrMode = st.hdrOutputMode,
            sdrMode = mode,
            contrastRecovery = st.hdrContrastRecovery,
            profile = st.videoQualityProfile,
            toneMapping = st.toneMapping,
        )
        _state.update { it.copy(sdrOutputMode = mode) }
    }

    override fun setHdrContrastRecovery(value: Float) {
        val safe = value.coerceIn(0f, 1.0f)
        val st = _state.value
        if (st.isHdrContent) {
            mpv.setPropertyString("hdr-contrast-recovery", "%.2f".format(java.util.Locale.ROOT, safe))
        }
        lastAppliedColorKey = colorKey(
            isHdr = st.isHdrContent,
            hdrMode = st.hdrOutputMode,
            sdrMode = st.sdrOutputMode,
            contrastRecovery = safe,
            profile = st.videoQualityProfile,
            toneMapping = st.toneMapping,
        )
        _state.update { it.copy(hdrContrastRecovery = safe) }
    }

    override fun setVideoQualityProfile(profile: VideoQualityProfile) {
        val st = _state.value
        val effectiveDeband = MpvVideoTuning.resolveEffectiveDeband(
            mode = st.debandMode,
            bitDepth = st.videoBitDepth,
            isHdrContent = st.isHdrContent,
            is10BitEncoded = is10BitSourceEncoded,
        )
        lastAppliedEffectiveDeband = effectiveDeband
        MpvVideoTuning.optionsFor(
            profile = profile,
            effectiveDeband = effectiveDeband,
            usesCustomChromaShader = st.chromaUpscaler != ChromaUpscaler.OFF,
        ).forEach { (k, v) ->
            mpv.setPropertyString(k, v)
        }
        // Re-assert SDR/HDR pipeline invariants (e.g. keep hdr-compute-peak=no for SDR & inverse HDR).
        applyColorOutputPipeline(
            isHdrContent = st.isHdrContent,
            hdrMode = st.hdrOutputMode,
            sdrMode = st.sdrOutputMode,
            contrastRecovery = st.hdrContrastRecovery,
            profile = profile,
            toneMapping = st.toneMapping,
            force = true,
        )
        applyShaderChain(qualityProfile = profile)
        _state.update {
            it.copy(
                videoQualityProfile = profile,
                debandActuallyActive = effectiveDeband != EffectiveDeband.OFF,
            )
        }
    }

    override fun setDebandMode(mode: DebandMode) {
        val effectiveDeband = MpvVideoTuning.resolveEffectiveDeband(
            mode = mode,
            bitDepth = _state.value.videoBitDepth,
            isHdrContent = _state.value.isHdrContent,
            is10BitEncoded = is10BitSourceEncoded,
        )
        lastAppliedEffectiveDeband = effectiveDeband
        MpvVideoTuning.debandOptionsFor(effectiveDeband).forEach { (k, v) ->
            mpv.setPropertyString(k, v)
        }
        _state.update {
            it.copy(
                debandMode = mode,
                debandActuallyActive = effectiveDeband != EffectiveDeband.OFF,
            )
        }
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
        // Adaptive frame-based dynamic loudness normalization (verified compiled into mpv-android-lib FFmpeg).
        mpv.setPropertyString("af", MpvVideoTuning.nightAudioFilter(enabled))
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
        val curPos = snapshotPositionMs()
        val cur = _state.value
        when {
            cur.abLoopA == null -> {
                val aSec = curPos / 1000.0
                mpv.setPropertyString("ab-loop-a", aSec.toString())
                _state.update { it.copy(abLoopA = curPos, abLoopB = null) }
            }
            cur.abLoopB == null -> {
                val bSec = curPos / 1000.0
                mpv.setPropertyString("ab-loop-b", bSec.toString())
                _state.update { it.copy(abLoopB = curPos) }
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
        private val assetsCopied = AtomicBoolean(false)

        fun ensureAssetsCopied(context: Context) {
            if (assetsCopied.compareAndSet(false, true)) {
                Utils.copyAssets(context.applicationContext)
            }
        }
    }
}
