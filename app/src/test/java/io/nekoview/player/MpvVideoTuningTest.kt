package io.nekoview.player

import io.nekoview.player.core.engine.MpvVideoTuning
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
}
