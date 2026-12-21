package io.nekoview.player.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.core.scraper.LibraryMediaItem
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.WatchHistoryItem
import io.nekoview.player.ui.theme.StickerBadge
import io.nekoview.player.ui.theme.StickerCard
import io.nekoview.player.ui.theme.TicketCard
import io.nekoview.player.ui.theme.ZineCanvasBackground
import io.nekoview.player.ui.theme.ZineMasthead
import io.nekoview.player.ui.theme.ZineTheme
import java.util.Locale

@Composable
fun HomeScreen(
    isTablet: Boolean,
    history: List<WatchHistoryItem>,
    libraryItems: List<LibraryMediaItem>,
    quarkLoggedIn: Boolean,
    activeAnime4K: Anime4KPreset,
    onToggleDayNight: () -> Unit,
    onPickLocalVideo: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenQuark: () -> Unit,
    onOpenLibrary: () -> Unit,
    onResumeItem: (WatchHistoryItem) -> Unit,
    onSurprisePlay: (LibraryEpisode) -> Unit,
) {
    val c = ZineTheme.colors
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }

    val latestHistory = history.firstOrNull()
    val spotlight = remember(libraryItems) {
        libraryItems.firstOrNull { !it.backdropUrl.isNullOrBlank() || !it.posterUrl.isNullOrBlank() }
    }
    val allEpisodes = remember(libraryItems) { libraryItems.flatMap { it.episodes } }

    ZineCanvasBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = if (isTablet) 30.dp else 18.dp,
                vertical = 22.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // 1. Zine Masthead with interactive blinking black cat & Day/Night sticker switch
            item {
                ZineMasthead(
                    issueLabel = "VOL.10",
                    title = "NEKOVIEW 喵映",
                    subtitle = if (activeAnime4K != Anime4KPreset.OFF) "超分 ${activeAnime4K.label}" else "PRIVATE CINEMA ZINE",
                    onToggleDayNight = onToggleDayNight,
                )
            }

            // 2. Cinema Ticket Hero Card (Continue Watching or Featured Poster)
            item {
                FeaturedTicketHero(
                    isTablet = isTablet,
                    latestHistory = latestHistory,
                    spotlight = spotlight,
                    quarkLoggedIn = quarkLoggedIn,
                    onResume = { latestHistory?.let(onResumeItem) },
                    onOpenLibrary = onOpenLibrary,
                    onPickLocal = onPickLocalVideo,
                )
            }

            // 3. Collage Quick-Action Sticker Strip (includes Surprise Dice!)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ZineSectionHeader(tag = "QUICK CUT", title = "快捷贴纸台")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        QuickStickerTile(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.FolderOpen,
                            title = "本地片源",
                            sub = "直读原盘",
                            accent = c.accentPrimary,
                            onAccent = c.onAccentPrimary,
                            tilt = -1.4f,
                            onClick = onPickLocalVideo,
                        )
                        QuickStickerTile(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.CloudQueue,
                            title = "网盘媒体源",
                            sub = if (quarkLoggedIn) "夸克已连" else "夸克/百度",
                            accent = c.accentSecondary,
                            onAccent = c.onAccentSecondary,
                            tilt = 1.2f,
                            onClick = onOpenQuark,
                        )
                        QuickStickerTile(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Link,
                            title = "直链投播",
                            sub = "HTTP/M3U8",
                            accent = c.accentCyan,
                            onAccent = Color(0xFF0D0E12),
                            tilt = -0.9f,
                            onClick = { showUrlDialog = true },
                        )
                        QuickStickerTile(
                            modifier = Modifier.weight(1f),
                            icon = Icons.Rounded.Casino,
                            title = "盲盒抽番",
                            sub = if (allEpisodes.isNotEmpty()) "随机开播" else "先刮海报墙",
                            accent = if (c.isDark) Color(0xFF5CF28E) else Color(0xFF16A34A),
                            onAccent = if (c.isDark) Color(0xFF0D0E12) else Color.White,
                            tilt = 1.6f,
                            onClick = {
                                val pick = allEpisodes.randomOrNull()
                                if (pick != null) onSurprisePlay(pick) else onOpenLibrary()
                            },
                        )
                    }
                }
            }

            // 4. Continue Watching Horizontal Film-Strip Collage
            if (history.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ZineSectionHeader(tag = "REEL", title = "继续放映", trailing = "${history.size} 条记录")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(history.take(12), key = { _, it -> it.id }) { idx, item ->
                                val tilt = if (idx % 2 == 0) -1.2f else 1.2f
                                StickerCard(
                                    modifier = Modifier.width(if (isTablet) 268.dp else 224.dp),
                                    onClick = { onResumeItem(item) },
                                    tiltDegrees = tilt,
                                    showTape = idx % 3 == 0,
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            StickerBadge(
                                                label = sourceLabel(item.sourceType),
                                                bgColor = c.accentSecondary,
                                                contentColor = c.onAccentSecondary,
                                            )
                                            StickerBadge(
                                                label = "${(item.progress * 100).toInt()}%",
                                                bgColor = c.accentPrimary,
                                                contentColor = c.onAccentPrimary,
                                            )
                                        }
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = c.inkPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        // Hard-edged progress bar
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(c.paperBg)
                                                .border(1.2.dp, c.stickerBorder, RoundedCornerShape(4.dp)),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(item.progress.coerceIn(0.04f, 1f))
                                                    .fillMaxHeight()
                                                    .background(c.accentPrimary),
                                            )
                                        }
                                        Text(
                                            text = "${formatDuration(item.positionMs)} / ${formatDuration(item.durationMs)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = c.inkMuted,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5. Scrapbook Poster Wall Preview
            if (libraryItems.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ZineSectionHeader(tag = "ARCHIVE", title = "最近入库特刊")
                            StickerCard(
                                onClick = onOpenLibrary,
                                containerColor = c.cardElevated,
                                shadowOffset = 2.dp,
                                cornerRadius = 10.dp,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.AutoAwesomeMosaic, null, tint = c.inkPrimary, modifier = Modifier.size(14.dp))
                                    Text("全部 ${libraryItems.size}", style = MaterialTheme.typography.labelSmall, color = c.inkPrimary)
                                }
                            }
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            contentPadding = PaddingValues(top = 8.dp, bottom = 6.dp),
                        ) {
                            itemsIndexed(libraryItems.take(12), key = { _, it -> it.groupKey }) { idx, media ->
                                val tilt = when (idx % 4) {
                                    0 -> -1.8f
                                    1 -> 1.4f
                                    2 -> -0.9f
                                    else -> 1.8f
                                }
                                StickerCard(
                                    modifier = Modifier.width(if (isTablet) 168.dp else 142.dp),
                                    onClick = onOpenLibrary,
                                    tiltDegrees = tilt,
                                    showTape = true,
                                    tapeColor = if (idx % 2 == 0) c.accentPrimary.copy(alpha = 0.8f) else c.accentSecondary.copy(alpha = 0.8f),
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(0.68f)
                                                .background(c.cardElevated),
                                        ) {
                                            AsyncImage(
                                                model = media.posterUrl ?: media.backdropUrl,
                                                contentDescription = media.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            if (media.rating != null && media.rating > 0.0) {
                                                StickerBadge(
                                                    label = "★ %.1f".format(Locale.ROOT, media.rating),
                                                    bgColor = c.accentPrimary,
                                                    contentColor = c.onAccentPrimary,
                                                    tiltDegrees = -3f,
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(8.dp),
                                                )
                                            }
                                            StickerBadge(
                                                label = "${media.episodes.size} 集",
                                                bgColor = Color(0xDD0D0E12),
                                                contentColor = Color.White,
                                                borderColor = Color.White,
                                                modifier = Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(8.dp),
                                            )
                                        }
                                        Text(
                                            text = media.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = c.inkPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            containerColor = c.cardBg,
            title = { Text("输入视频直链", color = c.inkPrimary, fontWeight = FontWeight.Black) },
            text = {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    placeholder = { Text("https://... (.mp4 / .mkv / .m3u8)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = urlInput.trim()
                        if (trimmed.isNotEmpty()) {
                            showUrlDialog = false
                            onOpenUrl(trimmed)
                        }
                    },
                ) {
                    Text("立刻播放", color = c.accentPrimary, fontWeight = FontWeight.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) {
                    Text("取消", color = c.inkMuted)
                }
            },
        )
    }
}

@Composable
private fun FeaturedTicketHero(
    isTablet: Boolean,
    latestHistory: WatchHistoryItem?,
    spotlight: LibraryMediaItem?,
    quarkLoggedIn: Boolean,
    onResume: () -> Unit,
    onOpenLibrary: () -> Unit,
    onPickLocal: () -> Unit,
) {
    val c = ZineTheme.colors
    val heroHeight = if (isTablet) 230.dp else 196.dp

    TicketCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        onClick = {
            when {
                latestHistory != null -> onResume()
                spotlight != null -> onOpenLibrary()
                else -> onPickLocal()
            }
        },
        accentColor = c.accentPrimary,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight),
        ) {
            val cover = spotlight?.backdropUrl ?: spotlight?.posterUrl
            if (!cover.isNullOrBlank()) {
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xEE0D0E12),
                                    Color(0xB80D0E12),
                                    Color(0x440D0E12),
                                ),
                            ),
                        ),
                )
            }

            val onHeroText = if (!cover.isNullOrBlank()) Color.White else c.inkPrimary
            val onHeroSub = if (!cover.isNullOrBlank()) Color(0xFFD5DAE8) else c.inkSecondary

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(0.82f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StickerBadge(
                            label = if (latestHistory != null) "NOW PLAYING ▸" else "FEATURED TICKET",
                            bgColor = c.accentPrimary,
                            contentColor = c.onAccentPrimary,
                            tiltDegrees = -2f,
                        )
                        StickerBadge(
                            label = if (quarkLoggedIn) "CLOUD READY" else "LOCAL + CLOUD",
                            bgColor = c.accentSecondary,
                            contentColor = c.onAccentSecondary,
                            tiltDegrees = 1.5f,
                        )
                    }
                    Text(
                        text = latestHistory?.title ?: spotlight?.title ?: "把第一部番剧贴进你的放映本",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Black),
                        color = onHeroText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (latestHistory != null) {
                            "上次看到 ${formatDuration(latestHistory.positionMs)} · 点整张票根立刻续播"
                        } else {
                            "发烧级 libmpv 画质管线 + 19 款超分着色器 + 120Hz 整数倍去抖 + 8 并发满血网盘代理"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = onHeroSub,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Right stub play stamp
                Box(
                    modifier = Modifier.weight(0.18f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(c.accentPrimary)
                                .border(2.dp, c.stickerBorder, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "播放",
                                tint = c.onAccentPrimary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                        Text(
                            text = "ADMIT ONE",
                            style = MaterialTheme.typography.labelSmall,
                            color = onHeroSub,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStickerTile(
    modifier: Modifier,
    icon: ImageVector,
    title: String,
    sub: String,
    accent: Color,
    onAccent: Color,
    tilt: Float,
    onClick: () -> Unit,
) {
    val c = ZineTheme.colors
    StickerCard(
        modifier = modifier,
        onClick = onClick,
        containerColor = c.cardBg,
        shadowColor = accent,
        tiltDegrees = tilt,
        shadowOffset = 4.dp,
        cornerRadius = 14.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent)
                    .border(1.5.dp, c.stickerBorder, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = onAccent, modifier = Modifier.size(20.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = c.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ZineSectionHeader(
    tag: String,
    title: String,
    trailing: String? = null,
) {
    val c = ZineTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StickerBadge(
                label = tag,
                bgColor = c.inkPrimary,
                contentColor = c.paperBg,
                borderColor = c.inkPrimary,
                tiltDegrees = -2f,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(fontStyle = FontStyle.Italic),
                color = c.inkPrimary,
            )
        }
        if (trailing != null) {
            Text(text = trailing, style = MaterialTheme.typography.labelSmall, color = c.inkMuted)
        }
    }
}

private fun sourceLabel(type: String): String = when (type) {
    "quark" -> "夸克"
    "baidu" -> "百度"
    "thunder" -> "迅雷"
    "webdav" -> "WEBDAV"
    "url" -> "直链"
    else -> "本地"
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(Locale.ROOT, h, m, s)
    else "%02d:%02d".format(Locale.ROOT, m, s)
}
