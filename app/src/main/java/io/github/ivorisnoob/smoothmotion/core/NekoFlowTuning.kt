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
    val useCinemaPipeline: Boolean = false,
) {
    ANIME_ANTI_JELLY(
        id = "anime_anti_jelly",
        label = "动漫抗果冻（推荐看番）",
        description = "640px 4×精细网格 + 强一致性 + Algo13 中值合成 + 像素级遮挡保护",
        level0LongSide = 640,
        lambda = 0.024f,
        forceAlgo13 = true,
        fbThresholdPx = 5.5f,
        photoThreshold = 0.14f,
        areaMaskStrength = 160,
        useCinemaPipeline = false,
    ),
    FILM_BALANCED(
        id = "film_balanced",
        label = "电影级抗果冻 (Cinema v2)",
        description = "降噪+Sobel梯度匹配 + 纹理自适应平滑 + 引导滤波 + 真Warped FB + 4状态遮挡与4候选边缘渲染",
        level0LongSide = 640,
        lambda = 0.0018f,
        forceAlgo13 = false,
        fbThresholdPx = 8.5f,
        photoThreshold = 0.22f,
        areaMaskStrength = 125,
        useCinemaPipeline = true,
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
        useCinemaPipeline = false,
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
