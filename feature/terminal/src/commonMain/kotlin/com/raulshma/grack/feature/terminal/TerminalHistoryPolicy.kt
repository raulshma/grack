package com.raulshma.grack.feature.terminal

/**
 * Command history is stored oldest-first; the drawer shows the most recent match first.
 * Filtering is case-insensitive and never changes the recorded history itself.
 */
fun filterCommandHistory(history: List<String>, query: String): List<String> {
    val needle = query.trim().lowercase()
    val recentFirst = history.asReversed()
    return if (needle.isEmpty()) recentFirst else recentFirst.filter { it.lowercase().contains(needle) }
}
