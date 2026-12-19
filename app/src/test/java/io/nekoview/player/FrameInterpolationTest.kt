package io.nekoview.player

import io.nekoview.player.core.engine.FrameInterpolationPlanner
import io.nekoview.player.core.engine.FrameRateTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameInterpolationTest {

    // OPPO Pad 3 Pro refresh rate modes
    private val padRates = listOf(60f, 90f, 120f, 144f)

    @Test
    fun offDisablesRefreshRateSwitchingAndUsesAudioSync() {
        val plan = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.OFF, padRates)
        assertNull(plan.preferredDisplayHz)
        assertEquals("audio", plan.videoSync)
    }

    @Test
    fun matchSourcePrefersLowestExactIntegerMultiple() {
        // 23.976 / 24fps -> 120Hz (5x exact multiple, avoids 60Hz 3:2 pulldown judder and 144Hz power draw)
        val p24 = FrameInterpolationPlanner.plan(24.0, FrameRateTarget.MATCH_SOURCE, padRates)
        assertEquals(120f, p24.preferredDisplayHz)
        assertEquals("display-resample", p24.videoSync)

        val p23976 = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.MATCH_SOURCE, padRates)
        assertEquals(120f, p23976.preferredDisplayHz)

        // 30fps -> 60Hz (2x exact multiple, lowest power)
        val p30 = FrameInterpolationPlanner.plan(30.0, FrameRateTarget.MATCH_SOURCE, padRates)
        assertEquals(60f, p30.preferredDisplayHz)

        // 60fps -> 60Hz (1x exact multiple)
        val p60 = FrameInterpolationPlanner.plan(60.0, FrameRateTarget.MATCH_SOURCE, padRates)
        assertEquals(60f, p60.preferredDisplayHz)

        // When 48Hz is advertised alongside 120Hz, 24fps skips 48Hz in favor of >= 50Hz integer multiple
        val with48Hz = listOf(30f, 48f, 50f, 60f, 90f, 120f, 144f)
        val p24Skip48 = FrameInterpolationPlanner.plan(23.976, FrameRateTarget.MATCH_SOURCE, with48Hz)
        assertEquals(120f, p24Skip48.preferredDisplayHz)
    }

    @Test
    fun matchSourceFallsBackTo120HzWhenNoExactMultipleExists() {
        // 25fps on a 60/90/120/144Hz panel has no exact multiple -> falls back to 120Hz
        val p25 = FrameInterpolationPlanner.plan(25.0, FrameRateTarget.MATCH_SOURCE, padRates)
        assertEquals(120f, p25.preferredDisplayHz)

        // On a 50/60/100/120Hz panel, 25fps picks 50Hz (2x exact multiple)
        val p25Pal = FrameInterpolationPlanner.plan(25.0, FrameRateTarget.MATCH_SOURCE, listOf(50f, 60f, 100f, 120f))
        assertEquals(50f, p25Pal.preferredDisplayHz)
    }

    @Test
    fun legacyFrameRateTargetIdsMigrateSafely() {
        assertEquals(FrameRateTarget.OFF, FrameRateTarget.fromId("off"))
        assertEquals(FrameRateTarget.MATCH_SOURCE, FrameRateTarget.fromId("match_source"))
        assertEquals(FrameRateTarget.MATCH_SOURCE, FrameRateTarget.fromId("fixed_120"))
        assertEquals(FrameRateTarget.MATCH_SOURCE, FrameRateTarget.fromId("mult_2x"))
        assertEquals(FrameRateTarget.MATCH_SOURCE, FrameRateTarget.fromId(null))
    }
}
