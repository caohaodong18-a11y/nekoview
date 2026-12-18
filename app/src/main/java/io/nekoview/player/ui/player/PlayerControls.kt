package io.nekoview.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nekoview.player.core.engine.AspectMode
import io.nekoview.player.core.engine.EnginePhase
import io.nekoview.player.core.engine.PlaybackState
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.ui.theme.NekoColors
import java.util.Locale

enum class PlayerPanel {
    NONE,
    ANIME4K,
    SPEED,
    AUDIO,
    SUBTITLE,
}

@Composable
fun PlayerControlsOverlay(
    state: PlaybackState,
    controlsVisible: Boolean,
    controlsLocked: Boolean,
    activePanel: PlayerPanel,
    transientHint: String?,
    onBack: () -> Unit,
    onToggleLock: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onFrameStep: () -> Unit,
    onToggleStats: () -> Unit,
    onCycleAspect: () -> Unit,
    onEnterPip: () -> Unit,
    onSelectPanel: (PlayerPanel) -> Unit,
    onSelectAnime4K: (Anime4KPreset) -> Unit,
    onSelectSpeed: (Double) -> Unit,
    onSelectAudio: (Int) -> Unit,
    onSelectSubtitle: (Int?) -> Unit,
    onSubDelayDelta: (Double) -> Unit,
    onLoadExternalSub: () -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }

    Box(modifier = Modifier.fillMaxSize()) {
        // Loading / stream auto-recovery spinner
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
                        text = when (state.phase) {
                            EnginePhase.RESOLVING -> "正在获取夸克原画直链…"
                            EnginePhase.RECOVERING -> "直链已过期，正在无感续期并回到断点…"
                            EnginePhase.BUFFERING -> "缓冲中…"
                            else -> "正在加载视频…"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = NekoColors.TextPrimary,
                    )
                }
            }
        }

        // Transient gesture feedback pill (seek delta / brightness / volume / 2x speed)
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
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xD907080D), Color.Transparent),
                            ),
                        )
                        .safeDrawingPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                if (state.videoWidth > 0 && state.videoHeight > 0) {
                                    add("${state.videoWidth}×${state.videoHeight}")
                                }
                                if (state.videoFps > 1.0) {
                                    add("%.2f fps".format(Locale.ROOT, state.videoFps))
                                }
                                if (state.hwdecActive.isNotBlank() && state.hwdecActive != "no") {
                                    add("硬解 ${state.hwdecActive}")
                                }
                                if (state.anime4KPreset != Anime4KPreset.OFF) {
                                    add("Anime4K ${state.anime4KPreset.label}")
                                }
                            }.joinToString(" · ")
                            if (techMeta.isNotEmpty()) {
                                Text(
                                    text = techMeta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NekoColors.CyanAccent.copy(alpha = 0.88f),
                                )
                            }
                        }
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
                    CircleIconAction(
                        icon = Icons.Rounded.Replay10,
                        label = "后退10秒",
                        sizeDp = 50,
                        onClick = { onSeekBy(-10_000L) },
                    )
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
                    CircleIconAction(
                        icon = Icons.Rounded.Forward10,
                        label = "快进10秒",
                        sizeDp = 50,
                        onClick = { onSeekBy(10_000L) },
                    )
                }

                // Bottom scrim + scrubber + quick pills
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xE607080D)),
                            ),
                        )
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
                        Text(
                            text = formatClock(displayPosMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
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
                                inactiveTrackColor = Color(0x44FFFFFF),
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formatClock(state.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = NekoColors.TextSecondary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HudPill(
                                icon = Icons.Rounded.AutoAwesome,
                                label = "超分: ${state.anime4KPreset.label}",
                                active = state.anime4KPreset != Anime4KPreset.OFF || activePanel == PlayerPanel.ANIME4K,
                                onClick = {
                                    onSelectPanel(
                                        if (activePanel == PlayerPanel.ANIME4K) PlayerPanel.NONE else PlayerPanel.ANIME4K,
                                    )
                                },
                            )
                            HudPill(
                                icon = Icons.Rounded.Speed,
                                label = "%.2gx".format(Locale.ROOT, state.speed),
                                active = state.speed != 1.0 || activePanel == PlayerPanel.SPEED,
                                onClick = {
                                    onSelectPanel(
                                        if (activePanel == PlayerPanel.SPEED) PlayerPanel.NONE else PlayerPanel.SPEED,
                                    )
                                },
                            )
                            HudPill(
                                icon = Icons.Rounded.AspectRatio,
                                label = state.aspectMode.label,
                                active = state.aspectMode != AspectMode.FIT,
                                onClick = onCycleAspect,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HudPill(
                                icon = Icons.Rounded.Audiotrack,
                                label = "音轨",
                                active = activePanel == PlayerPanel.AUDIO,
                                onClick = {
                                    onSelectPanel(
                                        if (activePanel == PlayerPanel.AUDIO) PlayerPanel.NONE else PlayerPanel.AUDIO,
                                    )
                                },
                            )
                            HudPill(
                                icon = Icons.Rounded.Subtitles,
                                label = "字幕",
                                active = activePanel == PlayerPanel.SUBTITLE,
                                onClick = {
                                    onSelectPanel(
                                        if (activePanel == PlayerPanel.SUBTITLE) PlayerPanel.NONE else PlayerPanel.SUBTITLE,
                                    )
                                },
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
        }

        // Slide-over glass side panel for Anime4K / Speed / Audio / Subtitles
        AnimatedVisibility(
            visible = activePanel != PlayerPanel.NONE && !controlsLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .safeDrawingPadding()
                .padding(end = 18.dp, top = 56.dp, bottom = 76.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = NekoColors.GlassFill,
                border = BorderStroke(1.dp, NekoColors.GlassStroke),
                modifier = Modifier.widthIn(min = 250.dp, max = 310.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (activePanel) {
                                PlayerPanel.ANIME4K -> "Anime4K 实时超分"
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
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(Anime4KPreset.entries) { preset ->
                                    PanelOptionRow(
                                        title = preset.label,
                                        subtitle = preset.description,
                                        selected = state.anime4KPreset == preset,
                                        onClick = { onSelectAnime4K(preset) },
                                    )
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
                                        PanelOptionRow(
                                            title = track.displayLabel,
                                            subtitle = if (track.selected) "当前播放" else null,
                                            selected = track.selected,
                                            onClick = { onSelectAudio(track.id) },
                                        )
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
                                Text(
                                    text = "延迟: %+.1fs".format(Locale.ROOT, state.subtitleDelaySec),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Row {
                                    TextButton(onClick = { onSubDelayDelta(-0.2) }) { Text("-0.2s") }
                                    TextButton(onClick = { onSubDelayDelta(0.2) }) { Text("+0.2s") }
                                }
                            }
                            TextButton(onClick = onLoadExternalSub) {
                                Text("加载本地外挂字幕 (.ass/.srt)…", color = NekoColors.VioletAccent)
                            }
                            LazyColumn(
                                modifier = Modifier.height(170.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                item {
                                    PanelOptionRow(
                                        title = "关闭字幕",
                                        subtitle = null,
                                        selected = state.subtitleTracks.none { it.selected },
                                        onClick = { onSelectSubtitle(null) },
                                    )
                                }
                                items(state.subtitleTracks, key = { it.id }) { track ->
                                    PanelOptionRow(
                                        title = track.displayLabel,
                                        subtitle = if (track.isExternal) "外挂字幕" else null,
                                        selected = track.selected,
                                        onClick = { onSelectSubtitle(track.id) },
                                    )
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
private fun CircleIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    sizeDp: Int,
    onClick: () -> Unit,
) {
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
private fun HudPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (active) NekoColors.CyanAccent.copy(alpha = 0.2f) else Color(0x66121521),
        border = BorderStroke(
            1.dp,
            if (active) NekoColors.CyanAccent.copy(alpha = 0.5f) else NekoColors.GlassStroke,
        ),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) NekoColors.CyanAccent else Color.White,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) NekoColors.CyanAccent else Color.White,
            )
        }
    }
}

@Composable
private fun PanelOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) NekoColors.CyanAccent.copy(alpha = 0.16f) else Color(0x14FFFFFF),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = NekoColors.CyanAccent,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        "%d:%02d:%02d".format(Locale.ROOT, h, m, s)
    } else {
        "%02d:%02d".format(Locale.ROOT, m, s)
    }
}
