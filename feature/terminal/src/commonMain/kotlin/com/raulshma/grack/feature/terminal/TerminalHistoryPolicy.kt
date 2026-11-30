package com.raulshma.grack.feature.terminal

/** History drawer footer: makes clear when a query is hiding older commands. */
fun historyResultSummary(visible: Int, total: Int): String = if (visible == total) {
    "$total ${if (total == 1) "command" else "commands"}"
} else {
    "$visible of $total commands"
}

/**
 * Command history is stored oldest-first; the drawer shows the most recent match first.
 * Filtering is case-insensitive and never changes the recorded history itself.
 */
fun filterCommandHistory(history: List<String>, query: String): List<String> {
    val needle = query.trim().lowercase()
    // asReversed() is a live view over the caller's list; snapshots keep the drawer stable
    // while a new command is appended during a session.
    val recentFirst = history.asReversed().toList()
    return if (needle.isEmpty()) recentFirst else recentFirst.filter { it.lowercase().contains(needle) }
}
