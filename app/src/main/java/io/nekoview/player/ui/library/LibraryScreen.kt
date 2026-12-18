package io.nekoview.player.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.core.scraper.LibraryMediaItem
import io.nekoview.player.core.scraper.MediaCategory
import io.nekoview.player.ui.theme.NekoColors
import java.util.Locale

@Composable
fun LibraryScreen(
    isTablet: Boolean,
    items: List<LibraryMediaItem>,
    onPlayEpisode: (LibraryMediaItem, LibraryEpisode) -> Unit,
    onRemoveItem: (LibraryMediaItem) -> Unit,
    onRescrapeItem: (LibraryMediaItem, String, Boolean) -> Unit,
    onGoSources: () -> Unit,
    onScanLocalFolder: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<MediaCategory?>(null) }
    var selectedDetail by remember { mutableStateOf<LibraryMediaItem?>(null) }

    val filtered = remember(items, query, selectedCategory) {
        val q = query.trim().lowercase()
        items.filter { item ->
            (selectedCategory == null || item.category == selectedCategory) &&
                (q.isEmpty() || item.title.lowercase().contains(q) || item.originalTitle.lowercase().contains(q))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF14182B), NekoColors.Obsidian, NekoColors.Obsidian),
                ),
            )
            .padding(horizontal = if (isTablet) 28.dp else 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("海报墙", style = MaterialTheme.typography.displaySmall)
                Text(
                    text = "${items.size} 部作品 · Bangumi / TMDB 双源刮削",
                    style = MaterialTheme.typography.labelSmall,
                    color = NekoColors.TextMuted,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onScanLocalFolder) {
                    Text("扫描本地目录", color = NekoColors.CyanAccent)
                }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索片名 / 原名…") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        LazyRow(
            modifier = Modifier.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val cats = listOf(
                null to "全部",
                MediaCategory.ANIME to "动漫",
                MediaCategory.MOVIE to "电影",
                MediaCategory.SERIES to "剧集",
            )
            items(cats) { (cat, label) ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NekoColors.CyanAccent.copy(alpha = 0.2f),
                        selectedLabelColor = NekoColors.CyanAccent,
                    ),
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = NekoColors.SurfaceCard,
                    border = BorderStroke(1.dp, NekoColors.GlassStroke),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 30.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = NekoColors.VioletAccent,
                            modifier = Modifier.size(38.dp),
                        )
                        Text(
                            if (items.isEmpty()) "海报墙还是空的喵" else "没搜到匹配的作品",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "去「媒体源」打开夸克/百度/WebDAV 点一下「刮削此目录」，或者直接扫描本地文件夹～",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NekoColors.TextMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = onGoSources,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NekoColors.CyanAccent,
                                    contentColor = Color(0xFF06161B),
                                ),
                            ) {
                                Text("去媒体源刮削", fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(onClick = onScanLocalFolder) {
                                Text("扫描本地", color = NekoColors.VioletAccent)
                            }
                        }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isTablet) 168.dp else 132.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filtered, key = { it.groupKey }) { media ->
                    PosterCard(
                        item = media,
                        onClick = { selectedDetail = media },
                    )
                }
            }
        }
    }

    selectedDetail?.let { media ->
        MediaDetailDialog(
            item = media,
            onDismiss = { selectedDetail = null },
            onPlayEpisode = { ep ->
                selectedDetail = null
                onPlayEpisode(media, ep)
            },
            onRemove = {
                selectedDetail = null
                onRemoveItem(media)
            },
            onRescrape = { newTitle, isAnime ->
                selectedDetail = null
                onRescrapeItem(media, newTitle, isAnime)
            },
        )
    }
}

@Composable
private fun PosterCard(
    item: LibraryMediaItem,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (!item.posterUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = item.posterUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF1F2B4D), Color(0xFF281A3D)),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = NekoColors.CyanAccent.copy(alpha = 0.65f),
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }

                // Bottom gradient for crisp badge legibility
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC07080D))),
                        ),
                )

                // Rating pill
                item.rating?.let { score ->
                    Surface(
                        shape = CircleShape,
                        color = Color(0xB8090A0F),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = null,
                                tint = NekoColors.AmberWarn,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = "%.1f".format(Locale.ROOT, score),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                            )
                        }
                    }
                }

                // Episode count or top badge
                val bottomLabel = when {
                    item.episodes.size > 1 -> "${item.episodes.size} 集"
                    else -> item.episodes.firstOrNull()?.badges?.firstOrNull().orEmpty()
                }
                if (bottomLabel.isNotEmpty()) {
                    Surface(
                        shape = CircleShape,
                        color = NekoColors.CyanAccent.copy(alpha = 0.85f),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = bottomLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF06161B),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = buildList {
                item.year?.let { add(it.toString()) }
                add(item.sourceLabel)
            }.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = NekoColors.TextMuted,
            maxLines = 1,
        )
    }
}

@Composable
private fun MediaDetailDialog(
    item: LibraryMediaItem,
    onDismiss: () -> Unit,
    onPlayEpisode: (LibraryEpisode) -> Unit,
    onRemove: () -> Unit,
    onRescrape: (String, Boolean) -> Unit,
) {
    var showFixDialog by remember { mutableStateOf(false) }
    var fixTitle by remember { mutableStateOf(item.title) }
    var fixIsAnime by remember { mutableStateOf(item.category == MediaCategory.ANIME || item.sourceLabel == "Bangumi") }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = NekoColors.SurfaceElevated,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Backdrop banner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(Color(0xFF15192B)),
                ) {
                    val heroImg = item.backdropUrl ?: item.posterUrl
                    if (!heroImg.isNullOrBlank()) {
                        AsyncImage(
                            model = heroImg,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x33090A0F), Color(0xEE1A1E2E)),
                                ),
                            ),
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp)
                            .background(Color(0x66000000), CircleShape),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(item.title, style = MaterialTheme.typography.headlineSmall)
                        if (item.originalTitle.isNotBlank() && item.originalTitle != item.title) {
                            Text(
                                item.originalTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = NekoColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (item.overview.isNotBlank()) {
                        Text(
                            text = item.overview,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        item.episodes.firstOrNull()?.let { firstEp ->
                            Button(
                                onClick = { onPlayEpisode(firstEp) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NekoColors.CyanAccent,
                                    contentColor = Color(0xFF06161B),
                                ),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Text(
                                    if (item.episodes.size > 1) "播放第 1 项" else "立即播放",
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { showFixDialog = true }) {
                                Icon(
                                    Icons.Rounded.Edit,
                                    contentDescription = "修正片名重刮",
                                    tint = NekoColors.VioletAccent,
                                )
                            }
                            IconButton(onClick = onRemove) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "从海报墙移除",
                                    tint = NekoColors.RoseAccent,
                                )
                            }
                        }
                    }

                    if (item.episodes.size > 1) {
                        Text("选集（${item.episodes.size}）", style = MaterialTheme.typography.titleMedium)
                        LazyColumn(
                            modifier = Modifier.height(210.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(item.episodes, key = { it.id }) { ep ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = NekoColors.SurfaceCard,
                                    border = BorderStroke(1.dp, NekoColors.GlassStroke),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onPlayEpisode(ep) },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            val label = when {
                                                ep.season != null && ep.episode != null ->
                                                    "S%02dE%02d".format(Locale.ROOT, ep.season, ep.episode)
                                                ep.episode != null ->
                                                    "第 %02d 话".format(Locale.ROOT, ep.episode)
                                                else -> ep.fileName
                                            }
                                            Text(label, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                ep.fileName,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Icon(
                                            Icons.Rounded.PlayArrow,
                                            contentDescription = "播放",
                                            tint = NekoColors.CyanAccent,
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

    if (showFixDialog) {
        AlertDialog(
            onDismissRequest = { showFixDialog = false },
            containerColor = NekoColors.SurfaceElevated,
            title = { Text("修正片名并重新刮削", color = NekoColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = fixTitle,
                        onValueChange = { fixTitle = it },
                        label = { Text("正确片名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = fixIsAnime,
                            onClick = { fixIsAnime = true },
                            label = { Text("动漫 (Bangumi)") },
                        )
                        FilterChip(
                            selected = !fixIsAnime,
                            onClick = { fixIsAnime = false },
                            label = { Text("电影/剧集 (TMDB)") },
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = fixTitle.trim()
                    if (trimmed.isNotEmpty()) {
                        showFixDialog = false
                        onRescrape(trimmed, fixIsAnime)
                    }
                }) { Text("立即重刮") }
            },
            dismissButton = {
                TextButton(onClick = { showFixDialog = false }) { Text("取消") }
            },
        )
    }
}
