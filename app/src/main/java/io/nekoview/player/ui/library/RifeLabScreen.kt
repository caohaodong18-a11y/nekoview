package io.nekoview.player.ui.library

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MovieFilter
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.rife.RifeBenchResult
import io.nekoview.player.core.rife.RifeNativeBridge
import io.nekoview.player.core.rife.RifePairResult
import io.nekoview.player.ui.theme.AuroraAmbientBackground
import io.nekoview.player.ui.theme.GlassSurface
import io.nekoview.player.ui.theme.NekoColors
import io.nekoview.player.ui.theme.NekoPillBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun RifeLabScreen(isTablet: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var gpuStatus by remember { mutableStateOf("正在初始化 RIFE v4.6 Vulkan…") }
    var isReady by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var bench540 by remember { mutableStateOf<RifeBenchResult?>(null) }
    var bench720 by remember { mutableStateOf<RifeBenchResult?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var pairResult by remember { mutableStateOf<RifePairResult?>(null) }
    var loopFrameIdx by remember { mutableIntStateOf(0) }
    var animateLoop by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        RifeNativeBridge.ensureInitialized(context)
            .onSuccess { gpuName ->
                gpuStatus = gpuName
                isReady = true
            }
            .onFailure { err ->
                gpuStatus = "初始化失败"
                errorMsg = err.message
            }
    }

    LaunchedEffect(pairResult, animateLoop) {
        if (pairResult != null && animateLoop) {
            while (true) {
                delay(240L)
                loopFrameIdx = (loopFrameIdx + 1) % 3
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { RifeNativeBridge.release() }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null || !isReady) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            errorMsg = null
            pairResult = null
            val frames = withContext(Dispatchers.IO) {
                runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 60_000L
                        val tUs = (durMs.coerceAtLeast(5_000L) / 3L) * 1000L
                        // Grab two consecutive motion frames ~125ms apart for clear visual comparison
                        val f0 = retriever.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                        val f1 = retriever.getFrameAtTime(tUs + 125_000L, MediaMetadataRetriever.OPTION_CLOSEST)
                        if (f0 != null && f1 != null) f0 to f1 else null
                    } finally {
                        retriever.release()
                    }
                }.getOrNull()
            }
            if (frames == null) {
                errorMsg = "无法从该视频提取测试帧，请换一个 MP4/MKV 试试"
            } else {
                RifeNativeBridge.interpolateBitmaps(frames.first, frames.second, maxWidth = 960, timestep = 0.5f)
                    .onSuccess { pairResult = it }
                    .onFailure { errorMsg = it.message }
            }
            isBusy = false
        }
    }

    AuroraAmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = if (isTablet) 32.dp else 18.dp,
                vertical = 22.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                GlassSurface(shape = RoundedCornerShape(26.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = NekoColors.RoseAccent)
                            Text("RIFE AI 光流补帧实验室", style = MaterialTheme.typography.headlineSmall)
                            NekoPillBadge("Vulkan 实验", NekoColors.VioletAccent)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = NekoColors.CyanAccent, modifier = Modifier.size(18.dp))
                            Text(
                                text = "GPU：$gpuStatus · 模型：RIFE v4.6 (10.1 MB) · FP16 · 无 TTA",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text(
                            "本实验室与主力 libmpv 内核完全隔离，用于真机实测 Adreno 750 的真实 AI 光流推理耗时与生成中间帧画质。",
                            style = MaterialTheme.typography.labelSmall,
                            color = NekoColors.TextMuted,
                        )
                        errorMsg?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelMedium, color = NekoColors.AmberWarn)
                        }
                    }
                }
            }

            item {
                GlassSurface(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Speed, contentDescription = null, tint = NekoColors.CyanAccent)
                            Text("真机连续帧光流基准测试（20 帧）", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                enabled = isReady && !isBusy,
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        errorMsg = null
                                        RifeNativeBridge.runBenchmark(960, 540, 20)
                                            .onSuccess { bench540 = it }
                                            .onFailure { errorMsg = it.message }
                                        isBusy = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NekoColors.CyanAccent, contentColor = Color(0xFF06161B)),
                            ) { Text("测试 540p (960×540)", fontWeight = FontWeight.SemiBold) }

                            Button(
                                enabled = isReady && !isBusy,
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        errorMsg = null
                                        RifeNativeBridge.runBenchmark(1280, 720, 20)
                                            .onSuccess { bench720 = it }
                                            .onFailure { errorMsg = it.message }
                                        isBusy = false
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NekoColors.VioletAccent, contentColor = Color(0xFF100A22)),
                            ) { Text("测试 720p (1280×720)", fontWeight = FontWeight.SemiBold) }

                            if (isBusy) {
                                CircularProgressIndicator(color = NekoColors.CyanAccent, modifier = Modifier.size(24.dp))
                            }
                        }

                        bench540?.let { BenchCard(it) }
                        bench720?.let { BenchCard(it) }
                    }
                }
            }

            item {
                GlassSurface(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.MovieFilter, contentDescription = null, tint = NekoColors.RoseAccent)
                            Text("本地视频真·AI 中间帧对比", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                enabled = isReady && !isBusy,
                                onClick = { videoPicker.launch(arrayOf("video/*")) },
                                colors = ButtonDefaults.buttonColors(containerColor = NekoColors.RoseAccent, contentColor = Color(0xFF200612)),
                            ) { Text("选本地视频生成 AI 中间帧", fontWeight = FontWeight.SemiBold) }
                            if (pairResult != null) {
                                TextButton(onClick = { animateLoop = !animateLoop }) {
                                    Text(if (animateLoop) "暂停动态对比" else "继续动态对比", color = NekoColors.CyanAccent)
                                }
                            }
                        }

                        pairResult?.let { pair ->
                            Text(
                                "本次单帧 RIFE 光流生成耗时：%.1f ms（分辨率 %d×%d，timestep = 0.5）".format(
                                    Locale.ROOT,
                                    pair.inferenceMs,
                                    pair.frameMid.width,
                                    pair.frameMid.height,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = NekoColors.CyanAccent,
                            )

                            val currentBmp = when (loopFrameIdx) {
                                0 -> pair.frameA
                                1 -> pair.frameMid
                                else -> pair.frameB
                            }
                            val currentLabel = when (loopFrameIdx) {
                                0 -> "原帧 A"
                                1 -> "★ RIFE AI 中间帧 (t=0.5)"
                                else -> "原帧 B"
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(pair.frameMid.width.toFloat() / pair.frameMid.height.toFloat())
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black),
                            ) {
                                Image(
                                    bitmap = currentBmp.asImageBitmap(),
                                    contentDescription = currentLabel,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Box(modifier = Modifier.align(Alignment.TopStart).padding(10.dp)) {
                                    NekoPillBadge(
                                        currentLabel,
                                        if (loopFrameIdx == 1) NekoColors.RoseAccent else NekoColors.CyanAccent,
                                        filled = true,
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                MiniFramePreview("原帧 A", pair.frameA, Modifier.weight(1f))
                                MiniFramePreview("AI 中间帧", pair.frameMid, Modifier.weight(1f))
                                MiniFramePreview("原帧 B", pair.frameB, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BenchCard(result: RifeBenchResult) {
    val verdict = when {
        result.canRealTime30to60 -> "🟢 达标！可稳跑 30→60fps 真·光流补帧"
        result.canRealTime24to48 -> "🟡 达标！可稳跑 24→48fps 真·光流补帧"
        else -> "🟠 超出 41.7ms 预算，建议降采样推理或离线补帧"
    }
    val verdictColor = when {
        result.canRealTime30to60 -> NekoColors.EmeraldBadge
        result.canRealTime24to48 -> NekoColors.CyanAccent
        else -> NekoColors.AmberWarn
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x1CFFFFFF))
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "%d×%d · Avg %.1f ms · P95 %.1f ms (min %.1f / max %.1f)".format(
                    Locale.ROOT,
                    result.width,
                    result.height,
                    result.avgMs,
                    result.p95Ms,
                    result.minMs,
                    result.maxMs,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(verdict, style = MaterialTheme.typography.labelMedium, color = verdictColor)
        }
    }
}

@Composable
private fun MiniFramePreview(label: String, bmp: android.graphics.Bitmap, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = label,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp)),
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = NekoColors.TextSecondary)
    }
}
