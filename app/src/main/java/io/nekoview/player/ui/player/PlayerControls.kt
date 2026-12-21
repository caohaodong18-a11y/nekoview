package io.nekoview.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import io.nekoview.player.ui.theme.InteractiveNekoMascot
import io.nekoview.player.ui.theme.ZineTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.engine.AspectMode
import io.nekoview.player.core.engine.EnginePhase
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.MpvVideoTuning
import io.nekoview.player.core.engine.PlaybackState
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.shaders.ShaderGroup
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.core.store.VideoQualityProfile
import io.nekoview.player.ui.theme.NekoColors
import java.util.Locale
import kotlin.math.roundToInt

enum class PlayerPanel {
    NONE,
    ANIME4K,
    FRAME_INTERP,
    IMAGE_AUDIO,
    SPEED,
    AUDIO,
    SUBTITLE,
}

private enum class QualityPanelTab(val label: String) {
    GENERAL("通用"),
    SDR("SDR"),
    HDR("HDR"),
}

enum class SideGaugeKind { NONE, BRIGHTNESS, VOLUME }

@Composable
fun PlayerControlsOverlay(
    state: PlaybackState,
    controlsVisible: Boolean,
    controlsLocked: Boolean,
    activePanel: PlayerPanel,
    transientHint: String?,
    sideGaugeKind: SideGaugeKind,
    sideGaugeFraction: Float,
    onBack: () -> Unit,
    onToggleLock: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onFrameStep: () -> Unit,
    onCycleAbLoop: () -> Unit,
    onToggleStats: () -> Unit,
    onToggleMiniPerf: () -> Unit,
    onCycleAspect: () -> Unit,
    onEnterPip: () -> Unit,
    onSelectPanel: (PlayerPanel) -> Unit,
    onSelectAnime4K: (Anime4KPreset) -> Unit,
    onSelectChromaUpscaler: (ChromaUpscaler) -> Unit,
    onSelectFrameRateTarget: (FrameRateTarget) -> Unit,
    onSelectVideoQualityProfile: (VideoQualityProfile) -> Unit,
    onSelectDebandMode: (DebandMode) -> Unit,
    onSelectHdrOutputMode: (HdrOutputMode) -> Unit,
    onSelectSdrOutputMode: (SdrOutputMode) -> Unit,
    onHdrContrastRecoveryChange: (Float) -> Unit,
    onSelectToneMapping: (ToneMappingMode) -> Unit,
    onVideoContrastChange: (Int) -> Unit,
    onVideoSaturationChange: (Int) -> Unit,
    onVideoGammaChange: (Int) -> Unit,
    onVideoSharpenChange: (Float) -> Unit,
    onResetVideoColor: () -> Unit,
    onToggleHwdec: (Boolean) -> Unit,
    onToggleNightAudio: (Boolean) -> Unit,
    onSelectSpeed: (Double) -> Unit,
    onSelectAudio: (Int) -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onSubDelayDelta: (Double) -> Unit,
    onSubScaleChange: (Double) -> Unit,
    onSubPosDelta: (Int) -> Unit,
    onLoadExternalSub: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Unobtrusive top-right mini performance & pipeline telemetry capsule (when enabled)
        if (state.showMiniPerfOverlay && !controlsVisible) {
            MiniPerfCapsule(
                state = state,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(top = 10.dp, end = 14.dp),
            )
        }

        // Loading / stream auto-recovery pill
        if (state.phase == EnginePhase.BUFFERING ||
            state.phase == EnginePhase.PREPARING ||
            state.phase == EnginePhase.RESOLVING ||
            state.phase == EnginePhase.RECOVERING
        ) {
            val zc = ZineTheme.colors
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC0D0E14),
                border = BorderStroke(1.6.dp, zc.accentPrimary.copy(alpha = 0.85f)),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InteractiveNekoMascot(size = 34.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when (state.phase) {
                                EnginePhase.RESOLVING -> "正在解析原画直链喵…"
                                EnginePhase.RECOVERING -> "直链过期，无感续期中…"
                                EnginePhase.BUFFERING -> "狂飙拉流缓冲中…"
                                else -> "放映机预热中…"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Black,
                            color = Color.White,
                        )
                        val detailText = buildList {
                            formatSpeed(state.cacheSpeedBytesPerSec)?.let(::add)
                            if (state.bufferedMs > 0L) add("已缓 %.1fs".format(Locale.ROOT, state.bufferedMs / 1000.0))
                        }.joinToString(" · ")
                        if (detailText.isNotEmpty()) {
                            Text(detailText, style = MaterialTheme.typography.labelSmall, color = zc.accentPrimary)
                        }
                    }
                }
            }
        }

        // Visual vertical side gauge for Brightness / Volume gestures
        AnimatedVisibility(
            visible = sideGaugeKind != SideGaugeKind.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (sideGaugeKind == SideGaugeKind.BRIGHTNESS) Alignment.CenterStart else Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(horizontal = 36.dp),
        ) {
            VerticalGauge(
                icon = if (sideGaugeKind == SideGaugeKind.BRIGHTNESS) Icons.Rounded.BrightnessHigh else Icons.AutoMirrored.Rounded.VolumeUp,
                fraction = sideGaugeFraction.coerceIn(0f, 1f),
            )
        }

        // Transient gesture feedback pill (seek delta / zoom / 2x speed / subtitle match)
        transientHint?.let { hint ->
            Surface(
                shape = CircleShape,
                color = Color(0xCC090A0F),
                border = BorderStroke(1.dp, NekoColors.CyanAccent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 56.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (hint.contains("倍速")) {
                        Icon(
                            Icons.Rounded.FastForward,
                            contentDescription = null,
                            tint = NekoColors.CyanAccent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelMedium,
                        color = NekoColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Locked state only shows floating unlock button
        AnimatedVisibility(
            visible = controlsVisible && controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .safeDrawingPadding()
                .padding(start = 20.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0xB8090A0F),
                border = BorderStroke(1.dp, NekoColors.GlassStroke),
            ) {
                IconButton(onClick = onToggleLock) {
                    Icon(Icons.Rounded.Lock, contentDescription = "解锁屏幕", tint = NekoColors.CyanAccent)
                }
            }
        }

        // Full unlocked controls HUD
        AnimatedVisibility(
            visible = controlsVisible && !controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top scrim + bar
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xD907080D), Color.Transparent)))
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.title.ifBlank { "喵映播放器" },
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val techMeta = buildList {
                                if (state.videoWidth > 0 && state.videoHeight > 0) add("${state.videoWidth}×${state.videoHeight}")
                                if (state.videoBitDepth > 0) add("${state.videoBitDepth}bit")
                                add(
                                    if (state.isHdrContent) {
                                        "HDR"
                                    } else if (state.sdrOutputMode == SdrOutputMode.INVERSE_HDR) {
                                        "SDR→${state.inverseHdrRoute.label}"
                                    } else {
                                        "SDR·${state.sdrOutputMode.shortLabel}"
                                    },
                                )
                                if (state.videoFps > 1.0) add("%.2f fps".format(Locale.ROOT, state.videoFps))
                                if (state.hwdecActive.isNotBlank() && state.hwdecActive != "no") {
                                    add(if (state.hwdecActive == "mediacodec") "硬解零拷贝" else "硬解 ${state.hwdecActive}")
                                } else if (!state.hwdecEnabled) {
                                    add("软解")
                                }
                                if (state.anime4KPreset != Anime4KPreset.OFF) add(state.anime4KPreset.label)
                                if (state.chromaUpscaler != ChromaUpscaler.OFF) add(state.chromaUpscaler.shortLabel)
                                if (MpvVideoTuning.shouldUseSSimDownscaler(state.videoQualityProfile)) add("SSimDown")
                                if (state.debandActuallyActive) add("去带")
                                else if (state.debandMode == DebandMode.AUTO) {
                                    add(if (state.videoBitDepth >= 10) "10bit免去带" else "HDR/10bit免去带")
                                }
                                if (state.frameRateTarget == FrameRateTarget.MATCH_SOURCE && state.actualDisplayHz > 1f) {
                                    add("去抖 %.0fHz".format(Locale.ROOT, state.actualDisplayHz))
                                }
                                if (state.nightAudioBoost) add("夜间响度")
                                if (state.abLoopA != null) add(if (state.abLoopB != null) "A-B循环中" else "A点已设")
                            }.joinToString(" · ")
                            if (techMeta.isNotEmpty()) {
                                Text(techMeta, style = MaterialTheme.typography.labelSmall, color = NekoColors.CyanAccent.copy(alpha = 0.88f))
                            }
                        }
                        IconButton(onClick = onToggleLock) {
                            Icon(Icons.Rounded.LockOpen, contentDescription = "锁定手势", tint = Color.White)
                        }
                        IconButton(onClick = onToggleMiniPerf) {
                            Icon(
                                Icons.Rounded.Speed,
                                contentDescription = "极简性能胶囊",
                                tint = if (state.showMiniPerfOverlay) NekoColors.CyanAccent else Color.White,
                            )
                        }
                        IconButton(onClick = onToggleStats) {
                            Icon(
                                Icons.Rounded.QueryStats,
                                contentDescription = "MPV 详细统计",
                                tint = if (state.showStatsHud) NekoColors.CyanAccent else Color.White,
                            )
                        }
                        IconButton(onClick = onEnterPip) {
                            Icon(Icons.Rounded.PictureInPictureAlt, contentDescription = "画中画", tint = Color.White)
                        }
                    }
                }

                // Center playback cluster
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    CircleIconAction(Icons.Rounded.Replay10, "后退10秒", 50) { onSeekBy(-10_000L) }
                    Surface(
                        shape = CircleShape,
                        color = Color(0xBB0F1220),
                        border = BorderStroke(1.dp, NekoColors.CyanAccent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .size(70.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onTogglePlayPause),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (state.isPlaying) "暂停" else "播放",
                                tint = NekoColors.CyanAccent,
                                modifier = Modifier.size(38.dp),
                            )
                        }
                    }
                    CircleIconAction(Icons.Rounded.Forward10, "快进10秒", 50) { onSeekBy(10_000L) }
                }

                // Bottom scrim + scrubber + quick pills
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE607080D))))
                        .safeDrawingPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val displayProgress = if (dragging) dragProgress else state.progress
                    val displayPosMs = if (dragging) (dragProgress * state.durationMs).toLong() else state.positionMs

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(formatClock(displayPosMs), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = Color.White)
                        CatEarFilmScrubber(
                            progress = displayProgress,
                            bufferedProgress = state.bufferedProgress,
                            accentColor = ZineTheme.colors.accentPrimary,
                            secondaryColor = ZineTheme.colors.accentSecondary,
                            onScrubChange = { next ->
                                dragging = true
                                dragProgress = next
                            },
                            onScrubFinished = { finalVal ->
                                dragging = false
                                onSeekTo((finalVal * state.durationMs).toLong())
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Text(formatClock(state.durationMs), style = MaterialTheme.typography.labelMedium, color = Color(0xFFC4CADB))
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HudPill(
                            icon = Icons.Rounded.AutoAwesome,
                            label = if (state.anime4KPreset == Anime4KPreset.OFF) "超分" else state.anime4KPreset.label.take(10),
                            active = state.anime4KPreset != Anime4KPreset.OFF || state.chromaUpscaler != ChromaUpscaler.OFF || activePanel == PlayerPanel.ANIME4K,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.ANIME4K)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.Speed,
                            label = if (state.frameRateTarget == FrameRateTarget.MATCH_SOURCE && state.actualDisplayHz > 1f) {
                                "去抖 %.0fHz".format(Locale.ROOT, state.actualDisplayHz)
                            } else if (state.frameRateTarget == FrameRateTarget.MATCH_SOURCE) {
                                "刷新率去抖"
                            } else {
                                "刷新率"
                            },
                            active = state.frameRateTarget == FrameRateTarget.MATCH_SOURCE || activePanel == PlayerPanel.FRAME_INTERP,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.FRAME_INTERP)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.Tune,
                            label = "画质",
                            active = activePanel == PlayerPanel.IMAGE_AUDIO || state.nightAudioBoost,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.IMAGE_AUDIO)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.Speed,
                            label = "%.2gx".format(Locale.ROOT, state.speed),
                            active = state.speed != 1.0 || activePanel == PlayerPanel.SPEED,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.SPEED)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.AspectRatio,
                            label = state.aspectMode.label,
                            active = state.aspectMode != AspectMode.FIT,
                            onClick = onCycleAspect,
                        )
                        HudPill(
                            icon = Icons.Rounded.Repeat,
                            label = when {
                                state.abLoopB != null -> "清AB"
                                state.abLoopA != null -> "设B"
                                else -> "AB"
                            },
                            active = state.abLoopA != null,
                            onClick = onCycleAbLoop,
                        )
                        HudPill(
                            icon = Icons.Rounded.Audiotrack,
                            label = "音轨",
                            active = activePanel == PlayerPanel.AUDIO,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.AUDIO)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.Subtitles,
                            label = "字幕",
                            active = activePanel == PlayerPanel.SUBTITLE,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.SUBTITLE)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.SkipNext,
                            label = "逐帧",
                            active = false,
                            onClick = onFrameStep,
                        )
                    }
                }
            }
        }

        // Slide-over glass side panel
        AnimatedVisibility(
            visible = activePanel != PlayerPanel.NONE && !controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(end = 18.dp, top = 56.dp, bottom = 74.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = NekoColors.GlassFill,
                border = BorderStroke(1.dp, NekoColors.GlassStroke),
                modifier = Modifier.widthIn(min = 268.dp, max = 336.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (activePanel) {
                                PlayerPanel.ANIME4K -> "超分辨率与画质增强"
                                PlayerPanel.FRAME_INTERP -> "原帧整数倍刷新率去抖"
                                PlayerPanel.IMAGE_AUDIO -> "画质与音效"
                                PlayerPanel.SPEED -> "播放倍速"
                                PlayerPanel.AUDIO -> "音轨选择"
                                PlayerPanel.SUBTITLE -> "字幕与同步"
                                PlayerPanel.NONE -> ""
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = NekoColors.CyanAccent,
                        )
                        TextButton(onClick = { onSelectPanel(PlayerPanel.NONE) }) {
                            Text("收起", color = NekoColors.TextSecondary)
                        }
                    }

                    when (activePanel) {
                        PlayerPanel.ANIME4K -> {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("色度上采样（4:2:0 色彩锐度，4K/1080p 均生效）", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ChromaUpscaler.entries.forEach { mode ->
                                        val selected = state.chromaUpscaler == mode
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.22f) else Color(0x44101320),
                                            border = BorderStroke(
                                                1.dp,
                                                if (selected) NekoColors.CyanAccent else NekoColors.GlassStroke,
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { onSelectChromaUpscaler(mode) },
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(vertical = 7.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = mode.shortLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (selected) NekoColors.CyanAccent else Color.White,
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = state.chromaUpscaler.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NekoColors.TextMuted,
                                )
                            }
                            val grouped = remember { Anime4KPreset.entries.groupBy { it.group } }
                            LazyColumn(
                                modifier = Modifier.height(236.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ShaderGroup.entries.forEach { group ->
                                    val presets = grouped[group].orEmpty()
                                    if (presets.isEmpty()) return@forEach
                                    if (group != ShaderGroup.NONE) {
                                        item(key = "hdr_${group.name}") {
                                            Text(
                                                text = group.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = NekoColors.VioletAccent,
                                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                                            )
                                        }
                                    }
                                    items(presets, key = { it.id }) { preset ->
                                        PanelOptionRow(preset.label, preset.description, state.anime4KPreset == preset) {
                                            onSelectAnime4K(preset)
                                        }
                                    }
                                }
                            }
                        }
                        PlayerPanel.FRAME_INTERP -> {
                            Text(
                                text = "不插帧、零果冻：自动将屏幕切换到片源帧率的整数倍刷新率（如 24fps→120Hz 5×），彻底消除 60Hz 3:2 抖动。",
                                style = MaterialTheme.typography.labelSmall,
                                color = NekoColors.TextMuted,
                            )
                            if (state.frameRateTarget == FrameRateTarget.MATCH_SOURCE && state.actualDisplayHz > 1f) {
                                Text(
                                    text = "当前：片源 %.2f fps · 屏幕 %.0f Hz".format(
                                        Locale.ROOT,
                                        state.videoFps,
                                        state.actualDisplayHz,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NekoColors.CyanAccent,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FrameRateTarget.entries.forEach { target ->
                                    PanelOptionRow(target.label, target.description, state.frameRateTarget == target) {
                                        onSelectFrameRateTarget(target)
                                    }
                                }
                            }
                        }
                        PlayerPanel.IMAGE_AUDIO -> {
                            var activeTab by remember { mutableStateOf(QualityPanelTab.GENERAL) }
                            val hasColorTweak = state.videoContrast != 0 ||
                                state.videoSaturation != 0 ||
                                state.videoGamma != 0 ||
                                state.videoSharpen > 0.01f

                            // Segmented tabs: 通用 | SDR | HDR (dot indicates active color pipeline for current video)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                QualityPanelTab.entries.forEach { tab ->
                                    val selected = activeTab == tab
                                    val isLivePipeline = (tab == QualityPanelTab.SDR && !state.isHdrContent) ||
                                        (tab == QualityPanelTab.HDR && state.isHdrContent)
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.24f) else Color(0x44101320),
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) NekoColors.CyanAccent else NekoColors.GlassStroke,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { activeTab = tab },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            horizontalArrangement = Arrangement.Center,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = tab.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (selected) NekoColors.CyanAccent else Color.White,
                                            )
                                            if (isLivePipeline) {
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(NekoColors.CyanAccent),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            key(activeTab) {
                                Column(
                                    modifier = Modifier
                                        .heightIn(max = 310.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    when (activeTab) {
                                        QualityPanelTab.GENERAL -> {
                                            Text("GPU 渲染画质档位", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                            VideoQualityProfile.entries.forEach { profile ->
                                                PanelOptionRow(profile.label, profile.description, state.videoQualityProfile == profile) {
                                                    onSelectVideoQualityProfile(profile)
                                                }
                                            }

                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                val debandStatus = when {
                                                    state.debandMode == DebandMode.AUTO && !state.debandActuallyActive ->
                                                        if (state.videoBitDepth >= 10) {
                                                            "当前：${state.videoBitDepth}bit 自动关闭，保留原生微纹理"
                                                        } else {
                                                            "当前：HDR / 10bit 源自动关闭，保留原生微纹理"
                                                        }
                                                    state.debandMode == DebandMode.AUTO ->
                                                        "当前：8bit 智能 1 轮高效去色带"
                                                    state.debandMode == DebandMode.ON ->
                                                        "当前：强制 2 轮全屏去色带"
                                                    else -> "当前：已关闭"
                                                }
                                                Text("暗场去色带 (GPU Deband)", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                                Text(debandStatus, style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted)
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    DebandMode.entries.forEach { mode ->
                                                        val selected = state.debandMode == mode
                                                        Surface(
                                                            shape = RoundedCornerShape(10.dp),
                                                            color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.22f) else Color(0x44101320),
                                                            border = BorderStroke(
                                                                1.dp,
                                                                if (selected) NekoColors.CyanAccent else NekoColors.GlassStroke,
                                                            ),
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .clickable { onSelectDebandMode(mode) },
                                                        ) {
                                                            Box(
                                                                modifier = Modifier.padding(vertical = 7.dp),
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                Text(
                                                                    text = mode.shortLabel,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                                    color = if (selected) NekoColors.CyanAccent else Color.White,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("实时画质调校 (GPU)", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                                if (hasColorTweak) {
                                                    TextButton(onClick = onResetVideoColor) {
                                                        Text("复位", color = NekoColors.CyanAccent)
                                                    }
                                                }
                                            }
                                            ColorTuneSlider(
                                                label = "对比度",
                                                valueText = "%+d".format(Locale.ROOT, state.videoContrast),
                                                value = state.videoContrast.toFloat(),
                                                range = -25f..25f,
                                                onChange = { onVideoContrastChange(it.roundToInt()) },
                                            )
                                            ColorTuneSlider(
                                                label = "饱和度",
                                                valueText = "%+d".format(Locale.ROOT, state.videoSaturation),
                                                value = state.videoSaturation.toFloat(),
                                                range = -25f..25f,
                                                onChange = { onVideoSaturationChange(it.roundToInt()) },
                                            )
                                            ColorTuneSlider(
                                                label = "伽马",
                                                valueText = "%+d".format(Locale.ROOT, state.videoGamma),
                                                value = state.videoGamma.toFloat(),
                                                range = -25f..25f,
                                                onChange = { onVideoGammaChange(it.roundToInt()) },
                                            )
                                            ColorTuneSlider(
                                                label = "锐化",
                                                valueText = "%.2f".format(Locale.ROOT, state.videoSharpen),
                                                value = state.videoSharpen,
                                                range = 0f..1.0f,
                                                onChange = { onVideoSharpenChange((it * 20f).roundToInt() / 20f) },
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("硬件解码 (hwdec)", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                                Switch(
                                                    checked = state.hwdecEnabled,
                                                    onCheckedChange = onToggleHwdec,
                                                    colors = SwitchDefaults.colors(checkedThumbColor = NekoColors.Obsidian, checkedTrackColor = NekoColors.CyanAccent),
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text("夜间人声增强", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                                Switch(
                                                    checked = state.nightAudioBoost,
                                                    onCheckedChange = onToggleNightAudio,
                                                    colors = SwitchDefaults.colors(checkedThumbColor = NekoColors.Obsidian, checkedTrackColor = NekoColors.CyanAccent),
                                                )
                                            }
                                        }

                                        QualityPanelTab.SDR -> {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (!state.isHdrContent) NekoColors.CyanAccent.copy(alpha = 0.14f) else Color(0x33101320),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (!state.isHdrContent) NekoColors.CyanAccent.copy(alpha = 0.45f) else NekoColors.GlassStroke,
                                                ),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    text = if (!state.isHdrContent) {
                                                        "当前片源为 SDR，本页设置实时生效中"
                                                    } else {
                                                        "当前片源为 HDR，本页仅在播放 SDR 视频时生效"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (!state.isHdrContent) NekoColors.CyanAccent else NekoColors.TextMuted,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                )
                                            }

                                            Text("SDR 输出模式", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                            SdrOutputMode.entries.forEach { mode ->
                                                PanelOptionRow(mode.label, mode.description, state.sdrOutputMode == mode) {
                                                    onSelectSdrOutputMode(mode)
                                                }
                                            }

                                            if (state.sdrOutputMode == SdrOutputMode.INVERSE_HDR) {
                                                Text(
                                                    text = "当前屏幕通道：${state.inverseHdrRoute.label}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = NekoColors.CyanAccent,
                                                )
                                            }
                                        }

                                        QualityPanelTab.HDR -> {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (state.isHdrContent) NekoColors.CyanAccent.copy(alpha = 0.14f) else Color(0x33101320),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (state.isHdrContent) NekoColors.CyanAccent.copy(alpha = 0.45f) else NekoColors.GlassStroke,
                                                ),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Text(
                                                    text = if (state.isHdrContent) {
                                                        "当前片源为 HDR / 杜比视界，本页设置实时生效中"
                                                    } else {
                                                        "当前片源为 SDR，本页仅在播放 HDR / 杜比视界视频时生效"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (state.isHdrContent) NekoColors.CyanAccent else NekoColors.TextMuted,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                )
                                            }

                                            Text("HDR 输出模式", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                            HdrOutputMode.entries.forEach { mode ->
                                                PanelOptionRow(mode.label, mode.description, state.hdrOutputMode == mode) {
                                                    onSelectHdrOutputMode(mode)
                                                }
                                            }

                                            ColorTuneSlider(
                                                label = "HDR立体",
                                                valueText = "%.2f".format(Locale.ROOT, state.hdrContrastRecovery),
                                                value = state.hdrContrastRecovery,
                                                range = 0f..1.0f,
                                                onChange = { onHdrContrastRecoveryChange((it * 20f).roundToInt() / 20f) },
                                            )

                                            Text("色调映射曲线", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                                            ToneMappingMode.entries.chunked(3).forEach { rowModes ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    rowModes.forEach { mode ->
                                                        val selected = state.toneMapping == mode
                                                        Surface(
                                                            shape = RoundedCornerShape(10.dp),
                                                            color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.22f) else Color(0x44101320),
                                                            border = BorderStroke(
                                                                1.dp,
                                                                if (selected) NekoColors.CyanAccent else NekoColors.GlassStroke,
                                                            ),
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(RoundedCornerShape(10.dp))
                                                                .clickable { onSelectToneMapping(mode) },
                                                        ) {
                                                            Box(
                                                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                Text(
                                                                    text = mode.label,
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                                    color = if (selected) NekoColors.CyanAccent else Color.White,
                                                                    maxLines = 1,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            Text(
                                                text = state.toneMapping.description,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = NekoColors.TextMuted,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        PlayerPanel.SPEED -> {
                            val speeds = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0)
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(speeds) { speed ->
                                    PanelOptionRow(
                                        title = "%.2gx".format(Locale.ROOT, speed),
                                        subtitle = if (speed == 1.0) "原速" else null,
                                        selected = kotlin.math.abs(state.speed - speed) < 0.01,
                                        onClick = { onSelectSpeed(speed) },
                                    )
                                }
                            }
                        }
                        PlayerPanel.AUDIO -> {
                            if (state.audioTracks.isEmpty()) {
                                Text("暂未检测到音轨", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    items(state.audioTracks, key = { it.id }) { track ->
                                        PanelOptionRow(track.displayLabel, if (track.selected) "当前播放" else null, track.selected) {
                                            onSelectAudio(track.id)
                                        }
                                    }
                                }
                            }
                        }
                        PlayerPanel.SUBTITLE -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("延迟 %+.1fs".format(Locale.ROOT, state.subtitleDelaySec), style = MaterialTheme.typography.labelMedium)
                                Row {
                                    TextButton(onClick = { onSubDelayDelta(-0.1) }) { Text("-0.1s") }
                                    TextButton(onClick = { onSubDelayDelta(0.1) }) { Text("+0.1s") }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("位置 ${state.subtitlePos}%", style = MaterialTheme.typography.labelMedium)
                                Row {
                                    TextButton(onClick = { onSubPosDelta(-5) }) { Text("上移") }
                                    TextButton(onClick = { onSubPosDelta(5) }) { Text("下移") }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("字号", style = MaterialTheme.typography.labelSmall)
                                Slider(
                                    value = state.subtitleScale.toFloat(),
                                    onValueChange = { onSubScaleChange(it.toDouble()) },
                                    valueRange = 0.6f..1.8f,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            TextButton(onClick = onLoadExternalSub) {
                                Text("挂载本地外挂字幕 (.ass/.srt)…", color = NekoColors.VioletAccent)
                            }
                            LazyColumn(modifier = Modifier.height(145.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                item {
                                    PanelOptionRow("关闭字幕", null, state.subtitleTracks.none { it.selected }) {
                                        onSelectSubtitle(null)
                                    }
                                }
                                items(state.subtitleTracks, key = { it.id }) { track ->
                                    PanelOptionRow(track.displayLabel, if (track.isExternal) "外挂字幕" else null, track.selected) {
                                        onSelectSubtitle(track.id)
                                    }
                                }
                            }
                        }
                        PlayerPanel.NONE -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniPerfCapsule(
    state: PlaybackState,
    modifier: Modifier = Modifier,
) {
    val line1 = buildList {
        if (state.videoWidth > 0 && state.videoHeight > 0) add("${state.videoWidth}×${state.videoHeight}")
        if (state.videoBitDepth > 0) add("${state.videoBitDepth}b")
        add(
            if (state.isHdrContent) {
                "HDR"
            } else if (state.sdrOutputMode == SdrOutputMode.INVERSE_HDR) {
                "SDR→${state.inverseHdrRoute.label}"
            } else {
                "SDR·${state.sdrOutputMode.shortLabel}"
            },
        )
        val decLabel = when {
            state.hwdecActive == "mediacodec" -> "MC零拷贝"
            state.hwdecActive.isNotBlank() && state.hwdecActive != "no" -> state.hwdecActive
            else -> "软解"
        }
        add(decLabel)
        if (state.videoFps > 1.0) {
            val hzPart = if (state.actualDisplayHz > 1f) "/%.0fHz".format(Locale.ROOT, state.actualDisplayHz) else ""
            add("%.2f%s".format(Locale.ROOT, state.videoFps, hzPart))
        }
        add("掉帧 ${state.droppedFrames}")
    }.joinToString(" · ")

    val line2 = buildList {
        if (state.anime4KPreset != Anime4KPreset.OFF) add(state.anime4KPreset.label.take(12))
        if (state.chromaUpscaler != ChromaUpscaler.OFF) add(state.chromaUpscaler.shortLabel)
        if (MpvVideoTuning.shouldUseSSimDownscaler(state.videoQualityProfile)) add("SSimDown")
        add(
            when {
                state.debandActuallyActive -> "去带开"
                state.debandMode == DebandMode.AUTO -> "去带免"
                else -> "去带关"
            },
        )
        formatSpeed(state.cacheSpeedBytesPerSec)?.let(::add)
    }.joinToString(" · ")

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0x9E090B12),
        border = BorderStroke(1.dp, NekoColors.CyanAccent.copy(alpha = 0.35f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = line1,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = NekoColors.CyanAccent,
            )
            Text(
                text = line2,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFD6DCEB),
            )
        }
    }
}

@Composable
private fun VerticalGauge(icon: ImageVector, fraction: Float) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xBB090A0F),
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = NekoColors.CyanAccent, modifier = Modifier.size(20.dp))
            Box(
                modifier = Modifier
                    .width(6.dp)
                    .height(110.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(fraction.coerceIn(0f, 1f))
                        .clip(CircleShape)
                        .background(NekoColors.CyanAccent),
                )
            }
            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = Color.White)
        }
    }
}

@Composable
private fun CircleIconAction(icon: ImageVector, label: String, sizeDp: Int, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = Color(0x88090A0F),
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun HudPill(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val zc = ZineTheme.colors
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(10.dp)
    Surface(
        shape = shape,
        color = if (active) zc.accentPrimary.copy(alpha = 0.90f) else Color(0x8810121C),
        border = BorderStroke(
            width = 1.4.dp,
            color = if (active) Color.White else Color.White.copy(alpha = 0.35f),
        ),
        modifier = Modifier
            .clip(shape)
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) zc.onAccentPrimary else Color.White,
                modifier = Modifier.size(15.dp),
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Black,
                color = if (active) zc.onAccentPrimary else Color.White,
            )
        }
    }
}

/**
 * Translucent film-strip perforated scrubber with an interactive cat-ear thumb that tilts
 * in the direction of drag and springs back cleanly on release.
 */
@Composable
private fun CatEarFilmScrubber(
    progress: Float,
    bufferedProgress: Float,
    accentColor: Color,
    secondaryColor: Color,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val scrubChangeState by rememberUpdatedState(onScrubChange)
    val scrubFinishedState by rememberUpdatedState(onScrubFinished)
    var latestProgress by remember { mutableFloatStateOf(progress) }
    var targetTilt by remember { mutableFloatStateOf(0f) }
    val animatedTilt by animateFloatAsState(
        targetValue = targetTilt,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "catThumbTilt",
    )

    Canvas(
        modifier = modifier
            .height(38.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    latestProgress = frac
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scrubChangeState(frac)
                    scrubFinishedState(frac)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestProgress = frac
                        scrubChangeState(frac)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestProgress = frac
                        targetTilt = (dragAmount * 1.4f).coerceIn(-16f, 16f)
                        scrubChangeState(frac)
                    },
                    onDragEnd = {
                        targetTilt = 0f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        scrubFinishedState(latestProgress)
                    },
                    onDragCancel = {
                        targetTilt = 0f
                    },
                )
            },
    ) {
        val w = size.width
        val cy = size.height / 2f
        val trackH = 10.dp.toPx()
        val trackTop = cy - trackH / 2f
        val corner = CornerRadius(trackH / 2f, trackH / 2f)

        // 1. Translucent film-strip base track
        drawRoundRect(
            color = Color(0x44FFFFFF),
            topLeft = Offset(0f, trackTop),
            size = Size(w, trackH),
            cornerRadius = corner,
        )
        // 2. Buffered progress fill
        val bufW = (w * bufferedProgress.coerceIn(0f, 1f)).coerceAtLeast(0f)
        if (bufW > 0f) {
            drawRoundRect(
                color = Color(0x70FFFFFF),
                topLeft = Offset(0f, trackTop),
                size = Size(bufW, trackH),
                cornerRadius = corner,
            )
        }
        // 3. Played progress fill in user's accent color
        val playW = (w * progress.coerceIn(0f, 1f)).coerceAtLeast(0f)
        if (playW > 0f) {
            drawRoundRect(
                color = accentColor,
                topLeft = Offset(0f, trackTop),
                size = Size(playW, trackH),
                cornerRadius = corner,
            )
        }
        // 4. Tiny cinema sprocket perforations along the film track
        val perfStep = 14.dp.toPx()
        var px = 8.dp.toPx()
        while (px < w - 8.dp.toPx()) {
            drawRoundRect(
                color = Color(0x55000000),
                topLeft = Offset(px, cy - 1.4.dp.toPx()),
                size = Size(4.dp.toPx(), 2.8.dp.toPx()),
                cornerRadius = CornerRadius(1f, 1f),
            )
            px += perfStep
        }

        // 5. Tilting die-cut black cat head thumb!
        val thumbX = playW.coerceIn(14.dp.toPx(), (w - 14.dp.toPx()).coerceAtLeast(14.dp.toPx()))
        val r = 13.dp.toPx()
        rotate(degrees = animatedTilt, pivot = Offset(thumbX, cy)) {
            val cat = Path().apply {
                moveTo(thumbX - r * 0.85f, cy - r * 0.15f)
                lineTo(thumbX - r * 0.65f, cy - r * 0.95f) // Left ear tip
                lineTo(thumbX - r * 0.22f, cy - r * 0.45f)
                lineTo(thumbX + r * 0.22f, cy - r * 0.45f)
                lineTo(thumbX + r * 0.65f, cy - r * 0.95f) // Right ear tip
                lineTo(thumbX + r * 0.85f, cy - r * 0.15f)
                lineTo(thumbX + r * 0.92f, cy + r * 0.55f)
                lineTo(thumbX + r * 0.52f, cy + r * 0.92f)
                lineTo(thumbX - r * 0.52f, cy + r * 0.92f)
                lineTo(thumbX - r * 0.92f, cy + r * 0.55f)
                close()
            }
            // Crisp white die-cut sticker rim
            drawPath(cat, color = Color.White, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
            // Jet-black cat fill
            drawPath(cat, color = Color(0xFF0E0F14))
            // Glowing accent eyes
            drawCircle(color = accentColor, radius = 2.1.dp.toPx(), center = Offset(thumbX - r * 0.34f, cy + r * 0.12f))
            drawCircle(color = accentColor, radius = 2.1.dp.toPx(), center = Offset(thumbX + r * 0.34f, cy + r * 0.12f))
            // Tiny secondary nose
            drawCircle(color = secondaryColor, radius = 1.4.dp.toPx(), center = Offset(thumbX, cy + r * 0.40f))
        }
    }
}

@Composable
private fun ColorTuneSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.width(42.dp))
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f).height(26.dp),
            colors = SliderDefaults.colors(
                thumbColor = NekoColors.CyanAccent,
                activeTrackColor = NekoColors.CyanAccent,
            ),
        )
        Text(valueText, style = MaterialTheme.typography.labelSmall, color = NekoColors.CyanAccent, modifier = Modifier.width(34.dp))
    }
}

@Composable
private fun PanelOptionRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.16f) else Color(0x14FFFFFF),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) NekoColors.CyanAccent else Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted)
                }
            }
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = NekoColors.CyanAccent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun toggle(current: PlayerPanel, target: PlayerPanel): PlayerPanel =
    if (current == target) PlayerPanel.NONE else target

private fun formatSpeed(bytesPerSec: Long): String? {
    if (bytesPerSec <= 0L) return null
    val kb = bytesPerSec / 1024.0
    val mb = kb / 1024.0
    return if (mb >= 1.0) "%.1f MB/s".format(Locale.ROOT, mb) else "%.0f KB/s".format(Locale.ROOT, kb)
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%02d:%02d".format(Locale.ROOT, m, s)
}
