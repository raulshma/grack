package com.raulshma.grack.feature.terminal

/**
 * One honest line for a confirmed broadcast. Skipped targets are named instead of being
 * folded into a success count, so a partially delivered input is never reported as complete.
 */
fun deliverySummary(delivered: Int, skipped: Int): String = when {
    delivered == 0 && skipped == 0 -> "Nothing to send"
    skipped == 0 -> "$delivered ${if (delivered == 1) "target" else "targets"} received input"
    delivered == 0 -> "$skipped ${if (skipped == 1) "target was" else "targets were"} skipped"
    else -> "$delivered delivered · $skipped skipped"
}
