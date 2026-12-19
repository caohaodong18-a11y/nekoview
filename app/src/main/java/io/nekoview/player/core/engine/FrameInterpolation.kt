package io.nekoview.player.core.engine

import kotlin.math.abs

enum class FrameRateTarget(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    MATCH_SOURCE(
        id = "match_source",
        label = "原帧整数倍去抖（推荐）",
        shortLabel = "去抖",
        description = "不插帧、零果冻，自动把屏幕切到片源整数倍刷新率（如 24fps→120Hz 5×）",
    ),
    OFF(
        id = "off",
        label = "关闭（跟随系统）",
        shortLabel = "关",
        description = "不切换屏幕刷新率，保持系统默认节奏",
    );

    companion object {
        fun fromId(id: String?): FrameRateTarget = when (id) {
            OFF.id -> OFF
            else -> MATCH_SOURCE
        }
    }
}

data class FramePacingPlan(
    val preferredDisplayHz: Float?, // Best physical refresh rate to request from Android Display
    val videoSync: String, // "audio" | "display-resample"
)

/**
 * Pure planner translating source FPS + available display refresh rates into an
 * exact integer-multiple refresh-rate mode (no frame interpolation, zero jelly).
 */
object FrameInterpolationPlanner {

    fun plan(
        sourceFps: Double,
        target: FrameRateTarget,
        availableDisplayRates: List<Float> = emptyList(),
    ): FramePacingPlan {
        if (target == FrameRateTarget.OFF) {
            return FramePacingPlan(
                preferredDisplayHz = null,
                videoSync = "audio",
            )
        }

        val safeSource = if (sourceFps in 10.0..144.0) sourceFps else 23.976
        val bestDisplayHz = pickBestDisplayHz(
            sourceFps = safeSource,
            availableRates = availableDisplayRates,
        )

        return FramePacingPlan(
            preferredDisplayHz = bestDisplayHz,
            videoSync = "display-resample",
        )
    }

    /**
     * Picks the lowest physical display refresh rate that is an exact integer multiple
     * of sourceFps (e.g. 23.976/24fps -> 120Hz = 5x instead of 60Hz 3:2 pulldown judder;
     * 30fps -> 60Hz/120Hz; 25fps -> 50Hz/100Hz; 60fps -> 60Hz/120Hz).
     */
    fun pickBestDisplayHz(
        sourceFps: Double,
        availableRates: List<Float>,
    ): Float? {
        if (availableRates.isEmpty()) return null
        val sorted = availableRates.distinct().sorted()

        // Prefer the lowest exact integer multiple >= 50Hz (skips flicker-prone 48Hz on high-refresh panels).
        val isExactMultiple: (Float) -> Boolean = { hz ->
            if (hz < sourceFps - 0.5) {
                false
            } else {
                val ratio = hz / sourceFps
                abs(ratio - kotlin.math.round(ratio)) < 0.03
            }
        }
        val exactHigh = sorted.firstOrNull { hz -> hz >= 50f && isExactMultiple(hz) }
        if (exactHigh != null) return exactHigh

        val exactAny = sorted.firstOrNull(isExactMultiple)
        if (exactAny != null) return exactAny

        // Fallback: prefer 120Hz if available (minimizes judder across 24/30/60fps), else smallest >= sourceFps.
        val hz120 = sorted.firstOrNull { abs(it - 120f) <= 2.5f && it >= sourceFps - 0.5 }
        if (hz120 != null) return hz120

        return sorted.firstOrNull { it >= sourceFps - 0.5 } ?: sorted.last()
    }
}
