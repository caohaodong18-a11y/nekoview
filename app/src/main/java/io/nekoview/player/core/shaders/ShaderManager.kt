package io.nekoview.player.core.shaders

import android.content.Context
import java.io.File

enum class ShaderGroup(val label: String) {
    NONE("默认"),
    ARTCNN("新一代 FP16 神经超分 (ArtCNN)"),
    ANIME4K("动漫 Anime4K"),
    NEURAL("通用神经网络 / 空间超分"),
    SHARPEN("轻量锐化增强"),
}

enum class ChromaUpscaler(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val shaderFile: String?,
) {
    OFF(
        id = "off",
        label = "关闭（内置缩放核）",
        shortLabel = "内置",
        description = "由 libplacebo 内置色度核处理，最低功耗",
        shaderFile = null,
    ),
    CFL_PREDICTION(
        id = "cfl_prediction",
        label = "CfL 亮度预测（推荐）",
        shortLabel = "CfL",
        description = "用高精亮度边缘重建 4:2:0 色度（4K/1080p 皆受益），快且无彩边",
        shaderFile = "CfL_Prediction.glsl",
    ),
    CFL_LITE(
        id = "cfl_lite",
        label = "CfL 轻量版",
        shortLabel = "CfL-L",
        description = "更省电的亮度引导色度重建，兼顾续航与色彩边缘锐度",
        shaderFile = "CfL_Prediction_Lite.glsl",
    ),
    KRIG_BILATERAL(
        id = "krig_bilateral",
        label = "KrigBilateral（经典）",
        shortLabel = "Krig",
        description = "传统双边色度上采样，消除红边色溢",
        shaderFile = "KrigBilateral.glsl",
    );

    companion object {
        fun fromId(id: String?): ChromaUpscaler = entries.firstOrNull { it.id == id } ?: CFL_PREDICTION
    }
}

enum class Anime4KPreset(
    val id: String,
    val label: String,
    val group: ShaderGroup,
    val description: String,
    val shaderFiles: List<String>,
) {
    OFF(
        id = "off",
        label = "关闭",
        group = ShaderGroup.NONE,
        description = "原生画质直出（仍享 SSimDownscaler & CfL）",
        shaderFiles = emptyList(),
    ),
    ARTCNN_C4F16(
        id = "artcnn_c4f16",
        label = "ArtCNN C4F16（推荐）",
        group = ShaderGroup.ARTCNN,
        description = "Vulkan FP16 Compute 轻量神机，无油画涂抹感；4K 原片自动零开销跳过",
        shaderFiles = listOf("ArtCNN_C4F16.glsl"),
    ),
    ARTCNN_C4F16_DS(
        id = "artcnn_c4f16_ds",
        label = "ArtCNN C4F16 降噪锐化",
        group = ShaderGroup.ARTCNN,
        description = "FP16 高能效降噪+锐化变体，专治略糊/低码率 720p/1080p 片源",
        shaderFiles = listOf("ArtCNN_C4F16_DS.glsl"),
    ),
    ARTCNN_C4F32(
        id = "artcnn_c4f32",
        label = "ArtCNN C4F32 旗舰",
        group = ShaderGroup.ARTCNN,
        description = "骁龙 8 Gen 3 满血 48K 参数 FP16 神经超分，线条质感天花板",
        shaderFiles = listOf("ArtCNN_C4F32.glsl"),
    ),
    MODE_A_FAST(
        id = "mode_a_fast",
        label = "Anime4K Lite (A)",
        group = ShaderGroup.ANIME4K,
        description = "官方 Mode A 轻量完整链路，线条锐利、续航友好",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_S.glsl",
        ),
    ),
    MODE_A_HQ(
        id = "mode_a_hq",
        label = "Anime4K HQ (A+)",
        group = ShaderGroup.ANIME4K,
        description = "骁龙 8 Gen 3 推荐，官方 VL 满血线条重构与二段超分",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_VL.glsl",
            "Anime4K_Upscale_CNN_x2_VL.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
        ),
    ),
    MODE_B_SOFT(
        id = "mode_b_soft",
        label = "Anime4K Soft (B)",
        group = ShaderGroup.ANIME4K,
        description = "柔和修复 720p/老番振铃与锯齿，线条干净无过锐",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_Soft_VL.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_S.glsl",
        ),
    ),
    MODE_C_RESTORE(
        id = "mode_c_restore",
        label = "Anime4K 降噪 (C)",
        group = ShaderGroup.ANIME4K,
        description = "专治低码率/老番压制噪点与块效应，降噪后清晰超分",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Upscale_Denoise_CNN_x2_VL.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
        ),
    ),
    FSRCNNX_8(
        id = "fsrcnnx_8",
        label = "FSRCNNX 8",
        group = ShaderGroup.NEURAL,
        description = "电影/真人/动漫通吃，轻量神经网络 2x 超分",
        shaderFiles = listOf("FSRCNNX_x2_8-0-4-1.glsl"),
    ),
    FSRCNNX_16(
        id = "fsrcnnx_16",
        label = "FSRCNNX 16",
        group = ShaderGroup.NEURAL,
        description = "旗舰芯片满血神经超分，细节最扎实（较耗电）",
        shaderFiles = listOf("FSRCNNX_x2_16-0-4-1.glsl"),
    ),
    AMD_FSR(
        id = "amd_fsr",
        label = "AMD FSR",
        group = ShaderGroup.NEURAL,
        description = "极低功耗空间超分 + RCAS 锐化，追剧神器",
        shaderFiles = listOf("FSR.glsl"),
    ),
    SSIM_SR(
        id = "ssim_sr",
        label = "SSimSuperRes",
        group = ShaderGroup.NEURAL,
        description = "SSIM 感知超分辨率，线条干净伪影极少",
        shaderFiles = listOf("SSimSuperRes.glsl"),
    ),
    AMD_CAS(
        id = "amd_cas",
        label = "AMD CAS",
        group = ShaderGroup.SHARPEN,
        description = "超轻对比度自适应锐化，几乎零发热救糊片",
        shaderFiles = listOf("CAS.glsl"),
    ),
    ADAPTIVE_SHARPEN(
        id = "adaptive_sharpen",
        label = "Adaptive Sharpen",
        group = ShaderGroup.SHARPEN,
        description = "电影级自适应锐化，质感克制自然",
        shaderFiles = listOf("adaptive-sharpen.glsl"),
    );

    companion object {
        fun fromId(id: String?): Anime4KPreset = entries.firstOrNull { it.id == id } ?: OFF
    }
}

class ShaderManager(private val context: Context) {

    val shaderDir: File
        get() = File(context.filesDir, "shaders")

    @Synchronized
    fun ensureShadersExtracted(): List<String> {
        val dir = shaderDir
        if (!dir.exists()) dir.mkdirs()

        val markerFile = File(dir, VERSION_MARKER_FILE)
        val currentMarker = runCatching { markerFile.readText().trim() }.getOrDefault("")
        val forceRefresh = currentMarker != SHADER_BUNDLE_VERSION

        val assetFiles = runCatching {
            context.assets.list("shaders")?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val extracted = mutableListOf<String>()
        for (name in assetFiles) {
            if (!name.endsWith(".glsl")) continue
            val target = File(dir, name)
            if (forceRefresh || !target.exists() || target.length() == 0L) {
                val tmp = File(dir, "$name.tmp")
                runCatching {
                    context.assets.open("shaders/$name").use { input ->
                        tmp.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }.onFailure {
                    tmp.delete()
                }
            }
            if (target.exists() && target.length() > 0L) {
                extracted.add(target.absolutePath)
            }
        }
        if (forceRefresh && extracted.isNotEmpty()) {
            runCatching { markerFile.writeText(SHADER_BUNDLE_VERSION) }
        }
        return extracted
    }

    fun resolveShaderChain(
        preset: Anime4KPreset,
        chromaUpscaler: ChromaUpscaler = ChromaUpscaler.OFF,
        enableSSimDownscaler: Boolean = false,
        customShaderFile: String = "",
    ): String {
        ensureShadersExtracted()
        return buildShaderChain(
            preset = preset,
            baseDir = shaderDir,
            chromaUpscaler = chromaUpscaler,
            enableSSimDownscaler = enableSSimDownscaler,
            customShaderFile = customShaderFile,
            existsCheck = { file -> file.exists() && file.length() > 0L },
        )
    }

    companion object {
        const val KRIG_BILATERAL_FILE = "KrigBilateral.glsl"
        const val CFL_PREDICTION_FILE = "CfL_Prediction.glsl"
        const val CFL_LITE_FILE = "CfL_Prediction_Lite.glsl"
        const val SSIM_DOWNSCALER_FILE = "SSimDownscaler.glsl"
        private const val VERSION_MARKER_FILE = ".bundle_version"
        private const val SHADER_BUNDLE_VERSION = "v3-artcnn-cfl-ssimdown"

        /**
         * Pure helper for unit testing multi-stage shader chain composition without Android Context.
         */
        fun buildShaderChain(
            preset: Anime4KPreset,
            baseDir: File,
            chromaUpscaler: ChromaUpscaler = ChromaUpscaler.OFF,
            enableSSimDownscaler: Boolean = false,
            customShaderFile: String = "",
            existsCheck: (File) -> Boolean = { it.exists() },
        ): String {
            val files = mutableListOf<File>()
            preset.shaderFiles.forEach { files.add(File(baseDir, it)) }
            chromaUpscaler.shaderFile?.let { files.add(File(baseDir, it)) }
            if (enableSSimDownscaler) {
                files.add(File(baseDir, SSIM_DOWNSCALER_FILE))
            }
            if (customShaderFile.isNotBlank()) {
                files.add(File(customShaderFile.trim()))
            }
            return files
                .filter(existsCheck)
                .distinctBy { it.absolutePath }
                .joinToString(separator = ":") { it.absolutePath }
        }
    }
}
