package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.RemoteFileEntry

enum class RemoteFileSort(val label: String) {
    NAME("Name"),
    SIZE("Size"),
    MODIFIED("Modified"),
}

data class RemotePathBreadcrumb(val label: String, val path: String)

/** Normalizes an absolute POSIX path without allowing `..` to escape the remote root. */
fun normalizeRemotePath(raw: String): String? {
    val path = raw.trim()
    if (path.isEmpty() || !path.startsWith('/') || path.any { it == '\u0000' || it == '\n' || it == '\r' }) return null
    val segments = mutableListOf<String>()
    path.split('/').forEach { segment ->
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
            else -> segments += segment
        }
    }
    return "/" + segments.joinToString("/")
}

fun parentRemotePath(path: String): String {
    val normalized = normalizeRemotePath(path) ?: "/"
    if (normalized == "/") return "/"
    return normalized.substringBeforeLast('/').ifEmpty { "/" }
}

fun remotePathBreadcrumbs(path: String): List<RemotePathBreadcrumb> {
    val normalized = normalizeRemotePath(path) ?: "/"
    val result = mutableListOf(RemotePathBreadcrumb("/", "/"))
    var current = ""
    normalized.split('/').filter { it.isNotEmpty() }.forEach { segment ->
        current += "/$segment"
        result += RemotePathBreadcrumb(segment, current)
    }
    return result
}

/** Directories stay above files; the selected sort applies within each group. */
fun filterAndSortRemoteFiles(
    files: List<RemoteFileEntry>,
    query: String,
    sort: RemoteFileSort,
): List<RemoteFileEntry> {
    val needle = query.trim().lowercase()
    return files
        .filter { needle.isEmpty() || it.name.lowercase().contains(needle) || it.fullPath.lowercase().contains(needle) }
        .sortedWith(
            compareBy<RemoteFileEntry> { if (it.isDirectory) 0 else 1 }.then(
                when (sort) {
                    RemoteFileSort.NAME -> compareBy { it.name.lowercase() }
                    RemoteFileSort.SIZE -> compareByDescending<RemoteFileEntry> { it.sizeBytes }
                        .thenBy { it.name.lowercase() }
                    RemoteFileSort.MODIFIED -> compareByDescending<RemoteFileEntry> { it.modifiedEpochSec }
                        .thenBy { it.name.lowercase() }
                },
            ),
        )
}

fun isRemoteFilePermissionError(message: String?): Boolean {
    val lower = message.orEmpty().lowercase()
    return "permission denied" in lower || "access denied" in lower || "eacces" in lower ||
        "operation not permitted" in lower
}
