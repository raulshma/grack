package com.raulshma.grack.feature.files

/**
 * Destructive file management may only operate on the exact absolute path the user saw.
 * `normalizeRemotePath` collapses `..` and repeated slashes, so accepting a non-canonical
 * input would audit one path and act on another.
 */
object RemoteManagePolicy {
    fun canonicalPath(raw: String): String? {
        val path = raw.trim().trimEnd('/')
        if (path.isEmpty() || path == "/") return null
        val normalized = normalizeRemotePath(path) ?: return null
        return normalized.takeIf { it == path && it != "/" }
    }

    /** Preserves input order, drops duplicates and reports every rejected raw input. */
    fun canonicalPaths(raw: List<String>): Pair<List<String>, List<String>> {
        val accepted = linkedMapOf<String, Unit>()
        val rejected = mutableListOf<String>()
        raw.forEach { value ->
            val canonical = canonicalPath(value)
            if (canonical == null) rejected += value else accepted[canonical] = Unit
        }
        return accepted.keys.toList() to rejected
    }
}
