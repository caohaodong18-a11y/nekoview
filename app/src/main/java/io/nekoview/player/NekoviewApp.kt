package io.nekoview.player

import android.app.Application
import io.nekoview.player.core.cloud.BaiduDriveProvider
import io.nekoview.player.core.cloud.CloudProvider
import io.nekoview.player.core.cloud.LocalRangeProxyServer
import io.nekoview.player.core.cloud.QuarkDriveProvider
import io.nekoview.player.core.cloud.ThunderDriveProvider
import io.nekoview.player.core.cloud.WebDavProvider
import io.nekoview.player.core.scraper.DualSourceScraper
import io.nekoview.player.core.scraper.MediaLibraryStore
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class NekoviewApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var preferences: AppPreferences
        private set

    lateinit var quarkProvider: QuarkDriveProvider
        private set

    lateinit var baiduProvider: BaiduDriveProvider
        private set

    lateinit var thunderProvider: ThunderDriveProvider
        private set

    lateinit var webDavProvider: WebDavProvider
        private set

    lateinit var scraper: DualSourceScraper
        private set

    lateinit var mediaLibrary: MediaLibraryStore
        private set

    lateinit var shaderManager: ShaderManager
        private set

    lateinit var rangeProxy: LocalRangeProxyServer
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        quarkProvider = QuarkDriveProvider(
            cookieProvider = { preferences.quarkCookie },
            cookieUpdater = { preferences.quarkCookie = it },
        )
        baiduProvider = BaiduDriveProvider(
            cookieProvider = { preferences.baiduCookie },
            cookieUpdater = { preferences.baiduCookie = it },
        )
        thunderProvider = ThunderDriveProvider(
            sessionJsonProvider = { preferences.thunderSessionJson },
            sessionJsonUpdater = { preferences.thunderSessionJson = it },
        )
        webDavProvider = WebDavProvider(
            configProvider = { preferences.webDavConfig },
        )
        scraper = DualSourceScraper(
            tmdbCredentialProvider = { preferences.tmdbCredential },
        )
        mediaLibrary = MediaLibraryStore(File(filesDir, "media_library_v1.json"))
        shaderManager = ShaderManager(this)
        rangeProxy = LocalRangeProxyServer(
            defaultConcurrency = { preferences.proxyConcurrency },
        )
        rangeProxy.start()
        // Extract bundled Anime4K/FSRCNNX/FSR GLSL shaders off the main thread.
        appScope.launch {
            shaderManager.ensureShadersExtracted()
        }
    }

    fun providerById(sourceType: String): CloudProvider? = when (sourceType) {
        "quark" -> quarkProvider
        "baidu" -> baiduProvider
        "thunder" -> thunderProvider
        "webdav" -> webDavProvider
        else -> null
    }
}
