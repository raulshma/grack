package com.raulshma.grack.feature.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferAuditReceipt
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.TextFileGuard
import com.raulshma.grack.feature.actiongate.ActionGate
import com.raulshma.grack.feature.actiongate.GateEffect
import com.raulshma.grack.feature.actiongate.PendingActionConfirmation
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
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
    /** Browser presentation state is per node so rotation and node switches keep the view. */
    val fileQuery: String = "",
    val fileSort: RemoteFileSort = RemoteFileSort.NAME,
    val showHiddenFiles: Boolean = false,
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
    /** Set when a gated file-management intent (delete/rename/move) awaits its confirmation level. */
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    internal val filesRequestId: Long = 0L,
    internal val openFileRequestId: Long = 0L,
)

/**
 * Files staged for a node-to-node copy. Keyed by source node so a node switch or a directory
 * change keeps the selection; persisted in preferences so process death does not lose it.
 */
data class StagedNodeCopy(val sourceServerId: String, val paths: Set<String>)

/** One folder's recursive size probe; a failed probe keeps its last value marked by [error]. */
data class FolderSizeState(
    val bytes: Long? = null,
    val itemCount: Int? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    /** Clock reading of the successful probe, used for the TTL that survives navigation. */
    val measuredAtEpochMs: Long? = null,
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
    val targets: List<TransferTargetDecision> = emptyList(),
    val targetServerId: String? = null,
    val requiresSizeConfirmation: Boolean = requiresTransferConfirmation(totalBytes),
) {
    /** Initial preflight has no consent yet, so occupied destinations are still SKIP. */
    val collisionTargetPaths: Set<String>
        get() = targets.filter { it.disposition != TransferDisposition.NEW }
            .map { it.target.targetPath }.toSet()
}

enum class FileTransferOutcome { SUCCESS, FAILED, CANCELLED, TIMEOUT, BLOCKED, SKIPPED }

/** Session-local retry data. Downloads deliberately omit a destination: retry reopens SAF. */
sealed interface FileTransferRetryPayload {
    data class Download(val serverId: String, val entry: RemoteFileEntry) : FileTransferRetryPayload
    data class Upload(
        val serverId: String,
        val source: PlatformFile,
        val destinationDirectory: String,
        val localName: String?,
        val totalBytes: Long?,
    ) : FileTransferRetryPayload
    data class NodeCopy(
        val sourceServerId: String,
        val targetServerId: String,
        val sourcePath: String,
        val targetDirectory: String,
        val targetPath: String,
        val localName: String,
        val sizeBytes: Long,
    ) : FileTransferRetryPayload
}

/** One terminal per-file attempt, retained independently of the selected node. */
data class FileTransferReceipt(
    val id: String,
    val direction: FileTransferDirection,
    val serverId: String,
    val serverName: String,
    val remotePath: String,
    val localFileName: String,
    val outcome: FileTransferOutcome,
    val error: String?,
    val durationMs: Long,
    val completedAtEpochMs: Long,
    val auditId: String? = null,
    val targetServerId: String? = null,
    val targetServerName: String? = null,
    val targetPath: String? = null,
    val retry: FileTransferRetryPayload? = null,
) {
    val retryable: Boolean get() = outcome != FileTransferOutcome.SUCCESS && retry != null
}

/**
 * Bulk retry is for transport failures only. A SKIPPED receipt means the user declined an
 * overwrite, CANCELLED/BLOCKED mean the user or the gate stopped it — one bulk tap must never
 * silently re-run those intents. Per-row retry remains available for all of them.
 */
fun FileTransferReceipt.isBulkRetryEligible(): Boolean =
    retry != null && (outcome == FileTransferOutcome.FAILED || outcome == FileTransferOutcome.TIMEOUT)

/** How long a measured folder size is reused before another recursive probe is allowed. */
const val FOLDER_SIZE_CACHE_TTL_MS: Long = 60_000L

/** Quiet period that lets a navigation burst finish composing rows before any probe starts. */
const val FOLDER_SIZE_PROBE_SETTLE_MS: Long = 300L

/** Files above 100 MB need an explicit confirmation dialog before a transfer starts. */
const val LARGE_TRANSFER_CONFIRM_BYTES: Long = 100L * 1024 * 1024

fun requiresTransferConfirmation(totalBytes: Long): Boolean = totalBytes > LARGE_TRANSFER_CONFIRM_BYTES

/** True when any selected file would cross the same size gate as a device transfer. */
fun requiresCopyConfirmation(
    files: List<RemoteFileEntry>,
    selectedPaths: Set<String>,
): Boolean = selectedPaths.any { path ->
    val size = files.firstOrNull { it.fullPath == path }?.sizeBytes
    // A path missing from the current listing has an unknown size, not a zero-byte file;
    // it must not slip through the large-copy confirmation gate.
    size == null || size > LARGE_TRANSFER_CONFIRM_BYTES
}

/** Uploads land in the directory currently browsed in the Remote File Explorer. */
fun remotePathForUpload(currentPath: String, fileName: String): String {
    val dir = currentPath.trimEnd('/')
    // Defense in depth: a name containing '/' or control characters would escape the browsed
    // directory even though the picker normally sanitizes it first.
    val safeName = safeTransferFileName(fileName)
    return if (dir.isEmpty()) "/$safeName" else "$dir/$safeName"
}

/**
 * App-scoped owner of the Files screen. Per-node browse/editor state and local transfers are
 * kept separately from the Nodes screen, and transfers outlive navigation away from Files.
 */
class FilesViewModel(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val vault: SecureVault,
    /**
     * Biometric adapter for the destructive-action confirmation gate. Defaults to one that
     * never authenticates, so an omitted adapter fails closed: a biometric Confirmation
     * level without hardware is refused with a BLOCKED ledger entry, never silently run.
     */
    private val biometrics: ActionGate.BiometricAdapter = object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = false
        override suspend fun authenticate(title: String, subtitle: String): Boolean = false
    },
    /** ContentResolver-backed streams; `null` where file transfers are unsupported (iOS). */
    private val transferStreams: TransferStreams? = null,
    /** Injected so tests can run transfers entirely on the test scheduler. */
    private val ioDispatcher: CoroutineContext = transferIoDispatcher,
) : ViewModel() {

    /** Platform constructor: adapts the expect/actual [BiometricGate] into the gate's seam. */
    constructor(
        repository: GlassrackRepository,
        controller: HomelabController,
        vault: SecureVault,
        biometricGate: BiometricGate,
        transferStreams: TransferStreams?,
    ) : this(
        repository = repository,
        controller = controller,
        vault = vault,
        biometrics = object : ActionGate.BiometricAdapter {
            override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
            override suspend fun authenticate(title: String, subtitle: String): Boolean =
                biometricGate.authenticate(title, subtitle)
        },
        transferStreams = transferStreams,
    )

    private val _selectedServerId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<FilesUiState> = combine(
        repository.servers,
        repository.preferences,
        _selectedServerId,
    ) { servers, preferences, selected -> FilesUiState(servers, preferences, selected) }
        .stateIn(viewModelScope, SharingStartedWhileSubscribed, FilesUiState())

    private val _fileStates = MutableStateFlow<Map<String, FilesState>>(emptyMap())
    val fileStates: StateFlow<Map<String, FilesState>> = _fileStates.asStateFlow()

    private val _transferReceipts = MutableStateFlow<List<FileTransferReceipt>>(emptyList())
    val transferReceipts: StateFlow<List<FileTransferReceipt>> = _transferReceipts.asStateFlow()

    private val _stagedNodeCopy = MutableStateFlow<StagedNodeCopy?>(null)
    val stagedNodeCopy: StateFlow<StagedNodeCopy?> = _stagedNodeCopy.asStateFlow()

    /** node id → absolute folder path → probe state. */
    private val _folderSizes = MutableStateFlow<Map<String, Map<String, FolderSizeState>>>(emptyMap())
    val folderSizes: StateFlow<Map<String, Map<String, FolderSizeState>>> = _folderSizes.asStateFlow()

    /** Bumped on mutation invalidation so visible rows re-request a size instead of showing "measuring…". */
    private val _folderSizeGeneration = MutableStateFlow(0)
    val folderSizeGeneration: StateFlow<Int> = _folderSizeGeneration.asStateFlow()

    /**
     * Folder-size probes are queued and run one at a time. The old four-at-a-time design ran a
     * recursive walk per visible row and starved the SFTP listing that navigation needs. A burst
     * of row requests is debounced, and a request is dropped if the user has already navigated
     * away from the directory that produced it.
     */
    private data class FolderSizeRequest(
        val server: Server,
        val entry: RemoteFileEntry,
        val browsedPath: String,
        val generation: Int,
    )

    private val folderSizeRequests = Channel<FolderSizeRequest>(Channel.BUFFERED)
    private val queuedFolderSizeKeys = mutableSetOf<String>()
    /** The one in-flight probe, keyed so invalidation only cancels probes for its own node. */
    private var activeFolderSizeProbe: Pair<String, Job>? = null

    private fun folderSizeKey(serverId: String, path: String): String = "$serverId|$path"

    private fun folderSizeIsFresh(state: FolderSizeState?): Boolean {
        val measuredAt = state?.measuredAtEpochMs ?: return false
        return state.error == null && !state.isLoading &&
            currentTimeEpochMs() - measuredAt < FOLDER_SIZE_CACHE_TTL_MS
    }

    fun filesState(serverId: String): FilesState =
        _fileStates.value[serverId] ?: FilesState(serverId = serverId)

    /** SFTP is a platform capability; the UI gates the whole Files surface on it. */
    val sftpSupported: Boolean get() = controller.platformCapabilities.sftp

    private val filesRequestIds = mutableMapOf<String, Long>()
    private val openFileRequestIds = mutableMapOf<String, Long>()

    /**
     * The one destructive-action gate for the Files surface: Delete, Rename and Move cross
     * here, so the Confirmation level preference and Safe Read-Only Mode decide once, in one
     * place, whether an intent runs, stages a dialog or is refused (BLOCKED ledger entry).
     */
    private val gate = ActionGate(
        scope = viewModelScope,
        preferences = { uiState.value.preferences },
        biometrics = biometrics,
        onEffect = ::applyGateEffect,
        recordRefusal = { request, reason ->
            controller.recordBlockedAction(
                server = request.server,
                category = request.category,
                actionTitle = "Blocked ${request.actionTitle}",
                command = request.command,
                reason = reason,
            )
        },
    )

    /** Live transfer jobs by transfer id; the server id prevents cross-node cancellation. */
    private val transferJobs = mutableMapOf<String, Pair<String, Job>>()

    private data class PendingDownloadPick(
        val server: Server,
        val entry: RemoteFileEntry,
        val destination: PlatformFile,
    )
    private data class PendingUploadPick(
        val server: Server,
        val source: PlatformFile,
        val destinationDirectory: String,
    )
    private data class PendingNodeCopyPick(
        val source: Server,
        val target: Server,
        val targetDirectory: String,
        val targets: List<TransferTarget>,
        val emptyDirectoryCopies: List<Pair<String, String>> = emptyList(),
    )

    private data class NodeCopyPlan(
        val targets: List<TransferTarget>,
        val emptyDirectoryCopies: List<Pair<String, String>> = emptyList(),
    )

    /** Stashed picks waiting on the size/collision confirmation dialog, keyed by server. */
    private val pendingDownloads = mutableMapOf<String, PendingDownloadPick>()
    private val pendingUploads = mutableMapOf<String, PendingUploadPick>()
    private val pendingNodeCopies = mutableMapOf<String, PendingNodeCopyPick>()
    private var nextTransferSeq = 0

    init {
        viewModelScope.launch {
            val prefs = repository.preferences.first()
            _selectedServerId.value = prefs.lastFilesServerId?.takeIf { id ->
                repository.getServerById(id) != null
            }
            val sourceId = prefs.pendingNodeCopySourceId
            if (sourceId != null && prefs.pendingNodeCopyPaths.isNotEmpty() &&
                repository.getServerById(sourceId) != null
            ) {
                _stagedNodeCopy.value = StagedNodeCopy(sourceId, prefs.pendingNodeCopyPaths.toSet())
            }
        }
        viewModelScope.launch {
            repository.servers.collect { servers ->
                // An empty emission is the loading state, not evidence that a node was deleted.
                if (servers.isEmpty()) return@collect
                val staged = _stagedNodeCopy.value ?: return@collect
                if (servers.none { it.id == staged.sourceServerId }) {
                    clearNodeCopySelection()
                    setFilesMessage(
                        _selectedServerId.value ?: staged.sourceServerId,
                        "Copy source node is no longer available; selection cleared",
                    )
                }
            }
        }
        // Single consumer: at most one recursive walk in flight, and never for a directory the
        // user has already left. The settle delay collapses a whole screen's row requests into
        // one pass after navigation stops, so a fast back/forth cannot launch a fleet of probes.
        viewModelScope.launch {
            while (isActive) {
                val first = folderSizeRequests.receive()
                kotlinx.coroutines.delay(FOLDER_SIZE_PROBE_SETTLE_MS)
                var request: FolderSizeRequest? = first
                while (isActive && request != null) {
                    runFolderSizeProbe(request)
                    request = folderSizeRequests.tryReceive().getOrNull()
                }
            }
        }
    }

    private suspend fun runFolderSizeProbe(request: FolderSizeRequest) {
        val key = folderSizeKey(request.server.id, request.entry.fullPath)
        // A queued request can outlive its listing: skip it rather than probing a directory the
        // user already left or a cache that a mutation invalidated after the request was made.
        if (request.generation != _folderSizeGeneration.value) return
        if (filesState(request.server.id).currentPath != request.browsedPath) return
        if (folderSizeIsFresh(_folderSizes.value[request.server.id]?.get(request.entry.fullPath))) return
        updateFolderSize(request.server.id, request.entry.fullPath) { it.copy(isLoading = true, error = null) }
        val probe = viewModelScope.launch {
            try {
                val size = controller.remoteFolderSize(request.server, request.entry.fullPath)
                updateFolderSize(request.server.id, request.entry.fullPath) {
                    FolderSizeState(
                        bytes = size.bytes,
                        itemCount = size.itemCount,
                        measuredAtEpochMs = currentTimeEpochMs(),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateFolderSize(request.server.id, request.entry.fullPath) { current ->
                    current.copy(isLoading = false, error = failed.message ?: "Size unavailable")
                }
            }
        }
        activeFolderSizeProbe = key to probe
        probe.join()
        if (activeFolderSizeProbe?.first == key) activeFolderSizeProbe = null
    }

    /** Paths staged from [serverId], empty when the pending copy belongs to another node. */
    fun stagedPathsFor(serverId: String): Set<String> =
        _stagedNodeCopy.value?.takeIf { it.sourceServerId == serverId }?.paths.orEmpty()

    fun toggleNodeCopySelection(server: Server, path: String) {
        val current = _stagedNodeCopy.value
        val paths = if (current?.sourceServerId == server.id) current.paths else emptySet()
        val next = if (path in paths) paths - path else paths + path
        if (next.isEmpty()) clearNodeCopySelection() else stageNodeCopySelection(server, next)
    }

    fun stageNodeCopySelection(server: Server, paths: Collection<String>) {
        // Use the same canonicalization the gate/audit uses; a `/a/../b` path staged for copy
        // must act on exactly the path shown in the confirmation.
        val (canonical, _) = RemoteManagePolicy.canonicalPaths(paths.toList())
        val unique = canonical.toSet()
        if (unique.isEmpty()) {
            clearNodeCopySelection()
            return
        }
        _stagedNodeCopy.value = StagedNodeCopy(server.id, unique)
        persistStagedNodeCopy(_stagedNodeCopy.value)
    }

    fun clearNodeCopySelection() {
        if (_stagedNodeCopy.value == null) return
        _stagedNodeCopy.value = null
        persistStagedNodeCopy(null)
    }

    private fun persistStagedNodeCopy(staged: StagedNodeCopy?) {
        viewModelScope.launch {
            repository.updatePreferences { prefs ->
                prefs.copy(
                    pendingNodeCopySourceId = staged?.sourceServerId,
                    pendingNodeCopyPaths = staged?.paths.orEmpty(),
                )
            }
        }
    }

    /** Copies the staged selection to the directory currently browsed on [target]. */
    fun copyStagedToHere(source: Server, target: Server, targetDirectory: String) {
        val paths = stagedPathsFor(source.id)
        if (paths.isEmpty()) return
        copyFilesToNode(source, paths.toList(), target, targetDirectory)
        clearNodeCopySelection()
    }

    /** Loads a node's last browsed directory once, either from route selection or cold start. */
    fun ensureFilesLoaded(server: Server) {
        val load = filesState(server.id).filesLoad
        if (load.hasLoaded || load.isLoading) return
        loadFiles(server, uiState.value.preferences.lastFilesPathsByServerId[server.id] ?: "/")
    }

    /** Route-driven node selection; the choice and its last directory are durable preferences. */
    fun selectServer(serverId: String?) {
        _selectedServerId.value = serverId
        viewModelScope.launch { repository.updatePreferences { it.copy(lastFilesServerId = serverId) } }
        if (serverId == null) return
        val snapshot = uiState.value
        val server = snapshot.servers.firstOrNull { it.id == serverId }
        if (server == null) {
            // The node flow may not have emitted this one yet; resolve it once off the main path.
            viewModelScope.launch {
                val resolved = repository.getServerById(serverId) ?: return@launch
                loadFiles(resolved, repository.preferences.first().lastFilesPathsByServerId[serverId] ?: "/")
            }
            return
        }
        // Start the listing synchronously: the screen's first-load effect then sees isLoading
        // and does not fire a second, competing SFTP listing for the same node.
        loadFiles(server, snapshot.preferences.lastFilesPathsByServerId[serverId] ?: "/")
    }

    private fun updateFiles(serverId: String, transform: (FilesState) -> FilesState) {
        _fileStates.update { current ->
            val state = current[serverId] ?: FilesState(serverId = serverId)
            current + (serverId to transform(state))
        }
    }

    /** Browser presentation state lives here, not in the screen, so it survives rotation. */
    fun setFileQuery(serverId: String, query: String) {
        updateFiles(serverId) { it.copy(fileQuery = query) }
    }

    fun setFileSort(serverId: String, sort: RemoteFileSort) {
        updateFiles(serverId) { it.copy(fileSort = sort) }
    }

    fun setShowHiddenFiles(serverId: String, show: Boolean) {
        updateFiles(serverId) { it.copy(showHiddenFiles = show) }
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
        // Folder sizes are cached across navigation with a TTL; only a real mutation calls
        // invalidateFolderSizes. Re-listing a directory is not evidence that its size changed.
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
            // A refresh of the same directory must not write the same preference again.
            if (changingDirectory) {
                repository.updatePreferences { prefs ->
                    prefs.copy(lastFilesPathsByServerId = prefs.lastFilesPathsByServerId + (server.id to normalized))
                }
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

    private fun updateFolderSize(serverId: String, path: String, transform: (FolderSizeState) -> FolderSizeState) {
        _folderSizes.update { current ->
            val perNode = current[serverId].orEmpty()
            current + (serverId to (perNode + (path to transform(perNode[path] ?: FolderSizeState()))))
        }
    }

    /**
     * Forget measured sizes after a real mutation on this node. Navigation and plain refreshes
     * deliberately keep the cache: re-listing a directory says nothing about a folder's subtree.
     */
    private fun invalidateFolderSizes(serverId: String) {
        if (activeFolderSizeProbe?.first?.startsWith("$serverId|") == true) {
            activeFolderSizeProbe?.second?.cancel()
            activeFolderSizeProbe = null
        }
        queuedFolderSizeKeys.removeAll { it.startsWith("$serverId|") }
        // A Channel cannot be filtered in place: put back the other nodes' pending requests.
        val otherNodes = mutableListOf<FolderSizeRequest>()
        while (true) {
            val pending = folderSizeRequests.tryReceive().getOrNull() ?: break
            if (pending.server.id != serverId) otherNodes += pending
        }
        otherNodes.forEach { pending ->
            queuedFolderSizeKeys += folderSizeKey(pending.server.id, pending.entry.fullPath)
            folderSizeRequests.trySend(pending)
        }
        _folderSizes.update { current -> current + (serverId to emptyMap()) }
        _folderSizeGeneration.update { it + 1 }
    }

    /**
     * Queues one visible folder's recursive size. Fresh cached sizes are reused, duplicates are
     * coalesced, and a single consumer walks one folder at a time after the navigation burst
     * settles — a directory with dozens of children must never start dozens of `du` processes.
     */
    fun requestFolderSize(server: Server, entry: RemoteFileEntry) {
        if (!entry.isDirectory) return
        val key = folderSizeKey(server.id, entry.fullPath)
        // A row can recompose while its probe is in flight; do not queue a second walk for it.
        if (queuedFolderSizeKeys.contains(key) || activeFolderSizeProbe?.first == key) return
        if (folderSizeIsFresh(_folderSizes.value[server.id]?.get(entry.fullPath))) return
        queuedFolderSizeKeys += key
        folderSizeRequests.trySend(
            FolderSizeRequest(server, entry, filesState(server.id).currentPath, _folderSizeGeneration.value),
        )
    }

    /** Directories at [path] for the destination folder browser; callers handle listing errors. */
    suspend fun listRemoteDirectories(server: Server, path: String): List<RemoteFileEntry> =
        controller.listFiles(server, path).filter { it.isDirectory }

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
        if (filesState(server.id).pendingTransferConfirmation != null) {
            setFilesMessage(server.id, "A transfer confirmation is already open; approve or dismiss it first")
            return
        }
        if (requiresTransferConfirmation(entry.sizeBytes)) {
            pendingDownloads[server.id] = PendingDownloadPick(server, entry, destination)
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
            startFileDownload(server, entry, destination)
        }
    }

    /** Streams the FileKit-picker file [source] into the captured remote directory. */
    fun prepareFileUpload(
        server: Server,
        source: PlatformFile,
        destinationDirectory: String = filesState(server.id).currentPath,
    ) {
        val streams = transferStreams
        if (streams == null) {
            setFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        // Capture the directory before asynchronous FileKit metadata lookup. A later node or
        // directory selection must not redirect this upload or its retry.
        val directory = normalizeRemotePath(destinationDirectory) ?: filesState(server.id).currentPath
        if (filesState(server.id).pendingTransferConfirmation != null) {
            setFilesMessage(server.id, "A transfer confirmation is already open; approve or dismiss it first")
            return
        }
        val started = currentTimeEpochMs()
        viewModelScope.launch {
            var localName: String? = null
            var size: Long? = null
            try {
                localName = safeTransferFileName(withContext(ioDispatcher) { streams.displayName(source) })
                // A negative size means the platform could not stat the file; never carry it
                // as a real byte count into preflight/progress.
                size = withContext(ioDispatcher) { streams.sizeOf(source) }.takeIf { it >= 0L } ?: -1L
                preflightFileUpload(server, source, directory, localName, size)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                val name = localName ?: "Selected file"
                val path = remotePathForUpload(directory, name)
                retainTransferReceipt(
                    FileTransferReceipt(
                        id = newTransferId(),
                        direction = FileTransferDirection.UPLOAD,
                        serverId = server.id,
                        serverName = server.name,
                        remotePath = path,
                        localFileName = name,
                        outcome = FileTransferOutcome.FAILED,
                        error = "Upload metadata/preflight failed: ${failed.message}",
                        durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                        completedAtEpochMs = currentTimeEpochMs(),
                        retry = FileTransferRetryPayload.Upload(server.id, source, directory, localName, size),
                    ),
                )
                setFilesMessage(server.id, "Upload failed: ${failed.message}")
            }
        }
    }

    private suspend fun preflightFileUpload(
        server: Server,
        source: PlatformFile,
        destinationDirectory: String,
        localName: String,
        totalBytes: Long,
        sizeConfirmed: Boolean = false,
        consentedCollisionPaths: Set<String> = emptySet(),
    ) {
        val destinationPath = remotePathForUpload(destinationDirectory, localName)
        val started = currentTimeEpochMs()
        try {
            val existing = controller.listFiles(server, parentRemotePath(destinationPath))
                .mapTo(mutableSetOf()) { it.fullPath }
            val target = TransferTarget(destinationPath, localName = localName, sizeBytes = totalBytes)
            val decisions = planTransferTargets(listOf(target), existing, consentedCollisionPaths)
            val hasCollision = decisions.any { it.disposition != TransferDisposition.NEW }
            if (!sizeConfirmed && (hasCollision || requiresTransferConfirmation(totalBytes))) {
                pendingUploads[server.id] = PendingUploadPick(server, source, destinationDirectory)
                updateFiles(server.id) {
                    it.copy(
                        pendingTransferConfirmation = PendingTransferConfirmation(
                            serverId = server.id,
                            direction = FileTransferDirection.UPLOAD,
                            remotePath = destinationPath,
                            localName = localName,
                            totalBytes = totalBytes,
                            targets = decisions,
                        ),
                    )
                }
                return
            }
            val decision = decisions.single()
            if (decision.willTransfer) {
                startFileUpload(server, source, localName, destinationPath, totalBytes)
            } else {
                retainSkippedUpload(server, source, destinationDirectory, localName, totalBytes, destinationPath)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Throwable) {
            retainTransferReceipt(
                FileTransferReceipt(
                    id = newTransferId(),
                    direction = FileTransferDirection.UPLOAD,
                    serverId = server.id,
                    serverName = server.name,
                    remotePath = destinationPath,
                    localFileName = localName,
                    outcome = FileTransferOutcome.FAILED,
                    error = "Upload preflight failed: ${failed.message}",
                    durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                    completedAtEpochMs = currentTimeEpochMs(),
                    retry = FileTransferRetryPayload.Upload(server.id, source, destinationDirectory, localName, totalBytes),
                ),
            )
            setFilesMessage(server.id, "Upload preflight failed: ${failed.message}")
        }
    }

    private fun retainSkippedUpload(
        server: Server,
        source: PlatformFile,
        directory: String,
        localName: String,
        totalBytes: Long,
        destinationPath: String,
    ) {
        retainTransferReceipt(
            FileTransferReceipt(
                id = newTransferId(),
                direction = FileTransferDirection.UPLOAD,
                serverId = server.id,
                serverName = server.name,
                remotePath = destinationPath,
                localFileName = localName,
                outcome = FileTransferOutcome.SKIPPED,
                error = "Destination already exists; overwrite was not approved",
                durationMs = 0L,
                completedAtEpochMs = currentTimeEpochMs(),
                retry = FileTransferRetryPayload.Upload(server.id, source, directory, localName, totalBytes),
            ),
        )
        setFilesMessage(server.id, "Upload skipped: $destinationPath already exists")
    }

    /** Confirm this node's size/collision dialog. Consent is bound to exact target paths. */
    fun confirmPendingTransfer(serverId: String, consentedCollisionPaths: Set<String> = emptySet()) {
        val pending = filesState(serverId).pendingTransferConfirmation ?: return
        if (pending.serverId != serverId) return
        updateFiles(serverId) { it.copy(pendingTransferConfirmation = null) }
        when (pending.direction) {
            FileTransferDirection.DOWNLOAD -> {
                val pick = pendingDownloads.remove(serverId)
                if (pick != null) {
                    startFileDownload(pick.server, pick.entry, pick.destination)
                }
            }
            FileTransferDirection.UPLOAD -> {
                val pick = pendingUploads.remove(serverId)
                if (pick != null) {
                    // Re-list on confirmation: a target created while the dialog was open is
                    // never overwritten without newly named consent.
                    viewModelScope.launch {
                        preflightFileUpload(
                            pick.server,
                            pick.source,
                            pick.destinationDirectory,
                            pending.localName,
                            pending.totalBytes,
                            sizeConfirmed = true,
                            consentedCollisionPaths = consentedCollisionPaths.intersect(pending.collisionTargetPaths),
                        )
                    }
                }
            }
            FileTransferDirection.NODE_TO_NODE -> {
                val pick = pendingNodeCopies.remove(serverId)
                if (pick != null) {
                    viewModelScope.launch {
                        preflightNodeCopy(
                            pick.source,
                            pick.target,
                            pick.targetDirectory,
                            pick.targets,
                            pick.emptyDirectoryCopies,
                            sizeConfirmed = true,
                            consentedCollisionPaths = consentedCollisionPaths.intersect(pending.collisionTargetPaths),
                        )
                    }
                }
            }
        }
    }

    /** "Cancel" on the size/collision dialog: drops this node's stashed pick. */
    fun dismissPendingTransfer(serverId: String) {
        pendingDownloads.remove(serverId)
        pendingUploads.remove(serverId)
        pendingNodeCopies.remove(serverId)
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
     * Copies selected files and directories (recursively) to another node as a queued sequence.
     * Destination metadata is refreshed before dispatch; collisions default to SKIP and individual
     * failures do not stop later files. Cancelling any row stops the queue and skips undispatched rows.
     */
    fun copyFilesToNode(
        source: Server,
        sourcePaths: List<String>,
        target: Server,
        targetDirectory: String,
        sourceSizes: Map<String, Long> = emptyMap(),
    ) {
        if (sourcePaths.isEmpty()) return
        val directory = normalizeRemotePath(targetDirectory)
        if (directory == null) {
            setFilesMessage(source.id, "Copy needs an absolute destination directory beginning with /")
            return
        }
        val distinctSources = sourcePaths.distinct()
        if (source.id == target.id) {
            val selfTarget = distinctSources.firstOrNull { path ->
                val clean = normalizeRemotePath(path) ?: path
                directory == clean || directory.startsWith("$clean/")
            }
            if (selfTarget != null) {
                setFilesMessage(source.id, "Cannot copy $selfTarget into itself")
                return
            }
        }
        viewModelScope.launch {
            val started = currentTimeEpochMs()
            val plan = try {
                expandNodeCopyPlan(source, distinctSources, directory, sourceSizes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                distinctSources.forEach { sourcePath ->
                    val name = safeTransferFileName(sourcePath.substringAfterLast('/'))
                    val fallbackTarget = TransferTarget(
                        targetPath = remotePathForUpload(directory, name),
                        sourcePath = sourcePath,
                        localName = name,
                        sizeBytes = sourceSizes[sourcePath] ?: -1L,
                    )
                    retainTransferReceipt(
                        FileTransferReceipt(
                            id = newTransferId(),
                            direction = FileTransferDirection.NODE_TO_NODE,
                            serverId = source.id,
                            serverName = source.name,
                            remotePath = sourcePath,
                            localFileName = name,
                            outcome = FileTransferOutcome.FAILED,
                            error = "Copy source inspection failed: ${failed.message}",
                            durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                            completedAtEpochMs = currentTimeEpochMs(),
                            targetServerId = target.id,
                            targetServerName = target.name,
                            targetPath = fallbackTarget.targetPath,
                            retry = nodeCopyRetry(source, target, fallbackTarget),
                        ),
                    )
                }
                setFilesMessage(source.id, "Copy preflight failed: ${failed.message}")
                return@launch
            }
            if (plan.targets.isEmpty() && plan.emptyDirectoryCopies.isEmpty()) {
                setFilesMessage(source.id, "Nothing selected to copy")
                return@launch
            }
            preflightNodeCopy(source, target, directory, plan.targets, plan.emptyDirectoryCopies)
        }
    }

    private suspend fun expandNodeCopyPlan(
        source: Server,
        sourcePaths: List<String>,
        destinationRoot: String,
        sourceSizes: Map<String, Long>,
    ): NodeCopyPlan {
        val inMemoryEntries = filesState(source.id).files.associateBy { it.fullPath }
        val parentCache = mutableMapOf<String, List<RemoteFileEntry>>()
        val targets = mutableListOf<TransferTarget>()
        val emptyDirectoryCopies = mutableListOf<Pair<String, String>>()
        val visitedDirs = mutableSetOf<String>()

        suspend fun lookupEntry(path: String): RemoteFileEntry? {
            inMemoryEntries[path]?.let { return it }
            val parent = parentRemotePath(path)
            val siblings = parentCache.getOrPut(parent) { controller.listFiles(source, parent) }
            return siblings.firstOrNull { it.fullPath == path }
        }

        suspend fun walkDirectory(sourceDir: String, targetDir: String) {
            if (!visitedDirs.add(sourceDir)) return
            val children = controller.listFiles(source, sourceDir)
            if (children.isEmpty()) {
                emptyDirectoryCopies += sourceDir to targetDir
                return
            }
            children.forEach { child ->
                val childName = safeTransferFileName(child.name)
                val childTarget = remotePathForUpload(targetDir, childName)
                if (child.isDirectory) {
                    walkDirectory(child.fullPath, childTarget)
                } else {
                    targets += TransferTarget(
                        targetPath = childTarget,
                        sourcePath = child.fullPath,
                        localName = childName,
                        sizeBytes = child.sizeBytes,
                    )
                }
            }
        }

        sourcePaths.forEach { sourcePath ->
            val name = safeTransferFileName(sourcePath.substringAfterLast('/'))
            val destPath = remotePathForUpload(destinationRoot, name)
            val entry = lookupEntry(sourcePath)
            if (entry?.isDirectory == true) {
                walkDirectory(entry.fullPath, destPath)
            } else {
                targets += TransferTarget(
                    targetPath = destPath,
                    sourcePath = sourcePath,
                    localName = name,
                    sizeBytes = sourceSizes[sourcePath] ?: entry?.sizeBytes ?: -1L,
                )
            }
        }

        return NodeCopyPlan(
            targets = targets,
            emptyDirectoryCopies = emptyDirectoryCopies,
        )
    }

    private suspend fun collectExistingTargetPaths(
        target: Server,
        directory: String,
        targets: List<TransferTarget>,
    ): Set<String> {
        val rootEntries = controller.listFiles(target, directory)
        val existing = rootEntries.mapTo(mutableSetOf()) { it.fullPath }
        val neededParents = targets.mapTo(mutableSetOf()) { parentRemotePath(it.targetPath) } - directory
        if (neededParents.isEmpty()) return existing

        // Walk only subdirectories that already exist on the target node so new folder trees
        // avoid extra SFTP round trips while existing trees catch every nested collision.
        val listedDirs = mutableMapOf<String, List<RemoteFileEntry>>(directory to rootEntries)
        suspend fun ensureListed(dirPath: String): List<RemoteFileEntry> {
            listedDirs[dirPath]?.let { return it }
            val parent = parentRemotePath(dirPath)
            val parentEntries = if (parent == dirPath) emptyList() else ensureListed(parent)
            val dirEntry = parentEntries.firstOrNull { it.fullPath == dirPath && it.isDirectory }
            val entries = if (dirEntry != null) controller.listFiles(target, dirPath) else emptyList()
            listedDirs[dirPath] = entries
            existing.addAll(entries.map { it.fullPath })
            return entries
        }
        neededParents.forEach { ensureListed(it) }
        return existing
    }

    private suspend fun preflightNodeCopy(
        source: Server,
        target: Server,
        directory: String,
        targets: List<TransferTarget>,
        emptyDirectoryCopies: List<Pair<String, String>> = emptyList(),
        sizeConfirmed: Boolean = false,
        consentedCollisionPaths: Set<String> = emptySet(),
    ) {
        val started = currentTimeEpochMs()
        try {
            val existing = if (targets.isEmpty()) {
                emptySet()
            } else {
                collectExistingTargetPaths(target, directory, targets)
            }
            val decisions = planTransferTargets(targets, existing, consentedCollisionPaths)
            val hasCollision = decisions.any { it.disposition != TransferDisposition.NEW }
            val totalBytes = targets.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            // Preserve the existing per-file 100 MB gate; a batch of smaller files does not
            // become a "large transfer" merely because their combined size crosses it.
            val requiresSizeConfirmation = targets.any { requiresTransferConfirmation(it.sizeBytes) }
            if (!sizeConfirmed && (hasCollision || requiresSizeConfirmation)) {
                pendingNodeCopies[source.id] = PendingNodeCopyPick(
                    source = source,
                    target = target,
                    targetDirectory = directory,
                    targets = targets,
                    emptyDirectoryCopies = emptyDirectoryCopies,
                )
                updateFiles(source.id) {
                    it.copy(
                        pendingTransferConfirmation = PendingTransferConfirmation(
                            serverId = source.id,
                            direction = FileTransferDirection.NODE_TO_NODE,
                            remotePath = targets.first().sourcePath.orEmpty(),
                            localName = if (targets.size == 1) targets.single().localName else "${targets.size} files",
                            totalBytes = totalBytes,
                            targets = decisions,
                            targetServerId = target.id,
                            requiresSizeConfirmation = requiresSizeConfirmation,
                        ),
                    )
                }
                return
            }
            startNodeCopyBatch(source, target, directory, decisions, emptyDirectoryCopies)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Throwable) {
            targets.forEach { transferTarget ->
                retainTransferReceipt(
                    FileTransferReceipt(
                        id = newTransferId(),
                        direction = FileTransferDirection.NODE_TO_NODE,
                        serverId = source.id,
                        serverName = source.name,
                        remotePath = transferTarget.sourcePath.orEmpty(),
                        localFileName = transferTarget.localName,
                        outcome = FileTransferOutcome.FAILED,
                        error = "Copy preflight failed: ${failed.message}",
                        durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                        completedAtEpochMs = currentTimeEpochMs(),
                        targetServerId = target.id,
                        targetServerName = target.name,
                        targetPath = transferTarget.targetPath,
                        retry = nodeCopyRetry(source, target, transferTarget),
                    ),
                )
            }
            setFilesMessage(source.id, "Copy preflight failed: ${failed.message}")
        }
    }

    private fun startNodeCopyBatch(
        source: Server,
        target: Server,
        destinationRoot: String,
        decisions: List<TransferTargetDecision>,
        emptyDirectoryCopies: List<Pair<String, String>> = emptyList(),
    ) {
        val skipped = decisions.filterNot { it.willTransfer }
        skipped.forEach { decision ->
            retainTransferReceipt(
                FileTransferReceipt(
                    id = newTransferId(),
                    direction = FileTransferDirection.NODE_TO_NODE,
                    serverId = source.id,
                    serverName = source.name,
                    remotePath = decision.target.sourcePath.orEmpty(),
                    localFileName = decision.target.localName,
                    outcome = FileTransferOutcome.SKIPPED,
                    error = "Destination already exists; overwrite was not approved",
                    durationMs = 0L,
                    completedAtEpochMs = currentTimeEpochMs(),
                    targetServerId = target.id,
                    targetServerName = target.name,
                    targetPath = decision.target.targetPath,
                    retry = nodeCopyRetry(source, target, decision.target),
                ),
            )
        }
        val transferDecisions = decisions.filter { it.willTransfer }
        if (transferDecisions.isEmpty() && emptyDirectoryCopies.isEmpty()) {
            setFilesMessage(source.id, "Copy skipped ${skipped.size} existing target(s); nothing was dispatched")
            return
        }
        if (transferDecisions.isEmpty() && emptyDirectoryCopies.isNotEmpty()) {
            viewModelScope.launch {
                var dirsSucceeded = 0
                var dirsFailed = 0
                emptyDirectoryCopies.forEach { (sourceDir, targetDir) ->
                    val name = safeTransferFileName(sourceDir.substringAfterLast('/'))
                    val started = currentTimeEpochMs()
                    val targetRef = TransferTarget(targetDir, sourcePath = sourceDir, localName = name, sizeBytes = 0L)
                    try {
                        controller.createRemoteDirectory(target, targetDir)
                        retainTransferReceipt(
                            FileTransferReceipt(
                                id = newTransferId(),
                                direction = FileTransferDirection.NODE_TO_NODE,
                                serverId = source.id,
                                serverName = source.name,
                                remotePath = sourceDir,
                                localFileName = name,
                                outcome = FileTransferOutcome.SUCCESS,
                                error = null,
                                durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                                completedAtEpochMs = currentTimeEpochMs(),
                                targetServerId = target.id,
                                targetServerName = target.name,
                                targetPath = targetDir,
                                retry = nodeCopyRetry(source, target, targetRef),
                            ),
                        )
                        dirsSucceeded++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failed: Throwable) {
                        val blocked = failed.message?.contains("Safe Read-Only", ignoreCase = true) == true
                        retainTransferReceipt(
                            FileTransferReceipt(
                                id = newTransferId(),
                                direction = FileTransferDirection.NODE_TO_NODE,
                                serverId = source.id,
                                serverName = source.name,
                                remotePath = sourceDir,
                                localFileName = name,
                                outcome = if (blocked) FileTransferOutcome.BLOCKED else FileTransferOutcome.FAILED,
                                error = failed.message ?: "Folder copy failed",
                                durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                                completedAtEpochMs = currentTimeEpochMs(),
                                targetServerId = target.id,
                                targetServerName = target.name,
                                targetPath = targetDir,
                                retry = nodeCopyRetry(source, target, targetRef),
                            ),
                        )
                        dirsFailed++
                    }
                }
                if (dirsFailed == 0) {
                    setFilesMessage(
                        source.id,
                        if (dirsSucceeded == 1) "Copied folder ${emptyDirectoryCopies.single().first.substringAfterLast('/')} to ${target.name}"
                        else "Copied $dirsSucceeded empty folder(s) to ${target.name}",
                    )
                } else {
                    setFilesMessage(source.id, "Folder copy finished: $dirsSucceeded succeeded, $dirsFailed failed")
                }
            }
            return
        }
        val rows = transferDecisions.map { decision ->
            ActiveFileTransfer(
                id = newTransferId(),
                serverId = source.id,
                direction = FileTransferDirection.NODE_TO_NODE,
                remotePath = decision.target.sourcePath.orEmpty(),
                localFileName = decision.target.localName,
                totalBytes = decision.target.sizeBytes,
                targetServerId = target.id,
                targetPath = decision.target.targetPath,
            )
        }
        rows.forEach { addActiveTransfer(source.id, it) }

        val job = viewModelScope.launch {
            var succeeded = 0
            var failureCount = 0
            val createdDirs = mutableSetOf<String>()
            val readOnly = repository.preferences.first().safeReadOnlyMode
            rows.forEachIndexed { index, row ->
                val decision = transferDecisions[index]
                val targetPath = row.targetPath ?: return@forEachIndexed
                val started = currentTimeEpochMs()
                var audit: FileTransferAuditReceipt? = null
                try {
                    val parentDir = parentRemotePath(targetPath)
                    if (parentDir != destinationRoot && parentDir !in createdDirs && !readOnly) {
                        controller.createRemoteDirectory(target, parentDir)
                        createdDirs += parentDir
                    }
                    val bytes = controller.copyFileBetweenNodes(
                        source,
                        target,
                        row.remotePath,
                        targetPath,
                        onProgress = { progress -> updateTransferProgress(source.id, row.id, progress) },
                        onAudit = { audit = it },
                    )
                    retainTransferReceipt(
                        FileTransferReceipt(
                            id = row.id,
                            direction = FileTransferDirection.NODE_TO_NODE,
                            serverId = source.id,
                            serverName = source.name,
                            remotePath = row.remotePath,
                            localFileName = row.localFileName,
                            outcome = audit?.outcome?.toFileTransferOutcome() ?: FileTransferOutcome.SUCCESS,
                            error = audit?.error,
                            durationMs = audit?.durationMs ?: currentTimeEpochMs() - started,
                            completedAtEpochMs = currentTimeEpochMs(),
                            auditId = audit?.auditId,
                            targetServerId = target.id,
                            targetServerName = target.name,
                            targetPath = targetPath,
                            retry = nodeCopyRetry(source, target, decision.target),
                        ),
                    )
                    removeActiveTransfer(source.id, row.id)
                    succeeded++
                    setFilesMessage(source.id, "Copied ${row.localFileName} to ${target.name}:$targetPath ($bytes bytes)")
                } catch (timeout: TimeoutCancellationException) {
                    retainTransferReceipt(
                        FileTransferReceipt(
                            id = row.id,
                            direction = FileTransferDirection.NODE_TO_NODE,
                            serverId = source.id,
                            serverName = source.name,
                            remotePath = row.remotePath,
                            localFileName = row.localFileName,
                            outcome = audit?.outcome?.toFileTransferOutcome() ?: FileTransferOutcome.TIMEOUT,
                            error = audit?.error ?: timeout.message ?: "Copy timed out",
                            durationMs = audit?.durationMs ?: currentTimeEpochMs() - started,
                            completedAtEpochMs = currentTimeEpochMs(),
                            auditId = audit?.auditId,
                            targetServerId = target.id,
                            targetServerName = target.name,
                            targetPath = targetPath,
                            retry = nodeCopyRetry(source, target, decision.target),
                        ),
                    )
                    removeActiveTransfer(source.id, row.id)
                    failureCount++
                    setFilesMessage(source.id, "Copy timed out: ${row.localFileName}; continuing batch")
                } catch (cancelled: CancellationException) {
                    retainTransferReceipt(
                        FileTransferReceipt(
                            id = row.id,
                            direction = FileTransferDirection.NODE_TO_NODE,
                            serverId = source.id,
                            serverName = source.name,
                            remotePath = row.remotePath,
                            localFileName = row.localFileName,
                            outcome = audit?.outcome?.toFileTransferOutcome() ?: FileTransferOutcome.CANCELLED,
                            error = audit?.error ?: cancelled.message ?: "Copy cancelled",
                            durationMs = audit?.durationMs ?: currentTimeEpochMs() - started,
                            completedAtEpochMs = currentTimeEpochMs(),
                            auditId = audit?.auditId,
                            targetServerId = target.id,
                            targetServerName = target.name,
                            targetPath = targetPath,
                            retry = nodeCopyRetry(source, target, decision.target),
                        ),
                    )
                    rows.drop(index + 1).forEachIndexed { queuedOffset, queued ->
                        val queuedDecision = transferDecisions[index + 1 + queuedOffset]
                        retainTransferReceipt(
                            FileTransferReceipt(
                                id = queued.id,
                                direction = FileTransferDirection.NODE_TO_NODE,
                                serverId = source.id,
                                serverName = source.name,
                                remotePath = queued.remotePath,
                                localFileName = queued.localFileName,
                                outcome = FileTransferOutcome.SKIPPED,
                                error = "Queue cancelled before this file was dispatched",
                                durationMs = 0L,
                                completedAtEpochMs = currentTimeEpochMs(),
                                targetServerId = target.id,
                                targetServerName = target.name,
                                targetPath = queued.targetPath,
                                retry = nodeCopyRetry(source, target, queuedDecision.target),
                            ),
                        )
                    }
                    rows.forEach { removeActiveTransfer(source.id, it.id) }
                    setFilesMessage(source.id, "Copy cancelled: ${row.localFileName}")
                    if (!viewModelScope.isActive) throw cancelled
                    return@launch
                } catch (failed: Throwable) {
                    retainTransferReceipt(
                        FileTransferReceipt(
                            id = row.id,
                            direction = FileTransferDirection.NODE_TO_NODE,
                            serverId = source.id,
                            serverName = source.name,
                            remotePath = row.remotePath,
                            localFileName = row.localFileName,
                            outcome = audit?.outcome?.toFileTransferOutcome() ?: FileTransferOutcome.FAILED,
                            error = audit?.error ?: failed.message ?: "Copy failed",
                            durationMs = audit?.durationMs ?: currentTimeEpochMs() - started,
                            completedAtEpochMs = currentTimeEpochMs(),
                            auditId = audit?.auditId,
                            targetServerId = target.id,
                            targetServerName = target.name,
                            targetPath = targetPath,
                            retry = nodeCopyRetry(source, target, decision.target),
                        ),
                    )
                    removeActiveTransfer(source.id, row.id)
                    failureCount++
                    setFilesMessage(source.id, "Copy failed: ${row.localFileName} — ${failed.message}; continuing batch")
                }
            }
            if (!readOnly && emptyDirectoryCopies.isNotEmpty()) {
                emptyDirectoryCopies.forEach { (sourceDir, targetDir) ->
                    if (targetDir !in createdDirs) {
                        val started = currentTimeEpochMs()
                        val name = safeTransferFileName(sourceDir.substringAfterLast('/'))
                        val targetRef = TransferTarget(targetDir, sourcePath = sourceDir, localName = name, sizeBytes = 0L)
                        try {
                            controller.createRemoteDirectory(target, targetDir)
                            createdDirs += targetDir
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failed: Throwable) {
                            failureCount++
                            retainTransferReceipt(
                                FileTransferReceipt(
                                    id = newTransferId(),
                                    direction = FileTransferDirection.NODE_TO_NODE,
                                    serverId = source.id,
                                    serverName = source.name,
                                    remotePath = sourceDir,
                                    localFileName = name,
                                    outcome = FileTransferOutcome.FAILED,
                                    error = "Folder copy failed: ${failed.message}",
                                    durationMs = (currentTimeEpochMs() - started).coerceAtLeast(0L),
                                    completedAtEpochMs = currentTimeEpochMs(),
                                    targetServerId = target.id,
                                    targetServerName = target.name,
                                    targetPath = targetDir,
                                    retry = nodeCopyRetry(source, target, targetRef),
                                ),
                            )
                        }
                    }
                }
            }
            if (failureCount == 0) {
                setFilesMessage(
                    source.id,
                    if (rows.size == 1) "Copied ${rows.single().localFileName} to ${target.name}"
                    else "Copied $succeeded file(s) to ${target.name}",
                )
            } else {
                setFilesMessage(source.id, "Copy finished: $succeeded succeeded, $failureCount failed")
            }
        }
        rows.forEach { registerTransferJob(it.id, source.id, job) }
    }

    private fun nodeCopyRetry(source: Server, target: Server, transferTarget: TransferTarget) =
        FileTransferRetryPayload.NodeCopy(
            sourceServerId = source.id,
            targetServerId = target.id,
            sourcePath = transferTarget.sourcePath.orEmpty(),
            targetDirectory = parentRemotePath(transferTarget.targetPath),
            targetPath = transferTarget.targetPath,
            localName = transferTarget.localName,
            sizeBytes = transferTarget.sizeBytes,
        )

    // ------------------------------------------------------------------
    // Remote file management: New folder / Delete / Rename / Move.
    // Create is mutating-only and runs ungated; delete, rename and move are Destructive
    // actions and cross [gate]. Every batch keeps the copy-queue granularity: exactly one
    // audited operation per path, refreshed listing when the batch finishes.
    // ------------------------------------------------------------------

    /** Creates a new directory under the currently browsed one after policy validation. */
    fun createDirectory(server: Server, name: String) {
        val validationError = remoteEntryNameError(name)
        if (validationError != null) {
            setFilesMessage(server.id, validationError)
            return
        }
        val parent = filesState(server.id).currentPath
        val fullPath = remotePathForUpload(parent, name)
        viewModelScope.launch {
            try {
                controller.createRemoteDirectory(server, fullPath)
                setFilesMessage(server.id, "Created folder $fullPath")
                invalidateFolderSizes(server.id)
                loadFiles(server, parent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                setFilesMessage(server.id, "Create folder failed: ${failed.message}")
            }
        }
    }

    /** Stages the delete of [paths] (each an absolute remote path) through the gate. */
    fun requestDelete(server: Server, paths: List<String>) {
        val (usable, rejected) = RemoteManagePolicy.canonicalPaths(paths)
        if (rejected.isNotEmpty()) {
            setFilesMessage(server.id, "Skipped ${rejected.size} invalid path(s)")
        }
        if (usable.isEmpty()) return
        val count = usable.size
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONFIG,
                actionTitle = if (count == 1) "Delete ${usable.single().substringAfterLast('/')}" else "Delete $count items",
                command = deleteCommandPreview(usable),
                dialogTitle = if (count == 1) "Delete ${usable.single().substringAfterLast('/')}?" else "Delete $count items?",
                dialogDescription = if (count == 1) {
                    "Permanently removes ${usable.single()} from ${server.name}. A folder is removed with everything inside it. Deleted data cannot be recovered."
                } else {
                    "Permanently removes $count items from ${server.name}, folders with everything inside them. Deleted data cannot be recovered."
                },
                execute = { runManagedBatch(server, "Delete", usable.map { ManagedItem(it.substringAfterLast('/'), it, null) }) },
            ),
            destructive = true,
        )
    }

    /** Stages renaming [path] to [newName] (same parent directory) through the gate. */
    fun requestRename(server: Server, path: String, newName: String) {
        val source = RemoteManagePolicy.canonicalPath(path)
        if (source == null) {
            setFilesMessage(server.id, "Cannot rename an invalid or non-canonical path")
            return
        }
        val validationError = remoteEntryNameError(newName)
        if (validationError != null) {
            setFilesMessage(server.id, validationError)
            return
        }
        val target = remotePathForUpload(parentRemotePath(source), newName)
        if (target == source) return
        val oldName = source.substringAfterLast('/')
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONFIG,
                actionTitle = "Rename $oldName -> $newName",
                command = "sftp rename $source -> $target",
                dialogTitle = "Rename $oldName?",
                dialogDescription = "Renames '$source' to '$newName' on ${server.name}. " +
                    "If that name is taken, the previous target stays at $target.bak.",
                execute = { runManagedBatch(server, "Rename", listOf(ManagedItem(newName, source, target))) },
            ),
            destructive = true,
        )
    }

    /** Stages moving [paths] into [targetDirectory] (absolute, remote) through the gate. */
    fun requestMove(server: Server, paths: List<String>, targetDirectory: String) {
        val trimmedDirectory = targetDirectory.trim().trimEnd('/').ifEmpty { "/" }
        val directory = normalizeRemotePath(trimmedDirectory)?.takeIf { it == trimmedDirectory }
        if (directory == null) {
            setFilesMessage(server.id, "Move needs an absolute destination directory beginning with /")
            return
        }
        val (usable, rejected) = RemoteManagePolicy.canonicalPaths(paths)
        if (rejected.isNotEmpty()) {
            setFilesMessage(server.id, "Skipped ${rejected.size} invalid path(s)")
        }
        if (usable.isEmpty()) return
        // A directory moved into itself (or one of its own children) would vanish below itself.
        val selfNested = usable.firstOrNull { path -> directory == path || directory.startsWith("$path/") }
        if (selfNested != null) {
            setFilesMessage(server.id, "Cannot move ${selfNested.substringAfterLast('/')} into itself")
            return
        }
        // An item already sitting in the destination has no move to run; refusing the whole
        // intent beats dispatching a self-rename onto the node.
        val movable = usable.filter { remotePathForUpload(directory, it.substringAfterLast('/')) != it }
        if (movable.isEmpty()) {
            setFilesMessage(server.id, "The selected items are already in $directory")
            return
        }
        val movePlan = planMoveTargets(movable, directory)
        if (movePlan.duplicateNames.isNotEmpty()) {
            setFilesMessage(
                server.id,
                "Cannot move: ${movePlan.duplicateNames.sorted().joinToString(", ")} would collide in $directory",
            )
            return
        }
        val count = movable.size
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONFIG,
                actionTitle = if (count == 1) "Move ${movable.single().substringAfterLast('/')}" else "Move $count items",
                command = movable.joinToString("; ") { path ->
                    "sftp rename $path -> ${remotePathForUpload(directory, path.substringAfterLast('/'))}"
                },
                dialogTitle = if (count == 1) "Move ${movable.single().substringAfterLast('/')}?" else "Move $count items?",
                dialogDescription = "Moves $count item(s) from ${movable.first().substringBeforeLast('/')} " +
                    "to $directory on ${server.name}. An existing target is kept at <target>.bak.",
                execute = {
                    runManagedBatch(
                        server,
                        "Move",
                        movable.map { path -> ManagedItem(path.substringAfterLast('/'), path, remotePathForUpload(directory, path.substringAfterLast('/'))) },
                    )
                },
            ),
            destructive = true,
        )
    }

    fun confirmPendingAction() = gate.confirm()

    fun dismissPendingAction() = gate.dismiss()

    /** Called when the screen leaves composition; a visible confirmation is never left silently pending. */
    fun cancelPendingActions() = gate.cancel()

    private data class ManagedItem(val displayName: String, val fromPath: String, val toPath: String?)

    /** The node whose staged confirmation is in flight; [GateEffect.Authenticating] targets it. */
    private var pendingActionServerId: String? = null

    private fun applyGateEffect(effect: GateEffect) {
        when (effect) {
            is GateEffect.Stage -> {
                pendingActionServerId = effect.request.server.id
                updateFiles(effect.request.server.id) {
                    it.copy(pendingConfirmation = effect.request, statusMessage = null)
                }
            }
            is GateEffect.Execute -> {
                updateFiles(effect.request.server.id) { it.copy(pendingConfirmation = null) }
                viewModelScope.launch { effect.request.execute() }
            }
            is GateEffect.Blocked -> updateFiles(effect.request.server.id) {
                it.copy(
                    pendingConfirmation = null,
                    statusMessage = "Blocked: ${effect.request.actionTitle}. ${effect.reason}.",
                )
            }
            is GateEffect.BusyRefusal -> updateFiles(effect.request.server.id) {
                // Do not clear the first staged intent: only this second request was refused.
                it.copy(statusMessage = "Blocked: ${effect.request.actionTitle}. ${effect.reason}.")
            }
            is GateEffect.Cancelled -> updateFiles(effect.request.server.id) {
                it.copy(
                    pendingConfirmation = null,
                    statusMessage = "Cancelled: ${effect.request.actionTitle} — ${effect.reason}.",
                )
            }
            // Authenticating carries no request (biometric prompt in flight); it always
            // belongs to the action staged above.
            is GateEffect.Authenticating -> pendingActionServerId?.let { serverId ->
                updateFiles(serverId) { it.copy(isAuthenticating = effect.active) }
            }
        }
    }

/**
     * Runs one audited controller operation per item (delete when [ManagedItem.toPath] is
     * null, move otherwise), mirroring the node-copy queue: the batch stops at the first
     * failed or cancelled item, and the listing is refreshed whatever the outcome.
     */
    private suspend fun runManagedBatch(server: Server, verb: String, items: List<ManagedItem>) {
        var stopped = false
        var completed = 0
        for (item in items) {
            try {
                if (item.toPath == null) {
                    controller.deleteRemotePath(server, item.fromPath)
                } else {
                    controller.moveRemotePath(server, item.fromPath, item.toPath)
                }
                completed++
            } catch (timeout: TimeoutCancellationException) {
                setFilesMessage(server.id, batchFailureMessage(verb, completed, item.displayName, "timed out"))
                stopped = true
                break
            } catch (cancelled: CancellationException) {
                // Scope teardown rethrows; an explicit user cancel surfaces as a status.
                if (!viewModelScope.isActive) throw cancelled
                setFilesMessage(server.id, batchFailureMessage(verb, completed, item.displayName, "cancelled"))
                stopped = true
                break
            } catch (failed: Throwable) {
                setFilesMessage(
                    server.id,
                    batchFailureMessage(verb, completed, item.displayName, "failed", failed.message),
                )
                stopped = true
                break
            }
        }
        if (!stopped) {
            setFilesMessage(
                server.id,
                if (items.size == 1) {
                    "$verb completed: ${items.single().displayName}"
                } else {
                    "$verb completed for ${items.size} items"
                },
            )
        }
        // A completed (or partially completed) mutation may have changed subtree sizes.
        invalidateFolderSizes(server.id)
        loadFiles(server, filesState(server.id).currentPath)
    }

    /** The honest command preview for a delete confirmation: what each ledger entry will carry. */
    private fun deleteCommandPreview(paths: List<String>): String {
        val shown = paths.take(4).joinToString(", ")
        val more = paths.size - 4
        return "sftp rm $shown" + if (more > 0) " … (+$more more)" else ""
    }

    private fun startFileDownload(
        server: Server,
        entry: RemoteFileEntry,
        destination: PlatformFile,
    ) {
        val streams = transferStreams ?: run {
            setFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        val id = newTransferId()
        val started = currentTimeEpochMs()
        var audit: FileTransferAuditReceipt? = null
        val retry = FileTransferRetryPayload.Download(server.id, entry)
        addActiveTransfer(
            server.id,
            ActiveFileTransfer(id, server.id, FileTransferDirection.DOWNLOAD, entry.fullPath, entry.name, 0L, entry.sizeBytes),
        )
        val job = viewModelScope.launch {
            try {
                val sink = withContext(ioDispatcher) { streams.openSink(destination) }
                val bytes = controller.downloadFile(
                    server,
                    entry.fullPath,
                    sink,
                    onProgress = { progress -> updateTransferProgress(server.id, id, progress) },
                    onAudit = { audit = it },
                )
                retainTransferAttempt(
                    id, server, entry.fullPath, entry.name, FileTransferOutcome.SUCCESS, null, started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Downloaded ${entry.name} ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                retainTransferAttempt(
                    id, server, entry.fullPath, entry.name, FileTransferOutcome.TIMEOUT,
                    timeout.message ?: "Download timed out", started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Download timed out: ${entry.name}")
            } catch (cancelled: CancellationException) {
                retainTransferAttempt(
                    id, server, entry.fullPath, entry.name, FileTransferOutcome.CANCELLED,
                    cancelled.message ?: "Download cancelled", started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Download cancelled: ${entry.name}")
                if (!viewModelScope.isActive) throw cancelled
            } catch (failed: Throwable) {
                retainTransferAttempt(
                    id, server, entry.fullPath, entry.name, FileTransferOutcome.FAILED,
                    failed.message ?: "Download failed", started, audit, retry,
                )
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
        val started = currentTimeEpochMs()
        var audit: FileTransferAuditReceipt? = null
        val retry = FileTransferRetryPayload.Upload(
            server.id, source, parentRemotePath(remotePath), localName, totalBytes,
        )
        addActiveTransfer(
            server.id,
            ActiveFileTransfer(id, server.id, FileTransferDirection.UPLOAD, remotePath, localName, 0L, totalBytes),
        )
        val job = viewModelScope.launch {
            try {
                val transferSource = withContext(ioDispatcher) { streams.openSource(source) }
                val bytes = controller.uploadFile(
                    server,
                    transferSource,
                    remotePath,
                    totalBytes,
                    onProgress = { progress -> updateTransferProgress(server.id, id, progress) },
                    onAudit = { audit = it },
                )
                retainTransferAttempt(
                    id, server, remotePath, localName, FileTransferOutcome.SUCCESS, null, started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Uploaded $localName to $remotePath ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                retainTransferAttempt(
                    id, server, remotePath, localName, FileTransferOutcome.TIMEOUT,
                    timeout.message ?: "Upload timed out", started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload timed out: $localName")
            } catch (cancelled: CancellationException) {
                retainTransferAttempt(
                    id, server, remotePath, localName, FileTransferOutcome.CANCELLED,
                    cancelled.message ?: "Upload cancelled", started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload cancelled: $localName")
                if (!viewModelScope.isActive) throw cancelled
            } catch (failed: Throwable) {
                retainTransferAttempt(
                    id, server, remotePath, localName, FileTransferOutcome.FAILED,
                    failed.message ?: "Upload failed", started, audit, retry,
                )
                removeActiveTransfer(server.id, id)
                setFilesMessage(server.id, "Upload failed: ${failed.message}")
            }
        }
        registerTransferJob(id, server.id, job)
    }

    /**
     * Bulk "Retry failed" re-dispatches every retryable non-download receipt. Each retry
     * re-runs destination preflight and consent; it never blindly overwrites a collision.
     * Downloads deliberately need a fresh SAF destination, so they stay individual actions.
     */
    fun retryFailedTransfers() {
        val failed = _transferReceipts.value.filter { it.isBulkRetryEligible() }
        if (failed.isEmpty()) return
        failed.groupBy { it.serverId }.forEach { (serverId, receipts) ->
            val downloads = receipts.count { it.retry is FileTransferRetryPayload.Download }
            val rechecked = receipts.size - downloads
            receipts.filter { it.retry !is FileTransferRetryPayload.Download }
                .forEach { retryTransfer(it.id) }
            setFilesMessage(
                serverId,
                buildString {
                    append("Retry failed: $rechecked rechecked and re-dispatched")
                    if (downloads > 0) append("; $downloads download(s) need the system saver (retry individually)")
                },
            )
        }
    }

    /** Retry re-runs metadata/collision preflight. Download destinations always come from SAF. */
    fun retryTransfer(receiptId: String, downloadDestination: PlatformFile? = null) {
        val receipt = _transferReceipts.value.firstOrNull { it.id == receiptId } ?: return
        val payload = receipt.retry ?: return
        when (payload) {
            is FileTransferRetryPayload.Download -> {
                val destination = downloadDestination ?: return
                viewModelScope.launch {
                    val server = repository.getServerById(payload.serverId)
                    if (server == null) {
                        retainMissingNodeRetry(receipt, "The source node is no longer available")
                    } else {
                        prepareFileDownload(server, payload.entry, destination)
                    }
                }
            }
            is FileTransferRetryPayload.Upload -> {
                viewModelScope.launch {
                    val server = repository.getServerById(payload.serverId)
                    if (server == null) {
                        retainMissingNodeRetry(receipt, "The destination node is no longer available")
                    } else {
                        prepareFileUpload(server, payload.source, payload.destinationDirectory)
                    }
                }
            }
            is FileTransferRetryPayload.NodeCopy -> {
                viewModelScope.launch {
                    val source = repository.getServerById(payload.sourceServerId)
                    val target = repository.getServerById(payload.targetServerId)
                    if (source == null || target == null) {
                        retainMissingNodeRetry(receipt, "A copy endpoint is no longer available")
                    } else {
                        copyFilesToNode(
                            source,
                            listOf(payload.sourcePath),
                            target,
                            payload.targetDirectory,
                            sourceSizes = mapOf(payload.sourcePath to payload.sizeBytes),
                        )
                    }
                }
            }
        }
    }

    private fun retainMissingNodeRetry(receipt: FileTransferReceipt, error: String) {
        retainTransferReceipt(
            receipt.copy(
                id = newTransferId(),
                outcome = FileTransferOutcome.FAILED,
                error = error,
                durationMs = 0L,
                completedAtEpochMs = currentTimeEpochMs(),
                auditId = null,
            ),
        )
    }

    private fun retainTransferAttempt(
        id: String,
        server: Server,
        remotePath: String,
        localName: String,
        fallbackOutcome: FileTransferOutcome,
        fallbackError: String?,
        startedEpochMs: Long,
        audit: FileTransferAuditReceipt?,
        retry: FileTransferRetryPayload,
    ) {
        retainTransferReceipt(
            FileTransferReceipt(
                id = id,
                direction = if (retry is FileTransferRetryPayload.Download) {
                    FileTransferDirection.DOWNLOAD
                } else {
                    FileTransferDirection.UPLOAD
                },
                serverId = server.id,
                serverName = server.name,
                remotePath = remotePath,
                localFileName = localName,
                outcome = audit?.outcome?.toFileTransferOutcome() ?: fallbackOutcome,
                error = audit?.error ?: fallbackError,
                durationMs = audit?.durationMs ?: (currentTimeEpochMs() - startedEpochMs).coerceAtLeast(0L),
                completedAtEpochMs = currentTimeEpochMs(),
                auditId = audit?.auditId,
                retry = retry,
            ),
        )
    }

    private fun AuditOutcome.toFileTransferOutcome(): FileTransferOutcome = when (this) {
        AuditOutcome.SUCCESS -> FileTransferOutcome.SUCCESS
        AuditOutcome.FAILED -> FileTransferOutcome.FAILED
        AuditOutcome.CANCELLED -> FileTransferOutcome.CANCELLED
        AuditOutcome.TIMEOUT -> FileTransferOutcome.TIMEOUT
        AuditOutcome.BLOCKED -> FileTransferOutcome.BLOCKED
    }

    private fun retainTransferReceipt(receipt: FileTransferReceipt) {
        _transferReceipts.update { existing ->
            (existing + receipt).takeLast(MAX_RETAINED_TRANSFER_RECEIPTS)
        }
    }

    private fun newTransferId(): String = "xfer-${nextTransferSeq++}"

    private fun registerTransferJob(id: String, serverId: String, job: Job) {
        transferJobs[id] = serverId to job
        job.invokeOnCompletion { transferJobs.remove(id) }
    }

    private fun addActiveTransfer(serverId: String, transfer: ActiveFileTransfer) {
        updateFiles(serverId) {
            it.copy(activeTransfers = (it.activeTransfers + transfer).takeLast(MAX_ACTIVE_TRANSFER_ROWS))
        }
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
