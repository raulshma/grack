package com.raulshma.grack.feature.terminal

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
import com.raulshma.grack.core.terminal.ExtraKeyCode
import com.raulshma.grack.core.terminal.ManagedTerminalTab
import com.raulshma.grack.core.terminal.TerminalConnectionState
import com.raulshma.grack.core.terminal.TerminalSessionManager
import com.raulshma.grack.core.terminal.TerminalTabHandle
import com.raulshma.grack.core.terminal.TerminalTabHandleFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hermetic Phase-5 contracts: real repository/controller, scheduler-bound fake PTYs. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class TerminalViewModelTest {

    private class FakeShell : SshShellSession {
        override val outputFlow: Flow<ByteArray> = emptyFlow()
        private val connected = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> = connected.asStateFlow()
        val sentBytes = mutableListOf<ByteArray>()
        val resizes = mutableListOf<Pair<Int, Int>>()
        var closed = false
            private set

        fun drop() { connected.value = false }
        override suspend fun sendBytes(bytes: ByteArray) { sentBytes += bytes }
        override suspend fun resizePty(cols: Int, rows: Int) { resizes += cols to rows }
        override suspend fun close() {
            closed = true
            connected.value = false
        }
    }

    private class RecordingHandle(shell: FakeShell) : TerminalTabHandle {
        override val controller
            get() = error("The platform controller is never rendered in these tests")
        val texts = mutableListOf<String>()
        val keys = mutableListOf<ExtraKeyCode>()
        val pastes = mutableListOf<String>()
        /** A reconnect swaps the underlying shell; the handle owns every attached shell. */
        private val attachedShells = mutableListOf<SshShellSession>(shell)
        var reattached = false
        var closed = false
            private set

        override fun sendText(text: String) { texts += text }
        override fun sendExtraKey(key: ExtraKeyCode) { keys += key }
        override fun pasteText(text: String) { pastes += text }
        override fun reattach(shell: SshShellSession) {
            attachedShells += shell
            reattached = true
        }
        override fun reconcileDimensions(cols: Int, rows: Int) = Unit
        override fun close() {
            closed = true
            attachedShells.forEach { kotlinx.coroutines.runBlocking { it.close() } }
        }
    }

    /** Answer-everything transport; the tests never call its non-shell operations. */
    private class StubSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )
        override suspend fun execute(server: Server, allServers: List<Server>, command: String, timeoutMs: Long, stdinText: String?): SshExecResult =
            SshExecResult(0, "", "", 0L)
        override suspend fun executeStreaming(server: Server, allServers: List<Server>, command: String, timeoutMs: Long?, stdinText: String?, onChunk: suspend (String) -> Unit): SshExecResult =
            SshExecResult(0, "", "", 0L)
        override suspend fun testConnection(server: Server, allServers: List<Server>, trustFingerprintOnFirstConnect: Boolean, transientPassword: String?): Result<HostKeyChallenge?> =
            Result.success(null)
        override suspend fun openShell(server: Server, allServers: List<Server>, cols: Int, rows: Int): SshShellSession =
            throw UnsupportedOperationException("Terminal tests inject their own opener")
        override suspend fun listFiles(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): List<RemoteFileEntry> = emptyList()
        override suspend fun readFileText(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): String = ""
        override suspend fun writeFileTextWithBackup(server: Server, allServers: List<Server>, remotePath: String, newContent: String, timeoutMs: Long): Boolean = true
        override suspend fun uploadFileText(server: Server, allServers: List<Server>, remotePath: String, content: String, timeoutMs: Long) = Unit
        override suspend fun downloadFile(server: Server, allServers: List<Server>, remotePath: String, destination: TransferSink, timeoutMs: Long?, onProgress: suspend (FileTransferProgress) -> Unit): Long = 0L
        override suspend fun uploadFile(server: Server, allServers: List<Server>, localSource: TransferSource, remotePath: String, totalSize: Long, timeoutMs: Long?, onProgress: suspend (FileTransferProgress) -> Unit): Long = 0L
        override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult = SshExecResult(0, "", "", 0L)
        override suspend fun openLocalPortForward(tunnelId: String, server: Server, allServers: List<Server>, localPort: Int, remoteHost: String, remotePort: Int): Int = localPort
        override suspend fun closePortForward(tunnelId: String) = Unit
        override suspend fun disconnect(serverId: String) = Unit
        override suspend fun disconnectIdle(maxIdleMs: Long) = Unit
    }

    private data class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val manager: TerminalSessionManager,
        val viewModel: TerminalViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val shells: MutableList<FakeShell>,
        val handles: MutableList<RecordingHandle>,
    )

    private suspend fun TestScope.withHarness(block: suspend (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-terminal-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val repository = GlassrackRepository(
            db = db,
            vault = SecureVault(context),
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(scope = dataStoreScope, produceFile = { prefsPath }),
            ),
        )
        val controller = HomelabController(repository, StubSshClient(), queryContext + SupervisorJob())
        val shells = mutableListOf<FakeShell>()
        val handles = mutableListOf<RecordingHandle>()
        val manager = TerminalSessionManager(
            shellOpener = { _, _, _ -> FakeShell().also { shells += it } },
            handleFactory = TerminalTabHandleFactory { shell, _ ->
                RecordingHandle(shell as FakeShell).also { handles += it }
            },
            preferences = repository.preferences,
            backgroundDispatcher = queryContext + SupervisorJob(),
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    TerminalViewModel(repository, controller, manager) as T
            },
        )[TerminalViewModel::class.java]
        val harness = Harness(repository, controller, manager, viewModel, store, dataStoreScope, shells, handles)
        try {
            // Start WhileSubscribed state collection before repository writes.
            val collection = backgroundScope.launch(kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)) {
                harness.viewModel.uiState.collect {}
            }
            try {
                block(harness)
            } finally {
                collection.cancel()
            }
        } finally {
            manager.shutdown()
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            testScheduler.runCurrent()
            db.close()
            Dispatchers.resetMain()
        }
    }

    private val serverA = Server(id = "srv-a", name = "alpha.example", primaryHost = "10.0.0.1")
    private val serverB = Server(id = "srv-b", name = "beta.example", primaryHost = "10.0.0.2")

    private fun Harness.activeTab(): ManagedTerminalTab =
        manager.tabs.value.single { it.tabId == manager.activeTabId.value }

    @Test
    fun existingNodeIntentSelectsAndStagesWithoutSending() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.repository.upsertServer(serverB)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.openSessionForServer(serverB.id)
            runCurrent()
            val firstTabId = h.manager.tabs.value.first().tabId

            h.viewModel.openSessionForServer(serverA.id, "systemctl status ssh")
            runCurrent()

            assertEquals(firstTabId, h.manager.activeTabId.value)
            assertEquals("systemctl status ssh", h.activeTab().reviewCommand)
            assertEquals(2, h.shells.size)
            assertTrue(h.handles.all { it.texts.isEmpty() })
            assertTrue(h.manager.commandHistory.value.isEmpty())
        }
    }

    @Test
    fun newExplicitIntentMayExecuteButReconnectDoesNotReplay() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id, "uname -a")
            runCurrent()
            assertEquals(listOf("uname -a\n"), h.handles.single().texts)

            h.shells.single().drop()
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
            assertEquals(TerminalConnectionState.CONNECTED, h.activeTab().state)
            assertEquals(listOf("uname -a\n"), h.handles.single().texts)
        }
    }

    @Test
    fun missingOrDeletedNodeProducesRecoverableErrorAndNoShell() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.repository.deleteServer(serverA.id)
            runCurrent()

            h.viewModel.openSessionForServer(serverA.id, "must not run")
            runCurrent()

            assertTrue(h.viewModel.uiState.value.errorMessage.orEmpty().contains("Node unavailable"))
            assertTrue(h.manager.tabs.value.isEmpty())
            assertTrue(h.shells.isEmpty())

            h.viewModel.clearError()
            runCurrent()
            assertNull(h.viewModel.uiState.value.errorMessage)
        }
    }

    @Test
    fun historyTapStagesReviewBufferWithoutRecordingOrSending() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.sendText("journalctl -u ssh\n")
            runCurrent()
            assertEquals(listOf("journalctl -u ssh"), h.viewModel.uiState.value.commandHistory)

            h.viewModel.stageHistoryCommand("journalctl -u ssh")
            runCurrent()

            assertEquals("journalctl -u ssh", h.activeTab().reviewCommand)
            assertFalse(h.viewModel.uiState.value.showHistoryDrawer)
            assertEquals(listOf("journalctl -u ssh\n"), h.handles.single().texts)
            assertEquals(listOf("journalctl -u ssh"), h.manager.commandHistory.value[serverA.id])

            h.viewModel.submitReviewCommand()
            runCurrent()
            assertEquals(listOf("journalctl -u ssh\n", "journalctl -u ssh\n"), h.handles.single().texts)
            assertEquals("", h.activeTab().reviewCommand)
        }
    }

    @Test
    fun reviewDraftSurvivesRouteViewModelTeardownButNotTabClose() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.updateReviewCommand("pending review")
            runCurrent()
            val tabId = h.activeTab().tabId
            val shell = h.shells.single()
            val handle = h.handles.single()

            h.store.clear()
            runCurrent()
            assertEquals(1, h.manager.tabs.value.size)
            assertFalse(shell.closed)
            assertFalse(handle.closed)
            assertEquals("pending review", h.manager.tabs.value.single().reviewCommand)

            h.manager.disconnect(tabId)
            runCurrent()
            assertTrue(h.manager.tabs.value.isEmpty())
            assertTrue(shell.closed)
        }
    }

    @Test
    fun requiredSnippetConfirmationPreviewsTargetAndDismissalSendsNothing() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            val snippet = Snippet(id = "snip", name = "Restart SSH", commandTemplate = "systemctl restart ssh", requiresConfirmation = true)

            h.viewModel.triggerSnippet(snippet)
            runCurrent()
            val pending = assertNotNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals(TerminalConfirmationKind.SNIPPET, pending.kind)
            assertEquals(listOf("alpha"), pending.targetNames)
            assertTrue(h.handles.single().texts.isEmpty())

            h.viewModel.dismissPendingConfirmation()
            runCurrent()
            assertNull(h.viewModel.uiState.value.pendingConfirmation)
            assertTrue(h.handles.single().texts.isEmpty())

            h.viewModel.triggerSnippet(snippet)
            runCurrent()
            h.viewModel.confirmPendingExecution()
            runCurrent()
            assertEquals(listOf("systemctl restart ssh\n"), h.handles.single().texts)
        }
    }

    @Test
    fun snippetWithVariablesStillRequiresConfirmationAfterSubstitution() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            val snippet = Snippet(id = "snip", name = "Inspect service", commandTemplate = "systemctl status {{service}}", requiresConfirmation = true)

            h.viewModel.triggerSnippet(snippet)
            runCurrent()
            h.viewModel.submitSnippetWithVars(mapOf("service" to "sshd"))
            runCurrent()

            assertEquals("systemctl status sshd", h.viewModel.uiState.value.pendingConfirmation?.command)
            assertTrue(h.handles.single().texts.isEmpty())
            h.viewModel.confirmPendingExecution()
            runCurrent()
            assertEquals(listOf("systemctl status sshd\n"), h.handles.single().texts)
        }
    }

    @Test
    fun optionalSnippetWithoutConfirmationRunsDirectlyOnActiveTab() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.triggerSnippet(Snippet(id = "snip", name = "Uptime", commandTemplate = "uptime"))
            runCurrent()

            assertNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals(listOf("uptime\n"), h.handles.single().texts)
        }
    }

    @Test
    fun broadcastShowsCountAndNamesAndRequiresConfirmationForTextKeysAndPaste() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.repository.upsertServer(serverB)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.openSessionForServer(serverB.id)
            runCurrent()
            h.viewModel.toggleBroadcast()
            runCurrent()

            h.viewModel.sendText("echo all\n")
            runCurrent()
            var pending = assertNotNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals(TerminalConfirmationKind.BROADCAST_INPUT, pending.kind)
            assertEquals(2, pending.targetTabIds.size)
            assertEquals(listOf("alpha", "beta"), pending.targetNames)
            assertTrue(h.handles.all { it.texts.isEmpty() })
            h.viewModel.dismissPendingConfirmation()
            runCurrent()

            h.viewModel.sendExtraKey(ExtraKeyCode.CTRL_C)
            runCurrent()
            pending = assertNotNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals(TerminalConfirmationKind.BROADCAST_KEY, pending.kind)
            assertEquals(ExtraKeyCode.CTRL_C, pending.key)
            assertTrue(h.handles.all { it.keys.isEmpty() })
            h.viewModel.confirmPendingExecution()
            runCurrent()
            assertTrue(h.handles.all { it.keys == listOf(ExtraKeyCode.CTRL_C) })

            h.viewModel.pasteFromClipboard("pasted")
            runCurrent()
            pending = assertNotNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals("pasted", pending.command)
            assertTrue(h.handles.all { it.pastes.isEmpty() })
            h.viewModel.confirmPendingExecution()
            runCurrent()
            assertTrue(h.handles.all { it.texts.lastOrNull() == "pasted" })
        }
    }

    @Test
    fun broadcastSnippetUsesCapturedTargetsAndHonorsSnippetConfirmation() = runTest {
        withHarness { h ->
            h.repository.upsertServer(serverA)
            h.repository.upsertServer(serverB)
            h.viewModel.openSessionForServer(serverA.id)
            runCurrent()
            h.viewModel.openSessionForServer(serverB.id)
            runCurrent()
            h.viewModel.toggleBroadcast()
            runCurrent()
            val snippet = Snippet(id = "snip", name = "Uptime everywhere", commandTemplate = "uptime")

            h.viewModel.triggerSnippet(snippet)
            runCurrent()
            val pending = assertNotNull(h.viewModel.uiState.value.pendingConfirmation)
            assertEquals(TerminalConfirmationKind.BROADCAST_INPUT, pending.kind)
            assertEquals(listOf("alpha", "beta"), pending.targetNames)
            assertTrue(h.handles.all { it.texts.isEmpty() })

            h.viewModel.confirmPendingExecution()
            runCurrent()
            // Reviewed broadcast input is sent verbatim; the UI owns the newline decision.
            assertTrue(h.handles.all { it.texts == listOf("uptime") })
        }
    }
}
