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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.scraper.LibraryMediaItem
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.WatchHistoryItem
import io.nekoview.player.ui.theme.AuroraAmbientBackground
import io.nekoview.player.ui.theme.GlassSurface
import io.nekoview.player.ui.theme.NekoColors
import io.nekoview.player.ui.theme.NekoPillBadge
import io.nekoview.player.ui.theme.NekoviewBrandMark
import java.util.Locale

@Composable
fun HomeScreen(
    isTablet: Boolean,
    history: List<WatchHistoryItem>,
    libraryItems: List<LibraryMediaItem>,
    quarkLoggedIn: Boolean,
    activeAnime4K: Anime4KPreset,
    onPickLocalVideo: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenQuark: () -> Unit,
    onOpenLibrary: () -> Unit,
    onResumeItem: (WatchHistoryItem) -> Unit,
) {
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }

    val spotlight = remember(libraryItems) {
        libraryItems.firstOrNull { !it.backdropUrl.isNullOrBlank() || !it.posterUrl.isNullOrBlank() }
    }

    AuroraAmbientBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = if (isTablet) 32.dp else 18.dp,
                vertical = if (isTablet) 24.dp else 18.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item {
                SpotlightHeroCard(
                    isTablet = isTablet,
                    spotlight = spotlight,
                    latestHistory = history.firstOrNull(),
                    activeAnime4K = activeAnime4K,
                    quarkLoggedIn = quarkLoggedIn,
                    onPrimaryAction = {
                        when {
                            history.isNotEmpty() -> onResumeItem(history.first())
                            spotlight != null -> onOpenLibrary()
                            else -> onPickLocalVideo()
                        }
                    },
                    onOpenLibrary = onOpenLibrary,
                )
            }

            item {
                QuickActionsRow(
                    isTablet = isTablet,
                    quarkLoggedIn = quarkLoggedIn,
                    libraryCount = libraryItems.size,
                    onPickLocalVideo = onPickLocalVideo,
                    onOpenQuark = onOpenQuark,
                    onOpenLibrary = onOpenLibrary,
                    onOpenUrlClick = { showUrlDialog = true },
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("继续观看", style = MaterialTheme.typography.headlineSmall)
                    if (history.isNotEmpty()) {
                        Text(
                            "${history.size} 条记录",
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
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(history, key = { it.id }) { item ->
                            val poster = remember(item.title, libraryItems) {
                                val parsedTitle = FilenameParser.parse(item.title).title.lowercase()
                                libraryItems.firstOrNull {
                                    it.title.lowercase() == parsedTitle ||
                                        it.episodes.any { ep -> ep.fileName == item.title }
                                }?.let { it.backdropUrl ?: it.posterUrl }
                            }
                            HistoryWideCard(
                                item = item,
                                coverUrl = poster,
                                cardWidthDp = if (isTablet) 296 else 244,
                                onClick = { onResumeItem(item) },
                            )
                        }
                    }
                }
            }

            if (libraryItems.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("最近入库", style = MaterialTheme.typography.headlineSmall)
                        TextButton(onClick = onOpenLibrary) {
                            Text("查看全部 →", color = NekoColors.CyanAccent)
                        }
                    }
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        items(libraryItems.take(12), key = { it.groupKey }) { media ->
                            MiniPosterCard(
                                item = media,
                                widthDp = if (isTablet) 148 else 118,
                                onClick = onOpenLibrary,
                            )
                        }
                    }
                }
            }

            item {
                CapabilityStrip(isTablet = isTablet)
            }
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
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NekoColors.CyanAccent,
                        contentColor = Color(0xFF06161B),
                    ),
                ) { Text("立即播放", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SpotlightHeroCard(
    isTablet: Boolean,
    spotlight: LibraryMediaItem?,
    latestHistory: WatchHistoryItem?,
    activeAnime4K: Anime4KPreset,
    quarkLoggedIn: Boolean,
    onPrimaryAction: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    GlassSurface(
        shape = RoundedCornerShape(30.dp),
        color = Color(0xAA121626),
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isTablet) 232.dp else 206.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val heroUrl = spotlight?.backdropUrl ?: spotlight?.posterUrl
            if (!heroUrl.isNullOrBlank()) {
                AsyncImage(
                    model = heroUrl,
                    contentDescription = spotlight?.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Cinematic left-to-right + bottom-to-top scrim for effortless text contrast
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color(0xEE090B14),
                            0.55f to Color(0xB80E1222),
                            1.0f to if (!heroUrl.isNullOrBlank()) Color(0x40121626) else Color(0xAA1C1638),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = if (isTablet) 30.dp else 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NekoviewBrandMark(size = if (isTablet) 34.dp else 28.dp)
                    Text("喵映 · Nekoview", style = MaterialTheme.typography.headlineSmall)
                    NekoPillBadge("v0.7-rife", NekoColors.RoseAccent)
                }

                if (latestHistory != null) {
                    val parsed = remember(latestHistory.title) { FilenameParser.parse(latestHistory.title) }
                    Text(
                        text = parsed.title,
                        style = if (isTablet) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "gpu-next 秒开 · 超分全家桶 · 双源海报墙 · 多网盘原画直连",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NekoPillBadge(
                        label = if (activeAnime4K == Anime4KPreset.OFF) "超分: 原生" else activeAnime4K.label,
                        accent = if (activeAnime4K == Anime4KPreset.OFF) NekoColors.TextSecondary else NekoColors.VioletAccent,
                    )
                    NekoPillBadge(
                        label = if (quarkLoggedIn) "夸克已连接" else "夸克待扫码",
                        accent = if (quarkLoggedIn) NekoColors.EmeraldBadge else NekoColors.AmberWarn,
                    )
                    spotlight?.rating?.let { score ->
                        NekoPillBadge("★ %.1f".format(Locale.ROOT, score), NekoColors.AmberWarn)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onPrimaryAction,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NekoColors.CyanAccent,
                            contentColor = Color(0xFF06161B),
                        ),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            if (latestHistory != null) "继续观看" else "打开视频",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    if (spotlight != null) {
                        TextButton(onClick = onOpenLibrary) {
                            Text("浏览海报墙", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionsRow(
    isTablet: Boolean,
    quarkLoggedIn: Boolean,
    libraryCount: Int,
    onPickLocalVideo: () -> Unit,
    onOpenQuark: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenUrlClick: () -> Unit,
) {
    data class ActionTile(val title: String, val sub: String, val icon: ImageVector, val accent: Color, val onClick: () -> Unit)
    val tiles = listOf(
        ActionTile("本地视频", "直通 4K / HDR / ASS", Icons.Rounded.FolderOpen, NekoColors.CyanAccent, onPickLocalVideo),
        ActionTile("媒体源", if (quarkLoggedIn) "夸克 / 百度 / WebDAV" else "扫码即用 · 原画直连", Icons.Rounded.CloudQueue, NekoColors.VioletAccent, onOpenQuark),
        ActionTile("海报墙", if (libraryCount > 0) "已入库 $libraryCount 部作品" else "Bangumi / TMDB 刮削", Icons.Rounded.AutoAwesomeMosaic, NekoColors.EmeraldBadge, onOpenLibrary),
        ActionTile("网络直链", "HTTP / OpenList / Alist", Icons.Rounded.Link, NekoColors.RoseAccent, onOpenUrlClick),
    )

    if (isTablet) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            tiles.forEach { t ->
                QuickActionCard(t.title, t.sub, t.icon, t.accent, t.onClick, Modifier.weight(1f))
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionCard(tiles[0].title, tiles[0].sub, tiles[0].icon, tiles[0].accent, tiles[0].onClick, Modifier.weight(1f))
                QuickActionCard(tiles[1].title, tiles[1].sub, tiles[1].icon, tiles[1].accent, tiles[1].onClick, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionCard(tiles[2].title, tiles[2].sub, tiles[2].icon, tiles[2].accent, tiles[2].onClick, Modifier.weight(1f))
                QuickActionCard(tiles[3].title, tiles[3].sub, tiles[3].icon, tiles[3].accent, tiles[3].onClick, Modifier.weight(1f))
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
    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xBD131726),
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.08f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun HistoryWideCard(
    item: WatchHistoryItem,
    coverUrl: String?,
    cardWidthDp: Int,
    onClick: () -> Unit,
) {
    val parsed = remember(item.title) { FilenameParser.parse(item.title) }
    GlassSurface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xCC131726),
        modifier = Modifier
            .width(cardWidthDp.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .background(Brush.linearGradient(listOf(Color(0xFF1F2B4D), Color(0xFF2B1D4A)))),
                contentAlignment = Alignment.Center,
            ) {
                if (!coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = parsed.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0x22000000), Color(0xAA0A0D18)))),
                )
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = "播放",
                    tint = Color.White,
                    modifier = Modifier
                        .size(42.dp)
                        .background(Color(0x88090A0F), CircleShape)
                        .padding(7.dp),
                )
                Box(modifier = Modifier.align(Alignment.TopStart).padding(10.dp)) {
                    NekoPillBadge(
                        label = when (item.sourceType) {
                            "quark" -> "夸克"
                            "baidu" -> "百度"
                            "webdav" -> "WebDAV"
                            "url" -> "直链"
                            else -> "本地"
                        },
                        accent = NekoColors.CyanAccent,
                        filled = true,
                    )
                }
                parsed.episodeLabel?.let { ep ->
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                        NekoPillBadge(ep, NekoColors.VioletAccent)
                    }
                }
                LinearProgressIndicator(
                    progress = { item.progress },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.5.dp),
                    color = NekoColors.CyanAccent,
                    trackColor = Color(0x44FFFFFF),
                )
            }
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(parsed.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildList {
                        add("${formatDuration(item.positionMs)} / ${formatDuration(item.durationMs)}")
                        parsed.resolution?.let(this::add)
                        parsed.dynamicRange?.let(this::add)
                    }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = NekoColors.TextMuted,
                )
            }
        }
    }
}

@Composable
private fun MiniPosterCard(item: LibraryMediaItem, widthDp: Int, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(widthDp.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (!item.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.posterUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                item.rating?.let { score ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .background(Color(0xAA090A0F), CircleShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = NekoColors.AmberWarn, modifier = Modifier.size(11.dp))
                        Text("%.1f".format(Locale.ROOT, score), style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }
            }
        }
        Text(item.title, style = MaterialTheme.typography.labelMedium, color = NekoColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EmptyHistoryCard(onPickLocalVideo: () -> Unit, onOpenQuark: () -> Unit) {
    GlassSurface(shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.VideoFile, contentDescription = null, tint = NekoColors.VioletAccent, modifier = Modifier.size(38.dp))
            Text("还没有播放记录喵", style = MaterialTheme.typography.titleMedium)
            Text("选一部本地视频，或者打开媒体源直连网盘体验秒开和超分全家桶～", style = MaterialTheme.typography.bodyMedium, color = NekoColors.TextMuted)
            Spacer(modifier = Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onPickLocalVideo,
                    colors = ButtonDefaults.buttonColors(containerColor = NekoColors.CyanAccent, contentColor = Color(0xFF06161B)),
                ) { Text("打开本地视频", fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = onOpenQuark) { Text("去连接网盘", color = NekoColors.VioletAccent) }
            }
        }
    }
}

@Composable
private fun CapabilityStrip(isTablet: Boolean) {
    val chips = listOf(
        "gpu-next 秒开缓存",
        "GPU 着色器磁盘缓存",
        "FSRCNNX / Anime4K / FSR",
        "KrigBilateral 色度上采样",
        "夸克原生扫码登录",
        "144Hz 极光玻璃 UI",
    )
    GlassSurface(shape = RoundedCornerShape(22.dp), color = Color(0x99111524), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = NekoColors.VioletAccent, modifier = Modifier.size(18.dp))
                Text("喵映核心引擎", style = MaterialTheme.typography.titleMedium)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips) { label ->
                    NekoPillBadge(label, NekoColors.TextSecondary)
                }
            }
            if (isTablet) {
                Text(
                    "平板快捷键：Space 暂停 · ←→ 快进退 · ↑↓ 音量 · [ ] 倍速 · S 字幕 · A 音轨 · L 循环 · F 铺满 · I 统计 · . 逐帧",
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
    return if (h > 0L) "%d:%02d:%02d".format(Locale.ROOT, h, m, s) else "%02d:%02d".format(Locale.ROOT, m, s)
}
