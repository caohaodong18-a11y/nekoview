package io.nekoview.player

import io.nekoview.player.core.engine.FrameInterpolationPlanner
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.InterpolationFilter
import io.nekoview.player.core.engine.PlayerKernel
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

    @Test
    fun smoothMotionKernelPrefers120HzIntegerMultipleOver60HzLock() {
        val x2 = FrameInterpolationPlanner.plan(
            sourceFps = 23.976,
            target = FrameRateTarget.MULT_2X,
            filter = InterpolationFilter.OVERSAMPLE,
            availableDisplayRates = padRates,
            kernel = PlayerKernel.MEDIA3_SMOOTH,
        )
        assertTrue(x2.shouldInterpolate)
        // Must pick 120Hz (5x 24fps) instead of locking panel to 60Hz (3:2 judder)
        assertEquals(120f, x2.preferredDisplayHz)
        // SmoothMotionConfig strictly requires maxFps in 60..120
        assertEquals(60, x2.smoothMaxFps)

        val fixed60 = FrameInterpolationPlanner.plan(
            sourceFps = 24.0,
            target = FrameRateTarget.FIXED_60,
            filter = InterpolationFilter.OVERSAMPLE,
            availableDisplayRates = padRates,
            kernel = PlayerKernel.MEDIA3_SMOOTH,
        )
        assertEquals(120f, fixed60.preferredDisplayHz)
        assertEquals(60, fixed60.smoothMaxFps)

        val fixed120 = FrameInterpolationPlanner.plan(
            sourceFps = 30.0,
            target = FrameRateTarget.FIXED_120,
            filter = InterpolationFilter.OVERSAMPLE,
            availableDisplayRates = padRates,
            kernel = PlayerKernel.MEDIA3_SMOOTH,
        )
        assertEquals(120f, fixed120.preferredDisplayHz)
        assertEquals(120, fixed120.smoothMaxFps)

        // Formal invariant: every (target, sourceFps) combination stays within SmoothMotion's [60, 120] range
        val sampleRates = listOf(0.0, 15.0, 23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 60.0, 120.0, 144.0)
        for (target in FrameRateTarget.entries) {
            for (fps in sampleRates) {
                val p = FrameInterpolationPlanner.plan(fps, target, InterpolationFilter.OVERSAMPLE, padRates, PlayerKernel.MEDIA3_SMOOTH)
                assertTrue("smoothMaxFps out of range for $target@$fps: ${p.smoothMaxFps}", p.smoothMaxFps in 60..120)
            }
        }
    }
}
