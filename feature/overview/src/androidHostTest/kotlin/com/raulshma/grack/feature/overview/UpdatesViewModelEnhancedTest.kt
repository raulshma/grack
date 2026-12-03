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
import com.raulshma.grack.core.designsystem.OperationFeedbackKind
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdateLogStatus
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TelemetryParsers
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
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
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class UpdatesViewModelEnhancedTest {

    private val nodeA = Server(
        id = "srv-a",
        name = "alpha",
        primaryHost = "10.0.0.5",
        username = "root",
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian 12",
            isRoot = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
    )
    private val nodeB = nodeA.copy(id = "srv-b", name = "beta", primaryHost = "10.0.0.6")

    private class FakeSsh : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(true, true, true, true)
        val commands = mutableListOf<Pair<String, String>>()
        var handler: suspend (Server, String) -> SshExecResult = { _, _ -> SshExecResult(0, "ok", "", 1L) }

        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult {
            commands += server.id to command
            return handler(server, command)
        }

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult {
            commands += server.id to command
            onChunk("streamed output\n")
            return handler(server, command)
        }

        override suspend fun testConnection(server: Server, allServers: List<Server>, trustFingerprintOnFirstConnect: Boolean, transientPassword: String?): Result<HostKeyChallenge?> = Result.success(null)
        override suspend fun openShell(server: Server, allServers: List<Server>, cols: Int, rows: Int): SshShellSession = throw UnsupportedOperationException()
        override suspend fun listFiles(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): List<RemoteFileEntry> = emptyList()
        override suspend fun readFileText(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): String = ""
        override suspend fun writeFileTextWithBackup(server: Server, allServers: List<Server>, remotePath: String, newContent: String, timeoutMs: Long): Boolean = true
        override suspend fun uploadFileText(server: Server, allServers: List<Server>, remotePath: String, content: String, timeoutMs: Long) = Unit
        override suspend fun downloadFile(server: Server, allServers: List<Server>, remotePath: String, destination: TransferSink, timeoutMs: Long?, onProgress: suspend (FileTransferProgress) -> Unit): Long = 0L
        override suspend fun uploadFile(server: Server, allServers: List<Server>, localSource: TransferSource, remotePath: String, totalBytes: Long, timeoutMs: Long?, onProgress: suspend (FileTransferProgress) -> Unit): Long = 0L
        override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult = SshExecResult(0, "", "", 0L)
        override suspend fun openLocalPortForward(tunnelId: String, server: Server, allServers: List<Server>, localPort: Int, remoteHost: String, remotePort: Int): Int = localPort
        override suspend fun closePortForward(tunnelId: String) = Unit
        override suspend fun disconnect(serverId: String) = Unit
        override suspend fun disconnectIdle(maxIdleMs: Long) = Unit
    }

    private suspend fun TestScope.withHarness(block: suspend (GlassrackRepository, HomelabController, FakeSsh, UpdatesViewModel) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-enh-upd-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dsScope = CoroutineScope(queryContext + SupervisorJob())
        val repo = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(scope = dsScope, produceFile = { prefsPath }),
            ),
        )
        val ssh = FakeSsh()
        val controller = HomelabController(repo, ssh, coroutineContext + SupervisorJob())
        controller.pollingGate.pause("updates-enhanced-test")
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    UpdatesViewModel(repo, controller, vault, { false }, { _, _ -> false }) as T
            },
        )[UpdatesViewModel::class.java]
        val collector = launch { vm.uiState.collect { } }
        repo.upsertServer(nodeA)
        repo.upsertServer(nodeB)
        testScheduler.runCurrent()
        try {
            block(repo, controller, ssh, vm)
        } finally {
            collector.cancel()
            controller.stop()
            store.clear()
            dsScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun excludingNodesSkipsThemInScanAndCounts() = runTest {
        withHarness { _, _, ssh, vm ->
            ssh.handler = { _, cmd ->
                if (cmd.contains("===OSUPD===")) {
                    SshExecResult(0, "===OSUPD===\nListing...\ncurl/bookworm 8.5.0 amd64 [upgradable from: 8.4.0]\n__APT_LIST_EXIT__=0\n", "", 1L)
                } else {
                    SshExecResult(0, "ok", "", 1L)
                }
            }

            vm.setNodeParticipating(nodeB.id, false)
            testScheduler.runCurrent()

            assertEquals(listOf(nodeA.id), vm.uiState.value.participatingServers.map { it.id })
            assertEquals(1, vm.uiState.value.excludedServerCount)

            vm.scanNow()
            testScheduler.runCurrent()

            assertTrue(ssh.commands.any { it.first == nodeA.id })
            assertTrue(ssh.commands.none { it.first == nodeB.id })
            assertEquals(1, vm.uiState.value.totalOsUpdates)

            // Disable all participating nodes -> scanNow informs user without sending SSH commands
            ssh.commands.clear()
            vm.setAllNodesParticipating(false)
            testScheduler.runCurrent()
            vm.scanNow()
            testScheduler.runCurrent()
            assertTrue(ssh.commands.isEmpty())
            assertTrue(vm.uiState.value.statusBanner?.contains("excluded", ignoreCase = true) == true)
        }
    }

    @Test
    fun perNodePackageExclusionsFilterCountsAndApplyCommand() = runTest {
        withHarness { repo, _, ssh, vm ->
            repo.updatePreferences { it.copy(destructiveConfirmation = ConfirmationLevel.NONE) }
            ssh.handler = { _, cmd ->
                when {
                    cmd.contains("===OSUPD===") -> SshExecResult(
                        0,
                        "===OSUPD===\nListing...\n" +
                            "curl/bookworm 8.5.0 amd64 [upgradable from: 8.4.0]\n" +
                            "linux-image-amd64/bookworm 6.2 amd64 [upgradable from: 6.1]\n" +
                            "__APT_LIST_EXIT__=0\n",
                        "",
                        1L,
                    )
                    cmd.contains("===REBOOTCHK===") -> SshExecResult(0, "===REBOOTCHK===\nREBOOT_REQUIRED=0\n__NR_EXIT__=skip\n", "", 1L)
                    else -> SshExecResult(0, "ok", "", 1L)
                }
            }
            vm.saveNodeUpdateConfig(
                server = nodeA,
                config = NodeUpdateConfig(enabled = true, excludedOsPackages = setOf("linux-image-amd64")),
                updatePolicy = UpdatePolicy.MANUAL,
                autoOs = false,
                autoContainers = true,
            )
            vm.setNodeParticipating(nodeB.id, false)
            testScheduler.runCurrent()

            vm.scanNow()
            testScheduler.runCurrent()
            assertEquals(1, vm.uiState.value.totalOsUpdates)

            vm.requestOsApply(nodeA)
            testScheduler.runCurrent()

            val applyCmd = ssh.commands.first { it.second.contains("apt-get") && it.second.contains("install") }.second
            assertTrue(applyCmd.contains("curl"))
            assertFalse(applyCmd.contains("linux-image-amd64"))
        }
    }

    @Test
    fun batchActionGatingExecutionAndLogsFilterWork() = runTest {
        withHarness { repo, _, ssh, vm ->
            ssh.handler = { _, cmd ->
                if (cmd.contains("===OSUPD===")) {
                    SshExecResult(0, "===OSUPD===\nListing...\ncurl/bookworm 8.5.0 amd64 [upgradable from: 8.4.0]\n__APT_LIST_EXIT__=0\n", "", 1L)
                } else {
                    SshExecResult(0, "ok", "", 1L)
                }
            }
            val batch = UpdateBatchAction(
                id = "b-ui",
                name = "UI Batch",
                scanBeforeApply = true,
                applyOsUpdates = true,
                applyComposeStacks = false,
                applyStandaloneContainers = false,
                rescanAfterApply = false,
            )
            vm.saveBatchAction(batch)
            testScheduler.runCurrent()

            // With confirmation level HOLD_TO_CONFIRM (default), batch is staged and dismissing records BLOCKED
            vm.requestRunBatchAction(batch)
            testScheduler.runCurrent()
            assertNotNull(vm.uiState.value.pendingConfirmation)
            vm.dismissPendingConfirmation()
            testScheduler.runCurrent()
            assertEquals(AuditOutcome.BLOCKED, repo.auditEntries.first { it.isNotEmpty() }.first().outcome)

            // Disable confirmation and run batch
            repo.updatePreferences { it.copy(destructiveConfirmation = ConfirmationLevel.NONE) }
            testScheduler.runCurrent()
            vm.requestRunBatchAction(batch)
            testScheduler.runCurrent()

            assertEquals(OperationFeedbackKind.SUCCESS, vm.uiState.value.statusKind)
            vm.setLogFilterKind(UpdatesLogFilterKind.BATCH)
            testScheduler.runCurrent()
            val batchLogs = vm.uiState.value.filteredLogs
            assertEquals(1, batchLogs.size)
            assertEquals(UpdateLogKind.BATCH_RUN, batchLogs.single().kind)
            assertEquals(UpdateLogStatus.SUCCEEDED, batchLogs.single().status)
            assertTrue(batchLogs.single().logText.contains("streamed output"))
        }
    }
}
