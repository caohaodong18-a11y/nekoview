package io.nekoview.player.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

enum class DragMode { NONE, SEEK, BRIGHTNESS, VOLUME }

@Composable
fun Modifier.playerTouchGestures(
    locked: Boolean,
    edgeGuardPx: Float,
    durationMs: Long,
    currentPositionMs: Long,
    onSingleTap: () -> Unit,
    onDoubleTapLeft: () -> Unit,
    onDoubleTapCenter: () -> Unit,
    onDoubleTapRight: () -> Unit,
    onSeekPreview: (targetMs: Long, deltaMs: Long) -> Unit,
    onSeekCommit: (targetMs: Long) -> Unit,
    onBrightnessDelta: (fractionDelta: Float) -> Unit,
    onVolumeDelta: (fractionDelta: Float) -> Unit,
    onGestureEnded: () -> Unit,
    onSpeedBoostStart: () -> Unit,
    onSpeedBoostLock: () -> Unit,
    onSpeedBoostEnd: (wasLocked: Boolean) -> Unit,
): Modifier {
    val lockedState by rememberUpdatedState(locked)
    val durationState by rememberUpdatedState(durationMs)
    val posState by rememberUpdatedState(currentPositionMs)

    return this
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { onSingleTap() },
                onDoubleTap = { offset ->
                    if (lockedState) return@detectTapGestures
                    val third = size.width / 3f
                    when {
                        offset.x < third -> onDoubleTapLeft()
                        offset.x > third * 2f -> onDoubleTapRight()
                        else -> onDoubleTapCenter()
                    }
                },
                onLongPress = { offset ->
                    if (lockedState) return@detectTapGestures
                    if (offset.x < edgeGuardPx || offset.x > size.width - edgeGuardPx) return@detectTapGestures
                    onSpeedBoostStart()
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
                // Respect system back/home gesture edges on tablets & phones.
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
                var boostLocked = false
                val isLeftSide = down.position.x < size.width / 2f

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null || !change.pressed) {
                        when (mode) {
                            DragMode.SEEK -> onSeekCommit(targetPos)
                            DragMode.BRIGHTNESS, DragMode.VOLUME -> onGestureEnded()
                            DragMode.NONE -> onSpeedBoostEnd(boostLocked)
                        }
                        break
                    }

                    val dx = change.position.x - change.previousPosition.x
                    val dy = change.position.y - change.previousPosition.y
                    totalDx += dx
                    totalDy += dy

                    if (mode == DragMode.NONE) {
                        if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                            mode = DragMode.SEEK
                            startPos = posState
                            targetPos = startPos
                        } else if (abs(totalDy) > touchSlop * 1.4f && abs(totalDy) > abs(totalDx)) {
                            // If holding long-press speed boost, swiping upward locks 2x speed.
                            if (totalDy < -touchSlop * 3f) {
                                boostLocked = true
                                onSpeedBoostLock()
                            }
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
                            onSeekPreview(targetPos, targetPos - startPos)
                        }
                        DragMode.BRIGHTNESS -> {
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            onBrightnessDelta((-dy / h) * 1.25f)
                        }
                        DragMode.VOLUME -> {
                            change.consume()
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            onVolumeDelta((-dy / h) * 1.25f)
                        }
                        DragMode.NONE -> Unit
                    }
                }
            }
        }
}
