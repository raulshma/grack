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
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.sudoSecretVaultId
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.ContainerStateCache
import com.raulshma.grack.core.ssh.HomelabController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    /** Nodes with a one-shot poll in flight (the inventory pull-to-refresh gesture). */
    val pollingServerIds: Set<String> = emptySet(),
    /** Inventory sort selection (Phase E); applied in [servers] by [sortServersForInventory]. */
    val sortOption: ServersSortOption = ServersSortOption.CUSTOM,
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

/** Network telemetry, tunnel runtime state and the node-scoped status channel. */
data class NetworkState(
    val serverId: String,
    val interfaces: List<NetworkInterfaceInfo> = emptyList(),
    val ports: List<NetworkPortInfo> = emptyList(),
    val networkLoad: ContentLoadState = ContentLoadState(),
    val statusMessage: String? = null,
    /** Live-only tunnel progress/errors, keyed by durable tunnel definition id. */
    val tunnelStates: Map<String, TunnelRuntimeState> = emptyMap(),
    internal val networkRequestId: Long = 0L,
)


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
    /** Last-known container rows; resolves the widget-pending action's target (Phase 8). */
    private val containerStateCache: ContainerStateCache? = null,
) : ViewModel() {

    private val _search = MutableStateFlow("")
    private val _selectedTag = MutableStateFlow("All")
    private val _challenge = MutableStateFlow<HostKeyChallenge?>(null)
    private val _testMsg = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _testing = MutableStateFlow<Set<String>>(emptySet())
    private val _polling = MutableStateFlow<Set<String>>(emptySet())

    /** Servers whose host-key challenge the user explicitly blocked ("Block" button). */
    private val _dismissedHostKeyServerIds = MutableStateFlow<Set<String>>(emptySet())

    /** Node ids with a stored dedicated sudo password (drives the sheet's clear affordance). */
    private val _sudoSecretServerIds = MutableStateFlow<Set<String>>(emptySet())

    /** Destructive widget tap staged for in-app confirmation (Phase 8); null when none. */
    private val _pendingWidgetAction = MutableStateFlow<WidgetPendingContainerAction?>(null)

    /** Inventory sort selection (Phase E); pure presentation applied in [uiState]. */
    private val _sortOption = MutableStateFlow(ServersSortOption.CUSTOM)

    private val _netFiles = MutableStateFlow<Map<String, NetworkState>>(emptyMap())
    val networkFilesStates: StateFlow<Map<String, NetworkState>> = _netFiles.asStateFlow()

    fun networkFilesState(serverId: String): NetworkState =
        _netFiles.value[serverId] ?: NetworkState(serverId = serverId)

    private val networkRequestIds = mutableMapOf<String, Long>()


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
        _polling,
        _sortOption,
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
        @Suppress("UNCHECKED_CAST")
        val pollingIds = arr[13] as Set<String>
        val sortOption = arr[14] as ServersSortOption

        // The base order is the stored drag order; the sort policy re-orders the snapshot for
        // every non-Custom option (Custom is a pass-through of that base order).
        val all = sortServersForInventory(runtimeMap.values.sortedBy { it.server.sortOrder }, sortOption)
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
            pollingServerIds = pollingIds,
            sudoSecretServerIds = sudoSecretIds,
            pendingWidgetContainerAction = pendingWidgetAction,
            sortOption = sortOption,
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

    /** Inventory sort (Phase E); selection only — the policy owns the ordering rules. */
    fun setSortOption(option: ServersSortOption) { _sortOption.value = option }

    /** Selected lookback window for the node detail History chart (Phase D). */
    private val _metricHistoryRange = MutableStateFlow(MetricHistoryRange.LAST_HOUR)
    val metricHistoryRange: StateFlow<MetricHistoryRange> = _metricHistoryRange.asStateFlow()

    fun setMetricHistoryRange(range: MetricHistoryRange) {
        _metricHistoryRange.value = range
    }

    /**
     * Why continuous polling is currently suspended (app backgrounded, metered network, …);
     * non-empty means no new samples are being recorded, which the History section surfaces
     * as a note instead of a silently stalling chart.
     */
    val pollingPausedReasons: StateFlow<Set<String>> = controller.pollingGate.pausedReasons

    /**
     * Live metric history for one Node over the selected [MetricHistoryRange]: in-range
     * samples ascending by timestamp, re-emitted on every recorded sample so the chart's
     * right edge moves with live polls. The window start re-anchors to "now" whenever the
     * range pill changes or the flow is (re)collected — e.g. on re-entering the detail
     * screen. Samples are downsampled to [MetricHistoryMaxChartPoints] chart points, and
     * [MetricHistoryState.series] is null while fewer than two samples exist (the UI shows
     * the build-up empty state rather than a degenerate chart).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun metricHistory(serverId: String): Flow<MetricHistoryState> =
        _metricHistoryRange.flatMapLatest { range ->
            repository.metricsHistoryByServer(serverId, currentTimeEpochMs() - range.durationMs)
                .map { samples ->
                    val charted = downsampleEvenly(samples, MetricHistoryMaxChartPoints)
                    MetricHistoryState(
                        samples = charted,
                        series = buildMetricHistorySeries(charted),
                    )
                }
        }

    private fun setServerMessage(serverId: String, message: String?) {
        _testMsg.update { current ->
            if (message == null) current - serverId else current + (serverId to message)
        }
    }

    private fun updateNetworkFiles(serverId: String, transform: (NetworkState) -> NetworkState) {
        _netFiles.update { current ->
            val state = current[serverId] ?: NetworkState(serverId = serverId)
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
        // Same guard as the cluster pull-to-refresh: a poll already in flight for this node
        // must not be doubled up by a second tap or a concurrent poll-all.
        if (server.id in _polling.value) return
        _polling.update { it + server.id }
        viewModelScope.launch {
            try {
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
            } finally {
                _polling.update { it - server.id }
            }
        }
    }

    /** Refreshes every node in the inventory — the pull-to-refresh path on the inventory pane. */
    fun pollAllServers() {
        if (_polling.value.isNotEmpty()) return
        val servers = uiState.value.servers.map { it.server }
        if (servers.isEmpty()) return
        servers.forEach { pollServer(it) }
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
