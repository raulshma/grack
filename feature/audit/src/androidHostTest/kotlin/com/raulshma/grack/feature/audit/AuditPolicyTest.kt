package com.raulshma.grack.feature.audit

import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.TriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Filter recovery, stale-detail pruning and honest feedback/format contracts. */
class AuditPolicyTest {

    @Test
    fun clearedFiltersResetAllFourDimensions() {
        val cleared = clearedAuditFilters()
        assertEquals("", cleared.query)
        assertEquals(AuditFilterChip.ALL, cleared.filter)
        assertEquals(AuditDateRange.ANY, cleared.range)
        assertEquals(AuditOutcomeFilter.ALL, cleared.outcome)

        val linked = deepLinkAuditFilters("backup.sh")
        assertEquals("backup.sh", linked.query)
        assertEquals(AuditFilterChip.ALL, linked.filter)
        assertEquals(AuditDateRange.ANY, linked.range)
        assertEquals(AuditOutcomeFilter.ALL, linked.outcome)
    }

    @Test
    fun anInspectedEntryPrunedFromTheLedgerIsNotRetained() {
        val entry = AuditEntry(
            id = "old",
            timestampEpochMs = 1_000L,
            serverId = "srv-1",
            serverNameSnapshot = "node",
            category = com.raulshma.grack.core.model.AuditCategory.SYSTEM,
            actionTitle = "old action",
            commandSanitized = "true",
            triggerSource = TriggerSource.UI,
            outcome = AuditOutcome.SUCCESS,
        )
        assertEquals(entry, retainInspectedEntry(entry, listOf(entry)))
        assertNull(retainInspectedEntry(entry, emptyList()))
        assertNull(retainInspectedEntry(null, listOf(entry)))
    }

    @Test
    fun aFailedFollowUpCheckKeepsThePruneRetryAction() {
        val pruneFailure = AuditActionFeedback(
            "Could not prune",
            AuditFeedbackSeverity.FAILURE,
            AuditRetryAction.PRUNE,
        )
        val verifyFailure = AuditActionFeedback(
            "Could not re-verify",
            AuditFeedbackSeverity.FAILURE,
            AuditRetryAction.VERIFY_CHAIN,
        )
        assertEquals(
            AuditRetryAction.PRUNE,
            mergeActionFeedback(pruneFailure, verifyFailure).retryAction,
        )
        assertEquals("Could not re-verify", mergeActionFeedback(pruneFailure, verifyFailure).message)
        assertEquals(
            AuditRetryAction.VERIFY_CHAIN,
            mergeActionFeedback(null, verifyFailure).retryAction,
        )
        val success = AuditActionFeedback("Pruned 2 entries", AuditFeedbackSeverity.SUCCESS)
        assertNull(mergeActionFeedback(pruneFailure, success).retryAction)
    }

    @Test
    fun unknownExportFormatsFallBackToTheMarkdownTheyActuallyWrite() {
        assertEquals(AuditExportFormat.JSON, normalizeAuditFormat("json"))
        assertEquals(AuditExportFormat.CSV, normalizeAuditFormat(" CSV "))
        assertEquals(AuditExportFormat.MARKDOWN, normalizeAuditFormat("MD"))
        assertEquals(AuditExportFormat.MARKDOWN, normalizeAuditFormat("txt"))
        assertEquals("Markdown", AuditExportContract.displayName("txt"))
        assertEquals("JSON", AuditExportContract.displayName("json"))
        assertEquals(listOf("json", "csv", "md"), AuditExportContract.formats)
    }
}
