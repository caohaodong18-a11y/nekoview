package io.nekoview.player.core.engine

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.File
import java.util.zip.ZipInputStream

enum class SvpPreset(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    OFF("off", "关闭 SVP 插帧", "关", "关闭 VapourSynth 滤镜，恢复原生硬件直出"),
    MOVIE_60("movie_60", "电影 60fps · Algo 13", "电影60", "真人电影/电视剧推荐（Vulkan GPU，强抗果冻）"),
    ANIME_60("anime_60", "动漫 60fps · Algo 2", "动漫60", "二次元番剧推荐（保护线条与镜头切换）"),
    MOVIE_120("movie_120", "电影 120fps · 骁龙满血", "120fps", "24→120fps 5× 整除，适合 120Hz 高刷平板");

    companion object {
        fun fromId(id: String?): SvpPreset = entries.firstOrNull { it.id == id } ?: OFF
    }
}

/**
 * Optional local VapourSynth / SVPflow runtime bridge.
 * Stays completely dormant unless local plugins are present in assets/svp or filesDir/svp.
 */
object SvpBridge {

    private const val TAG = "NekoviewSVP"
    private const val ASSET_DIR = "svp"
    private const val FLOW1 = "libsvpflow1_arm.so"
    private const val FLOW2 = "libsvpflow2_arm.so"
    private const val PY_ZIP = "python_lib_312.zip"

    @Volatile
    var isAvailable: Boolean = false
        private set

    @Volatile
    private var svpRootDir: File? = null

    fun initialize(context: Context): Boolean {
        val root = File(context.filesDir, "svp")
        val pyDir = File(root, "py312")
        val flow1 = File(root, FLOW1)
        val flow2 = File(root, FLOW2)
        val pyReadyMarker = File(pyDir, ".extracted_v1")

        val assetFiles = runCatching { context.assets.list(ASSET_DIR)?.toSet().orEmpty() }
            .getOrDefault(emptySet())
        val hasBundled = assetFiles.contains(FLOW1) && assetFiles.contains(FLOW2) && assetFiles.contains(PY_ZIP)
        val hasExisting = flow1.exists() && flow2.exists() && pyReadyMarker.exists()

        if (!hasBundled && !hasExisting) {
            isAvailable = false
            return false
        }

        return runCatching {
            root.mkdirs()
            if (hasBundled) {
                if (!flow1.exists() || flow1.length() == 0L) {
                    copyAsset(context, "$ASSET_DIR/$FLOW1", flow1)
                }
                if (!flow2.exists() || flow2.length() == 0L) {
                    copyAsset(context, "$ASSET_DIR/$FLOW2", flow2)
                }
                if (!pyReadyMarker.exists()) {
                    extractZipAsset(context, "$ASSET_DIR/$PY_ZIP", pyDir)
                    pyReadyMarker.writeText("ok")
                }
            }

            if (flow1.exists() && flow2.exists() && pyReadyMarker.exists()) {
                val pyHome = pyDir.absolutePath
                val pyPath = "$pyHome/lib/python3.12:$pyHome/lib/python3.12/lib-dynload"
                Os.setenv("PYTHONHOME", pyHome, true)
                Os.setenv("PYTHONPATH", pyPath, true)
                svpRootDir = root
                isAvailable = true
                Log.i(TAG, "Local VapourSynth SVP bridge initialized at $pyHome")
                true
            } else {
                isAvailable = false
                false
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to initialize local SVP bridge: ${err.message}", err)
            isAvailable = false
        }.getOrDefault(false)
    }

    /**
     * Generates a VapourSynth .vpy script for the chosen preset and returns its absolute path.
     */
    fun writeScript(preset: SvpPreset): String? {
        val root = svpRootDir ?: return null
        if (!isAvailable || preset == SvpPreset.OFF) return null

        val flow1 = File(root, FLOW1).absolutePath
        val flow2 = File(root, FLOW2).absolutePath
        val scriptFile = File(root, "neko_${preset.id}.vpy")

        val (rateSpec, algo, maskArea, sceneMode) = when (preset) {
            SvpPreset.MOVIE_60 -> Quad("num:60,den:1,abs:true", 13, 100, 0)
            SvpPreset.ANIME_60 -> Quad("num:60,den:1,abs:true", 2, 150, 0)
            SvpPreset.MOVIE_120 -> Quad("num:120,den:1,abs:true", 13, 100, 0)
            SvpPreset.OFF -> return null
        }

        val script = """
            import vapoursynth as vs
            core = vs.core
            core.num_threads = 6

            if not hasattr(core, "svp1"):
                core.std.LoadPlugin(r"$flow1")
            if not hasattr(core, "svp2"):
                core.std.LoadPlugin(r"$flow2")

            clip = video_in
            src_fps = container_fps if container_fps > 0.1 else 23.976

            # Ensure 8-bit YUV420P8 for SVSuper/SVAnalyse while preserving 10-bit input cleanly
            fmt_yuv420p8 = getattr(vs, "YUV420P8", None) or getattr(vs.PresetFormat, "YUV420P8", 3000010)
            if clip.format.bits_per_sample > 8 or clip.format.id != int(fmt_yuv420p8):
                clip8 = clip.resize.Bicubic(format=int(fmt_yuv420p8))
            else:
                clip8 = clip

            super_params = "{pel:1,scale:{up:0},gpu:1,rc:false}"
            analyse_params = "{block:{w:16,h:16,overlap:2},main:{search:{coarse:{distance:-8}}},refine:[{thsad:250}]}"
            smooth_params = "{gpuid:0,rate:{$rateSpec},algo:$algo,mask:{area:$maskArea,cover:80},scene:{mode:$sceneMode}}"

            sup = core.svp1.Super(clip8, super_params)
            vec = core.svp1.Analyse(sup["clip"], sup["data"], clip8, analyse_params)
            out = core.svp2.SmoothFps(clip8, sup["clip"], sup["data"], vec["clip"], vec["data"], smooth_params, src=clip8, fps=src_fps)
            out.set_output()
        """.trimIndent() + "\n"

        scriptFile.writeText(script)
        return scriptFile.absolutePath
    }

    private data class Quad(val rate: String, val algo: Int, val maskArea: Int, val sceneMode: Int)

    private fun copyAsset(context: Context, assetPath: String, target: File) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        context.assets.open(assetPath).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        if (target.exists()) target.delete()
        tmp.renameTo(target)
    }

    private fun extractZipAsset(context: Context, assetPath: String, targetDir: File) {
        targetDir.mkdirs()
        val canonicalTarget = targetDir.canonicalPath
        ZipInputStream(context.assets.open(assetPath).buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(targetDir, entry.name)
                if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                    throw SecurityException("Blocked zip slip entry: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { out -> zis.copyTo(out) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}
