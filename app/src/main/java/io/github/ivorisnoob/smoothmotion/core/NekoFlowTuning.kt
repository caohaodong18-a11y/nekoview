package io.github.ivorisnoob.smoothmotion.core

/**
 * NekoFlow anti-jelly quality profiles for the vendored SmoothMotion GLES 3.1 compute pipeline.
 *
 * Original SmoothMotion (Apache-2.0) targeted low-end Adreno 613 with a coarse 320px level-0 grid
 * (48x48px blocks on 1080p) and low coherence lambda (0.006), causing severe jelly/warping artifacts
 * on anime thin lines, subtitles, and occlusions.
 *
 * NekoFlow upgrades the pipeline with 4x finer motion grids (640px), stronger spatial coherence,
 * Algo-13 median anti-artifact blending, and per-pixel Forward-Backward + Photometric occlusion masks.
 */
enum class SmoothQualityProfile(
    val id: String,
    val label: String,
    val description: String,
    val level0LongSide: Int,
    val lambda: Float,
    val forceAlgo13: Boolean,
    val fbThresholdPx: Float,
    val photoThreshold: Float,
    val areaMaskStrength: Int,
) {
    ANIME_ANTI_JELLY(
        id = "anime_anti_jelly",
        label = "动漫抗果冻（推荐）",
        description = "640px 4×精细网格 + 强一致性 + Algo13 中值合成 + 像素级遮挡保护",
        level0LongSide = 640,
        lambda = 0.024f,
        forceAlgo13 = true,
        fbThresholdPx = 5.5f,
        photoThreshold = 0.14f,
        areaMaskStrength = 160,
    ),
    FILM_BALANCED(
        id = "film_balanced",
        label = "电影均衡",
        description = "640px 精细网格 + 自适应 Algo13/21 + 中等像素级遮挡保护",
        level0LongSide = 640,
        lambda = 0.015f,
        forceAlgo13 = false,
        fbThresholdPx = 8.5f,
        photoThreshold = 0.22f,
        areaMaskStrength = 125,
    ),
    FAST_LITE(
        id = "fast_lite",
        label = "省电原版",
        description = "384px 轻量网格，适合中低端芯片低功耗运行",
        level0LongSide = 384,
        lambda = 0.009f,
        forceAlgo13 = false,
        fbThresholdPx = 14.0f,
        photoThreshold = 0.34f,
        areaMaskStrength = 100,
    );

    companion object {
        fun fromId(id: String?): SmoothQualityProfile =
            entries.firstOrNull { it.id == id } ?: ANIME_ANTI_JELLY
    }
}

object NekoFlowTuning {
    @Volatile
    var activeProfile: SmoothQualityProfile = SmoothQualityProfile.ANIME_ANTI_JELLY
}
