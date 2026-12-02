package com.raulshma.grack.feature.files

import com.raulshma.grack.core.model.RemoteFileEntry

enum class RemoteFileSort(val label: String) {
    NAME("Name"),
    SIZE("Size"),
    MODIFIED("Modified"),
}

/** A malformed remote entry with a blank name still gets a usable, honest row label. */
fun remoteEntryDisplayName(name: String, fullPath: String): String =
    name.takeIf(String::isNotBlank)
        ?: fullPath.substringAfterLast('/').takeIf(String::isNotBlank)
        ?: "(unnamed entry)"

/** Every implemented sort is reachable from the explorer's pill group. */
fun visibleRemoteFileSortOptions(): List<RemoteFileSort> = RemoteFileSort.entries.toList()

data class RemotePathBreadcrumb(val label: String, val path: String)

/** The compact header shows only the directory the user is in; `/` renders as the root glyph. */
fun compactRemotePathLabel(path: String): String =
    normalizeRemotePath(path)?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: "/"

/** Normalizes an absolute POSIX path without allowing `..` to escape the remote root. */
fun normalizeRemotePath(raw: String): String? {
    val path = raw.trim()
    // Match safeTransferFileName: tabs, ESC and DEL are just as able to corrupt a remote
    // path or an audit line as NUL and newlines are.
    if (path.isEmpty() || !path.startsWith('/') || path.any { it.isISOControl() }) return null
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

/**
 * Validation for a new folder name or a rename target: one usable path segment — no `/`
 * (that would escape into another directory), no `.` / `..` entries, no empty or
 * control/newline names. Returns the user-facing reason, or null when the name is fine.
 */
fun remoteEntryNameError(name: String): String? = when {
    name.isBlank() -> "Enter a name"
    name == "." || name == ".." -> "\"$name\" is not a usable name"
    name.contains('/') || name.contains('\\') -> "A name cannot contain \"/\" or \"\\\""
    name.any { it.isISOControl() } -> "A name cannot contain control characters"
    else -> null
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

/** Pasted explorer queries are normalized once; an explicit query still finds dotfiles. */
internal fun normalizeRemoteQuery(raw: String): String = raw.trim().lowercase()

/** Directories stay above files; the selected sort applies within each group. */
fun filterAndSortRemoteFiles(
    files: List<RemoteFileEntry>,
    query: String,
    sort: RemoteFileSort,
    /** Dotfiles are hidden only on request; an explicit search for one still finds it. */
    showHidden: Boolean = true,
    /** Known recursive on-disk sizes for folders; a folder with no value sorts last by size. */
    folderSizeBytes: (RemoteFileEntry) -> Long? = { null },
): List<RemoteFileEntry> {
    val needle = normalizeRemoteQuery(query)
    return files
        .filter {
            (showHidden || needle.isNotEmpty() || !it.name.startsWith(".")) &&
                (needle.isEmpty() || it.name.lowercase().contains(needle) || it.fullPath.lowercase().contains(needle))
        }
        .sortedWith(
            compareBy<RemoteFileEntry> { if (it.isDirectory) 0 else 1 }.then(
                when (sort) {
                    RemoteFileSort.NAME -> compareBy { it.name.lowercase() }
                    RemoteFileSort.SIZE -> compareByDescending<RemoteFileEntry> {
                        if (it.isDirectory) folderSizeBytes(it) ?: -1L else it.sizeBytes
                    }.thenBy { it.name.lowercase() }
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

/** Time window (ms) during which a second system Back at the starting folder exits Files. */
internal const val DOUBLE_BACK_EXIT_WINDOW_MS: Long = 2_000L

/**
 * In-session folder navigation stack for a single node inside Files.
 * The first entry is the starting directory; browsing pushes visited paths, while tapping Up
 * back to the immediately previous directory collapses the round-trip so reaching the start
 * naturally hands off to double-back exit.
 */
internal fun pushRemotePathHistory(
    history: List<String>,
    targetPath: String,
    isParentStep: Boolean = false,
): List<String> {
    val normalized = normalizeRemotePath(targetPath) ?: return history
    if (history.isEmpty()) return listOf(normalized)
    if (history.last() == normalized) return history
    if (isParentStep && history.size >= 2 && history[history.lastIndex - 1] == normalized) {
        return history.dropLast(1)
    }
    return history + normalized
}

internal data class RemotePathBackStep(
    val nextHistory: List<String>,
    val navigateToPath: String?,
)

/** Pops back to the previous browsed directory, or returns `navigateToPath = null` at the start. */
internal fun popRemotePathHistory(history: List<String>): RemotePathBackStep =
    if (history.size > 1) {
        val popped = history.dropLast(1)
        RemotePathBackStep(popped, popped.last())
    } else {
        RemotePathBackStep(history, null)
    }
