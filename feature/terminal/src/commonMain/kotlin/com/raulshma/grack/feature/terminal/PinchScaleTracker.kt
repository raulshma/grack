package com.raulshma.grack.feature.terminal

import kotlin.math.hypot

/** A pointer position in the observer's coordinate space. */
data class PinchPoint(val x: Float, val y: Float)

/**
 * Pure gesture math for [Modifier.terminalPinchZoom]. A stale distance after a finger lifts
 * would multiply a fresh two-finger move by an unrelated previous distance — a false zoom
 * spike — so every frames-with-<2-pointers boundary starts a new tracking window.
 */
class PinchScaleTracker {
    var accumulatedScale: Float = 1f
        private set

    private var previousDistance = 0f
    private var tracking = false

    /** Returns the settled scale exactly once, when all pointers are released. */
    fun onFrame(pointerPositions: List<PinchPoint>, allReleased: Boolean): Float? {
        if (pointerPositions.size >= 2) {
            val distance = hypot(
                pointerPositions[0].x - pointerPositions[1].x,
                pointerPositions[0].y - pointerPositions[1].y,
            )
            if (!tracking) {
                tracking = true
                accumulatedScale = 1f
                previousDistance = 0f
            }
            if (previousDistance > 0f && distance > 0f) {
                accumulatedScale *= distance / previousDistance
            }
            previousDistance = distance
        } else {
            // A 2 -> 1 -> 2 sequence must not reuse a distance from the released finger.
            tracking = false
            previousDistance = 0f
        }
        if (allReleased) {
            val settled = accumulatedScale
            reset()
            if (TerminalFontSizePolicy.isMeaningfulPinch(settled)) return settled
        }
        return null
    }

    fun reset() {
        accumulatedScale = 1f
        previousDistance = 0f
        tracking = false
    }
}
