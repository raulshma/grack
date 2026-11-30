package com.raulshma.grack.feature.containers

/**
 * The outcome of filtering the logs sheet. An invalid regular expression is reported, not
 * silently downgraded to a substring search that shows "no lines" or misleading matches.
 */
sealed interface LogLineFilterResult {
    data class Filtered(val lines: List<String>, val text: String) : LogLineFilterResult
    data class InvalidPattern(val pattern: String, val reason: String, val text: String) : LogLineFilterResult
}

fun filterLogLinesDetailed(
    logsText: String,
    query: String,
    regexEnabled: Boolean,
): LogLineFilterResult {
    if (query.isBlank()) return LogLineFilterResult.Filtered(logsText.lines(), logsText)
    if (!regexEnabled) {
        val lines = logsText.lines().filter { it.contains(query, ignoreCase = true) }
        return LogLineFilterResult.Filtered(lines, lines.joinToString("\n"))
    }
    val regex = runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull()
        ?: return LogLineFilterResult.InvalidPattern(
            pattern = query,
            reason = "Invalid regular expression: $query",
            text = logsText,
        )
    // Matching itself can throw for pathological patterns; report that as an invalid pattern
    // instead of letting it escape into composition.
    val lines = runCatching { logsText.lines().filter { regex.containsMatchIn(it) } }.getOrNull()
        ?: return LogLineFilterResult.InvalidPattern(
            pattern = query,
            reason = "Invalid regular expression: $query",
            text = logsText,
        )
    return LogLineFilterResult.Filtered(lines, lines.joinToString("\n"))
}

/**
 * Overlapping actions on one container are independent: a Set would clear the spinner when
 * the first finishes while the second is still on the wire. Count them instead.
 */
internal fun beginContainerTransition(counts: Map<String, Int>, id: String): Map<String, Int> =
    counts + (id to (counts[id] ?: 0) + 1)

internal fun endContainerTransition(counts: Map<String, Int>, id: String): Map<String, Int> {
    val remaining = (counts[id] ?: 0) - 1
    return if (remaining <= 0) counts - id else counts + (id to remaining)
}

/** Sentinels used while a fresh log load is pending; none of them are real container output. */
internal val CONTAINER_LOG_PLACEHOLDERS = setOf("(no log output)", "(logs unavailable)")

fun isContainerLogsPlaceholder(text: String): Boolean = text.trim() in CONTAINER_LOG_PLACEHOLDERS

/**
 * A blank *filtered* result is not proof that the container produced no logs; it means no
 * line matched the current query. Keep those two states distinguishable.
 */
fun logDisplayText(shownLines: String, hasQuery: Boolean): String = when {
    shownLines.isNotBlank() -> shownLines
    hasQuery -> "No lines match the current filter"
    else -> "(no log output)"
}

/**
 * Appends a follow-log chunk without cutting a line in half or copying an ever-growing string
 * more often than needed. Oversized single lines keep only their tail, never more than
 * [maxChars].
 */
fun appendLogChunk(existing: String, chunk: String, maxChars: Int): String {
    if (maxChars <= 0) return ""
    if (chunk.isEmpty()) return existing.takeLast(maxChars)
    val combined = existing + chunk
    if (combined.length <= maxChars) return combined
    val lines = combined.lines().toMutableList()
    // Track the joined length instead of re-summing every line on each removal: a long
    // follow log used to do O(n^2) work on every chunk while keeping the exact same rows.
    var joinedLength = lines.sumOf { it.length + 1 } - 1
    while (lines.size > 1 && joinedLength > maxChars) {
        joinedLength -= lines[0].length + 1
        lines.removeAt(0)
    }
    return lines.joinToString("\n").takeLast(maxChars)
}
