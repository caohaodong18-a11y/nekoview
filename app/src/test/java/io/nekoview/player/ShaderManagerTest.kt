package io.nekoview.player

import io.nekoview.player.core.shaders.Anime4KPreset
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
    fun combinesUpscalerWithKrigBilateralAndCustomShader() {
        val base = File("/tmp/neko-shaders")
        val chain = ShaderManager.buildShaderChain(
            preset = Anime4KPreset.FSRCNNX_8,
            baseDir = base,
            enableKrigBilateral = true,
            enableSSimDownscaler = true,
            customShaderFile = "/sdcard/shaders/ArtCNN.glsl",
        ) { true }
        val parts = chain.split(":")
        assertEquals(4, parts.size)
        assertTrue(parts[0].endsWith("FSRCNNX_x2_8-0-4-1.glsl"))
        assertTrue(parts[1].endsWith("KrigBilateral.glsl"))
        assertTrue(parts[2].endsWith("SSimDownscaler.glsl"))
        assertTrue(parts[3].endsWith("ArtCNN.glsl"))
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
    fun exposesAnimeNeuralAndSharpenPresets() {
        assertEquals(Anime4KPreset.FSRCNNX_16, Anime4KPreset.fromId("fsrcnnx_16"))
        assertEquals(Anime4KPreset.AMD_FSR, Anime4KPreset.fromId("amd_fsr"))
        assertEquals(Anime4KPreset.AMD_CAS, Anime4KPreset.fromId("amd_cas"))
        assertEquals(Anime4KPreset.MODE_B_SOFT, Anime4KPreset.fromId("mode_b_soft"))
        assertEquals(Anime4KPreset.OFF, Anime4KPreset.fromId("unknown_id"))
    }
}
