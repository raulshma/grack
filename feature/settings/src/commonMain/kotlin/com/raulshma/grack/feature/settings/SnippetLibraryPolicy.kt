package com.raulshma.grack.feature.settings

import com.raulshma.grack.core.model.Snippet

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
