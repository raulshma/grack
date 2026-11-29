package com.raulshma.grack.feature.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.TextFileGuard
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

data class FileLoadState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val error: String? = null,
)

/** All file-browser, editor and local-transfer state for one node, keyed by its safe id. */
data class FilesState(
    val serverId: String,
    val filesLoad: FileLoadState = FileLoadState(),
    val currentPath: String = "/",
    val files: List<RemoteFileEntry> = emptyList(),
    val openedFilePath: String? = null,
    val openedFileOriginal: String = "",
    val openedFileDraft: String = "",
    val openedFileLoading: Boolean = false,
    val openedFileError: String? = null,
    val isSavingFile: Boolean = false,
    val statusMessage: String? = null,
    /** Currently running streamed binary transfers (progress rows + per-row cancel). */
    val activeTransfers: List<ActiveFileTransfer> = emptyList(),
    /** Set when a transfer above the size threshold awaits explicit confirmation. */
    val pendingTransferConfirmation: PendingTransferConfirmation? = null,
    internal val filesRequestId: Long = 0L,
    internal val openFileRequestId: Long = 0L,
)

/** Screen-level state: node list, preferences and the requested node id (route-owned). */
data class FilesUiState(
    val servers: List<Server> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val selectedServerId: String? = null,
)

enum class FileTransferDirection { DOWNLOAD, UPLOAD, NODE_TO_NODE }

/** One running streamed binary transfer, rendered as a progress row with a Cancel pill. */
data class ActiveFileTransfer(
    val id: String,
    val serverId: String,
    val direction: FileTransferDirection,
    val remotePath: String,
    val localFileName: String,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = -1L,
    /** For NODE_TO_NODE rows: the destination node and its exact target path. */
    val targetServerId: String? = null,
    val targetPath: String? = null,
) {
    /** 0..1 when the total size is known; `null` renders an indeterminate indicator. */
    val fraction: Float?
        get() = FileTransferProgress(bytesTransferred, totalBytes).fraction

    val percent: Int?
        get() = FileTransferProgress(bytesTransferred, totalBytes).percent
}

/** A transfer above [LARGE_TRANSFER_CONFIRM_BYTES] the user must confirm before it starts. */
data class PendingTransferConfirmation(
    val serverId: String,
    val direction: FileTransferDirection,
    val remotePath: String,
    val localName: String,
    val totalBytes: Long,
)

/** Files above 100 MB need an explicit confirmation dialog before a transfer starts. */
const val LARGE_TRANSFER_CONFIRM_BYTES: Long = 100L * 1024 * 1024

fun requiresTransferConfirmation(totalBytes: Long): Boolean = totalBytes > LARGE_TRANSFER_CONFIRM_BYTES

/** True when any selected file would cross the same size gate as a device transfer. */
fun requiresCopyConfirmation(
    files: List<RemoteFileEntry>,
    selectedPaths: Set<String>,
): Boolean = selectedPaths.any { path ->
    (files.firstOrNull { it.fullPath == path }?.sizeBytes ?: 0L) > LARGE_TRANSFER_CONFIRM_BYTES
}

/** Uploads land in the directory currently browsed in the Remote File Explorer. */
fun remotePathForUpload(currentPath: String, fileName: String): String {
    val dir = currentPath.trimEnd('/')
    return if (dir.isEmpty()) "/$fileName" else "$dir/$fileName"
}

/**
 * App-scoped owner of the Files screen. Per-node browse/editor state and local transfers are
 * kept separately from the Nodes screen, and transfers outlive navigation away from Files.
 */
class FilesViewModel(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val vault: SecureVault,
    /** ContentResolver-backed streams; `null` where file transfers are unsupported (iOS). */
    private val transferStreams: TransferStreams? = null,
    /** Injected so tests can run transfers entirely on the test scheduler. */
    private val ioDispatcher: CoroutineContext = transferIoDispatcher,
) : ViewModel() {

    private val _selectedServerId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<FilesUiState> = combine(
        repository.servers,
        repository.preferences,
        _selectedServerId,
    ) { servers, preferences, selected -> FilesUiState(servers, preferences, selected) }
        .stateIn(viewModelScope, SharingStartedWhileSubscribed, FilesUiState())

    private val _fileStates = MutableStateFlow<Map<String, FilesState>>(emptyMap())
    val fileStates: StateFlow<Map<String, FilesState>> = _fileStates.asStateFlow()

    fun filesState(serverId: String): FilesState =
        _fileStates.value[serverId] ?: FilesState(serverId = serverId)

    /** SFTP is a platform capability; the UI gates the whole Files surface on it. */
    val sftpSupported: Boolean get() = controller.platformCapabilities.sftp

    private val filesRequestIds = mutableMapOf<String, Long>()
    private val openFileRequestIds = mutableMapOf<String, Long>()

    /** Live transfer jobs by transfer id; the server id prevents cross-node cancellation. */
    private val transferJobs = mutableMapOf<String, Pair<String, Job>>()

    private data class PendingDownloadPick(val server: Server, val destination: PlatformFile)
    private data class PendingUploadPick(val server: Server, val source: PlatformFile)

    /** Stashed picks waiting on the large-transfer confirmation dialog, keyed by server. */
    private val pendingDownloads = mutableMapOf<String, PendingDownloadPick>()
    private val pendingUploads = mutableMapOf<String, PendingUploadPick>()
    private var nextTransferSeq = 0

    init {
        viewModelScope.launch {
            val prefs = repository.preferences.first()
            _selectedServerId.value = prefs.lastFilesServerId?.takeIf { id ->
                repository.getServerById(id) != null
            }
        }
    }

    /** Route-driven node selection; the choice and its last directory are durable preferences. */
    fun selectServer(serverId: String?) {
        _selectedServerId.value = serverId
        viewModelScope.launch {
            repository.updatePreferences { it.copy(lastFilesServerId = serverId) }
            if (serverId == null) return@launch
            val server = repository.getServerById(serverId) ?: return@launch
            val path = repository.preferences.first().lastFilesPathsByServerId[serverId] ?: "/"
            loadFiles(server, path)
        }
    }

    private fun updateFiles(serverId: String, transform: (FilesState) -> FilesState) {
        _fileStates.update { current ->
            val state = current[serverId] ?: FilesState(serverId = serverId)
            current + (serverId to transform(state))
        }
    }

    fun setFilesMessage(serverId: String, message: String?) {
        updateFiles(serverId) { it.copy(statusMessage = message) }
    }

    fun clearMessage(serverId: String) = setFilesMessage(serverId, null)

    fun loadFiles(server: Server, path: String = filesState(server.id).currentPath) {
        val normalized = normalizeRemotePath(path)
        if (normalized == null) {
            updateFiles(server.id) {
                it.copy(filesLoad = it.filesLoad.copy(error = "Enter an absolute remote path beginning with /"))
            }
            return
        }
        val requestId = (filesRequestIds[server.id] ?: 0L) + 1L
        filesRequestIds[server.id] = requestId
        val changingDirectory = filesState(server.id).currentPath != normalized
        updateFiles(server.id) { current ->
            current.copy(
                currentPath = normalized,
                // Never render the previous directory's rows under a newly entered path.
                files = if (changingDirectory) emptyList() else current.files,
                filesLoad = FileLoadState(
                    isLoading = true,
                    hasLoaded = !changingDirectory && current.filesLoad.hasLoaded,
                ),
                filesRequestId = requestId,
            )
        }
        viewModelScope.launch {
            repository.updatePreferences { prefs ->
                prefs.copy(lastFilesPathsByServerId = prefs.lastFilesPathsByServerId + (server.id to normalized))
            }
            try {
                val files = controller.listFiles(server, normalized)
                updateFiles(server.id) { current ->
                    if (current.filesRequestId != requestId || current.currentPath != normalized) current
                    else current.copy(files = files, filesLoad = FileLoadState(hasLoaded = true))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateFiles(server.id) { current ->
                    if (current.filesRequestId != requestId || current.currentPath != normalized) current
                    else current.copy(
                        filesLoad = FileLoadState(
                            hasLoaded = current.filesLoad.hasLoaded,
                            error = failed.message ?: "Directory could not be listed",
                        ),
                    )
                }
            }
        }
    }

    fun openRemoteFile(server: Server, path: String) {
        val requestId = (openFileRequestIds[server.id] ?: 0L) + 1L
        openFileRequestIds[server.id] = requestId
        // Opening another file immediately drops the previous plaintext draft. A late read
        // for the old request is ignored by the generation check below.
        updateFiles(server.id) {
            it.copy(
                openedFilePath = null,
                openedFileOriginal = "",
                openedFileDraft = "",
                openedFileLoading = true,
                openedFileError = null,
                openFileRequestId = requestId,
            )
        }
        viewModelScope.launch {
            try {
                val text = controller.readFileText(server, path)
                updateFiles(server.id) { current ->
                    if (current.openFileRequestId != requestId) current else current.copy(
                        openedFilePath = path,
                        openedFileOriginal = text,
                        openedFileDraft = text,
                        openedFileLoading = false,
                        openedFileError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateFiles(server.id) { current ->
                    if (current.openFileRequestId != requestId) current else current.copy(
                        openedFilePath = null,
                        openedFileOriginal = "",
                        openedFileDraft = "",
                        openedFileLoading = false,
                        openedFileError = failed.message ?: "File could not be opened",
                        statusMessage = "Open failed: ${failed.message}",
                    )
                }
            }
        }
    }

    fun updateFileDraft(serverId: String, text: String) {
        updateFiles(serverId) {
            if (it.openedFilePath == null) it else it.copy(openedFileDraft = text)
        }
    }

    fun saveRemoteFile(server: Server) {
        val snapshot = filesState(server.id)
        val path = snapshot.openedFilePath ?: return
        val draft = snapshot.openedFileDraft
        // Fail fast on binary-looking or oversized drafts before any SSH round-trip; the
        // transport enforces the same guard so the editor can never corrupt a file.
        runCatching { TextFileGuard.validateText(draft, path) }
            .onFailure { err ->
                updateFiles(server.id) {
                    it.copy(openedFileError = err.message, statusMessage = err.message)
                }
                return
            }
        updateFiles(server.id) { it.copy(isSavingFile = true, openedFileError = null) }
        viewModelScope.launch {
            try {
                // Vault supplied so a permission-denied SFTP write escalates to the
                // privileged save (temp upload + cp -p backup + install) when possible.
                controller.saveFileWithBackup(server, path, draft, vault)
                updateFiles(server.id) { current ->
                    val stillOpen = current.openedFilePath == path
                    current.copy(
                        openedFileOriginal = if (stillOpen) draft else current.openedFileOriginal,
                        openedFilePath = if (stillOpen) null else current.openedFilePath,
                        openedFileDraft = if (stillOpen) "" else current.openedFileDraft,
                        isSavingFile = false,
                        statusMessage = "Saved $path (backup at $path.bak)",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateFiles(server.id) { current ->
                    current.copy(
                        isSavingFile = false,
                        openedFileError = if (current.openedFilePath == path) {
                            "Save failed: ${failed.message}"
                        } else current.openedFileError,
                        statusMessage = "Save failed: ${failed.message}",
                    )
                }
            }
        }
    }

    fun closeRemoteFile(serverId: String) {
        openFileRequestIds[serverId] = (openFileRequestIds[serverId] ?: 0L) + 1L
        updateFiles(serverId) {
            it.copy(
                openedFilePath = null,
                openedFileOriginal = "",
                openedFileDraft = "",
                openedFileLoading = false,
                openedFileError = null,
                openFileRequestId = openFileRequestIds.getValue(serverId),
            )
        }
    }

    /** Lock/background privacy: drop remote plaintext and invalidate any in-flight reads. */
    fun clearSensitiveEditorDrafts() {
        openFileRequestIds.keys.toList().forEach { closeRemoteFile(it) }
    }

    /**
     * Streamed binary transfers. Files above [LARGE_TRANSFER_CONFIRM_BYTES] park in
     * [FilesState.pendingTransferConfirmation] until the user confirms; smaller files start
     * immediately. Cancelling the job disconnects the SFTP channel in the transport, and the
     * controller records a CANCELLED audit entry on the way out.
     */

    /** Streams [entry] into the FileKit-saver destination [destination]. */
    fun prepareFileDownload(server: Server, entry: RemoteFileEntry, destination: PlatformFile) {
        if (requiresTransferConfirmation(entry.sizeBytes)) {
            pendingDownloads[server.id] = PendingDownloadPick(server, destination)
            updateFiles(server.id) {
                it.copy(
                    pendingTransferConfirmation = PendingTransferConfirmation(
                        serverId = server.id,
                        direction = FileTransferDirection.DOWNLOAD,
                        remotePath = entry.fullPath,
                        localName = entry.name,
                        totalBytes = entry.sizeBytes,
                    ),
                )
            }
        } else {
            startFileDownload(server, entry.fullPath, destination, entry.name, entry.sizeBytes)
        }
    }

    /** Streams the FileKit-picker file [source] into the currently browsed remote directory. */
    fun prepareFileUpload(server: Server, source: PlatformFile) {
        val streams = transferStreams
        if (streams == null) {
            setFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        // Capture the directory before asynchronous FileKit metadata lookup. A later node or
        // directory selection must not redirect this upload.
        val remotePath = remotePathForUpload(filesState(server.id).currentPath, "")
        viewModelScope.launch {
            try {
                val name = withContext(ioDispatcher) { streams.displayName(source) }
                val size = withContext(ioDispatcher) { streams.sizeOf(source) }
                val destinationPath = remotePathForUpload(remotePath, name)
                if (requiresTransferConfirmation(size)) {
                    pendingUploads[server.id] = PendingUploadPick(server, source)
                    updateFiles(server.id) {
                        it.copy(
                            pendingTransferConfirmation = PendingTransferConfirmation(
                                serverId = server.id,
                                direction = FileTransferDirection.UPLOAD,
                                remotePath = destinationPath,
                                localName = name,
                                totalBytes = size,
                            ),
                        )
                    }
                } else {
                    startFileUpload(server, source, name, destinationPath, size)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                setFilesMessage(server.id, "Upload failed: ${failed.message}")
            }
        }
    }

    /** "Confirm" on this node's large-transfer dialog: starts its stashed transfer. */
    fun confirmPendingTransfer(serverId: String) {
        val pending = filesState(serverId).pendingTransferConfirmation ?: return
        if (pending.serverId != serverId) return
        updateFiles(serverId) { it.copy(pendingTransferConfirmation = null) }
        when (pending.direction) {
            FileTransferDirection.DOWNLOAD -> {
                val pick = pendingDownloads.remove(serverId)
                if (pick != null) {
                    startFileDownload(
                        server = pick.server,
                        remotePath = pending.remotePath,
                        destination = pick.destination,
                        localName = pending.localName,
                        totalBytes = pending.totalBytes,
                    )
                }
            }
            FileTransferDirection.UPLOAD -> {
                val pick = pendingUploads.remove(serverId)
                if (pick != null) {
                    startFileUpload(
                        server = pick.server,
                        source = pick.source,
                        localName = pending.localName,
                        remotePath = pending.remotePath,
                        totalBytes = pending.totalBytes,
                    )
                }
            }
            // Node copies are started directly from the destination dialog, never parked here.
            FileTransferDirection.NODE_TO_NODE -> Unit
        }
    }

    /** "Cancel" on the large-transfer dialog: drops this node's stashed pick. */
    fun dismissPendingTransfer(serverId: String) {
        pendingDownloads.remove(serverId)
        pendingUploads.remove(serverId)
        updateFiles(serverId) { it.copy(pendingTransferConfirmation = null) }
    }

    /** Cancels only a running transfer owned by this node. */
    fun cancelFileTransfer(serverId: String, transferId: String) {
        val (owner, job) = transferJobs[transferId] ?: return
        if (owner == serverId) {
            transferJobs.remove(transferId)
            job.cancel()
        }
    }

    /**
     * Copies selected files to another node as a queued sequence with one overall progress
     * summary. Cancelling any row stops the queue; the controller audits the whole batch as
     * one operation per file, with a single honest receipt for each copy.
     */
    fun copyFilesToNode(
        source: Server,
        sourcePaths: List<String>,
        target: Server,
        targetDirectory: String,
    ) {
        if (sourcePaths.isEmpty()) return
        val directory = normalizeRemotePath(targetDirectory)
        if (directory == null) {
            setFilesMessage(source.id, "Copy needs an absolute destination directory beginning with /")
            return
        }
        val rows = sourcePaths.map { sourcePath ->
            val name = sourcePath.substringAfterLast('/')
            ActiveFileTransfer(
                id = newTransferId(),
                serverId = source.id,
                direction = FileTransferDirection.NODE_TO_NODE,
                remotePath = sourcePath,
                localFileName = name,
                totalBytes = -1L,
                targetServerId = target.id,
                targetPath = remotePathForUpload(directory, name),
            )
        }
        rows.forEach { addActiveTransfer(source.id, it) }

        val job = viewModelScope.launch {
            rows.forEach { row ->
                val targetPath = row.targetPath ?: return@forEach
                try {
                    val bytes = controller.copyFileBetweenNodes(
                        source,
                        target,
                        row.remotePath,
                        targetPath,
                    ) { progress -> updateTransferProgress(source.id, row.id, progress) }
                    removeActiveTransfer(source.id, row.id)
                    setFilesMessage(source.id, "Copied ${row.localFileName} to ${target.name}:$targetPath ($bytes bytes)")
                } catch (timeout: TimeoutCancellationException) {
                    removeActiveTransfer(source.id, row.id)
                    setFilesMessage(source.id, "Copy timed out: ${row.localFileName}")
                } catch (cancelled: CancellationException) {
                    if (!viewModelScope.isActive) throw cancelled
                    // A cancelled queue stops the whole batch: no row may linger as "active".
                    rows.forEach { queued -> removeActiveTransfer(source.id, queued.id) }
                    setFilesMessage(source.id, "Copy cancelled: ${row.localFileName}")
                    return@launch
                } catch (failed: Throwable) {
                    rows.forEach { queued -> removeActiveTransfer(source.id, queued.id) }
                    setFilesMessage(source.id, "Copy failed: ${row.localFileName} — ${failed.message}")
                    return@launch
                }
            }
        }
        rows.forEach { registerTransferJob(it.id, source.id, job) }
    }

    private fun startFileDownload(
        server: Server,
        remotePath: String,
        destination: PlatformFile,
        localName: String,
        totalBytes: Long,
    ) {
        val streams = transferStreams ?: run {
            setFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        val id = newTransferId()
        addActiveTransfer(server.id, ActiveFileTransfer(id, server.id, FileTransferDirection.DOWNLOAD, remotePath, localName, 0L, totalBytes))
        val job = viewModelScope.launch {
            try {
                val sink = withContext(ioDispatcher) { streams.openSink(destination) }
                val bytes = controller.downloadFile(server, remotePath, sink) { progress ->
                    updateTransferProgress(server.id, id, progress)
                }
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Downloaded $localName ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Download timed out: $localName")
            } catch (cancelled: CancellationException) {
                // Scope teardown rethrows; an explicit per-row cancel surfaces as a status.
                if (!viewModelScope.isActive) throw cancelled
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Download cancelled: $localName")
            } catch (failed: Throwable) {
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Download failed: ${failed.message}")
            }
        }
        registerTransferJob(id, server.id, job)
    }

    private fun startFileUpload(
        server: Server,
        source: PlatformFile,
        localName: String,
        remotePath: String,
        totalBytes: Long,
    ) {
        val streams = transferStreams ?: run {
            setFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        val id = newTransferId()
        addActiveTransfer(server.id, ActiveFileTransfer(id, server.id, FileTransferDirection.UPLOAD, remotePath, localName, 0L, totalBytes))
        val job = viewModelScope.launch {
            try {
                val transferSource = withContext(ioDispatcher) { streams.openSource(source) }
                val bytes = controller.uploadFile(server, transferSource, remotePath, totalBytes) { progress ->
                    updateTransferProgress(server.id, id, progress)
                }
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Uploaded $localName to $remotePath ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload timed out: $localName")
            } catch (cancelled: CancellationException) {
                if (!viewModelScope.isActive) throw cancelled
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload cancelled: $localName")
            } catch (failed: Throwable) {
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload failed: ${failed.message}")
            }
        }
        registerTransferJob(id, server.id, job)
    }

    private fun newTransferId(): String = "xfer-${nextTransferSeq++}"

    private fun registerTransferJob(id: String, serverId: String, job: Job) {
        transferJobs[id] = serverId to job
        job.invokeOnCompletion { transferJobs.remove(id) }
    }

    private fun addActiveTransfer(serverId: String, transfer: ActiveFileTransfer) {
        updateFiles(serverId) { it.copy(activeTransfers = it.activeTransfers + transfer) }
    }

    private fun removeActiveTransfer(serverId: String, id: String) {
        updateFiles(serverId) { state ->
            state.copy(activeTransfers = state.activeTransfers.filterNot { it.id == id })
        }
    }

    private fun updateTransferProgress(serverId: String, id: String, progress: FileTransferProgress) {
        updateFiles(serverId) { state ->
            state.copy(
                activeTransfers = state.activeTransfers.map { current ->
                    if (current.id == id) {
                        current.copy(bytesTransferred = progress.bytesTransferred, totalBytes = progress.totalBytes)
                    } else {
                        current
                    }
                },
            )
        }
    }

    private companion object {
        val SharingStartedWhileSubscribed = SharingStarted.WhileSubscribed(5_000)
    }
}
