package com.raulshma.grack.core.ssh

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.security.SecureVault
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Controller-owned freshness: cache restoration, clock ticking, pause and failure truth. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class HomelabControllerFreshnessTest {

    private val server = Server(
        id = "srv-fresh",
        name = "node-fresh",
        primaryHost = "10.0.1.8",
        pollIntervalSec = 5,
        capabilities = OsCapabilities(distro = "Debian GNU/Linux 12"),
    )

    private class Fixture(scope: TestScope) {
        private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        private val queryContext = scope.coroutineContext.minusKey(kotlinx.coroutines.Job)
        private val prefsPath = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
            .resolve("grack-freshness-${UUID.randomUUID()}.preferences_pb").absolutePath.toPath()
        val repository = GlassrackRepository(
            db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
                .setQueryCoroutineContext(queryContext).build(),
            vault = SecureVault(context),
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(produceFile = { prefsPath }),
            ),
        )
        val fake = FakeSshSessionClient()
        var now: Long = 100_000L
        val gate = PollingGate()
        val controller = HomelabController(
            repository = repository,
            sshClient = fake,
            backgroundDispatcher = scope.coroutineContext + SupervisorJob(),
            pollingGate = gate,
            containerStateCache = null,
            clock = { now },
        )
    }

    private inline fun withFixture(scope: TestScope, block: (Fixture) -> Unit) {
        val f = Fixture(scope)
        try {
            block(f)
        } finally {
            f.controller.stop()
        }
    }

    @Test
    fun cachedMetricsRestoreLastSeenWithoutClaimingOffline() = runTest {
        withFixture(this) { f ->
            // Keep continuous polling closed so the persisted sample is not replaced by a
            // synthetic live poll before the cold-start restore is observed.
            f.gate.pause("test")
            val sampleAt = f.now - 1_000L
            f.repository.upsertServer(server)
            f.repository.recordMetricSnapshot(
                MetricSnapshot(serverId = server.id, timestampEpochMs = sampleAt, cpuPct = 12f),
            )
            testScheduler.runCurrent()

            val runtime = f.controller.runtimeStates.value.getValue(server.id)
            assertEquals(sampleAt, runtime.lastSeenEpochMs)
            val freshness = f.controller.nodeFreshness.value.getValue(server.id)
            assertEquals(sampleAt, freshness.lastSampleEpochMs)
            // The gate is intentionally closed, so PAUSED wins over age — but the restored
            // sample is the cached truth, never an invented offline state.
            assertEquals(NodeFreshness.PAUSED, freshness.status)
        }
    }

    @Test
    fun tickerAdvancesFreshnessWithoutAnyNavigation() = runTest {
        withFixture(this) { f ->
            f.gate.pause("test")
            val sampleAt = f.now
            f.repository.upsertServer(server)
            f.repository.recordMetricSnapshot(
                MetricSnapshot(serverId = server.id, timestampEpochMs = sampleAt, cpuPct = 12f),
            )
            testScheduler.runCurrent()
            assertEquals(0L, f.controller.nodeFreshness.value.getValue(server.id).ageMs)

            f.now = sampleAt + 6_000L
            advanceTimeBy(HomelabController.FRESHNESS_TICK_MS)
            testScheduler.runCurrent()

            val freshness = f.controller.nodeFreshness.value.getValue(server.id)
            assertEquals(6_000L, freshness.ageMs)
            assertEquals(sampleAt, freshness.lastSampleEpochMs)
        }
    }

    @Test
    fun maintenanceSurvivesAsAPersistedReportUntilFreshHealthAndRescan() = runTest {
        withFixture(this) { f ->
            f.gate.pause("test")
            f.repository.upsertServer(server)
            f.controller.startPostUpdateMaintenance(server, auditId = "audit-1")
            testScheduler.runCurrent()

            var persisted = com.raulshma.grack.core.model.NodeUpdateReport.fromJson(
                f.repository.getServerById(server.id)?.updateReportJson,
            )
            assertEquals(com.raulshma.grack.core.model.MaintenanceState.AWAITING_REBOOT, persisted?.maintenance?.state)

            // A stale sample never closes it.
            f.controller.observeMaintenanceAfterSample(server)
            testScheduler.runCurrent()
            persisted = com.raulshma.grack.core.model.NodeUpdateReport.fromJson(
                f.repository.getServerById(server.id)?.updateReportJson,
            )
            assertEquals(com.raulshma.grack.core.model.MaintenanceState.AWAITING_REBOOT, persisted?.maintenance?.state)

            f.controller.dismissMaintenance(server)
            testScheduler.runCurrent()
            persisted = com.raulshma.grack.core.model.NodeUpdateReport.fromJson(
                f.repository.getServerById(server.id)?.updateReportJson,
            )
            assertEquals(com.raulshma.grack.core.model.MaintenanceState.DISMISSED, persisted?.maintenance?.state)
        }
    }

    @Test
    fun pauseIsVisibleButACurrentFailedPollStillReportsOffline() = runTest {
        withFixture(this) { f ->
            f.repository.upsertServer(server)
            f.gate.pause("metered")
            testScheduler.runCurrent()
            // No sample at all plus a pause: PAUSED, not an invented OFFLINE.
            assertEquals(NodeFreshness.PAUSED, f.controller.nodeFreshness.value.getValue(server.id).status)

            f.fake.executeHandler = { throw java.io.IOException("connection refused") }
            f.controller.pollServerOnce(server)
            testScheduler.runCurrent()

            val freshness = f.controller.nodeFreshness.value.getValue(server.id)
            assertNotNull(freshness)
            assertEquals(NodeFreshness.OFFLINE, freshness.status)
            assertEquals("connection refused", f.controller.runtimeStates.value.getValue(server.id).lastError)
        }
    }
}
