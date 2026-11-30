package com.raulshma.grack.feature.servers

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.HomelabController
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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

/**
 * The node detail History section (Phase D): the view model exposes the in-range samples for
 * the selected lookback pill and switches when the pill changes; fewer than two samples yield
 * the build-up empty state (null series), never a degenerate chart. Hermetic: the controller
 * never reaches a node (stub transport), in-memory Room, everything on the test scheduler.
 * The tests seed no `servers` rows: history is keyed by serverId alone, and a seeded server
 * would start the controller's poll loops on this virtual-time scheduler, starving the Room
 * query tasks that the assertions wait for. Live re-emission is covered at the repository
 * level in GlassrackRepositoryMetricHistoryTest.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class ServersViewModelMetricHistoryTest {

    private class Harness(val repository: GlassrackRepository, val viewModel: ServersViewModel)

    private suspend fun TestScope.withHarness(block: suspend (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-history-vm-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val repository = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(scope = dataStoreScope, produceFile = { prefsPath }),
            ),
        )
        val controller = HomelabController(repository, StubSshClient(), coroutineContext + SupervisorJob())
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ServersViewModel(
                        repository = repository,
                        controller = controller,
                        vault = vault,
                        biometricGate = BiometricGate(context),
                    ) as T
            },
        )[ServersViewModel::class.java]
        try {
            block(Harness(repository, viewModel))
        } finally {
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    /** Waits for work that hops to a real thread (Room's query executor) before it comes back to the scheduler. */
    private suspend fun TestScope.awaitUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            testScheduler.runCurrent()
            Thread.sleep(10)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    private fun snapshot(serverId: String, timestampEpochMs: Long, cpuPct: Float) = MetricSnapshot(
        serverId = serverId,
        timestampEpochMs = timestampEpochMs,
        cpuPct = cpuPct,
        memUsedBytes = 4L * 1024 * 1024 * 1024,
        memTotalBytes = 8L * 1024 * 1024 * 1024,
    )

    @Test
    fun historyFollowsTheSelectedRangePill() = runTest {
        withHarness { h ->
            val now = System.currentTimeMillis()
            val minute = 60_000L
            // One sample per window boundary: 10 min (last hour), 2 h (six hours), 7 h
            // (24 hours) — plus another node's sample that must never leak into srv-1.
            h.repository.recordMetricSnapshot(snapshot("srv-1", now - 7 * 60 * minute, cpuPct = 3f))
            h.repository.recordMetricSnapshot(snapshot("srv-1", now - 2 * 60 * minute, cpuPct = 2f))
            h.repository.recordMetricSnapshot(snapshot("srv-1", now - 10 * minute, cpuPct = 1f))
            h.repository.recordMetricSnapshot(snapshot("srv-2", now - 10 * minute, cpuPct = 9f))

            assertEquals(MetricHistoryRange.LAST_HOUR, h.viewModel.metricHistoryRange.value)

            val latest = MutableStateFlow<MetricHistoryState?>(null)
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                h.viewModel.metricHistory("srv-1").collect { latest.value = it }
            }
            try {
                // Default pill "Last hour": only the 10-minute-old sample is in window.
                awaitUntil { latest.value?.samples?.size == 1 }
                assertEquals(listOf(1f), latest.value!!.samples.map { it.cpuPct })
                // A single sample is not a chart — the UI shows the build-up empty state.
                assertNull(latest.value!!.series)

                h.viewModel.setMetricHistoryRange(MetricHistoryRange.LAST_6_HOURS)
                awaitUntil { latest.value?.samples?.size == 2 }
                assertEquals(listOf(2f, 1f), latest.value!!.samples.map { it.cpuPct })
                assertTrue(latest.value!!.samples.all { it.serverId == "srv-1" })
                assertEquals(listOf(2f, 1f), latest.value!!.series!!.cpuPct)

                h.viewModel.setMetricHistoryRange(MetricHistoryRange.LAST_24_HOURS)
                awaitUntil { latest.value?.samples?.size == 3 }
                assertEquals(listOf(3f, 2f, 1f), latest.value!!.samples.map { it.cpuPct })

                // Back to the first pill restores the narrow window.
                h.viewModel.setMetricHistoryRange(MetricHistoryRange.LAST_HOUR)
                awaitUntil {
                    latest.value?.samples?.size == 1 && latest.value?.series == null
                }
            } finally {
                collector.cancel()
            }
        }
    }

    @Test
    fun fewerThanTwoSamplesYieldTheBuildUpEmptyState() = runTest {
        withHarness { h ->
            val now = System.currentTimeMillis()
            h.repository.recordMetricSnapshot(snapshot("srv-1", now - 60_000L, cpuPct = 4f))

            val forSeededNode = MutableStateFlow<MetricHistoryState?>(null)
            val collector1 = launch(start = CoroutineStart.UNDISPATCHED) {
                h.viewModel.metricHistory("srv-1").collect { forSeededNode.value = it }
            }
            val forUnknownNode = MutableStateFlow<MetricHistoryState?>(null)
            val collector2 = launch(start = CoroutineStart.UNDISPATCHED) {
                h.viewModel.metricHistory("srv-2").collect { forUnknownNode.value = it }
            }
            try {
                awaitUntil { forSeededNode.value != null && forUnknownNode.value != null }

                // One sample: present in the state but not chartable.
                assertEquals(1, forSeededNode.value!!.samples.size)
                assertNull(forSeededNode.value!!.series)

                // A node with no samples yet: fully empty, still no broken chart.
                assertTrue(forUnknownNode.value!!.samples.isEmpty())
                assertNull(forUnknownNode.value!!.series)
            } finally {
                collector1.cancel()
                collector2.cancel()
            }
        }
    }
}
