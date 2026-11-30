package com.raulshma.grack.feature.terminal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.hypot

/**
 * Pinch-to-zoom observer for the terminal surface (Phase F).
 *
 * Why not `Modifier.transformable` / `detectTransformGestures`: the ConnectBot emulator
 * view inside [TerminalSurface] owns the surface's gestures — single-pointer drags scroll
 * the scrollback (with fling), and a multi-touch pinch runs its own transient visual zoom
 * that resets on release without changing the font size. A competing transform handler
 * would fight the scroll and double-scale the pinch. This observer instead never consumes
 * anything: it watches the same pointer stream from the parent, only reacts while two or
 * more pointers are pressed (a drag-scroll never reaches this state), accumulates the
 * pinch scale from the inter-pointer distance, and reports it once, when all pointers are
 * released — at which point the emulator's transient zoom resets to 1x and the reported
 * scale is "baked in" as the new font size via [TerminalFontSizePolicy].
 */
fun Modifier.terminalPinchZoom(onPinchSettled: (scale: Float) -> Unit): Modifier =
    then(
        // Keyed on the callback: the detector restarts only when the caller's lambda
        // identity changes (the screen passes a stable capture of the ViewModel).
        Modifier.pointerInput(onPinchSettled) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var tracking = false
                var previousDistance = 0f
                var accumulatedScale = 1f
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        val distance = pressed[0].position.distanceTo(pressed[1].position)
                        when {
                            !tracking -> {
                                tracking = true
                                accumulatedScale = 1f
                            }
                            previousDistance > 0f && distance > 0f -> accumulatedScale *= distance / previousDistance
                        }
                        previousDistance = distance
                    }
                    if (event.changes.all { !it.pressed }) break
                }
                if (tracking && accumulatedScale != 1f) {
                    onPinchSettled(accumulatedScale)
                }
            }
        },
    )

private fun Offset.distanceTo(other: Offset): Float = hypot(x - other.x, y - other.y)
