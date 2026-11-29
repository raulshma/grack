package com.raulshma.grack.feature.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.NetworkInterfaceInfo
import com.raulshma.grack.core.model.NetworkPortInfo
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.PortForwardTunnel
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.sudoSecretVaultId
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.ContainerStateCache
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.TextFileGuard
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

data class ServersUiState(
    val servers: List<ServerRuntimeState> = emptyList(),
    val sshKeys: List<SshKeyRecord> = emptyList(),
    val tunnels: List<PortForwardTunnel> = emptyList(),
    val activeTunnelIds: Set<String> = emptySet(),
    val preferences: UserPreferences = UserPreferences(),
    val searchQuery: String = "",
    val selectedTag: String = "All",
    val hostKeyChallenge: HostKeyChallenge? = null,
    val dismissedHostKeyChallenge: HostKeyChallenge? = null,
    /** Feedback is addressed to its node, so a failed action cannot surface under another node. */
    val serverStatusMessages: Map<String, String> = emptyMap(),
    val testingServerIds: Set<String> = emptySet(),
    /** Node ids that have a dedicated sudo password stored at `srv_sudo_<serverId>`. */
    val sudoSecretServerIds: Set<String> = emptySet(),
    /** A destructive widget tap awaiting in-app confirmation on the node detail (Phase 8). */
    val pendingWidgetContainerAction: WidgetPendingContainerAction? = null,
)

/**
 * Credential edits collected by [AddEditServerSheet]. Passwords are persisted through the
 * vault only on Save (mirroring the Phase 1B login-credential semantics) and are never
 * embedded in a [Server] — the model carries references and modes only.
 */
data class ServerSecretEdits(
    val loginPassword: String? = null,
    val clearLoginPassword: Boolean = false,
    val sudoPassword: String? = null,
    val clearSudoPassword: Boolean = false,
)

/**
 * A destructive container tap on a home-screen widget, staged for in-app confirmation
 * (Phase 8): the widget deep-links into the node detail with this marker and the app
 * surfaces the confirmation dialog there. Execution (or the BLOCKED audit when dismissed)
 * happens on the in-app side — the widget tap itself stays audit-silent.
 */
data class WidgetPendingContainerAction(
    val serverId: String,
    val containerName: String,
    val action: ContainerAction,
)

data class ContentLoadState(
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val error: String? = null,
)

data class NetworkAndFilesState(
    val serverId: String,
    val interfaces: List<NetworkInterfaceInfo> = emptyList(),
    val ports: List<NetworkPortInfo> = emptyList(),
    val networkLoad: ContentLoadState = ContentLoadState(),
    val filesLoad: ContentLoadState = ContentLoadState(),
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
    /** Live-only tunnel progress/errors, keyed by durable tunnel definition id. */
    val tunnelStates: Map<String, TunnelRuntimeState> = emptyMap(),
    internal val networkRequestId: Long = 0L,
    internal val filesRequestId: Long = 0L,
    internal val openFileRequestId: Long = 0L,
)

enum class FileTransferDirection { DOWNLOAD, UPLOAD }

/** One running streamed binary transfer, rendered as a progress row with a Cancel pill. */
data class ActiveFileTransfer(
    val id: String,
    val serverId: String,
    val direction: FileTransferDirection,
    val remotePath: String,
    val localFileName: String,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = -1L,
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

/** Uploads land in the directory currently browsed in the Remote File Explorer. */
fun remotePathForUpload(currentPath: String, fileName: String): String {
    val dir = currentPath.trimEnd('/')
    return if (dir.isEmpty()) "/$fileName" else "$dir/$fileName"
}

/** Prefill for the Add-Tunnel dialog; empty fields leave the dialog's blanks untouched. */
data class TunnelDraft(
    val label: String = "",
    val localPort: String = "",
    val remoteHost: String = "",
    val remotePort: String = "",
)

/**
 * "Forward this" (Phase 8): seeds a tunnel draft from a listening-port row. A concrete
 * listen address becomes the tunnel's remote host; wildcard listeners (0.0.0.0, ::, *,
 * blank) target the loopback interface — the address the service actually serves on the
 * node itself. Local and remote port default to the listening port (the common case of
 * exposing a node service on the same port on this device).
 */
fun tunnelDraftForPort(port: NetworkPortInfo): TunnelDraft {
    val address = port.localAddress.trim()
    val host = when (address.lowercase()) {
        "", "0.0.0.0", "::", "[::]", "*" -> "127.0.0.1"
        else -> address
    }
    return TunnelDraft(
        label = port.processName.ifBlank { "Port ${port.port}" },
        localPort = port.port.toString(),
        remoteHost = host,
        remotePort = port.port.toString(),
    )
}

class ServersViewModel(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val vault: SecureVault,
    private val biometricGate: BiometricGate,
    /** ContentResolver-backed streams; `null` where file transfers are unsupported (iOS). */
    private val transferStreams: TransferStreams? = null,
    /** Injected so tests can run transfers entirely on the test scheduler. */
    private val ioDispatcher: CoroutineContext = transferIoDispatcher,
    /** Last-known container rows; resolves the widget-pending action's target (Phase 8). */
    private val containerStateCache: ContainerStateCache? = null,
) : ViewModel() {

    private val _search = MutableStateFlow("")
    private val _selectedTag = MutableStateFlow("All")
    private val _challenge = MutableStateFlow<HostKeyChallenge?>(null)
    private val _testMsg = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _testing = MutableStateFlow<Set<String>>(emptySet())

    /** Servers whose host-key challenge the user explicitly blocked ("Block" button). */
    private val _dismissedHostKeyServerIds = MutableStateFlow<Set<String>>(emptySet())

    /** Node ids with a stored dedicated sudo password (drives the sheet's clear affordance). */
    private val _sudoSecretServerIds = MutableStateFlow<Set<String>>(emptySet())

    /** Destructive widget tap staged for in-app confirmation (Phase 8); null when none. */
    private val _pendingWidgetAction = MutableStateFlow<WidgetPendingContainerAction?>(null)

    private val _netFiles = MutableStateFlow<Map<String, NetworkAndFilesState>>(emptyMap())
    val networkFilesStates: StateFlow<Map<String, NetworkAndFilesState>> = _netFiles.asStateFlow()

    fun networkFilesState(serverId: String): NetworkAndFilesState =
        _netFiles.value[serverId] ?: NetworkAndFilesState(serverId = serverId)

    private val networkRequestIds = mutableMapOf<String, Long>()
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

    val uiState: StateFlow<ServersUiState> = combine(
        controller.runtimeStates,
        repository.sshKeys,
        repository.tunnels,
        controller.activeTunnels,
        repository.preferences,
        _search,
        _selectedTag,
        _challenge,
        _testMsg,
        _testing,
        _dismissedHostKeyServerIds,
        _sudoSecretServerIds,
        _pendingWidgetAction,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val runtimeMap = arr[0] as Map<String, ServerRuntimeState>
        @Suppress("UNCHECKED_CAST")
        val keys = arr[1] as List<SshKeyRecord>
        @Suppress("UNCHECKED_CAST")
        val tunnels = arr[2] as List<PortForwardTunnel>
        @Suppress("UNCHECKED_CAST")
        val activeTunnels = arr[3] as Set<String>
        val prefs = arr[4] as UserPreferences
        val search = arr[5] as String
        val tag = arr[6] as String
        val challenge = arr[7] as HostKeyChallenge?
        @Suppress("UNCHECKED_CAST")
        val testMessages = arr[8] as Map<String, String>
        @Suppress("UNCHECKED_CAST")
        val testingIds = arr[9] as Set<String>
        val dismissedIds = arr[10] as Set<String>
        val sudoSecretIds = arr[11] as Set<String>
        val pendingWidgetAction = arr[12] as WidgetPendingContainerAction?

        val all = runtimeMap.values.sortedBy { it.server.sortOrder }
        val visibleChallenge = (challenge ?: all.firstNotNullOfOrNull { it.pendingHostKeyChallenge })
            ?.takeIf { it.serverId !in dismissedIds }
        val dismissedChallenge = all.firstNotNullOfOrNull { rt ->
            rt.pendingHostKeyChallenge?.takeIf { it.serverId in dismissedIds }
        }
        ServersUiState(
            servers = all,
            sshKeys = keys,
            tunnels = tunnels,
            activeTunnelIds = activeTunnels,
            preferences = prefs,
            searchQuery = search,
            selectedTag = tag,
            hostKeyChallenge = visibleChallenge,
            dismissedHostKeyChallenge = dismissedChallenge,
            serverStatusMessages = testMessages,
            testingServerIds = testingIds,
            sudoSecretServerIds = sudoSecretIds,
            pendingWidgetContainerAction = pendingWidgetAction,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServersUiState())

    init {
        // Refresh which nodes hold a dedicated sudo password whenever the inventory changes
        // (save, import, delete) so the edit sheet's set/change/clear UI stays truthful.
        viewModelScope.launch {
            repository.servers.collect { servers ->
                val ids = servers.map { it.id }.toSet()
                val stored = ids.filter { id ->
                    runCatching { vault.containsSecret(sudoSecretVaultId(id)) }.getOrDefault(false)
                }.toSet()
                _sudoSecretServerIds.value = stored
            }
        }
    }

    fun setSearch(q: String) { _search.value = q }
    fun setSelectedTag(t: String) { _selectedTag.value = t }

    private fun setServerMessage(serverId: String, message: String?) {
        _testMsg.update { current ->
            if (message == null) current - serverId else current + (serverId to message)
        }
    }

    private fun updateNetworkFiles(serverId: String, transform: (NetworkAndFilesState) -> NetworkAndFilesState) {
        _netFiles.update { current ->
            val state = current[serverId] ?: NetworkAndFilesState(serverId = serverId)
            current + (serverId to transform(state))
        }
    }

    fun setNetworkFilesMessage(serverId: String, message: String?) {
        updateNetworkFiles(serverId) { it.copy(statusMessage = message) }
    }

    fun saveServer(
        draft: Server,
        secrets: ServerSecretEdits = ServerSecretEdits(),
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        viewModelScope.launch {
            try {
                var updated = draft
                // Capabilities describe the login user (root or not, passwordless sudo, docker
                // access). When the SSH user changes, the stored snapshot is about someone else —
                // a node switched from root to a normal user would keep running privileged actions
                // bare, one switched the other way would keep wrapping them in sudo — so drop it;
                // the poll at the end re-probes as the new user.
                val stored = repository.getServerById(draft.id)
                if (stored != null && stored.username != draft.username) {
                    updated = updated.copy(capabilities = OsCapabilities())
                }
                val vaultId = draft.credentialVaultId ?: "srv_pw_${draft.id}"
                if (draft.authType == AuthType.PASSWORD && secrets.clearLoginPassword) {
                    vault.deleteSecret(vaultId)
                    updated = updated.copy(credentialVaultId = null)
                } else if (draft.authType == AuthType.PASSWORD && !secrets.loginPassword.isNullOrEmpty()) {
                    // Set (new node) or change (rotate): the Save action is what persists it.
                    vault.putSecret(vaultId, secrets.loginPassword)
                    updated = updated.copy(credentialVaultId = vaultId)
                }
                // Dedicated sudo password lives at srv_sudo_<id>; there is no column — the
                // secret's existence is the state. Clearing (or leaving the mode) removes it
                // so no stale credential outlives its selection.
                val sudoVaultId = sudoSecretVaultId(draft.id)
                when {
                    draft.sudoAuth == SudoAuth.SEPARATE_PASSWORD && secrets.clearSudoPassword ->
                        vault.deleteSecret(sudoVaultId)
                    draft.sudoAuth == SudoAuth.SEPARATE_PASSWORD && !secrets.sudoPassword.isNullOrEmpty() ->
                        vault.putSecret(sudoVaultId, secrets.sudoPassword)
                    draft.sudoAuth != SudoAuth.SEPARATE_PASSWORD ->
                        vault.deleteSecret(sudoVaultId)
                }
                repository.upsertServer(updated)
                // The node was edited: a previously blocked host-key challenge is relevant again.
                _dismissedHostKeyServerIds.update { it - draft.id }
                setServerMessage(draft.id, "Saved ${draft.name.ifBlank { draft.primaryHost }}")
                // Persistence is complete; the editor may close now. Probing is follow-up work,
                // not a reason to keep plaintext drafts alive or report a failed save.
                onResult(Result.success(Unit))
                controller.pollServerOnce(updated)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                onResult(Result.failure(failed))
            }
        }
    }

    fun deleteServer(serverId: String) {
        viewModelScope.launch {
            // Close any live forwards for this node before its tunnels are removed.
            val server = repository.getServerById(serverId)
            val state = uiState.value
            state.tunnels
                .filter { it.serverId == serverId && it.id in state.activeTunnelIds }
                .forEach { tun ->
                    if (server != null) {
                        runCatching {
                            controller.toggleTunnel(tun.id, server, tun.localPort, tun.remoteHost, tun.remotePort)
                        }.onFailure { err ->
                            Logger.w(err) { "Failed to close tunnel ${tun.label} while deleting server" }
                        }
                    }
                }
            repository.deleteServer(serverId)
        }
    }

    fun testConnection(server: Server, passwordPlain: String?, trustFirst: Boolean = false) {
        viewModelScope.launch {
            _testing.update { it + server.id }
            setServerMessage(server.id, "Handshaking with ${server.primaryHost}:${server.port}...")
            try {
                // The typed password is used for this handshake only; it is persisted when the
                // node is saved, never by testing.
                val result = controller.testServerConnection(server, trustFirst, transientPassword = passwordPlain)
                result.fold(
                    onSuccess = { challenge ->
                        if (challenge != null) {
                            _challenge.value = challenge
                            setServerMessage(server.id, "Host key fingerprint check required")
                        } else {
                            setServerMessage(server.id, "Connection verified cleanly!")
                        }
                    },
                    onFailure = { err ->
                        setServerMessage(server.id, "Failed: ${err.message}")
                    },
                )
            } finally {
                _testing.update { it - server.id }
            }
        }
    }

    fun acceptChallenge(challenge: HostKeyChallenge) {
        viewModelScope.launch {
            controller.acceptHostKeyChallenge(challenge)
            _challenge.value = null
            _dismissedHostKeyServerIds.update { it - challenge.serverId }
            setServerMessage(challenge.serverId, "Trusted fingerprint ${challenge.fingerprintSha256}")
        }
    }

    /** "Block" on the challenge dialog: silence it (banner instead) until the node is edited. */
    fun dismissChallenge(challenge: HostKeyChallenge?) {
        _challenge.value = null
        if (challenge != null) {
            _dismissedHostKeyServerIds.update { it + challenge.serverId }
        }
    }

    /** Re-opens the challenge dialog for a challenge that was previously blocked. */
    fun reviewHostKey(challenge: HostKeyChallenge) {
        _dismissedHostKeyServerIds.update { it - challenge.serverId }
        _challenge.value = challenge
    }

    fun wakeServer(server: Server) {
        viewModelScope.launch {
            val res = controller.sendWakeOnLan(server)
            setServerMessage(
                server.id,
                res.fold(
                    onSuccess = { "Magic packet sent for ${server.macAddress}" },
                    onFailure = { "WoL error: ${it.message}" },
                ),
            )
        }
    }

    fun pollServer(server: Server) {
        viewModelScope.launch {
            controller.pollServerOnce(server)
            // Surface the outcome on the detail screen (status banner), not just inside
            // the edit sheet — pollServerOnce records failures on the runtime state.
            val state = controller.runtimeStates.value[server.id]
            setServerMessage(
                server.id,
                if (state?.lastError != null) {
                    "Poll failed for ${server.name}: ${state.lastError}"
                } else {
                    "Poll finished — ${server.name} is ${state?.health?.name ?: "UNKNOWN"}"
                },
            )
        }
    }

    fun rebootOrShutdown(server: Server, reboot: Boolean) {
        viewModelScope.launch {
            val prefs = uiState.value.preferences
            val command = if (reboot) "reboot" else "shutdown -h now"
            if (prefs.safeReadOnlyMode) {
                controller.recordBlockedAction(
                    server,
                    AuditCategory.POWER,
                    if (reboot) "Blocked System Reboot" else "Blocked System Shutdown",
                    command,
                    "Blocked: Safe Read-Only Mode is active",
                )
                setServerMessage(server.id, "Blocked: Safe Read-Only Mode active")
                return@launch
            }
            val biometricConfirmation = prefs.destructiveConfirmation == ConfirmationLevel.BIOMETRIC
            val biometricAppLock = prefs.biometricAppLock
            if (biometricConfirmation || biometricAppLock) {
                // An enabled-but-unavailable biometric gate must never fall through to the
                // destructive command. This covers both the app-lock requirement and the
                // per-action BIOMETRIC confirmation setting.
                val available = runCatching { biometricGate.canAuthenticate() }.getOrDefault(false)
                if (!available) {
                    val reason = "Biometric confirmation is required but unavailable on this device"
                    controller.recordBlockedAction(
                        server,
                        AuditCategory.POWER,
                        if (reboot) "Blocked System Reboot" else "Blocked System Shutdown",
                        command,
                        reason,
                    )
                    setServerMessage(server.id, "Blocked: $reason")
                    return@launch
                }
            }
            // The prompt is part of the confirmation gate: only when the user actually chose
            // BIOMETRIC, not on every power action regardless of the setting.
            if (biometricConfirmation) {
                val ok = biometricGate.authenticate(
                    title = if (reboot) "Reboot ${server.name}" else "Shutdown ${server.name}",
                    subtitle = "Hardware confirmation required for power control",
                )
                if (!ok) {
                    controller.recordBlockedAction(
                        server,
                        AuditCategory.POWER,
                        "Power action cancelled",
                        command,
                        "Biometric check cancelled",
                    )
                    setServerMessage(server.id, "Blocked: Biometric confirmation cancelled")
                    return@launch
                }
            }
            val res = controller.rebootOrShutdown(server, reboot, vault)
            setServerMessage(server.id, "Power command sent (exit ${res.exitCode})")
        }
    }

    /** Convenience for an explicit refresh of both independent panes. */
    fun loadNetworkAndFiles(server: Server, path: String = networkFilesState(server.id).currentPath) {
        loadNetwork(server)
        loadFiles(server, path)
    }

    fun loadNetwork(server: Server) {
        val requestId = (networkRequestIds[server.id] ?: 0L) + 1L
        networkRequestIds[server.id] = requestId
        updateNetworkFiles(server.id) {
            it.copy(
                networkLoad = it.networkLoad.copy(isLoading = true, error = null),
                networkRequestId = requestId,
            )
        }
        viewModelScope.launch {
            try {
                val (ifaces, ports) = controller.fetchNetworkDetails(server)
                updateNetworkFiles(server.id) { current ->
                    if (current.networkRequestId != requestId) current else current.copy(
                        interfaces = ifaces,
                        ports = ports,
                        networkLoad = ContentLoadState(hasLoaded = true),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateNetworkFiles(server.id) { current ->
                    if (current.networkRequestId != requestId) current else current.copy(
                        networkLoad = ContentLoadState(
                            hasLoaded = current.networkLoad.hasLoaded,
                            error = failed.message ?: "Network details could not be loaded",
                        ),
                    )
                }
            }
        }
    }

    fun loadFiles(server: Server, path: String = networkFilesState(server.id).currentPath) {
        val normalized = normalizeRemotePath(path)
        if (normalized == null) {
            updateNetworkFiles(server.id) {
                it.copy(filesLoad = it.filesLoad.copy(error = "Enter an absolute remote path beginning with /"))
            }
            return
        }
        val requestId = (filesRequestIds[server.id] ?: 0L) + 1L
        filesRequestIds[server.id] = requestId
        val changingDirectory = networkFilesState(server.id).currentPath != normalized
        updateNetworkFiles(server.id) { current ->
            current.copy(
                currentPath = normalized,
                // Never render the previous directory's rows under a newly entered path.
                files = if (changingDirectory) emptyList() else current.files,
                filesLoad = ContentLoadState(
                    isLoading = true,
                    hasLoaded = !changingDirectory && current.filesLoad.hasLoaded,
                ),
                filesRequestId = requestId,
            )
        }
        viewModelScope.launch {
            try {
                val files = controller.listFiles(server, normalized)
                updateNetworkFiles(server.id) { current ->
                    if (current.filesRequestId != requestId || current.currentPath != normalized) current else current.copy(
                        files = files,
                        filesLoad = ContentLoadState(hasLoaded = true),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Throwable) {
                updateNetworkFiles(server.id) { current ->
                    if (current.filesRequestId != requestId || current.currentPath != normalized) current else current.copy(
                        filesLoad = ContentLoadState(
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
        updateNetworkFiles(server.id) {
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
                updateNetworkFiles(server.id) { current ->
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
                updateNetworkFiles(server.id) { current ->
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
        updateNetworkFiles(serverId) {
            if (it.openedFilePath == null) it else it.copy(openedFileDraft = text)
        }
    }

    fun saveRemoteFile(server: Server) {
        val snapshot = networkFilesState(server.id)
        val path = snapshot.openedFilePath ?: return
        val draft = snapshot.openedFileDraft
        // Fail fast on binary-looking or oversized drafts before any SSH round-trip; the
        // transport enforces the same guard so the editor can never corrupt a file.
        runCatching { TextFileGuard.validateText(draft, path) }
            .onFailure { err ->
                updateNetworkFiles(server.id) {
                    it.copy(openedFileError = err.message, statusMessage = err.message)
                }
                return
            }
        updateNetworkFiles(server.id) { it.copy(isSavingFile = true, openedFileError = null) }
        viewModelScope.launch {
            try {
                // Vault supplied so a permission-denied SFTP write escalates to the
                // privileged save (temp upload + cp -p backup + install) when possible.
                controller.saveFileWithBackup(server, path, draft, vault)
                updateNetworkFiles(server.id) { current ->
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
                updateNetworkFiles(server.id) { current ->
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
        updateNetworkFiles(serverId) {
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
     * Phase 6 binary transfers. Files above [LARGE_TRANSFER_CONFIRM_BYTES] park in
     * [NetworkAndFilesState.pendingTransferConfirmation] until the user confirms; smaller
     * files start immediately. Progress rows land in [NetworkAndFilesState.activeTransfers]
     * with a per-row cancel affordance; cancelling the job disconnects the SFTP channel in
     * the transport, and the controller records a CANCELLED audit entry on the way out.
     */

    /** Streams [entry] into the FileKit-saver destination [destination]. */
    fun prepareFileDownload(server: Server, entry: RemoteFileEntry, destination: PlatformFile) {
        if (requiresTransferConfirmation(entry.sizeBytes)) {
            pendingDownloads[server.id] = PendingDownloadPick(server, destination)
            updateNetworkFiles(server.id) {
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
            setNetworkFilesMessage(server.id, "File transfers are not supported on this platform")
            return
        }
        // Capture the directory before asynchronous FileKit metadata lookup. A later node or
        // directory selection must not redirect this upload.
        val remotePath = remotePathForUpload(networkFilesState(server.id).currentPath, "")
        viewModelScope.launch {
            try {
                val name = withContext(ioDispatcher) { streams.displayName(source) }
                val size = withContext(ioDispatcher) { streams.sizeOf(source) }
                val destinationPath = remotePathForUpload(remotePath, name)
                if (requiresTransferConfirmation(size)) {
                    pendingUploads[server.id] = PendingUploadPick(server, source)
                    updateNetworkFiles(server.id) {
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
                setNetworkFilesMessage(server.id, "Upload failed: ${failed.message}")
            }
        }
    }

    /** "Confirm" on this node's large-transfer dialog: starts its stashed transfer. */
    fun confirmPendingTransfer(serverId: String) {
        val pending = networkFilesState(serverId).pendingTransferConfirmation ?: return
        if (pending.serverId != serverId) return
        updateNetworkFiles(serverId) { it.copy(pendingTransferConfirmation = null) }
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
        }
    }

    /** "Cancel" on the large-transfer dialog: drops this node's stashed pick. */
    fun dismissPendingTransfer(serverId: String) {
        pendingDownloads.remove(serverId)
        pendingUploads.remove(serverId)
        updateNetworkFiles(serverId) { it.copy(pendingTransferConfirmation = null) }
    }

    /** Cancels only a running transfer owned by this node. */
    fun cancelFileTransfer(serverId: String, transferId: String) {
        val (owner, job) = transferJobs[transferId] ?: return
        if (owner == serverId) {
            transferJobs.remove(transferId)
            job.cancel()
        }
    }

    private fun startFileDownload(
        server: Server,
        remotePath: String,
        destination: PlatformFile,
        localName: String,
        totalBytes: Long,
    ) {
        val streams = transferStreams ?: run {
            setNetworkFilesMessage(server.id, "File transfers are not supported on this platform")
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
                setNetworkFilesMessage(server.id, "Downloaded $localName ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Download timed out: $localName")
            } catch (cancelled: CancellationException) {
                // Scope teardown rethrows; an explicit per-row cancel surfaces as a status.
                if (!viewModelScope.isActive) throw cancelled
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Download cancelled: $localName")
            } catch (failed: Throwable) {
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Download failed: ${failed.message}")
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
            setNetworkFilesMessage(server.id, "File transfers are not supported on this platform")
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
                setNetworkFilesMessage(server.id, "Uploaded $localName to $remotePath ($bytes bytes)")
            } catch (timeout: TimeoutCancellationException) {
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Upload timed out: $localName")
            } catch (cancelled: CancellationException) {
                if (!viewModelScope.isActive) throw cancelled
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Upload cancelled: $localName")
            } catch (failed: Throwable) {
                removeActiveTransfer(server.id, id)
                setNetworkFilesMessage(server.id, "Upload failed: ${failed.message}")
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
        updateNetworkFiles(serverId) { it.copy(activeTransfers = it.activeTransfers + transfer) }
    }

    private fun removeActiveTransfer(serverId: String, id: String) {
        updateNetworkFiles(serverId) { state ->
            state.copy(activeTransfers = state.activeTransfers.filterNot { it.id == id })
        }
    }

    private fun updateTransferProgress(serverId: String, id: String, progress: FileTransferProgress) {
        updateNetworkFiles(serverId) { state ->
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

    /** Deletes a saved tunnel, closing its live forward first. */
    fun deleteTunnel(tunnel: PortForwardTunnel, server: Server) {
        viewModelScope.launch {
            if (tunnel.id in controller.activeTunnels.value) {
                val closed = runCatching {
                    controller.toggleTunnel(tunnel.id, server, tunnel.localPort, tunnel.remoteHost, tunnel.remotePort)
                }
                closed.onFailure { err ->
                    updateNetworkFiles(server.id) { state ->
                        state.copy(
                            statusMessage = "Tunnel error: ${err.message}",
                            tunnelStates = state.tunnelStates + (tunnel.id to TunnelRuntimeState(
                                lastError = tunnelFailureExplanation(err, tunnel),
                            )),
                        )
                    }
                    return@launch
                }
            }
            repository.deleteTunnel(tunnel.id)
            updateNetworkFiles(server.id) { state ->
                state.copy(
                    statusMessage = "Deleted tunnel ${tunnel.label}",
                    tunnelStates = state.tunnelStates - tunnel.id,
                )
            }
        }
    }

    fun createTunnel(serverId: String, label: String, localPort: Int, remoteHost: String, remotePort: Int) {
        if (localPort !in 1..65535 || remotePort !in 1..65535 || remoteHost.isBlank()) {
            setNetworkFilesMessage(serverId, "Tunnel needs a remote host and ports from 1 to 65535")
            return
        }
        viewModelScope.launch {
            repository.upsertTunnel(
                PortForwardTunnel(
                    id = "tun-${Random.nextInt(10000, 99999)}",
                    serverId = serverId,
                    label = label.ifBlank { "Port $remotePort" },
                    localPort = localPort,
                    remoteHost = remoteHost.trim(),
                    remotePort = remotePort,
                ),
            )
            setNetworkFilesMessage(serverId, "Saved tunnel definition. Start it explicitly when needed.")
        }
    }

    fun toggleTunnel(tunnel: PortForwardTunnel, server: Server) {
        val isOpen = controller.activeTunnels.value.contains(tunnel.id)
        updateNetworkFiles(server.id) { state ->
            state.copy(
                tunnelStates = state.tunnelStates + (tunnel.id to TunnelRuntimeState(
                    operation = if (isOpen) TunnelOperation.CLOSING else TunnelOperation.OPENING,
                    lastError = state.tunnelStates[tunnel.id]?.lastError,
                    boundLocalPort = state.tunnelStates[tunnel.id]?.boundLocalPort,
                )),
            )
        }
        viewModelScope.launch {
            val res = controller.toggleTunnel(tunnel.id, server, tunnel.localPort, tunnel.remoteHost, tunnel.remotePort)
            res.fold(
                onSuccess = { opened ->
                    updateNetworkFiles(server.id) { state ->
                        state.copy(
                            statusMessage = if (opened) {
                                "Tunnel ${tunnel.label} is active at localhost:${tunnel.localPort}"
                            } else {
                                "Tunnel ${tunnel.label} stopped"
                            },
                            tunnelStates = state.tunnelStates + (tunnel.id to TunnelRuntimeState(
                                boundLocalPort = tunnel.localPort.takeIf { opened },
                            )),
                        )
                    }
                },
                onFailure = { err ->
                    val explanation = tunnelFailureExplanation(err, tunnel)
                    updateNetworkFiles(server.id) { state ->
                        state.copy(
                            statusMessage = explanation,
                            tunnelStates = state.tunnelStates + (tunnel.id to TunnelRuntimeState(
                                lastError = explanation,
                                boundLocalPort = tunnel.localPort.takeIf { isOpen },
                            )),
                        )
                    }
                },
            )
        }
    }

    fun clearMessage(serverId: String) {
        setServerMessage(serverId, null)
        setNetworkFilesMessage(serverId, null)
    }

    /**
     * Phase 8: a destructive container tap on a home-screen widget deep-links into the
     * node detail with the action staged in [ServersUiState.pendingWidgetContainerAction];
     * the dialog there completes the UX deferred from 1B. No audit happens on staging —
     * the in-app confirm/dismiss audits the outcome.
     */
    fun stagePendingWidgetAction(serverId: String, containerName: String, actionName: String) {
        val action = runCatching { ContainerAction.valueOf(actionName) }.getOrNull() ?: return
        _pendingWidgetAction.value = WidgetPendingContainerAction(serverId, containerName, action)
    }

    /** "Confirm" on the staged widget action: executes it and lets the audit record the outcome. */
    fun confirmPendingWidgetAction(server: Server) {
        val pending = _pendingWidgetAction.value ?: return
        if (pending.serverId != server.id) return
        _pendingWidgetAction.value = null
        viewModelScope.launch {
            if (uiState.value.preferences.safeReadOnlyMode) {
                controller.recordBlockedAction(
                    server = server,
                    category = AuditCategory.CONTAINER,
                    actionTitle = "Blocked ${pending.action.label} on ${pending.containerName} (widget)",
                    command = "${pending.action.name.lowercase()} ${pending.containerName}",
                    reason = "Blocked: Safe Read-Only Mode is active",
                    triggerSource = TriggerSource.WIDGET,
                )
                setServerMessage(server.id, "Blocked: Safe Read-Only Mode is active")
                return@launch
            }
            // The widget rendered its rows from the last-known cache, so the target is
            // resolved from the same source (with the recorded runtime) before executing.
            val container = containerStateCache?.containersFor(server.id)
                ?.firstOrNull { it.name == pending.containerName }
            if (container == null) {
                setServerMessage(server.id, "${pending.containerName} is no longer in the cached state; reopen the widget")
                return@launch
            }
            val res = controller.performContainerAction(server, container, pending.action, TriggerSource.WIDGET)
            setServerMessage(server.id, "${container.name}: ${pending.action.label} (exit ${res.exitCode})")
        }
    }

    /** "Dismiss" on the staged widget action: nothing executes; the tap is audited BLOCKED. */
    fun dismissPendingWidgetAction(server: Server) {
        val pending = _pendingWidgetAction.value ?: return
        if (pending.serverId != server.id) return
        _pendingWidgetAction.value = null
        viewModelScope.launch {
            controller.recordBlockedAction(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Blocked ${pending.action.label} on ${pending.containerName} (widget)",
                command = "${pending.action.name.lowercase()} ${pending.containerName}",
                reason = "Dismissed the in-app confirmation",
                triggerSource = TriggerSource.WIDGET,
            )
        }
    }

    /** Drops a staged widget action whose node no longer exists (never surfaces, never audits). */
    fun clearStalePendingWidgetAction(stagedServerIds: Set<String>) {
        val pending = _pendingWidgetAction.value ?: return
        if (pending.serverId !in stagedServerIds) {
            _pendingWidgetAction.value = null
        }
    }
}
