package io.nekoview.player.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.WatchHistoryItem
import io.nekoview.player.ui.theme.NekoColors
import java.util.Locale

@Composable
fun HomeScreen(
    isTablet: Boolean,
    history: List<WatchHistoryItem>,
    quarkLoggedIn: Boolean,
    activeAnime4K: Anime4KPreset,
    onPickLocalVideo: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenQuark: () -> Unit,
    onResumeItem: (WatchHistoryItem) -> Unit,
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF14182D),
                        NekoColors.Obsidian,
                        NekoColors.Obsidian,
                    ),
                ),
            ),
        contentPadding = PaddingValues(
            horizontal = if (isTablet) 32.dp else 18.dp,
            vertical = if (isTablet) 28.dp else 20.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item {
            HeroHeader(
                activeAnime4K = activeAnime4K,
                quarkLoggedIn = quarkLoggedIn,
            )
        }

        item {
            QuickActionsRow(
                isTablet = isTablet,
                quarkLoggedIn = quarkLoggedIn,
                onPickLocalVideo = onPickLocalVideo,
                onOpenQuark = onOpenQuark,
                onOpenUrlClick = { showUrlDialog = true },
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "继续观看",
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (history.isNotEmpty()) {
                    Text(
                        text = "${history.size} 条记录",
                        style = MaterialTheme.typography.labelMedium,
                        color = NekoColors.TextMuted,
                    )
                }
            }
        }

        if (history.isEmpty()) {
            item {
                EmptyHistoryCard(onPickLocalVideo = onPickLocalVideo, onOpenQuark = onOpenQuark)
            }
        } else {
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(history, key = { it.id }) { item ->
                        HistoryCard(
                            item = item,
                            cardWidthDp = if (isTablet) 280 else 230,
                            onClick = { onResumeItem(item) },
                        )
                    }
                }
            }
        }

        item {
            CapabilityHighlights(isTablet = isTablet)
        }
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            containerColor = NekoColors.SurfaceElevated,
            title = { Text("打开直链 / WebDAV 流", color = NekoColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("https://... 或 http://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = urlInput.trim()
                        if (trimmed.isNotEmpty()) {
                            showUrlDialog = false
                            onOpenUrl(trimmed)
                            urlInput = ""
                        }
                    },
                ) { Text("立即播放") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun HeroHeader(
    activeAnime4K: Anime4KPreset,
    quarkLoggedIn: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF1A2542),
                            Color(0xFF1A1633),
                            Color(0xFF121420),
                        ),
                    ),
                )
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "喵映 · Nekoview",
                        style = MaterialTheme.typography.displaySmall,
                    )
                    Surface(
                        shape = CircleShape,
                        color = NekoColors.CyanAccent.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, NekoColors.CyanAccent.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            text = "v0.3",
                            style = MaterialTheme.typography.labelSmall,
                            color = NekoColors.CyanAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = "libmpv gpu-next · 满血 ASS · Anime4K · Bangumi/TMDB 海报墙 · 多网盘直连",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NekoColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        label = "Anime4K: ${activeAnime4K.label}",
                        accent = if (activeAnime4K == Anime4KPreset.OFF) NekoColors.TextMuted else NekoColors.VioletAccent,
                    )
                    StatusPill(
                        label = if (quarkLoggedIn) "夸克已连接" else "夸克未登录",
                        accent = if (quarkLoggedIn) NekoColors.EmeraldBadge else NekoColors.AmberWarn,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, accent: Color) {
    Surface(
        shape = CircleShape,
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun QuickActionsRow(
    isTablet: Boolean,
    quarkLoggedIn: Boolean,
    onPickLocalVideo: () -> Unit,
    onOpenQuark: () -> Unit,
    onOpenUrlClick: () -> Unit,
) {
    val cards = listOf(
        Triple("本地视频", "直通 SAF 选取 4K / HDR / MKV", Icons.Rounded.FolderOpen to onPickLocalVideo),
        Triple(
            "夸克网盘",
            if (quarkLoggedIn) "已登录 · 原画直连 & 自动续期" else "内置扫码 / 网页登录即用",
            Icons.Rounded.CloudQueue to onOpenQuark,
        ),
        Triple("网络直链", "HTTP / HTTPS / Alist / WebDAV", Icons.Rounded.Link to onOpenUrlClick),
    )

    if (isTablet) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            cards.forEachIndexed { idx, (title, sub, action) ->
                QuickActionCard(
                    title = title,
                    subtitle = sub,
                    icon = action.first,
                    accent = when (idx) {
                        0 -> NekoColors.CyanAccent
                        1 -> NekoColors.VioletAccent
                        else -> NekoColors.RoseAccent
                    },
                    onClick = action.second,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cards.forEachIndexed { idx, (title, sub, action) ->
                QuickActionCard(
                    title = title,
                    subtitle = sub,
                    icon = action.first,
                    accent = when (idx) {
                        0 -> NekoColors.CyanAccent
                        1 -> NekoColors.VioletAccent
                        else -> NekoColors.RoseAccent
                    },
                    onClick = action.second,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(24.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = NekoColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HistoryCard(
    item: WatchHistoryItem,
    cardWidthDp: Int,
    onClick: () -> Unit,
) {
    val parsed = remember(item.title) { FilenameParser.parse(item.title) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier
            .width(cardWidthDp.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF1F2B4D), Color(0xFF281F44)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = "播放",
                    tint = NekoColors.CyanAccent,
                    modifier = Modifier
                        .size(40.dp)
                        .background(Color(0x66000000), CircleShape)
                        .padding(6.dp),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                ) {
                    StatusPill(
                        label = when (item.sourceType) {
                            "quark" -> "夸克"
                            "baidu" -> "百度"
                            "webdav" -> "WebDAV"
                            "url" -> "直链"
                            else -> "本地"
                        },
                        accent = NekoColors.CyanAccent,
                    )
                }
                parsed.episodeLabel?.let { ep ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        StatusPill(label = ep, accent = NekoColors.VioletAccent)
                    }
                }
            }
            Text(
                text = parsed.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (parsed.badges.isNotEmpty()) {
                Text(
                    text = parsed.badges.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = NekoColors.CyanAccent.copy(alpha = 0.85f),
                    maxLines = 1,
                )
            }
            LinearProgressIndicator(
                progress = { item.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = NekoColors.CyanAccent,
                trackColor = Color(0x33FFFFFF),
            )
            Text(
                text = "${formatDuration(item.positionMs)} / ${formatDuration(item.durationMs)}",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun EmptyHistoryCard(
    onPickLocalVideo: () -> Unit,
    onOpenQuark: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                Icons.Rounded.VideoFile,
                contentDescription = null,
                tint = NekoColors.VioletAccent,
                modifier = Modifier.size(40.dp),
            )
            Text("还没有播放记录喵", style = MaterialTheme.typography.titleMedium)
            Text(
                "选一部本地视频，或者登录夸克网盘直连播放试试 Anime4K 的锋利质感～",
                style = MaterialTheme.typography.bodyMedium,
                color = NekoColors.TextMuted,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPickLocalVideo,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NekoColors.CyanAccent,
                        contentColor = Color(0xFF06161B),
                    ),
                ) {
                    Text("打开本地视频", fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onOpenQuark) {
                    Text("去登录夸克", color = NekoColors.VioletAccent)
                }
            }
        }
    }
}

@Composable
private fun CapabilityHighlights(isTablet: Boolean) {
    val chips = listOf(
        "gpu-next / Vulkan 渲染",
        "满血 libass 特效字幕",
        "Anime4K v4.0.1 内置",
        "夸克 403 无感续期",
        "外接键盘 + 手势锁",
        "144Hz 自适应 UI",
    )
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = NekoColors.SurfaceCard.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = NekoColors.VioletAccent,
                    modifier = Modifier.size(18.dp),
                )
                Text("喵映核心特性", style = MaterialTheme.typography.titleMedium)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips) { label ->
                    Surface(
                        shape = CircleShape,
                        color = Color(0x16FFFFFF),
                        border = BorderStroke(1.dp, NekoColors.GlassStroke),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = NekoColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            if (isTablet) {
                Text(
                    "小贴士：平板横屏接蓝牙键盘时，支持 Space 暂停 / 方向键快进退 / [ ] 调倍速 / S 切字幕 / A 切音轨 / F 切换铺满。",
                    style = MaterialTheme.typography.labelSmall,
                    color = NekoColors.TextMuted,
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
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
