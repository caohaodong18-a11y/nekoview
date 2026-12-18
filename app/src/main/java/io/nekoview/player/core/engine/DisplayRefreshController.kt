package io.nekoview.player.core.engine

import android.app.Activity
import android.os.Build
import android.view.Surface
import kotlin.math.abs

/**
 * Coordinates Android Display refresh-rate selection and Surface.setFrameRate hints
 * for judder-free integer-multiple playback (no frame interpolation).
 */
class DisplayRefreshController(private val activity: Activity) {

    fun apply(
        engine: PlayerEngine,
        target: FrameRateTarget,
        sourceFps: Double,
        surface: Surface?,
    ): Float {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }
        val modes = currentDisplay?.supportedModes?.toList().orEmpty()
        val curMode = currentDisplay?.mode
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
        if (targetHz != null) {
            val matchedMode = candidateModes.minByOrNull { abs(it.refreshRate - targetHz) }
            if (matchedMode != null) {
                lp.preferredDisplayModeId = matchedMode.modeId
                activity.window.attributes = lp
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface?.let { s ->
                    runCatching {
                        s.setFrameRate(targetHz, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
                    }
                }
            }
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
        }

        val actualHz = currentDisplay?.refreshRate ?: targetHz ?: 0f
        engine.applyFramePacing(target, plan, actualHz)
        return actualHz
    }
}
