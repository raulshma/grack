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
    ) = recordAudit(
        timestampEpochMs = currentTimeEpochMs() - ageDays * 86_400_000L,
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
