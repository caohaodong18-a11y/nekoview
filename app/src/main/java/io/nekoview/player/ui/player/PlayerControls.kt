package io.nekoview.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.nekoview.player.core.engine.InterpolationFilter
import io.nekoview.player.core.engine.PlaybackState
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ShaderGroup
import io.nekoview.player.core.store.ToneMappingMode
import io.nekoview.player.ui.theme.NekoColors
import java.util.Locale

enum class PlayerPanel {
    NONE,
    ANIME4K,
    FRAME_INTERP,
    IMAGE_AUDIO,
    SPEED,
    AUDIO,
    SUBTITLE,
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
    onSwitchKernel: () -> Unit,
    onToggleLock: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onFrameStep: () -> Unit,
    onCycleAbLoop: () -> Unit,
    onToggleStats: () -> Unit,
    onCycleAspect: () -> Unit,
    onEnterPip: () -> Unit,
    onSelectPanel: (PlayerPanel) -> Unit,
    onSelectAnime4K: (Anime4KPreset) -> Unit,
    onToggleKrigBilateral: (Boolean) -> Unit,
    onSelectFrameRateTarget: (FrameRateTarget) -> Unit,
    onSelectInterpolationFilter: (InterpolationFilter) -> Unit,
    onSelectToneMapping: (ToneMappingMode) -> Unit,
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
        // Loading / stream auto-recovery pill
        if (state.phase == EnginePhase.BUFFERING ||
            state.phase == EnginePhase.PREPARING ||
            state.phase == EnginePhase.RESOLVING ||
            state.phase == EnginePhase.RECOVERING
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xB8090A0F),
                border = BorderStroke(1.dp, NekoColors.GlassStroke),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        color = NekoColors.CyanAccent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = buildString {
                            append(
                                when (state.phase) {
                                    EnginePhase.RESOLVING -> "正在解析原画直链"
                                    EnginePhase.RECOVERING -> "直链过期，无感续期中"
                                    EnginePhase.BUFFERING -> "缓冲中"
                                    else -> "正在加载视频"
                                },
                            )
                            val netText = formatSpeed(state.cacheSpeedBytesPerSec)
                            if (netText != null) {
                                append(" · ")
                                append(netText)
                            }
                            if (state.bufferedMs > 0L) {
                                append(" · 已缓 %.1fs".format(Locale.ROOT, state.bufferedMs / 1000.0))
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = NekoColors.TextPrimary,
                    )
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
                                if (state.videoFps > 1.0) add("%.2f fps".format(Locale.ROOT, state.videoFps))
                                add(state.kernel.shortLabel)
                                if (state.hwdecActive.isNotBlank() && state.hwdecActive != "no") add("硬解 ${state.hwdecActive}")
                                else if (!state.hwdecEnabled) add("软解")
                                if (state.anime4KPreset != Anime4KPreset.OFF) add("超分 ${state.anime4KPreset.label}")
                                if (state.krigBilateralEnabled) add("Krig")
                                if (state.interpolationStatusText.isNotBlank() && state.kernel == io.nekoview.player.core.engine.PlayerKernel.MEDIA3_SMOOTH) {
                                    add(state.interpolationStatusText)
                                } else if (state.frameRateTarget != FrameRateTarget.OFF) {
                                    val targetPart = state.targetOutputFps?.let { "%.0ffps".format(Locale.ROOT, it) } ?: state.frameRateTarget.shortLabel
                                    val hzPart = if (state.actualDisplayHz > 1f) "/%.0fHz".format(Locale.ROOT, state.actualDisplayHz) else ""
                                    add("插帧 $targetPart$hzPart")
                                }
                                if (state.nightAudioBoost) add("夜间音效")
                                if (state.abLoopA != null) add(if (state.abLoopB != null) "A-B循环中" else "A点已设")
                            }.joinToString(" · ")
                            if (techMeta.isNotEmpty()) {
                                Text(techMeta, style = MaterialTheme.typography.labelSmall, color = NekoColors.CyanAccent.copy(alpha = 0.88f))
                            }
                        }
                        HudPill(
                            icon = Icons.Rounded.Tune,
                            label = "切 ${if (state.kernel == io.nekoview.player.core.engine.PlayerKernel.LIBMPV) "Smooth" else "MPV"}",
                            active = state.kernel == io.nekoview.player.core.engine.PlayerKernel.MEDIA3_SMOOTH,
                            onClick = onSwitchKernel,
                        )
                        IconButton(onClick = onToggleLock) {
                            Icon(Icons.Rounded.LockOpen, contentDescription = "锁定手势", tint = Color.White)
                        }
                        IconButton(onClick = onToggleStats) {
                            Icon(
                                Icons.Rounded.QueryStats,
                                contentDescription = "性能统计",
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
                        Text(formatClock(displayPosMs), style = MaterialTheme.typography.labelMedium, color = Color.White)
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            // Subtle buffered track behind active Slider
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x2EFFFFFF)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(state.bufferedProgress.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .background(Color(0x66FFFFFF)),
                                )
                            }
                            Slider(
                                value = displayProgress,
                                onValueChange = {
                                    dragging = true
                                    dragProgress = it
                                },
                                onValueChangeFinished = {
                                    dragging = false
                                    onSeekTo((dragProgress * state.durationMs).toLong())
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = NekoColors.CyanAccent,
                                    activeTrackColor = NekoColors.CyanAccent,
                                    inactiveTrackColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text(formatClock(state.durationMs), style = MaterialTheme.typography.labelMedium, color = NekoColors.TextSecondary)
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
                            active = state.anime4KPreset != Anime4KPreset.OFF || state.krigBilateralEnabled || activePanel == PlayerPanel.ANIME4K,
                            onClick = { onSelectPanel(toggle(activePanel, PlayerPanel.ANIME4K)) },
                        )
                        HudPill(
                            icon = Icons.Rounded.Speed,
                            label = if (state.frameRateTarget == FrameRateTarget.OFF) "插帧" else "插帧 ${state.frameRateTarget.shortLabel}",
                            active = state.frameRateTarget != FrameRateTarget.OFF || activePanel == PlayerPanel.FRAME_INTERP,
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
                modifier = Modifier.widthIn(min = 260.dp, max = 320.dp),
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
                                PlayerPanel.FRAME_INTERP -> "分档插帧与高刷匹配"
                                PlayerPanel.IMAGE_AUDIO -> "HDR 画质与音效"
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text("KrigBilateral 色度上采样", style = MaterialTheme.typography.labelMedium, color = Color.White)
                                    Text("可与任意超分叠加，消除红边色溢", style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted)
                                }
                                Switch(
                                    checked = state.krigBilateralEnabled,
                                    onCheckedChange = onToggleKrigBilateral,
                                    colors = SwitchDefaults.colors(checkedThumbColor = NekoColors.Obsidian, checkedTrackColor = NekoColors.CyanAccent),
                                )
                            }
                            val grouped = remember { Anime4KPreset.entries.groupBy { it.group } }
                            LazyColumn(
                                modifier = Modifier.height(250.dp),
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
                                text = if (state.kernel == io.nekoview.player.core.engine.PlayerKernel.MEDIA3_SMOOTH) {
                                    "当前 SmoothMotion（open-svpflow GPU 逐块运动估计 + 补偿）：${state.interpolationStatusText.ifBlank { "准备中" }}"
                                } else {
                                    "当前为 libmpv 时域消抖模式；如需真·GPU 运动补偿 60/90/120fps 插帧，点右上角「切 Smooth」即可无缝换核！"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.kernel == io.nekoview.player.core.engine.PlayerKernel.MEDIA3_SMOOTH) NekoColors.EmeraldBadge else NekoColors.TextMuted,
                            )
                            if (state.frameRateTarget != FrameRateTarget.OFF && state.actualDisplayHz > 1f) {
                                Text(
                                    text = "当前：目标 %.1f fps · 屏幕 %.0f Hz".format(
                                        Locale.ROOT,
                                        state.targetOutputFps ?: state.videoFps,
                                        state.actualDisplayHz,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NekoColors.CyanAccent,
                                )
                            }
                            LazyColumn(
                                modifier = Modifier.height(190.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                items(FrameRateTarget.entries, key = { it.id }) { target ->
                                    PanelOptionRow(target.label, target.description, state.frameRateTarget == target) {
                                        onSelectFrameRateTarget(target)
                                    }
                                }
                            }
                            Text("平滑滤波质感", style = MaterialTheme.typography.labelSmall, color = NekoColors.VioletAccent)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                InterpolationFilter.entries.forEach { f ->
                                    PanelOptionRow(f.label, f.description, state.interpolationFilter == f) {
                                        onSelectInterpolationFilter(f)
                                    }
                                }
                            }
                        }
                        PlayerPanel.IMAGE_AUDIO -> {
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
                            Text("HDR / DV 色调映射", style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted)
                            LazyColumn(modifier = Modifier.height(160.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                items(ToneMappingMode.entries) { mode ->
                                    PanelOptionRow(mode.label, mode.description, state.toneMapping == mode) {
                                        onSelectToneMapping(mode)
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
    Surface(
        shape = CircleShape,
        color = if (active) NekoColors.CyanAccent.copy(alpha = 0.2f) else Color(0x66121521),
        border = BorderStroke(1.dp, if (active) NekoColors.CyanAccent.copy(alpha = 0.5f) else NekoColors.GlassStroke),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = label, tint = if (active) NekoColors.CyanAccent else Color.White, modifier = Modifier.size(15.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) NekoColors.CyanAccent else Color.White)
        }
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
