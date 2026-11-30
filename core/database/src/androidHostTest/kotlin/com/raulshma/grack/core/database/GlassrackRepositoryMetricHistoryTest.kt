package com.raulshma.grack.core.database

import androidx.room3.Room
import androidx.room3.withWriteTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.security.SecureVault
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Node metric-history reads (Phase D): the range query returns only in-range samples for one
 * Node in ascending order, the hard cap keeps the newest rows, and mapping goes straight from
 * the entity columns (payload JSON is never decoded on this path). Hermetic: in-memory Room,
 * no sockets, no real vault secrets.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class GlassrackRepositoryMetricHistoryTest {

    private data class RepositoryHandle(
        val repository: GlassrackRepository,
        val database: GlassrackDatabase,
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
            .resolve("grack-history-test-${UUID.randomUUID()}.preferences_pb")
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

    private inline fun withRepository(scope: TestScope, block: (RepositoryHandle) -> Unit) {
        val handle = repository(scope)
        try {
            block(handle)
        } finally {
            handle.close()
        }
    }

    private fun entity(
        serverId: String,
        timestampEpochMs: Long,
        cpuPct: Float = 0f,
        memUsedBytes: Long = 0L,
        memTotalBytes: Long = 0L,
        tempC: Float? = null,
        payloadJson: String = "{\"serverId\":\"$serverId\",\"timestampEpochMs\":$timestampEpochMs}",
    ) = MetricSampleEntity(
        serverId = serverId,
        timestampEpochMs = timestampEpochMs,
        cpuPct = cpuPct,
        memUsedBytes = memUsedBytes,
        memTotalBytes = memTotalBytes,
        netRxBps = 0L,
        netTxBps = 0L,
        tempC = tempC,
        load1m = 0f,
        runningContainers = 0,
        totalContainers = 0,
        payloadJson = payloadJson,
    )

    private suspend fun TestScope.awaitUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            testScheduler.runCurrent()
            Thread.sleep(10)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    @Test
    fun historyReturnsOnlyInRangeSamplesForOneNodeInAscendingOrder() = runTest {
        withRepository(this) { h ->
            val now = System.currentTimeMillis()
            val hour = 60L * 60 * 1000
            // Window = [now-90min, now]. One out-of-window sample for srv-1 and one in-window
            // sample for another node must both stay out of srv-1's chart.
            h.database.metricSampleDao().apply {
                insert(entity("srv-1", now - 3 * hour, cpuPct = 3f))
                insert(entity("srv-1", now - 80L * 60 * 1000, cpuPct = 2f))
                insert(entity("srv-1", now - 90L * 60 * 1000, cpuPct = 2.5f))
                insert(entity("srv-1", now - hour, cpuPct = 1f))
                insert(entity("srv-2", now - hour, cpuPct = 9f))
            }

            val history = h.repository.metricsHistoryByServer("srv-1", now - 90L * 60 * 1000).first()

            assertEquals(listOf(2.5f, 2f, 1f), history.map { it.cpuPct })
            assertEquals(
                listOf(now - 90L * 60 * 1000, now - 80L * 60 * 1000, now - hour),
                history.map { it.timestampEpochMs },
            )
            assertTrue(history.all { it.serverId == "srv-1" })
        }
    }

    @Test
    fun historyCapsTheNewestRowsWhenMoreSamplesExistInRange() = runTest {
        withRepository(this) { h ->
            val base = System.currentTimeMillis()
            val overflow = 25
            val entities = (0 until MetricHistoryQueryCap + overflow).map { i ->
                entity("srv-1", base + i * 1_000L, cpuPct = i.toFloat())
            }
            // One write transaction keeps the bulk seed quick on the Robolectric JVM.
            h.database.withWriteTransaction {
                entities.forEach { h.database.metricSampleDao().insert(it) }
            }

            val history = h.repository.metricsHistoryByServer("srv-1", base).first()

            assertEquals(MetricHistoryQueryCap, history.size)
            assertTrue(history.map { it.timestampEpochMs } == history.map { it.timestampEpochMs }.sorted())
            // The oldest overflow samples are what the cap drops — never the live right edge.
            assertEquals(base + overflow * 1_000L, history.first().timestampEpochMs)
            assertEquals(
                base + (MetricHistoryQueryCap + overflow - 1) * 1_000L,
                history.last().timestampEpochMs,
            )
        }
    }

    @Test
    fun historyMapsFromEntityColumnsWithoutDecodingThePayload() = runTest {
        withRepository(this) { h ->
            val now = System.currentTimeMillis()
            h.database.metricSampleDao().insert(
                entity(
                    serverId = "srv-1",
                    timestampEpochMs = now,
                    cpuPct = 12.5f,
                    memUsedBytes = 4L * 1024 * 1024 * 1024,
                    memTotalBytes = 8L * 1024 * 1024 * 1024,
                    tempC = 61.5f,
                    payloadJson = "definitely not json",
                ),
            )

            val history = h.repository.metricsHistoryByServer("srv-1", now - 60_000L).first()

            val sample = history.single()
            assertEquals(12.5f, sample.cpuPct)
            assertEquals(50f, sample.memPct)
            assertEquals(61.5f, sample.tempC)
            assertEquals("srv-1", sample.serverId)
            assertEquals(now, sample.timestampEpochMs)
        }
    }

    @Test
    fun historyFlowReEmitsWhenANewSampleLands() = runTest {
        withRepository(this) { h ->
            val now = System.currentTimeMillis()
            val since = now - 60_000L
            h.database.metricSampleDao().insert(entity("srv-1", now - 30_000L, cpuPct = 1f))

            val emissions = mutableListOf<List<MetricSnapshot>>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                h.repository.metricsHistoryByServer("srv-1", since).take(2).collect {
                    emissions.add(it)
                }
            }
            try {
                awaitUntil { emissions.isNotEmpty() }
                assertEquals(1, emissions.single().size)

                h.database.metricSampleDao().insert(entity("srv-1", now, cpuPct = 2f))

                // take(2) bounds the collector, so this join cannot wedge.
                awaitUntil { emissions.size == 2 }
                collector.join()
                assertEquals(2, emissions[1].size)
                assertEquals(2f, emissions[1].last().cpuPct)
            } finally {
                collector.cancel()
            }
        }
    }
}
