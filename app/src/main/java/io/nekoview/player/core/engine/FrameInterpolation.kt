package io.nekoview.player.core.engine

import kotlin.math.abs

enum class FrameRateTarget(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    OFF(
        id = "off",
        label = "关闭（原生）",
        shortLabel = "关",
        description = "不插帧，最低功耗原生节奏",
    ),
    MATCH_SOURCE(
        id = "match_source",
        label = "原帧匹配",
        shortLabel = "匹配",
        description = "不插帧，自动把屏幕切到片源整数倍刷新率消抖",
    ),
    MULT_2X(
        id = "mult_2x",
        label = "×2 倍率平滑",
        shortLabel = "×2",
        description = "24→48fps / 30→60fps，最自然少伪影（推荐）",
    ),
    MULT_3X(
        id = "mult_3x",
        label = "×3 倍率平滑",
        shortLabel = "×3",
        description = "24→72fps / 30→90fps，流畅度与自然度均衡",
    ),
    FIXED_60(
        id = "fixed_60",
        label = "目标 60 fps",
        shortLabel = "60",
        description = "请求 60Hz 屏幕档位并平稳输出，省电均衡",
    ),
    FIXED_90(
        id = "fixed_90",
        label = "目标 90 fps",
        shortLabel = "90",
        description = "请求 90Hz 甜点档位，大屏平板顺滑不腻",
    ),
    FIXED_120(
        id = "fixed_120",
        label = "目标 120 fps",
        shortLabel = "120",
        description = "请求 120Hz 高刷档位，运动画面极度丝滑",
    );

    companion object {
        fun fromId(id: String?): FrameRateTarget = entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class InterpolationFilter(
    val id: String,
    val label: String,
    val description: String,
) {
    OVERSAMPLE("oversample", "Oversample", "极少重影与伪影（推荐）"),
    MITCHELL("mitchell", "Mitchell", "柔和平滑，电影感过渡"),
    CATMULL_ROM("catmull_rom", "Catmull-Rom", "线条较锐，略带振铃风险");

    companion object {
        fun fromId(id: String?): InterpolationFilter = entries.firstOrNull { it.id == id } ?: OVERSAMPLE
    }
}

data class FramePacingPlan(
    val targetFps: Double?, // null when OFF
    val shouldInterpolate: Boolean,
    val preferredDisplayHz: Float?, // Best physical refresh rate to request from Android Display
    val videoSync: String, // "audio" | "display-resample"
    val tscale: String,
)

/**
 * Pure planner translating user-selected multiplier/fixed FPS tier + source FPS
 * into concrete mpv sync/tscale options and optimal physical display refresh rate.
 */
object FrameInterpolationPlanner {

    fun plan(
        sourceFps: Double,
        target: FrameRateTarget,
        filter: InterpolationFilter,
        availableDisplayRates: List<Float> = emptyList(),
    ): FramePacingPlan {
        if (target == FrameRateTarget.OFF) {
            return FramePacingPlan(
                targetFps = null,
                shouldInterpolate = false,
                preferredDisplayHz = null,
                videoSync = "audio",
                tscale = filter.id,
            )
        }

        val safeSource = if (sourceFps in 10.0..144.0) sourceFps else 23.976
        val desiredFps: Double = when (target) {
            FrameRateTarget.OFF -> safeSource
            FrameRateTarget.MATCH_SOURCE -> safeSource
            FrameRateTarget.MULT_2X -> (safeSource * 2.0).coerceAtMost(120.0)
            FrameRateTarget.MULT_3X -> (safeSource * 3.0).coerceAtMost(120.0)
            FrameRateTarget.FIXED_60 -> maxOf(60.0, safeSource)
            FrameRateTarget.FIXED_90 -> maxOf(90.0, safeSource)
            FrameRateTarget.FIXED_120 -> maxOf(120.0, safeSource)
        }

        val shouldInterpolate = target != FrameRateTarget.MATCH_SOURCE && desiredFps > safeSource + 1.0
        val bestDisplayHz = pickBestDisplayHz(
            desiredFps = desiredFps,
            sourceFps = safeSource,
            preferIntegerMultiple = target == FrameRateTarget.MATCH_SOURCE,
            availableRates = availableDisplayRates,
        )

        return FramePacingPlan(
            targetFps = desiredFps,
            shouldInterpolate = shouldInterpolate,
            preferredDisplayHz = bestDisplayHz,
            videoSync = "display-resample",
            tscale = filter.id,
        )
    }

    /**
     * Picks the lowest physical display refresh rate that accommodates desiredFps cleanly
     * (never blindly jumping straight to 144Hz for 24fps interpolation unless it's an exact match).
     */
    fun pickBestDisplayHz(
        desiredFps: Double,
        sourceFps: Double,
        preferIntegerMultiple: Boolean,
        availableRates: List<Float>,
    ): Float? {
        if (availableRates.isEmpty()) return desiredFps.toFloat()
        val sorted = availableRates.distinct().sorted()

        if (preferIntegerMultiple) {
            // For 23.976/24fps -> prefer 120/144/96/72/48Hz exact integer multiple over 60Hz (which judders!).
            val exact = sorted.firstOrNull { hz ->
                if (hz < sourceFps - 0.5f) return@firstOrNull false
                val ratio = hz / sourceFps
                abs(ratio - kotlin.math.round(ratio)) < 0.03
            }
            if (exact != null) return exact
        }

        // First look for a display rate closely matching desiredFps (e.g., 60Hz for 60fps, 90Hz for 90fps).
        val closeMatch = sorted.firstOrNull { abs(it - desiredFps) <= 2.5 }
        if (closeMatch != null) return closeMatch

        // Otherwise pick the smallest display rate >= desiredFps (avoids needlessly driving 144Hz).
        return sorted.firstOrNull { it >= desiredFps - 1.0 } ?: sorted.last()
    }
}
