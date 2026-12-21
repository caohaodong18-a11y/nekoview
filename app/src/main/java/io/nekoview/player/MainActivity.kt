package io.nekoview.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.scraper.LibraryEpisode
import io.nekoview.player.core.store.ThemeMode
import io.nekoview.player.ui.home.HomeScreen
import io.nekoview.player.ui.library.LibraryScreen
import io.nekoview.player.ui.library.SettingsScreen
import io.nekoview.player.ui.library.SourcesScreen
import io.nekoview.player.ui.player.PlayerActivity
import io.nekoview.player.ui.theme.NekoviewBrandMark
import io.nekoview.player.ui.theme.NekoviewTheme
import io.nekoview.player.ui.theme.ZineTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private enum class TopTab(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.Home),
    LIBRARY("海报墙", Icons.Rounded.AutoAwesomeMosaic),
    SOURCES("媒体源", Icons.Rounded.CloudQueue),
    SETTINGS("设置", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {

    private val app: NekoviewApp
        get() = application as NekoviewApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (handleIncomingVideoIntent(intent)) {
            finish()
            return
        }

        setContent {
            var themeTick by remember { mutableIntStateOf(0) }
            val themeMode = remember(themeTick) { app.preferences.themeMode }
            val accentPreset = remember(themeTick) { app.preferences.accentPreset }
            val customPrimary = remember(themeTick) { app.preferences.customPrimaryArgb }
            val customSecondary = remember(themeTick) { app.preferences.customSecondaryArgb }

            NekoviewTheme(
                themeMode = themeMode,
                accentPreset = accentPreset,
                customPrimaryArgb = customPrimary,
                customSecondaryArgb = customSecondary,
            ) {
                NekoviewMainShell(
                    app = app,
                    onThemeChanged = { themeTick++ },
                    onToggleDayNight = {
                        val next = if (app.preferences.themeMode == ThemeMode.LIGHT) ThemeMode.DARK else ThemeMode.LIGHT
                        app.preferences.themeMode = next
                        themeTick++
                    },
                    onLaunchLocal = { uri, fallbackTitle ->
                        val title = fallbackTitle ?: runCatching {
                            DocumentFile.fromSingleUri(this, uri)?.name
                        }.getOrNull() ?: uri.lastPathSegment ?: "本地视频"
                        startActivity(PlayerActivity.createLocalIntent(this, uri.toString(), title))
                    },
                    onLaunchUrl = { url ->
                        val title = url.substringBefore('?').substringAfterLast('/').ifBlank { "网络流媒体" }
                        startActivity(PlayerActivity.createUrlIntent(this, url, title))
                    },
                    onLaunchCloud = { sourceType, fileRef, title, parentFolderId ->
                        // Overlap direct-link resolution & head/tail byte priming with Activity/mpv launch.
                        app.prewarmCloudPlayback(sourceType, fileRef)
                        startActivity(
                            PlayerActivity.createCloudIntent(
                                context = this,
                                sourceType = sourceType,
                                fileRef = fileRef,
                                title = title,
                                parentFolderId = parentFolderId,
                            ),
                        )
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingVideoIntent(intent)
    }

    private fun handleIncomingVideoIntent(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW) return false
        val uri: Uri = intent.data ?: return false
        val title = runCatching {
            DocumentFile.fromSingleUri(this, uri)?.name
        }.getOrNull() ?: uri.lastPathSegment ?: "视频"
        val scheme = uri.scheme?.lowercase().orEmpty()
        val playerIntent = if (scheme == "http" || scheme == "https") {
            PlayerActivity.createUrlIntent(this, uri.toString(), title)
        } else {
            PlayerActivity.createLocalIntent(this, uri.toString(), title)
        }
        startActivity(playerIntent)
        return true
    }
}

@Composable
private fun NekoviewMainShell(
    app: NekoviewApp,
    onThemeChanged: () -> Unit,
    onToggleDayNight: () -> Unit,
    onLaunchLocal: (Uri, String?) -> Unit,
    onLaunchUrl: (String) -> Unit,
    onLaunchCloud: (sourceType: String, fileRef: String, title: String, parentFolderId: String?) -> Unit,
) {
    val c = ZineTheme.colors
    val scope = rememberCoroutineScope()
    var currentTab by remember { mutableStateOf(TopTab.HOME) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var history by remember(refreshTick) { mutableStateOf(app.preferences.getWatchHistory()) }
    var libraryItems by remember(refreshTick) { mutableStateOf(app.mediaLibrary.getAll()) }
    var quarkLoggedIn by remember(refreshTick) { mutableStateOf(app.quarkProvider.isAuthenticated) }
    var activeAnime4K by remember(refreshTick) { mutableStateOf(app.preferences.defaultAnime4K) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onLaunchLocal(uri, null)
        }
    }

    val folderScanner = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Toast.makeText(app, "开始扫描本地目录并刮削海报…", Toast.LENGTH_SHORT).show()
            scope.launch {
                val found = withContext(Dispatchers.IO) {
                    val rootDoc = DocumentFile.fromTreeUri(app, treeUri) ?: return@withContext emptyList()
                    val list = mutableListOf<Triple<String, String, String?>>()
                    fun walk(doc: DocumentFile, depth: Int) {
                        if (depth > 3 || list.size >= 150) return
                        val folderName = doc.name
                        doc.listFiles().forEach { child ->
                            if (child.isDirectory) {
                                walk(child, depth + 1)
                            } else {
                                val name = child.name ?: return@forEach
                                if (FilenameParser.isVideoFile(name)) {
                                    list.add(Triple(name, child.uri.toString(), folderName))
                                }
                            }
                        }
                    }
                    walk(rootDoc, 0)
                    list
                }
                val gate = Semaphore(4)
                coroutineScope {
                    found.map { (name, uriStr, folderName) ->
                        async(Dispatchers.IO) {
                            gate.withPermit {
                                val parsed = FilenameParser.parse(name)
                                val meta = app.scraper.scrape(name, parentFolderName = folderName)
                                app.mediaLibrary.upsertEpisode(
                                    metadata = meta,
                                    episode = LibraryEpisode(
                                        id = "local:$uriStr",
                                        fileName = name,
                                        sourceType = "local",
                                        fileRef = uriStr,
                                        season = parsed.season,
                                        episode = parsed.episode,
                                        badges = parsed.badges,
                                    ),
                                )
                            }
                        }
                    }.awaitAll()
                }
                refreshTick++
                Toast.makeText(app, "已刮削导入 ${found.size} 个本地视频喵！", Toast.LENGTH_SHORT).show()
                currentTab = TopTab.LIBRARY
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshTick++
    }

    LaunchedEffect(currentTab, refreshTick) {
        history = app.preferences.getWatchHistory()
        libraryItems = app.mediaLibrary.getAll()
        quarkLoggedIn = app.quarkProvider.isAuthenticated
        activeAnime4K = app.preferences.defaultAnime4K
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(c.paperBg)
            .safeDrawingPadding(),
    ) {
        val isTablet = maxWidth >= 700.dp

        val renderContent: @Composable () -> Unit = {
            when (currentTab) {
                TopTab.HOME -> HomeScreen(
                    isTablet = isTablet,
                    history = history,
                    libraryItems = libraryItems,
                    quarkLoggedIn = quarkLoggedIn,
                    activeAnime4K = activeAnime4K,
                    onToggleDayNight = onToggleDayNight,
                    onPickLocalVideo = { videoPicker.launch(arrayOf("video/*")) },
                    onOpenUrl = onLaunchUrl,
                    onOpenQuark = { currentTab = TopTab.SOURCES },
                    onOpenLibrary = { currentTab = TopTab.LIBRARY },
                    onResumeItem = { item ->
                        when (item.sourceType) {
                            "quark", "baidu", "thunder", "webdav" -> {
                                val ref = item.fileRef ?: return@HomeScreen
                                onLaunchCloud(item.sourceType, ref, item.title, item.parentFolderId)
                            }
                            "url" -> onLaunchUrl(item.uri)
                            else -> onLaunchLocal(Uri.parse(item.uri), item.title)
                        }
                    },
                    onSurprisePlay = { ep ->
                        if (ep.sourceType == "local") {
                            onLaunchLocal(Uri.parse(ep.fileRef), ep.fileName)
                        } else {
                            onLaunchCloud(ep.sourceType, ep.fileRef, ep.fileName, ep.parentFolderId)
                        }
                    },
                )
                TopTab.LIBRARY -> LibraryScreen(
                    isTablet = isTablet,
                    items = libraryItems,
                    watchedIds = history.map { it.id }.toSet(),
                    onPlayEpisode = { _, ep ->
                        if (ep.sourceType == "local") {
                            onLaunchLocal(Uri.parse(ep.fileRef), ep.fileName)
                        } else {
                            onLaunchCloud(ep.sourceType, ep.fileRef, ep.fileName, ep.parentFolderId)
                        }
                    },
                    onRemoveItem = { media ->
                        app.mediaLibrary.removeItem(media.groupKey)
                        refreshTick++
                    },
                    onRescrapeItem = { media, newTitle, isAnime ->
                        scope.launch {
                            app.scraper.scrapeByManualTitle(newTitle, preferAnime = isAnime)
                                .onSuccess { meta ->
                                    app.mediaLibrary.replaceMetadata(media.groupKey, meta)
                                    refreshTick++
                                    Toast.makeText(app, "已修正为「${meta.title}」", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { err ->
                                    Toast.makeText(app, err.message ?: "重刮失败", Toast.LENGTH_SHORT).show()
                                }
                        }
                    },
                    onGoSources = { currentTab = TopTab.SOURCES },
                    onScanLocalFolder = { folderScanner.launch(null) },
                )
                TopTab.SOURCES -> SourcesScreen(
                    isTablet = isTablet,
                    app = app,
                    onPlayCloudFile = { sourceType, entry ->
                        onLaunchCloud(sourceType, entry.id, entry.name, entry.parentId)
                    },
                    onGoSettings = { currentTab = TopTab.SETTINGS },
                    onLibraryUpdated = {
                        refreshTick++
                        Toast.makeText(app, "刮削完成，已更新海报墙！", Toast.LENGTH_SHORT).show()
                        currentTab = TopTab.LIBRARY
                    },
                )
                TopTab.SETTINGS -> SettingsScreen(
                    isTablet = isTablet,
                    preferences = app.preferences,
                    onThemeChanged = onThemeChanged,
                    onHistoryCleared = { refreshTick++ },
                    onLibraryCleared = {
                        app.mediaLibrary.clear()
                        app.scraper.clearCache()
                        refreshTick++
                        Toast.makeText(app, "已清空海报墙索引", Toast.LENGTH_SHORT).show()
                    },
                    onPresetChanged = { refreshTick++ },
                    onThunderStreamModeChanged = {
                        app.cloudCache.clearProvider("thunder")
                        app.clearPrewarmedProvider("thunder")
                    },
                )
            }
        }

        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = c.navBg,
                    contentColor = c.inkPrimary,
                    header = {
                        Box(modifier = Modifier.padding(top = 18.dp, bottom = 10.dp)) {
                            NekoviewBrandMark(size = 40.dp)
                        }
                    },
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    TopTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label, fontWeight = FontWeight.Bold) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = c.onAccentPrimary,
                                selectedTextColor = c.inkPrimary,
                                indicatorColor = c.accentPrimary,
                                unselectedIconColor = c.inkMuted,
                                unselectedTextColor = c.inkMuted,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(c.stickerBorder.copy(alpha = 0.25f)),
                )
                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    renderContent()
                }
            }
        } else {
            Scaffold(
                containerColor = c.paperBg,
                bottomBar = {
                    NavigationBar(containerColor = c.navBg) {
                        TopTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, fontWeight = FontWeight.Bold) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.onAccentPrimary,
                                    selectedTextColor = c.inkPrimary,
                                    indicatorColor = c.accentPrimary,
                                    unselectedIconColor = c.inkMuted,
                                    unselectedTextColor = c.inkMuted,
                                ),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    renderContent()
                }
            }
        }
    }
}
