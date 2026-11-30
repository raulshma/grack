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
    val lines = logsText.lines().filter { regex.containsMatchIn(it) }
    return LogLineFilterResult.Filtered(lines, lines.joinToString("\n"))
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
    while (lines.size > 1 && lines.sumOf { it.length + 1 } - 1 > maxChars) {
        lines.removeAt(0)
    }
    return lines.joinToString("\n").takeLast(maxChars)
}
