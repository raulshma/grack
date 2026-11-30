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

/**
 * Two sources in different directories can share a basename. Mapping both into one directory
 * would silently overwrite the first; report the duplicate destination before any gate opens.
 */
data class MoveTargetPlan(val targets: List<Pair<String, String>>, val duplicateNames: Set<String>)

fun planMoveTargets(paths: List<String>, directory: String): MoveTargetPlan {
    val targets = paths.map { it to remotePathForUpload(directory, it.substringAfterLast('/')) }
    val counts = targets.groupingBy { it.second }.eachCount()
    return MoveTargetPlan(
        targets = targets,
        duplicateNames = counts.filterValues { it > 1 }.keys.toSet(),
    )
}
