package io.nekoview.player

import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.shaders.ShaderManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShaderManagerTest {

    @Test
    fun offPresetProducesEmptyChain() {
        val chain = ShaderManager.buildShaderChain(Anime4KPreset.OFF, File("/shaders")) { true }
        assertEquals("", chain)
    }

    @Test
    fun combinesArtCnnWithCfLPredictionSSimDownscalerAndCustomShader() {
        val base = File("/tmp/neko-shaders")
        val chain = ShaderManager.buildShaderChain(
            preset = Anime4KPreset.ARTCNN_C4F16,
            baseDir = base,
            chromaUpscaler = ChromaUpscaler.CFL_PREDICTION,
            enableSSimDownscaler = true,
            customShaderFile = "/sdcard/shaders/Custom.glsl",
        ) { true }
        val parts = chain.split(":")
        assertEquals(4, parts.size)
        assertTrue(parts[0].endsWith("ArtCNN_C4F16.glsl"))
        assertTrue(parts[1].endsWith("CfL_Prediction.glsl"))
        assertTrue(parts[2].endsWith("SSimDownscaler.glsl"))
        assertTrue(parts[3].endsWith("Custom.glsl"))
    }

    @Test
    fun supportsKrigBilateralAndCfLLiteChromaUpscalers() {
        val base = File("/tmp/neko-shaders")
        val krig = ShaderManager.buildShaderChain(
            preset = Anime4KPreset.FSRCNNX_8,
            baseDir = base,
            chromaUpscaler = ChromaUpscaler.KRIG_BILATERAL,
        ) { true }.split(":")
        assertEquals(2, krig.size)
        assertTrue(krig[1].endsWith("KrigBilateral.glsl"))

        val lite = ShaderManager.buildShaderChain(
            preset = Anime4KPreset.OFF,
            baseDir = base,
            chromaUpscaler = ChromaUpscaler.CFL_LITE,
            enableSSimDownscaler = true,
        ) { true }.split(":")
        assertEquals(2, lite.size)
        assertTrue(lite[0].endsWith("CfL_Prediction_Lite.glsl"))
        assertTrue(lite[1].endsWith("SSimDownscaler.glsl"))
    }

    @Test
    fun anime4KPresetsFollowCompleteOfficialV4Pipelines() {
        val base = File("/tmp/neko-shaders")
        val hqParts = ShaderManager.buildShaderChain(Anime4KPreset.MODE_A_HQ, base) { true }.split(":")
        assertEquals(6, hqParts.size)
        assertTrue(hqParts.first().endsWith("Anime4K_Clamp_Highlights.glsl"))
        assertTrue(hqParts.last().endsWith("Anime4K_Upscale_CNN_x2_M.glsl"))

        val modeCParts = ShaderManager.buildShaderChain(Anime4KPreset.MODE_C_RESTORE, base) { true }.split(":")
        assertTrue(modeCParts.any { it.endsWith("Anime4K_Upscale_Denoise_CNN_x2_VL.glsl") })
        assertTrue(modeCParts.last().endsWith("Anime4K_Upscale_CNN_x2_M.glsl"))
    }

    @Test
    fun skipsMissingShaderFilesGracefully() {
        val base = File("/tmp/neko-shaders")
        val filtered = ShaderManager.buildShaderChain(Anime4KPreset.MODE_A_FAST, base) { file ->
            file.name == "Anime4K_Clamp_Highlights.glsl"
        }
        assertEquals(File(base, "Anime4K_Clamp_Highlights.glsl").absolutePath, filtered)
    }

    @Test
    fun exposesArtCnnAnimeNeuralAndSharpenPresets() {
        assertEquals(Anime4KPreset.ARTCNN_C4F16, Anime4KPreset.fromId("artcnn_c4f16"))
        assertEquals(Anime4KPreset.ARTCNN_C4F16_DS, Anime4KPreset.fromId("artcnn_c4f16_ds"))
        assertEquals(Anime4KPreset.ARTCNN_C4F32, Anime4KPreset.fromId("artcnn_c4f32"))
        assertEquals(Anime4KPreset.FSRCNNX_16, Anime4KPreset.fromId("fsrcnnx_16"))
        assertEquals(Anime4KPreset.AMD_FSR, Anime4KPreset.fromId("amd_fsr"))
        assertEquals(Anime4KPreset.AMD_CAS, Anime4KPreset.fromId("amd_cas"))
        assertEquals(Anime4KPreset.MODE_B_SOFT, Anime4KPreset.fromId("mode_b_soft"))
        assertEquals(Anime4KPreset.OFF, Anime4KPreset.fromId("unknown_id"))
        assertEquals(ChromaUpscaler.CFL_PREDICTION, ChromaUpscaler.fromId(null))
        assertEquals(ChromaUpscaler.KRIG_BILATERAL, ChromaUpscaler.fromId("krig_bilateral"))
    }
}
