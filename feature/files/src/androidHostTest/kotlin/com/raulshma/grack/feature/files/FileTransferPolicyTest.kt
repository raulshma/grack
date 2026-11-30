package com.raulshma.grack.feature.files

import com.raulshma.grack.core.model.RemoteFileEntry
import io.github.vinceglb.filekit.PlatformFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 6 transfer state math: progress fraction/percent (including the clamp at both ends
 * and the unknown-total case), the 100 MB confirmation threshold boundary, and the upload
 * target path derivation from the browsed directory.
 */
class FileTransferPolicyTest {

    private fun entry(fullPath: String, sizeBytes: Long) = RemoteFileEntry(
        name = fullPath.substringAfterLast('/'),
        fullPath = fullPath,
        isDirectory = false,
        sizeBytes = sizeBytes,
        permissions = "-rw-r--r--",
        modifiedEpochSec = 0L,
    )

    private fun transfer(bytes: Long, total: Long) = ActiveFileTransfer(
        id = "xfer-1",
        serverId = "srv-1",
        direction = FileTransferDirection.DOWNLOAD,
        remotePath = "/srv/file.bin",
        localFileName = "file.bin",
        bytesTransferred = bytes,
        totalBytes = total,
    )

    // --- Progress math -------------------------------------------------------------------------

    @Test
    fun percentTracksTheFractionAcrossTheWholeRange() {
        assertEquals(0, transfer(bytes = 0L, total = 4096L).percent)
        assertEquals(25, transfer(bytes = 1024L, total = 4096L).percent)
        assertEquals(50, transfer(bytes = 2048L, total = 4096L).percent)
        assertEquals(99, transfer(bytes = 4095L, total = 4096L).percent)
        assertEquals(100, transfer(bytes = 4096L, total = 4096L).percent)
    }

    @Test
    fun fractionIsClampedAtBothEndsWhenTheTotalUndercounts() {
        assertEquals(0f, transfer(bytes = 0L, total = 100L).fraction)
        assertEquals(0.25f, transfer(bytes = 25L, total = 100L).fraction)
        assertEquals(1f, transfer(bytes = 150L, total = 100L).fraction)
    }

    @Test
    fun unknownTotalRendersAnIndeterminateIndicator() {
        assertNull(transfer(bytes = 512L, total = -1L).fraction)
        assertNull(transfer(bytes = 512L, total = -1L).percent)
        assertNull(transfer(bytes = 0L, total = 0L).percent)
    }

    // --- Size confirmation threshold -----------------------------------------------------------

    @Test
    fun exactlyOneHundredMBNeedsNoConfirmation() {
        assertEquals(100L * 1024 * 1024, LARGE_TRANSFER_CONFIRM_BYTES)
        assertTrue(!requiresTransferConfirmation(100L * 1024 * 1024))
    }

    @Test
    fun oneByteAboveTheThresholdRequiresConfirmation() {
        assertTrue(requiresTransferConfirmation(100L * 1024 * 1024 + 1))
    }

    @Test
    fun smallFilesAndUnknownSizesTransferWithoutConfirmation() {
        assertTrue(!requiresTransferConfirmation(0L))
        assertTrue(!requiresTransferConfirmation(64L * 1024))
        assertTrue(!requiresTransferConfirmation(-1L))
    }

    // --- Upload target path --------------------------------------------------------------------

    @Test
    fun copyConfirmationUsesTheSameThresholdPerSelectedFile() {
        val small = entry("/srv/small.bin", 1024L)
        val large = entry("/srv/large.bin", LARGE_TRANSFER_CONFIRM_BYTES + 1)
        val files = listOf(small, large)

        assertTrue(!requiresCopyConfirmation(files, setOf(small.fullPath)))
        assertTrue(requiresCopyConfirmation(files, setOf(small.fullPath, large.fullPath)))
        // A stale/unknown entry cannot be proven small, so it still needs confirmation.
        assertTrue(requiresCopyConfirmation(files, setOf("/srv/missing.bin")))
    }

    @Test
    fun uploadsLandInTheBrowsedDirectory() {
        assertEquals("/app.iso", remotePathForUpload("/", "app.iso"))
        assertEquals("/srv/app.iso", remotePathForUpload("/srv", "app.iso"))
        assertEquals("/srv/app.iso", remotePathForUpload("/srv/", "app.iso"))
        assertEquals("/srv/nested/app.iso", remotePathForUpload("/srv/nested", "app.iso"))
        assertEquals("file", TransferTarget("/backup/dir/").localName)
        assertEquals("app.iso", TransferTarget("/backup/app.iso").localName)
    }

    // --- Destination conflict preflight ---------------------------------------------------------

    @Test
    fun noCollisionsNeedNoOverwriteConsent() {
        val targets = listOf(TransferTarget("/backup/new.bin"), TransferTarget("/backup/other.bin"))

        val decisions = planTransferTargets(targets, existingTargetPaths = emptySet())

        assertEquals(listOf(TransferDisposition.NEW, TransferDisposition.NEW), decisions.map { it.disposition })
        assertTrue(decisions.all { it.willTransfer })
        assertTrue(collisionConsentIsValid(targets, emptySet(), emptySet()))
    }

    @Test
    fun mixedBatchSkipsExistingTargetsAndStillProcessesNewFilesByDefault() {
        val targets = listOf(
            TransferTarget("/backup/existing.bin"),
            TransferTarget("/backup/new.bin"),
        )

        val decisions = planTransferTargets(targets, setOf("/backup/existing.bin"))

        assertEquals(TransferDisposition.SKIP, decisions[0].disposition)
        assertEquals(TransferDisposition.NEW, decisions[1].disposition)
        assertFalse(decisions[0].willTransfer)
        assertTrue(decisions[1].willTransfer)
    }

    @Test
    fun explicitConsentNamesOnlyAffectedCollisionTargets() {
        val targets = listOf(
            TransferTarget("/backup/existing.bin"),
            TransferTarget("/backup/new.bin"),
        )
        val existing = setOf("/backup/existing.bin")
        val consent = setOf("/backup/existing.bin")

        val decisions = planTransferTargets(targets, existing, consent)

        assertEquals(TransferDisposition.COLLISION, decisions[0].disposition)
        assertEquals(TransferDisposition.NEW, decisions[1].disposition)
        assertTrue(decisions.all { it.willTransfer })
        assertTrue(collisionConsentIsValid(targets, existing, consent))
        assertFalse(collisionConsentIsValid(targets, existing, emptySet()))
        assertFalse(collisionConsentIsValid(targets, existing, consent + "/backup/new.bin"))
    }

    @Test
    fun partialConsentCannotOverwriteAnUnnamedCollision() {
        val targets = listOf(TransferTarget("/backup/one.bin"), TransferTarget("/backup/two.bin"))
        val existing = setOf("/backup/one.bin", "/backup/two.bin")

        val decisions = planTransferTargets(targets, existing, setOf("/backup/one.bin"))

        assertEquals(TransferDisposition.COLLISION, decisions[0].disposition)
        assertEquals(TransferDisposition.SKIP, decisions[1].disposition)
        assertFalse(collisionConsentIsValid(targets, existing, setOf("/backup/one.bin")))
    }

    @Test
    fun pickedNamesAreSanitizedBeforeBecomingRemoteSegments() {
        assertEquals("notes.txt", safeTransferFileName("  notes.txt "))
        assertEquals("file", safeTransferFileName(null))
        assertEquals("file", safeTransferFileName("   "))
        assertEquals("file", safeTransferFileName("."))
        assertEquals("file", safeTransferFileName(".."))
        assertEquals("file", safeTransferFileName("a/b"))
        assertEquals("file", safeTransferFileName("a\\b"))
        assertEquals("file", safeTransferFileName("line\nbreak"))
        assertEquals("/srv/notes.txt", remotePathForUpload("/srv", safeTransferFileName(" notes.txt ")))
        // The path builder itself refuses to be escaped, even if a caller skips sanitizing.
        assertEquals("/srv/file", remotePathForUpload("/srv", "../escaped"))
        assertEquals("/srv/file", remotePathForUpload("/srv", "a/b"))
        assertEquals("/srv/file", remotePathForUpload("/srv", "a\tb"))
    }

    @Test
    fun bulkRetryNeverReplaysDeclinedOrCancelledTransfers() {
        fun receipt(outcome: FileTransferOutcome) = FileTransferReceipt(
            id = outcome.name,
            direction = FileTransferDirection.UPLOAD,
            serverId = "srv-1",
            serverName = "node",
            remotePath = "/srv/file",
            localFileName = "file",
            outcome = outcome,
            error = null,
            durationMs = 0L,
            completedAtEpochMs = 0L,
            retry = FileTransferRetryPayload.Upload(
                serverId = "srv-1",
                source = PlatformFile(File("/tmp/file")),
                destinationDirectory = "/srv",
                localName = "file",
                totalBytes = 1L,
            ),
        )
        assertTrue(receipt(FileTransferOutcome.FAILED).isBulkRetryEligible())
        assertTrue(receipt(FileTransferOutcome.TIMEOUT).isBulkRetryEligible())
        assertFalse(receipt(FileTransferOutcome.SKIPPED).isBulkRetryEligible())
        assertFalse(receipt(FileTransferOutcome.CANCELLED).isBulkRetryEligible())
        assertFalse(receipt(FileTransferOutcome.BLOCKED).isBulkRetryEligible())
        assertFalse(receipt(FileTransferOutcome.SUCCESS).isBulkRetryEligible())
        assertFalse(receipt(FileTransferOutcome.FAILED).copy(retry = null).isBulkRetryEligible())
    }

    @Test
    fun aPartialBatchStatesHowManyItemsSucceededBeforeItStopped() {
        assertEquals("Delete failed: web", batchFailureMessage("Delete", 0, "web", "failed"))
        assertEquals(
            "Move completed for 2 items before it failed: db — permission denied",
            batchFailureMessage("Move", 2, "db", "failed", "permission denied"),
        )
        assertEquals(
            "Move completed for 1 item before it timed out: api",
            batchFailureMessage("Move", 1, "api", "timed out"),
        )
    }

    @Test
    fun preflightSummaryNamesSkipsAndOverwrites() {
        assertEquals("Nothing to transfer", transferBatchSummary(emptyList()))
        val decisions = planTransferTargets(
            listOf(
                TransferTarget("/backup/existing.bin"),
                TransferTarget("/backup/new.bin"),
                TransferTarget("/backup/second.bin"),
            ),
            existingTargetPaths = setOf("/backup/existing.bin"),
            consentedCollisionPaths = setOf("/backup/existing.bin"),
        )
        assertEquals("2 new · 1 overwrite", transferBatchSummary(decisions))

        val declined = planTransferTargets(
            listOf(
                TransferTarget("/backup/existing.bin"),
                TransferTarget("/backup/new.bin"),
            ),
            existingTargetPaths = setOf("/backup/existing.bin"),
        )
        assertEquals("1 new · 1 skipped", transferBatchSummary(declined))
    }

    @Test
    fun duplicateDestinationNamesWithinOneBatchAreCollisionsToo() {
        val targets = listOf(
            TransferTarget("/backup/same.bin", sourcePath = "/a/same.bin"),
            TransferTarget("/backup/same.bin", sourcePath = "/b/same.bin"),
        )

        val decisions = planTransferTargets(targets, emptySet())

        assertEquals(TransferDisposition.NEW, decisions[0].disposition)
        assertEquals(TransferDisposition.SKIP, decisions[1].disposition)
    }
}
