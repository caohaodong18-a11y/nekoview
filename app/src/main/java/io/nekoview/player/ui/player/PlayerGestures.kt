package io.nekoview.player.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.ln

enum class DragMode { NONE, SEEK, BRIGHTNESS, VOLUME, PINCH_ZOOM, SPEED_BOOST }

@Composable
fun Modifier.playerTouchGestures(
    locked: Boolean,
    edgeGuardPx: Float,
    durationMs: Long,
    currentPositionMs: Long,
    currentZoomLog2: Double,
    resolveCurrentPositionMs: () -> Long = { currentPositionMs },
    onSingleTap: () -> Unit,
    onDoubleTapLeft: () -> Unit,
    onDoubleTapCenter: () -> Unit,
    onDoubleTapRight: () -> Unit,
    onSeekPreview: (targetMs: Long, deltaMs: Long) -> Unit,
    onSeekCommit: (targetMs: Long) -> Unit,
    onBrightnessDelta: (fractionDelta: Float) -> Unit,
    onVolumeDelta: (fractionDelta: Float) -> Unit,
    onZoomChange: (zoomLog2: Double) -> Unit,
    onGestureEnded: () -> Unit,
    onSpeedBoostStart: () -> Unit,
    onSpeedBoostLock: () -> Unit,
    onSpeedBoostEnd: (wasLocked: Boolean) -> Unit,
): Modifier {
    val lockedState by rememberUpdatedState(locked)
    val durationState by rememberUpdatedState(durationMs)
    val posState by rememberUpdatedState(currentPositionMs)
    val resolvePosState by rememberUpdatedState(resolveCurrentPositionMs)
    val zoomState by rememberUpdatedState(currentZoomLog2)
    val singleTapState by rememberUpdatedState(onSingleTap)
    val doubleTapLeftState by rememberUpdatedState(onDoubleTapLeft)
    val doubleTapCenterState by rememberUpdatedState(onDoubleTapCenter)
    val doubleTapRightState by rememberUpdatedState(onDoubleTapRight)
    val seekPreviewState by rememberUpdatedState(onSeekPreview)
    val seekCommitState by rememberUpdatedState(onSeekCommit)
    val brightnessDeltaState by rememberUpdatedState(onBrightnessDelta)
    val volumeDeltaState by rememberUpdatedState(onVolumeDelta)
    val zoomChangeState by rememberUpdatedState(onZoomChange)
    val gestureEndedState by rememberUpdatedState(onGestureEnded)
    val speedBoostStartState by rememberUpdatedState(onSpeedBoostStart)
    val speedBoostLockState by rememberUpdatedState(onSpeedBoostLock)
    val speedBoostEndState by rememberUpdatedState(onSpeedBoostEnd)

    // Shared flag bridging detectTapGestures' long-press trigger with the drag gesture loop.
    val longPressBoostActive = remember { AtomicBoolean(false) }

    return this
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { singleTapState() },
                onDoubleTap = { offset ->
                    if (lockedState) return@detectTapGestures
                    val third = size.width / 3f
                    when {
                        offset.x < third -> doubleTapLeftState()
                        offset.x > third * 2f -> doubleTapRightState()
                        else -> doubleTapCenterState()
                    }
                },
                onLongPress = { offset ->
                    if (lockedState) return@detectTapGestures
                    if (offset.x < edgeGuardPx || offset.x > size.width - edgeGuardPx) return@detectTapGestures
                    if (longPressBoostActive.compareAndSet(false, true)) {
                        speedBoostStartState()
                    }
                },
            )
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (lockedState) {
                    waitForUpOrCancellation()
                    return@awaitEachGesture
                }
                if (down.position.x < edgeGuardPx || down.position.x > size.width - edgeGuardPx) {
                    waitForUpOrCancellation()
                    return@awaitEachGesture
                }

                val touchSlop = viewConfiguration.touchSlop
                var mode = DragMode.NONE
                var totalDx = 0f
                var totalDy = 0f
                var startPos = posState
                var targetPos = posState
                var zoomLog2 = zoomState
                var boostLocked = false
                val isLeftSide = down.position.x < size.width / 2f

                while (true) {
                    val event = awaitPointerEvent()
                    val pressedChanges = event.changes.filter { it.pressed }
                    if (pressedChanges.isEmpty()) {
                        val wasBoosting = longPressBoostActive.getAndSet(false)
                        if (wasBoosting || mode == DragMode.SPEED_BOOST) {
                            speedBoostEndState(boostLocked)
                        }
                        when (mode) {
                            DragMode.SEEK -> seekCommitState(targetPos)
                            DragMode.BRIGHTNESS, DragMode.VOLUME, DragMode.PINCH_ZOOM -> gestureEndedState()
                            DragMode.NONE, DragMode.SPEED_BOOST -> Unit
                        }
                        break
                    }

                    // Once long-press 2x boost activates, stay exclusively in SPEED_BOOST mode
                    // so small finger jitters never hijack brightness/volume or leak 2x speed.
                    if (longPressBoostActive.get() && mode == DragMode.NONE) {
                        mode = DragMode.SPEED_BOOST
                        totalDy = 0f
                    }

                    // Multi-touch pinch-to-zoom takes priority seamlessly when not speed-boosting.
                    if (pressedChanges.size >= 2 && mode != DragMode.SPEED_BOOST) {
                        mode = DragMode.PINCH_ZOOM
                        val zoomFactor = event.calculateZoom()
                        if (zoomFactor != 1f && zoomFactor > 0f) {
                            val deltaLog2 = ln(zoomFactor.toDouble()) / ln(2.0)
                            zoomLog2 = (zoomLog2 + deltaLog2).coerceIn(-0.4, 2.0)
                            zoomChangeState(zoomLog2)
                            event.changes.forEach { it.consume() }
                        }
                        continue
                    }

                    val change = event.changes.firstOrNull { it.id == down.id } ?: continue
                    val dx = change.position.x - change.previousPosition.x
                    val dy = change.position.y - change.previousPosition.y
                    totalDx += dx
                    totalDy += dy

                    if (mode == DragMode.SPEED_BOOST) {
                        change.consume()
                        if (!boostLocked && totalDy < -touchSlop * 2.5f) {
                            boostLocked = true
                            speedBoostLockState()
                        }
                        continue
                    }

                    if (mode == DragMode.NONE) {
                        if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                            mode = DragMode.SEEK
                            startPos = resolvePosState()
                            targetPos = startPos
                        } else if (abs(totalDy) > touchSlop * 1.4f && abs(totalDy) > abs(totalDx)) {
                            mode = if (isLeftSide) DragMode.BRIGHTNESS else DragMode.VOLUME
                        }
                    }

                    when (mode) {
                        DragMode.SEEK -> {
                            change.consume()
                            val widthF = size.width.toFloat().coerceAtLeast(1f)
                            val deltaMs = ((totalDx / widthF) * 120_000f).toLong()
                            val maxDur = if (durationState > 0L) durationState else Long.MAX_VALUE
                            targetPos = (startPos + deltaMs).coerceIn(0L, maxDur)
                            seekPreviewState(targetPos, targetPos - startPos)
                        }
                        DragMode.BRIGHTNESS -> {
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            brightnessDeltaState((-dy / h) * 1.25f)
                        }
                        DragMode.VOLUME -> {
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            volumeDeltaState((-dy / h) * 1.25f)
                        }
                        DragMode.NONE, DragMode.PINCH_ZOOM, DragMode.SPEED_BOOST -> Unit
                    }
                }
            }
        }
}
