package com.raulshma.grack.feature.files

import com.raulshma.grack.core.model.RemoteFileEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteExplorerPolicyTest {

    private fun entry(name: String, size: Long = 1L, modified: Long = 0L, directory: Boolean = false) =
        RemoteFileEntry(
            name = name,
            fullPath = if (name.startsWith("/")) name else "/srv/$name",
            isDirectory = directory,
            sizeBytes = size,
            permissions = "-rw-r--r--",
            modifiedEpochSec = modified,
        )

    @Test
    fun normalizeRejectsRelativeAndControlPaths() {
        assertEquals("/", normalizeRemotePath("/"))
        assertEquals("/srv/app", normalizeRemotePath("/srv//app/"))
        assertNull(normalizeRemotePath("srv/app"))
        assertNull(normalizeRemotePath("/srv/app\nchild"))
        assertNull(normalizeRemotePath("/srv/app\u0000"))
        // Tabs, ESC and DEL must not survive into a remote path or an audit line.
        assertNull(normalizeRemotePath("/srv/app\tchild"))
        assertNull(normalizeRemotePath("/srv/app\u001b[31m"))
        assertNull(normalizeRemotePath("/srv/app\u007f"))
        assertEquals(RemoteFileSort.entries.toList(), visibleRemoteFileSortOptions())
    }

    @Test
    fun pastedExplorerQueriesAreNormalizedOnce() {
        assertEquals("notes.txt", normalizeRemoteQuery("  NOTES.TXT  "))
        assertEquals("", normalizeRemoteQuery(" \t "))
        val files = listOf(entry("notes.txt"), entry("app.log"))
        assertEquals(
            filterAndSortRemoteFiles(files, "NOTES", RemoteFileSort.NAME),
            filterAndSortRemoteFiles(files, " notes ", RemoteFileSort.NAME),
        )
    }

    @Test
    fun aBlankNameNeverRendersAsAnEmptyRow() {
        assertEquals("file.txt", remoteEntryDisplayName("file.txt", "/srv/file.txt"))
        assertEquals("file.txt", remoteEntryDisplayName("  ", "/srv/file.txt"))
        assertEquals("(unnamed entry)", remoteEntryDisplayName("", "/"))
    }

    @Test
    fun entryNamesRejectEveryControlCharacter() {
        assertEquals("A name cannot contain control characters", remoteEntryNameError("a\tb"))
        assertEquals("A name cannot contain control characters", remoteEntryNameError("a\u001b[0m"))
        assertEquals("A name cannot contain control characters", remoteEntryNameError("a\u007f"))
        assertEquals(null, remoteEntryNameError("a normal name.txt"))
        assertEquals(
            "A name cannot contain \"/\" or \"\\\"",
            remoteEntryNameError("a\\b"),
        )
    }

    @Test
    fun normalizeNeverEscapesTheRemoteRoot() {
        assertEquals("/", normalizeRemotePath("/../../.."))
        assertEquals("/srv", normalizeRemotePath("/srv/logs/.."))
    }

    @Test
    fun breadcrumbsAndParentStayAbsolute() {
        assertEquals("/", parentRemotePath("/"))
        assertEquals("/", parentRemotePath("/srv"))
        assertEquals("/srv", parentRemotePath("/srv/logs"))
        assertEquals(listOf("/"), remotePathBreadcrumbs("/").map { it.path })
        assertEquals(listOf("/", "/srv", "/srv/logs"), remotePathBreadcrumbs("/srv/logs").map { it.path })
    }

    @Test
    fun compactLabelShowsOnlyTheCurrentDirectory() {
        assertEquals("/", compactRemotePathLabel("/"))
        assertEquals("logs", compactRemotePathLabel("/srv/logs"))
        assertEquals("logs", compactRemotePathLabel("/srv/logs/"))
        assertEquals("logs", compactRemotePathLabel("/srv/logs/../logs"))
    }

    @Test
    fun sizeSortUsesComputedFolderSizesAndPutsUnknownFoldersLast() {
        val big = entry("big", directory = true, size = 4096L)
        val small = entry("small", directory = true, size = 4096L)
        val unknown = entry("unknown", directory = true, size = 4096L)
        val file = entry("file.txt", size = 50L)
        val known = mapOf(big.fullPath to 10_000L, small.fullPath to 1_000L)
        assertEquals(
            listOf("big", "small", "unknown", "file.txt"),
            filterAndSortRemoteFiles(listOf(small, unknown, file, big), "", RemoteFileSort.SIZE) {
                known[it.fullPath]
            }.map { it.name },
        )
    }

    @Test
    fun directoriesSortAboveFilesAndFilterMatchesPath() {
        val files = listOf(entry("z.txt", size = 100L), entry("a.bin", size = 10L), entry("config", directory = true))
        assertEquals(
            listOf("config", "a.bin", "z.txt"),
            filterAndSortRemoteFiles(files, "", RemoteFileSort.NAME).map { it.name },
        )
        assertEquals(
            listOf("config", "z.txt", "a.bin"),
            filterAndSortRemoteFiles(files, "", RemoteFileSort.SIZE).map { it.name },
        )
        assertEquals(1, filterAndSortRemoteFiles(files, "/srv/a.bin", RemoteFileSort.NAME).size)
    }

    @Test
    fun hiddenEntriesAreOmittedUnlessShownOrExplicitlySearched() {
        val files = listOf(entry(".env"), entry("app.log"), entry(".config", directory = true))
        assertEquals(
            listOf("app.log"),
            filterAndSortRemoteFiles(files, "", RemoteFileSort.NAME, showHidden = false).map { it.name },
        )
        assertEquals(
            setOf(".env", "app.log", ".config"),
            filterAndSortRemoteFiles(files, "", RemoteFileSort.NAME).map { it.name }.toSet(),
        )
        // An explicit search still reaches a dotfile while hidden mode is off.
        assertEquals(
            listOf(".env"),
            filterAndSortRemoteFiles(files, ".env", RemoteFileSort.NAME, showHidden = false).map { it.name },
        )
    }

    @Test
    fun permissionErrorsAreRecognizedOnlyForAccessFailures() {
        assertTrue(isRemoteFilePermissionError("Permission denied"))
        assertTrue(isRemoteFilePermissionError("EACCES"))
        assertTrue(isRemoteFilePermissionError("Operation not permitted"))
        assertFalse(isRemoteFilePermissionError("No such file"))
        assertFalse(isRemoteFilePermissionError(null))
    }

    @Test
    fun entryNamesRejectSlashesDotEntriesAndBlanks() {
        assertNull(remoteEntryNameError("backups"))
        assertNull(remoteEntryNameError("my folder"))
        // Blank, dot entries and path separators can never be a single usable segment.
        assertTrue(remoteEntryNameError("") != null)
        assertTrue(remoteEntryNameError("  ") != null)
        assertTrue(remoteEntryNameError(".") != null)
        assertTrue(remoteEntryNameError("..") != null)
        assertTrue(remoteEntryNameError("a/b") != null)
        assertTrue(remoteEntryNameError("line\nbreak") != null)
    }

    @Test
    fun pathBackHistoryTracksBrowsedPathsAndStopsAtStart() {
        var history = listOf("/home/tester")
        history = pushRemotePathHistory(history, "/home/tester/app")
        history = pushRemotePathHistory(history, "/var/log")
        // Repeating the current directory is a no-op.
        history = pushRemotePathHistory(history, "/var/log")
        assertEquals(listOf("/home/tester", "/home/tester/app", "/var/log"), history)

        val step1 = popRemotePathHistory(history)
        assertEquals("/home/tester/app", step1.navigateToPath)
        history = step1.nextHistory

        val step2 = popRemotePathHistory(history)
        assertEquals("/home/tester", step2.navigateToPath)
        history = step2.nextHistory

        val atStart = popRemotePathHistory(history)
        assertNull(atStart.navigateToPath)
        assertEquals(listOf("/home/tester"), atStart.nextHistory)
    }

    @Test
    fun parentStepCollapsesImmediateRoundTripBackToStart() {
        var history = listOf("/")
        history = pushRemotePathHistory(history, "/etc")
        assertEquals(listOf("/", "/etc"), history)

        // Using the Up arrow from /etc back to / lands back at the start stack without duplicating /.
        history = pushRemotePathHistory(history, "/", isParentStep = true)
        assertEquals(listOf("/"), history)
        assertNull(popRemotePathHistory(history).navigateToPath)
    }
}
