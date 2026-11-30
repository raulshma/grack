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
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.PollingGate
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TelemetryParsers
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import kotlin.test.assertTrue

/**
 * Phase E inventory QoL through the real [ServersViewModel] state path: the per-Node CPU
 * trend values the inventory sparkline renders (recent samples keyed by Node, ascending) and
 * the [ServersSortOption] selections re-ordering `uiState.servers` (Custom a pass-through of
 * the stored order). Hermetic: scripted SSH (per-Node counters so CPU deltas differentiate),
 * in-memory Room, the controller's continuous pollers paused before construction.
 *
 * FIXTURE PROVENANCE: the telemetry rows are SYNTHETIC. They exercise the sort/sparkline
 * state plumbing only and are not evidence of real-node behavior.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class ServersViewModelSortAndSparklineTest {

    /**
     * Returns the composite-probe stdout for a Node's Nth call, or null to simulate an
     * unreachable Node (execute throws, the poll records OFFLINE).
     */
    private class ScriptedSshClient(
        private val telemetryFor: (serverId: String, callIndex: Int) -> String?,
    ) : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        val callsPerServer = mutableMapOf<String, Int>()

        private fun scripted(server: Server): String? {
            val index = callsPerServer.getOrDefault(server.id, 0)
            callsPerServer[server.id] = index + 1
            return telemetryFor(server.id, index)
        }

        private suspend fun run(server: Server): SshExecResult {
            val telemetry = scripted(server)
                ?: throw java.io.IOException("connection refused (scripted)")
            return SshExecResult(0, telemetry, "", 1L)
        }

        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult =
            run(server)

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = run(server)

        override suspend fun testConnection(
            server: Server,
            allServers: List<Server>,
            trustFingerprintOnFirstConnect: Boolean,
            transientPassword: String?,
        ): Result<HostKeyChallenge?> = Result.success(null)

        override suspend fun openShell(server: Server, allServers: List<Server>, cols: Int, rows: Int): SshShellSession =
            throw UnsupportedOperationException("not used in tests")

        override suspend fun listFiles(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): List<RemoteFileEntry> =
            emptyList()

        override suspend fun readFileText(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): String = ""

        override suspend fun writeFileTextWithBackup(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            newContent: String,
            timeoutMs: Long,
        ): Boolean = true

        override suspend fun uploadFileText(server: Server, allServers: List<Server>, remotePath: String, content: String, timeoutMs: Long) = Unit

        override suspend fun downloadFile(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            destination: TransferSink,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long = 0L

        override suspend fun uploadFile(
            server: Server,
            allServers: List<Server>,
            localSource: TransferSource,
            remotePath: String,
            totalBytes: Long,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long = 0L

        override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult =
            SshExecResult(0, "", "", 0L)

        override suspend fun openLocalPortForward(
            tunnelId: String,
            server: Server,
            allServers: List<Server>,
            localPort: Int,
            remoteHost: String,
            remotePort: Int,
        ): Int = localPort

        override suspend fun closePortForward(tunnelId: String) = Unit

        override suspend fun disconnect(serverId: String) = Unit

        override suspend fun disconnectIdle(maxIdleMs: Long) = Unit
    }

    private class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val viewModel: ServersViewModel,
    )

    private suspend fun TestScope.withHarness(
        telemetryFor: (serverId: String, callIndex: Int) -> String?,
        block: suspend (Harness) -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-sort-sparkline-test-${UUID.randomUUID()}.preferences_pb")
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
        // The continuous pollers must never race the scripted client in a background loop.
        val gate = PollingGate().apply { pause("sort-sparkline-test") }
        val controller = HomelabController(
            repository,
            ScriptedSshClient(telemetryFor),
            queryContext + SupervisorJob(),
            pollingGate = gate,
        )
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
        val collector = launch { viewModel.uiState.collect { } }
        testScheduler.runCurrent()
        try {
            block(Harness(repository, controller, viewModel))
        } finally {
            collector.cancel()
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

    /**
     * Probe version matches the current parser so a poll is exactly one composite probe per
     * call — the scripted per-call telemetry below would otherwise be shifted by a
     * capabilities probe. Polls reuse the seeded instance so a successful poll's runtime
     * refresh (`updateSuccessState` copies the polled `Server`) keeps the seeded name.
     */
    private fun node(
        id: String,
        name: String,
        sortOrder: Int = 0,
    ) = Server(
        id = id,
        name = name,
        primaryHost = "10.0.0.${id.takeLast(2).padStart(2, '0')}",
        username = "tester",
        sortOrder = sortOrder,
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian GNU/Linux 12 (synthetic fixture)",
            hasDocker = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
    )

    /** First-poll counters; the scripted second call's counters set each Node's CPU delta. */
    private val baselineCpu = "cpu 0 0 0 1000 0 0 0 0 0 0"

    private fun compositeTelemetry(cpuLine: String, tempMilliC: Int = 45_000): String = """
        ===CPU===
        $cpuLine
        ===MEM===
        MemTotal: 1000000 kB
        MemAvailable: 400000 kB
        ===LOAD===
        0.10 0.20 0.30
        ===UPTIME===
        12345
        ===TEMP===
        $tempMilliC
        ===DISK===
        /dev/root 100000 25000 75000 25% /
        ===NET===
        eth0: 1000 0 0 0 0 0 0 0 2000
        ===CONTAINERS_COUNT===
    """.trimIndent()

    private fun snapshot(serverId: String, timestampEpochMs: Long, cpuPct: Float) = MetricSnapshot(
        serverId = serverId,
        timestampEpochMs = timestampEpochMs,
        cpuPct = cpuPct,
        memUsedBytes = 4L * 1024 * 1024 * 1024,
        memTotalBytes = 8L * 1024 * 1024 * 1024,
    )

    private fun ServersUiState.runtime(id: String): ServerRuntimeState =
        servers.first { it.server.id == id }

    private suspend fun TestScope.pollOnce(h: Harness, server: Server) {
        h.viewModel.pollServer(server)
        awaitUntil { h.viewModel.uiState.value.pollingServerIds.isEmpty() }
    }

    @Test
    fun sparklineSamplesArrivePerNodeAscendingFromRecordedMetrics() = runTest {
        withHarness(telemetryFor = { _, _ -> null }) { h ->
            h.repository.upsertServer(node("srv-a", "node-a"))
            h.repository.upsertServer(node("srv-b", "node-b"))
            awaitUntil { h.viewModel.uiState.value.servers.size == 2 }

            // Recorded directly (no polls): the repository's recentMetricsByServer path that
            // feeds ServerRuntimeState.history — the inventory sparkline's data source.
            val now = System.currentTimeMillis()
            h.repository.recordMetricSnapshot(snapshot("srv-a", now - 3 * 60_000L, cpuPct = 10f))
            h.repository.recordMetricSnapshot(snapshot("srv-a", now - 2 * 60_000L, cpuPct = 30f))
            h.repository.recordMetricSnapshot(snapshot("srv-a", now - 1 * 60_000L, cpuPct = 20f))
            h.repository.recordMetricSnapshot(snapshot("srv-b", now - 1 * 60_000L, cpuPct = 7f))

            awaitUntil {
                h.viewModel.uiState.value.runtime("srv-a").history.size == 3 &&
                    h.viewModel.uiState.value.runtime("srv-b").history.size == 1
            }

            val nodeA = h.viewModel.uiState.value.runtime("srv-a")
            // Ascending by timestamp — exactly the values the row renders, right edge latest.
            assertEquals(listOf(10f, 30f, 20f), nodeA.history.map { it.cpuPct })
            assertEquals(20f, nodeA.latestMetric?.cpuPct)
            // One sample only: the row hides the sparkline (no fake flat line).
            assertEquals(listOf(7f), h.viewModel.uiState.value.runtime("srv-b").history.map { it.cpuPct })
        }
    }

    @Test
    fun cpuNameAndCustomSortsReorderTheInventory() = runTest {
        withHarness(
            telemetryFor = { serverId, call ->
                when (call) {
                    0 -> compositeTelemetry(baselineCpu)
                    // Deltas against the baseline: srv-a 100%, srv-b 0%, srv-c 50%.
                    1 -> when (serverId) {
                        "srv-a" -> compositeTelemetry("cpu 100 0 100 1000 0 0 0 0 0 0")
                        "srv-b" -> compositeTelemetry("cpu 0 0 0 2000 0 0 0 0 0 0")
                        else -> compositeTelemetry("cpu 100 0 100 1200 0 0 0 0 0 0")
                    }
                    else -> null
                }
            },
        ) { h ->
            // Stored order deliberately differs from name order and from CPU order.
            val nodeA = node("srv-a", "zeta", sortOrder = 0)
            val nodeB = node("srv-b", "mike", sortOrder = 1)
            val nodeC = node("srv-c", "alpha", sortOrder = 2)
            h.repository.upsertServer(nodeA)
            h.repository.upsertServer(nodeB)
            h.repository.upsertServer(nodeC)
            awaitUntil { h.viewModel.uiState.value.servers.size == 3 }

            // Default (and Custom) is the stored sortOrder pass-through.
            assertEquals(ServersSortOption.CUSTOM, h.viewModel.uiState.value.sortOption)
            assertEquals(
                listOf("srv-a", "srv-b", "srv-c"),
                h.viewModel.uiState.value.servers.map { it.server.id },
            )

            listOf(nodeA, nodeB, nodeC).forEach { polled ->
                pollOnce(h, polled)
                pollOnce(h, polled)
            }
            awaitUntil {
                val state = h.viewModel.uiState.value
                state.runtime("srv-a").latestMetric?.cpuPct == 100f &&
                    state.runtime("srv-b").latestMetric?.cpuPct == 0f &&
                    state.runtime("srv-c").latestMetric?.cpuPct == 50f
            }

            h.viewModel.setSortOption(ServersSortOption.CPU)
            awaitUntil {
                h.viewModel.uiState.value.servers.map { it.server.id } == listOf("srv-a", "srv-c", "srv-b")
            }

            h.viewModel.setSortOption(ServersSortOption.NAME)
            awaitUntil {
                h.viewModel.uiState.value.servers.map { it.server.id } == listOf("srv-c", "srv-b", "srv-a")
            }

            // Back to Custom restores the stored-order pass-through exactly.
            h.viewModel.setSortOption(ServersSortOption.CUSTOM)
            awaitUntil {
                h.viewModel.uiState.value.sortOption == ServersSortOption.CUSTOM &&
                    h.viewModel.uiState.value.servers.map { it.server.id } == listOf("srv-a", "srv-b", "srv-c")
            }
        }
    }

    @Test
    fun statusAndLastSeenSortsRankHealthAndRecency() = runTest {
        withHarness(
            telemetryFor = { serverId, _ ->
                when (serverId) {
                    "srv-a" -> compositeTelemetry(baselineCpu) // healthy poll -> ONLINE
                    // 85 °C exceeds the warn threshold -> WARNING (degraded).
                    "srv-b" -> compositeTelemetry(baselineCpu, tempMilliC = 85_000)
                    else -> null // execute throws -> OFFLINE
                }
            },
        ) { h ->
            val nodeA = node("srv-a", "alpha", sortOrder = 0)
            val nodeB = node("srv-b", "mike", sortOrder = 1)
            val nodeC = node("srv-c", "zeta", sortOrder = 2)
            h.repository.upsertServer(nodeA)
            h.repository.upsertServer(nodeB)
            h.repository.upsertServer(nodeC)
            awaitUntil { h.viewModel.uiState.value.servers.size == 3 }

            pollOnce(h, nodeA)
            awaitUntil { h.viewModel.uiState.value.runtime("srv-a").health == ServerHealth.ONLINE }

            // Real wall-clock separation so the two lastSeen timestamps cannot collide.
            Thread.sleep(20)
            pollOnce(h, nodeB)
            awaitUntil { h.viewModel.uiState.value.runtime("srv-b").health == ServerHealth.WARNING }

            pollOnce(h, nodeC)
            awaitUntil { h.viewModel.uiState.value.runtime("srv-c").health == ServerHealth.OFFLINE }

            h.viewModel.setSortOption(ServersSortOption.STATUS)
            // online -> offline -> degraded, per the sort policy's documented ranks.
            awaitUntil {
                h.viewModel.uiState.value.servers.map { it.server.id } == listOf("srv-a", "srv-c", "srv-b")
            }

            h.viewModel.setSortOption(ServersSortOption.LAST_SEEN)
            // Most recent poll first; the never-successfully-polled node is last.
            awaitUntil {
                h.viewModel.uiState.value.servers.map { it.server.id } == listOf("srv-b", "srv-a", "srv-c")
            }
            val state = h.viewModel.uiState.value
            val lastSeenA = state.runtime("srv-a").lastSeenEpochMs
            val lastSeenB = state.runtime("srv-b").lastSeenEpochMs
            assertTrue(lastSeenA != null && lastSeenB != null && lastSeenB > lastSeenA)
        }
    }

    @Test
    fun inventorySortAndDirectionArePersistedAndReflectedInUiState() = runTest {
        withHarness(telemetryFor = { _, _ -> null }) { h ->
            h.repository.upsertServer(node("srv-a", "zeta", sortOrder = 0))
            h.repository.upsertServer(node("srv-b", "alpha", sortOrder = 1))
            awaitUntil { h.viewModel.uiState.value.servers.size == 2 }

            h.viewModel.setSortOption(ServersSortOption.NAME)
            h.viewModel.setSortDirection(ServersSortDirection.REVERSED)
            awaitUntil {
                h.viewModel.uiState.value.sortOption == ServersSortOption.NAME &&
                    h.viewModel.uiState.value.sortDirection == ServersSortDirection.REVERSED
            }
            val prefs = h.repository.preferences.first()
            assertEquals("NAME", prefs.inventorySortOption)
            assertEquals("REVERSED", prefs.inventorySortDirection)
            assertEquals(
                listOf("srv-a", "srv-b"),
                h.viewModel.uiState.value.servers.map { it.server.id },
            )
        }
    }
}
