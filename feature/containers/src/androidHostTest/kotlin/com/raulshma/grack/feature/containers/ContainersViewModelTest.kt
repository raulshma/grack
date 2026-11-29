package com.raulshma.grack.feature.containers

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
import com.raulshma.grack.core.model.ComposeStack
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerImageInfo
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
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
class ContainersViewModelTest {

    private val server = Server(
        id = "srv-containers-phase4",
        name = "container-node",
        primaryHost = "10.0.0.8",
        username = "pi",
        capabilities = OsCapabilities(
            distroId = "debian",
            distro = "Debian GNU/Linux 12 (bookworm)",
            hasDocker = true,
            isRoot = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
    )

    private val container = ContainerInfo(
        id = "container-web-id",
        shortId = "container-web",
        name = "web",
        image = "nginx:1.27",
        statusText = "Up 1 hour",
    )

    private val image = ContainerImageInfo(
        id = "sha256:image-id",
        repository = "nginx",
        tag = "1.27",
        repoTag = "nginx:1.27",
    )

    /** SYNTHETIC parser fixture: only list preservation and action dispatch consume it. */
    private val containerFixture = """
        ===PS===
        container-web-id|web|nginx:1.27|running|Up 1 hour||||
        ===STATS===
    """.trimIndent()

    private class ScriptedSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(liveSsh = true, interactiveShell = true, sftp = true, portForwarding = true)
        val commands = mutableListOf<String>()
        var executeHandler: suspend (String) -> SshExecResult = { SshExecResult(0, "", "", 1L) }
        var streamHandler: suspend (String, suspend (String) -> Unit) -> SshExecResult = { _, _ -> SshExecResult(0, "", "", 1L) }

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
        ): SshExecResult {
            commands += command
            return streamHandler(command, onChunk)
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

    private class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val ssh: ScriptedSshClient,
        val viewModel: ContainersViewModel,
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
            .resolve("grack-containers-phase4-${UUID.randomUUID()}.preferences_pb")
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
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ContainersViewModel(
                controller = controller,
                repository = repository,
                canAuthenticate = { biometricAvailable },
                authenticate = { _, _ ->
                    authenticationCalls += 1
                    biometricApproved
                },
            ) as T
        })[ContainersViewModel::class.java]
        val stateCollector = launch { viewModel.uiState.collect {} }
        val preferencesCollector = launch { viewModel.preferences.collect {} }
        launch { repository.upsertServer(server) }
        repository.updatePreferences { it.copy(safeReadOnlyMode = safeMode, destructiveConfirmation = confirmation) }
        testScheduler.runCurrent()
        val harness = Harness(repository, controller, ssh, viewModel, store, dataStoreScope) { authenticationCalls }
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
    private fun Harness.mutations() = ssh.commands.filter { it.startsWith("docker ") && !it.contains(" ps") && !it.contains(" stats") }

    @Test
    fun classifiesSuccessCancellationTimeoutTransportAndTerminalFailure() {
        val success = SshExecResult(0, "", "", 4L).toOperationFeedback("Completed", "restart web")
        val timeout = SshExecResult(-1, "", "Timed out after 15s", 15L).toOperationFeedback("Completed", "restart web")
        val transport = SshExecResult(-1, "", "connection reset", 2L).toOperationFeedback("Completed", "restart web")
        val terminal = SshExecResult(2, "", "permission denied", 3L).toOperationFeedback("Completed", "restart web")
        val thrownTerminal = SshCommandException(SshExecResult(1, "", "daemon unavailable", 1L))
            .toOperationFeedback("refresh containers")
        val thrownTransport = SshCommandException(SshExecResult(-1, "", "connection reset", 1L))
            .toOperationFeedback("refresh containers", onRetry = {})
        val cancelled = CancellationException("stopped").toOperationFeedback("refresh containers")
        val transportException = IOException("socket closed").toOperationFeedback("refresh containers")

        assertEquals(OperationOutcome.SUCCESS, success.outcome)
        assertEquals(OperationOutcome.TIMED_OUT, timeout.outcome)
        assertEquals(OperationOutcome.RETRYABLE_FAILURE, transport.outcome)
        assertEquals(OperationOutcome.TERMINAL_FAILURE, terminal.outcome)
        assertEquals(OperationOutcome.TERMINAL_FAILURE, thrownTerminal.outcome)
        assertEquals(OperationOutcome.RETRYABLE_FAILURE, thrownTransport.outcome)
        assertEquals(OperationOutcome.CANCELLED, cancelled.outcome)
        assertEquals(OperationOutcome.RETRYABLE_FAILURE, transportException.outcome)
        assertNull(transport.onRetry, "an ambiguous mutating transport failure must not offer automatic replay")
        assertNotNull(thrownTransport.onRetry, "a caller-supplied refresh retry is safe")
    }

    @Test
    fun safeModeBlocksEveryMutationWithOneAuditEach() = runTest {
        withHarness(safeMode = true) { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.STOP)
            h.viewModel.performComposeStackVerb(server, ComposeStack("webstack", "/opt/webstack"), "down")
            h.viewModel.pruneUnused(server)
            h.viewModel.requestImageRemove(server, image)
            h.viewModel.requestDanglingImagePrune(server)
            testScheduler.runCurrent()

            val audits = h.audits()
            assertEquals(5, audits.size)
            assertTrue(audits.all { it.outcome == AuditOutcome.BLOCKED })
            assertTrue(h.mutations().isEmpty())
            assertEquals(OperationOutcome.BLOCKED, h.state().feedback?.outcome)
        }
    }

    @Test
    fun dismissingTwiceRecordsExactlyOneBlockedAuditAndNeverExecutes() = runTest {
        withHarness { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.STOP)
            assertNotNull(h.state().pendingConfirmation)

            h.viewModel.dismissPendingConfirmation()
            h.viewModel.dismissPendingConfirmation()
            testScheduler.runCurrent()

            val audits = h.audits().single()
            assertEquals(AuditOutcome.BLOCKED, audits.outcome)
            assertEquals(OperationOutcome.CANCELLED, h.state().feedback?.outcome)
            assertNull(h.state().pendingConfirmation)
            assertTrue(h.mutations().isEmpty())
        }
    }

    @Test
    fun confirmingTwiceExecutesAndAuditsOnlyOneSuccess() = runTest {
        withHarness { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.STOP)
            h.viewModel.confirmPendingConfirmation()
            h.viewModel.confirmPendingConfirmation()
            testScheduler.runCurrent()

            val audits = h.audits().single()
            assertEquals(AuditOutcome.SUCCESS, audits.outcome)
            assertEquals(1, h.mutations().count { it == "docker stop web" })
            assertEquals(OperationOutcome.SUCCESS, h.state().feedback?.outcome)
        }
    }

    @Test
    fun safeModeEnabledWhileDialogIsOpenBlocksAtConfirmationTime() = runTest {
        withHarness { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.REMOVE)
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            testScheduler.runCurrent()

            h.viewModel.confirmPendingConfirmation()
            testScheduler.runCurrent()

            assertEquals(AuditOutcome.BLOCKED, h.audits().single().outcome)
            assertTrue(h.mutations().isEmpty())
        }
    }

    @Test
    fun unavailableBiometricsFailClosedWithoutStagingADialog() = runTest {
        withHarness(confirmation = ConfirmationLevel.BIOMETRIC, biometricAvailable = false) { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.STOP)
            testScheduler.runCurrent()

            assertEquals(AuditOutcome.BLOCKED, h.audits().single().outcome)
            assertEquals(OperationOutcome.BLOCKED, h.state().feedback?.outcome)
            assertNull(h.state().pendingConfirmation)
            assertTrue(h.mutations().isEmpty())
            assertEquals(0, h.authenticationCalls())
        }
    }

    @Test
    fun rejectedBiometricsAreCancelledButStillBlockedInTheAuditLedger() = runTest {
        withHarness(confirmation = ConfirmationLevel.BIOMETRIC, biometricApproved = false) { h ->
            h.viewModel.requestContainerAction(server, container, ContainerAction.STOP)
            testScheduler.runCurrent()

            assertEquals(AuditOutcome.BLOCKED, h.audits().single().outcome)
            assertEquals(OperationOutcome.CANCELLED, h.state().feedback?.outcome)
            assertTrue(h.mutations().isEmpty())
            assertEquals(1, h.authenticationCalls())
        }
    }

    @Test
    fun failedRefreshPreservesLastGoodContainersAndOffersRetry() = runTest {
        withHarness { h ->
            h.ssh.executeHandler = { command ->
                if (command.contains("===PS===")) SshExecResult(0, containerFixture, "", 1L)
                else SshExecResult(0, "", "", 1L)
            }
            h.viewModel.loadContainers(server)
            testScheduler.runCurrent()
            assertEquals("web", h.state().standalone.single().name)

            h.ssh.executeHandler = { command ->
                if (command.contains("===PS===")) throw IOException("connection reset")
                SshExecResult(0, "", "", 1L)
            }
            h.viewModel.loadContainers(server)
            testScheduler.runCurrent()

            assertEquals("web", h.state().standalone.single().name)
            assertEquals(OperationOutcome.RETRYABLE_FAILURE, h.state().feedback?.outcome)
            assertTrue(h.state().feedback?.refreshFailed == true)
            assertTrue(h.state().feedback?.message?.contains("last-known") == true)
            assertNotNull(h.state().feedback?.onRetry)
            assertFalse(h.state().isLoading)
        }
    }

    @Test
    fun closingLogsAndClearingViewModelCancelEveryFollowCollector() = runTest {
        withHarness { h ->
            h.ssh.executeHandler = { SshExecResult(0, "initial log\n", "", 1L) }
            var streamCancellations = 0
            h.ssh.streamHandler = { _, onChunk ->
                onChunk("live log\n")
                try {
                    awaitCancellation()
                } finally {
                    streamCancellations += 1
                }
            }

            h.viewModel.openLogs(server, container)
            testScheduler.runCurrent()
            h.viewModel.toggleFollowLogs(server, container)
            testScheduler.runCurrent()
            assertTrue(h.state().isFollowingLogs)
            assertTrue(h.state().logsText.contains("live log"))

            h.viewModel.closeLogs()
            testScheduler.runCurrent()
            assertEquals(1, streamCancellations)
            assertFalse(h.state().isFollowingLogs)
            assertNull(h.state().logsContainer)

            h.viewModel.openLogs(server, container)
            testScheduler.runCurrent()
            h.viewModel.toggleFollowLogs(server, container)
            testScheduler.runCurrent()
            h.store.clear()
            testScheduler.runCurrent()
            assertEquals(2, streamCancellations)
        }
    }
}
