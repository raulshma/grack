package com.raulshma.grack.feature.overview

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
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.CustomProbeDefinition
import com.raulshma.grack.core.model.DashboardProfile
import com.raulshma.grack.core.model.DashboardTile
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MetricKind
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.TileType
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Hermetic Overview flow tests: scripted SSH, in-memory Room and the real repository/controller.
 * The continuous controller pollers are paused before construction and stopped in finally; every
 * collector and ViewModel is also torn down there.
 *
 * FIXTURE PROVENANCE: all telemetry/container rows below are SYNTHETIC. They exercise verdict,
 * retention and lifecycle logic only and are not evidence of real-node behavior.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class OverviewViewModelTest {

    private fun node(id: String, name: String, probes: List<CustomProbeDefinition> = emptyList()) = Server(
        id = id,
        name = name,
        primaryHost = "10.0.0.$id.filter(Char::isDigit).takeLast(2).padStart(2, '0')",
        username = "tester",
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian GNU/Linux 12 (synthetic fixture)",
            hasDocker = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
        customProbes = probes,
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
        running
        exited
    """.trimIndent()

    private val syntheticContainers = """
        ===PS===
        abc123|web|nginx:1.27|running|Up 2 hours|||||
        def456|worker|worker:1|exited|Exited (0)|||||
    """.trimIndent()

    private class ScriptedSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        var handler: suspend (Server, String) -> SshExecResult = { _, _ -> SshExecResult(0, "ok", "", 1L) }
        val sent = mutableListOf<Pair<String, String?>>()

        private suspend fun run(server: Server, command: String, stdinText: String?): SshExecResult {
            sent += command to stdinText
            return handler(server, command)
        }

        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult =
            run(server, command, stdinText)

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = run(server, command, stdinText)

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

        override suspend fun uploadFileText(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            content: String,
            timeoutMs: Long,
        ) = Unit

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
        val ssh: ScriptedSshClient,
        val viewModel: OverviewViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val database: GlassrackDatabase,
    )

    private suspend fun TestScope.withHarness(
        servers: List<Server> = listOf(nodeA),
        tiles: List<DashboardTile> = emptyList(),
        block: suspend (Harness) -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-overview-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val database = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val repository = GlassrackRepository(
            db = database,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(scope = dataStoreScope, produceFile = { prefsPath }),
            ),
        )
        val gate = PollingGate().apply { pause("overview-test") }
        val ssh = ScriptedSshClient().apply {
            handler = { _, command ->
                when {
                    command.contains("===CPU===") -> SshExecResult(0, syntheticTelemetry, "", 1L)
                    command.contains("===PS===") -> SshExecResult(0, syntheticContainers, "", 1L)
                    else -> SshExecResult(0, "ok", "", 1L)
                }
            }
        }
        val controller = HomelabController(repository, ssh, queryContext + SupervisorJob(), pollingGate = gate)
        repository.ensureSeeded()
        repository.upsertDashboard(DashboardProfile(id = "dash-second", title = "Second", sortOrder = 1))
        servers.forEach { repository.upsertServer(it) }
        tiles.forEach { repository.upsertTile(it) }
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    OverviewViewModel(repository = repository, controller = controller) as T
            },
        )[OverviewViewModel::class.java]
        val collector = launch { viewModel.uiState.collect { } }
        testScheduler.runCurrent()
        val harness = Harness(repository, controller, ssh, viewModel, store, dataStoreScope, database)
        try {
            block(harness)
        } finally {
            collector.cancel()
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            database.close()
            Dispatchers.resetMain()
        }
    }

    private fun Harness.state() = viewModel.uiState.value
    private suspend fun Harness.audits() = repository.auditEntries.first { it.isNotEmpty() }
    private fun Harness.actionCommands() = ssh.sent.map { it.first }.filter { it.startsWith("docker ") || it.startsWith("podman ") }

    /** Gives DataStore's real file work time to answer without leaving a test loop behind. */
    private fun TestScope.awaitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            testScheduler.runCurrent()
            Thread.sleep(10)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    private suspend fun TestScope.setSafeMode(h: Harness, enabled: Boolean) {
        h.repository.updatePreferences { it.copy(safeReadOnlyMode = enabled) }
        awaitUntil { h.state().preferences.safeReadOnlyMode == enabled }
    }

    @Test
    fun pollNowDeduplicatesConcurrentPollsAndReportsEachNodeResult() = runTest {
        val gates = mapOf(nodeA.id to CompletableDeferred<Unit>(), nodeB.id to CompletableDeferred<Unit>())
        val calls = mutableMapOf(nodeA.id to 0, nodeB.id to 0)
        withHarness(listOf(nodeA, nodeB)) { h ->
            h.ssh.handler = { server, command ->
                if (command.contains("===CPU===")) {
                    calls[server.id] = calls.getValue(server.id) + 1
                    gates.getValue(server.id).await()
                    if (server.id == nodeB.id) throw IOException("connection dropped")
                    SshExecResult(0, syntheticTelemetry, "", 1L)
                } else {
                    SshExecResult(0, "", "", 1L)
                }
            }

            h.viewModel.refreshAll()
            h.viewModel.refreshAll()
            testScheduler.runCurrent()

            assertTrue(h.state().pollProgress.isRunning)
            assertEquals(1, calls.getValue(nodeA.id))
            assertEquals(1, calls.getValue(nodeB.id))
            assertEquals(PollStage.CONNECTING, h.state().pollProgress.nodes.getValue(nodeA.id).stage)

            gates.getValue(nodeA.id).complete(Unit)
            testScheduler.runCurrent()
            assertEquals(1, h.state().pollProgress.completed)
            assertEquals(PollStage.SUCCEEDED, h.state().pollProgress.nodes.getValue(nodeA.id).stage)
            assertTrue(h.state().pollProgress.isRunning)

            gates.getValue(nodeB.id).complete(Unit)
            testScheduler.runCurrent()
            assertEquals(2, h.state().pollProgress.completed)
            assertFalse(h.state().pollProgress.isRunning)
            assertEquals(PollStage.FAILED, h.state().pollProgress.nodes.getValue(nodeB.id).stage)
            assertEquals("connection dropped", h.state().pollProgress.nodes.getValue(nodeB.id).error)
            assertEquals("1/2 nodes refreshed · 1 failed · 0 partial", h.state().statusBanner)
        }
    }

    @Test
    fun failedRefreshRetainsTelemetryAndPinnedLastGoodDataUntilRetry() = runTest {
        val pinned = DashboardTile(
            id = "tile-web",
            dashboardId = "dash-main",
            serverId = nodeA.id,
            tileType = TileType.PINNED_CONTAINER,
            containerName = "web",
        )
        withHarness(listOf(nodeA), listOf(pinned)) { h ->
            val initial = h.state().pinnedContainerStates.getValue("${nodeA.id}:web")
            assertEquals("web", initial.container?.name)
            assertFalse(initial.isStale)

            h.viewModel.refreshAll()
            testScheduler.runCurrent()
            val metricBeforeFailure = h.controller.runtimeStates.value.getValue(nodeA.id).latestMetric
            assertNotNull(metricBeforeFailure)

            h.ssh.handler = { _, _ -> throw IOException("connection dropped") }
            h.viewModel.refreshAll()
            testScheduler.runCurrent()

            val runtime = h.controller.runtimeStates.value.getValue(nodeA.id)
            assertEquals(metricBeforeFailure, runtime.latestMetric)
            assertEquals(ServerHealth.OFFLINE, runtime.health)
            assertEquals(TelemetryFreshness.STALE, telemetryFreshness(runtime))
            val stale = h.state().pinnedContainerStates.getValue("${nodeA.id}:web")
            assertEquals("web", stale.container?.name)
            assertTrue(stale.isStale)
            assertTrue(pinnedContainerStatus(stale, System.currentTimeMillis()).startsWith("Stale · Updated"))

            h.ssh.handler = { _, command ->
                if (command.contains("===PS===")) SshExecResult(0, syntheticContainers, "", 1L)
                else SshExecResult(0, "ok", "", 1L)
            }
            h.viewModel.retryPinnedContainers(nodeA.id)
            testScheduler.runCurrent()
            val retried = h.state().pinnedContainerStates.getValue("${nodeA.id}:web")
            assertEquals("web", retried.container?.name)
            assertFalse(retried.isStale)
            assertEquals("${nodeA.name}: pinned containers refreshed", h.state().statusBanner)
        }
    }

    @Test
    fun emptyPartialContainerResultDoesNotEraseLastGoodPinnedData() = runTest {
        val pinned = DashboardTile(
            id = "tile-web",
            dashboardId = "dash-main",
            serverId = nodeA.id,
            tileType = TileType.PINNED_CONTAINER,
            containerName = "web",
        )
        withHarness(listOf(nodeA), listOf(pinned)) { h ->
            h.ssh.handler = { _, command ->
                if (command.contains("===PS===")) {
                    SshExecResult(0, "===PS===\nabc999|api|api:1|running|Up 1 hour|||||\n", "", 1L)
                } else {
                    SshExecResult(0, "ok", "", 1L)
                }
            }

            h.viewModel.retryPinnedContainers(nodeA.id)
            testScheduler.runCurrent()

            val retained = h.state().pinnedContainerStates.getValue("${nodeA.id}:web")
            assertEquals("web", retained.container?.name)
            assertTrue(retained.isStale)
            assertTrue(h.state().statusBanner.orEmpty().contains("last-good data retained"))
        }
    }

    @Test
    fun tileValidationRejectsMissingRequiredFieldsBeforeWrites() = runTest {
        withHarness { h ->
            h.viewModel.addTile(TileType.COMPOSITE_NODE, null, MetricKind.CPU_PCT, "", null, null, 1)
            h.viewModel.addTile(TileType.PINNED_CONTAINER, nodeA.id, MetricKind.CPU_PCT, "", " ", null, 1)
            h.viewModel.addTile(TileType.CUSTOM_COMMAND, nodeA.id, MetricKind.CPU_PCT, "", null, "", 1)
            testScheduler.runCurrent()

            assertTrue(h.repository.dashboardTiles.first().isEmpty())
            assertEquals("Enter the shell command", h.state().statusBanner)

            h.viewModel.addTile(TileType.PINNED_CONTAINER, nodeA.id, MetricKind.CPU_PCT, "", " web ", null, 1)
            testScheduler.runCurrent()
            h.viewModel.addTile(TileType.CUSTOM_COMMAND, nodeA.id, MetricKind.CPU_PCT, "Uptime", null, " uptime ", 1)
            testScheduler.runCurrent()

            val tiles = h.repository.dashboardTiles.first()
            assertEquals(2, tiles.size)
            assertEquals("web", tiles.single { it.tileType == TileType.PINNED_CONTAINER }.containerName)
            val custom = tiles.single { it.tileType == TileType.CUSTOM_COMMAND }
            assertEquals("uptime", custom.customCommand)
            val server = h.repository.getServerById(nodeA.id)
            assertNotNull(server)
            assertEquals("uptime", server.customProbes.single { it.id == customProbeIdForTile(custom.id) }.command)
        }
    }

    @Test
    fun deletingCustomTileRemovesOnlyItsProbeAndUndoRestoresBoth() = runTest {
        val unrelated = CustomProbeDefinition("custom_user", "User probe", "df -h")
        val server = nodeA.copy(customProbes = listOf(unrelated))
        withHarness(listOf(server)) { h ->
            h.viewModel.addTile(TileType.CUSTOM_COMMAND, nodeA.id, MetricKind.CPU_PCT, "Uptime", null, "uptime", 1)
            testScheduler.runCurrent()
            val tile = h.repository.dashboardTiles.first().single()
            val probeId = customProbeIdForTile(tile.id)

            h.viewModel.deleteTile(tile.id)
            testScheduler.runCurrent()
            assertTrue(h.repository.dashboardTiles.first().isEmpty())
            assertFalse(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == probeId })
            assertTrue(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == unrelated.id })
            assertNotNull(h.state().pendingDeletion)

            h.viewModel.undoDeletion()
            testScheduler.runCurrent()
            assertEquals(tile, h.repository.dashboardTiles.first().single())
            assertTrue(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == probeId && it.command == "uptime" })
            assertTrue(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == unrelated.id })
            assertNull(h.state().pendingDeletion)

            h.viewModel.deleteTile(tile.id)
            testScheduler.runCurrent()
            advanceTimeBy(8_001L)
            testScheduler.runCurrent()
            assertNull(h.state().pendingDeletion)
            assertTrue(h.repository.dashboardTiles.first().isEmpty())
        }
    }

    @Test
    fun undoDoesNotOverwriteAProbeEditedDuringTheUndoWindow() = runTest {
        withHarness { h ->
            h.viewModel.addTile(TileType.CUSTOM_COMMAND, nodeA.id, MetricKind.CPU_PCT, "", null, "uptime", 1)
            testScheduler.runCurrent()
            val tile = h.repository.dashboardTiles.first().single()
            val probeId = customProbeIdForTile(tile.id)
            h.viewModel.deleteTile(tile.id)
            testScheduler.runCurrent()

            val server = h.repository.getServerById(nodeA.id)!!
            h.repository.upsertServer(
                server.copy(customProbes = server.customProbes + CustomProbeDefinition(probeId, "Edited", "uptime; changed")),
            )
            h.viewModel.undoDeletion()
            testScheduler.runCurrent()

            val restoredProbe = h.repository.getServerById(nodeA.id)?.customProbes?.single { it.id == probeId }
            assertEquals("uptime; changed", restoredProbe?.command)
            assertEquals(tile, h.repository.dashboardTiles.first().single())
        }
    }

    @Test
    fun profileDeletionRemovesOwnedProbesAndUndoRestoresProfileTilesAndProbes() = runTest {
        val customTile = DashboardTile(
            id = "tile-main-custom",
            dashboardId = "dash-main",
            serverId = nodeA.id,
            tileType = TileType.CUSTOM_COMMAND,
            customCommand = "uptime",
        )
        val pinnedTile = customTile.copy(
            id = "tile-main-web",
            tileType = TileType.PINNED_CONTAINER,
            containerName = "web",
            customCommand = null,
            positionIndex = 1,
        )
        val owned = CustomProbeDefinition(customProbeIdForTile(customTile.id), "Uptime", "uptime")
        val unrelated = CustomProbeDefinition("custom_user", "User probe", "df -h")
        val server = nodeA.copy(customProbes = listOf(owned, unrelated))
        withHarness(listOf(server), listOf(customTile, pinnedTile)) { h ->
            h.viewModel.deleteDashboard("dash-main")
            testScheduler.runCurrent()

            assertTrue(h.repository.dashboards.first().none { it.id == "dash-main" })
            assertTrue(h.repository.dashboardTiles.first().none { it.dashboardId == "dash-main" })
            assertFalse(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == owned.id })
            assertTrue(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == unrelated.id })
            assertTrue(h.state().pendingDeletion?.isProfileDeletion == true)

            h.viewModel.undoDeletion()
            testScheduler.runCurrent()
            assertTrue(h.repository.dashboards.first().any { it.id == "dash-main" })
            assertEquals(listOf(customTile, pinnedTile), h.repository.dashboardTiles.first().filter { it.dashboardId == "dash-main" }.sortedBy { it.positionIndex })
            assertTrue(h.repository.getServerById(nodeA.id)?.customProbes.orEmpty().any { it.id == owned.id && it.command == owned.command })
            assertEquals("dash-main", h.state().selectedDashboardId)
            assertNull(h.state().pendingDeletion)
        }
    }

    @Test
    fun safeModeRefusalWritesExactlyOneBlockedAuditAndExecutesNothing() = runTest {
        val pinned = DashboardTile(
            id = "tile-web",
            dashboardId = "dash-main",
            serverId = nodeA.id,
            tileType = TileType.PINNED_CONTAINER,
            containerName = "web",
        )
        withHarness(listOf(nodeA), listOf(pinned)) { h ->
            setSafeMode(h,true)
            h.viewModel.triggerPinnedContainer(nodeA, "web", ContainerAction.STOP)
            testScheduler.runCurrent()

            val blocked = h.audits().single { it.outcome == AuditOutcome.BLOCKED }
            assertEquals("Container Stop: web", blocked.actionTitle)
            assertEquals("docker stop web", blocked.commandSanitized)
            assertTrue(blocked.outputSnippet.contains("Safe Read-Only Mode"))
            assertTrue(h.actionCommands().isEmpty())
            assertNull(h.state().pendingTileContainerAction)
        }
    }

    @Test
    fun dismissedDestructiveConfirmationWritesOneBlockedAuditAndRepeatedCallbacksDoNotDuplicate() = runTest {
        withHarness { h ->
            h.viewModel.triggerPinnedContainer(nodeA, "web", ContainerAction.STOP)
            assertNotNull(h.state().pendingTileContainerAction)
            h.viewModel.dismissTileContainerAction()
            h.viewModel.dismissTileContainerAction()
            h.viewModel.confirmTileContainerAction()
            testScheduler.runCurrent()

            val blocked = h.audits().single { it.outcome == AuditOutcome.BLOCKED }
            assertEquals("Dismissed the confirmation", blocked.outputSnippet)
            assertEquals(1, h.audits().count { it.outcome == AuditOutcome.BLOCKED })
            assertTrue(h.actionCommands().isEmpty())
            assertNull(h.state().pendingTileContainerAction)
        }
    }

    @Test
    fun confirmationRechecksSafeModeAndBlocksWithoutDuplicateExecutionAudit() = runTest {
        withHarness { h ->
            h.viewModel.triggerPinnedContainer(nodeA, "web", ContainerAction.STOP)
            assertNotNull(h.state().pendingTileContainerAction)
            setSafeMode(h,true)
            h.viewModel.confirmTileContainerAction()
            h.viewModel.confirmTileContainerAction()
            testScheduler.runCurrent()

            assertEquals(1, h.audits().count { it.outcome == AuditOutcome.BLOCKED })
            assertTrue(h.actionCommands().isEmpty())
            assertNull(h.state().pendingTileContainerAction)
        }
    }

    @Test
    fun confirmedExecutionProducesOneRealAuditAndNoBlockedDuplicate() = runTest {
        withHarness { h ->
            h.viewModel.triggerPinnedContainer(nodeA, "web", ContainerAction.STOP)
            h.viewModel.confirmTileContainerAction()
            testScheduler.runCurrent()

            val audits = h.audits()
            // A confirmed execution writes exactly one real outcome and no refusal entry.
            assertEquals(0, audits.count { it.outcome == AuditOutcome.BLOCKED })
            assertEquals(1, audits.count { it.outcome == AuditOutcome.SUCCESS && it.actionTitle == "Container Stop: web" })
            assertEquals(listOf("docker stop web"), h.actionCommands())
        }
    }

    @Test
    fun aSucceededTileActionStillReportsAFailedContainerRefresh() = runTest {
        val pinned = DashboardTile(
            id = "tile-web",
            dashboardId = "dash-main",
            serverId = nodeA.id,
            tileType = TileType.PINNED_CONTAINER,
            containerName = "web",
        )
        withHarness(listOf(nodeA), listOf(pinned)) { h ->
            h.ssh.handler = { _, command ->
                if (command.contains("===PS===")) {
                    SshExecResult(-1, "", "container listing unreachable", 1L)
                } else {
                    SshExecResult(0, "ok", "", 1L)
                }
            }
            h.viewModel.triggerPinnedContainer(nodeA, "web", ContainerAction.STOP)
            h.viewModel.confirmTileContainerAction()
            testScheduler.runCurrent()

            val banner = h.state().statusBanner.orEmpty()
            assertTrue(banner.contains("· refresh:"))
        }
    }

    @Test
    fun definitiveIdempotentFailureCanRetryButTransportFailureCannot() = runTest {
        withHarness { h ->
            val definitive = h.repository.startJob(nodeA.id, nodeA.name, "Container Start: web", "docker start web", 1_000L)
            h.repository.finishJob(definitive, JobPhase.FAILED, 1, 10L, "start failed")
            h.viewModel.retryJob(definitive)
            testScheduler.runCurrent()

            assertEquals(listOf("docker start web"), h.actionCommands())
            assertTrue(h.repository.activeJobs.value.any { it.id != definitive && it.phase == JobPhase.SUCCEEDED })

            val transport = h.repository.startJob(nodeA.id, nodeA.name, "Container Start: broken", "docker start broken", 2_000L)
            h.repository.finishJob(transport, JobPhase.FAILED, -1, 10L, "connection dropped")
            h.viewModel.retryJob(transport)
            testScheduler.runCurrent()

            assertEquals(listOf("docker start web"), h.actionCommands())
            assertEquals("This job is not safe to retry automatically", h.state().statusBanner)
        }
    }
}
