package com.raulshma.grack.feature.processes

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
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.ProcessSignal
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshCommandException
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TelemetryParsers
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
import com.raulshma.grack.feature.actiongate.OperationOutcome
import com.raulshma.grack.feature.actiongate.toOperationFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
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
import java.io.IOException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class ProcessesViewModelTest {

    private val server = Server(
        id = "srv-processes-phase4",
        name = "process-node",
        primaryHost = "10.0.0.9",
        username = "pi",
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian GNU/Linux 12 (bookworm)",
            isRoot = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
    )

    private val process = ProcessInfo(
        pid = 4242,
        user = "www-data",
        cpuPct = 1f,
        memPct = 2f,
        rssKb = 2048L,
        state = "S",
        elapsed = "01:00",
        command = "nginx: worker process",
    )

    private val unit = SystemdUnit(
        name = "nginx.service",
        loadState = "loaded",
        activeState = SystemdActiveState.ACTIVE,
        subState = "running",
        description = "Nginx web server",
    )

    /** SYNTHETIC parser fixture: only list preservation and action refresh consume it. */
    private val processFixture = """
        PID USER %CPU %MEM RSS STAT ELAPSED COMMAND
        4242 www-data 1.0 2.0 2048 S 01:00 nginx: worker process
    """.trimIndent()

    private val serviceFixture = """
        ===UNITS===
        nginx.service loaded active running Nginx web server
        ===CRON===
    """.trimIndent()

    private class ScriptedSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(liveSsh = true, interactiveShell = true, sftp = true, portForwarding = true)
        val commands = mutableListOf<String>()
        var executeHandler: suspend (String) -> SshExecResult = { SshExecResult(0, "", "", 1L) }

        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult {
            commands += command
            return executeHandler(command)
        }

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = execute(server, allServers, command, timeoutMs ?: 15_000L, stdinText)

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

    private class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val vault: SecureVault,
        val ssh: ScriptedSshClient,
        val viewModel: ProcessesViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val authenticationCalls: () -> Int,
    )

    private suspend fun TestScope.withHarness(
        safeMode: Boolean = false,
        confirmation: ConfirmationLevel = ConfirmationLevel.DIALOG,
        biometricAvailable: Boolean = true,
        biometricApproved: Boolean = false,
        block: suspend (Harness) -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-processes-phase4-${UUID.randomUUID()}.preferences_pb")
            .absolutePath.toPath()
        val vault = SecureVault(context)
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val repository = GlassrackRepository(
            db,
            vault,
            PreferencesStore(PreferenceDataStoreFactory.createWithPath(scope = dataStoreScope, produceFile = { prefsPath })),
        )
        val ssh = ScriptedSshClient()
        val controller = HomelabController(repository, ssh, coroutineContext + SupervisorJob())
        val store = ViewModelStore()
        var authenticationCalls = 0
        val viewModel = ViewModelProvider(store, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ProcessesViewModel(
                controller = controller,
                repository = repository,
                vault = vault,
                canAuthenticate = { biometricAvailable },
                authenticate = { _, _ ->
                    authenticationCalls += 1
                    biometricApproved
                },
            ) as T
        })[ProcessesViewModel::class.java]
        val stateCollector = launch { viewModel.uiState.collect {} }
        val preferencesCollector = launch { viewModel.preferences.collect {} }
        launch { repository.upsertServer(server) }
        repository.updatePreferences { it.copy(safeReadOnlyMode = safeMode, destructiveConfirmation = confirmation) }
        testScheduler.runCurrent()
        val harness = Harness(repository, controller, vault, ssh, viewModel, store, dataStoreScope) { authenticationCalls }
        try {
            block(harness)
        } finally {
            stateCollector.cancel()
            preferencesCollector.cancel()
            store.clear()
            controller.stop()
            dataStoreScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun Harness.state() = viewModel.uiState.value
    private suspend fun Harness.audits() = repository.auditEntries.first { it.isNotEmpty() }
    private fun Harness.mutations() = ssh.commands.filter { it.startsWith("kill -") || it.startsWith("systemctl ") }

    @Test
    fun classifiesCommandAndTransportFailuresWithoutRawExitCodeBanners() {
        val terminal = SshExecResult(1, "", "operation not permitted", 2L)
            .toOperationFeedback("Completed", "stop nginx.service")
        val transport = SshExecResult(-1, "", "connection reset", 2L)
            .toOperationFeedback("Completed", "stop nginx.service")
        val timeout = SshExecResult(124, "", "", 30L)
            .toOperationFeedback("Completed", "stop nginx.service")
        val fetchFailure = SshCommandException(SshExecResult(2, "", "ps failed", 1L))
            .toOperationFeedback("refresh processes")
        val cancelled = CancellationException("stopped").toOperationFeedback("refresh processes")

        assertEquals(OperationOutcome.TERMINAL_FAILURE, terminal.outcome)
        assertEquals(OperationOutcome.RETRYABLE_FAILURE, transport.outcome)
        assertEquals(OperationOutcome.TIMED_OUT, timeout.outcome)
        assertEquals(OperationOutcome.TERMINAL_FAILURE, fetchFailure.outcome)
        assertEquals(OperationOutcome.CANCELLED, cancelled.outcome)
        assertTrue(terminal.message.contains("operation not permitted"))
        assertFalse(terminal.message.contains("exit 1"))
    }

    @Test
    fun safeModeBlocksSignalsAndServiceVerbsWithOneAuditEach() = runTest {
        withHarness(safeMode = true) { h ->
            h.viewModel.requestSignal(server, process, ProcessSignal.SIGTERM)
            h.viewModel.performServiceVerb(server, unit, "stop")
            testScheduler.runCurrent()

            val audits = h.audits()
            assertEquals(2, audits.size)
            assertTrue(audits.all { it.outcome == AuditOutcome.BLOCKED })
            assertTrue(h.mutations().isEmpty())
            assertEquals(OperationOutcome.BLOCKED, h.state().feedback?.outcome)
        }
    }

    @Test
    fun dismissingServiceConfirmationTwiceRecordsOneBlockedAudit() = runTest {
        withHarness { h ->
            h.viewModel.performServiceVerb(server, unit, "restart")
            h.viewModel.dismissPendingConfirmation()
            h.viewModel.dismissPendingConfirmation()
            testScheduler.runCurrent()

            assertEquals(AuditOutcome.BLOCKED, h.audits().single().outcome)
            assertEquals(OperationOutcome.CANCELLED, h.state().feedback?.outcome)
            assertTrue(h.mutations().isEmpty())
        }
    }

    @Test
    fun confirmingServiceTwiceExecutesAndAuditsOnlyOneSuccess() = runTest {
        withHarness { h ->
            h.ssh.executeHandler = { command ->
                if (command.contains("===UNITS===")) SshExecResult(0, serviceFixture, "", 1L)
                else SshExecResult(0, "", "", 1L)
            }
            h.viewModel.performServiceVerb(server, unit, "restart")
            h.viewModel.confirmPendingConfirmation()
            h.viewModel.confirmPendingConfirmation()
            testScheduler.runCurrent()

            assertEquals(AuditOutcome.SUCCESS, h.audits().single().outcome)
            assertEquals(1, h.mutations().count { it == "systemctl restart 'nginx.service'" })
            assertEquals(OperationOutcome.SUCCESS, h.state().feedback?.outcome)
        }
    }

    @Test
    fun unavailableBiometricsFailClosedForBothProcessAndServiceActions() = runTest {
        withHarness(confirmation = ConfirmationLevel.BIOMETRIC, biometricAvailable = false) { h ->
            h.viewModel.requestSignal(server, process, ProcessSignal.SIGKILL)
            h.viewModel.performServiceVerb(server, unit, "stop")
            testScheduler.runCurrent()

            val audits = h.audits()
            assertEquals(2, audits.size)
            assertTrue(audits.all { it.outcome == AuditOutcome.BLOCKED })
            assertEquals(OperationOutcome.BLOCKED, h.state().feedback?.outcome)
            assertNull(h.state().pendingConfirmation)
            assertTrue(h.mutations().isEmpty())
            assertEquals(0, h.authenticationCalls())
        }
    }

    @Test
    fun approvedBiometricsExecuteServiceWithoutFallingBackToADialog() = runTest {
        withHarness(confirmation = ConfirmationLevel.BIOMETRIC, biometricApproved = true) { h ->
            h.viewModel.performServiceVerb(server, unit, "restart")
            testScheduler.runCurrent()

            assertEquals(1, h.authenticationCalls())
            assertEquals(AuditOutcome.SUCCESS, h.audits().single().outcome)
            assertEquals(1, h.mutations().size)
            assertNull(h.state().pendingConfirmation)
        }
    }

    @Test
    fun failedProcessRefreshPreservesLastGoodRowsAndOffersRetry() = runTest {
        withHarness { h ->
            h.ssh.executeHandler = { command ->
                if (command.contains("ps -eo")) SshExecResult(0, processFixture, "", 1L)
                else SshExecResult(0, "", "", 1L)
            }
            h.viewModel.loadProcesses(server)
            testScheduler.runCurrent()
            assertEquals(4242, h.state().processes.single().pid)

            h.ssh.executeHandler = { command ->
                if (command.contains("ps -eo")) throw IOException("connection reset")
                SshExecResult(0, "", "", 1L)
            }
            h.viewModel.loadProcesses(server)
            testScheduler.runCurrent()

            assertEquals(4242, h.state().processes.single().pid)
            assertEquals(OperationOutcome.RETRYABLE_FAILURE, h.state().feedback?.outcome)
            assertTrue(h.state().feedback?.refreshFailed == true)
            assertTrue(h.state().feedback?.message?.contains("last-known") == true)
            assertNotNull(h.state().feedback?.onRetry)
            assertFalse(h.state().isLoading)
        }
    }

    @Test
    fun closingJournalAndClearingViewModelCancelCollectorsAndAuditCancellation() = runTest {
        withHarness { h ->
            var journalCancellations = 0
            h.ssh.executeHandler = { command ->
                if (command.contains("journalctl")) {
                    try {
                        awaitCancellation()
                    } finally {
                        journalCancellations += 1
                    }
                }
                SshExecResult(0, "", "", 1L)
            }

            h.viewModel.openJournal(server, unit)
            testScheduler.runCurrent()
            assertTrue(h.state().isJournalLoading)
            h.viewModel.closeJournal()
            testScheduler.runCurrent()

            assertEquals(1, journalCancellations)
            assertEquals(AuditOutcome.CANCELLED, h.audits().single().outcome)
            assertNull(h.state().journalUnit)
            assertFalse(h.state().isJournalLoading)

            h.viewModel.openJournal(server, unit)
            testScheduler.runCurrent()
            h.store.clear()
            testScheduler.runCurrent()
            assertEquals(2, journalCancellations)
        }
    }
}
