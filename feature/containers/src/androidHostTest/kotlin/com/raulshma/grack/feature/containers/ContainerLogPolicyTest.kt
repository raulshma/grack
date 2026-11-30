package com.raulshma.grack.feature.containers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Log-sheet filtering and bounded follow-buffer behaviour. */
class ContainerLogPolicyTest {

    private val logs = "INFO started\nWARN disk 91%\nINFO stopped"

    @Test
    fun blankQueryKeepsEveryLine() {
        val result = filterLogLinesDetailed(logs, "   ", regexEnabled = true)
        assertTrue(result is LogLineFilterResult.Filtered)
        assertEquals(logs.lines(), (result as LogLineFilterResult.Filtered).lines)
    }

    @Test
    fun plainSearchIsCaseInsensitive() {
        val result = filterLogLinesDetailed(logs, "warn", regexEnabled = false) as LogLineFilterResult.Filtered
        assertEquals(listOf("WARN disk 91%"), result.lines)
    }

    @Test
    fun overlappingContainerActionsKeepTheirSpinnerUntilTheLastOneEnds() {
        val first = beginContainerTransition(emptyMap(), "web")
        val second = beginContainerTransition(first, "web")
        assertEquals(2, second["web"])
        val afterFirst = endContainerTransition(second, "web")
        assertEquals(setOf("web"), afterFirst.keys)
        assertEquals(emptyMap<String, Int>(), endContainerTransition(afterFirst, "web"))
    }

    @Test
    fun aFilteredEmptyLogIsNotReportedAsNoOutput() {
        assertEquals("real output", logDisplayText("real output", hasQuery = false))
        assertEquals("(no log output)", logDisplayText("", hasQuery = false))
        assertEquals("No lines match the current filter", logDisplayText("", hasQuery = true))
        assertTrue(isContainerLogsPlaceholder("(logs unavailable)"))
        assertTrue(isContainerLogsPlaceholder(" (no log output) "))
        assertFalse(isContainerLogsPlaceholder("INFO started"))
    }

    @Test
    fun regexSearchIsCaseInsensitiveAndReportsInvalidPatterns() {
        val matched = filterLogLinesDetailed(logs, "INFO .*ed", regexEnabled = true) as LogLineFilterResult.Filtered
        assertEquals(listOf("INFO started", "INFO stopped"), matched.lines)

        val invalid = filterLogLinesDetailed(logs, "[", regexEnabled = true)
        assertTrue(invalid is LogLineFilterResult.InvalidPattern)
        assertEquals(logs, (invalid as LogLineFilterResult.InvalidPattern).text)
        assertEquals("[", invalid.pattern)
    }

    @Test
    fun appendKeepsWholeLinesAndRespectsTheCap() {
        assertEquals("a\nb", appendLogChunk("a", "\nb", 10))
        assertEquals("c", appendLogChunk("a\nb", "\nc", 2))
        assertEquals("abcxyz", appendLogChunk("abc", "xyz", 6))
        assertEquals("xyz", appendLogChunk("abc", "xyz", 3))
        // Many short lines: the running-length path must drop exactly the same rows as before.
        assertEquals(
            "line-8\nline-9",
            appendLogChunk((1..8).joinToString("\n") { "line-$it" }, "\nline-9", 18),
        )
        assertEquals("unchanged", appendLogChunk("unchanged", "", 100))
    }

    @Test
    fun anOversizedSingleLineKeepsOnlyItsTail() {
        val result = appendLogChunk("", "0123456789", 5)
        assertEquals("56789", result)
        assertTrue(result.length <= 5)
    }

    @Test
    fun aNonPositiveCapIsEmpty() {
        assertEquals("", appendLogChunk("old", "new", 0))
    }
}
