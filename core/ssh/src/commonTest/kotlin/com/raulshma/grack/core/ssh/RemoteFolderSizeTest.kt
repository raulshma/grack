package com.raulshma.grack.core.ssh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * SYNTHETIC fixtures: `du -sk` output is taken from POSIX documentation, not observed on a real
 * node. The real-node pass is tracked in docs/real-node-verification.md. This pins the command
 * text (single quoted path, no credentials, no stdin, one recursive walk) and the parser's
 * honest failure behaviour.
 */
class RemoteFolderSizeTest {

    @Test
    fun commandQuotesThePathAndAsksForOnDiskKiBOnly() {
        assertEquals("du -sk -- '/srv/my app'", remoteFolderSizeCommand("/srv/my app"))
        assertEquals("du -sk -- '/srv/it'\"'\"'s'", remoteFolderSizeCommand("/srv/it's"))
    }

    @Test
    fun parsesKiBIntoBytes() {
        val parsed = parseRemoteFolderSize("4096\t/srv/backups\n")
        assertEquals(4096L * 1024L, parsed?.bytes)
        assertNull(parsed?.itemCount)
    }

    @Test
    fun legacyCountMarkerIsStillUnderstoodWhenPresent() {
        val parsed = parseRemoteFolderSize("4096\t/srv/backups\n__GRACK_ITEM_COUNT__\n7\n")
        assertEquals(4096L * 1024L, parsed?.bytes)
        assertEquals(7, parsed?.itemCount)

        val unparseable = parseRemoteFolderSize("12\t/srv/backups\n__GRACK_ITEM_COUNT__\nnot-a-number\n")
        assertEquals(12L * 1024L, unparseable?.bytes)
        assertNull(unparseable?.itemCount)
    }

    @Test
    fun refusesEmptyOrNonNumericOutputInsteadOfFabricatingASize() {
        assertNull(parseRemoteFolderSize(""))
        assertNull(parseRemoteFolderSize("du: cannot access: Permission denied\n"))
        assertNull(parseRemoteFolderSize("-1\t/srv\ns\n"))
    }
}
