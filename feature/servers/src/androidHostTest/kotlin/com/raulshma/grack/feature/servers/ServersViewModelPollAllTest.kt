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
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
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
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The inventory pull-to-refresh gesture fans out into per-node polls that share the detail
 * pane's [ServersViewModel.pollServer] path, with [ServersUiState.pollingServerIds] as the
 * spinner's source of truth. Hermetic: scripted SSH (gated so in-flight state is observable),
 * in-memory Room, the controller's continuous pollers paused before construction.
 *
 * FIXTURE PROVENANCE: the telemetry row below is SYNTHETIC. It exercises the poll lifecycle
 * only and is not evidence of real-node behavior.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class ServersViewModelPollAllTest {

    /** Answer-everything [SshSessionClient] whose `execute` records calls and can be held open. */
    private class GatedSshClient(private val telemetry: String) : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        /** Per-server latch: the poll stays in flight until the test releases it. */
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val executedPerServer = mutableMapOf<String, Int>()

        fun gateFor(serverId: String): CompletableDeferred<Unit> =
            gates.getOrPut(serverId) { CompletableDeferred() }

        fun release(serverId: String) {
            gateFor(serverId).complete(Unit)
        }

        private suspend fun run(server: Server, command: String): SshExecResult {
            executedPerServer[server.id] = (executedPerServer[server.id] ?: 0) + 1
            gateFor(server.id).await()
            return SshExecResult(0, telemetry, "", 1L)
        }

        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult =
            run(server, command)

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = run(server, command)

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
        val ssh: GatedSshClient,
        val viewModel: ServersViewModel,
    )

    private suspend fun TestScope.withHarness(block: suspend (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-pollall-test-${UUID.randomUUID()}.preferences_pb")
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
        // The continuous pollers must never race the gated client in a background loop.
        val gate = PollingGate().apply { pause("pollall-test") }
        val ssh = GatedSshClient(syntheticTelemetry)
        val controller = HomelabController(repository, ssh, queryContext + SupervisorJob(), pollingGate = gate)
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
            block(Harness(repository, controller, ssh, viewModel))
        } finally {
            collector.cancel()
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    /**
     * Probe version matches the current parser so a poll is exactly one composite probe per
     * node — the call count asserts below would otherwise double-count a capabilities probe.
     */
    private fun node(id: String, name: String) = Server(
        id = id,
        name = name,
        primaryHost = "10.0.0.${id.takeLast(2).padStart(2, '0')}",
        username = "tester",
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian GNU/Linux 12 (synthetic fixture)",
            hasDocker = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
    )

    private val nodeA = node("srv-a", "node-a")
    private val nodeB = node("srv-b", "node-b")

    private val syntheticTelemetry = """
        ===CPU===
        cpu 100 0 100 900 0 0 0 0 0 0
        ===MEM===
        MemTotal: 1000000 kB
        MemAvailable: 400000 kB
        ===LOAD===
        0.10 0.20 0.30
        ===UPTIME===
        12345
        ===TEMP===
        45000
        ===DISK===
        /dev/root 100000 25000 75000 25% /
        ===NET===
        eth0: 1000 0 0 0 0 0 0 0 2000
        ===CONTAINERS_COUNT===
    """.trimIndent()

    /** Gives DataStore's real file work time to answer without leaving a test loop behind. */
    private suspend fun TestScope.awaitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            testScheduler.runCurrent()
            Thread.sleep(10)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    @Test
    fun pollAllPollsEveryNodeOnceAndClearsTheInFlightSet() = runTest {
        withHarness { h ->
            h.repository.upsertServer(nodeA)
            h.repository.upsertServer(nodeB)
            awaitUntil { h.viewModel.uiState.value.servers.size == 2 }

            h.viewModel.pollAllServers()
            testScheduler.runCurrent()

            // Both polls are in flight (held by the gated transport), so the gesture's
            // spinner — derived from this set, never a separate boolean — is visible.
            assertEquals(setOf(nodeA.id, nodeB.id), h.viewModel.uiState.value.pollingServerIds)
            // Each node has dispatched exactly one composite probe, now suspended in it.
            assertEquals(2, h.ssh.executedPerServer.values.sum())

            // A second pull while the first is in flight must not double up the polls.
            h.viewModel.pollAllServers()
            testScheduler.runCurrent()
            assertEquals(2, h.ssh.executedPerServer.values.sum())

            h.ssh.release(nodeA.id)
            h.ssh.release(nodeB.id)
            awaitUntil { h.viewModel.uiState.value.pollingServerIds.isEmpty() }

            // Exactly one composite probe per node, each reporting its outcome to its node.
            assertEquals(1, h.ssh.executedPerServer[nodeA.id])
            assertEquals(1, h.ssh.executedPerServer[nodeB.id])
            val messages = h.viewModel.uiState.value.serverStatusMessages
            assertTrue(messages.getValue(nodeA.id).startsWith("Poll finished — node-a"))
            assertTrue(messages.getValue(nodeB.id).startsWith("Poll finished — node-b"))
        }
    }

    @Test
    fun singleNodePollIsSkippedWhileThatNodeIsAlreadyPolling() = runTest {
        withHarness { h ->
            h.repository.upsertServer(nodeA)
            awaitUntil { h.viewModel.uiState.value.servers.size == 1 }

            h.viewModel.pollServer(nodeA)
            testScheduler.runCurrent()
            assertEquals(setOf(nodeA.id), h.viewModel.uiState.value.pollingServerIds)

            // The detail pane's Poll button must be a no-op for the same in-flight node.
            h.viewModel.pollServer(nodeA)
            testScheduler.runCurrent()
            assertEquals(1, h.ssh.executedPerServer[nodeA.id])

            h.ssh.release(nodeA.id)
            awaitUntil { h.viewModel.uiState.value.pollingServerIds.isEmpty() }
            assertEquals(1, h.ssh.executedPerServer[nodeA.id])
            assertTrue(
                h.viewModel.uiState.value.serverStatusMessages.getValue(nodeA.id)
                    .startsWith("Poll finished — node-a"),
            )
        }
    }

    @Test
    fun bulkWakeUnderSafeModeRecordsBlockedPerNodeWithoutDispatching() = runTest {
        withHarness { h ->
            h.repository.upsertServer(nodeA)
            h.repository.upsertServer(nodeB)
            awaitUntil { h.viewModel.uiState.value.servers.size == 2 }
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            awaitUntil { h.viewModel.uiState.value.preferences.safeReadOnlyMode }

            h.viewModel.toggleNodeSelection(nodeA.id)
            h.viewModel.toggleNodeSelection(nodeB.id)
            h.viewModel.runBulkAction(BulkNodeAction.WAKE)
            testScheduler.runCurrent()

            val receipts = h.viewModel.uiState.value.bulkReceipts
            assertTrue(receipts.getValue(nodeA.id).startsWith("Blocked"))
            assertTrue(receipts.getValue(nodeB.id).startsWith("Blocked"))
            val blocked = h.repository.auditEntries.first { it.any { e -> e.outcome == com.raulshma.grack.core.model.AuditOutcome.BLOCKED } }
                .filter { it.outcome == com.raulshma.grack.core.model.AuditOutcome.BLOCKED }
            assertEquals(2, blocked.size)
        }
    }

    @Test
    fun savedViewsAndPinsArePersistedAndBounded() = runTest {
        withHarness { h ->
            repeat(15) { index -> h.viewModel.saveCurrentView("view-$index") }
            testScheduler.runCurrent()
            repeat(3) { h.viewModel.togglePinnedNode("srv-$it") }
            testScheduler.runCurrent()

            val prefs = h.repository.preferences.first()
            assertEquals(12, prefs.savedInventoryViews.size)
            assertEquals(3, prefs.pinnedServerIds.size)
            assertTrue(prefs.savedInventoryViews.all { it.name.isNotBlank() })
        }
    }
}
