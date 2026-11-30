package com.raulshma.grack.feature.settings

import com.raulshma.grack.core.model.Snippet

/** Library header count: a search result is never presented as the whole saved library. */
fun snippetResultSummary(visible: Int, total: Int): String = if (visible == total) {
    "$total ${if (total == 1) "runbook" else "runbooks"}"
} else {
    "$visible of $total runbooks"
}

/**
 * Searches the runbook library by name, description, command template and target tags. The
 * stored sort order is preserved; filtering never reorders or mutates saved snippets.
 */
fun filterSnippets(snippets: List<Snippet>, query: String): List<Snippet> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return snippets
    return snippets.filter { snippet ->
        snippet.name.lowercase().contains(needle) ||
            snippet.description.lowercase().contains(needle) ||
            snippet.commandTemplate.lowercase().contains(needle) ||
            snippet.targetTags.any { it.lowercase().contains(needle) }
    }
}
