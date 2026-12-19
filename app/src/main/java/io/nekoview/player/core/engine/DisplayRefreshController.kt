package io.nekoview.player.core.engine

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import kotlin.math.abs

/**
 * Coordinates Android Display refresh-rate selection and Surface.setFrameRate hints
 * for judder-free integer-multiple playback (no frame interpolation), and observes
 * asynchronous physical mode transitions via DisplayManager.DisplayListener.
 */
class DisplayRefreshController(private val activity: Activity) {

    private val displayManager = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private var observedEngine: PlayerEngine? = null
    private var observedDisplayId: Int = Display.DEFAULT_DISPLAY
    private var listenerRegistered = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != observedDisplayId) return
            val actualHz = currentDisplay()?.refreshRate ?: return
            if (actualHz > 20f) {
                observedEngine?.updateObservedDisplayHz(actualHz)
            }
        }
    }

    fun apply(
        engine: PlayerEngine,
        target: FrameRateTarget,
        sourceFps: Double,
        surface: Surface?,
    ): Float {
        val display = currentDisplay()
        observedEngine = engine
        if (display != null) {
            observedDisplayId = display.displayId
        }
        ensureListenerRegistered()

        val modes = display?.supportedModes?.toList().orEmpty()
        val curMode = display?.mode
        val sameResModes = if (curMode != null) {
            modes.filter { it.physicalWidth == curMode.physicalWidth && it.physicalHeight == curMode.physicalHeight }
        } else {
            modes
        }
        val candidateModes = if (sameResModes.isNotEmpty()) sameResModes else modes
        val rates = candidateModes.map { it.refreshRate }

        val plan = FrameInterpolationPlanner.plan(
            sourceFps = sourceFps,
            target = target,
            availableDisplayRates = rates,
        )

        val targetHz = plan.preferredDisplayHz
        val lp = activity.window.attributes
        val expectedHz: Float
        if (targetHz != null) {
            val matchedMode = candidateModes.minByOrNull { abs(it.refreshRate - targetHz) }
            if (matchedMode != null) {
                lp.preferredDisplayModeId = matchedMode.modeId
                activity.window.attributes = lp
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface?.let { s ->
                    val contentFps = if (sourceFps in 10.0..144.0) sourceFps.toFloat() else targetHz
                    runCatching {
                        s.setFrameRate(contentFps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                    }
                }
            }
            // WindowManager mode switches asynchronously; seed mpv with the requested mode's Hz
            // and let DisplayListener refine it once SurfaceFlinger commits the new mode.
            expectedHz = matchedMode?.refreshRate ?: targetHz
        } else {
            lp.preferredDisplayModeId = 0
            activity.window.attributes = lp
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface?.let { s ->
                    runCatching {
                        s.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                    }
                }
            }
            expectedHz = display?.refreshRate ?: 0f
        }

        engine.applyFramePacing(target, plan, expectedHz)
        return expectedHz
    }

    /**
     * Releases the high-refresh lock while paused so LTPO/variable panels can drop to low power
     * refresh rates without discarding the user's preferred frame pacing setting.
     */
    fun releaseHighRefreshLock(surface: Surface?) {
        val lp = activity.window.attributes
        if (lp.preferredDisplayModeId != 0) {
            lp.preferredDisplayModeId = 0
            activity.window.attributes = lp
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            surface?.let { s ->
                runCatching {
                    s.setFrameRate(0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                }
            }
        }
    }

    fun release() {
        if (listenerRegistered) {
            runCatching { displayManager?.unregisterDisplayListener(displayListener) }
            listenerRegistered = false
        }
        observedEngine = null
    }

    private fun ensureListenerRegistered() {
        if (!listenerRegistered && displayManager != null) {
            displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
            listenerRegistered = true
        }
    }

    private fun currentDisplay(): Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display
    } else {
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay
    }
}
