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
    fun fastAndHqChainsJoinExistingFilesWithColon() {
        val base = File("/tmp/neko-shaders")
        val fast = ShaderManager.buildShaderChain(Anime4KPreset.MODE_A_FAST, base) { true }
        assertTrue(fast.contains("Anime4K_Clamp_Highlights.glsl"))
        assertTrue(fast.contains("Anime4K_Restore_CNN_M.glsl"))
        assertTrue(fast.contains(":"))

        val hq = ShaderManager.buildShaderChain(Anime4KPreset.MODE_A_HQ, base) { true }
        assertTrue(hq.contains("Anime4K_Restore_CNN_VL.glsl"))
        assertTrue(hq.contains("Anime4K_Upscale_CNN_x2_VL.glsl"))
    }

    @Test
    fun skipsMissingShaderFilesGracefully() {
        val base = File("/tmp/neko-shaders")
        val filtered = ShaderManager.buildShaderChain(Anime4KPreset.MODE_A_FAST, base) { file ->
            file.name == "Anime4K_Clamp_Highlights.glsl"
        }
        assertEquals(File(base, "Anime4K_Clamp_Highlights.glsl").absolutePath, filtered)
    }
}
