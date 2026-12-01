package com.raulshma.grack.feature.settings

import com.raulshma.grack.core.model.Snippet
import org.junit.Assert.assertEquals
import org.junit.Test

class SnippetLibraryPolicyTest {
    private fun snippet(id: String, name: String, command: String, description: String = "", tags: List<String> = emptyList()) =
        Snippet(
            id = id,
            name = name,
            description = description,
            commandTemplate = command,
            targetTags = tags,
            sortOrder = id.hashCode(),
        )

    private val library = listOf(
        snippet("a", "Restart web", "systemctl restart nginx", tags = listOf("web")),
        snippet("b", "Tail logs", "journalctl -u nginx -f", description = "Follow the reverse proxy"),
        snippet("c", "Backup", "bash /opt/backup.sh", tags = listOf("nightly", "db")),
    )

    @Test
    fun blankQueryReturnsTheStoredOrderUnchanged() {
        assertEquals(library, filterSnippets(library, ""))
        assertEquals(library, filterSnippets(library, "   "))
    }

    @Test
    fun pastedLibraryQueriesAreNormalizedOnce() {
        assertEquals("journalctl", normalizeLibraryQuery("  JOURNALCTL  "))
        assertEquals("", normalizeLibraryQuery(" \t "))
        assertEquals(
            filterSnippets(library, "NGINX"),
            filterSnippets(library, " nginx "),
        )
    }

    @Test
    fun libraryHeaderCountsTheVisibleSliceAndTheTotal() {
        assertEquals("0 runbooks", snippetResultSummary(0, 0))
        assertEquals("1 runbook", snippetResultSummary(1, 1))
        assertEquals("3 runbooks", snippetResultSummary(3, 3))
        assertEquals("1 of 3 runbooks", snippetResultSummary(1, 3))
        assertEquals("2 of 3 runbooks", snippetResultSummary(filterSnippets(library, "nginx").size, library.size))
    }

    @Test
    fun searchMatchesNameDescriptionCommandAndTags() {
        assertEquals(listOf("a"), filterSnippets(library, "RESTART").map { it.id })
        assertEquals(listOf("b"), filterSnippets(library, "reverse proxy").map { it.id })
        assertEquals(listOf("b"), filterSnippets(library, "journalctl").map { it.id })
        assertEquals(listOf("a"), filterSnippets(library, "web").map { it.id })
        assertEquals(listOf("c"), filterSnippets(library, "db").map { it.id })
        assertEquals(emptyList<Snippet>(), filterSnippets(library, "does-not-exist"))
    }
}
