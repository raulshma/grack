package com.raulshma.grack.feature.terminal

import com.raulshma.grack.core.model.TERMINAL_FONT_MAX_SP
import com.raulshma.grack.core.model.TERMINAL_FONT_MIN_SP
import kotlin.math.abs

/**
 * Pure pinch-to-zoom font-size policy (Phase F). The terminal emulator view renders
 * scrollback drags with single-pointer gestures and reserves multi-touch pinch for its own
 * transient visual zoom, which resets on release — the host observes the pinch, and on
 * release applies the accumulated scale to the font size in one step ("bakes the zoom
 * in"). Bounds come from the persisted preference bounds so a pinch can never leave the
 * value the Settings slider and backup validation accept.
 */
object TerminalFontSizePolicy {

    /**
     * Applies a pinch [scale] to [currentSp] within [TERMINAL_FONT_MIN_SP]..[TERMINAL_FONT_MAX_SP].
     * A scale of 1 (or smaller) leaves the size unchanged.
     */
    fun fontSizeFromScale(currentSp: Float, scale: Float): Float =
        (currentSp * scale).coerceIn(TERMINAL_FONT_MIN_SP, TERMINAL_FONT_MAX_SP)

    /**
     * A settled pinch commits to preferences only when it moved the size by at least
     * [COMMIT_EPSILON_SP]: sub-0.5 sp jitters from an imperfect two-finger release would
     * otherwise churn a DataStore write every gesture.
     */
    const val COMMIT_EPSILON_SP: Float = 0.5f

    fun shouldCommit(pendingSp: Float, committedSp: Float): Boolean =
        abs(pendingSp - committedSp) >= COMMIT_EPSILON_SP

    /**
     * Quiet period after the last settled pinch before the final value is written to
     * preferences; rapid successive pinches coalesce into one write.
     */
    const val PREFERENCES_WRITE_DEBOUNCE_MS: Long = 700L
}
