package io.nekoview.player.ui.library

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import io.nekoview.player.NekoviewApp
import io.nekoview.player.core.cloud.BaiduDriveProvider
import io.nekoview.player.core.cloud.CloudFileEntry
import io.nekoview.player.core.cloud.CloudProvider
import io.nekoview.player.core.cloud.QuarkDriveProvider
import io.nekoview.player.core.cloud.QuarkQrAuth
import io.nekoview.player.core.cloud.QuarkQrPollResult
import io.nekoview.player.core.cloud.QuarkQrSession
import io.nekoview.player.core.cloud.ThunderAccountAuth
import io.nekoview.player.core.cloud.ThunderDriveProvider
import io.nekoview.player.core.cloud.ThunderLoginResult
import io.nekoview.player.core.cloud.ThunderSession
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.ui.theme.NekoColors
import io.nekoview.player.ui.theme.StickerCard
import io.nekoview.player.ui.theme.ZineCanvasBackground
import io.nekoview.player.ui.theme.ZineTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SourceKind(val id: String, val label: String) {
    QUARK("quark", "夸克网盘"),
    BAIDU("baidu", "百度网盘"),
    THUNDER("thunder", "迅雷云盘"),
    WEBDAV("webdav", "WebDAV / Alist"),
}

@Composable
fun SourcesScreen(
    isTablet: Boolean,
    app: NekoviewApp,
    onPlayCloudFile: (sourceType: String, entry: CloudFileEntry) -> Unit,
    onGoSettings: () -> Unit,
    onLibraryUpdated: () -> Unit,
) {
    var activeSource by remember { mutableStateOf(SourceKind.QUARK) }
    var refreshTick by remember { mutableStateOf(0) }
    var webLoginFor by remember { mutableStateOf<SourceKind?>(null) }

    val provider: CloudProvider = remember(activeSource, refreshTick) {
        when (activeSource) {
            SourceKind.QUARK -> app.quarkProvider
            SourceKind.BAIDU -> app.baiduProvider
            SourceKind.THUNDER -> app.thunderProvider
            SourceKind.WEBDAV -> app.webDavProvider
        }
    }

    val scope = rememberCoroutineScope()
    var scrapingStatus by remember { mutableStateOf<String?>(null) }

    ZineCanvasBackground {
        val zc = ZineTheme.colors
        Column(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            // Source selector strip (scrollable for narrow phones)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                contentPadding = PaddingValues(horizontal = if (isTablet) 24.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(SourceKind.entries, key = { it.id }) { kind ->
                    val sel = activeSource == kind
                    StickerCard(
                        onClick = {
                            webLoginFor = null
                            activeSource = kind
                        },
                        containerColor = if (sel) zc.accentPrimary else zc.cardBg,
                        shadowOffset = if (sel) 3.dp else 1.dp,
                        cornerRadius = 11.dp,
                    ) {
                        Text(
                            text = kind.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Black,
                            color = if (sel) zc.onAccentPrimary else zc.inkPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

        scrapingStatus?.let { status ->
            Surface(
                color = zc.cardElevated,
                border = BorderStroke(1.6.dp, zc.accentPrimary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isTablet) 24.dp else 14.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(status, style = MaterialTheme.typography.labelMedium, color = zc.inkPrimary, fontWeight = FontWeight.Bold)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = zc.accentPrimary)
                }
            }
        }

        when {
            webLoginFor == SourceKind.QUARK || (activeSource == SourceKind.QUARK && !provider.isAuthenticated) -> {
                QuarkQrLoginPane(
                    onCookieCaptured = { cookie ->
                        app.preferences.quarkCookie = cookie
                        webLoginFor = null
                        refreshTick++
                    },
                    onCancel = if (provider.isAuthenticated) ({ webLoginFor = null }) else null,
                )
            }
            webLoginFor == SourceKind.BAIDU || (activeSource == SourceKind.BAIDU && !provider.isAuthenticated) -> {
                GenericWebLoginPane(
                    title = "百度网盘登录",
                    loginUrl = BaiduDriveProvider.BAIDU_WEB_URL,
                    userAgent = BaiduDriveProvider.WEB_USER_AGENT,
                    loginMarkerHint = { cookie -> cookie.contains("BDUSS=") },
                    onCookieCaptured = { cookie ->
                        app.preferences.baiduCookie = cookie
                        webLoginFor = null
                        refreshTick++
                    },
                    onCancel = if (provider.isAuthenticated) ({ webLoginFor = null }) else null,
                )
            }
            webLoginFor == SourceKind.THUNDER || (activeSource == SourceKind.THUNDER && !provider.isAuthenticated) -> {
                ThunderAccountLoginPane(
                    onSessionCaptured = { session ->
                        app.thunderProvider.saveSession(session)
                        webLoginFor = null
                        refreshTick++
                    },
                    onCancel = if (provider.isAuthenticated) ({ webLoginFor = null }) else null,
                )
            }
            activeSource == SourceKind.WEBDAV && !provider.isAuthenticated -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = NekoColors.SurfaceCard,
                        border = BorderStroke(1.dp, NekoColors.GlassStroke),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("尚未配置 WebDAV / Alist", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "支持 OpenList、AList、群晖 NAS、Nextcloud 等任意 WebDAV 服务。",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NekoColors.TextMuted,
                            )
                            Button(onClick = onGoSettings) { Text("去设置填写地址") }
                        }
                    }
                }
            }
            else -> {
                CloudDirectoryPane(
                    isTablet = isTablet,
                    sourceKind = activeSource,
                    provider = provider,
                    onInvalidateDirectory = { _ ->
                        app.cloudCache.invalidateDirectory(provider.providerId)
                    },
                    onRelogin = {
                        if (activeSource == SourceKind.WEBDAV) onGoSettings() else webLoginFor = activeSource
                    },
                    onLogout = {
                        provider.logout()
                        refreshTick++
                    },
                    onPlayFile = { entry -> onPlayCloudFile(activeSource.id, entry) },
                    onScrapeFolder = { folderId, folderName, entries ->
                        if (scrapingStatus != null) return@CloudDirectoryPane
                        scope.launch {
                            scrapingStatus = "正在扫描目录…"
                            val videos = when (activeSource) {
                                SourceKind.QUARK -> app.quarkProvider.scanVideosRecursively(
                                    rootFolderId = folderId,
                                    maxDepth = 2,
                                    maxFiles = 120,
                                    onProgress = { folders, found ->
                                        scrapingStatus = "已扫描 $folders 个目录，发现 $found 个视频…"
                                    },
                                ).getOrDefault(entries.filter { !it.isDirectory && FilenameParser.isVideoFile(it.name) })
                                SourceKind.THUNDER -> app.thunderProvider.scanVideosRecursively(
                                    rootFolderId = folderId,
                                    maxDepth = 2,
                                    maxFiles = 120,
                                    onProgress = { folders, found ->
                                        scrapingStatus = "已扫描 $folders 个目录，发现 $found 个视频…"
                                    },
                                ).getOrDefault(entries.filter { !it.isDirectory && FilenameParser.isVideoFile(it.name) })
                                else -> entries.filter { !it.isDirectory && FilenameParser.isVideoFile(it.name) }
                            }

                            var done = 0
                            for (video in videos) {
                                done++
                                scrapingStatus = "正在刮削 ($done/${videos.size})：${video.name}"
                                val parsed = FilenameParser.parse(video.name)
                                val meta = app.scraper.scrape(
                                    rawFileName = video.name,
                                    parentFolderName = folderName,
                                )
                                app.mediaLibrary.upsertEpisode(
                                    metadata = meta,
                                    episode = LibraryEpisode(
                                        id = "${activeSource.id}:${video.id}",
                                        fileName = video.name,
                                        sourceType = activeSource.id,
                                        fileRef = video.id,
                                        parentFolderId = video.parentId,
                                        season = parsed.season,
                                        episode = parsed.episode,
                                        badges = parsed.badges,
                                        sizeBytes = video.sizeBytes,
                                    ),
                                )
                            }
                            scrapingStatus = null
                            onLibraryUpdated()
                        }
                    },
                )
            }
        }
        }
    }
}

@Composable
private fun QuarkQrLoginPane(
    onCookieCaptured: (String) -> Unit,
    onCancel: (() -> Unit)?,
) {
    var useWebFallback by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var cookieInput by remember { mutableStateOf("") }

    if (useWebFallback) {
        GenericWebLoginPane(
            title = "夸克网页兜底登录",
            loginUrl = QuarkDriveProvider.QUARK_WEB_URL,
            // CRITICAL: Always use standard modern desktop Chrome UA (not Electron shell UA) so QR/login UI renders.
            userAgent = QuarkQrAuth.MODERN_CHROME_UA,
            loginMarkerHint = { cookie -> cookie.contains("__puus=") || cookie.contains("__pus=") },
            onCookieCaptured = onCookieCaptured,
            onCancel = { useWebFallback = false },
        )
        return
    }

    var session by remember { mutableStateOf<QuarkQrSession?>(null) }
    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var statusText by remember { mutableStateOf("正在获取夸克登录二维码…") }
    var expiredOrError by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(reloadKey) {
        expiredOrError = false
        qrBitmap = null
        session = null
        statusText = "正在获取夸克登录二维码…"

        val res = QuarkQrAuth.requestQrSession()
        res.onSuccess { qrSession ->
            session = qrSession
            qrBitmap = runCatching { QuarkQrAuth.generateQrBitmap(qrSession.qrUrl, 560) }.getOrNull()
            statusText = "请使用手机「夸克 App」扫码登录"
            while (true) {
                delay(2000L)
                when (val poll = QuarkQrAuth.pollSession(qrSession)) {
                    QuarkQrPollResult.WaitingScan -> statusText = "等待扫码中…（打开手机夸克扫一扫）"
                    QuarkQrPollResult.ScannedWaitingConfirm -> statusText = "已扫码！请在手机上点击确认登录"
                    QuarkQrPollResult.Expired -> {
                        statusText = "二维码已过期，点击刷新重新获取"
                        expiredOrError = true
                        break
                    }
                    is QuarkQrPollResult.Confirmed -> {
                        statusText = "登录成功！"
                        onCookieCaptured(poll.cookie)
                        break
                    }
                    is QuarkQrPollResult.Failed -> {
                        statusText = poll.message
                        expiredOrError = true
                        break
                    }
                }
            }
        }.onFailure { err ->
            statusText = err.message ?: "获取二维码失败，可重试或改用网页登录"
            expiredOrError = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("夸克网盘扫码登录", style = MaterialTheme.typography.headlineSmall)
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (expiredOrError) NekoColors.AmberWarn else NekoColors.CyanAccent,
                )

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.White,
                    modifier = Modifier.size(220.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val bmp = qrBitmap
                        when {
                            bmp != null && !expiredOrError -> Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "夸克登录二维码",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp),
                            )
                            expiredOrError -> TextButton(onClick = { reloadKey++ }) {
                                Text("点击刷新二维码", color = Color(0xFF0A1424), fontWeight = FontWeight.Bold)
                            }
                            else -> CircularProgressIndicator(color = Color(0xFF1C2942))
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { reloadKey++ },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NekoColors.CyanAccent,
                            contentColor = Color(0xFF06161B),
                        ),
                    ) { Text("刷新二维码", fontWeight = FontWeight.SemiBold) }
                    onCancel?.let { TextButton(onClick = it) { Text("取消") } }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TextButton(onClick = { useWebFallback = true }) {
                        Text("改用网页登录", color = NekoColors.VioletAccent)
                    }
                    TextButton(onClick = { showPasteDialog = true }) {
                        Text("粘贴 Cookie 导入", color = NekoColors.TextSecondary)
                    }
                }
            }
        }
    }

    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = NekoColors.SurfaceElevated,
            title = { Text("手动导入夸克 Cookie") },
            text = {
                OutlinedTextField(
                    value = cookieInput,
                    onValueChange = { cookieInput = it },
                    placeholder = { Text("粘贴 pan.quark.cn 的完整 Cookie…") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = cookieInput.trim()
                    if (trimmed.contains("=")) {
                        showPasteDialog = false
                        onCookieCaptured(trimmed)
                    }
                }) { Text("导入并登录") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("取消") }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GenericWebLoginPane(
    title: String,
    loginUrl: String,
    userAgent: String,
    loginMarkerHint: (String) -> Boolean,
    onCookieCaptured: (String) -> Unit,
    onCancel: (() -> Unit)?,
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var tip by remember { mutableStateOf("请完成登录后点击右上角「完成授权」") }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = NekoColors.SurfaceCard,
            border = BorderStroke(1.dp, NekoColors.GlassStroke),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(tip, style = MaterialTheme.typography.labelSmall, color = NekoColors.TextMuted, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    onCancel?.let { TextButton(onClick = it) { Text("取消") } }
                    Button(
                        onClick = {
                            val cm = CookieManager.getInstance()
                            cm.flush()
                            val cookie = cm.getCookie(loginUrl).orEmpty()
                            if (cookie.isNotBlank() && cookie.contains("=")) {
                                onCookieCaptured(cookie)
                            } else {
                                tip = "还没检测到 Cookie，请确认已完成登录"
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NekoColors.CyanAccent,
                            contentColor = Color(0xFF06161B),
                        ),
                    ) { Text("完成授权", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.setSupportMultipleWindows(false)
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    settings.userAgentString = userAgent
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                        override fun onPageFinished(view: WebView?, url: String?) {
                            val c = CookieManager.getInstance().getCookie(loginUrl).orEmpty()
                            if (loginMarkerHint(c)) {
                                tip = "已检测到登录凭证！点击右上角「完成授权」即可"
                            }
                        }
                    }
                    loadUrl(loginUrl)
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
private fun ThunderAccountLoginPane(
    onSessionCaptured: (ThunderSession) -> Unit,
    onCancel: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    val zc = ZineTheme.colors

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var pendingCreditKey by remember { mutableStateOf("") }
    var activeVerify by remember { mutableStateOf<ThunderLoginResult.NeedVerify?>(null) }
    var verifyAttempts by remember { mutableStateOf(0) }

    var showImportDialog by remember { mutableStateOf(false) }
    var importInput by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    fun submitLogin(overrideCreditKey: String? = null) {
        if (loading) return
        val user = username.trim()
        if (user.isEmpty() || password.isEmpty()) {
            isError = true
            statusText = "请先填写迅雷账号和密码"
            return
        }
        val keyToUse = overrideCreditKey ?: pendingCreditKey
        scope.launch {
            loading = true
            isError = false
            statusText = "正在直连迅雷认证中心…"
            when (val res = ThunderAccountAuth.login(username = user, password = password, creditKey = keyToUse)) {
                is ThunderLoginResult.Success -> {
                    pendingCreditKey = ""
                    activeVerify = null
                    verifyAttempts = 0
                    statusText = "登录成功！"
                    onSessionCaptured(res.session)
                }
                is ThunderLoginResult.NeedVerify -> {
                    pendingCreditKey = res.creditKey
                    if (overrideCreditKey != null && verifyAttempts >= 2) {
                        // Guard against infinite auto-reopen loops if Xunlei still challenges.
                        activeVerify = null
                        isError = true
                        val changed = overrideCreditKey != res.creditKey
                        statusText = "已连续验证 ${verifyAttempts} 次仍被风控拦截（key变更=$changed）。可手动点登录再试，或粘贴凭证导入。"
                    } else {
                        activeVerify = res
                        isError = false
                        statusText = res.message
                    }
                }
                is ThunderLoginResult.Failed -> {
                    isError = true
                    statusText = res.message
                }
            }
            loading = false
        }
    }

    activeVerify?.let { verifyReq ->
        ThunderReviewBridgePane(
            verify = verifyReq,
            onVerified = { freshCreditKey ->
                activeVerify = null
                verifyAttempts++
                pendingCreditKey = freshCreditKey
                submitLogin(overrideCreditKey = freshCreditKey)
            },
            onCancel = {
                activeVerify = null
                isError = true
                statusText = "已取消安全验证，需要完成一次短信验证才能登录"
            },
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        StickerCard(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            containerColor = zc.cardBg,
            borderColor = zc.stickerBorder,
            shadowColor = zc.hardShadow,
            shadowOffset = 4.dp,
            cornerRadius = 22.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "迅雷云盘直连登录",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Black,
                        color = zc.inkPrimary,
                    )
                    Text(
                        text = "使用 OpenList 同款官方客户端直连协议，不走网页、不弹下载",
                        style = MaterialTheme.typography.labelSmall,
                        color = zc.inkMuted,
                    )
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it; isError = false },
                    label = { Text("手机号 / 邮箱 / 迅雷账号") },
                    singleLine = true,
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; isError = false },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !loading,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                statusText?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isError) zc.accentSecondary.copy(alpha = 0.14f) else zc.accentCyan.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, if (isError) zc.accentSecondary else zc.accentCyan),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelMedium,
                                color = zc.inkPrimary,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { submitLogin() },
                        enabled = !loading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = zc.accentPrimary,
                            contentColor = zc.onAccentPrimary,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = zc.onAccentPrimary,
                            )
                        } else {
                            Text(
                                if (pendingCreditKey.isNotBlank()) "已完成验证，重试登录" else "登录迅雷云盘",
                                fontWeight = FontWeight.Black,
                            )
                        }
                    }
                    onCancel?.let { TextButton(onClick = it) { Text("取消", color = zc.inkSecondary) } }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(onClick = { showImportDialog = true; importError = null }) {
                        Text("已有凭证？粘贴 Refresh Token / JSON 导入", color = zc.inkSecondary)
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = NekoColors.SurfaceElevated,
            title = { Text("手动导入迅雷凭证") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "支持粘贴 OpenList refresh_token、credentials_* JSON 或完整会话 JSON。",
                        style = MaterialTheme.typography.labelSmall,
                        color = NekoColors.TextMuted,
                    )
                    OutlinedTextField(
                        value = importInput,
                        onValueChange = { importInput = it; importError = null },
                        placeholder = { Text("{\"access_token\":\"...\",\"refresh_token\":\"...\"}") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    importError?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = NekoColors.AmberWarn)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    ThunderDriveProvider.parseLoginPayload(importInput)
                        .onSuccess { session ->
                            showImportDialog = false
                            onSessionCaptured(session)
                        }
                        .onFailure { err ->
                            importError = err.message ?: "凭证格式不正确"
                        }
                }) { Text("导入并登录") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text("取消") }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
private fun ThunderReviewBridgePane(
    verify: ThunderLoginResult.NeedVerify,
    onVerified: (freshCreditKey: String) -> Unit,
    onCancel: () -> Unit,
) {
    val zc = ZineTheme.colors
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var tip by remember { mutableStateOf("正在加载迅雷官方短信验证组件…") }
    var finished by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = zc.cardBg,
            border = BorderStroke(1.dp, zc.stickerBorder.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("迅雷安全验证", style = MaterialTheme.typography.titleMedium, color = zc.inkPrimary, fontWeight = FontWeight.Black)
                    Text(tip, style = MaterialTheme.typography.labelSmall, color = zc.accentSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = onCancel) {
                    Text("取消", color = zc.inkSecondary)
                }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.WHITE)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    settings.userAgentString = ThunderAccountAuth.ANDROID_USER_AGENT
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    val payloadJson = ThunderAccountAuth.buildReviewBridgePayloadJson(
                        creditKey = verify.creditKey,
                        rawReviewUrl = verify.rawReviewUrl,
                        deviceSign = verify.deviceSign,
                    )
                    val safeCbRegex = Regex("^[a-zA-Z0-9_]+$")

                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun sendMessage(name: String?, data: String?, cb: String?) {
                                post {
                                    when (name) {
                                        "nativeGetUserDeviceInfo" -> {
                                            val callbackName = cb?.takeIf { safeCbRegex.matches(it) } ?: "reviewCb"
                                            tip = "请输入短信验证码完成验证，成功后将自动登录"
                                            // vertifyPhone.js reads creditkey from localStorage when available
                                            // (android.html only sets cookies), so seed both before invoking reviewCb.
                                            val js = """
                                                try {
                                                  var __p = $payloadJson;
                                                  if (window.localStorage) {
                                                    if (__p.creditkey) localStorage.setItem('creditkey', __p.creditkey);
                                                    if (__p.deviceid) localStorage.setItem('deviceid', __p.deviceid);
                                                  }
                                                  if (window.$callbackName) window.$callbackName(__p);
                                                } catch (e) { console.error(e); }
                                            """.trimIndent()
                                            evaluateJavascript(js, null)
                                        }
                                        "nativeRecvOperationResult" -> {
                                            if (finished) return@post
                                            val freshKey = data?.let { ThunderAccountAuth.parseReviewOperationResultCreditKey(it) }
                                            if (!freshKey.isNullOrBlank()) {
                                                finished = true
                                                tip = "验证通过！正在自动登录…"
                                                onVerified(freshKey)
                                            } else {
                                                onCancel()
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        "XLJSWebViewBridge",
                    )

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false
                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: android.webkit.WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                tip = "验证页加载失败 (${error?.description ?: "网络异常"})"
                            }
                        }
                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?,
                        ): Boolean {
                            tip = "验证组件渲染异常，请取消后重试"
                            return true
                        }
                    }

                    loadUrl(ThunderAccountAuth.REVIEW_CONTAINER_URL)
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
private fun CloudDirectoryPane(
    isTablet: Boolean,
    sourceKind: SourceKind,
    provider: CloudProvider,
    onInvalidateDirectory: (folderId: String) -> Unit,
    onRelogin: () -> Unit,
    onLogout: () -> Unit,
    onPlayFile: (CloudFileEntry) -> Unit,
    onScrapeFolder: (folderId: String, folderName: String, entries: List<CloudFileEntry>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val folderStack = remember(sourceKind) { mutableStateListOf("0" to "全部文件") }
    var entries by remember(sourceKind) { mutableStateOf<List<CloudFileEntry>>(emptyList()) }
    var loading by remember(sourceKind) { mutableStateOf(false) }
    var errorMsg by remember(sourceKind) { mutableStateOf<String?>(null) }

    val currentFolder = folderStack.last()

    fun refresh(folderId: String = currentFolder.first, forceNetwork: Boolean = false) {
        scope.launch {
            if (forceNetwork) {
                onInvalidateDirectory(folderId)
            }
            loading = true
            errorMsg = null
            provider.listDirectory(folderId = folderId)
                .onSuccess { entries = it }
                .onFailure { errorMsg = it.message ?: "加载目录失败" }
            loading = false
        }
    }

    androidx.compose.runtime.LaunchedEffect(sourceKind, currentFolder.first) {
        refresh(currentFolder.first)
    }

    val zc = ZineTheme.colors
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = zc.cardBg,
            border = BorderStroke(1.6.dp, zc.stickerBorder.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isTablet) 24.dp else 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (folderStack.size > 1) {
                    IconButton(onClick = { folderStack.removeAt(folderStack.lastIndex) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = zc.inkPrimary)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(currentFolder.second, style = MaterialTheme.typography.titleMedium, color = zc.inkPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${sourceKind.label} · 原画直连", style = MaterialTheme.typography.labelSmall, color = zc.accentSecondary)
                }
                StickerCard(
                    onClick = { onScrapeFolder(currentFolder.first, currentFolder.second, entries) },
                    containerColor = zc.accentPrimary,
                    shadowOffset = 2.dp,
                    cornerRadius = 10.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp), tint = zc.onAccentPrimary)
                        Text("刮削", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = zc.onAccentPrimary)
                    }
                }
                IconButton(onClick = { refresh(forceNetwork = true) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = zc.inkPrimary)
                }
                TextButton(onClick = onRelogin) {
                    Text(if (sourceKind == SourceKind.WEBDAV) "配置" else "重登", color = zc.inkPrimary, fontWeight = FontWeight.Bold)
                }
                if (sourceKind != SourceKind.WEBDAV) {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "退出", tint = zc.inkSecondary)
                    }
                }
            }
        }

        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = zc.accentPrimary)
            }
            errorMsg != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(errorMsg.orEmpty(), color = zc.accentSecondary, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { refresh(forceNetwork = true) }) { Text("重试") }
                        TextButton(onClick = onRelogin) { Text("重新登录 / 配置", color = zc.inkPrimary) }
                    }
                }
            }
            entries.isEmpty() -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个目录还是空的喵", color = zc.inkMuted)
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = if (isTablet) 28.dp else 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    SourceFileRow(
                        entry = entry,
                        onClick = {
                            if (entry.isDirectory) folderStack.add(entry.id to entry.name)
                            else if (FilenameParser.isVideoFile(entry.name)) onPlayFile(entry)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceFileRow(entry: CloudFileEntry, onClick: () -> Unit) {
    val zc = ZineTheme.colors
    val isVideo = !entry.isDirectory && FilenameParser.isVideoFile(entry.name)
    val isSub = !entry.isDirectory && FilenameParser.isSubtitleFile(entry.name)
    val parsed = remember(entry.name) { if (isVideo) FilenameParser.parse(entry.name) else null }

    val iconBg = when {
        entry.isDirectory -> zc.accentPrimary
        isVideo -> zc.accentSecondary
        isSub -> zc.accentCyan
        else -> zc.cardElevated
    }
    val iconTint = when {
        entry.isDirectory -> zc.onAccentPrimary
        isVideo -> zc.onAccentSecondary
        isSub -> Color(0xFF0D0E12)
        else -> zc.inkMuted
    }

    StickerCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = if (entry.isDirectory || isVideo) onClick else null,
        containerColor = zc.cardBg,
        borderColor = zc.stickerBorder,
        shadowColor = if (entry.isDirectory) zc.accentPrimary else zc.hardShadow,
        shadowOffset = 3.dp,
        cornerRadius = 14.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(width = if (isVideo && !entry.thumbnailUrl.isNullOrBlank()) 68.dp else 44.dp, height = 44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                if (isVideo && !entry.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = entry.thumbnailUrl,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .size(22.dp)
                            .background(Color(0x99090A0F), CircleShape)
                            .padding(3.dp),
                    )
                } else {
                    Icon(
                        imageVector = when {
                            entry.isDirectory -> Icons.Rounded.Folder
                            isSub -> Icons.Rounded.Subtitles
                            else -> Icons.Rounded.PlayArrow
                        },
                        contentDescription = null,
                        tint = iconTint,
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = parsed?.title ?: entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = zc.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isDirectory) {
                        Text("文件夹", style = MaterialTheme.typography.labelSmall, color = zc.inkSecondary)
                    } else {
                        Text(formatBytes(entry.sizeBytes), style = MaterialTheme.typography.labelSmall, color = zc.inkMuted)
                        parsed?.episodeLabel?.let { tag -> BadgePill(tag, zc.accentSecondary) }
                        parsed?.badges?.take(3)?.forEach { b -> BadgePill(b, zc.accentPrimary) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgePill(text: String, color: Color) {
    val zc = ZineTheme.colors
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = if (zc.isDark) 0.22f else 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.65f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = zc.inkPrimary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "--"
    val mb = bytes / (1024.0 * 1024.0)
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(Locale.ROOT, gb)
        mb >= 1.0 -> "%.1f MB".format(Locale.ROOT, mb)
        else -> "%.0f KB".format(Locale.ROOT, bytes / 1024.0)
    }
}
