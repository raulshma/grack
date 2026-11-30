package com.raulshma.grack.feature.audit

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.AuditChainHasher
import com.raulshma.grack.core.database.EmptyAuditExportException
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.security.SecureVault
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class AuditViewModelTest {

    private class Harness(
        val repository: GlassrackRepository,
        val database: GlassrackDatabase,
        val viewModel: AuditViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val preferencesFile: File,
    )

    private suspend fun TestScope.withHarness(block: suspend (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val preferencesFile = File(requireNotNull(System.getProperty("java.io.tmpdir")))
            .resolve("grack-audit-test-${UUID.randomUUID()}.preferences_pb")
        val database = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val repository = GlassrackRepository(
            db = database,
            vault = SecureVault(context),
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(
                    scope = dataStoreScope,
                    produceFile = { preferencesFile.absolutePath.toPath() },
                ),
            ),
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AuditViewModel(repository) as T
            },
        )[AuditViewModel::class.java]
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { }
        }
        try {
            block(Harness(repository, database, viewModel, store, dataStoreScope, preferencesFile))
        } finally {
            collector.cancelAndJoin()
            store.clear()
            dataStoreScope.cancel()
            database.close()
            preferencesFile.delete()
            Dispatchers.resetMain()
        }
    }

    private suspend fun GlassrackRepository.record(
        title: String,
        source: TriggerSource,
        category: AuditCategory = AuditCategory.SSH,
        ageDays: Long = 0,
        ageMs: Long = 0,
    ) = recordAudit(
        timestampEpochMs = currentTimeEpochMs() - ageDays * 86_400_000L - ageMs,
        serverId = "srv-1",
        serverNameSnapshot = "node-a",
        category = category,
        actionTitle = title,
        rawCommand = "echo $title",
        triggerSource = source,
        outcome = AuditOutcome.SUCCESS,
    )

    @Test
    fun scheduledFilterUsesTriggerSourceAcrossCategoriesAndStillSearches() = runTest {
        withHarness { h ->
            h.repository.record("Manual service restart", TriggerSource.UI, AuditCategory.SERVICE)
            h.repository.record("Scheduled system update", TriggerSource.SCHEDULED, AuditCategory.SYSTEM)
            h.repository.record(
                "Scheduled container prune",
                TriggerSource.SCHEDULED,
                AuditCategory.CONTAINER,
            )

            h.viewModel.setFilter(AuditFilterChip.SCHEDULED)
            val scheduled = h.viewModel.uiState.first {
                it.totalEntryCount == 3 && it.selectedFilter == AuditFilterChip.SCHEDULED
            }

            assertEquals(
                setOf("Scheduled system update", "Scheduled container prune"),
                scheduled.entries.map { it.actionTitle }.toSet(),
            )
            assertEquals(3, scheduled.totalEntryCount)
            assertNull(AuditFilterChip.SCHEDULED.category)
            assertEquals(TriggerSource.SCHEDULED, AuditFilterChip.SCHEDULED.triggerSource)

            h.viewModel.setSearch("container")
            val searched = h.viewModel.uiState.first { it.entries.size == 1 }
            assertEquals("Scheduled container prune", searched.entries.single().actionTitle)

            h.viewModel.setSearch("")
            h.viewModel.setFilter(AuditFilterChip.ALL)
            val all = h.viewModel.uiState.first { it.selectedFilter == AuditFilterChip.ALL }
            assertEquals(3, all.entries.size)
        }
    }

    @Test
    fun exportKeepsTheFullLedgerWhileSearchAndScheduledFilterAreActive() = runTest {
        withHarness { h ->
            val manual = h.repository.record("Manual diagnostic", TriggerSource.UI)
            val scheduled = h.repository.record("Scheduled update", TriggerSource.SCHEDULED)
            h.viewModel.setFilter(AuditFilterChip.SCHEDULED)
            h.viewModel.setSearch("Scheduled update")

            val filtered = h.viewModel.uiState.first {
                it.totalEntryCount == 2 && it.entries.size == 1
            }
            assertEquals(scheduled.id, filtered.entries.single().id)

            val json = h.viewModel.buildExportContent("json")
            val csv = h.viewModel.buildExportContent("csv")
            val markdown = h.viewModel.buildExportContent("md")

            listOf(json, csv, markdown).forEach { payload ->
                assertTrue(payload.contains(manual.actionTitle))
                assertTrue(payload.contains(scheduled.actionTitle))
            }
            listOf(json, csv).forEach { payload ->
                assertTrue(payload.contains(manual.id))
                assertTrue(payload.contains(scheduled.id))
            }
            assertEquals(
                3,
                csv.lines().count { it.isNotBlank() },
                "CSV must contain a header plus both ledger entries",
            )
            assertEquals("grack-audit-full-ledger", AuditExportContract.FILE_NAME)
            assertEquals("Export full ledger as JSON", AuditExportContract.menuLabel("json"))
            assertTrue(AuditExportContract.successMessage("csv").contains("filters were not applied"))
        }
    }

    @Test
    fun dateRangeFilterNarrowsEntriesByAge() = runTest {
        withHarness { h ->
            val fresh = h.repository.record("Two minute old event", TriggerSource.UI, ageMs = 2 * 60_000L)
            val hours = h.repository.record("Five hour old event", TriggerSource.SCHEDULED, ageMs = 5 * 3_600_000L)
            val days = h.repository.record("Three day old event", TriggerSource.UI, ageDays = 3)
            val weeks = h.repository.record("Twenty day old event", TriggerSource.UI, ageDays = 20)
            val ancient = h.repository.record("Forty day old event", TriggerSource.UI, ageDays = 40)
            val allIds = setOf(fresh.id, hours.id, days.id, weeks.id, ancient.id)

            data class RangeCase(val range: AuditDateRange, val expectedIds: Set<String>)
            listOf(
                RangeCase(AuditDateRange.ANY, allIds),
                RangeCase(AuditDateRange.LAST_HOUR, setOf(fresh.id)),
                RangeCase(AuditDateRange.LAST_24_HOURS, setOf(fresh.id, hours.id)),
                RangeCase(AuditDateRange.LAST_7_DAYS, setOf(fresh.id, hours.id, days.id)),
                RangeCase(AuditDateRange.LAST_30_DAYS, setOf(fresh.id, hours.id, days.id, weeks.id)),
            ).forEach { case ->
                h.viewModel.setRange(case.range)
                val scoped = h.viewModel.uiState.first {
                    it.selectedRange == case.range && it.totalEntryCount == 5
                }
                assertEquals(
                    case.expectedIds,
                    scoped.entries.map { it.id }.toSet(),
                    "Range ${case.range} must keep only entries within its cutoff",
                )
            }
        }
    }

    @Test
    fun searchCategoryAndRangeCombineWithAndSemantics() = runTest {
        withHarness { h ->
            val freshSsh = h.repository.record(
                "Fresh nginx reload",
                TriggerSource.UI,
                AuditCategory.SSH,
                ageMs = 2 * 60_000L,
            )
            h.repository.record(
                "Fresh nginx restart",
                TriggerSource.UI,
                AuditCategory.SERVICE,
                ageMs = 30 * 60_000L,
            )
            val oldSsh = h.repository.record("Old nginx reload", TriggerSource.UI, AuditCategory.SSH, ageDays = 10)

            h.viewModel.setSearch("nginx")
            h.viewModel.setFilter(AuditFilterChip.SSH)
            h.viewModel.setRange(AuditDateRange.LAST_24_HOURS)
            val combined = h.viewModel.uiState.first {
                it.searchQuery == "nginx" &&
                    it.selectedFilter == AuditFilterChip.SSH &&
                    it.selectedRange == AuditDateRange.LAST_24_HOURS
            }
            // The fresh SERVICE event fails the category chip; the old SSH event fails the range.
            assertEquals(listOf(freshSsh.id), combined.entries.map { it.id })

            // Widening only the range brings the old SSH entry back into scope.
            h.viewModel.setRange(AuditDateRange.LAST_30_DAYS)
            val widened = h.viewModel.uiState.first { it.selectedRange == AuditDateRange.LAST_30_DAYS }
            assertEquals(setOf(freshSsh.id, oldSsh.id), widened.entries.map { it.id }.toSet())

            h.viewModel.setSearch("old")
            val narrowed = h.viewModel.uiState.first { it.searchQuery == "old" }
            assertEquals(listOf(oldSsh.id), narrowed.entries.map { it.id })
        }
    }

    @Test
    fun currentViewExportContainsOnlyInScopeEntriesAndStatesItsScope() = runTest {
        withHarness { h ->
            val inScope = h.repository.record("Scoped scheduled update", TriggerSource.SCHEDULED, ageMs = 2 * 60_000L)
            val outOfScope = h.repository.record("Unrelated manual diagnostic", TriggerSource.UI, ageDays = 40)

            h.viewModel.setFilter(AuditFilterChip.SCHEDULED)
            h.viewModel.setRange(AuditDateRange.LAST_24_HOURS)
            val scoped = h.viewModel.uiState.first { it.entries.size == 1 }
            assertEquals(inScope.id, scoped.entries.single().id)

            val json = h.viewModel.buildExport("json", AuditExportScope.CURRENT_VIEW)
            val csv = h.viewModel.buildExport("csv", AuditExportScope.CURRENT_VIEW)
            val markdown = h.viewModel.buildExport("md", AuditExportScope.CURRENT_VIEW)

            // The payloads carry the counts their headers state, so export feedback can
            // report exactly what the written file holds.
            assertEquals(1, json.inScopeEventCount)
            assertEquals(2, json.scannedEventCount)
            assertEquals(1, csv.inScopeEventCount)
            assertEquals(1, markdown.inScopeEventCount)

            // JSON keeps the bare entry-array shape; its scope is carried by the filename marker.
            assertTrue(json.content.contains(inScope.id), "JSON must contain in-scope entries")
            assertFalse(json.content.contains(outOfScope.id), "JSON must not contain out-of-scope entries")

            assertTrue(csv.content.contains(inScope.id), "CSV must contain in-scope entries")
            assertFalse(csv.content.contains(outOfScope.id), "CSV must not contain out-of-scope entries")
            assertTrue(
                csv.content.startsWith("# GRack audit ledger (filtered): "),
                "CSV must state its filtered scope in a leading comment line",
            )
            assertTrue(csv.content.contains("source SCHEDULED"))
            assertTrue(csv.content.contains("Last 24 hours (since "))
            assertTrue(csv.content.contains("1 of 2 events in scope"))

            assertTrue(
                markdown.content.startsWith("# GRack Audit Ledger — Filtered View"),
                "Markdown must carry the filtered-view header",
            )
            assertTrue(markdown.content.contains("> Scope: "))
            assertTrue(markdown.content.contains("1 of 2 events in scope"))
            assertTrue(markdown.content.contains(inScope.actionTitle))
            assertFalse(markdown.content.contains(outOfScope.actionTitle))

            // The default scope and the explicit FULL_LEDGER scope remain the unchanged contract.
            val fullCsv = h.viewModel.buildExportContent("csv")
            assertTrue(fullCsv.contains(outOfScope.id))
            assertFalse(fullCsv.startsWith("# GRack audit ledger (filtered)"))
            assertEquals("grack-audit-full-ledger", AuditExportContract.FILE_NAME)
            assertTrue(AuditExportContract.FILTERED_FILE_NAME.contains("-filtered"))
            assertEquals("Export full ledger as JSON", AuditExportContract.menuLabel("json"))
            assertEquals("Export current view as JSON", AuditExportContract.filteredMenuLabel("json"))
            assertTrue(AuditExportContract.successMessage("json").contains("filters were not applied"))
            assertTrue(
                AuditExportContract.filteredSuccessMessage("json", 1).contains("outcome, and date range were applied"),
            )

            h.viewModel.reportExportSuccess("csv", AuditExportScope.CURRENT_VIEW, csv.inScopeEventCount)
            val success = h.viewModel.uiState.first { it.feedback != null }
            assertTrue(success.feedback!!.message.contains("1 filtered audit event as CSV"))

            // An unknown count must never be reported as a fabricated zero.
            h.viewModel.clearFeedback()
            h.viewModel.reportExportSuccess("json", AuditExportScope.CURRENT_VIEW, null)
            val unknown = h.viewModel.uiState.first { it.feedback != null }
            assertTrue(unknown.feedback!!.message.contains("exact event count was not available"))
            assertFalse(unknown.feedback!!.message.contains("0 filtered"))
        }
    }

    @Test
    fun emptyFilteredViewRefusesScopedExport() = runTest {
        withHarness { h ->
            val manual = h.repository.record("Manual diagnostic", TriggerSource.UI)
            h.viewModel.setFilter(AuditFilterChip.SCHEDULED)
            h.viewModel.uiState.first { it.entries.isEmpty() && it.totalEntryCount == 1 }

            listOf("json", "csv", "md").forEach { format ->
                val refusal = assertFailsWith<EmptyAuditExportException> {
                    h.viewModel.buildExport(format, AuditExportScope.CURRENT_VIEW)
                }
                assertTrue(refusal.message.orEmpty().contains("empty"))
            }

            // The full-ledger contract is untouched by the refusal.
            assertTrue(h.viewModel.buildExportContent("csv").contains(manual.id))

            h.viewModel.reportEmptyFilteredExport()
            val feedback = h.viewModel.uiState.first { it.feedback != null }
            assertEquals(AuditExportContract.emptyViewMessage(), feedback.feedback?.message)
            assertNull(feedback.feedback?.retryAction)
        }
    }

    @Test
    fun outcomeFilterNarrowsTheTimelineAndItsScopedExport() = runTest {
        withHarness { h ->
            suspend fun recordOutcome(title: String, outcome: AuditOutcome) = h.repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = "srv-1",
                serverNameSnapshot = "node-a",
                category = AuditCategory.CONTAINER,
                actionTitle = title,
                rawCommand = "docker stop $title",
                triggerSource = TriggerSource.UI,
                outcome = outcome,
            )
            val ok = recordOutcome("Stop web", AuditOutcome.SUCCESS)
            val failed = recordOutcome("Stop db", AuditOutcome.FAILED)
            val blocked = recordOutcome("Stop db again", AuditOutcome.BLOCKED)

            h.viewModel.setOutcome(AuditOutcomeFilter.FAILED)
            val failedView = h.viewModel.uiState.first {
                it.selectedOutcome == AuditOutcomeFilter.FAILED && it.entries.size == 1
            }
            assertEquals(failed.id, failedView.entries.single().id)
            assertEquals(3, failedView.totalEntryCount)

            val export = h.viewModel.buildExport("csv", AuditExportScope.CURRENT_VIEW)
            assertEquals(1, export.inScopeEventCount)
            assertTrue(export.content.contains(failed.actionTitle))
            assertFalse(export.content.contains(ok.actionTitle))
            assertFalse(export.content.contains(blocked.actionTitle))
            assertTrue(export.content.contains("outcome FAILED"))

            h.viewModel.setOutcome(AuditOutcomeFilter.BLOCKED)
            val blockedView = h.viewModel.uiState.first {
                it.selectedOutcome == AuditOutcomeFilter.BLOCKED && it.entries.size == 1
            }
            assertEquals(blocked.id, blockedView.entries.single().id)
        }
    }

    @Test
    fun sortOrderReversesOnlyTheDisplayedTimeline() = runTest {
        withHarness { h ->
            val older = h.repository.record("Older event", TriggerSource.UI, ageMs = 60_000L)
            val newer = h.repository.record("Newer event", TriggerSource.UI, ageMs = 2_000L)
            val newestFirst = h.viewModel.uiState.first { it.totalEntryCount == 2 }
            assertEquals(listOf(newer.id, older.id), newestFirst.entries.map { it.id })

            h.viewModel.setSortOrder(AuditSortOrder.OLDEST_FIRST)
            val oldestFirst = h.viewModel.uiState.first { it.entries.first().id == older.id }
            assertEquals(listOf(older.id, newer.id), oldestFirst.entries.map { it.id })

            // Verification and the full-ledger export are independent of display order.
            assertTrue(oldestFirst.verification.result!!.isValid)
            assertTrue(h.viewModel.buildExportContent("csv").contains(older.id))
        }
    }

    @Test
    fun invalidChainCanBeReverifiedWithoutChangingTheLedger() = runTest {
        withHarness { h ->
            val entry = h.repository.record("Chain fixture", TriggerSource.UI)
            val verified = h.viewModel.uiState.first {
                it.verification.status == AuditVerificationStatus.VERIFIED
            }
            assertTrue(verified.verification.result!!.isValid)

            h.database.auditDao().updateHashes(entry.id, entry.prevHash, "f".repeat(64))
            h.viewModel.verifyChain()
            val failed = h.viewModel.uiState.first {
                it.verification.status == AuditVerificationStatus.FAILED
            }
            assertEquals(entry.id, failed.verification.result?.brokenEntryId)
            assertEquals(AuditRetryAction.VERIFY_CHAIN, failed.feedback?.retryAction)

            h.database.auditDao().updateHashes(entry.id, entry.prevHash, entry.entryHash)
            h.viewModel.verifyChain()
            val reverified = h.viewModel.uiState.first {
                it.verification.status == AuditVerificationStatus.VERIFIED &&
                    it.verification.revision > verified.verification.revision
            }
            assertTrue(reverified.verification.result!!.isValid)
        }
    }

    @Test
    fun pruneRemovesOnlyExpiredEntriesAndReverifiesTheReanchoredChain() = runTest {
        withHarness { h ->
            h.repository.updatePreferences { it.copy(auditRetentionDays = 30) }
            h.repository.record("Expired event", TriggerSource.UI, ageDays = 60)
            val retained = h.repository.record("Retained event", TriggerSource.SCHEDULED, ageDays = 1)
            h.viewModel.uiState.first { it.verification.status == AuditVerificationStatus.VERIFIED }

            h.viewModel.pruneOldEntries()
            val pruned = h.viewModel.uiState.first {
                !it.isPruning &&
                    it.verification.status == AuditVerificationStatus.VERIFIED &&
                    it.feedback != null &&
                    it.entries.size == 1
            }

            assertEquals(retained.id, pruned.entries.single().id)
            assertEquals(AuditChainHasher.GENESIS_HASH, pruned.entries.single().prevHash)
            assertTrue(pruned.verification.result!!.isValid)
            assertEquals(
                "Pruned 1 audit entry older than 30 days.",
                pruned.feedback?.message,
            )
            assertTrue(h.repository.verifyAuditChain().isValid)
        }
    }
}
