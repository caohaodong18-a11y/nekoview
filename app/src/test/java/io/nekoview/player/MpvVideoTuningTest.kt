package io.nekoview.player

import io.nekoview.player.core.engine.DisplayHdrProfile
import io.nekoview.player.core.engine.EffectiveDeband
import io.nekoview.player.core.engine.InverseHdrRoute
import io.nekoview.player.core.engine.MpvVideoTuning
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvVideoTuningTest {

    @Test
    fun balancedHqPairsSpline36SigmoidWithSSimDownscalerAndLightDeband() {
        val opts = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.BALANCED_HQ,
            effectiveDeband = EffectiveDeband.LIGHT_1PASS,
            usesCustomChromaShader = true,
        ).toMap()
        assertEquals("spline36", opts["scale"])
        assertEquals("catmull_rom", opts["cscale"])
        assertEquals("mitchell", opts["dscale"])
        assertEquals("yes", opts["sigmoid-upscaling"])
        // SSimDownscaler is enabled in BALANCED_HQ, so linear-downscaling must be "no".
        assertEquals("no", opts["linear-downscaling"])
        assertEquals("perceptual", opts["gamut-mapping-mode"])
        assertEquals("auto", opts["dither-depth"])
        assertEquals("fruit", opts["dither"])
        assertEquals("yes", opts["deband"])
        assertEquals("1", opts["deband-iterations"])
        assertEquals("35", opts["deband-threshold"])
        assertTrue(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.BALANCED_HQ))
    }

    @Test
    fun referenceProfileUsesZeroOverheadFruitDitherAndSeparableChromaFallback() {
        val withCfl = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.REFERENCE,
            effectiveDeband = EffectiveDeband.OFF,
            usesCustomChromaShader = true,
        ).toMap()
        assertEquals("ewa_lanczossharp", withCfl["scale"])
        assertEquals("catmull_rom", withCfl["cscale"])
        assertEquals("no", withCfl["linear-downscaling"])
        assertEquals("no", withCfl["deband"])
        assertEquals("fruit", withCfl["dither"])
        assertFalse(withCfl.containsKey("error-diffusion"))
        assertTrue(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.REFERENCE))

        val withoutCustomChroma = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.REFERENCE,
            effectiveDeband = EffectiveDeband.STRONG_2PASS,
            usesCustomChromaShader = false,
        ).toMap()
        assertEquals("spline36", withoutCustomChroma["cscale"])
        assertEquals("fruit", withoutCustomChroma["dither"])
        assertEquals("2", withoutCustomChroma["deband-iterations"])
    }

    @Test
    fun performanceProfileUsesSpline36AndHermiteDownscaling() {
        val opts = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.PERFORMANCE,
            effectiveDeband = EffectiveDeband.OFF,
        ).toMap()
        assertEquals("spline36", opts["scale"])
        assertEquals("hermite", opts["dscale"])
        assertEquals("yes", opts["correct-downscaling"])
        assertEquals("yes", opts["linear-downscaling"])
        assertEquals("no", opts["sigmoid-upscaling"])
        assertEquals("auto", opts["dither-depth"])
        assertEquals("fruit", opts["dither"])
        assertFalse(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.PERFORMANCE))
    }

    @Test
    fun smartDebandDisablesOn10BitHdrAnd10BitCodecEvenWhenDecodedAsNv12() {
        assertEquals(EffectiveDeband.LIGHT_1PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 8))
        assertEquals(EffectiveDeband.LIGHT_1PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 0))
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 10))
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 12))
        // Regression: mediacodec-copy returning 8-bit nv12 for HDR or Main 10 must NOT trigger auto deband.
        assertEquals(
            EffectiveDeband.OFF,
            MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, bitDepth = 8, isHdrContent = true),
        )
        assertEquals(
            EffectiveDeband.OFF,
            MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, bitDepth = 8, is10BitEncoded = true),
        )
        assertEquals(EffectiveDeband.STRONG_2PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.ON, 10))
        assertEquals(
            EffectiveDeband.STRONG_2PASS,
            MpvVideoTuning.resolveEffectiveDeband(DebandMode.ON, bitDepth = 8, isHdrContent = true),
        )
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.OFF, 8))

        assertTrue(MpvVideoTuning.is10BitCodecProfile("H.265 / HEVC [Main 10]", "hevc"))
        assertTrue(MpvVideoTuning.is10BitCodecProfile("hevc main10", null))
        assertTrue(MpvVideoTuning.is10BitCodecProfile("H.264 / AVC [High 10]", "h264"))
        assertTrue(MpvVideoTuning.is10BitCodecProfile("VP9 Profile 2", "vp9"))
        assertTrue(MpvVideoTuning.is10BitCodecProfile("AV1 10-bit", "av1"))
        assertFalse(MpvVideoTuning.is10BitCodecProfile("H.264 / AVC [High]", "h264"))
        assertFalse(MpvVideoTuning.is10BitCodecProfile("H.265 / HEVC [Main]", "hevc"))
        assertFalse(MpvVideoTuning.is10BitCodecProfile(null, null))
    }

    @Test
    fun parsesPixelFormatBitDepthAndHdrTransferAccurately() {
        assertEquals(10, MpvVideoTuning.parseBitDepth("mediacodec", "p010"))
        assertEquals(10, MpvVideoTuning.parseBitDepth("yuv420p10le", null))
        assertEquals(12, MpvVideoTuning.parseBitDepth("yuv420p12", null))
        assertEquals(8, MpvVideoTuning.parseBitDepth("mediacodec", "nv12"))
        assertEquals(8, MpvVideoTuning.parseBitDepth("yuv420p", null))
        assertEquals(0, MpvVideoTuning.parseBitDepth("mediacodec", null))

        assertTrue(MpvVideoTuning.isHdrTransfer("pq", "bt.2020"))
        assertTrue(MpvVideoTuning.isHdrTransfer("hlg", "bt.2020"))
        assertTrue(MpvVideoTuning.isHdrTransfer("smpte2084", null))
        assertFalse(MpvVideoTuning.isHdrTransfer("bt.1886", "bt.709"))
        assertFalse(MpvVideoTuning.isHdrTransfer("gamma2.2", "bt.2020"))
    }

    @Test
    fun nightAudioUsesAdaptiveDynaudnormFilter() {
        assertEquals("lavfi=[dynaudnorm=f=150:g=15:p=0.9:m=5]", MpvVideoTuning.nightAudioFilter(true))
        assertEquals("", MpvVideoTuning.nightAudioFilter(false))
    }

    @Test
    fun gpuNextEnablesAndroidVulkanAndSafeMediaCodecChain() {
        val opts = MpvVideoTuning.gpuBackendOptions(useGpuNext = true, hwdecEnabled = true).toMap()
        assertEquals("gpu-next", opts["vo"])
        assertEquals("vulkan", opts["gpu-api"])
        assertEquals("androidvk", opts["gpu-context"])
        assertEquals("mediacodec,mediacodec-copy", opts["hwdec"])

        val legacy = MpvVideoTuning.gpuBackendOptions(useGpuNext = false, hwdecEnabled = true).toMap()
        assertEquals("gpu", legacy["vo"])
        assertEquals("android", legacy["gpu-context"])
        assertEquals("auto", legacy["hwdec"])
    }

    @Test
    fun hdrOutputModesRoutePassthroughByDisplayHardwareAndTuneP3Profiles() {
        val edrOled = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = true,
            maxLuminanceNits = 1000f,
            hdrSdrRatioAvailable = true,
            hdrSdrRatio = 2.8f,
        )
        val hardwareHbmHdrLcd = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = true,
            maxLuminanceNits = 540f,
            hdrSdrRatioAvailable = false,
            hdrSdrRatio = 1.0f,
        )
        val pqOnlyHdr = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = false,
            maxLuminanceNits = 600f,
            hdrSdrRatioAvailable = false,
        )

        val passthroughEdr = MpvVideoTuning.hdrOptionsFor(
            HdrOutputMode.HDR_PASSTHROUGH,
            displayHdr = edrOled,
            userToneMapping = ToneMappingMode.ST2094_10,
        ).toMap()
        assertEquals("yes", passthroughEdr["target-colorspace-hint"])
        assertEquals("target", passthroughEdr["target-colorspace-hint-mode"])
        assertEquals("bt.2020", passthroughEdr["target-prim"])
        assertEquals("pq", passthroughEdr["target-trc"])
        assertEquals("568", passthroughEdr["target-peak"])
        assertEquals("inf", passthroughEdr["target-contrast"])
        assertEquals("no", passthroughEdr["hdr-compute-peak"])
        assertEquals("no", passthroughEdr["inverse-tone-mapping"])
        assertEquals("1.0", passthroughEdr["tone-mapping-max-boost"])
        assertEquals("st2094-10", passthroughEdr["tone-mapping"])

        val passthroughHlg = MpvVideoTuning.hdrOptionsFor(
            HdrOutputMode.HDR_PASSTHROUGH,
            displayHdr = hardwareHbmHdrLcd,
        ).toMap()
        assertEquals("yes", passthroughHlg["target-colorspace-hint"])
        assertEquals("target", passthroughHlg["target-colorspace-hint-mode"])
        assertEquals("bt.2020", passthroughHlg["target-prim"])
        assertEquals("hlg", passthroughHlg["target-trc"])
        assertEquals("540", passthroughHlg["target-peak"])
        assertEquals("inf", passthroughHlg["target-contrast"])
        assertEquals("no", passthroughHlg["hdr-compute-peak"])

        val passthroughPqOnly = MpvVideoTuning.hdrOptionsFor(
            HdrOutputMode.HDR_PASSTHROUGH,
            displayHdr = pqOnlyHdr,
        ).toMap()
        assertEquals("pq", passthroughPqOnly["target-trc"])
        assertEquals("600", passthroughPqOnly["target-peak"])
        assertEquals("inf", passthroughPqOnly["target-contrast"])

        val passthroughFallback = MpvVideoTuning.hdrOptionsFor(
            HdrOutputMode.HDR_PASSTHROUGH,
            displayHdr = DisplayHdrProfile.UNKNOWN_SDR,
        ).toMap()
        assertEquals("no", passthroughFallback["target-colorspace-hint"])
        assertEquals("display-p3", passthroughFallback["target-prim"])
        assertEquals("gamma2.2", passthroughFallback["target-trc"])
        assertEquals("auto", passthroughFallback["target-contrast"])
        assertEquals("no", passthroughFallback["hdr-compute-peak"])

        val passthroughViaColorPipeline = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = true,
            hdrMode = HdrOutputMode.HDR_PASSTHROUGH,
            sdrMode = SdrOutputMode.NATIVE_PASSTHROUGH,
            displayHdr = hardwareHbmHdrLcd,
            userToneMapping = ToneMappingMode.SPLINE,
        ).toMap()
        assertEquals("hlg", passthroughViaColorPipeline["target-trc"])
        assertEquals("540", passthroughViaColorPipeline["target-peak"])
        assertEquals("inf", passthroughViaColorPipeline["target-contrast"])

        val p3Bright = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.P3_BRIGHT).toMap()
        assertEquals("no", p3Bright["target-colorspace-hint"])
        assertEquals("display-p3", p3Bright["target-prim"])
        assertEquals("140", p3Bright["target-peak"])
        assertEquals("1.5", p3Bright["tone-mapping-max-boost"])
        assertEquals("yes", p3Bright["hdr-compute-peak"])
        assertEquals("99.8", p3Bright["hdr-peak-percentile"])
        assertEquals("20", p3Bright["hdr-peak-decay-rate"])
        assertEquals("1.0", p3Bright["hdr-scene-threshold-low"])
        assertEquals("6.0", p3Bright["hdr-scene-threshold-high"])
        assertEquals("0.35", p3Bright["hdr-contrast-recovery"])

        val p3BrightPerf = MpvVideoTuning.hdrOptionsFor(
            HdrOutputMode.P3_BRIGHT,
            profile = VideoQualityProfile.PERFORMANCE,
        ).toMap()
        assertEquals("no", p3BrightPerf["hdr-compute-peak"])

        val p3Cinema = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.P3_CINEMA).toMap()
        assertEquals("no", p3Cinema["target-colorspace-hint"])
        assertEquals("203", p3Cinema["target-peak"])
        assertEquals("1.0", p3Cinema["tone-mapping-max-boost"])

        assertEquals(HdrOutputMode.P3_BRIGHT, HdrOutputMode.fromId(null))
        assertEquals(SdrOutputMode.NATIVE_PASSTHROUGH, SdrOutputMode.fromId(null))
        assertEquals(ToneMappingMode.ST2094_10, ToneMappingMode.fromId("st2094-10"))
        assertEquals(ToneMappingMode.ST2094_40, ToneMappingMode.fromId("st2094-40"))
        assertEquals(DebandMode.AUTO, DebandMode.fromId(null))
    }

    @Test
    fun sdrAndHdrColorPipelinesStayStrictlyIsolatedAndRouteByDisplayHardware() {
        val edrOled = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = true,
            maxLuminanceNits = 1000f,
            hdrSdrRatioAvailable = true,
            hdrSdrRatio = 2.8f,
        )
        val hardwareHbmHdrLcd = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = true,
            maxLuminanceNits = 540f,
            hdrSdrRatioAvailable = false,
            hdrSdrRatio = 1.0f,
        )
        val pqOnlyHdr = DisplayHdrProfile(
            supportsHdr = true,
            supportsPq = true,
            supportsHlg = false,
            maxLuminanceNits = 600f,
            hdrSdrRatioAvailable = false,
        )
        val sdrOnlyPanel = DisplayHdrProfile.UNKNOWN_SDR

        assertEquals(InverseHdrRoute.EDR_PQ, edrOled.resolveInverseHdrRoute())
        assertEquals(InverseHdrRoute.HARDWARE_HLG, hardwareHbmHdrLcd.resolveInverseHdrRoute())
        assertEquals(InverseHdrRoute.HARDWARE_PQ, pqOnlyHdr.resolveInverseHdrRoute())
        assertEquals(InverseHdrRoute.P3_FALLBACK, sdrOnlyPanel.resolveInverseHdrRoute())

        val sdrNative = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = false,
            hdrMode = HdrOutputMode.P3_BRIGHT,
            sdrMode = SdrOutputMode.NATIVE_PASSTHROUGH,
            displayHdr = hardwareHbmHdrLcd,
            userToneMapping = ToneMappingMode.ST2094_10,
        ).toMap()
        assertEquals("no", sdrNative["inverse-tone-mapping"])
        assertEquals("no", sdrNative["hdr-compute-peak"])
        assertEquals("st2094-10", sdrNative["tone-mapping"])
        assertEquals("yes", sdrNative["target-colorspace-hint"])
        assertEquals("source", sdrNative["target-colorspace-hint-mode"])
        assertEquals("yes", sdrNative["target-colorspace-hint-strict"])
        assertEquals("auto", sdrNative["target-prim"])
        assertEquals("auto", sdrNative["target-trc"])
        assertEquals("auto", sdrNative["target-contrast"])

        val sdrCinema = MpvVideoTuning.sdrOptionsFor(
            mode = SdrOutputMode.CINEMA_BT1886,
            displayHdr = hardwareHbmHdrLcd,
            userToneMapping = ToneMappingMode.ST2094_40,
        ).toMap()
        assertEquals("bt.1886", sdrCinema["target-trc"])
        assertEquals("auto", sdrCinema["target-colorspace-hint"])
        assertEquals("no", sdrCinema["hdr-compute-peak"])
        assertEquals("st2094-40", sdrCinema["tone-mapping"])
        assertEquals("auto", sdrCinema["target-contrast"])
        assertEquals("no", sdrCinema["inverse-tone-mapping"])

        // Tier 1: EDR OLED -> PQ with dynamic headroom peak, bt.2446a & inf contrast (no black lift).
        val edrInverse = MpvVideoTuning.sdrOptionsFor(
            mode = SdrOutputMode.INVERSE_HDR,
            displayHdr = edrOled,
            userToneMapping = ToneMappingMode.ST2094_10,
        ).toMap()
        assertEquals("yes", edrInverse["inverse-tone-mapping"])
        assertEquals("no", edrInverse["hdr-compute-peak"])
        assertEquals("bt.2446a", edrInverse["tone-mapping"])
        assertEquals("yes", edrInverse["target-colorspace-hint"])
        assertEquals("target", edrInverse["target-colorspace-hint-mode"])
        assertEquals("yes", edrInverse["target-colorspace-hint-strict"])
        assertEquals("bt.2020", edrInverse["target-prim"])
        assertEquals("pq", edrInverse["target-trc"])
        assertEquals("568", edrInverse["target-peak"])
        assertEquals("inf", edrInverse["target-contrast"])

        // Tier 2: 900 nit HBM HDR LCD without hdrSdrRatio (e.g. OPPO Pad 3 Pro) -> HLG relative HDR.
        val hlgInverse = MpvVideoTuning.sdrOptionsFor(
            mode = SdrOutputMode.INVERSE_HDR,
            displayHdr = hardwareHbmHdrLcd,
            userToneMapping = ToneMappingMode.ST2094_10,
        ).toMap()
        assertEquals("yes", hlgInverse["inverse-tone-mapping"])
        assertEquals("no", hlgInverse["hdr-compute-peak"])
        assertEquals("bt.2446a", hlgInverse["tone-mapping"])
        assertEquals("yes", hlgInverse["target-colorspace-hint"])
        assertEquals("target", hlgInverse["target-colorspace-hint-mode"])
        assertEquals("yes", hlgInverse["target-colorspace-hint-strict"])
        assertEquals("bt.2020", hlgInverse["target-prim"])
        assertEquals("hlg", hlgInverse["target-trc"])
        assertEquals("540", hlgInverse["target-peak"])
        assertEquals("inf", hlgInverse["target-contrast"])

        // Tier 3: PQ-only HDR display without HLG.
        val pqFallback = MpvVideoTuning.sdrOptionsFor(
            mode = SdrOutputMode.INVERSE_HDR,
            displayHdr = pqOnlyHdr,
        ).toMap()
        assertEquals("pq", pqFallback["target-trc"])
        assertEquals("600", pqFallback["target-peak"])
        assertEquals("inf", pqFallback["target-contrast"])

        // Tier 4: SDR-only display -> safe Display P3 fallback, never raw PQ/HLG.
        val sdrFallback = MpvVideoTuning.sdrOptionsFor(
            mode = SdrOutputMode.INVERSE_HDR,
            displayHdr = sdrOnlyPanel,
            userToneMapping = ToneMappingMode.SPLINE,
        ).toMap()
        assertEquals("no", sdrFallback["inverse-tone-mapping"])
        assertEquals("no", sdrFallback["target-colorspace-hint"])
        assertEquals("display-p3", sdrFallback["target-prim"])
        assertEquals("gamma2.2", sdrFallback["target-trc"])
        assertEquals("spline", sdrFallback["tone-mapping"])

        // True HDR content always restores user tone-mapping and enables hdr-compute-peak.
        val hdrActive = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = true,
            hdrMode = HdrOutputMode.P3_BRIGHT,
            sdrMode = SdrOutputMode.INVERSE_HDR,
            contrastRecovery = 0.4f,
            displayHdr = hardwareHbmHdrLcd,
            profile = VideoQualityProfile.REFERENCE,
            userToneMapping = ToneMappingMode.ST2094_10,
        ).toMap()
        assertEquals("no", hdrActive["inverse-tone-mapping"])
        assertEquals("yes", hdrActive["hdr-compute-peak"])
        assertEquals("st2094-10", hdrActive["tone-mapping"])
        assertEquals("display-p3", hdrActive["target-prim"])
        assertEquals("0.40", hdrActive["hdr-contrast-recovery"])
    }
}
