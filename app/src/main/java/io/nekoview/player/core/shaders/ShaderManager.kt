package io.nekoview.player.core.shaders

import android.content.Context
import java.io.File

enum class Anime4KPreset(
    val id: String,
    val label: String,
    val description: String,
    val shaderFiles: List<String>,
) {
    OFF(
        id = "off",
        label = "关闭",
        description = "原生画质输出（真人电影推荐）",
        shaderFiles = emptyList(),
    ),
    MODE_A_FAST(
        id = "mode_a_fast",
        label = "Lite (A)",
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
        label = "HQ (A+)",
        description = "骁龙 8 Gen 3 推荐，极致线条重构与 2x 超分",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Restore_CNN_VL.glsl",
            "Anime4K_Upscale_CNN_x2_VL.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
        ),
    ),
    MODE_C_RESTORE(
        id = "mode_c_restore",
        label = "纯净 (C)",
        description = "专治高码率/BDRip 压缩噪点，柔和清晰",
        shaderFiles = listOf(
            "Anime4K_Clamp_Highlights.glsl",
            "Anime4K_Upscale_CNN_x2_M.glsl",
            "Anime4K_AutoDownscalePre_x2.glsl",
            "Anime4K_AutoDownscalePre_x4.glsl",
        ),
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

    fun resolveShaderChain(preset: Anime4KPreset): String {
        if (preset.shaderFiles.isEmpty()) return ""
        ensureShadersExtracted()
        return buildShaderChain(preset, shaderDir) { file -> file.exists() && file.length() > 0L }
    }

    companion object {
        /**
         * Pure helper for unit testing shader chain formatting without an Android Context.
         */
        fun buildShaderChain(
            preset: Anime4KPreset,
            baseDir: File,
            existsCheck: (File) -> Boolean = { it.exists() },
        ): String = preset.shaderFiles
            .map { File(baseDir, it) }
            .filter(existsCheck)
            .joinToString(separator = ":") { it.absolutePath }
    }
}
