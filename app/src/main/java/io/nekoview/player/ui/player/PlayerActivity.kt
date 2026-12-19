package io.nekoview.player.ui.player

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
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
import io.nekoview.player.core.engine.DisplayHdrProfile
import io.nekoview.player.core.engine.DisplayRefreshController
import io.nekoview.player.core.engine.EnginePhase
import io.nekoview.player.core.engine.FrameRateTarget
import io.nekoview.player.core.engine.MpvEngine
import io.nekoview.player.core.engine.PlaybackSessionCoordinator
import io.nekoview.player.core.engine.PlayerEngine
import io.nekoview.player.core.media.FilenameParser
import io.nekoview.player.core.shaders.Anime4KPreset
import io.nekoview.player.core.shaders.ChromaUpscaler
import io.nekoview.player.core.store.DebandMode
import io.nekoview.player.core.store.HdrOutputMode
import io.nekoview.player.core.store.SdrOutputMode
import io.nekoview.player.core.store.WatchHistoryItem
import io.nekoview.player.ui.theme.NekoviewTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

class PlayerActivity : ComponentActivity() {

    private val app: NekoviewApp
        get() = application as NekoviewApp

    private lateinit var engine: PlayerEngine
    private lateinit var displayHdrProfile: DisplayHdrProfile
    private var sessionCoordinator: PlaybackSessionCoordinator? = null
    private val refreshController by lazy { DisplayRefreshController(this) }
    private val audioManager by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }

    private var sourceType: String = SOURCE_LOCAL
    private var sourceUri: String = ""
    private var mediaTitle: String = ""
    private var cloudFileRef: String? = null
    private var parentFolderId: String? = null
    private var currentSurface: android.view.Surface? = null
    private var lastBoundColorMode: Int = ActivityInfo.COLOR_MODE_DEFAULT
    private var appliedFramePacingForFps = 0.0
    private var pausedByLifecycle = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        displayHdrProfile = DisplayHdrProfile.fromDisplay(resolveCurrentDisplay())
        applyWindowColorMode(
            hdrMode = app.preferences.hdrOutputMode,
            sdrMode = app.preferences.sdrOutputMode,
            isHdrContent = false,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            lastBoundColorMode = window.colorMode
        }
        hideSystemBars()

        engine = MpvEngine(
            context = this,
            preferences = app.preferences,
            shaderManager = app.shaderManager,
            displayHdrProfile = displayHdrProfile,
            proxySpeedProvider = { app.rangeProxy.currentBytesPerSec() },
            onFileLoadedCallback = { sessionCoordinator?.onFileLoaded(engine) },
            onUnexpectedStreamEnd = { interruptedPosMs ->
                sessionCoordinator?.handlePossibleStreamExpiry(engine, interruptedPosMs)
            },
        )

        loadFromIntent(intent)

        setContent {
            NekoviewTheme(
                themeMode = app.preferences.themeMode,
                accentPreset = app.preferences.accentPreset,
                customPrimaryArgb = app.preferences.customPrimaryArgb,
                customSecondaryArgb = app.preferences.customSecondaryArgb,
            ) {
                val state by engine.state.collectAsState()
                var controlsVisible by remember { mutableStateOf(true) }
                var controlsLocked by remember { mutableStateOf(false) }
                var activePanel by remember { mutableStateOf(PlayerPanel.NONE) }
                var transientHint by remember { mutableStateOf<String?>(null) }
                var sideGaugeKind by remember { mutableStateOf(SideGaugeKind.NONE) }
                var sideGaugeFraction by remember { mutableFloatStateOf(0.5f) }
                var brightness by remember { mutableFloatStateOf(getWindowBrightness()) }
                var volumeFraction by remember { mutableFloatStateOf(getCurrentVolumeFraction()) }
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

                // Suspend background JNI polling completely when HUD is hidden during immersive playback.
                LaunchedEffect(controlsVisible) {
                    engine.setHudVisible(controlsVisible)
                }

                // Clear transient feedback pill
                LaunchedEffect(transientHint) {
                    if (transientHint != null && !transientHint!!.contains("长按")) {
                        delay(1200L)
                        transientHint = null
                    }
                }

                // Re-apply integer-multiple display refresh rate once video FPS becomes known,
                // and release high-refresh lock after >2.2s pause to save display power.
                LaunchedEffect(state.videoFps, state.phase, state.frameRateTarget) {
                    if (state.frameRateTarget == FrameRateTarget.OFF) return@LaunchedEffect
                    if (state.phase == EnginePhase.PAUSED) {
                        delay(2200L)
                        refreshController.releaseHighRefreshLock(currentSurface)
                    } else if (state.videoFps in 10.0..144.0 &&
                        (state.phase == EnginePhase.PLAYING || abs(state.videoFps - appliedFramePacingForFps) > 0.5)
                    ) {
                        appliedFramePacingForFps = state.videoFps
                        applyFramePacingMode(state.frameRateTarget, state.videoFps)
                    }
                }

                // Elevate Android window to HDR headroom for true HDR passthrough or experimental SDR->HDR expansion,
                // then recreate the Vulkan swapchain once WMS finishes applying the new colorMode.
                LaunchedEffect(state.hdrOutputMode, state.sdrOutputMode, state.isHdrContent) {
                    applyWindowColorMode(
                        hdrMode = state.hdrOutputMode,
                        sdrMode = state.sdrOutputMode,
                        isHdrContent = state.isHdrContent,
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val targetMode = window.colorMode
                        if (currentSurface != null && targetMode != lastBoundColorMode) {
                            // Give WindowManager/ViewRootImpl a moment to commit the colorMode relayout.
                            delay(64L)
                            val liveSurface = currentSurface
                            if (liveSurface != null && window.colorMode != lastBoundColorMode) {
                                lastBoundColorMode = window.colorMode
                                engine.rebindSurfaceForColorMode(liveSurface)
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            SurfaceView(ctx).apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(holder: SurfaceHolder) {
                                        currentSurface = holder.surface
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                            lastBoundColorMode = window.colorMode
                                        }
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

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .playerTouchGestures(
                                locked = controlsLocked,
                                edgeGuardPx = edgeGuardPx,
                                durationMs = state.durationMs,
                                currentPositionMs = state.positionMs,
                                currentZoomLog2 = state.videoZoom,
                                resolveCurrentPositionMs = { engine.snapshotPositionMs() },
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
                                    transientHint = "${formatBrief(targetMs)}  ($sign${abs(deltaMs) / 1000L}s)"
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
                                    if (sideGaugeKind != SideGaugeKind.VOLUME) {
                                        volumeFraction = getCurrentVolumeFraction()
                                    }
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                                    val targetStep = (volumeFraction * maxVol).roundToInt().coerceIn(0, maxVol)
                                    if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != targetStep) {
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                    }
                                    sideGaugeKind = SideGaugeKind.VOLUME
                                    sideGaugeFraction = volumeFraction
                                },
                                onZoomChange = { zoomLog2 ->
                                    engine.setVideoZoom(zoomLog2)
                                    val pct = (2.0.pow(zoomLog2) * 100.0).toInt()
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
                        onToggleMiniPerf = {
                            val next = !state.showMiniPerfOverlay
                            engine.setMiniPerfOverlay(next)
                            app.preferences.showMiniPerfOverlay = next
                            transientHint = if (next) "已开启极简性能胶囊" else "已关闭极简性能胶囊"
                        },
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
                        onSelectChromaUpscaler = { upscaler ->
                            engine.setChromaUpscaler(upscaler)
                            app.preferences.chromaUpscaler = upscaler
                            transientHint = "色度上采样: ${upscaler.label}"
                        },
                        onSelectFrameRateTarget = { target ->
                            app.preferences.frameRateTarget = target
                            val hz = applyFramePacingMode(target, state.videoFps)
                            transientHint = if (target == FrameRateTarget.OFF) {
                                "刷新率匹配已关闭（跟随系统）"
                            } else {
                                "原帧整数倍去抖 · 屏幕 %.0fHz".format(Locale.ROOT, hz)
                            }
                        },
                        onSelectVideoQualityProfile = { profile ->
                            engine.setVideoQualityProfile(profile)
                            app.preferences.videoQualityProfile = profile
                            transientHint = "渲染档位: ${profile.label}"
                        },
                        onSelectDebandMode = { mode ->
                            engine.setDebandMode(mode)
                            app.preferences.debandMode = mode
                            transientHint = "去色带: ${mode.label}"
                        },
                        onSelectHdrOutputMode = { mode ->
                            app.preferences.hdrOutputMode = mode
                            // Switch Android window colorMode BEFORE mpv re-negotiates the Vulkan swapchain.
                            applyWindowColorMode(mode, state.sdrOutputMode, state.isHdrContent)
                            engine.setHdrOutputMode(mode)
                            transientHint = "HDR 输出: ${mode.label}"
                        },
                        onSelectSdrOutputMode = { mode ->
                            app.preferences.sdrOutputMode = mode
                            // Switch Android window colorMode BEFORE mpv re-negotiates the Vulkan swapchain.
                            applyWindowColorMode(state.hdrOutputMode, mode, state.isHdrContent)
                            engine.setSdrOutputMode(mode)
                            val suffix = if (mode == SdrOutputMode.INVERSE_HDR) {
                                " (${state.inverseHdrRoute.label})"
                            } else {
                                ""
                            }
                            transientHint = "SDR 输出: ${mode.label}$suffix"
                        },
                        onHdrContrastRecoveryChange = { v ->
                            engine.setHdrContrastRecovery(v)
                            app.preferences.hdrContrastRecovery = v
                        },
                        onSelectToneMapping = { mode ->
                            engine.setToneMapping(mode)
                            app.preferences.toneMapping = mode
                            transientHint = "色调映射: ${mode.label}"
                        },
                        onVideoContrastChange = { v ->
                            engine.setVideoContrast(v)
                            app.preferences.videoContrast = v
                        },
                        onVideoSaturationChange = { v ->
                            engine.setVideoSaturation(v)
                            app.preferences.videoSaturation = v
                        },
                        onVideoGammaChange = { v ->
                            engine.setVideoGamma(v)
                            app.preferences.videoGamma = v
                        },
                        onVideoSharpenChange = { v ->
                            engine.setVideoSharpen(v)
                            app.preferences.videoSharpen = v
                        },
                        onResetVideoColor = {
                            engine.resetVideoColor()
                            app.preferences.videoContrast = 0
                            app.preferences.videoSaturation = 0
                            app.preferences.videoGamma = 0
                            app.preferences.videoSharpen = 0f
                            transientHint = "已复位画面调色"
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveProgress()
        loadFromIntent(intent)
    }

    private fun loadFromIntent(intent: Intent) {
        sessionCoordinator?.release()
        appliedFramePacingForFps = 0.0

        sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: SOURCE_LOCAL
        sourceUri = intent.getStringExtra(EXTRA_URI).orEmpty()
        mediaTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        cloudFileRef = intent.getStringExtra(EXTRA_FILE_REF)
        parentFolderId = intent.getStringExtra(EXTRA_PARENT_FOLDER)

        // Smart ArtCNN FP16 auto-activation for anime when default preset is OFF
        // (native shader WHEN >1.3x automatically bypasses 4K sources with zero cost).
        val parsed = FilenameParser.parse(mediaTitle)
        val smartPreset = if (parsed.isLikelyAnime &&
            app.preferences.autoAnime4KForAnime &&
            app.preferences.defaultAnime4K == Anime4KPreset.OFF
        ) {
            Anime4KPreset.ARTCNN_C4F16
        } else {
            app.preferences.defaultAnime4K
        }
        engine.setAnime4KPreset(smartPreset)

        val coordinator = PlaybackSessionCoordinator(
            app = app,
            scope = lifecycleScope,
            sourceType = sourceType,
            sourceUri = sourceUri,
            mediaTitle = mediaTitle,
            cloudFileRef = cloudFileRef,
            parentFolderId = parentFolderId,
        )
        sessionCoordinator = coordinator

        val resumePos = app.preferences.getSavedPosition(buildHistoryId())
        coordinator.start(
            engine = engine,
            resumePosMs = resumePos,
            onFatalError = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish()
            },
        )
    }

    private fun resolveCurrentDisplay(): android.view.Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }

    private fun applyWindowColorMode(
        hdrMode: HdrOutputMode,
        sdrMode: SdrOutputMode,
        isHdrContent: Boolean,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val profile = if (::displayHdrProfile.isInitialized) {
                displayHdrProfile
            } else {
                DisplayHdrProfile.fromDisplay(resolveCurrentDisplay())
            }
            val isTrueHdrPassthrough = isHdrContent && hdrMode == HdrOutputMode.HDR_PASSTHROUGH
            val isInverseHdrSdr = !isHdrContent &&
                sdrMode == SdrOutputMode.INVERSE_HDR &&
                profile.requiresHdrWindow
            val useHdrWindow = (isTrueHdrPassthrough || isInverseHdrSdr) && profile.supportsHdr
            window.colorMode = if (useHdrWindow) {
                ActivityInfo.COLOR_MODE_HDR
            } else {
                ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            }
            // Android 15+ (API 35+): only pin desiredHdrHeadroom when the display exposes real EDR hdrSdrRatio.
            // On HBM hardware-HDR panels where hdrSdrRatio is NaN/unavailable (e.g. 900 nit HDR LCD),
            // 0f lets the platform/HWC engage full native HDR brightness without artificial clamping.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val lp = window.attributes
                if (useHdrWindow && profile.hdrSdrRatioAvailable && profile.hdrSdrRatio > 1.05f) {
                    val desired = if (isInverseHdrSdr) {
                        profile.hdrSdrRatio.coerceIn(1.35f, 4.0f)
                    } else {
                        profile.hdrSdrRatio.coerceIn(1.5f, 4.0f)
                    }
                    lp.setDesiredHdrHeadroom(desired)
                } else {
                    lp.setDesiredHdrHeadroom(0f)
                }
                window.attributes = lp
            }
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

    private fun getCurrentVolumeFraction(): Float {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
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
        if (::engine.isInitialized && !isInPictureInPictureMode && !isChangingConfigurations && engine.state.value.isPlaying) {
            pausedByLifecycle = true
            engine.pause()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (pausedByLifecycle && ::engine.isInitialized) {
            pausedByLifecycle = false
            engine.play()
        }
    }

    override fun onDestroy() {
        saveProgress()
        refreshController.release()
        sessionCoordinator?.release()
        sessionCoordinator = null
        if (::engine.isInitialized) {
            engine.release()
        }
        super.onDestroy()
    }

    private fun saveProgress() {
        if (!::engine.isInitialized) return
        val livePosMs = engine.snapshotPositionMs()
        val st = engine.state.value
        if (livePosMs <= 2_000L && st.durationMs <= 0L) return
        app.preferences.upsertWatchHistory(
            WatchHistoryItem(
                id = buildHistoryId(),
                title = mediaTitle.ifBlank { st.title },
                uri = sourceUri,
                sourceType = sourceType,
                fileRef = cloudFileRef,
                parentFolderId = parentFolderId,
                positionMs = livePosMs,
                durationMs = st.durationMs,
            ),
        )
    }

    private fun buildHistoryId(): String =
        if (!cloudFileRef.isNullOrBlank()) "$sourceType:$cloudFileRef" else "$sourceType:$sourceUri"

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun applyFramePacingMode(
        target: FrameRateTarget,
        sourceFps: Double,
    ): Float = refreshController.apply(
        engine = engine,
        target = target,
        sourceFps = sourceFps,
        surface = currentSurface,
    )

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
        private const val SOURCE_LOCAL = "local"
        private const val SOURCE_URL = "url"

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
