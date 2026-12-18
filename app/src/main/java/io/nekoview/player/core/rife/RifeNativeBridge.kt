package io.nekoview.player.core.rife

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

data class RifeBenchResult(
    val width: Int,
    val height: Int,
    val frames: Int,
    val avgMs: Double,
    val p95Ms: Double,
    val minMs: Double,
    val maxMs: Double,
) {
    val canRealTime24to48: Boolean get() = p95Ms <= 41.7
    val canRealTime30to60: Boolean get() = p95Ms <= 33.3
}

data class RifePairResult(
    val frameA: Bitmap,
    val frameMid: Bitmap,
    val frameB: Bitmap,
    val inferenceMs: Double,
)

object RifeNativeBridge {

    val isLibraryLoaded: Boolean = runCatching {
        System.loadLibrary("neko_rife")
        true
    }.getOrDefault(false)

    private external fun nativeInit(modelDir: String): Int
    private external fun nativeGetGpuName(): String
    private external fun nativeInterpolateRgba(
        in0Rgba: ByteArray,
        in1Rgba: ByteArray,
        width: Int,
        height: Int,
        timestep: Float,
        outRgba: ByteArray,
    ): Double
    private external fun nativeBenchmark(width: Int, height: Int, frames: Int): DoubleArray
    private external fun nativeRelease()

    suspend fun ensureInitialized(context: Context): Result<String> = withContext(Dispatchers.IO) {
        if (!isLibraryLoaded) {
            return@withContext Result.failure(UnsatisfiedLinkError("当前安装包未包含 arm64-v8a RIFE Vulkan 原生库"))
        }
        runCatching {
            val modelDir = extractModelAssets(context)
            val rc = nativeInit(modelDir.absolutePath)
            if (rc != 0) {
                throw IllegalStateException("RIFE Vulkan 初始化失败 (code=$rc)")
            }
            nativeGetGpuName()
        }
    }

    suspend fun runBenchmark(width: Int, height: Int, frames: Int = 20): Result<RifeBenchResult> =
        withContext(Dispatchers.IO) {
            if (!isLibraryLoaded) {
                return@withContext Result.failure(UnsatisfiedLinkError("RIFE 原生库未加载"))
            }
            val arr = nativeBenchmark(width, height, frames)
            if (arr.size < 4 || arr[0] <= 0.0) {
                return@withContext Result.failure(IllegalStateException("Vulkan 推理基准测试失败"))
            }
            Result.success(
                RifeBenchResult(
                    width = width,
                    height = height,
                    frames = frames,
                    avgMs = arr[0],
                    p95Ms = arr[1],
                    minMs = arr[2],
                    maxMs = arr[3],
                ),
            )
        }

    suspend fun interpolateBitmaps(
        srcA: Bitmap,
        srcB: Bitmap,
        maxWidth: Int = 960,
        timestep: Float = 0.5f,
    ): Result<RifePairResult> = withContext(Dispatchers.IO) {
        if (!isLibraryLoaded) {
            return@withContext Result.failure(UnsatisfiedLinkError("RIFE 原生库未加载"))
        }
        runCatching {
            // Keep aspect ratio and align dimensions to multiples of 32 for RIFE v4.6
            val scale = if (srcA.width > maxWidth) maxWidth.toFloat() / srcA.width else 1f
            val w = (((srcA.width * scale).toInt()) / 32).coerceAtLeast(1) * 32
            val h = (((srcA.height * scale).toInt()) / 32).coerceAtLeast(1) * 32

            val bmpA = Bitmap.createScaledBitmap(srcA, w, h, true).copy(Bitmap.Config.ARGB_8888, false)
            val bmpB = Bitmap.createScaledBitmap(srcB, w, h, true).copy(Bitmap.Config.ARGB_8888, false)
            val bufSize = w * h * 4
            val bytesA = ByteArray(bufSize)
            val bytesB = ByteArray(bufSize)
            val bytesOut = ByteArray(bufSize)

            bmpA.copyPixelsToBuffer(ByteBuffer.wrap(bytesA))
            bmpB.copyPixelsToBuffer(ByteBuffer.wrap(bytesB))

            val ms = nativeInterpolateRgba(bytesA, bytesB, w, h, timestep, bytesOut)
            if (ms < 0.0) {
                throw IllegalStateException("RIFE 推理失败 (code=$ms)")
            }

            val bmpMid = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmpMid.copyPixelsFromBuffer(ByteBuffer.wrap(bytesOut))

            RifePairResult(
                frameA = bmpA,
                frameMid = bmpMid,
                frameB = bmpB,
                inferenceMs = ms,
            )
        }
    }

    fun release() {
        if (isLibraryLoaded) {
            nativeRelease()
        }
    }

    private fun extractModelAssets(context: Context): File {
        val targetDir = File(context.filesDir, "models/rife-v4.6")
        if (!targetDir.exists()) targetDir.mkdirs()
        val files = listOf("flownet.param", "flownet.bin")
        for (name in files) {
            val dst = File(targetDir, name)
            if (!dst.exists() || dst.length() == 0L) {
                context.assets.open("models/rife-v4.6/$name").use { input ->
                    dst.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
        return targetDir
    }
}
