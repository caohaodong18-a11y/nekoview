package io.nekoview.player.ui.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.nekoview.player.NekoviewApp
import io.nekoview.player.core.engine.AspectMode
import io.nekoview.player.core.engine.FrameInterpolationPlanner
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.InterpolationFilter
import io.nekoview.player.core.engine.Media3SmoothEngine
import io.nekoview.player.core.engine.MpvEngine
import io.nekoview.player.core.engine.PlayerEngine
import io.nekoview.player.core.engine.PlayerKernel
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.media.SubtitleMatcher
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.store.WatchHistoryItem
import io.nekoview.player.ui.theme.NekoviewTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

class PlayerActivity : ComponentActivity() {

    private val app: NekoviewApp
        get() = application as NekoviewApp

    private lateinit var engine: PlayerEngine
    private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    private var sourceType: String = SOURCE_LOCAL
    private var sourceUri: String = ""
    private var mediaTitle: String = ""
    private var cloudFileRef: String? = null
    private var parentFolderId: String? = null
    private var activeKernel: PlayerKernel = PlayerKernel.LIBMPV
    private var refreshAttempts = 0
    private var subtitleAttachScheduled = false
    private var currentSurface: android.view.Surface? = null
    private var appliedFramePacingForFps = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: SOURCE_LOCAL
        sourceUri = intent.getStringExtra(EXTRA_URI).orEmpty()
        mediaTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        cloudFileRef = intent.getStringExtra(EXTRA_FILE_REF)
        parentFolderId = intent.getStringExtra(EXTRA_PARENT_FOLDER)
        activeKernel = intent.getStringExtra(EXTRA_KERNEL)?.let(PlayerKernel::fromId)
            ?: app.preferences.defaultKernel

        val onLoaded: () -> Unit = {
            if (!subtitleAttachScheduled &&
                app.preferences.autoMatchCloudSubtitles &&
                !parentFolderId.isNullOrBlank()
            ) {
                val cloudProvider = app.providerById(sourceType)
                if (cloudProvider != null) {
                    subtitleAttachScheduled = true
                    lifecycleScope.launch {
                        autoAttachCloudSubtitle(cloudProvider, parentFolderId!!, mediaTitle)
                    }
                }
            }
        }
        val onExpired: (Long) -> Unit = { interruptedPosMs ->
            handlePossibleStreamExpiry(interruptedPosMs)
        }

        engine = if (activeKernel == PlayerKernel.MEDIA3_SMOOTH) {
            Media3SmoothEngine(
                context = this,
                preferences = app.preferences,
                onFileLoadedCallback = onLoaded,
                onUnexpectedStreamEnd = onExpired,
            )
        } else {
            MpvEngine(
                context = this,
                preferences = app.preferences,
                shaderManager = app.shaderManager,
                onFileLoadedCallback = onLoaded,
                onUnexpectedStreamEnd = onExpired,
            )
        }

        // Smart Anime4K auto-activation when default preset is OFF.
        val parsed = FilenameParser.parse(mediaTitle)
        if (parsed.isLikelyAnime &&
            app.preferences.autoAnime4KForAnime &&
            app.preferences.defaultAnime4K == Anime4KPreset.OFF
        ) {
            engine.setAnime4KPreset(Anime4KPreset.MODE_A_FAST)
        }

        startPlayback()

        setContent {
            NekoviewTheme {
                val state by engine.state.collectAsState()
                var controlsVisible by remember { mutableStateOf(true) }
                var controlsLocked by remember { mutableStateOf(false) }
                var activePanel by remember { mutableStateOf(PlayerPanel.NONE) }
                var transientHint by remember { mutableStateOf<String?>(null) }
                var sideGaugeKind by remember { mutableStateOf(SideGaugeKind.NONE) }
                var sideGaugeFraction by remember { mutableFloatStateOf(0.5f) }
                var brightness by remember { mutableFloatStateOf(getWindowBrightness()) }
                var speedBeforeBoost by remember { mutableDoubleStateOf(1.0) }
                var speedBoostActive by remember { mutableStateOf(false) }
                val edgeGuardPx = with(LocalDensity.current) { 26.dp.toPx() }

                val subtitlePicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) {
                        engine.loadExternalSubtitle(uri.toString())
                        transientHint = "已挂载外挂字幕"
                    }
                }

                LaunchedEffect(controlsVisible, state.isPlaying, activePanel) {
                    if (controlsVisible && state.isPlaying && activePanel == PlayerPanel.NONE) {
                        delay(3800L)
                        controlsVisible = false
                    }
                }

                // Clear transient feedback pill
                LaunchedEffect(transientHint) {
                    if (transientHint != null && !transientHint!!.contains("长按")) {
                        delay(1200L)
                        transientHint = null
                    }
                }

                // Re-apply frame pacing automatically once video FPS becomes known.
                LaunchedEffect(state.videoFps) {
                    if (state.videoFps in 10.0..144.0 &&
                        kotlin.math.abs(state.videoFps - appliedFramePacingForFps) > 0.5 &&
                        state.frameRateTarget != FrameRateTarget.OFF
                    ) {
                        appliedFramePacingForFps = state.videoFps
                        applyFramePacingMode(state.frameRateTarget, state.interpolationFilter, state.videoFps)
                    }
                }

                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    val media3Engine = engine as? Media3SmoothEngine
                    if (media3Engine != null) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                androidx.media3.ui.PlayerView(ctx).also { view ->
                                    media3Engine.attachPlayerView(view)
                                }
                            },
                        )
                    } else {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                SurfaceView(ctx).apply {
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(holder: SurfaceHolder) {
                                            currentSurface = holder.surface
                                            engine.attachSurface(holder.surface)
                                        }
                                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
                                            engine.resizeSurface(width, height)
                                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                                            currentSurface = null
                                            engine.detachSurface()
                                        }
                                    })
                                }
                            },
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .playerTouchGestures(
                                locked = controlsLocked,
                                edgeGuardPx = edgeGuardPx,
                                durationMs = state.durationMs,
                                currentPositionMs = state.positionMs,
                                currentZoomLog2 = state.videoZoom,
                                onSingleTap = {
                                    if (activePanel != PlayerPanel.NONE) activePanel = PlayerPanel.NONE
                                    else controlsVisible = !controlsVisible
                                },
                                onDoubleTapLeft = {
                                    engine.seekBy(-10_000L)
                                    transientHint = "后退 10 秒"
                                },
                                onDoubleTapCenter = { engine.togglePlayPause() },
                                onDoubleTapRight = {
                                    engine.seekBy(10_000L)
                                    transientHint = "快进 10 秒"
                                },
                                onSeekPreview = { targetMs, deltaMs ->
                                    val sign = if (deltaMs >= 0) "+" else "-"
                                    transientHint = "${formatBrief(targetMs)}  ($sign${kotlin.math.abs(deltaMs) / 1000L}s)"
                                },
                                onSeekCommit = { targetMs ->
                                    engine.seekTo(targetMs)
                                    transientHint = null
                                },
                                onBrightnessDelta = { delta ->
                                    brightness = (brightness + delta).coerceIn(0.02f, 1.0f)
                                    setWindowBrightness(brightness)
                                    sideGaugeKind = SideGaugeKind.BRIGHTNESS
                                    sideGaugeFraction = brightness
                                },
                                onVolumeDelta = { delta ->
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                                    val next = (cur + delta * maxVol).toInt().coerceIn(0, maxVol)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                                    sideGaugeKind = SideGaugeKind.VOLUME
                                    sideGaugeFraction = next.toFloat() / maxVol.toFloat()
                                },
                                onZoomChange = { zoomLog2 ->
                                    engine.setVideoZoom(zoomLog2)
                                    val pct = (Math.pow(2.0, zoomLog2) * 100.0).toInt()
                                    transientHint = "缩放 $pct%"
                                },
                                onGestureEnded = {
                                    sideGaugeKind = SideGaugeKind.NONE
                                    transientHint = null
                                },
                                onSpeedBoostStart = {
                                    speedBoostActive = true
                                    speedBeforeBoost = state.speed
                                    engine.setSpeed(2.0)
                                    transientHint = "长按 2.0x 倍速中（上滑锁定）"
                                },
                                onSpeedBoostLock = {
                                    if (speedBoostActive) {
                                        speedBoostActive = false
                                        transientHint = "已锁定 2.0x 倍速"
                                    }
                                },
                                onSpeedBoostEnd = { wasLocked ->
                                    if (speedBoostActive && !wasLocked) {
                                        engine.setSpeed(speedBeforeBoost)
                                        transientHint = null
                                    }
                                    speedBoostActive = false
                                },
                            ),
                    )

                    PlayerControlsOverlay(
                        state = state,
                        controlsVisible = controlsVisible,
                        controlsLocked = controlsLocked,
                        activePanel = activePanel,
                        transientHint = transientHint,
                        sideGaugeKind = sideGaugeKind,
                        sideGaugeFraction = sideGaugeFraction,
                        onBack = { finish() },
                        onSwitchKernel = { switchKernelSeamless() },
                        onToggleLock = {
                            controlsLocked = !controlsLocked
                            activePanel = PlayerPanel.NONE
                            controlsVisible = true
                        },
                        onTogglePlayPause = { engine.togglePlayPause() },
                        onSeekBy = { delta ->
                            engine.seekBy(delta)
                            transientHint = if (delta > 0) "快进 ${delta / 1000}s" else "后退 ${-delta / 1000}s"
                        },
                        onSeekTo = { engine.seekTo(it) },
                        onFrameStep = {
                            engine.pause()
                            engine.frameStepForward()
                            transientHint = "逐帧 +1"
                        },
                        onCycleAbLoop = {
                            engine.cycleAbLoop()
                            transientHint = "已切换 A-B 循环"
                        },
                        onToggleStats = { engine.setStatsOverlay(!state.showStatsHud) },
                        onCycleAspect = {
                            val values = AspectMode.entries
                            val next = values[(values.indexOf(state.aspectMode) + 1) % values.size]
                            engine.setAspectMode(next)
                            transientHint = "画面: ${next.label}"
                        },
                        onEnterPip = { enterPipIfSupported(state.videoWidth, state.videoHeight) },
                        onSelectPanel = { activePanel = it },
                        onSelectAnime4K = { preset ->
                            engine.setAnime4KPreset(preset)
                            transientHint = "超分: ${preset.label}"
                        },
                        onToggleKrigBilateral = { enabled ->
                            engine.setKrigBilateral(enabled)
                            app.preferences.enableKrigBilateral = enabled
                            transientHint = if (enabled) "已叠加 KrigBilateral 色度上采样" else "已关闭 KrigBilateral"
                        },
                        onSelectFrameRateTarget = { target ->
                            app.preferences.frameRateTarget = target
                            val hz = applyFramePacingMode(target, state.interpolationFilter, state.videoFps)
                            transientHint = if (target == FrameRateTarget.OFF) {
                                "插帧已关闭（原生帧率）"
                            } else {
                                "插帧: ${target.label} · 屏幕 %.0fHz".format(Locale.ROOT, hz)
                            }
                        },
                        onSelectInterpolationFilter = { filter ->
                            app.preferences.interpolationFilter = filter
                            applyFramePacingMode(state.frameRateTarget, filter, state.videoFps)
                            transientHint = "插帧质感: ${filter.label}"
                        },
                        onSelectToneMapping = { mode ->
                            engine.setToneMapping(mode)
                            app.preferences.toneMapping = mode
                            transientHint = "色调映射: ${mode.label}"
                        },
                        onToggleHwdec = { enabled ->
                            engine.setHardwareDecoding(enabled)
                            transientHint = if (enabled) "已切回硬解优先" else "已切换纯软解"
                        },
                        onToggleNightAudio = { enabled ->
                            engine.setNightAudioBoost(enabled)
                            app.preferences.nightAudioBoost = enabled
                            transientHint = if (enabled) "已开启夜间人声增强" else "已关闭夜间人声增强"
                        },
                        onSelectSpeed = { speed ->
                            engine.setSpeed(speed)
                            transientHint = "倍速: %.2gx".format(Locale.ROOT, speed)
                        },
                        onSelectAudio = { id ->
                            engine.selectAudioTrack(id)
                            activePanel = PlayerPanel.NONE
                        },
                        onSelectSubtitle = { id ->
                            engine.selectSubtitleTrack(id)
                            activePanel = PlayerPanel.NONE
                        },
                        onSubDelayDelta = { delta -> engine.setSubtitleDelay(state.subtitleDelaySec + delta) },
                        onSubScaleChange = { scale ->
                            engine.setSubtitleScale(scale)
                            app.preferences.subtitleScale = scale
                        },
                        onSubPosDelta = { delta -> engine.setSubtitlePos(state.subtitlePos + delta) },
                        onLoadExternalSub = { subtitlePicker.launch(arrayOf("*/*")) },
                    )
                }
            }
        }
    }

    private fun startPlayback() {
        val historyId = buildHistoryId()
        val resumePos = app.preferences.getSavedPosition(historyId)
        val cloudProvider = app.providerById(sourceType)

        if (cloudProvider != null) {
            val ref = cloudFileRef
            if (ref.isNullOrBlank()) {
                Toast.makeText(this, "网盘文件引用缺失", Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            engine.setRecovering(true, "正在获取原画直链…")
            lifecycleScope.launch {
                cloudProvider.resolvePlaybackStream(ref)
                    .onSuccess { stream ->
                        refreshAttempts = 0
                        engine.setRecovering(false)
                        val concurrency = app.preferences.proxyConcurrency
                        if (concurrency > 1) {
                            // Route through local multi-connection HTTP Range proxy to break single-connection throttling
                            // and pass raw Cookies without mpv's comma-escaping pitfalls.
                            val proxyUrl = app.rangeProxy.registerSession(
                                stream = stream,
                                refreshStream = {
                                    kotlinx.coroutines.runBlocking {
                                        cloudProvider.resolvePlaybackStream(ref).getOrNull()
                                    }
                                },
                            )
                            engine.load(
                                uri = proxyUrl,
                                title = mediaTitle,
                                startPositionMs = resumePos,
                                streamHeaders = null,
                            )
                        } else {
                            engine.load(
                                uri = stream.url,
                                title = mediaTitle,
                                startPositionMs = resumePos,
                                streamHeaders = stream,
                            )
                        }
                    }
                    .onFailure { err ->
                        engine.setRecovering(false, err.message)
                        Toast.makeText(this@PlayerActivity, err.message ?: "获取直链失败", Toast.LENGTH_LONG).show()
                        finish()
                    }
            }
        } else {
            engine.load(uri = sourceUri, title = mediaTitle, startPositionMs = resumePos)
        }
    }

    private suspend fun autoAttachCloudSubtitle(
        provider: io.nekoview.player.core.cloud.CloudProvider,
        folderId: String,
        videoName: String,
    ) {
        val entries = provider.listDirectory(folderId = folderId).getOrNull() ?: return
        val best = SubtitleMatcher.findMatches(videoName, entries).firstOrNull() ?: return
        val subStream = provider.resolvePlaybackStream(best.entry.id).getOrNull() ?: return
        engine.loadExternalSubtitle(subStream.url, "[${best.languageHint}] ${best.entry.name}")
    }

    private fun handlePossibleStreamExpiry(interruptedPosMs: Long) {
        val cloudProvider = app.providerById(sourceType) ?: return
        val ref = cloudFileRef ?: return
        if (refreshAttempts >= MAX_STREAM_REFRESH_ATTEMPTS) return
        refreshAttempts++
        engine.setRecovering(true, "正在续期直链…")
        lifecycleScope.launch {
            cloudProvider.resolvePlaybackStream(ref)
                .onSuccess { stream ->
                    engine.setRecovering(false)
                    engine.load(
                        uri = stream.url,
                        title = mediaTitle,
                        startPositionMs = interruptedPosMs,
                        streamHeaders = stream,
                    )
                }
                .onFailure { err -> engine.setRecovering(false, err.message) }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val state = engine.state.value
        return when (keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                engine.togglePlayPause(); true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { engine.seekBy(10_000L); true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { engine.seekBy(-10_000L); true }
            KeyEvent.KEYCODE_DPAD_UP -> { adjustVolume(1); true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { adjustVolume(-1); true }
            KeyEvent.KEYCODE_LEFT_BRACKET -> { engine.setSpeed((state.speed - 0.25).coerceAtLeast(0.5)); true }
            KeyEvent.KEYCODE_RIGHT_BRACKET -> { engine.setSpeed((state.speed + 0.25).coerceAtMost(3.0)); true }
            KeyEvent.KEYCODE_F -> {
                val values = AspectMode.entries
                engine.setAspectMode(values[(values.indexOf(state.aspectMode) + 1) % values.size]); true
            }
            KeyEvent.KEYCODE_I -> { engine.setStatsOverlay(!state.showStatsHud); true }
            KeyEvent.KEYCODE_L -> { engine.cycleAbLoop(); true }
            KeyEvent.KEYCODE_PERIOD -> { engine.pause(); engine.frameStepForward(); true }
            KeyEvent.KEYCODE_S -> {
                val subs = state.subtitleTracks
                if (subs.isNotEmpty()) {
                    val curIdx = subs.indexOfFirst { it.selected }
                    val nextId = if (curIdx == subs.lastIndex) null else subs[curIdx + 1].id
                    engine.selectSubtitleTrack(nextId)
                }
                true
            }
            KeyEvent.KEYCODE_A -> {
                val audio = state.audioTracks
                if (audio.isNotEmpty()) {
                    val curIdx = audio.indexOfFirst { it.selected }
                    engine.selectAudioTrack(audio[(curIdx + 1) % audio.size].id)
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun adjustVolume(step: Int) {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (cur + step).coerceIn(0, maxVol), AudioManager.FLAG_SHOW_UI)
    }

    private fun enterPipIfSupported(videoW: Int, videoH: Int) {
        val ratio = if (videoW > 0 && videoH > 0) {
            Rational(videoW, videoH).coerceIn(Rational(1, 2), Rational(239, 100))
        } else Rational(16, 9)
        runCatching {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build())
        }
    }

    override fun onPause() {
        saveProgress()
        super.onPause()
    }

    override fun onDestroy() {
        saveProgress()
        engine.release()
        super.onDestroy()
    }

    private fun saveProgress() {
        if (!::engine.isInitialized) return
        val st = engine.state.value
        if (st.positionMs <= 2_000L && st.durationMs <= 0L) return
        app.preferences.upsertWatchHistory(
            WatchHistoryItem(
                id = buildHistoryId(),
                title = mediaTitle.ifBlank { st.title },
                uri = sourceUri,
                sourceType = sourceType,
                fileRef = cloudFileRef,
                parentFolderId = parentFolderId,
                positionMs = st.positionMs,
                durationMs = st.durationMs,
            ),
        )
    }

    private fun buildHistoryId(): String =
        if (!cloudFileRef.isNullOrBlank()) "$sourceType:$cloudFileRef" else "$sourceType:$sourceUri"

    private fun switchKernelSeamless() {
        saveProgress()
        val nextKernel = if (activeKernel == PlayerKernel.LIBMPV) {
            PlayerKernel.MEDIA3_SMOOTH
        } else {
            PlayerKernel.LIBMPV
        }
        app.preferences.defaultKernel = nextKernel
        val restart = Intent(this, PlayerActivity::class.java).apply {
            putExtra(EXTRA_SOURCE_TYPE, sourceType)
            putExtra(EXTRA_URI, sourceUri)
            putExtra(EXTRA_TITLE, mediaTitle)
            putExtra(EXTRA_FILE_REF, cloudFileRef)
            putExtra(EXTRA_PARENT_FOLDER, parentFolderId)
            putExtra(EXTRA_KERNEL, nextKernel.id)
        }
        finish()
        startActivity(restart)
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyFramePacingMode(
        target: FrameRateTarget,
        filter: InterpolationFilter,
        sourceFps: Double,
    ): Float {
        val currentDisplay = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        val modes = currentDisplay?.supportedModes?.toList().orEmpty()
        val curMode = currentDisplay?.mode
        // Filter modes matching current resolution to avoid unintended resolution drops.
        val sameResModes = if (curMode != null) {
            modes.filter { it.physicalWidth == curMode.physicalWidth && it.physicalHeight == curMode.physicalHeight }
        } else modes
        val rates = (if (sameResModes.isNotEmpty()) sameResModes else modes).map { it.refreshRate }
        val plan = FrameInterpolationPlanner.plan(sourceFps, target, filter, rates)

        val targetHz = plan.preferredDisplayHz
        if (targetHz != null) {
            val matchedMode = (if (sameResModes.isNotEmpty()) sameResModes else modes)
                .minByOrNull { kotlin.math.abs(it.refreshRate - targetHz) }
            if (matchedMode != null) {
                val lp = window.attributes
                lp.preferredDisplayModeId = matchedMode.modeId
                window.attributes = lp
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                currentSurface?.let { surface ->
                    runCatching {
                        surface.setFrameRate(
                            targetHz,
                            android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                        )
                    }
                }
            }
        } else {
            val lp = window.attributes
            lp.preferredDisplayModeId = 0
            window.attributes = lp
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                currentSurface?.let { surface ->
                    runCatching {
                        surface.setFrameRate(0f, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                    }
                }
            }
        }

        val actualHz = currentDisplay?.refreshRate ?: targetHz ?: 0f
        engine.applyFramePacing(target, filter, plan, actualHz)
        return actualHz
    }

    private fun getWindowBrightness(): Float {
        val current = window.attributes.screenBrightness
        return if (current < 0f) 0.55f else current
    }

    private fun setWindowBrightness(value: Float) {
        val lp = window.attributes
        lp.screenBrightness = value.coerceIn(0.02f, 1.0f)
        window.attributes = lp
    }

    private fun formatBrief(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return "%02d:%02d".format(Locale.ROOT, totalSec / 60L, totalSec % 60L)
    }

    companion object {
        private const val EXTRA_SOURCE_TYPE = "source_type"
        private const val EXTRA_URI = "uri"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_FILE_REF = "file_ref"
        private const val EXTRA_PARENT_FOLDER = "parent_folder"
        private const val EXTRA_KERNEL = "kernel"
        private const val SOURCE_LOCAL = "local"
        private const val SOURCE_URL = "url"
        private const val MAX_STREAM_REFRESH_ATTEMPTS = 2

        fun createLocalIntent(context: Context, uri: String, title: String): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_SOURCE_TYPE, SOURCE_LOCAL)
                putExtra(EXTRA_URI, uri)
                putExtra(EXTRA_TITLE, title)
            }

        fun createUrlIntent(context: Context, url: String, title: String): Intent =
            Intent(context, PlayerActivity::class.java).apply {
                putExtra(EXTRA_SOURCE_TYPE, SOURCE_URL)
                putExtra(EXTRA_URI, url)
                putExtra(EXTRA_TITLE, title)
            }

        fun createCloudIntent(
            context: Context,
            sourceType: String,
            fileRef: String,
            title: String,
            parentFolderId: String? = null,
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_SOURCE_TYPE, sourceType)
            putExtra(EXTRA_FILE_REF, fileRef)
            putExtra(EXTRA_PARENT_FOLDER, parentFolderId)
            putExtra(EXTRA_TITLE, title)
        }
    }
}
