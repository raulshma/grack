package com.raulshma.grack.feature.settings

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.security.NotificationGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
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
 * Runbook execution: immutable preview, mixed outcomes, retry selection and Safe Mode.
 * The [FakeClient] transport is SYNTHETIC — assertions pin state transitions and audit honesty,
 * not real SSH behaviour.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class RunbookExecutionTest {

    private val nodeA = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5")
    private val nodeB = Server(id = "srv-2", name = "node-b", primaryHost = "10.0.0.6")

    private class FakeClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(true, true, true, true)
        var streamHandler: (Server) -> SshExecResult = { SshExecResult(0, "ok", "", 1L) }
        val executed = mutableListOf<Pair<String, String>>()
        override suspend fun execute(s: Server, a: List<Server>, c: String, t: Long, stdin: String?) = SshExecResult(0, "ok", "", 1L)
        override suspend fun executeStreaming(s: Server, a: List<Server>, c: String, t: Long?, stdin: String?, onChunk: suspend (String) -> Unit): SshExecResult {
            executed += s.id to c
            val result = streamHandler(s)
            if (result.stdout.isNotBlank()) onChunk(result.stdout)
            return result
        }
        override suspend fun testConnection(s: Server, a: List<Server>, trust: Boolean, p: String?) = Result.success(null)
        override suspend fun openShell(s: Server, a: List<Server>, c: Int, r: Int) = throw UnsupportedOperationException()
        override suspend fun listFiles(s: Server, a: List<Server>, p: String, t: Long): List<RemoteFileEntry> = emptyList()
        override suspend fun readFileText(s: Server, a: List<Server>, p: String, t: Long) = ""
        override suspend fun writeFileTextWithBackup(s: Server, a: List<Server>, p: String, c: String, t: Long) = true
        override suspend fun uploadFileText(s: Server, a: List<Server>, p: String, c: String, t: Long) = Unit
        override suspend fun downloadFile(s: Server, a: List<Server>, p: String, d: TransferSink, t: Long?, onProgress: suspend (FileTransferProgress) -> Unit) = 0L
        override suspend fun uploadFile(s: Server, a: List<Server>, src: TransferSource, p: String, total: Long, t: Long?, onProgress: suspend (FileTransferProgress) -> Unit) = 0L
        override suspend fun deployPublicKey(s: Server, a: List<Server>, key: String) = SshExecResult(0, "", "", 0L)
        override suspend fun openLocalPortForward(id: String, s: Server, a: List<Server>, lp: Int, rh: String, rp: Int) = lp
        override suspend fun closePortForward(id: String) = Unit
        override suspend fun disconnect(id: String) = Unit
        override suspend fun disconnectIdle(max: Long) = Unit
    }

    private data class Harness(
        val repository: GlassrackRepository,
        val viewModel: SettingsViewModel,
        val fake: FakeClient,
    )

    private inline fun withHarness(scope: TestScope, block: (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(scope.testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = scope.coroutineContext.minusKey(Job)
        val path = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
            .resolve("grack-runbook-${UUID.randomUUID()}.preferences_pb").absolutePath.toPath()
        val storeScope = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob())
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext).build()
        val repository = GlassrackRepository(
            db = db,
            vault = SecureVault(context),
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(scope = storeScope, produceFile = { path }),
            ),
        )
        val fake = FakeClient()
        val controller = HomelabController(repository, fake, scope.coroutineContext + SupervisorJob())
        val vmStore = androidx.lifecycle.ViewModelStore()
        val viewModel = androidx.lifecycle.ViewModelProvider(vmStore, object : androidx.lifecycle.ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(
                repository = repository,
                controller = controller,
                notificationGate = NotificationGate(context),
                canAuthenticate = { false },
                authenticate = { _, _ -> false },
            ) as T
        })[SettingsViewModel::class.java]
        val collector = scope.launch { viewModel.uiState.collect { } }
        scope.launch { repository.upsertServer(nodeA); repository.upsertServer(nodeB) }
        scope.testScheduler.runCurrent()
        try {
            block(Harness(repository, viewModel, fake))
        } finally {
            collector.cancel()
            controller.stop()
            vmStore.clear()
            storeScope.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    private val snippet = Snippet(
        id = "run-1",
        name = "service check",
        commandTemplate = "systemctl status {{service}}",
    )

    private suspend fun Harness.state() = viewModel.runbookExecution.first()

    @Test
    fun aStagedConfirmationCannotBeRepreparedUnderneathItself() {
        val idle = RunbookExecutionState()
        assertTrue(canReprepareRunbook(idle))
        assertEquals(false, canReprepareRunbook(idle.copy(isRunning = true)))
        assertEquals(false, canReprepareRunbook(idle.copy(pendingConfirmation = true)))
        assertEquals(false, canReprepareRunbook(idle.copy(isAuthenticating = true)))
    }

    @Test
    fun previewSnapshotsResolvedCommandTargetsAndMissingVariables() = runTest {
        withHarness(this) { h ->
            h.viewModel.prepareRunbookExecution(snippet, mapOf("service" to "sshd"))
            testScheduler.runCurrent()
            val preview = h.state().preview!!
            assertEquals("systemctl status sshd", preview.resolvedCommand)
            assertEquals(listOf("srv-1", "srv-2"), preview.targetIds)
            assertEquals(emptyList<String>(), preview.missingVariables)
            assertTrue(preview.canExecute)

            h.viewModel.prepareRunbookExecution(snippet)
            testScheduler.runCurrent()
            assertEquals(listOf("service"), h.state().preview!!.missingVariables)
            assertTrue(!h.state().preview!!.canExecute)
        }
    }

    @Test
    fun mixedOutcomesAreReportedPerNodeAndOnlyFailuresAreRetried() = runTest {
        withHarness(this) { h ->
            h.fake.streamHandler = { server ->
                if (server.id == nodeA.id) SshExecResult(1, "ok", "service missing", 1L)
                else SshExecResult(0, "running", "", 1L)
            }
            h.viewModel.prepareRunbookExecution(snippet, mapOf("service" to "sshd"))
            testScheduler.runCurrent()
            h.viewModel.requestRunbookExecution()
            testScheduler.runCurrent()

            val rows = h.state().rows
            assertEquals(RunbookRowStatus.FAILED, rows.first { it.serverId == nodeA.id }.status)
            assertEquals(RunbookRowStatus.SUCCESS, rows.first { it.serverId == nodeB.id }.status)
            assertTrue(rows.all { it.auditId != null })
            val before = h.fake.executed.size

            h.viewModel.retryFailedRunbookNodes()
            testScheduler.runCurrent()

            assertEquals(before + 1, h.fake.executed.size)
            assertEquals(nodeA.id, h.fake.executed.last().first)
            assertEquals("systemctl status sshd", h.fake.executed.last().second)
        }
    }

    @Test
    fun safeReadOnlyModeWritesOneBlockedAuditAndBlocksEveryRow() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            testScheduler.runCurrent()
            h.viewModel.prepareRunbookExecution(snippet, mapOf("service" to "sshd"))
            testScheduler.runCurrent()
            h.viewModel.requestRunbookExecution()
            testScheduler.runCurrent()

            assertTrue(h.state().rows.all { it.status == RunbookRowStatus.BLOCKED })
            assertTrue(h.fake.executed.isEmpty())
            val audits = h.repository.auditEntries.first { it.isNotEmpty() }
            assertEquals(1, audits.count { it.outcome == AuditOutcome.BLOCKED })
        }
    }

    @Test
    fun editingTheSnippetDuringExecutionCannotChangeThePreview() = runTest {
        withHarness(this) { h ->
            h.viewModel.prepareRunbookExecution(snippet, mapOf("service" to "sshd"))
            testScheduler.runCurrent()
            val before = h.state().preview!!.resolvedCommand
            h.repository.upsertSnippet(snippet.copy(commandTemplate = "rm -rf {{service}}"))
            testScheduler.runCurrent()
            h.viewModel.requestRunbookExecution()
            testScheduler.runCurrent()

            assertEquals(before, h.state().preview!!.resolvedCommand)
            assertTrue(h.fake.executed.all { it.second == "systemctl status sshd" })
        }
    }
}
