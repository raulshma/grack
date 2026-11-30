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
import com.raulshma.grack.core.model.TERMINAL_FONT_MAX_SP
import com.raulshma.grack.core.model.TERMINAL_FONT_MIN_SP
import com.raulshma.grack.core.model.UserPreferences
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
import com.raulshma.grack.core.terminal.TerminalSessionManager
import com.raulshma.grack.core.terminal.TerminalTabHandle
import com.raulshma.grack.core.terminal.TerminalTabHandleFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase F contracts: pinch font-size policy (clamp bounds, immediate rendering override,
 * debounced preference write) and session log capture state/export through the ViewModel.
 * Hermetic: real repository/controller on the test scheduler, controllable fake PTYs.
 * Teardown in `finally` — tests stop the loops they start.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class TerminalCaptureAndFontTest {

    // ------------------------------------------------------------- pinch policy (pure)

    @Test
    fun fontSizeFromScaleClampsToThePersistedBounds() {
        assertEquals(TERMINAL_FONT_MIN_SP, TerminalFontSizePolicy.fontSizeFromScale(13f, 0.1f))
        assertEquals(TERMINAL_FONT_MAX_SP, TerminalFontSizePolicy.fontSizeFromScale(13f, 100f))
        assertEquals(16.25f, TerminalFontSizePolicy.fontSizeFromScale(13f, 1.25f))
        assertEquals(TERMINAL_FONT_MIN_SP, TerminalFontSizePolicy.fontSizeFromScale(8f, 0.9f))
    }

    @Test
    fun fontSizeCommitDecisionIgnoresSubEpsilonJitter() {
        assertTrue(TerminalFontSizePolicy.shouldCommit(14f, 13f))
        assertFalse(TerminalFontSizePolicy.shouldCommit(13.3f, 13f))
        assertTrue(TerminalFontSizePolicy.shouldCommit(13.5f, 13f))
    }

    // ------------------------------------------------------------- harness

    private class FakeShell : SshShellSession {
        private val _output = MutableSharedFlow<ByteArray>(replay = 4, extraBufferCapacity = 256)
        override val outputFlow: Flow<ByteArray> = _output.asSharedFlow()
        private val connected = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> = connected.asStateFlow()
        val sentBytes = mutableListOf<ByteArray>()
        var closed = false
            private set

        suspend fun emitOutput(text: String) {
            _output.emit(text.encodeToByteArray())
        }

        fun drop() {
            connected.value = false
        }

        override suspend fun sendBytes(bytes: ByteArray) {
            sentBytes += bytes
        }

        override suspend fun resizePty(cols: Int, rows: Int) = Unit

        override suspend fun close() {
            closed = true
            connected.value = false
        }
    }

    private class RecordingHandle(private val shell: FakeShell) : TerminalTabHandle {
        override val controller
            get() = error("The platform controller is never rendered in these tests")
        val texts = mutableListOf<String>()

        override fun sendText(text: String) {
            texts += text
        }

        override fun sendExtraKey(key: ExtraKeyCode) = Unit
        override fun pasteText(text: String) = Unit
        override fun reattach(shell: SshShellSession) = Unit
        override fun reconcileDimensions(cols: Int, rows: Int) = Unit
        override fun close() {
            kotlinx.coroutines.runBlocking { shell.close() }
        }
    }

    private data class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val manager: TerminalSessionManager,
        val viewModel: TerminalViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val shells: MutableList<FakeShell>,
    )

    private suspend fun TestScope.withHarness(block: suspend (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-terminal-capture-test-${UUID.randomUUID()}.preferences_pb")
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
        val manager = TerminalSessionManager(
            shellOpener = { _, _, _ -> FakeShell().also { shells += it } },
            handleFactory = TerminalTabHandleFactory { shell, _ -> RecordingHandle(shell as FakeShell) },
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
        val harness = Harness(repository, controller, manager, viewModel, store, dataStoreScope, shells)
        try {
            val collection = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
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

    private class StubSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(true, true, true, true)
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

    private val serverA = Server(id = "srv-a", name = "alpha.example", primaryHost = "10.0.0.1")

    private suspend fun TestScope.openSingleTab(h: Harness): FakeShell {
        h.repository.upsertServer(serverA)
        h.viewModel.openSessionForServer(serverA.id)
        runCurrent()
        return h.shells.single()
    }

    // ------------------------------------------------------------- capture + export

    @Test
    fun captureToggleTracksActiveTabAndExportBuildsTheTranscript() = runTest {
        withHarness { h ->
            val shell = openSingleTab(h)

            // Opt-in per session: never enabled means no log to export.
            assertNull(h.viewModel.buildSessionLogExport())
            assertFalse(h.viewModel.uiState.value.hasSessionLog)

            h.viewModel.setSessionLogCapture(true)
            runCurrent()
            assertTrue(h.viewModel.uiState.value.captureEnabled)
            assertTrue(h.viewModel.uiState.value.hasSessionLog)

            shell.emitOutput("prompt$ \u001B[31mdmesg\u001B[0m\r\n")
            runCurrent()
            val export = h.viewModel.buildSessionLogExport()
            assertEquals("prompt$ dmesg\n", export)

            h.viewModel.setSessionLogCapture(false)
            runCurrent()
            assertFalse(h.viewModel.uiState.value.captureEnabled)
            // Stopped capture retains the transcript so export still works.
            assertEquals("prompt$ dmesg\n", h.viewModel.buildSessionLogExport())

            // Export feedback is dismissible and re-armed per action.
            h.viewModel.reportSessionLogExportSuccess((export ?: "").length)
            assertTrue(h.viewModel.uiState.value.captureNotice.orEmpty().contains("exported"))
            h.viewModel.clearCaptureNotice()
            assertNull(h.viewModel.uiState.value.captureNotice)
        }
    }

    @Test
    fun emptyTranscriptRefusesExportAndReportsIt() = runTest {
        withHarness { h ->
            openSingleTab(h)
            h.viewModel.setSessionLogCapture(true)
            runCurrent()
            // Capturing but nothing rendered yet: export must be refused, no content.
            assertNull(h.viewModel.buildSessionLogExport())
            h.viewModel.reportEmptySessionLogExport()
            assertTrue(h.viewModel.uiState.value.captureNotice.orEmpty().contains("Nothing to export"))
        }
    }

    @Test
    fun captureWithNoActiveTabIsANoOp() = runTest {
        withHarness { h ->
            h.viewModel.setSessionLogCapture(true)
            runCurrent()
            assertFalse(h.viewModel.uiState.value.captureEnabled)
            assertNull(h.viewModel.buildSessionLogExport())
        }
    }

    // ------------------------------------------------------------- pinch font size

    @Test
    fun pinchUpdatesRenderingImmediatelyAndDebounceWritesPreferences() = runTest {
        withHarness { h ->
            val shell = openSingleTab(h)
            runCurrent()
            assertEquals(13f, h.viewModel.uiState.value.terminalFontSizeSp)

            h.viewModel.onTerminalPinchZoom(2f)
            runCurrent()
            // Effective rendering changes immediately via the override…
            assertEquals(24f, h.viewModel.uiState.value.terminalFontSizeSp)
            // …while the persisted value is untouched before the debounce elapses.
            assertEquals(13f, h.repository.terminalFontSize())

            advanceTimeBy(TerminalFontSizePolicy.PREFERENCES_WRITE_DEBOUNCE_MS)
            runCurrent()
            assertEquals(24f, h.repository.terminalFontSize())
            // The override is released once the persisted value matches.
            assertEquals(24f, h.viewModel.uiState.value.terminalFontSizeSp)
            assertTrue(shell.sentBytes.isEmpty(), "pinch never touches the PTY")
        }
    }

    @Test
    fun rapidPinchesCoalesceIntoOnePreferenceWrite() = runTest {
        withHarness { h ->
            openSingleTab(h)

            h.viewModel.onTerminalPinchZoom(1.1f) // 13 -> 14.3
            advanceTimeBy(300)
            h.viewModel.onTerminalPinchZoom(1.1f) // 14.3 -> 15.73
            advanceTimeBy(300)
            h.viewModel.onTerminalPinchZoom(1.1f)
            advanceTimeBy(TerminalFontSizePolicy.PREFERENCES_WRITE_DEBOUNCE_MS)
            runCurrent()

            assertEquals(TerminalFontSizePolicy.fontSizeFromScale(13f, 1.1f * 1.1f * 1.1f).toInt(), h.repository.terminalFontSize().toInt())
        }
    }

    @Test
    fun pinchBelowTheDebounceQuietPeriodDoesNotWrite() = runTest {
        withHarness { h ->
            openSingleTab(h)
            h.viewModel.onTerminalPinchZoom(1.5f)
            runCurrent()
            advanceTimeBy(200)
            runCurrent()
            assertEquals(13f, h.repository.terminalFontSize())
        }
    }

    private suspend fun GlassrackRepository.terminalFontSize(): Float =
        preferences.first().terminalAppearance.fontSizeSp
}
