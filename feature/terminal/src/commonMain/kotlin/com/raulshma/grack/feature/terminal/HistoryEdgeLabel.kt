package com.raulshma.grack.feature.terminal

/** History drawer edge label: a filtered slice is never presented as the whole history. */
internal fun historyEdgeLabel(visible: Int, total: Int): String = when {
    total < 0 || visible < 0 -> "Unknown history"
    visible == total -> "$total ${if (total == 1) "command" else "commands"}"
    else -> "$visible of $total commands"
}
