package io.nekoview.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import io.nekoview.player.ui.home.HomeScreen
import io.nekoview.player.ui.library.QuarkScreen
import io.nekoview.player.ui.library.SettingsScreen
import io.nekoview.player.ui.player.PlayerActivity
import io.nekoview.player.ui.theme.NekoColors
import io.nekoview.player.ui.theme.NekoviewTheme

private enum class TopTab(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.Home),
    QUARK("夸克", Icons.Rounded.CloudQueue),
    SETTINGS("设置", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {

    private val app: NekoviewApp
        get() = application as NekoviewApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (handleIncomingVideoIntent(intent)) return

        setContent {
            NekoviewTheme {
                NekoviewMainShell(
                    app = app,
                    onLaunchLocal = { uri ->
                        val title = runCatching {
                            DocumentFile.fromSingleUri(this, uri)?.name
                        }.getOrNull() ?: uri.lastPathSegment ?: "本地视频"
                        startActivity(
                            PlayerActivity.createLocalIntent(
                                context = this,
                                uri = uri.toString(),
                                title = title,
                            ),
                        )
                    },
                    onLaunchUrl = { url ->
                        val title = url.substringBefore('?').substringAfterLast('/').ifBlank { "网络流媒体" }
                        startActivity(
                            PlayerActivity.createUrlIntent(
                                context = this,
                                url = url,
                                title = title,
                            ),
                        )
                    },
                    onLaunchQuark = { fid, name ->
                        startActivity(
                            PlayerActivity.createQuarkIntent(
                                context = this,
                                fileId = fid,
                                title = name,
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
    onLaunchLocal: (Uri) -> Unit,
    onLaunchUrl: (String) -> Unit,
    onLaunchQuark: (String, String) -> Unit,
) {
    var currentTab by remember { mutableStateOf(TopTab.HOME) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var history by remember(refreshTick) { mutableStateOf(app.preferences.getWatchHistory()) }
    var quarkLoggedIn by remember(refreshTick) { mutableStateOf(app.quarkProvider.isAuthenticated) }
    var activeAnime4K by remember(refreshTick) { mutableStateOf(app.preferences.defaultAnime4K) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            onLaunchLocal(uri)
        }
    }

    LaunchedEffect(currentTab) {
        history = app.preferences.getWatchHistory()
        quarkLoggedIn = app.quarkProvider.isAuthenticated
        activeAnime4K = app.preferences.defaultAnime4K
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(NekoColors.Obsidian)
            .safeDrawingPadding(),
    ) {
        val isTablet = maxWidth >= 700.dp

        if (isTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = Color(0xFF0E111B),
                    contentColor = NekoColors.TextPrimary,
                ) {
                    Spacer(modifier = Modifier.weight(1f))
                    TopTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = currentTab == tab,
                            onClick = { currentTab = tab },
                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = NekoColors.CyanAccent,
                                selectedTextColor = NekoColors.CyanAccent,
                                indicatorColor = NekoColors.CyanAccent.copy(alpha = 0.14f),
                                unselectedIconColor = NekoColors.TextMuted,
                                unselectedTextColor = NekoColors.TextMuted,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                }
                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    TabContent(
                        tab = currentTab,
                        isTablet = true,
                        app = app,
                        history = history,
                        quarkLoggedIn = quarkLoggedIn,
                        activeAnime4K = activeAnime4K,
                        onPickLocal = { videoPicker.launch(arrayOf("video/*")) },
                        onOpenUrl = onLaunchUrl,
                        onOpenQuarkTab = { currentTab = TopTab.QUARK },
                        onLaunchQuark = onLaunchQuark,
                        onLaunchLocal = onLaunchLocal,
                        onStateDirty = { refreshTick++ },
                    )
                }
            }
        } else {
            Scaffold(
                containerColor = NekoColors.Obsidian,
                bottomBar = {
                    NavigationBar(containerColor = Color(0xFF0E111B)) {
                        TopTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = NekoColors.CyanAccent,
                                    selectedTextColor = NekoColors.CyanAccent,
                                    indicatorColor = NekoColors.CyanAccent.copy(alpha = 0.14f),
                                    unselectedIconColor = NekoColors.TextMuted,
                                    unselectedTextColor = NekoColors.TextMuted,
                                ),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                    TabContent(
                        tab = currentTab,
                        isTablet = false,
                        app = app,
                        history = history,
                        quarkLoggedIn = quarkLoggedIn,
                        activeAnime4K = activeAnime4K,
                        onPickLocal = { videoPicker.launch(arrayOf("video/*")) },
                        onOpenUrl = onLaunchUrl,
                        onOpenQuarkTab = { currentTab = TopTab.QUARK },
                        onLaunchQuark = onLaunchQuark,
                        onLaunchLocal = onLaunchLocal,
                        onStateDirty = { refreshTick++ },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabContent(
    tab: TopTab,
    isTablet: Boolean,
    app: NekoviewApp,
    history: List<io.nekoview.player.core.store.WatchHistoryItem>,
    quarkLoggedIn: Boolean,
    activeAnime4K: io.nekoview.player.core.shaders.Anime4KPreset,
    onPickLocal: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenQuarkTab: () -> Unit,
    onLaunchQuark: (String, String) -> Unit,
    onLaunchLocal: (Uri) -> Unit,
    onStateDirty: () -> Unit,
) {
    when (tab) {
        TopTab.HOME -> HomeScreen(
            isTablet = isTablet,
            history = history,
            quarkLoggedIn = quarkLoggedIn,
            activeAnime4K = activeAnime4K,
            onPickLocalVideo = onPickLocal,
            onOpenUrl = onOpenUrl,
            onOpenQuark = onOpenQuarkTab,
            onResumeItem = { item ->
                when (item.sourceType) {
                    "quark" -> item.quarkFileId?.let { onLaunchQuark(it, item.title) }
                    "url" -> onOpenUrl(item.uri)
                    else -> onLaunchLocal(Uri.parse(item.uri))
                }
            },
        )
        TopTab.QUARK -> QuarkScreen(
            isTablet = isTablet,
            provider = app.quarkProvider,
            isLoggedIn = quarkLoggedIn,
            onCookieCaptured = { cookie ->
                app.preferences.quarkCookie = cookie
                onStateDirty()
            },
            onLogout = {
                app.quarkProvider.logout()
                onStateDirty()
            },
            onPlayFile = { entry -> onLaunchQuark(entry.id, entry.name) },
        )
        TopTab.SETTINGS -> SettingsScreen(
            isTablet = isTablet,
            preferences = app.preferences,
            onHistoryCleared = onStateDirty,
            onPresetChanged = { onStateDirty() },
        )
    }
}
