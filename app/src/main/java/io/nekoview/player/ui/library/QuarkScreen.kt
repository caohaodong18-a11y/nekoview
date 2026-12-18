package io.nekoview.player.ui.library

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.nekoview.player.core.cloud.CloudFileEntry
import io.nekoview.player.core.cloud.QuarkDriveProvider
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.ui.theme.NekoColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun QuarkScreen(
    isTablet: Boolean,
    provider: QuarkDriveProvider,
    isLoggedIn: Boolean,
    onCookieCaptured: (String) -> Unit,
    onLogout: () -> Unit,
    onPlayFile: (CloudFileEntry) -> Unit,
) {
    var showLoginWebView by remember { mutableStateOf(!isLoggedIn) }

    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) showLoginWebView = false
    }

    if (showLoginWebView || !isLoggedIn) {
        QuarkWebLoginView(
            onCookieCaptured = { cookie ->
                onCookieCaptured(cookie)
                showLoginWebView = false
            },
            onCancel = if (isLoggedIn) ({ showLoginWebView = false }) else null,
        )
    } else {
        QuarkBrowserView(
            isTablet = isTablet,
            provider = provider,
            onRelogin = { showLoginWebView = true },
            onLogout = onLogout,
            onPlayFile = onPlayFile,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QuarkWebLoginView(
    onCookieCaptured: (String) -> Unit,
    onCancel: (() -> Unit)?,
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusTip by remember { mutableStateOf("请在下方登录夸克账号，登录完成后点击右上角「完成授权」") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NekoColors.Obsidian),
    ) {
        Surface(
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("夸克网盘登录", style = MaterialTheme.typography.titleMedium)
                    Text(
                        statusTip,
                        style = MaterialTheme.typography.labelSmall,
                        color = NekoColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onCancel?.let { cancel ->
                        TextButton(onClick = cancel) { Text("取消") }
                    }
                    Button(
                        onClick = {
                            val cm = CookieManager.getInstance()
                            cm.flush()
                            val cookie = cm.getCookie(QuarkDriveProvider.QUARK_WEB_URL).orEmpty()
                            if (cookie.isNotBlank() && cookie.contains("=")) {
                                onCookieCaptured(cookie)
                            } else {
                                statusTip = "还没检测到登录 Cookie，请先完成登录后再点"
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NekoColors.CyanAccent,
                            contentColor = Color(0xFF06161B),
                        ),
                    ) {
                        Text("完成授权", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = QuarkDriveProvider.QUARK_USER_AGENT
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean = false

                        override fun onPageFinished(view: WebView?, url: String?) {
                            val c = CookieManager.getInstance()
                                .getCookie(QuarkDriveProvider.QUARK_WEB_URL)
                                .orEmpty()
                            if (c.contains("__puus=") || c.contains("__pus=")) {
                                statusTip = "已检测到夸克登录态！点击「完成授权」即可进入网盘"
                            }
                        }
                    }
                    loadUrl(QuarkDriveProvider.QUARK_WEB_URL)
                    webViewRef = this
                }
            },
            onRelease = {
                webViewRef?.destroy()
                webViewRef = null
            },
        )
    }
}

@Composable
private fun QuarkBrowserView(
    isTablet: Boolean,
    provider: QuarkDriveProvider,
    onRelogin: () -> Unit,
    onLogout: () -> Unit,
    onPlayFile: (CloudFileEntry) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val folderStack = remember { mutableStateListOf("0" to "全部文件") }
    var entries by remember { mutableStateOf<List<CloudFileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val currentFolder = folderStack.last()

    fun refresh(folderId: String = currentFolder.first) {
        scope.launch {
            loading = true
            errorMsg = null
            provider.listDirectory(folderId = folderId)
                .onSuccess { list -> entries = list }
                .onFailure { err -> errorMsg = err.message ?: "加载目录失败" }
            loading = false
        }
    }

    LaunchedEffect(currentFolder.first) {
        refresh(currentFolder.first)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NekoColors.Obsidian),
    ) {
        // Top bar
        Surface(
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isTablet) 24.dp else 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (folderStack.size > 1) {
                    IconButton(onClick = { folderStack.removeAt(folderStack.lastIndex) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回上一级")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentFolder.second,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "夸克网盘 · 原画直连模式",
                        style = MaterialTheme.typography.labelSmall,
                        color = NekoColors.CyanAccent.copy(alpha = 0.8f),
                    )
                }
                IconButton(onClick = { refresh() }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新")
                }
                TextButton(onClick = onRelogin) {
                    Text("重登", color = NekoColors.VioletAccent)
                }
                IconButton(onClick = onLogout) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "退出登录")
                }
            }
        }

        when {
            loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = NekoColors.CyanAccent)
                }
            }
            errorMsg != null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(errorMsg.orEmpty(), color = NekoColors.AmberWarn)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { refresh() }) { Text("重试") }
                            TextButton(onClick = onRelogin) { Text("重新登录夸克") }
                        }
                    }
                }
            }
            entries.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("这个目录还是空的喵", color = NekoColors.TextMuted)
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = if (isTablet) 28.dp else 14.dp,
                        vertical = 14.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(entries, key = { it.id }) { entry ->
                        CloudFileRow(
                            entry = entry,
                            onClick = {
                                if (entry.isDirectory) {
                                    folderStack.add(entry.id to entry.name)
                                } else if (FilenameParser.isVideoFile(entry.name)) {
                                    onPlayFile(entry)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudFileRow(
    entry: CloudFileEntry,
    onClick: () -> Unit,
) {
    val isVideo = !entry.isDirectory && FilenameParser.isVideoFile(entry.name)
    val isSubtitle = !entry.isDirectory && FilenameParser.isSubtitleFile(entry.name)
    val parsed = remember(entry.name) { if (isVideo) FilenameParser.parse(entry.name) else null }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NekoColors.SurfaceCard,
        border = BorderStroke(1.dp, NekoColors.GlassStroke),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = entry.isDirectory || isVideo, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        when {
                            entry.isDirectory -> NekoColors.VioletAccent.copy(alpha = 0.16f)
                            isVideo -> NekoColors.CyanAccent.copy(alpha = 0.16f)
                            isSubtitle -> NekoColors.EmeraldBadge.copy(alpha = 0.16f)
                            else -> Color(0x14FFFFFF)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        entry.isDirectory -> Icons.Rounded.Folder
                        isSubtitle -> Icons.Rounded.Subtitles
                        else -> Icons.Rounded.PlayArrow
                    },
                    contentDescription = null,
                    tint = when {
                        entry.isDirectory -> NekoColors.VioletAccent
                        isVideo -> NekoColors.CyanAccent
                        isSubtitle -> NekoColors.EmeraldBadge
                        else -> NekoColors.TextMuted
                    },
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = parsed?.title ?: entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (entry.isDirectory) {
                        Text("文件夹", style = MaterialTheme.typography.labelSmall)
                    } else {
                        Text(formatFileSize(entry.sizeBytes), style = MaterialTheme.typography.labelSmall)
                        parsed?.episodeLabel?.let { ep ->
                            MiniTag(text = ep, color = NekoColors.VioletAccent)
                        }
                        parsed?.badges?.take(3)?.forEach { badge ->
                            MiniTag(text = badge, color = NekoColors.CyanAccent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniTag(text: String, color: Color) {
    Surface(
        shape = CircleShape,
        color = color.copy(alpha = 0.14f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(Locale.ROOT, gb)
        mb >= 1.0 -> "%.1f MB".format(Locale.ROOT, mb)
        else -> "%.0f KB".format(Locale.ROOT, kb)
    }
}
