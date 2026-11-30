package com.raulshma.grack.feature.files

import com.raulshma.grack.core.model.RemoteFileEntry
import org.junit.Assert.assertEquals
import org.junit.Test

/** Host-run companion to the commonTest policy cases so the gate pins dotfile visibility. */
class RemoteExplorerHiddenTest {
    private fun entry(name: String, directory: Boolean = false) = RemoteFileEntry(
        name = name,
        fullPath = "/srv/$name",
        isDirectory = directory,
        sizeBytes = 1L,
        permissions = "-rw-r--r--",
        modifiedEpochSec = 0L,
    )

    @Test
    fun hiddenModeOmitsDotfilesButAnExplicitSearchStillFindsOne() {
        val files = listOf(entry(".env"), entry("app.log"), entry(".config", directory = true))
        assertEquals(
            listOf("app.log"),
            filterAndSortRemoteFiles(files, "", RemoteFileSort.NAME, showHidden = false).map { it.name },
        )
        assertEquals(
            listOf(".env"),
            filterAndSortRemoteFiles(files, ".env", RemoteFileSort.NAME, showHidden = false).map { it.name },
        )
        assertEquals(3, filterAndSortRemoteFiles(files, "", RemoteFileSort.NAME).size)
    }
}
