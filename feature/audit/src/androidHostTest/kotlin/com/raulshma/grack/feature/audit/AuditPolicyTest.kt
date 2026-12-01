package com.raulshma.grack.feature.audit

import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.TriggerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun pastedQueriesAreNormalizedOnceForViewAndExport() {
        assertEquals("backup.sh", normalizeAuditQuery("  BACKUP.SH  "))
        assertEquals("", normalizeAuditQuery(" \t "))
    }

    @Test
    fun aFailedFollowUpCannotEraseASuccessfulPrune() {
        val prune = AuditActionFeedback(
            "Pruned 12 audit entries older than 90 days.",
            AuditFeedbackSeverity.SUCCESS,
        )
        val failedVerify = AuditActionFeedback(
            "The audit chain could not be checked.",
            AuditFeedbackSeverity.FAILURE,
            AuditRetryAction.VERIFY_CHAIN,
        )
        val merged = mergeActionFeedback(prune, failedVerify)
        assertTrue(merged.message.contains("Pruned 12 audit entries"))
        assertTrue(merged.message.contains("could not be checked"))
        assertEquals(AuditRetryAction.VERIFY_CHAIN, merged.retryAction)
    }

    @Test
    fun equalTimestampsKeepOneStableOrder() {
        fun entry(id: String) = AuditEntry(
            id = id,
            timestampEpochMs = 1_000L,
            serverId = "srv-1",
            serverNameSnapshot = "node",
            category = com.raulshma.grack.core.model.AuditCategory.SYSTEM,
            actionTitle = id,
            commandSanitized = "true",
            triggerSource = TriggerSource.UI,
            outcome = AuditOutcome.SUCCESS,
        )
        val forward = listOf(entry("b"), entry("a"))
        val reverse = listOf(entry("a"), entry("b"))
        assertEquals(
            listOf("a", "b"),
            sortAuditEntries(forward, AuditSortOrder.NEWEST_FIRST).map { it.id },
        )
        assertEquals(
            listOf("a", "b"),
            sortAuditEntries(reverse, AuditSortOrder.NEWEST_FIRST).map { it.id },
        )
        assertEquals(
            listOf("a", "b"),
            sortAuditEntries(forward, AuditSortOrder.OLDEST_FIRST).map { it.id },
        )
    }

    @Test
    fun filterAndEmptyStateVocabularyHasOneSource() {
        assertTrue(
            hasAuditFilters("x", AuditFilterChip.ALL, AuditDateRange.ANY, AuditOutcomeFilter.ALL),
        )
        assertTrue(
            hasAuditFilters("", AuditFilterChip.ALL, AuditDateRange.ANY, AuditOutcomeFilter.FAILED),
        )
        assertFalse(
            hasAuditFilters("", AuditFilterChip.ALL, AuditDateRange.ANY, AuditOutcomeFilter.ALL),
        )
        assertTrue(auditEmptyStateDescription(true).contains("outcome"))
        assertFalse(auditEmptyStateDescription(false).contains("filter"))
        assertEquals("Success", auditOutcomeLabel(AuditOutcome.SUCCESS))
        assertEquals("Timeout", auditOutcomeLabel(AuditOutcome.TIMEOUT))
        assertEquals("Outcome: Timeout", auditOutcomeAnnouncement(AuditOutcome.TIMEOUT))
        assertEquals("(untitled event)", auditEntryTitleForDisplay("  "))
        assertEquals("Backup", auditEntryTitleForDisplay("Backup"))

        val unverified = AuditVerificationState(status = AuditVerificationStatus.VERIFIED)
        assertNotNull(unverified.completionAnnouncement)
        assertTrue(unverified.completionAnnouncement!!.contains("not been verified"))
    }

    @Test
    fun timelineTitleNamesEveryScopedRange() {
        assertEquals("Timeline", auditTimelineTitle(AuditDateRange.ANY))
        assertEquals("Timeline · Last hour", auditTimelineTitle(AuditDateRange.LAST_HOUR))
        assertEquals("Timeline · Last 7 days", auditTimelineTitle(AuditDateRange.LAST_7_DAYS))
        val verified = AuditVerificationState(
            status = AuditVerificationStatus.VERIFIED,
            result = com.raulshma.grack.core.model.AuditChainVerification(1, true),
        )
        assertEquals(
            "Audit chain verified. 1 SHA-256 chained event is intact.",
            verified.completionAnnouncement,
        )
    }

    @Test
    fun dateCutoffIsPinnedAndInclusiveSoViewAndExportCannotDisagree() {
        val boundary = AuditEntry(
            id = "boundary",
            timestampEpochMs = 10_000L,
            serverId = "srv-1",
            serverNameSnapshot = "node",
            category = com.raulshma.grack.core.model.AuditCategory.SYSTEM,
            actionTitle = "on the cutoff",
            commandSanitized = "true",
            triggerSource = TriggerSource.UI,
            outcome = AuditOutcome.SUCCESS,
        )
        val older = boundary.copy(id = "older", timestampEpochMs = 9_999L)
        val entries = listOf(older, boundary)

        // Last hour means "now - 1h"; at a pinned now the exact cutoff row is still visible.
        val now = 10_000L + (60L * 60 * 1000)
        assertEquals(
            listOf("boundary"),
            filterAuditEntries(entries, AuditFilterChip.ALL, "", AuditDateRange.LAST_HOUR, nowEpochMs = now)
                .map { it.id },
        )
        // A different pinned reading shifts the cutoff deterministically — the export uses
        // the very same reading as the visible slice, so they cannot disagree at this edge.
        assertEquals(
            listOf("older", "boundary"),
            filterAuditEntries(entries, AuditFilterChip.ALL, "", AuditDateRange.LAST_HOUR, nowEpochMs = now - 1L)
                .map { it.id },
        )
    }

    @Test
    fun theHeaderCountAlwaysStatesWhetherItIsAFilteredSlice() {
        assertEquals("0 entries", auditResultSummary(0, 0, filtersActive = false))
        assertEquals("1 entry", auditResultSummary(1, 1, filtersActive = false))
        assertEquals("3 of 40 entries", auditResultSummary(3, 40, filtersActive = false))
        assertEquals("3 of 40 entries · filtered", auditResultSummary(3, 40, filtersActive = true))
        // A filter that happens to match everything is still a filter: say so rather than
        // implying the whole ledger is shown.
        assertEquals("40 entries · filtered", auditResultSummary(40, 40, filtersActive = true))

        assertEquals(false, AuditUiState().hasActiveFilters())
        assertEquals(true, AuditUiState(searchQuery = "nginx").hasActiveFilters())
        assertEquals(true, AuditUiState(selectedFilter = AuditFilterChip.SSH).hasActiveFilters())
        assertEquals(true, AuditUiState(selectedRange = AuditDateRange.LAST_HOUR).hasActiveFilters())
        assertEquals(true, AuditUiState(selectedOutcome = AuditOutcomeFilter.FAILED).hasActiveFilters())
        assertEquals(false, AuditUiState(searchQuery = " ").hasActiveFilters())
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
