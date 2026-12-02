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
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 6 file transfers in [FilesViewModel]: progress rows in
 * [FilesState.activeTransfers], the 100 MB confirmation gate, and cancel-mid-
 * transfer leaving a CANCELLED audit entry with no RUNNING job left in the state.
 * Hermetic: a SYNTHETIC scriptable [SshSessionClient] fake (not real-node evidence) and
 * in-memory Room under Robolectric; everything runs on the test scheduler (Main and the
 * injected IO dispatcher included).
 * Every test stops the controller and clears the ViewModel in `finally`.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class FilesViewModelTransferTest {

    private val server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5")

    /** SYNTHETIC scriptable transport: no assertion here represents real hardware behavior. */
    private class TransferTestSshClient : SshSessionClient {
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        data class DownloadRequest(
            val remotePath: String,
            val timeoutMs: Long?,
            val destination: TransferSink,
            val onProgress: suspend (FileTransferProgress) -> Unit,
        )

        data class UploadRequest(
            val remotePath: String,
            val totalBytes: Long,
            val timeoutMs: Long?,
            val onProgress: suspend (FileTransferProgress) -> Unit,
        )

        data class NodeCopyRequest(
            val sourcePath: String,
            val targetTempPath: String,
            val onProgress: suspend (FileTransferProgress) -> Unit,
        )

        val downloadRequests = mutableListOf<DownloadRequest>()
        val uploadRequests = mutableListOf<UploadRequest>()
        var downloadHandler: suspend (DownloadRequest) -> Long = { 0L }
        var uploadHandler: suspend (UploadRequest) -> Long = { 0L }
        val nodeCopyRequests = mutableListOf<NodeCopyRequest>()
        var nodeCopyHandler: suspend (NodeCopyRequest) -> Long = { 0L }
        var moveInvoked = false
        var moveHandler: (String, String) -> Boolean = { _, _ -> false }
        val deletedPaths = mutableListOf<String>()
        val createdDirs = mutableListOf<String>()
        val listRequests = mutableListOf<Pair<String, String>>()
        var listHandler: (remotePath: String) -> List<RemoteFileEntry> = { emptyList() }
        var listHandlerByServer: ((serverId: String, remotePath: String) -> List<RemoteFileEntry>)? = null

        override suspend fun createRemoteDirectory(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) {
            createdDirs += remotePath
        }

        override suspend fun copyBetweenServers(
            source: Server,
            target: Server,
            allServers: List<Server>,
            sourcePath: String,
            targetTempPath: String,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long {
            val request = NodeCopyRequest(sourcePath, targetTempPath, onProgress)
            nodeCopyRequests += request
            return nodeCopyHandler(request)
        }

        override suspend fun moveRemoteFileWithBackup(
            server: Server,
            allServers: List<Server>,
            fromPath: String,
            toPath: String,
            timeoutMs: Long,
        ): Boolean {
            moveInvoked = true
            return moveHandler(fromPath, toPath)
        }

        override suspend fun deleteRemoteFile(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) {
            deletedPaths += remotePath
        }

        override suspend fun downloadFile(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            destination: TransferSink,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long {
            val request = DownloadRequest(remotePath, timeoutMs, destination, onProgress)
            downloadRequests += request
            return downloadHandler(request)
        }

        override suspend fun uploadFile(
            server: Server,
            allServers: List<Server>,
            localSource: TransferSource,
            remotePath: String,
            totalBytes: Long,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long {
            val request = UploadRequest(remotePath, totalBytes, timeoutMs, onProgress)
            uploadRequests += request
            return uploadHandler(request)
        }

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

        override suspend fun listFiles(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ): List<RemoteFileEntry> {
            listRequests += server.id to remotePath
            return listHandlerByServer?.invoke(server.id, remotePath) ?: listHandler(remotePath)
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

    private class RecordingSink : TransferSink {
        val collected = ByteArrayOutputStream()
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            collected.write(buffer, offset, length)
        }

        override fun flush() = Unit
        override fun close() = Unit
    }

    private class RecordingSource : TransferSource {
        override fun read(buffer: ByteArray): Int = -1
        override fun close() = Unit
    }

    private class TestTransferStreams : TransferStreams {
        var pickedName = "picked.bin"
        var pickedSize = 4096L
        val sinks = mutableListOf<RecordingSink>()
        override fun displayName(file: PlatformFile): String = pickedName
        override fun sizeOf(file: PlatformFile): Long = pickedSize
        override fun openSink(destination: PlatformFile): TransferSink = RecordingSink().also { sinks += it }
        override fun openSource(source: PlatformFile): TransferSource = RecordingSource()
    }

    private data class Harness(
        val repository: GlassrackRepository,
        val controller: HomelabController,
        val fake: TransferTestSshClient,
        val streams: TestTransferStreams,
        val viewModel: FilesViewModel,
    )

    private inline fun withHarness(scope: TestScope, block: (Harness) -> Unit) {
        // viewModelScope runs on Dispatchers.Main; route it (and the injected IO dispatcher)
        // through the test scheduler so every transfer step is virtual-time deterministic.
        val mainDispatcher = UnconfinedTestDispatcher(scope.testScheduler)
        Dispatchers.setMain(mainDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = scope.coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
            .resolve("grack-transfer-test-${UUID.randomUUID()}.preferences_pb")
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
        val fake = TransferTestSshClient()
        val controller = HomelabController(repository, fake, scope.coroutineContext + SupervisorJob())
        val streams = TestTransferStreams()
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
                        transferStreams = streams,
                        ioDispatcher = UnconfinedTestDispatcher(scope.testScheduler),
                    ) as T
            },
        )[FilesViewModel::class.java]
        val harness = Harness(repository, controller, fake, streams, viewModel)
        try {
            block(harness)
        } finally {
            // Stop controller loops and the ViewModel scope so runTest's quiescence
            // drain never spins on a parked transfer or a delay loop.
            harness.controller.stop()
            store.clear()
            dataStoreScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun entry(fullPath: String, sizeBytes: Long) = RemoteFileEntry(
        name = fullPath.substringAfterLast('/'),
        fullPath = fullPath,
        isDirectory = false,
        sizeBytes = sizeBytes,
        permissions = "-rw-r--r--",
        modifiedEpochSec = 0L,
    )

    private fun dirEntry(fullPath: String) = RemoteFileEntry(
        name = fullPath.substringAfterLast('/'),
        fullPath = fullPath,
        isDirectory = true,
        sizeBytes = 4096L,
        permissions = "drwxr-xr-x",
        modifiedEpochSec = 0L,
    )

    private fun Harness.status(): String = viewModel.filesState(server.id).statusMessage.orEmpty()

    private fun Harness.activeTransfers() = viewModel.filesState(server.id).activeTransfers

    // --- Downloads ------------------------------------------------------------------------------

    @Test
    fun downloadProgressReachesTheStateAndTheRowClearsOnCompletion() = runTest {
        withHarness(this) { h ->
            val gate = CompletableDeferred<Unit>()
            h.fake.downloadHandler = { request ->
                request.onProgress(FileTransferProgress(1024, 4096))
                gate.await() // transfer mid-flight: one row is live in the state
                request.onProgress(FileTransferProgress(4096, 4096))
                4096L
            }

            h.viewModel.prepareFileDownload(server, entry("/var/data.bin", 4096L), PlatformFile(File("/tmp/data.bin")))
            testScheduler.runCurrent()

            val active = h.activeTransfers().single()
            assertEquals(FileTransferDirection.DOWNLOAD, active.direction)
            assertEquals("/var/data.bin", active.remotePath)
            assertEquals("data.bin", active.localFileName)
            assertEquals(1024L, active.bytesTransferred)
            assertEquals(0.25f, active.fraction)
            assertEquals(25, active.percent)
            assertEquals(1, h.streams.sinks.size)

            gate.complete(Unit)
            testScheduler.runCurrent()

            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertTrue(h.status().contains("Downloaded data.bin"), h.status())
        }
    }

    @Test
    fun cancelMidTransferLeavesCancelledAuditAndNoRunningJob() = runTest {
        withHarness(this) { h ->
            h.fake.downloadHandler = { request ->
                request.onProgress(FileTransferProgress(1024, 4096))
                awaitCancellation() // in-flight read: only cancellation (channel disconnect) ends it
            }

            h.viewModel.prepareFileDownload(server, entry("/var/stream.bin", 4096L), PlatformFile(File("/tmp/stream.bin")))
            testScheduler.runCurrent()
            val transferId = h.activeTransfers().single().id

            h.viewModel.cancelFileTransfer(server.id, transferId)
            testScheduler.runCurrent()

            // No RUNNING job: the row is gone and the ledger says CANCELLED (NonCancellable write).
            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertTrue(h.status().contains("cancelled"), h.status())
            val audit = h.repository.auditEntries.first { it.isNotEmpty() }.last()
            assertEquals(AuditOutcome.CANCELLED, audit.outcome)
            assertEquals("Downloaded File: /var/stream.bin", audit.actionTitle)
        }
    }

    @Test
    fun downloadAboveHundredMBParksForConfirmationUntilConfirmed() = runTest {
        withHarness(this) { h ->
            h.fake.downloadHandler = { 512L }
            val bigSize = 100L * 1024 * 1024 + 1

            h.viewModel.prepareFileDownload(server, entry("/srv/big.iso", bigSize), PlatformFile(File("/tmp/big.iso")))
            testScheduler.runCurrent()

            // Nothing started; the dialog state holds the facts.
            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            val pending = h.viewModel.filesState(server.id).pendingTransferConfirmation
            assertNotNull(pending)
            assertEquals(FileTransferDirection.DOWNLOAD, pending.direction)
            assertEquals(bigSize, pending.totalBytes)
            assertEquals("big.iso", pending.localName)

            h.viewModel.confirmPendingTransfer(server.id)
            testScheduler.runCurrent()

            assertEquals(null, h.viewModel.filesState(server.id).pendingTransferConfirmation)
            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertTrue(h.status().contains("Downloaded big.iso"), h.status())
            assertEquals(1, h.fake.downloadRequests.size)
        }
    }

    @Test
    fun exactlyAtTheThresholdDownloadsStartImmediately() = runTest {
        withHarness(this) { h ->
            h.fake.downloadHandler = { 64L }

            h.viewModel.prepareFileDownload(
                server,
                entry("/srv/edge.bin", LARGE_TRANSFER_CONFIRM_BYTES),
                PlatformFile(File("/tmp/edge.bin")),
            )
            testScheduler.runCurrent()

            assertEquals(null, h.viewModel.filesState(server.id).pendingTransferConfirmation)
            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertTrue(h.status().contains("Downloaded edge.bin"), h.status())
        }
    }

    // --- Uploads --------------------------------------------------------------------------------

    @Test
    fun uploadBelowThresholdStreamsIntoTheBrowsedDirectory() = runTest {
        withHarness(this) { h ->
            h.streams.pickedSize = 8192L
            h.fake.uploadHandler = { request ->
                assertEquals(8192L, request.totalBytes)
                request.onProgress(FileTransferProgress(8192, 8192))
                8192L
            }

            h.viewModel.prepareFileUpload(server, PlatformFile(File("/tmp/picked.bin")))
            testScheduler.runCurrent()

            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            val request = h.fake.uploadRequests.single()
            assertEquals("/picked.bin", request.remotePath)
            assertTrue(h.status().contains("Uploaded picked.bin to /picked.bin"), h.status())
            val audit = h.repository.auditEntries.first { it.isNotEmpty() }.last()
            assertEquals(AuditOutcome.SUCCESS, audit.outcome)
            assertEquals("Uploaded File: /picked.bin", audit.actionTitle)
        }
    }

    @Test
    fun uploadAboveHundredMBRequiresExplicitConfirmation() = runTest {
        withHarness(this) { h ->
            h.streams.pickedName = "huge.img"
            h.streams.pickedSize = 150L * 1024 * 1024
            h.fake.uploadHandler = { 128L }

            h.viewModel.prepareFileUpload(server, PlatformFile(File("/tmp/huge.img")))
            testScheduler.runCurrent()

            assertTrue(h.fake.uploadRequests.isEmpty())
            val pending = h.viewModel.filesState(server.id).pendingTransferConfirmation
            assertNotNull(pending)
            assertEquals(FileTransferDirection.UPLOAD, pending.direction)
            assertEquals("/huge.img", pending.remotePath)
            assertEquals("huge.img", pending.localName)

            h.viewModel.confirmPendingTransfer(server.id)
            testScheduler.runCurrent()

            assertEquals(null, h.viewModel.filesState(server.id).pendingTransferConfirmation)
            assertEquals("/huge.img", h.fake.uploadRequests.single().remotePath)
            assertTrue(h.status().contains("Uploaded huge.img"), h.status())
        }
    }

    @Test
    fun dismissingTheConfirmationNeverStartsTheTransfer() = runTest {
        withHarness(this) { h ->
            h.streams.pickedName = "huge.img"
            h.streams.pickedSize = 200L * 1024 * 1024

            h.viewModel.prepareFileUpload(server, PlatformFile(File("/tmp/huge.img")))
            testScheduler.runCurrent()
            assertNotNull(h.viewModel.filesState(server.id).pendingTransferConfirmation)

            h.viewModel.dismissPendingTransfer(server.id)
            testScheduler.runCurrent()

            assertEquals(null, h.viewModel.filesState(server.id).pendingTransferConfirmation)
            assertTrue(h.fake.uploadRequests.isEmpty())
            assertTrue(h.fake.downloadRequests.isEmpty())
        }
    }

    // --- Node-to-node copies -------------------------------------------------------------------

    private val target = Server(id = "srv-2", name = "node-b", primaryHost = "10.0.0.6")

    private suspend fun Harness.copyAudits() = repository.auditEntries
        .first { entries -> entries.any { it.actionTitle.startsWith("Copied File:") } }
        .filter { it.actionTitle.startsWith("Copied File:") }

    @Test
    fun crossNodeCopyWritesOneSuccessReceiptAndRenamesTheTarget() = runTest {
        withHarness(this) { h ->
            h.fake.nodeCopyHandler = { request ->
                request.onProgress(FileTransferProgress(512, 1024))
                1024L
            }

            h.viewModel.copyFilesToNode(server, listOf("/srv/data.bin"), target, "/backup")
            testScheduler.runCurrent()

            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertEquals(1, h.fake.nodeCopyRequests.size)
            assertEquals("/srv/data.bin", h.fake.nodeCopyRequests.single().sourcePath)
            assertTrue(h.fake.nodeCopyRequests.single().targetTempPath.startsWith("/backup/data.bin.glassrack-part-"))
            assertTrue(h.fake.moveInvoked)
            assertTrue(h.fake.deletedPaths.isEmpty(), h.fake.deletedPaths.toString())
            assertTrue(h.status().contains("Copied data.bin to node-b"), h.status())

            val audit = h.copyAudits().single()
            assertEquals(AuditOutcome.SUCCESS, audit.outcome)
            assertEquals("Copied File: /srv/data.bin -> node-b:/backup/data.bin", audit.actionTitle)
        }
    }

    @Test
    fun cancellingCrossNodeCopyAuditsOnceAndDeletesTheTempFile() = runTest {
        withHarness(this) { h ->
            h.fake.nodeCopyHandler = { awaitCancellation() }

            h.viewModel.copyFilesToNode(server, listOf("/srv/stream.bin"), target, "/backup")
            testScheduler.runCurrent()
            val transferId = h.activeTransfers().single().id

            h.viewModel.cancelFileTransfer(server.id, transferId)
            testScheduler.runCurrent()

            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertEquals(1, h.fake.deletedPaths.size)
            assertTrue(h.fake.deletedPaths.single().startsWith("/backup/stream.bin.glassrack-part-"))
            assertTrue(!h.fake.moveInvoked)
            assertTrue(h.status().contains("cancelled"), h.status())
            val audit = h.copyAudits().single()
            assertEquals(AuditOutcome.CANCELLED, audit.outcome)
        }
    }

    @Test
    fun cancellingQueuedBatchClearsRowsThatNeverStarted() = runTest {
        withHarness(this) { h ->
            h.fake.nodeCopyHandler = { awaitCancellation() }

            h.viewModel.copyFilesToNode(
                server,
                listOf("/srv/one.bin", "/srv/two.bin"),
                target,
                "/backup",
            )
            testScheduler.runCurrent()
            assertEquals(2, h.activeTransfers().size)

            h.viewModel.cancelFileTransfer(server.id, h.activeTransfers().first().id)
            testScheduler.runCurrent()

            assertTrue(h.activeTransfers().isEmpty(), h.activeTransfers().toString())
            assertEquals(1, h.fake.nodeCopyRequests.size)
        }
    }

    @Test
    fun safeReadOnlyModeBlocksCrossNodeCopyWithoutDispatchingIt() = runTest {
        withHarness(this) { h ->
            h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
            testScheduler.runCurrent()

            h.viewModel.copyFilesToNode(server, listOf("/srv/locked.bin"), target, "/backup")
            testScheduler.runCurrent()

            assertTrue(h.fake.nodeCopyRequests.isEmpty())
            val audit = h.copyAudits().single()
            assertEquals(AuditOutcome.BLOCKED, audit.outcome)
            assertTrue(audit.outputSnippet.contains("Safe Read-Only"), audit.outputSnippet)
        }
    }

    // --- Preflight receipts, partial failure, and retry ----------------------------------------

    private suspend fun Harness.transferReceipts() = viewModel.transferReceipts.first()

    @Test
    fun collisionIsSkippedWithoutAuditWhileNewFileStillCopies() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { path ->
                if (path == "/backup") listOf(entry("/backup/existing.bin", 10L)) else emptyList()
            }

            h.viewModel.copyFilesToNode(
                server, listOf("/srv/existing.bin", "/srv/new.bin"), target, "/backup",
            )
            testScheduler.runCurrent()
            // A collision names an explicit consent dialog; its default is Skip (no consent).
            assertNotNull(h.viewModel.filesState(server.id).pendingTransferConfirmation)
            h.viewModel.confirmPendingTransfer(server.id)
            testScheduler.runCurrent()

            assertEquals(1, h.fake.nodeCopyRequests.size)
            assertEquals("/srv/new.bin", h.fake.nodeCopyRequests.single().sourcePath)
            val receipts = h.transferReceipts()
            assertEquals(2, receipts.size)
            assertEquals(
                FileTransferOutcome.SKIPPED,
                receipts.first { it.localFileName == "existing.bin" }.outcome,
            )
            assertEquals(
                FileTransferOutcome.SUCCESS,
                receipts.first { it.localFileName == "new.bin" }.outcome,
            )
            // A skipped, never-dispatched item writes no operation audit.
            assertEquals(1, h.copyAudits().size)
            assertTrue(receipts.first { it.localFileName == "existing.bin" }.retryable)
        }
    }

    @Test
    fun oneFailedCopyDoesNotStopTheBatchAndEveryDispatchHasATerminalReceipt() = runTest {
        withHarness(this) { h ->
            h.fake.nodeCopyHandler = { request ->
                if (request.sourcePath == "/srv/first.bin") error("synthetic copy failure") else 64L
            }

            h.viewModel.copyFilesToNode(
                server, listOf("/srv/first.bin", "/srv/second.bin"), target, "/backup",
            )
            testScheduler.runCurrent()

            assertEquals(2, h.fake.nodeCopyRequests.size)
            val receipts = h.transferReceipts()
            assertEquals(2, receipts.size)
            assertEquals(FileTransferOutcome.FAILED, receipts.first { it.localFileName == "first.bin" }.outcome)
            assertEquals(FileTransferOutcome.SUCCESS, receipts.first { it.localFileName == "second.bin" }.outcome)
            assertTrue(receipts.all { it.auditId != null }, receipts.toString())
            assertEquals(2, h.copyAudits().size)
        }
    }

    @Test
    fun retryRechecksDestinationBeforeOverwriting() = runTest {
        withHarness(this) { h ->
            // Retry resolves nodes through the repository; the direct-copy tests pass Server
            // objects, so this test must persist both endpoints first.
            h.repository.upsertServer(server)
            h.repository.upsertServer(target)
            h.fake.listHandler = { listOf(entry("/backup/data.bin", 10L)) }
            h.viewModel.copyFilesToNode(server, listOf("/srv/data.bin"), target, "/backup")
            testScheduler.runCurrent()
            h.viewModel.confirmPendingTransfer(server.id)
            testScheduler.runCurrent()
            val skipped = h.transferReceipts().single()
            assertEquals(FileTransferOutcome.SKIPPED, skipped.outcome)
            assertTrue(skipped.retryable)
            assertTrue(h.fake.nodeCopyRequests.isEmpty())

            // Still occupied: retry must skip again, not dispatch a blind overwrite.
            h.viewModel.retryTransfer(skipped.id)
            testScheduler.runCurrent()
            assertTrue(h.fake.nodeCopyRequests.isEmpty(), h.fake.nodeCopyRequests.toString())

            // Destination cleared: the same retry now dispatches with a fresh audit.
            h.fake.listHandler = { emptyList() }
            h.viewModel.retryTransfer(skipped.id)
            testScheduler.runCurrent()
            assertEquals(1, h.fake.nodeCopyRequests.size)
            assertEquals(1, h.copyAudits().size)
            assertEquals(FileTransferOutcome.SUCCESS, h.transferReceipts().last().outcome)
        }
    }

    @Test
    fun retryFailedLeavesDownloadsForTheSystemSaver() = runTest {
        withHarness(this) { h ->
            h.fake.downloadHandler = { error("synthetic download failure") }
            h.viewModel.prepareFileDownload(server, entry("/srv/data.bin", 8L), PlatformFile(File("/tmp/data.bin")))
            testScheduler.runCurrent()
            val failed = h.transferReceipts().single()
            assertEquals(FileTransferOutcome.FAILED, failed.outcome)

            h.viewModel.retryFailedTransfers()
            testScheduler.runCurrent()

            // One original attempt only: downloads are never silently re-dispatched.
            assertEquals(1, h.fake.downloadRequests.size)
            assertTrue(h.status().contains("need the system saver"), h.status())
        }
    }

    @Test
    fun retainedReceiptsAreBoundedAcrossManyTransfers() = runTest {
        withHarness(this) { h ->
            h.fake.uploadHandler = { 1L }
            val count = MAX_RETAINED_TRANSFER_RECEIPTS + 12
            repeat(count) { index ->
                h.streams.pickedName = "file-$index.bin"
                h.viewModel.prepareFileUpload(server, PlatformFile(File("/tmp/file-$index.bin")))
            }
            testScheduler.runCurrent()

            assertEquals(count, h.fake.uploadRequests.size)
            assertEquals(MAX_RETAINED_TRANSFER_RECEIPTS, h.transferReceipts().size)
        }
    }

    @Test
    fun directoryCopyWalksNestedFilesCreatesSubdirectoriesAndCopiesEmptySubfolders() = runTest {
        withHarness(this) { h ->
            h.fake.listHandlerByServer = { serverId, remotePath ->
                if (serverId == server.id) {
                    when (remotePath) {
                        "/srv" -> listOf(dirEntry("/srv/config"))
                        "/srv/config" -> listOf(
                            entry("/srv/config/app.env", 64L),
                            dirEntry("/srv/config/sub"),
                            dirEntry("/srv/config/empty"),
                        )
                        "/srv/config/sub" -> listOf(entry("/srv/config/sub/db.yml", 128L))
                        "/srv/config/empty" -> emptyList()
                        else -> emptyList()
                    }
                } else {
                    emptyList()
                }
            }
            h.fake.nodeCopyHandler = { request ->
                if (request.sourcePath.endsWith("app.env")) 64L else 128L
            }

            h.viewModel.copyFilesToNode(server, listOf("/srv/config"), target, "/backup")
            testScheduler.runCurrent()

            assertEquals(
                listOf("/srv/config/app.env", "/srv/config/sub/db.yml"),
                h.fake.nodeCopyRequests.map { it.sourcePath },
            )
            assertTrue(
                h.fake.nodeCopyRequests[0].targetTempPath.startsWith("/backup/config/app.env.glassrack-part-"),
            )
            assertTrue(
                h.fake.nodeCopyRequests[1].targetTempPath.startsWith("/backup/config/sub/db.yml.glassrack-part-"),
            )
            assertTrue("/backup/config" in h.fake.createdDirs, h.fake.createdDirs.toString())
            assertTrue("/backup/config/sub" in h.fake.createdDirs, h.fake.createdDirs.toString())
            assertTrue("/backup/config/empty" in h.fake.createdDirs, h.fake.createdDirs.toString())
            assertEquals(2, h.copyAudits().size)
            assertTrue(h.status().contains("Copied 2 file(s) to node-b"), h.status())
        }
    }

    @Test
    fun emptyDirectoryCopyCreatesTargetFolderAndRetainsReceipt() = runTest {
        withHarness(this) { h ->
            h.fake.listHandlerByServer = { serverId, remotePath ->
                if (serverId == server.id && remotePath == "/srv") listOf(dirEntry("/srv/empty")) else emptyList()
            }

            h.viewModel.copyFilesToNode(server, listOf("/srv/empty"), target, "/backup")
            testScheduler.runCurrent()

            assertTrue(h.fake.nodeCopyRequests.isEmpty())
            assertEquals(listOf("/backup/empty"), h.fake.createdDirs)
            val receipt = h.transferReceipts().single()
            assertEquals(FileTransferOutcome.SUCCESS, receipt.outcome)
            assertEquals("/srv/empty", receipt.remotePath)
            assertEquals("/backup/empty", receipt.targetPath)
            assertTrue(h.status().contains("Copied folder empty to node-b"), h.status())
        }
    }

    @Test
    fun directoryCopyDetectsNestedCollisionAndSkipsUnlessConsented() = runTest {
        withHarness(this) { h ->
            h.fake.listHandlerByServer = { serverId, remotePath ->
                when (serverId to remotePath) {
                    server.id to "/srv" -> listOf(dirEntry("/srv/config"))
                    server.id to "/srv/config" -> listOf(
                        entry("/srv/config/app.env", 64L),
                        entry("/srv/config/new.yml", 32L),
                    )
                    target.id to "/backup" -> listOf(dirEntry("/backup/config"))
                    target.id to "/backup/config" -> listOf(entry("/backup/config/app.env", 10L))
                    else -> emptyList()
                }
            }
            h.fake.nodeCopyHandler = { 32L }

            h.viewModel.copyFilesToNode(server, listOf("/srv/config"), target, "/backup")
            testScheduler.runCurrent()

            val pending = h.viewModel.filesState(server.id).pendingTransferConfirmation
            assertNotNull(pending)
            assertEquals(setOf("/backup/config/app.env"), pending.collisionTargetPaths)

            h.viewModel.confirmPendingTransfer(server.id)
            testScheduler.runCurrent()

            assertEquals(listOf("/srv/config/new.yml"), h.fake.nodeCopyRequests.map { it.sourcePath })
            val receipts = h.transferReceipts()
            assertEquals(FileTransferOutcome.SKIPPED, receipts.first { it.localFileName == "app.env" }.outcome)
            assertEquals(FileTransferOutcome.SUCCESS, receipts.first { it.localFileName == "new.yml" }.outcome)
        }
    }

    @Test
    fun sameNodeSelfCopyIntoSubdirectoryIsRejected() = runTest {
        withHarness(this) { h ->
            h.fake.listHandler = { path -> if (path == "/srv") listOf(dirEntry("/srv/config")) else emptyList() }

            h.viewModel.copyFilesToNode(server, listOf("/srv/config"), server, "/srv/config/sub")
            testScheduler.runCurrent()

            assertTrue(h.fake.nodeCopyRequests.isEmpty())
            assertTrue(h.fake.createdDirs.isEmpty())
            assertTrue(h.status().contains("Cannot copy /srv/config into itself"), h.status())
        }
    }
}
