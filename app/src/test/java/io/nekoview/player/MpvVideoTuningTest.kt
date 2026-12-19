package io.nekoview.player

import io.nekoview.player.core.engine.EffectiveDeband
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
    fun referenceProfileAvoidsRedundantEwaChromaWhenCustomChromaShaderActive() {
        val withCfl = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.REFERENCE,
            effectiveDeband = EffectiveDeband.OFF,
            usesCustomChromaShader = true,
        ).toMap()
        assertEquals("ewa_lanczossharp", withCfl["scale"])
        assertEquals("catmull_rom", withCfl["cscale"])
        assertEquals("no", withCfl["linear-downscaling"])
        assertEquals("no", withCfl["deband"])
        assertEquals("error-diffusion", withCfl["dither"])
        assertEquals("sierra-lite", withCfl["error-diffusion"])
        assertTrue(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.REFERENCE))

        val withoutCustomChroma = MpvVideoTuning.optionsFor(
            profile = VideoQualityProfile.REFERENCE,
            effectiveDeband = EffectiveDeband.STRONG_2PASS,
            usesCustomChromaShader = false,
        ).toMap()
        assertEquals("ewa_lanczos", withoutCustomChroma["cscale"])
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
    fun smartDebandDisablesOn10BitAndUsesSinglePassOn8Bit() {
        assertEquals(EffectiveDeband.LIGHT_1PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 8))
        assertEquals(EffectiveDeband.LIGHT_1PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 0))
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 10))
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.AUTO, 12))
        assertEquals(EffectiveDeband.STRONG_2PASS, MpvVideoTuning.resolveEffectiveDeband(DebandMode.ON, 10))
        assertEquals(EffectiveDeband.OFF, MpvVideoTuning.resolveEffectiveDeband(DebandMode.OFF, 8))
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
    fun hdrOutputModesConfigurePassthroughDecayRateAndBrightP3Correctly() {
        val passthrough = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.HDR_PASSTHROUGH, contrastRecovery = 0.45f).toMap()
        assertEquals("yes", passthrough["target-colorspace-hint"])
        assertEquals("source", passthrough["target-colorspace-hint-mode"])
        assertEquals("auto", passthrough["target-peak"])
        assertEquals("auto", passthrough["target-contrast"])
        assertEquals("no", passthrough["inverse-tone-mapping"])
        assertEquals("99.8", passthrough["hdr-peak-percentile"])
        assertEquals("20", passthrough["hdr-peak-decay-rate"])
        assertEquals("1.0", passthrough["hdr-scene-threshold-low"])
        assertEquals("6.0", passthrough["hdr-scene-threshold-high"])
        assertEquals("0.45", passthrough["hdr-contrast-recovery"])
        assertEquals("3.5", passthrough["hdr-contrast-smoothness"])

        val p3Bright = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.P3_BRIGHT).toMap()
        assertEquals("no", p3Bright["target-colorspace-hint"])
        assertEquals("display-p3", p3Bright["target-prim"])
        assertEquals("140", p3Bright["target-peak"])
        assertEquals("1.5", p3Bright["tone-mapping-max-boost"])
        assertEquals("99.8", p3Bright["hdr-peak-percentile"])
        assertEquals("20", p3Bright["hdr-peak-decay-rate"])
        assertEquals("1.0", p3Bright["hdr-scene-threshold-low"])
        assertEquals("6.0", p3Bright["hdr-scene-threshold-high"])
        assertEquals("0.35", p3Bright["hdr-contrast-recovery"])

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
    fun sdrAndHdrColorPipelinesStayStrictlyIsolated() {
        val sdrNative = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = false,
            hdrMode = HdrOutputMode.P3_BRIGHT,
            sdrMode = SdrOutputMode.NATIVE_PASSTHROUGH,
        ).toMap()
        assertEquals("no", sdrNative["inverse-tone-mapping"])
        assertEquals("yes", sdrNative["target-colorspace-hint"])
        assertEquals("source", sdrNative["target-colorspace-hint-mode"])
        assertEquals("auto", sdrNative["target-prim"])
        assertEquals("auto", sdrNative["target-trc"])
        assertEquals("auto", sdrNative["target-contrast"])

        val sdrCinema = MpvVideoTuning.sdrOptionsFor(SdrOutputMode.CINEMA_BT1886).toMap()
        assertEquals("bt.1886", sdrCinema["target-trc"])
        assertEquals("auto", sdrCinema["target-colorspace-hint"])
        assertEquals("auto", sdrCinema["target-contrast"])
        assertEquals("no", sdrCinema["inverse-tone-mapping"])

        val sdrInverseHdr = MpvVideoTuning.sdrOptionsFor(SdrOutputMode.INVERSE_HDR).toMap()
        assertEquals("yes", sdrInverseHdr["inverse-tone-mapping"])
        assertEquals("yes", sdrInverseHdr["target-colorspace-hint"])
        assertEquals("target", sdrInverseHdr["target-colorspace-hint-mode"])
        assertEquals("bt.2020", sdrInverseHdr["target-prim"])
        assertEquals("pq", sdrInverseHdr["target-trc"])
        assertEquals("500", sdrInverseHdr["target-peak"])

        val hdrActive = MpvVideoTuning.colorOutputOptionsFor(
            isHdrContent = true,
            hdrMode = HdrOutputMode.P3_BRIGHT,
            sdrMode = SdrOutputMode.INVERSE_HDR,
            contrastRecovery = 0.4f,
        ).toMap()
        assertEquals("no", hdrActive["inverse-tone-mapping"])
        assertEquals("display-p3", hdrActive["target-prim"])
        assertEquals("0.40", hdrActive["hdr-contrast-recovery"])
    }
}
