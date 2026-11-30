package com.raulshma.grack.core.database

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.security.SecureVault
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Repository-level tests for the scope-limited audit exporters: the filtered CSV/Markdown must
 * state the applied scope in their headers, the JSON keeps the full-ledger array shape, the
 * filter criteria combine with AND, and an empty scope is refused instead of writing a
 * misleading empty export. The full-ledger exporters stay untouched by all of this.
 * Hermetic: in-memory Room, no sockets, no real vault secrets.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class GlassrackRepositoryAuditExportTest {

    private data class RepositoryHandle(
        val repository: GlassrackRepository,
        private val database: GlassrackDatabase,
        private val dataStoreScope: CoroutineScope,
    ) {
        fun close() {
            dataStoreScope.cancel()
            database.close()
        }
    }

    private fun repository(scope: TestScope): RepositoryHandle {
        val queryContext = scope.coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-audit-export-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            GlassrackDatabase::class.java,
        ).setQueryCoroutineContext(queryContext).build()
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        return RepositoryHandle(
            repository = GlassrackRepository(
                db = database,
                vault = SecureVault(ApplicationProvider.getApplicationContext()),
                preferencesStore = PreferencesStore(
                    PreferenceDataStoreFactory.createWithPath(
                        scope = dataStoreScope,
                        produceFile = { prefsPath },
                    ),
                ),
            ),
            database = database,
            dataStoreScope = dataStoreScope,
        )
    }

    private inline fun withRepository(
        scope: TestScope,
        block: (GlassrackRepository) -> Unit,
    ) {
        val handle = repository(scope)
        try {
            block(handle.repository)
        } finally {
            handle.close()
        }
    }

    private suspend fun GlassrackRepository.record(
        timestampEpochMs: Long,
        title: String,
        source: TriggerSource = TriggerSource.UI,
        category: AuditCategory = AuditCategory.SSH,
    ) = recordAudit(
        timestampEpochMs = timestampEpochMs,
        serverId = "srv-1",
        serverNameSnapshot = "node-a",
        category = category,
        actionTitle = title,
        rawCommand = "echo $title",
        triggerSource = source,
        outcome = AuditOutcome.SUCCESS,
    )

    @Test
    fun filteredCsvExportStatesItsScopeAndKeepsOnlyInScopeRows() = runTest {
        withRepository(this) { repo ->
            val now = currentTimeEpochMs()
            val fresh = repo.record(now - 30 * 60_000L, "Fresh restart")
            val ancient = repo.record(now - 40L * 86_400_000L, "Ancient rebuild")

            val filter = AuditExportFilter(
                notBeforeEpochMs = now - 24L * 3_600_000L,
                rangeLabel = "Last 24 hours",
            )
            val csv = repo.exportAuditAsCsv(filter)

            assertTrue(
                csv.content.startsWith("# GRack audit ledger (filtered): "),
                "Filtered CSV must open with a scope comment line",
            )
            assertTrue(csv.content.contains("Last 24 hours (since "))
            assertTrue(csv.content.contains("1 of 2 events in scope"))
            assertTrue(csv.content.contains(fresh.id))
            assertFalse(csv.content.contains(ancient.id))
            // The result carries the exact counts its header states.
            assertEquals(1, csv.inScopeEventCount)
            assertEquals(2, csv.scannedEventCount)
            // The column contract of the full-ledger export is unchanged.
            assertTrue(
                csv.content.lines()[1].startsWith("id,timestampEpochMs,server,category,action,command,source,outcome,exitCode,durationMs,entryHash"),
            )

            val full = repo.exportAuditAsCsv()
            assertTrue(full.contains(ancient.id))
            assertFalse(full.startsWith("#"), "Full-ledger CSV must stay comment-free")
        }
    }

    @Test
    fun searchCategoryAndCutoffCombineWithAndInJsonScope() = runTest {
        withRepository(this) { repo ->
            val now = currentTimeEpochMs()
            val freshSsh = repo.record(now - 5 * 60_000L, "nginx rotate")
            val scheduledService = repo.record(
                now - 5 * 60_000L,
                "nginx reload",
                source = TriggerSource.SCHEDULED,
                category = AuditCategory.SERVICE,
            )
            val oldSsh = repo.record(now - 30L * 86_400_000L, "nginx rotate")

            val filter = AuditExportFilter(
                searchQuery = "nginx",
                category = AuditCategory.SSH,
                notBeforeEpochMs = now - 24L * 3_600_000L,
            )
            val json = repo.exportAuditAsJson(filter)

            assertTrue(json.content.trimStart().startsWith("["), "Filtered JSON keeps the entry-array shape")
            assertTrue(json.content.contains(freshSsh.id))
            assertFalse(json.content.contains(scheduledService.id), "Category criterion must exclude the SERVICE entry")
            assertFalse(json.content.contains(oldSsh.id), "Cutoff criterion must exclude the aged entry")
        }
    }

    @Test
    fun categoryAndSourceCriteriaCombineWithAndWhenBothAreSet() = runTest {
        withRepository(this) { repo ->
            val now = currentTimeEpochMs()
            // ssh+UI matches both criteria; the SERVICE entry fails the category and the
            // scheduled SSH entry fails the source — neither may slip through.
            val matching = repo.record(now - 60_000L, "manual nginx rotate", source = TriggerSource.UI)
            repo.record(now - 60_000L, "nginx reload", source = TriggerSource.UI, category = AuditCategory.SERVICE)
            repo.record(now - 60_000L, "nginx rotate", source = TriggerSource.SCHEDULED)

            val result = repo.exportAuditAsJson(
                AuditExportFilter(category = AuditCategory.SSH, triggerSource = TriggerSource.UI),
            )

            assertTrue(result.content.contains(matching.id), result.content)
            assertEquals(1, result.inScopeEventCount)
        }
    }

    @Test
    fun filteredMarkdownExportNamesTheScopeAndStaysNewestFirst() = runTest {
        withRepository(this) { repo ->
            val now = currentTimeEpochMs()
            val kept = repo.record(now - 60_000L, "Kept restart")
            repo.record(now - 5 * 60_000L, "Dropped rebuild")

            val filter = AuditExportFilter(searchQuery = "Kept")
            val markdown = repo.exportAuditAsMarkdown(filter)

            assertTrue(
                markdown.content.startsWith("# GRack Audit Ledger — Filtered View"),
                "Filtered Markdown must carry the filtered-view header",
            )
            assertTrue(markdown.content.contains("> Scope: search \"Kept\"; 1 of 2 events in scope."))
            assertTrue(markdown.content.contains("**Kept restart**"))
            assertFalse(markdown.content.contains("Dropped rebuild"))
            assertEquals(1, markdown.inScopeEventCount)
            assertEquals(2, markdown.scannedEventCount)
        }
    }

    @Test
    fun emptyScopeRefusesEveryFormatInsteadOfWritingAnEmptyFile() = runTest {
        withRepository(this) { repo ->
            val kept = repo.record(currentTimeEpochMs(), "Only event")
            val filter = AuditExportFilter(searchQuery = "does-not-match-anything")

            val jsonRefusal = assertFailsWith<EmptyAuditExportException> { repo.exportAuditAsJson(filter) }
            val csvRefusal = assertFailsWith<EmptyAuditExportException> { repo.exportAuditAsCsv(filter) }
            val mdRefusal = assertFailsWith<EmptyAuditExportException> { repo.exportAuditAsMarkdown(filter) }
            listOf(jsonRefusal, csvRefusal, mdRefusal).forEach { refusal ->
                assertTrue(refusal.message.orEmpty().contains("empty"))
            }

            // A cutoff range excluding everything is likewise refused.
            assertFailsWith<EmptyAuditExportException> {
                repo.exportAuditAsCsv(AuditExportFilter(notBeforeEpochMs = currentTimeEpochMs() + 1L))
            }

            // The full-ledger exporters remain unaffected by any scope refusal.
            assertTrue(repo.exportAuditAsJson().contains(kept.id))
            assertTrue(repo.exportAuditAsCsv().contains(kept.id))
            assertTrue(repo.exportAuditAsMarkdown().contains("**Only event**"))
        }
    }

    @Test
    fun describeStatesEveryAppliedCriterionInPlainLanguage() {
        val entire = AuditExportFilter()
        assertTrue(entire.describe().contains("entire ledger (no filters)"))

        val full = AuditExportFilter(
            searchQuery = "  nginx  ",
            category = AuditCategory.SSH,
            triggerSource = TriggerSource.SCHEDULED,
            notBeforeEpochMs = 1_700_000_000_000L,
            rangeLabel = "Last 24 hours",
        )
        val description = full.describe()
        assertTrue(description.contains("search \"nginx\""))
        assertTrue(description.contains("category SSH"))
        assertTrue(description.contains("source SCHEDULED"))
        assertTrue(description.contains("Last 24 hours (since "))
        assertFalse(description.contains("entire ledger"))
    }
}
