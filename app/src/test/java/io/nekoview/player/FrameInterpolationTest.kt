package io.nekoview.player

import io.nekoview.player.core.engine.FrameInterpolationPlanner
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.InterpolationFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameInterpolationTest {

    // OPPO Pad 3 Pro refresh rate modes
    private val padRates = listOf(60f, 90f, 120f, 144f)

    @Test
    fun offDisablesInterpolationAndUsesAudioSync() {
        val plan = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.OFF, InterpolationFilter.OVERSAMPLE, padRates)
        assertNull(plan.targetFps)
        assertFalse(plan.shouldInterpolate)
        assertNull(plan.preferredDisplayHz)
        assertEquals("audio", plan.videoSync)
    }

    @Test
    fun matchSourcePrefersExactIntegerMultipleWithoutInterpolating() {
        val plan = FrameInterpolationPlanner.plan(24.0, FrameRateTarget.MATCH_SOURCE, InterpolationFilter.OVERSAMPLE, padRates)
        assertFalse(plan.shouldInterpolate)
        // 120Hz = 5x 24fps (exact multiple, lower power than 144Hz)
        assertEquals(120f, plan.preferredDisplayHz)
        assertEquals("display-resample", plan.videoSync)
    }

    @Test
    fun multiplierTiersAvoidJumpingBlindlyTo144Hz() {
        val x2 = FrameInterpolationPlanner.plan(24.0, FrameRateTarget.MULT_2X, InterpolationFilter.OVERSAMPLE, padRates)
        assertTrue(x2.shouldInterpolate)
        assertEquals(48.0, x2.targetFps!!, 0.01)
        assertEquals(60f, x2.preferredDisplayHz)

        val x3 = FrameInterpolationPlanner.plan(24.0, FrameRateTarget.MULT_3X, InterpolationFilter.MITCHELL, padRates)
        assertTrue(x3.shouldInterpolate)
        assertEquals(72.0, x3.targetFps!!, 0.01)
        assertEquals(90f, x3.preferredDisplayHz)
        assertEquals("mitchell", x3.tscale)
    }

    @Test
    fun fixedTiersMatchExactDisplayModesAndNeverDownscale60Fps() {
        val p60 = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.FIXED_60, InterpolationFilter.OVERSAMPLE, padRates)
        assertEquals(60.0, p60.targetFps!!, 0.01)
        assertEquals(60f, p60.preferredDisplayHz)

        val p90 = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.FIXED_90, InterpolationFilter.OVERSAMPLE, padRates)
        assertEquals(90.0, p90.targetFps!!, 0.01)
        assertEquals(90f, p90.preferredDisplayHz)

        val src60To60 = FrameInterpolationPlanner.plan(60.0, FrameRateTarget.FIXED_60, InterpolationFilter.OVERSAMPLE, padRates)
        assertFalse(src60To60.shouldInterpolate)
        assertEquals(60f, src60To60.preferredDisplayHz)

        // Caps 2x of 60fps at 120fps instead of forcing 144Hz
        val src60x2 = FrameInterpolationPlanner.plan(60.0, FrameRateTarget.MULT_2X, InterpolationFilter.CATMULL_ROM, padRates)
        assertEquals(120.0, src60x2.targetFps!!, 0.01)
        assertEquals(120f, src60x2.preferredDisplayHz)
    }
}
