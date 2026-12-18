package io.nekoview.player.core.shaders

import android.content.Context
import java.io.File

enum class ShaderGroup(val label: String) {
    NONE("默认"),
    ANIME4K("动漫 Anime4K"),
    NEURAL("通用神经网络 / 超分"),
    SHARPEN("轻量锐化增强"),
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
        description = "原生画质直出",
        shaderFiles = emptyList(),
    ),
    MODE_A_FAST(
        id = "mode_a_fast",
        label = "Anime4K Lite (A)",
        group = ShaderGroup.ANIME4K,
        description = "低功耗动画锐化重构，续航友好",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
        ),
    ),
    MODE_A_HQ(
        id = "mode_a_hq",
        label = "Anime4K HQ (A+)",
        group = ShaderGroup.ANIME4K,
        description = "骁龙 8 Gen 3 推荐，满血线条重构与 2x 超分",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_VL.glsl",
            "Anime4K_Upscale_CNN_x2_VL.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
        ),
    ),
    MODE_B_SOFT(
        id = "mode_b_soft",
        label = "Anime4K Soft (B)",
        group = ShaderGroup.ANIME4K,
        description = "柔和修复低分辨率/老番振铃与锯齿",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_Soft_M.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
        ),
    ),
    MODE_C_RESTORE(
        id = "mode_c_restore",
        label = "Anime4K 纯净 (C)",
        group = ShaderGroup.ANIME4K,
        description = "专治高码率 / BDRip 压制噪点，保留原作质感",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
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

        val assetFiles = runCatching {
            context.assets.list("shaders")?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val extracted = mutableListOf<String>()
        for (name in assetFiles) {
            if (!name.endsWith(".glsl")) continue
            val target = File(dir, name)
            if (!target.exists() || target.length() == 0L) {
                context.assets.open("shaders/$name").use { input ->
                    target.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            extracted.add(target.absolutePath)
        }
        return extracted
    }

    fun resolveShaderChain(
        preset: Anime4KPreset,
        enableKrigBilateral: Boolean = false,
        customShaderFile: String = "",
    ): String {
        ensureShadersExtracted()
        return buildShaderChain(
            preset = preset,
            baseDir = shaderDir,
            enableKrigBilateral = enableKrigBilateral,
            customShaderFile = customShaderFile,
            existsCheck = { file -> file.exists() && file.length() > 0L },
        )
    }

    companion object {
        const val KRIG_BILATERAL_FILE = "KrigBilateral.glsl"

        /**
         * Pure helper for unit testing multi-stage shader chain composition without Android Context.
         */
        fun buildShaderChain(
            preset: Anime4KPreset,
            baseDir: File,
            enableKrigBilateral: Boolean = false,
            customShaderFile: String = "",
            existsCheck: (File) -> Boolean = { it.exists() },
        ): String {
            val files = mutableListOf<File>()
            preset.shaderFiles.forEach { files.add(File(baseDir, it)) }
            if (enableKrigBilateral) {
                files.add(File(baseDir, KRIG_BILATERAL_FILE))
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
