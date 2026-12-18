package io.nekoview.player.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.core.scraper.LibraryMediaItem
import io.nekoview.player.core.scraper.MediaCategory
import io.nekoview.player.ui.theme.InteractiveNekoMascot
import io.nekoview.player.ui.theme.StickerBadge
import io.nekoview.player.ui.theme.StickerCard
import io.nekoview.player.ui.theme.ZineCanvasBackground
import io.nekoview.player.ui.theme.ZineTheme
import java.util.Locale

@Composable
fun LibraryScreen(
    isTablet: Boolean,
    items: List<LibraryMediaItem>,
    watchedIds: Set<String> = emptySet(),
    onPlayEpisode: (LibraryMediaItem, LibraryEpisode) -> Unit,
    onRemoveItem: (LibraryMediaItem) -> Unit,
    onRescrapeItem: (LibraryMediaItem, String, Boolean) -> Unit,
    onGoSources: () -> Unit,
    onScanLocalFolder: () -> Unit,
) {
    val c = ZineTheme.colors
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<MediaCategory?>(null) }
    var selectedDetail by remember { mutableStateOf<LibraryMediaItem?>(null) }

    val filtered = remember(items, query, selectedCategory) {
        val q = query.trim().lowercase()
        items.filter { item ->
            val catOk = selectedCategory == null || item.category == selectedCategory
            val qOk = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.originalTitle.lowercase().contains(q)
            catOk && qOk
        }
    }

    ZineCanvasBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (isTablet) 30.dp else 18.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StickerBadge(
                        label = "POSTER ZINE",
                        bgColor = c.accentSecondary,
                        contentColor = c.onAccentSecondary,
                        tiltDegrees = -2f,
                    )
                    Text(
                        text = "海报特刊",
                        style = MaterialTheme.typography.displaySmall.copy(fontStyle = FontStyle.Italic),
                        color = c.inkPrimary,
                    )
                }
                StickerCard(
                    onClick = onScanLocalFolder,
                    containerColor = c.accentPrimary,
                    shadowOffset = 3.dp,
                    cornerRadius = 12.dp,
                    tiltDegrees = 1.5f,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, null, tint = c.onAccentPrimary, modifier = Modifier.size(16.dp))
                        Text("扫本地目录", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, color = c.onAccentPrimary)
                    }
                }
            }

            // Search + Category Sticker Filter Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜番名 / 原名…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val filters = listOf<Pair<MediaCategory?, String>>(
                    null to "全部 (${items.size})",
                    MediaCategory.ANIME to "番剧",
                    MediaCategory.MOVIE to "电影",
                    MediaCategory.SERIES to "剧集",
                )
                filters.forEach { (cat, lbl) ->
                    val sel = selectedCategory == cat
                    StickerCard(
                        onClick = { selectedCategory = cat },
                        containerColor = if (sel) c.accentPrimary else c.cardBg,
                        shadowOffset = if (sel) 3.dp else 1.dp,
                        cornerRadius = 10.dp,
                    ) {
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Black,
                            color = if (sel) c.onAccentPrimary else c.inkPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // Grid or Empty Mascot
            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    StickerCard(
                        tiltDegrees = -1.2f,
                        showTape = true,
                        shadowColor = c.accentPrimary,
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            InteractiveNekoMascot(size = 64.dp)
                            Text("海报墙还是空的喵！", style = MaterialTheme.typography.headlineSmall, color = c.inkPrimary)
                            Text("去「媒体源」一键刮削网盘，或者点右上角扫本地目录~", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                            Button(
                                onClick = onGoSources,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.accentPrimary,
                                    contentColor = c.onAccentPrimary,
                                ),
                            ) {
                                Text("去媒体源逛逛", fontWeight = FontWeight.Black)
                            }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (isTablet) 172.dp else 140.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    itemsIndexed(filtered, key = { _, it -> it.groupKey }) { idx, media ->
                        val hasWatched = media.episodes.any { it.id in watchedIds }
                        val tilt = when (idx % 4) {
                            0 -> -1.5f
                            1 -> 1.2f
                            2 -> -0.8f
                            else -> 1.6f
                        }
                        StickerCard(
                            onClick = { selectedDetail = media },
                            tiltDegrees = tilt,
                            showTape = true,
                            tapeColor = if (idx % 2 == 0) c.accentPrimary.copy(alpha = 0.8f) else c.accentSecondary.copy(alpha = 0.8f),
                            shadowColor = if (hasWatched) c.accentPrimary else c.hardShadow,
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
                                    if (hasWatched) {
                                        StickerBadge(
                                            label = "WATCHED ✓",
                                            bgColor = c.accentSecondary,
                                            isStamp = true,
                                            tiltDegrees = -8f,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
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
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = media.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = c.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            media.year?.let { append("$it · ") }
                                            append(media.category.displayLabel())
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.inkMuted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedDetail?.let { detail ->
        val freshDetail = items.firstOrNull { it.groupKey == detail.groupKey } ?: detail
        MediaDetailZineDialog(
            media = freshDetail,
            watchedIds = watchedIds,
            onDismiss = { selectedDetail = null },
            onPlayEpisode = { ep ->
                selectedDetail = null
                onPlayEpisode(freshDetail, ep)
            },
            onRemove = {
                selectedDetail = null
                onRemoveItem(freshDetail)
            },
            onRescrape = { newTitle, isAnime ->
                onRescrapeItem(freshDetail, newTitle, isAnime)
            },
        )
    }
}

@Composable
private fun MediaDetailZineDialog(
    media: LibraryMediaItem,
    watchedIds: Set<String>,
    onDismiss: () -> Unit,
    onPlayEpisode: (LibraryEpisode) -> Unit,
    onRemove: () -> Unit,
    onRescrape: (String, Boolean) -> Unit,
) {
    val c = ZineTheme.colors
    var showRescrape by remember { mutableStateOf(false) }
    var manualTitle by remember(media.groupKey) { mutableStateOf(media.title) }
    var preferAnime by remember(media.groupKey) { mutableStateOf(media.category == MediaCategory.ANIME) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        StickerCard(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 640.dp),
            containerColor = c.cardBg,
            shadowColor = c.accentPrimary,
            shadowOffset = 6.dp,
            cornerRadius = 18.dp,
            showTape = true,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StickerBadge(label = media.category.displayLabel(), bgColor = c.accentPrimary, contentColor = c.onAccentPrimary)
                            media.year?.let { StickerBadge(label = it.toString(), bgColor = c.accentSecondary, contentColor = c.onAccentSecondary) }
                            media.rating?.takeIf { it > 0.0 }?.let {
                                StickerBadge(label = "★ %.1f".format(Locale.ROOT, it), bgColor = c.inkPrimary, contentColor = c.paperBg)
                            }
                        }
                        Text(media.title, style = MaterialTheme.typography.headlineSmall, color = c.inkPrimary)
                        if (media.overview.isNotBlank()) {
                            Text(
                                text = media.overview,
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.inkSecondary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row {
                        IconButton(onClick = { showRescrape = true }) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = "修正片名重刮", tint = c.accentPrimary)
                        }
                        IconButton(onClick = onRemove) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "移出海报墙", tint = c.accentSecondary)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = c.inkMuted)
                        }
                    }
                }

                Text("选集胶片票（${media.episodes.size}）", style = MaterialTheme.typography.labelMedium, color = c.inkSecondary)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(media.episodes, key = { it.id }) { ep ->
                        val watched = ep.id in watchedIds
                        StickerCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onPlayEpisode(ep) },
                            containerColor = c.cardElevated,
                            shadowOffset = 3.dp,
                            shadowColor = if (watched) c.accentSecondary else c.hardShadow,
                            cornerRadius = 12.dp,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(c.accentPrimary)
                                        .border(1.4.dp, c.stickerBorder, RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = c.onAccentPrimary)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    val epTitle = if (ep.episode != null) {
                                        "第 %02d 集 · %s".format(Locale.ROOT, ep.episode, ep.fileName)
                                    } else {
                                        ep.fileName
                                    }
                                    Text(
                                        text = epTitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = c.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (ep.badges.isNotEmpty()) {
                                        Spacer(Modifier.height(3.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ep.badges.take(4).forEach { b ->
                                                StickerBadge(
                                                    label = b,
                                                    bgColor = c.paperBg,
                                                    contentColor = c.inkSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (watched) {
                                    StickerBadge(
                                        label = "WATCHED ✓",
                                        bgColor = c.accentSecondary,
                                        isStamp = true,
                                        tiltDegrees = -6f,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRescrape) {
        AlertDialog(
            onDismissRequest = { showRescrape = false },
            containerColor = c.cardBg,
            title = { Text("手动修正片名并重刮", color = c.inkPrimary, fontWeight = FontWeight.Black) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = manualTitle,
                        onValueChange = { manualTitle = it },
                        label = { Text("准确剧名 / 番名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("优先走 Bangumi 动漫库", color = c.inkPrimary)
                        Switch(checked = preferAnime, onCheckedChange = { preferAnime = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = manualTitle.trim()
                        if (trimmed.isNotEmpty()) {
                            showRescrape = false
                            onRescrape(trimmed, preferAnime)
                        }
                    },
                ) {
                    Text("立刻重刮", color = c.accentPrimary, fontWeight = FontWeight.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRescrape = false }) {
                    Text("取消", color = c.inkMuted)
                }
            },
        )
    }
}

private fun MediaCategory.displayLabel(): String = when (this) {
    MediaCategory.ANIME -> "番剧"
    MediaCategory.MOVIE -> "电影"
    MediaCategory.SERIES -> "剧集"
    MediaCategory.UNKNOWN -> "视频"
}
