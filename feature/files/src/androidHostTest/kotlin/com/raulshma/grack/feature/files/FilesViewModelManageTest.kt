package com.raulshma.grack.feature.files

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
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

/**
 * Remote file management in [FilesViewModel] (Phase B QoL): "New folder", Delete, Rename and
 * Move. Create is mutating-only (ungated, BLOCKED by Safe Read-Only Mode at the controller);
 * delete/rename/move cross the ActionGate — Safe Read-Only Mode refuses with a BLOCKED audit
 * entry, the Confirmation level decides dialog vs immediate, and every executed item writes
 * one honest per-path receipt. Hermetic: a scriptable [SshSessionClient] fake and in-memory
 * Room under Robolectric; every test tears the controller, ViewModel, DataStore and database
 * down in `finally`.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class FilesViewModelManageTest {

    private val server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5")

    /** Minimal scriptable transport: only the directory-management ops are exercised here. */
    private class ManageTestSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        val createdDirectories = mutableListOf<String>()
        val deletedPaths = mutableListOf<String>()
        val movedPaths = mutableListOf<Pair<String, String>>()

        /** Scripted listing per browsed path; tests mutate it to observe the refresh. */
        var listHandler: (remotePath: String) -> List<RemoteFileEntry> = { emptyList() }
        val listCalls = mutableListOf<String>()
        var deleteHandler: (remotePath: String) -> Unit = { }
        var moveHandler: (fromPath: String, toPath: String) -> Boolean = { _, _ -> false }
        var createHandler: (remotePath: String) -> Unit = { }
        val executeCalls = mutableListOf<String>()
        var executeHandler: suspend (command: String) -> SshExecResult = { SshExecResult(0, "ok", "", 1L) }

        override suspend fun createRemoteDirectory(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) {
            createdDirectories += remotePath
            createHandler(remotePath)
        }

        /** The controller's Files-screen delete path: file or directory tree, one path per call. */
        override suspend fun deleteRemoteTree(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) {
            deletedPaths += remotePath
            deleteHandler(remotePath)
        }

        override suspend fun moveRemoteFileWithBackup(
            server: Server,
            allServers: List<Server>,
            fromPath: String,
            toPath: String,
            timeoutMs: Long,
        ): Boolean {
            movedPaths += fromPath to toPath
            return moveHandler(fromPath, toPath)
        }

        override suspend fun execute(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long,
            stdinText: String?,
        ): SshExecResult {
            executeCalls += command
            return executeHandler(command)
        }

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = SshExecResult(0, "ok", "", 1L)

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

        override suspend fun listFiles(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): List<RemoteFileEntry> {
            listCalls += remotePath
            return listHandler(remotePath)
        }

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

    private data class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val fake: ManageTestSshClient,
        val viewModel: FilesViewModel,
        val scope: TestScope,
    )

    private inline fun withHarness(scope: TestScope, block: (Harness) -> Unit) {
        // viewModelScope runs on Dispatchers.Main; route it through the test scheduler so
        // every gate decision, audit write and listing refresh is virtual-time deterministic.
        val mainDispatcher = UnconfinedTestDispatcher(scope.testScheduler)
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = scope.coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-manage-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        // DataStore defaults to a real Dispatchers.IO scope, which would outrun the test
        // scheduler; give it the scheduler's context so preference reads are virtual too.
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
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
        val fake = ManageTestSshClient()
        val controller = HomelabController(repository, fake, scope.coroutineContext + SupervisorJob())
        // Built through a ViewModelStore so the viewModelScope can be cancelled in `finally`
        // (ViewModel.clear() is internal; store.clear() invokes onCleared the same way the
        // real lifecycle owner does).
        val store = androidx.lifecycle.ViewModelStore()
        val viewModel = androidx.lifecycle.ViewModelProvider(
            store,
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    FilesViewModel(
                        repository = repository,
                        controller = controller,
                        vault = vault,
                        biometrics = object : com.raulshma.grack.feature.actiongate.ActionGate.BiometricAdapter {
                            override fun canAuthenticate(): Boolean = false
                            override suspend fun authenticate(title: String, subtitle: String): Boolean = false
                        },
                        transferStreams = null,
                        ioDispatcher = UnconfinedTestDispatcher(scope.testScheduler),
                    ) as T
            },
        )[FilesViewModel::class.java]
        // The gate reads preferences from the uiState StateFlow (WhileSubscribed); a live
        // collector keeps it current so Safe Read-Only Mode flips are observed immediately.
        scope.backgroundScope.launch { viewModel.uiState.collect { } }
        val harness = Harness(repository, controller, fake, viewModel, scope)
        try {
            block(harness)
        } finally {
            // Stop controller loops and the ViewModel scope so runTest's quiescence
            // drain never spins on a parked poll loop or a pending confirmation.
            harness.controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
            Dispatchers.resetMain()
        }
    }

    private fun Harness.drain() {
        scope.testScheduler.runCurrent()
    }

    /** Advances past the probe-settle delay so queued folder-size requests actually finish. */
    private fun Harness.drainSizes() {
        scope.testScheduler.advanceTimeBy(FOLDER_SIZE_PROBE_SETTLE_MS + 100L)
        scope.testScheduler.runCurrent()
    }

    private fun fileEntry(fullPath: String) = RemoteFileEntry(
        name = fullPath.substringAfterLast('/'),
        fullPath = fullPath,
        isDirectory = false,
        sizeBytes = 128L,
        permissions = "-rw-r--r--",
        modifiedEpochSec = 0L,
    )

    private fun dirEntry(fullPath: String) = RemoteFileEntry(
        name = fullPath.substringAfterLast('/'),
        fullPath = fullPath,
        isDirectory = true,
        sizeBytes = 0L,
        permissions = "drwxr-xr-x",
        modifiedEpochSec = 0L,
    )

    private fun Harness.status(): String = viewModel.filesState(server.id).statusMessage.orEmpty()

    private fun Harness.files(): List<RemoteFileEntry> = viewModel.filesState(server.id).files

    /** Current ledger snapshot; entries written before the call (after a drain) are included. */
    private suspend fun Harness.currentAudits() = repository.auditEntries.first()

    private suspend fun Harness.manageAudits(titlePrefix: String) =
        currentAudits().filter { it.actionTitle.startsWith(titlePrefix) }

    /** Null when the ledger has no entry with that title prefix yet. */
    private suspend fun Harness.manageAuditOutcomeOrNull(titlePrefix: String): AuditOutcome? =
        currentAudits().firstOrNull { it.actionTitle.startsWith(titlePrefix) }?.outcome

    private suspend fun Harness.setConfirmationNone() {
        repository.updatePreferences { it.copy(destructiveConfirmation = ConfirmationLevel.NONE) }
        drain()
    }

    // --- New folder -----------------------------------------------------------------------------

    @Test
    fun createDirectoryWritesTheFolderAndRefreshesTheListing() = runTest {
        withHarness(this) { h ->
            val listed = mutableListOf<String>()
            h.fake.listHandler = { listed.map(::dirEntry) }
            h.fake.createHandler = { created -> listed += created }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            h.viewModel.createDirectory(server, "backups")
            h.drain()

            assertEquals(listOf("/backups"), h.fake.createdDirectories)
            assertTrue(h.files().any { it.fullPath == "/backups" && it.isDirectory }, h.files().toString())
            assertTrue(h.status().contains("Created folder /backups"), h.status())

            val audit = h.manageAudits("Created Folder:").single()
            assertEquals(AuditOutcome.SUCCESS, audit.outcome)
            // The ledger's raw command is the shared builder text — exactly what the
            // transport executes (the Resolved command shared by receipt and execution).
            assertEquals("mkdir -p '/backups'", audit.commandSanitized)
            assertTrue(audit.durationMs >= 0L)
        }
    }

    @Test
    fun invalidNamesAreRejectedByPolicyWithoutAnyTransportCall() = runTest {
        withHarness(this) { h ->
            h.viewModel.loadFiles(server, "/")
            h.drain()

            for (bad in listOf("", "  ", ".", "..", "a/b", "line\nbreak")) {
                h.viewModel.createDirectory(server, bad)
                h.drain()
            }
            assertTrue(h.fake.createdDirectories.isEmpty(), h.fake.createdDirectories.toString())
            assertNull(h.manageAuditOutcomeOrNull("Created Folder:"))
            assertTrue(h.status().isNotEmpty(), "the last rejection must surface a reason")

            // The same policy guards rename targets.
            h.viewModel.requestRename(server, "/notes.txt", "../escape")
            h.drain()
            assertTrue(h.fake.movedPaths.isEmpty(), h.fake.movedPaths.toString())
            assertNull(h.manageAuditOutcomeOrNull("Moved:"))
        }
    }

    @Test
    fun safeReadOnlyModeBlocksFolderCreationWithABlockedAuditEntry() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            h.drain()

            h.viewModel.createDirectory(server, "backups")
            h.drain()

            assertTrue(h.fake.createdDirectories.isEmpty(), h.fake.createdDirectories.toString())
            val audit = h.manageAudits("Created Folder:").single()
            assertEquals(AuditOutcome.BLOCKED, audit.outcome)
            assertEquals(0L, audit.durationMs)
            assertTrue(audit.outputSnippet.contains("Safe Read-Only"), audit.outputSnippet)
        }
    }

    // --- Delete ---------------------------------------------------------------------------------

    @Test
    fun deleteRunsOneGatedAuditedOperationPerPathAndRefreshesTheListing() = runTest {
        withHarness(this) { h ->
            h.setConfirmationNone()
            val listed = mutableListOf("/keep.txt", "/gone-a.txt", "/gone-b.txt")
            h.fake.listHandler = { listed.map(::fileEntry) }
            h.fake.deleteHandler = { deleted -> listed.remove(deleted) }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            h.viewModel.requestDelete(server, listOf("/gone-a.txt", "/gone-b.txt"))
            h.drain()

            assertEquals(listOf("/gone-a.txt", "/gone-b.txt"), h.fake.deletedPaths)
            assertEquals(listOf("/keep.txt"), h.files().map { it.fullPath })

            val audits = h.manageAudits("Deleted:")
            assertEquals(2, audits.size)
            assertTrue(audits.all { it.outcome == AuditOutcome.SUCCESS })
            assertEquals("sftp rm /gone-a.txt", audits.first { it.actionTitle == "Deleted: /gone-a.txt" }.commandSanitized)
            assertTrue(h.status().contains("Delete completed for 2 items"), h.status())
        }
    }

    @Test
    fun safeReadOnlyModeBlocksDeleteWithABlockedAuditEntryAndNoDispatch() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            h.drain()

            h.viewModel.requestDelete(server, listOf("/locked.bin", "/locked2.bin"))
            h.drain()

            assertTrue(h.fake.deletedPaths.isEmpty(), h.fake.deletedPaths.toString())
            val audits = h.manageAudits("Blocked Delete")
            assertEquals(1, audits.size)
            assertEquals(AuditOutcome.BLOCKED, audits.single().outcome)
            assertEquals(null, audits.single().exitCode)
            assertTrue(audits.single().outputSnippet.contains("Safe Read-Only Mode is active"), audits.single().outputSnippet)
            assertTrue(h.status().contains("Blocked"), h.status())
        }
    }

    @Test
    fun stagedConfirmationExecutesOnlyAfterConfirmAndDismissalRecordsTheRefusal() = runTest {
        withHarness(this) { h ->
            // Default Confirmation level is HOLD_TO_CONFIRM: the gate stages, nothing runs.
            h.viewModel.requestDelete(server, listOf("/staged.txt"))
            h.drain()

            val pending = h.viewModel.filesState(server.id).pendingConfirmation
            assertNotNull(pending)
            assertEquals("Delete staged.txt?", pending.dialogTitle)
            assertTrue(pending.dialogDescription.contains("Permanently removes /staged.txt"))
            assertTrue(h.fake.deletedPaths.isEmpty())

            h.viewModel.confirmPendingAction()
            h.drain()

            assertEquals(listOf("/staged.txt"), h.fake.deletedPaths)
            assertNull(h.viewModel.filesState(server.id).pendingConfirmation)
            assertEquals(AuditOutcome.SUCCESS, h.manageAudits("Deleted:").single().outcome)

            // A dismissed confirmation is a refused Destructive action: BLOCKED, no dispatch.
            h.viewModel.requestDelete(server, listOf("/never.txt"))
            h.drain()
            assertNotNull(h.viewModel.filesState(server.id).pendingConfirmation)
            h.viewModel.dismissPendingAction()
            h.drain()

            assertTrue("/never.txt" !in h.fake.deletedPaths)
            val refusal = h.manageAudits("Blocked Delete").single()
            assertEquals(AuditOutcome.BLOCKED, refusal.outcome)
            assertTrue(refusal.outputSnippet.contains("dismissed"), refusal.outputSnippet)
        }
    }

    // --- Rename / Move --------------------------------------------------------------------------

    @Test
    fun renameSuccessMovesWithinTheDirectoryAndUpdatesTheListing() = runTest {
        withHarness(this) { h ->
            h.setConfirmationNone()
            val listed = mutableListOf("/old-name.txt")
            h.fake.listHandler = { listed.map(::fileEntry) }
            h.fake.moveHandler = { from, to ->
                if (listed.remove(from)) {
                    listed += to
                    true
                } else {
                    false
                }
            }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            h.viewModel.requestRename(server, "/old-name.txt", "renamed.txt")
            h.drain()

            assertEquals(listOf("/old-name.txt" to "/renamed.txt"), h.fake.movedPaths)
            assertEquals(listOf("/renamed.txt"), h.files().map { it.fullPath })
            assertTrue(h.status().contains("Rename completed: renamed.txt"), h.status())

            val audit = h.manageAudits("Moved:").single()
            assertEquals(AuditOutcome.SUCCESS, audit.outcome)
            assertEquals("sftp rename /old-name.txt -> /renamed.txt", audit.commandSanitized)
        }
    }

    @Test
    fun moveBatchTargetsTheRequestedDirectoryOneReceiptPerPath() = runTest {
        withHarness(this) { h ->
            h.setConfirmationNone()
            h.viewModel.loadFiles(server, "/media")
            h.drain()

            h.viewModel.requestMove(server, listOf("/media/a.bin", "/media/b.bin"), "/archive")
            h.drain()

            assertEquals(
                listOf("/media/a.bin" to "/archive/a.bin", "/media/b.bin" to "/archive/b.bin"),
                h.fake.movedPaths,
            )
            val audits = h.manageAudits("Moved:")
            assertEquals(2, audits.size)
            assertTrue(audits.all { it.outcome == AuditOutcome.SUCCESS })
            assertTrue(h.status().contains("Move completed for 2 items"), h.status())
        }
    }

    @Test
    fun movingADirectoryIntoItselfIsRefusedBeforeTheGate() = runTest {
        withHarness(this) { h ->
            h.viewModel.loadFiles(server, "/media")
            h.drain()

            h.viewModel.requestMove(server, listOf("/media"), "/media/inner")
            h.drain()

            assertTrue(h.fake.movedPaths.isEmpty(), h.fake.movedPaths.toString())
            assertTrue(h.status().contains("Cannot move media into itself"), h.status())
        }
    }

    @Test
    fun movingItemsThatAlreadySitInTheTargetDirectoryIsRefusedWithoutADispatch() = runTest {
        withHarness(this) { h ->
            h.viewModel.loadFiles(server, "/media")
            h.drain()

            h.viewModel.requestMove(server, listOf("/media/a.bin"), "/media")
            h.drain()

            assertTrue(h.fake.movedPaths.isEmpty(), h.fake.movedPaths.toString())
            assertTrue(h.status().contains("already in /media"), h.status())
        }
    }

    // --- Staged node copy and folder size (Files UX pass) ----------------------------------------

    @Test
    fun stagedSelectionSurvivesDirectoryAndNodeChangesAndIsPersisted() = runTest {
        withHarness(this) { h ->
            val second = Server(id = "srv-2", name = "node-b", primaryHost = "10.0.0.6")
            h.repository.upsertServer(second)
            h.fake.listHandler = { listOf(dirEntry("/docs")) }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            h.viewModel.stageNodeCopySelection(server, listOf("/docs/a.txt"))
            h.drain()
            h.viewModel.loadFiles(server, "/docs")
            h.drain()
            assertEquals(setOf("/docs/a.txt"), h.viewModel.stagedPathsFor(server.id))

            h.viewModel.selectServer(second.id)
            h.drain()
            assertEquals(setOf("/docs/a.txt"), h.viewModel.stagedPathsFor(server.id))
            assertTrue(h.viewModel.stagedPathsFor(second.id).isEmpty())

            val prefs = h.repository.preferences.first()
            assertEquals(server.id, prefs.pendingNodeCopySourceId)
            assertEquals(setOf("/docs/a.txt"), prefs.pendingNodeCopyPaths)

            h.viewModel.toggleNodeCopySelection(server, "/docs/a.txt")
            h.drain()
            assertTrue(h.viewModel.stagedPathsFor(server.id).isEmpty())
            assertNull(h.repository.preferences.first().pendingNodeCopySourceId)
        }
    }

    @Test
    fun droppingTheSourceNodeClearsTheStagedSelection() = runTest {
        withHarness(this) { h ->
            val second = Server(id = "srv-2", name = "node-b", primaryHost = "10.0.0.6")
            h.repository.upsertServer(second)
            h.fake.listHandler = { emptyList() }
            h.viewModel.selectServer(second.id)
            h.drain()

            h.viewModel.stageNodeCopySelection(server, listOf("/a.txt"))
            h.drain()
            h.repository.deleteServer(server.id)
            h.drain()

            assertTrue(h.viewModel.stagedPathsFor(server.id).isEmpty())
            assertTrue(h.status().contains("source node is no longer available"), h.status())
        }
    }

    @Test
    fun folderSizeIsCachedAcrossNavigationAndInvalidatedByMutation() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { listOf(dirEntry("/big")) }
            h.fake.executeHandler = { command ->
                assertEquals("du -sk -- '/big'", command)
                SshExecResult(0, "4096\t/big\n", "", 1L)
            }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            val folder = dirEntry("/big")
            h.viewModel.requestFolderSize(server, folder)
            h.drainSizes()
            val known = h.viewModel.folderSizes.value[server.id]?.get("/big")
            assertEquals(4096L * 1024L, known?.bytes)
            assertNull(known?.itemCount, "the single-walk probe does not request a descendant count")

            val callsAfterFirst = h.fake.executeCalls.size
            repeat(3) { h.viewModel.requestFolderSize(server, folder) }
            h.drainSizes()
            assertEquals(callsAfterFirst, h.fake.executeCalls.size, "duplicate probes must coalesce")

            // Navigation keeps the measurement: re-listing a directory is not a subtree change.
            h.viewModel.loadFiles(server, "/big")
            h.drain()
            h.viewModel.loadFiles(server, "/")
            h.drain()
            h.viewModel.requestFolderSize(server, folder)
            h.drainSizes()
            assertEquals(callsAfterFirst, h.fake.executeCalls.size, "navigation must reuse a fresh size")

            // A real mutation does invalidate, so the next probe is a fresh calculation.
            h.viewModel.createDirectory(server, "new")
            h.drain()
            h.viewModel.requestFolderSize(server, folder)
            h.drainSizes()
            assertTrue(h.fake.executeCalls.size > callsAfterFirst, "mutation must invalidate the cache")
        }
    }

    @Test
    fun sizeProbesAreDebouncedSerializedAndFailuresAreNotRetriedOnNavigation() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { listOf(dirEntry("/a"), dirEntry("/b"), dirEntry("/c")) }
            var inFlight = 0
            var maxInFlight = 0
            h.fake.executeHandler = {
                inFlight++
                maxInFlight = maxOf(maxInFlight, inFlight)
                kotlinx.coroutines.delay(10)
                inFlight--
                SshExecResult(1, "", "Permission denied", 1L)
            }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            listOf("/a", "/b", "/c").forEach { h.viewModel.requestFolderSize(server, dirEntry(it)) }
            h.drain() // before the settle delay: no walk has started
            assertTrue(h.fake.executeCalls.isEmpty())
            h.drainSizes()
            assertEquals(3, h.fake.executeCalls.size)
            assertEquals(1, maxInFlight, "only one recursive walk may run at a time")

            val failed = h.viewModel.folderSizes.value[server.id]?.get("/a")
            assertNull(failed?.bytes)
            assertTrue(failed?.error?.contains("Permission denied") == true)

            val callsAfterFirstPass = h.fake.executeCalls.size
            h.viewModel.loadFiles(server, "/a")
            h.drain()
            h.viewModel.loadFiles(server, "/")
            h.drain()
            h.viewModel.requestFolderSize(server, dirEntry("/a"))
            h.drainSizes()
            assertEquals(callsAfterFirstPass, h.fake.executeCalls.size, "navigation must not retry a failure")
        }
    }

    @Test
    fun navigatingBeforeTheProbeSettlesSkipsTheAbandonedRequest() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { listOf(dirEntry("/big")) }
            h.fake.executeHandler = { SshExecResult(0, "4096\t/big\n", "", 1L) }
            h.viewModel.loadFiles(server, "/")
            h.drain()

            h.viewModel.requestFolderSize(server, dirEntry("/big"))
            // The user left the directory before the settle delay expired; no walk is worth it.
            h.viewModel.loadFiles(server, "/big")
            h.drain()
            h.drainSizes()

            assertEquals(0, h.fake.executeCalls.size)
        }
    }

    @Test
    fun inFlightSizeProbeIsCancelledByMutationInvalidation() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { listOf(dirEntry("/big")) }
            val gate = CompletableDeferred<Unit>()
            h.fake.executeHandler = {
                gate.await()
                SshExecResult(0, "4096\t/big\n", "", 1L)
            }
            h.viewModel.loadFiles(server, "/")
            h.drain()
            h.viewModel.requestFolderSize(server, dirEntry("/big"))
            h.drainSizes()
            assertEquals(1, h.fake.executeCalls.size)
            // Recomposition while the walk is parked must not start a second one.
            h.viewModel.requestFolderSize(server, dirEntry("/big"))
            h.drainSizes()
            assertEquals(1, h.fake.executeCalls.size)

            h.viewModel.createDirectory(server, "new") // invalidates and cancels the in-flight walk
            h.drain()
            gate.complete(Unit)
            h.drain()
            assertTrue(h.viewModel.folderSizes.value[server.id].isNullOrEmpty())
        }
    }

    @Test
    fun coldStartRestoresThePersistedDirectoryWithOneListing() = runTest {
        withHarness(this) { h ->
            h.repository.upsertServer(server)
            h.repository.updatePreferences {
                it.copy(lastFilesPathsByServerId = mapOf(server.id to "/docs"))
            }
            h.drain()
            h.fake.listHandler = { emptyList() }

            h.viewModel.ensureFilesLoaded(server)
            h.viewModel.ensureFilesLoaded(server)
            h.drain()

            assertEquals(listOf("/docs"), h.fake.listCalls)
        }
    }

    @Test
    fun selectingANodeStartsExactlyOneListing() = runTest {
        withHarness(this) { h ->
            h.repository.upsertServer(server)
            h.drain()
            h.fake.listHandler = { emptyList() }

            h.viewModel.selectServer(server.id)
            h.drain()

            assertEquals(listOf("/"), h.fake.listCalls)
        }
    }

    @Test
    fun browserPresentationStateIsPerNodeAndSurvivesANodeSwitch() = runTest {
        withHarness(this) { h ->
            val other = server.copy(id = "srv-2", name = "node-b")
            h.viewModel.setFileQuery(server.id, "nginx")
            h.viewModel.setFileSort(server.id, RemoteFileSort.MODIFIED)
            h.viewModel.setShowHiddenFiles(server.id, true)
            h.viewModel.selectServer(other.id)

            val current = h.viewModel.filesState(server.id)
            assertEquals("nginx", current.fileQuery)
            assertEquals(RemoteFileSort.MODIFIED, current.fileSort)
            assertTrue(current.showHiddenFiles)
            // Another node starts with its own neutral presentation state.
            val fresh = h.viewModel.filesState(other.id)
            assertEquals("", fresh.fileQuery)
            assertEquals(RemoteFileSort.NAME, fresh.fileSort)
            assertFalse(fresh.showHiddenFiles)

            h.viewModel.setFileQuery(other.id, "db")
            assertEquals("nginx", h.viewModel.filesState(server.id).fileQuery)
            assertEquals("db", h.viewModel.filesState(other.id).fileQuery)
        }
    }

    @Test
    fun destinationBrowserListsDirectoriesOnly() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { path ->
                if (path == "/") listOf(dirEntry("/backups"), fileEntry("/readme.txt")) else emptyList()
            }
            val directories = h.viewModel.listRemoteDirectories(server, "/")
            assertEquals(listOf("/backups"), directories.map { it.fullPath })
        }
    }
}
