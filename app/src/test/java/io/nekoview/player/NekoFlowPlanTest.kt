package io.nekoview.player

import io.github.ivorisnoob.smoothmotion.core.ComputeMotionPlan
import io.github.ivorisnoob.smoothmotion.core.SmoothQualityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NekoFlowPlanTest {

    @Test
    fun animeAntiJellyGridIs4xFinerThanStock320On1080p() {
        val stock = ComputeMotionPlan.levels(1920, 1080, 320).first()
        val neko = ComputeMotionPlan.levels(1920, 1080, SmoothQualityProfile.ANIME_ANTI_JELLY.level0LongSide).first()

        assertEquals(320, stock.w)
        assertEquals(640, neko.w)
        assertEquals(360, neko.h)

        val stockBlocks = ComputeMotionPlan.fieldSize(stock)
        val nekoBlocks = ComputeMotionPlan.fieldSize(neko)
        // Exact 4x level-0 pixel resolution (640x360 vs 320x180 -> 80x45 vs 40x23 blocks)
        assertEquals(stock.w * stock.h * 4, neko.w * neko.h)
        assertEquals(80, nekoBlocks.w)
        assertEquals(45, nekoBlocks.h)
        assertTrue(nekoBlocks.w * nekoBlocks.h > stockBlocks.w * stockBlocks.h * 3)
    }

    @Test
    fun allQualityProfilesHoldSafeAntiJellyInvariants() {
        for (p in SmoothQualityProfile.entries) {
            assertTrue(p.level0LongSide in 320..768)
            assertTrue(p.lambda in 0.0005f..0.05f)
            assertTrue(p.fbThresholdPx > 0f)
            assertTrue(p.photoThreshold in 0.05f..0.6f)
            assertTrue(p.areaMaskStrength in 0..255)
        }
        assertTrue(SmoothQualityProfile.ANIME_ANTI_JELLY.forceAlgo13)
        assertTrue(SmoothQualityProfile.FILM_BALANCED.useCinemaPipeline)
        assertTrue(SmoothQualityProfile.ANIME_ANTI_JELLY.fbThresholdPx < SmoothQualityProfile.FILM_BALANCED.fbThresholdPx)
    }

    @Test
    fun cinemaDenseSizeAlwaysFits16BitAtomicSourceId() {
        val aspectCases = listOf(
            1920 to 1080,
            3840 to 2160,
            2560 to 1080,
            1080 to 1920,
            2048 to 2048,
            640 to 480,
        )
        for ((w, h) in aspectCases) {
            val d = ComputeMotionPlan.denseSize(w, h)
            assertTrue("Dense grid ${d.w}x${d.h} exceeds 16-bit sourceId limit", d.w * d.h <= 65000)
            assertTrue(d.w >= 16 && d.h >= 16)
        }
        val hd = ComputeMotionPlan.denseSize(1920, 1080)
        assertEquals(320, hd.w)
        assertEquals(180, hd.h)
    }
}
