package com.raulshma.grack.feature.settings

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.BackupRestoreConflictCounts
import com.raulshma.grack.core.database.BackupRestoreCounts
import com.raulshma.grack.core.database.BackupRestorePreview
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.SshKeyAlgorithm
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.NotificationGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Settings safety and backup boundaries plus the Phase 8 known-hosts manager. Hermetic:
 * in-memory Room + real controller over a stub transport, all on the test scheduler.
 * Every collector/controller/DataStore scope is stopped in `finally`.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class SettingsKnownHostsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    /**
     * LazyColumn only composes visible items, so performScrollTo() cannot find an off-screen
     * node. Swipe until it exists, mirroring SettingsPreferencesRecoveryTest.
     */
    private fun revealText(text: String) {
        repeat(16) {
            if (composeTestRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) return
            composeTestRule.onRoot().performTouchInput { swipeUp() }
            composeTestRule.waitForIdle()
        }
    }

    private fun revealContentDescription(description: String) {
        repeat(16) {
            if (composeTestRule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()) return
            composeTestRule.onRoot().performTouchInput { swipeUp() }
            composeTestRule.waitForIdle()
        }
    }

    /** DataStore writes now run on real IO threads; give them wall-clock time to land. */
    private suspend fun TestScope.awaitUntil(timeoutMs: Long = 5_000, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            testScheduler.runCurrent()
            Thread.sleep(10)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "condition was not met within ${timeoutMs}ms")
    }

    private val server = Server(
        id = "srv-1",
        name = "node-a",
        primaryHost = "10.0.0.5",
        hostKeyFingerprint = "SHA256:trusted",
    )

    private data class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val viewModel: SettingsViewModel,
        val store: ViewModelStore,
        val dataStoreScope: CoroutineScope,
        val sshClient: StubSshClient,
        private val database: GlassrackDatabase,
    )

    private inline fun withHarness(scope: TestScope, block: (Harness) -> Unit) {
        Dispatchers.setMain(UnconfinedTestDispatcher(scope.testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = scope.coroutineContext.minusKey(kotlinx.coroutines.Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-knownhosts-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        // DataStore IO must not sit on the virtual-time dispatcher: backup apply holds a
        // real-thread Room transaction while replacing preferences.
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val repository = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(
                    scope = dataStoreScope,
                    produceFile = { prefsPath },
                ),
            ),
        )
        val sshClient = StubSshClient()
        val controller = HomelabController(repository, sshClient, scope.coroutineContext + SupervisorJob())
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    SettingsViewModel(
                        repository = repository,
                        controller = controller,
                        notificationGate = NotificationGate(context),
                        canAuthenticate = { false },
                        authenticate = { _, _ -> false },
                    ) as T
            },
        )[SettingsViewModel::class.java]
        val collector = scope.launch { viewModel.uiState.collect { } }
        scope.launch { repository.upsertServer(server) }
        scope.testScheduler.runCurrent()
        val harness = Harness(repository, controller, viewModel, store, dataStoreScope, sshClient, db)
        try {
            block(harness)
        } finally {
            collector.cancel()
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    /** Nothing in this suite performs real SSH; the stub keeps the controller hermetic. */
    private class StubSshClient : SshSessionClient {
        val executedCommands = mutableListOf<String>()
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        override suspend fun execute(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long,
            stdinText: String?,
        ): SshExecResult = SshExecResult(0, "ok", "", 1L)

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult {
            executedCommands += command
            return SshExecResult(0, "ok", "", 1L)
        }

        override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult =
            SshExecResult(0, "", "", 0L)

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

    @Test
    fun forgetClearsTheFingerprintAndAuditsConfig() = runTest {
        withHarness(this) { h ->
            assertEquals("SHA256:trusted", h.repository.getServerById(server.id)!!.hostKeyFingerprint)

            h.viewModel.forgetHostKey(h.repository.getServerById(server.id)!!)
            testScheduler.runCurrent()

            // The stored fingerprint is gone: the next connect re-runs the check.
            assertNull(h.repository.getServerById(server.id)!!.hostKeyFingerprint)
            val audit = h.repository.auditEntries.first { it.isNotEmpty() }.first()
            assertEquals(AuditCategory.CONFIG, audit.category)
            assertEquals(AuditOutcome.SUCCESS, audit.outcome)
            assertEquals("Forgot Host Key: node-a", audit.actionTitle)
            assertTrue(audit.commandSanitized.contains("forget-host-key 10.0.0.5"), audit.commandSanitized)
            // The Settings banner confirms the reset.
            assertTrue(
                h.viewModel.uiState.value.statusMessage?.contains("verifies it again") == true,
                h.viewModel.uiState.value.statusMessage ?: "",
            )
        }
    }

    @Test
    fun confirmationRequiringRunbookWaitsForExplicitBroadcastConfirmation() = runTest {
        withHarness(this) { h ->
            val snippet = Snippet(
                id = "gated",
                name = "restart worker",
                commandTemplate = "systemctl restart worker",
                requiresConfirmation = true,
            )
            h.repository.upsertSnippet(snippet)
            testScheduler.runCurrent()

            h.viewModel.broadcastSnippet(snippet)
            testScheduler.runCurrent()
            assertTrue(h.sshClient.executedCommands.isEmpty())
            assertEquals(snippet, h.viewModel.uiState.value.pendingBroadcastSnippet)

            h.viewModel.dismissBroadcastConfirmation()
            testScheduler.runCurrent()
            assertNull(h.viewModel.uiState.value.pendingBroadcastSnippet)
            assertTrue(h.sshClient.executedCommands.isEmpty())

            h.viewModel.broadcastSnippet(snippet)
            h.viewModel.confirmBroadcastSnippet()
            testScheduler.runCurrent()
            assertEquals(listOf(snippet.commandTemplate), h.sshClient.executedCommands)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("succeeded"))
        }
    }

    @Test
    fun safeReadOnlyModeBlocksEvenAConfirmedRunbookRequest() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            val snippet = Snippet(id = "gated", name = "gated", commandTemplate = "uptime", requiresConfirmation = true)
            h.repository.upsertSnippet(snippet)
            testScheduler.runCurrent()

            h.viewModel.broadcastSnippet(snippet)
            testScheduler.runCurrent()

            assertTrue(h.sshClient.executedCommands.isEmpty())
            assertNull(h.viewModel.uiState.value.pendingBroadcastSnippet)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Safe Read-Only"))
        }
    }

    @Test
    fun scheduledRunbooksCannotBecomeConfirmationGatedUntilScheduleIsRemoved() = runTest {
        withHarness(this) { h ->
            val scheduled = Snippet(
                id = "scheduled",
                name = "unattended",
                commandTemplate = "uptime",
                scheduleSpec = "every:1h",
            )
            h.repository.upsertSnippet(scheduled)
            testScheduler.runCurrent()

            h.viewModel.saveSnippet("unattended", "uptime", "", requiresConfirm = true, snippetId = scheduled.id)
            testScheduler.runCurrent()
            assertFalse(h.repository.snippets.first().single().requiresConfirmation)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Remove this runbook's schedule"))

            h.viewModel.saveSchedule(scheduled, "every:2h", emptyList())
            testScheduler.runCurrent()
            assertEquals("every:2h", h.repository.snippets.first().single().scheduleSpec)

            val gated = scheduled.copy(id = "gated", scheduleSpec = null, requiresConfirmation = true)
            h.repository.upsertSnippet(gated)
            testScheduler.runCurrent()
            h.viewModel.saveSchedule(gated, "every:30m", emptyList())
            testScheduler.runCurrent()
            assertNull(h.repository.snippets.first().first { it.id == gated.id }.scheduleSpec)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("cannot be scheduled"))
        }
    }

    @Test
    fun invalidAlertThresholdsNeverFallBackOrCreateRules() = runTest {
        withHarness(this) { h ->
            val invalid = listOf(
                AlertMetric.CPU_PCT to "",
                AlertMetric.CPU_PCT to "NaN",
                AlertMetric.CPU_PCT to "Infinity",
                AlertMetric.RAM_PCT to "100.1",
                AlertMetric.DISK_PCT to "-0.1",
                AlertMetric.TEMP_C to "200.1",
                AlertMetric.TEMP_C to "not-a-number",
                AlertMetric.SERVER_OFFLINE to "0",
                AlertMetric.SERVER_OFFLINE to "101",
                // The engine counts failed polls as integers; 3.5 would never fire.
                AlertMetric.SERVER_OFFLINE to "3.5",
            )
            invalid.forEach { (metric, raw) ->
                h.viewModel.addAlertRule("invalid", metric, raw)
                testScheduler.runCurrent()
            }
            assertTrue(h.repository.alertRules.first().isEmpty())
            assertNotNull(h.viewModel.uiState.value.statusMessage)

            h.viewModel.addAlertRule("cpu", AlertMetric.CPU_PCT, "0")
            h.viewModel.addAlertRule("offline", AlertMetric.SERVER_OFFLINE, "3")
            testScheduler.runCurrent()
            assertEquals(setOf("cpu", "offline"), h.repository.alertRules.first().map { it.name }.toSet())
        }
    }

    @Test
    fun terminalCommandRecordingPreferenceUsesTheExistingPreference() = runTest {
        withHarness(this) { h ->
            assertTrue(h.repository.preferences.first().recordTerminalCommands)
            h.viewModel.setRecordTerminalCommands(false)
            awaitUntil { !h.repository.preferences.first().recordTerminalCommands }
            assertFalse(h.repository.preferences.first().recordTerminalCommands)
        }
    }

    @Test
    fun backupPreviewIsReadOnlyUntilApplyAndMalformedRetryClearsThePlan() = runTest {
        withHarness(this) { h ->
            val bundle = h.repository.exportEncryptedBackup("passphrase", nowEpochMs = 42L)
            h.repository.upsertServer(server.copy(name = "changed locally"))
            h.repository.updatePreferences { it.copy(recordTerminalCommands = false) }
            awaitUntil { !h.repository.preferences.first().recordTerminalCommands }

            h.viewModel.applyBackupRestore()
            testScheduler.runCurrent()
            assertEquals("changed locally", h.repository.getServerById(server.id)?.name)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Preview a valid backup"))

            h.viewModel.previewBackupRestore(bundle, "passphrase")
            awaitUntil { h.viewModel.uiState.value.backupPreview != null }
            val preview = assertNotNull(
                h.viewModel.uiState.value.backupPreview,
                "preview was null; status=${h.viewModel.uiState.value.statusMessage}",
            )
            assertEquals(1, preview.counts.servers)
            assertEquals(1, preview.conflicts.servers)
            assertEquals("changed locally", h.repository.getServerById(server.id)?.name)
            assertFalse(h.repository.preferences.first().recordTerminalCommands)

            h.viewModel.applyBackupRestore()
            awaitUntil { h.viewModel.uiState.value.backupPreview == null && h.repository.getServerById(server.id)?.name == server.name }
            assertEquals(server.name, h.repository.getServerById(server.id)?.name)
            assertTrue(h.repository.preferences.first().recordTerminalCommands)
            assertNull(h.viewModel.uiState.value.backupPreview)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Preferences replaced"))

            h.viewModel.previewBackupRestore(bundle, "passphrase")
            awaitUntil { h.viewModel.uiState.value.backupPreview != null }
            assertNotNull(h.viewModel.uiState.value.backupPreview)
            h.viewModel.previewBackupRestore("not a bundle", "passphrase")
            awaitUntil { h.viewModel.uiState.value.backupPreview == null }
            assertNull(h.viewModel.uiState.value.backupPreview)
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Restore preview failed"))
            h.viewModel.applyBackupRestore()
            testScheduler.runCurrent()
            assertTrue(h.viewModel.uiState.value.statusMessage.orEmpty().contains("Preview a valid backup"))
        }
    }

    @Test
    fun backupPreviewDialogRequiresTheExplicitApplyButton() {
        var applies = 0
        val preview = BackupRestorePreview(
            payloadVersion = 2,
            exportedAtEpochMs = 42L,
            counts = BackupRestoreCounts(servers = 2, snippets = 1, sshKeyMetadata = 1),
            conflicts = BackupRestoreConflictCounts(servers = 1),
            preferencesChanged = true,
            omittedPrivateKeys = 1,
        )
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                BackupRestorePreviewDialog(preview, busy = false, onApply = { applies++ }, onDismiss = {})
            }
        }

        assertEquals(0, applies)
        composeTestRule.onNodeWithText("Records to merge/upsert: 4").assertIsDisplayed()
        composeTestRule.onNodeWithText("Matching IDs replaced: 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Nothing has been changed yet. Confirm below to apply this validated snapshot.")
            .performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Restore backup").assertIsEnabled().performClick()
        assertEquals(1, applies)
    }

    @Test
    fun deleteActionsStayPendingUntilTheConfirmationDialogIsConfirmed() = runTest {
        withHarness(this) { h ->
            val key = SshKeyRecord(
                id = "key-ui",
                alias = "lab-key",
                algorithm = SshKeyAlgorithm.ED25519,
                publicKeyOpenSsh = "ssh-ed25519 AAAA",
                fingerprintSha256 = "SHA256:abc",
                privateKeyVaultRef = "key_ui",
                createdAtEpochMs = 1L,
            )
            val snippet = Snippet(id = "snip-ui", name = "lab runbook", commandTemplate = "uptime")
            val rule = AlertRule(id = "rule-ui", name = "lab alert", metric = AlertMetric.CPU_PCT, threshold = 80f)
            h.repository.saveSshKey(key, "not-a-real-key", null)
            h.repository.upsertSnippet(snippet)
            h.repository.upsertAlertRule(rule)
            h.repository.updatePreferences { it.copy(destructiveConfirmation = ConfirmationLevel.DIALOG) }
            awaitUntil { h.viewModel.uiState.value.preferences.destructiveConfirmation == ConfirmationLevel.DIALOG }
            val context = ApplicationProvider.getApplicationContext<Context>()
            composeTestRule.setContent {
                val state by h.viewModel.uiState.collectAsState()
                GlassrackTheme(state.preferences) {
                    SettingsScreen(viewModel = h.viewModel, biometricGate = BiometricGate(context))
                }
            }
            composeTestRule.waitForIdle()

            revealContentDescription("Delete key lab-key")
            composeTestRule.onNodeWithContentDescription("Delete key lab-key")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Delete SSH key 'lab-key'?").assertIsDisplayed()
            assertEquals(1, h.repository.sshKeys.first().size)
            composeTestRule.onNodeWithText("Cancel").performClick()
            assertEquals(1, h.repository.sshKeys.first().size)

            revealContentDescription("Delete runbook lab runbook")
            composeTestRule.onNodeWithContentDescription("Delete runbook lab runbook")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Delete runbook 'lab runbook'?").assertIsDisplayed()
            assertEquals(1, h.repository.snippets.first().size)
            composeTestRule.onNodeWithText("Confirm").performClick()
            composeTestRule.waitForIdle()
            testScheduler.runCurrent()
            assertTrue(h.repository.snippets.first().isEmpty())

            revealContentDescription("Delete alert rule lab alert")
            composeTestRule.onNodeWithContentDescription("Delete alert rule lab alert")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Delete alert 'lab alert'?").assertIsDisplayed()
            assertEquals(1, h.repository.alertRules.first().size)
            composeTestRule.onNodeWithText("Confirm").performClick()
            composeTestRule.waitForIdle()
            testScheduler.runCurrent()
            assertTrue(h.repository.alertRules.first().isEmpty())
        }
    }

    @Test
    fun clearHistoryControlRequiresConfirmationBeforeInvokingManagerCallback() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(destructiveConfirmation = ConfirmationLevel.DIALOG) }
            awaitUntil { h.viewModel.uiState.value.preferences.destructiveConfirmation == ConfirmationLevel.DIALOG }
            var clears = 0
            val context = ApplicationProvider.getApplicationContext<Context>()
            composeTestRule.setContent {
                val state by h.viewModel.uiState.collectAsState()
                GlassrackTheme(state.preferences) {
                    SettingsScreen(
                        viewModel = h.viewModel,
                        biometricGate = BiometricGate(context),
                        onClearTerminalHistory = { clears++ },
                    )
                }
            }

            revealText("Clear History")
            composeTestRule.onNodeWithText("Clear History").performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Clear terminal command history?").assertIsDisplayed()
            assertEquals(0, clears)
            composeTestRule.onNodeWithText("Confirm").performClick()
            assertEquals(1, clears)
        }
    }

    @Test
    fun runbookEditorCanEnableManualConfirmation() = runTest {
        withHarness(this) { h ->
            val snippet = Snippet(id = "edit-me", name = "edit me", commandTemplate = "uptime")
            h.repository.upsertSnippet(snippet)
            testScheduler.runCurrent()
            val context = ApplicationProvider.getApplicationContext<Context>()
            composeTestRule.setContent {
                val state by h.viewModel.uiState.collectAsState()
                GlassrackTheme(state.preferences) {
                    SettingsScreen(viewModel = h.viewModel, biometricGate = BiometricGate(context))
                }
            }

            revealContentDescription("Edit runbook edit me")
            composeTestRule.onNodeWithContentDescription("Edit runbook edit me").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithContentDescription("Require confirmation before manual run")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.onNodeWithContentDescription("Require confirmation before manual run").assertIsOn()
            composeTestRule.onNodeWithText("Save").performClick()
            awaitUntil { h.repository.snippets.first().single().requiresConfirmation }
            assertTrue(h.repository.snippets.first().single().requiresConfirmation)
        }
    }
}
