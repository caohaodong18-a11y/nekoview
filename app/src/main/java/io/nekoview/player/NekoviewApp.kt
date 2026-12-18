package io.nekoview.player

import android.app.Application
import io.nekoview.player.core.cloud.QuarkDriveProvider
import io.nekoview.player.core.shaders.ShaderManager
import io.nekoview.player.core.store.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NekoviewApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var preferences: AppPreferences
        private set

    lateinit var quarkProvider: QuarkDriveProvider
        private set

    lateinit var shaderManager: ShaderManager
        private set

    override fun onCreate() {
        super.onCreate()
        preferences = AppPreferences(this)
        quarkProvider = QuarkDriveProvider(
            cookieProvider = { preferences.quarkCookie },
            cookieUpdater = { preferences.quarkCookie = it },
        )
        shaderManager = ShaderManager(this)
        // Copy bundled Anime4K GLSL shaders off the main thread so playback starts instantaneously.
        appScope.launch {
            shaderManager.ensureShadersExtracted()
        }
    }
}
