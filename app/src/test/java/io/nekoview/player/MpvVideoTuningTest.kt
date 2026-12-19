package io.nekoview.player

import io.nekoview.player.core.engine.MpvVideoTuning
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvVideoTuningTest {

    @Test
    fun balancedHqEnablesEwaLanczosSigmoidAndDithering() {
        val opts = MpvVideoTuning.optionsFor(VideoQualityProfile.BALANCED_HQ, debandEnabled = true).toMap()
        assertEquals("ewa_lanczos", opts["scale"])
        assertEquals("catmull_rom", opts["cscale"])
        assertEquals("mitchell", opts["dscale"])
        assertEquals("yes", opts["sigmoid-upscaling"])
        assertEquals("yes", opts["linear-downscaling"])
        assertEquals("perceptual", opts["gamut-mapping-mode"])
        assertEquals("auto", opts["dither-depth"])
        assertEquals("fruit", opts["dither"])
        assertEquals("yes", opts["deband"])
        assertFalse(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.BALANCED_HQ))
    }

    @Test
    fun referenceProfilePairsSSimDownscalerWithLinearDownscalingOff() {
        val opts = MpvVideoTuning.optionsFor(VideoQualityProfile.REFERENCE, debandEnabled = false).toMap()
        assertEquals("ewa_lanczossharp", opts["scale"])
        assertEquals("ewa_lanczos", opts["cscale"])
        assertEquals("no", opts["linear-downscaling"])
        assertEquals("no", opts["deband"])
        assertTrue(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.REFERENCE))
    }

    @Test
    fun performanceProfileKeepsSpline36AndDithering() {
        val opts = MpvVideoTuning.optionsFor(VideoQualityProfile.PERFORMANCE, debandEnabled = false).toMap()
        assertEquals("spline36", opts["scale"])
        assertEquals("no", opts["sigmoid-upscaling"])
        assertEquals("auto", opts["dither-depth"])
        assertEquals("fruit", opts["dither"])
        assertFalse(MpvVideoTuning.shouldUseSSimDownscaler(VideoQualityProfile.PERFORMANCE))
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
    fun hdrOutputModesConfigurePassthroughAndBrightP3Correctly() {
        val passthrough = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.HDR_PASSTHROUGH, contrastRecovery = 0.45f).toMap()
        assertEquals("yes", passthrough["target-colorspace-hint"])
        assertEquals("source", passthrough["target-colorspace-hint-mode"])
        assertEquals("auto", passthrough["target-peak"])
        assertEquals("99.8", passthrough["hdr-peak-percentile"])
        assertEquals("0.45", passthrough["hdr-contrast-recovery"])
        assertEquals("3.5", passthrough["hdr-contrast-smoothness"])

        val p3Bright = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.P3_BRIGHT).toMap()
        assertEquals("no", p3Bright["target-colorspace-hint"])
        assertEquals("display-p3", p3Bright["target-prim"])
        assertEquals("140", p3Bright["target-peak"])
        assertEquals("1.5", p3Bright["tone-mapping-max-boost"])
        assertEquals("99.8", p3Bright["hdr-peak-percentile"])
        assertEquals("0.35", p3Bright["hdr-contrast-recovery"])

        val p3Cinema = MpvVideoTuning.hdrOptionsFor(HdrOutputMode.P3_CINEMA).toMap()
        assertEquals("no", p3Cinema["target-colorspace-hint"])
        assertEquals("203", p3Cinema["target-peak"])
        assertEquals("1.0", p3Cinema["tone-mapping-max-boost"])

        assertEquals(HdrOutputMode.P3_BRIGHT, HdrOutputMode.fromId(null))
        assertEquals(ToneMappingMode.ST2094_10, ToneMappingMode.fromId("st2094-10"))
        assertEquals(ToneMappingMode.ST2094_40, ToneMappingMode.fromId("st2094-40"))
    }
}
