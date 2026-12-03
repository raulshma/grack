package com.raulshma.grack.feature.overview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.raulshma.grack.core.designsystem.OperationFeedbackKind
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ComposeStack
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.OsScanStatus
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateLogEntry
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.eligibleContainerUpdateCount
import com.raulshma.grack.core.model.eligibleOsCount
import com.raulshma.grack.core.model.nodeUpdateConfig
import com.raulshma.grack.core.model.resolveBatchTargets
import com.raulshma.grack.core.ssh.UpdateParsers
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.CommandResolver
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.OperationIntent
import com.raulshma.grack.feature.actiongate.ActionGate
import com.raulshma.grack.feature.actiongate.GateEffect
import com.raulshma.grack.feature.actiongate.PendingActionConfirmation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Tabs inside [UpdatesSheet]. */
enum class UpdatesSheetTab(val label: String) {
    PENDING("Pending"),
    NODES("Nodes"),
    BATCH("Batch"),
    LOGS("Logs"),
}

/** Category filter inside the Logs tab. */
enum class UpdatesLogFilterKind(val label: String) {
    ALL("All"),
    SCANS("Scans"),
    OS("OS"),
    CONTAINERS("Containers"),
    BATCH("Batch"),
}

/** Ephemeral, session-local state of the Updates card (persisted reports live on the server rows). */
private data class UpdatesEphemeral(
    val showSheet: Boolean = false,
    /** Node-scoped launch from the inventory; the sheet focuses this node until cleared. */
    val focusedServerId: String? = null,
    val activeTab: UpdatesSheetTab = UpdatesSheetTab.PENDING,
    val statusBanner: String? = null,
    val statusKind: OperationFeedbackKind = OperationFeedbackKind.INFO,
    /** A failed apply has no safe automatic retry here; scanning again would misrepresent it. */
    val statusRetryLabel: String? = "Retry scan",
    val scanning: Boolean = false,
    val busyServerIds: Set<String> = emptySet(),
    val runningBatchIds: Set<String> = emptySet(),
    val rebootRecommended: Map<String, Boolean> = emptyMap(),
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    val logFilterKind: UpdatesLogFilterKind = UpdatesLogFilterKind.ALL,
    val logFilterServerId: String? = null,
    val selectedLogId: String? = null,
)

/** One node's line in the banner a finished scan wave composes; a problem line needs the user's attention. */
internal data class ScanNote(
    val text: String,
    val isProblem: Boolean,
    val kind: OperationFeedbackKind = if (isProblem) OperationFeedbackKind.RETRYABLE_FAILURE else OperationFeedbackKind.SUCCESS,
)

/** A scan's one-line verdict for [server]. Unreliable results (a stale index, an unanswered registry) count as problems. */
internal fun scanNote(server: Server, report: NodeUpdateReport): ScanNote {
    val name = server.name
    val os = report.os
    fun line(
        text: String,
        problem: Boolean = false,
        kind: OperationFeedbackKind = if (problem) OperationFeedbackKind.RETRYABLE_FAILURE else OperationFeedbackKind.SUCCESS,
    ) = ScanNote("$name: $text", isProblem = problem, kind = kind)
    return when (os?.status) {
        OsScanStatus.FAILED -> line("OS scan failed (${os.detail})", problem = true)
        // The detail already names the reason and says the count is a lower bound.
        OsScanStatus.STALE -> line(os.detail, problem = true, kind = OperationFeedbackKind.STALE)
        OsScanStatus.UNSUPPORTED -> line(
            "OS updates unsupported (${os.detail})" + foundText(report).let { if (it.isEmpty()) "" else " · $it" },
            kind = OperationFeedbackKind.UNAVAILABLE,
        )
        OsScanStatus.DISABLED -> {
            val found = foundText(report)
            if (found.isNotEmpty()) {
                line(found + unfinishedContainerText(report)?.let { " — $it" }.orEmpty())
            } else {
                unfinishedContainerText(report)?.let {
                    line("OS updates disabled — $it", problem = true, kind = OperationFeedbackKind.STALE)
                } ?: line("OS updates disabled")
            }
        }
        null -> line("no OS result", problem = true)
        OsScanStatus.OK -> {
            val found = foundText(report)
            if (found.isNotEmpty()) {
                line(found + unfinishedContainerText(report)?.let { " — $it" }.orEmpty())
            } else {
                // "Up to date" only when every container was actually determined.
                unfinishedContainerText(report)?.let {
                    line("no updates found — $it", problem = true, kind = OperationFeedbackKind.STALE)
                } ?: line("up to date")
            }
        }
    }
}

/** "3 OS · 2 container updates": what a scan found; "" when nothing. */
private fun foundText(report: NodeUpdateReport): String {
    val containers = report.containerTally.withUpdates
    return listOfNotNull(
        report.osUpdateCount.takeIf { it > 0 }?.let { "$it OS" },
        containers.takeIf { it > 0 }?.let { "$it container update${if (it == 1) "" else "s"}" },
    ).joinToString(" · ")
}

/** Why a report's container half is not fully known, or null when every container was determined. */
internal fun unfinishedContainerText(report: NodeUpdateReport): String? {
    report.containerScanDetail.takeIf { it.isNotBlank() }?.let { return it }
    val undetermined = report.containerTally.undetermined
    return if (undetermined > 0) "$undetermined container${if (undetermined == 1) "" else "s"} undetermined" else null
}

/** The banner for a finished scan wave: one line per node, problems first so they are never pushed off-screen. */
internal fun composeScanBanner(notes: Collection<ScanNote>): String? =
    notes.takeIf { it.isNotEmpty() }?.let { all ->
        (all.filter { it.isProblem } + all.filterNot { it.isProblem }).joinToString("\n") { it.text }
    }

data class UpdatesUiState(
    val servers: List<Server> = emptyList(),
    val serverHealth: Map<String, ServerHealth> = emptyMap(),
    /** Per-server report: the latest scan when one ran this session, else the persisted one. */
    val reports: Map<String, NodeUpdateReport> = emptyMap(),
    val preferences: UserPreferences = UserPreferences(),
    val updateLogs: List<UpdateLogEntry> = emptyList(),
    val isScanning: Boolean = false,
    val busyServerIds: Set<String> = emptySet(),
    val runningBatchIds: Set<String> = emptySet(),
    val rebootRecommended: Map<String, Boolean> = emptyMap(),
    val showSheet: Boolean = false,
    val focusedServerId: String? = null,
    val activeTab: UpdatesSheetTab = UpdatesSheetTab.PENDING,
    val statusBanner: String? = null,
    val statusKind: OperationFeedbackKind = OperationFeedbackKind.INFO,
    val statusRetryLabel: String? = "Retry scan",
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    val logFilterKind: UpdatesLogFilterKind = UpdatesLogFilterKind.ALL,
    val logFilterServerId: String? = null,
    val selectedLogId: String? = null,
) {
    fun nodeConfig(serverId: String): NodeUpdateConfig = preferences.nodeUpdateConfig(serverId)

    val participatingServers: List<Server>
        get() = servers.filter { nodeConfig(it.id).enabled }

    val excludedServerCount: Int
        get() = servers.size - participatingServers.size

    val batchActions: List<UpdateBatchAction>
        get() = preferences.updateBatchActions

    val totalOsUpdates: Int
        get() = participatingServers.sumOf { srv ->
            reports[srv.id]?.eligibleOsCount(nodeConfig(srv.id)) ?: 0
        }

    val totalContainerUpdates: Int
        get() = participatingServers.sumOf { srv ->
            reports[srv.id]?.eligibleContainerUpdateCount(nodeConfig(srv.id)) ?: 0
        }

    val hasAnyUpdates: Boolean get() = totalOsUpdates > 0 || totalContainerUpdates > 0

    /** Some participating node's counts are not trustworthy: index not refreshed, scan failed, or the registry left containers undetermined. */
    val hasUnreliableCounts: Boolean
        get() {
            val targetIds = if (servers.isEmpty()) reports.keys else participatingServers.map { it.id }
            return targetIds.any { id ->
                val cfg = nodeConfig(id)
                val report = reports[id] ?: return@any false
                val status = report.os?.status
                val osBad = cfg.includeOsUpdates && (status == OsScanStatus.STALE || status == OsScanStatus.FAILED)
                val ctrBad = cfg.includeContainerUpdates && unfinishedContainerText(report) != null
                osBad || ctrBad
            }
        }

    val runningLogCount: Int
        get() = updateLogs.count { it.isRunning }

    val filteredLogs: List<UpdateLogEntry>
        get() = updateLogs.filter { entry ->
            val kindOk = when (logFilterKind) {
                UpdatesLogFilterKind.ALL -> true
                UpdatesLogFilterKind.SCANS -> entry.kind == UpdateLogKind.SCAN
                UpdatesLogFilterKind.OS -> entry.kind == UpdateLogKind.OS_APPLY
                UpdatesLogFilterKind.CONTAINERS ->
                    entry.kind == UpdateLogKind.STACK_UPDATE ||
                        entry.kind == UpdateLogKind.CONTAINER_PULL ||
                        entry.kind == UpdateLogKind.IMAGE_PRUNE
                UpdatesLogFilterKind.BATCH -> entry.kind == UpdateLogKind.BATCH_RUN
            }
            val serverOk = logFilterServerId == null || entry.serverId == logFilterServerId
            kindOk && serverOk
        }

    val selectedLog: UpdateLogEntry?
        get() = selectedLogId?.let { id -> updateLogs.firstOrNull { it.id == id } }
}

/**
 * Drives the Overview tab's Updates card (Phase 3B): scan now, per-node counts from the
 * persisted report, the list sheet, and the gated apply actions (OS updates privileged via
 * [HomelabController.applyOsUpdates], stack update and standalone pull under the same
 * per-server apply mutex).
 */
class UpdatesViewModel private constructor(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val vault: SecureVault,
    private val biometrics: ActionGate.BiometricAdapter,
) : ViewModel() {

    constructor(
        repository: GlassrackRepository,
        controller: HomelabController,
        vault: SecureVault,
        biometricGate: BiometricGate,
    ) : this(repository, controller, vault, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            biometricGate.authenticate(title, subtitle)
    })

    internal constructor(
        repository: GlassrackRepository,
        controller: HomelabController,
        vault: SecureVault,
        canAuthenticate: () -> Boolean,
        authenticate: suspend (String, String) -> Boolean,
    ) : this(repository, controller, vault, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            authenticate(title, subtitle)
    })

    /** Reports scanned during this session; they override the persisted ones. */
    private val scannedReports = MutableStateFlow<Map<String, NodeUpdateReport>>(emptyMap())

    private val _ephemeral = MutableStateFlow(UpdatesEphemeral())

    /** The current scan wave's per-node verdicts, composed into the banner when the last node finishes. */
    private val scanNotes = MutableStateFlow<Map<String, ScanNote>>(emptyMap())

    private val serversState = repository.servers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val preferences = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    /**
     * One gated-action implementation for every update intent: safe mode, confirmation level,
     * cancellable authentication and a single BLOCKED entry per refusal live behind this seam.
     */
    private val gate = ActionGate(
        scope = viewModelScope,
        preferences = { preferences.value },
        biometrics = biometrics,
        onEffect = ::applyGateEffect,
        recordRefusal = { request, reason ->
            controller.recordBlockedAction(
                server = request.server,
                category = request.category,
                actionTitle = request.actionTitle,
                command = request.command,
                reason = reason,
            )
        },
    )

    val uiState: StateFlow<UpdatesUiState> = combine(
        combine(serversState, preferences, controller.runtimeStates) { s, p, r -> Triple(s, p, r) },
        combine(scannedReports, repository.updateLogs, _ephemeral) { sr, logs, eph -> Triple(sr, logs, eph) },
    ) { (servers, prefs, runtimeStates), (scanned, logs, eph) ->
        UpdatesUiState(
            servers = servers.sortedBy { it.sortOrder },
            serverHealth = runtimeStates.mapValues { it.value.health },
            reports = servers.associate { server ->
                server.id to (scanned[server.id] ?: NodeUpdateReport.fromJson(server.updateReportJson) ?: NEVER_SCANNED)
            },
            preferences = prefs,
            updateLogs = logs,
            isScanning = eph.scanning,
            busyServerIds = eph.busyServerIds,
            runningBatchIds = eph.runningBatchIds,
            rebootRecommended = eph.rebootRecommended,
            showSheet = eph.showSheet,
            focusedServerId = eph.focusedServerId,
            activeTab = eph.activeTab,
            statusBanner = eph.statusBanner,
            statusKind = eph.statusKind,
            statusRetryLabel = eph.statusRetryLabel,
            pendingConfirmation = eph.pendingConfirmation,
            isAuthenticating = eph.isAuthenticating,
            logFilterKind = eph.logFilterKind,
            logFilterServerId = eph.logFilterServerId,
            selectedLogId = eph.selectedLogId,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UpdatesUiState())

    fun scanNow() {
        val all = serversState.value
        if (all.isEmpty()) {
            scanServers(emptyList())
            return
        }
        val prefs = preferences.value
        val participating = all.filter { prefs.nodeUpdateConfig(it.id).enabled }
        if (participating.isEmpty()) {
            _ephemeral.update {
                it.copy(
                    scanning = it.busyServerIds.isNotEmpty(),
                    statusBanner = "All nodes are excluded from updates — enable nodes in the Nodes tab",
                    statusKind = OperationFeedbackKind.INFO,
                    statusRetryLabel = null,
                )
            }
            return
        }
        scanServers(participating)
    }

    fun retryScan(server: Server) {
        if (server.id in _ephemeral.value.busyServerIds) return
        scanServers(listOf(server))
    }

    private fun scanServers(servers: List<Server>) {
        val targets = servers.distinctBy { it.id }.filterNot { it.id in _ephemeral.value.busyServerIds }
        if (targets.isEmpty()) {
            val message = if (servers.isEmpty()) "No nodes to scan yet" else "The selected nodes are already being checked"
            _ephemeral.update {
                it.copy(scanning = it.busyServerIds.isNotEmpty(), statusBanner = message, statusKind = OperationFeedbackKind.INFO)
            }
            return
        }
        // Clear only the verdicts of nodes this wave actually re-scans. Nodes still running
        // from an earlier wave keep their reported result instead of vanishing from the banner.
        scanNotes.value = scanNotes.value - targets.mapTo(mutableSetOf()) { it.id }
        _ephemeral.update { it.copy(scanning = true) }
        targets.forEach { server ->
            viewModelScope.launch { scanServer(server, composeWaveBanner = true) }
        }
    }

    /**
     * Scans one node and returns its one-line verdict. The OS half is published the moment it
     * lands — before the slower container registry probes — and a wave's banner ([composeWaveBanner])
     * appears when the last node of it finishes. A scan that follows an apply leaves the banner
     * to the apply.
     */
    private suspend fun scanServer(server: Server, composeWaveBanner: Boolean): ScanNote {
        _ephemeral.update { it.copy(busyServerIds = it.busyServerIds + server.id) }
        var note: ScanNote? = null
        try {
            // Detached: a scan that outlives this screen (the user navigated away) keeps going
            // and still lands in the persisted report and the ledger; awaiting only re-throws
            // this scope's own cancellation.
            val report = controller.launchDetached {
                controller.scanNodeUpdates(server, vault, TriggerSource.UI) { partial ->
                    scannedReports.update { it + (server.id to partial) }
                }
            }.await()
            scannedReports.update { it + (server.id to report) }
            note = scanNote(server, report)
            return checkNotNull(note)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Logger.w(t) { "Update scan failed for ${server.name}" }
            return ScanNote("${server.name}: scan failed — ${t.message}", isProblem = true).also { note = it }
        } finally {
            note?.let { verdict -> scanNotes.update { it + (server.id to verdict) } }
            _ephemeral.update { state ->
                val busy = state.busyServerIds - server.id
                val wave = if (composeWaveBanner && busy.isEmpty()) {
                    waveNotes().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                state.copy(
                    busyServerIds = busy,
                    // The cluster-wide scanning flag clears with the last node's scan, which is
                    // also when a wave's per-node verdicts become the banner.
                    scanning = busy.isNotEmpty(),
                    statusBanner = wave?.let { composeScanBanner(it) } ?: state.statusBanner,
                    statusKind = wave?.let { composeScanKind(it) } ?: state.statusKind,
                )
            }
        }
    }

    private fun waveNotes(): List<ScanNote> {
        val notes = scanNotes.value
        val listed = serversState.value.map { it.id }.toSet()
        return serversState.value.mapNotNull { notes[it.id] } + notes.filterKeys { it !in listed }.values
    }

    internal fun composeScanKind(notes: Collection<ScanNote>): OperationFeedbackKind = when {
        notes.any { it.kind == OperationFeedbackKind.RETRYABLE_FAILURE } -> OperationFeedbackKind.RETRYABLE_FAILURE
        notes.any { it.kind == OperationFeedbackKind.STALE } -> OperationFeedbackKind.STALE
        notes.any { it.kind == OperationFeedbackKind.UNAVAILABLE } -> OperationFeedbackKind.UNAVAILABLE
        notes.isNotEmpty() -> OperationFeedbackKind.SUCCESS
        else -> OperationFeedbackKind.INFO
    }

    /** [headline] followed by the rescan's verdict, when that verdict needs the user's attention. */
    private fun withScanWarning(headline: String, note: ScanNote): String =
        if (note.isProblem) "$headline\n${note.text}" else headline

    fun setShowSheet(show: Boolean, focusServerId: String? = null) {
        _ephemeral.update {
            it.copy(
                showSheet = show,
                focusedServerId = if (show) focusServerId else null,
                activeTab = if (show && focusServerId != null) UpdatesSheetTab.PENDING else it.activeTab,
                selectedLogId = if (show) it.selectedLogId else null,
            )
        }
    }

    fun setActiveTab(tab: UpdatesSheetTab) {
        _ephemeral.update { it.copy(activeTab = tab) }
    }

    fun openLogsForServer(serverId: String?) {
        _ephemeral.update {
            it.copy(
                showSheet = true,
                activeTab = UpdatesSheetTab.LOGS,
                logFilterServerId = serverId,
                logFilterKind = UpdatesLogFilterKind.ALL,
            )
        }
    }

    fun setLogFilterKind(kind: UpdatesLogFilterKind) {
        _ephemeral.update { it.copy(logFilterKind = kind) }
    }

    fun setLogFilterServerId(serverId: String?) {
        _ephemeral.update { it.copy(logFilterServerId = serverId) }
    }

    fun selectLog(logId: String?) {
        _ephemeral.update { it.copy(selectedLogId = logId) }
    }

    fun clearCompletedLogs() {
        viewModelScope.launch {
            runCatching { repository.clearCompletedUpdateLogs() }
                .onFailure { Logger.w(it) { "Clearing update logs failed" } }
        }
    }

    fun setNodeParticipating(serverId: String, participating: Boolean) {
        viewModelScope.launch {
            val current = preferences.value.nodeUpdateConfig(serverId)
            repository.updateNodeUpdateConfig(serverId, current.copy(enabled = participating))
        }
    }

    fun setAllNodesParticipating(participating: Boolean) {
        viewModelScope.launch {
            val servers = serversState.value
            val prefs = preferences.value
            servers.forEach { server ->
                val current = prefs.nodeUpdateConfig(server.id)
                if (current.enabled != participating) {
                    repository.updateNodeUpdateConfig(server.id, current.copy(enabled = participating))
                }
            }
        }
    }

    fun saveNodeUpdateConfig(
        server: Server,
        config: NodeUpdateConfig,
        updatePolicy: UpdatePolicy,
        autoOs: Boolean,
        autoContainers: Boolean,
    ) {
        viewModelScope.launch {
            repository.updateNodeUpdateConfig(server.id, config)
            val effectiveAutoOs = autoOs && config.includeOsUpdates
            val effectiveAutoContainers = autoContainers && config.includeContainerUpdates
            if (server.updatePolicy != updatePolicy ||
                server.updateOs != effectiveAutoOs ||
                server.updateContainers != effectiveAutoContainers
            ) {
                repository.upsertServer(
                    server.copy(
                        updatePolicy = updatePolicy,
                        updateOs = effectiveAutoOs,
                        updateContainers = effectiveAutoContainers,
                    ),
                )
            }
        }
    }

    fun saveBatchAction(action: UpdateBatchAction) {
        viewModelScope.launch {
            repository.upsertUpdateBatchAction(action)
        }
    }

    fun deleteBatchAction(actionId: String) {
        viewModelScope.launch {
            repository.deleteUpdateBatchAction(actionId)
        }
    }

    fun toggleBatchActionEnabled(action: UpdateBatchAction, enabled: Boolean) {
        viewModelScope.launch {
            repository.upsertUpdateBatchAction(action.copy(enabled = enabled))
        }
    }

    fun requestRunBatchAction(action: UpdateBatchAction) {
        if (action.id in _ephemeral.value.runningBatchIds) return
        val targets = resolveBatchTargets(serversState.value, preferences.value.nodeUpdateConfigs, action)
        if (targets.isEmpty()) {
            _ephemeral.update {
                it.copy(
                    statusBanner = "${action.name}: no participating target nodes match this batch",
                    statusKind = OperationFeedbackKind.INFO,
                    statusRetryLabel = null,
                )
            }
            return
        }
        val targetNames = targets.joinToString(", ") { it.name }
        val steps = action.stepLabels().joinToString(" → ")
        if (!action.hasMutatingSteps) {
            executeBatchAction(action)
            return
        }
        gate.submit(
            PendingActionConfirmation(
                server = targets.first(),
                category = AuditCategory.SYSTEM,
                actionTitle = "Run batch: ${action.name}",
                command = "batch(${action.id}): $steps on [$targetNames]",
                dialogTitle = "Run '${action.name}'?",
                dialogDescription = "Runs [$steps] across ${targets.size} participating node(s) ($targetNames), " +
                    "respecting each node's update settings and exclusions.",
                execute = { executeBatchAction(action) },
            ),
            destructive = true,
        )
    }

    private fun executeBatchAction(action: UpdateBatchAction) {
        viewModelScope.launch {
            _ephemeral.update { it.copy(runningBatchIds = it.runningBatchIds + action.id) }
            try {
                val summary = controller.launchDetached {
                    controller.runUpdateBatchAction(action, vault, TriggerSource.UI)
                }.await()
                val kind = when {
                    summary.blockedCount > 0 && summary.succeededCount == 0 -> OperationFeedbackKind.BLOCKED
                    summary.hasFailures -> OperationFeedbackKind.RETRYABLE_FAILURE
                    else -> OperationFeedbackKind.SUCCESS
                }
                _ephemeral.update {
                    it.copy(
                        statusBanner = summary.toHeadline(),
                        statusKind = kind,
                        statusRetryLabel = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Logger.w(t) { "Batch run failed for ${action.name}" }
                _ephemeral.update {
                    it.copy(
                        statusBanner = "Batch '${action.name}' failed: ${t.message}",
                        statusKind = OperationFeedbackKind.RETRYABLE_FAILURE,
                        statusRetryLabel = null,
                    )
                }
            } finally {
                _ephemeral.update { it.copy(runningBatchIds = it.runningBatchIds - action.id) }
            }
        }
    }

    fun clearUpdatesFocus() {
        _ephemeral.update { it.copy(focusedServerId = null) }
    }

    fun clearStatusBanner() {
        _ephemeral.update { it.copy(statusBanner = null, statusKind = OperationFeedbackKind.INFO) }
    }

    // ------------------------------------------------------------------
    // Gated applies
    // ------------------------------------------------------------------
    //
    // Every refusal reaches the ledger as BLOCKED. ActionGate owns the decision, the
    // cancellable biometric job and the refusal bookkeeping; these are thin adapters.

    private fun osApplyCommand(server: Server): String {
        val config = preferences.value.nodeUpdateConfig(server.id)
        if (config.excludedOsPackages.isEmpty()) {
            return CommandResolver.resolve(server, OperationIntent.ApplyOsUpdates).command
        }
        val pending = uiState.value.reports[server.id]?.os?.packages.orEmpty()
        return CommandResolver.resolve(
            server,
            OperationIntent.ApplyFilteredOsUpdates(config.excludedOsPackages, pending),
        ).command
    }

    private fun stackUpdateCommand(server: Server, stack: ComposeStack): String =
        CommandResolver.resolve(
            server,
            OperationIntent.Compose(stack.projectName, stack.workingDir, stack.configFiles, "update"),
        ).command

    private fun pullCommand(server: Server, container: ContainerInfo): String =
        CommandResolver.resolve(server, OperationIntent.PullImage(container)).command

    fun requestOsApply(server: Server) {
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.SYSTEM,
                actionTitle = "Apply OS updates",
                command = osApplyCommand(server),
                dialogTitle = "Apply OS updates on ${server.name}?",
                dialogDescription = "Runs the node's package manager upgrade over privileged SSH " +
                    "(up to 30 minutes, streamed). Services may restart; GRack never reboots " +
                    "from this action.",
                execute = { executeOsApply(server) },
            ),
            destructive = true,
        )
    }

    fun requestStackUpdate(server: Server, stack: ComposeStack) {
        // `update` recreates services (pull && up -d); it is gated like the destructive gate.
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Compose update: ${stack.projectName}",
                command = stackUpdateCommand(server, stack),
                dialogTitle = "Update stack ${stack.projectName}?",
                dialogDescription = "Pulls new images and recreates the services of stack " +
                    "'${stack.projectName}' on ${server.name}.",
                execute = { executeStackUpdate(server, stack) },
            ),
            destructive = true,
        )
    }

    fun requestPull(server: Server, container: ContainerInfo) {
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Container pull: ${container.name}",
                command = pullCommand(server, container),
                dialogTitle = "Pull ${container.name}?",
                dialogDescription = "Pulls the newest image for '${container.name}' and recreates the " +
                    "container on ${server.name}.",
                execute = { executePull(server, container) },
            ),
            destructive = true,
        )
    }

    fun confirmPendingConfirmation() = gate.confirm()

    fun dismissPendingConfirmation() = gate.dismiss()

    /** Called when the Updates card leaves composition; a staged apply never stays silently pending. */
    fun cancelPendingActions() = gate.cancel()

    private fun applyGateEffect(effect: GateEffect) {
        when (effect) {
            is GateEffect.Stage -> _ephemeral.update {
                it.copy(pendingConfirmation = effect.request)
            }
            is GateEffect.Execute -> {
                _ephemeral.update { it.copy(pendingConfirmation = null) }
                viewModelScope.launch { effect.request.execute() }
            }
            is GateEffect.Blocked -> _ephemeral.update {
                it.copy(
                    pendingConfirmation = null,
                    statusBanner = "Blocked: ${effect.reason}",
                    statusKind = OperationFeedbackKind.BLOCKED,
                )
            }
            is GateEffect.BusyRefusal -> _ephemeral.update {
                // The first intent stays staged; this banner only reports the dropped one.
                it.copy(
                    statusBanner = "Blocked: ${effect.request.actionTitle}. ${effect.reason}.",
                    statusKind = OperationFeedbackKind.BLOCKED,
                )
            }
            is GateEffect.Cancelled -> _ephemeral.update {
                it.copy(
                    pendingConfirmation = null,
                    statusBanner = "Cancelled: ${effect.reason}",
                    statusKind = OperationFeedbackKind.INFO,
                )
            }
            is GateEffect.Authenticating -> _ephemeral.update {
                it.copy(isAuthenticating = effect.active)
            }
        }
    }

    private fun executeOsApply(server: Server) {
        viewModelScope.launch {
            _ephemeral.update { it.copy(busyServerIds = it.busyServerIds + server.id) }
            try {
                val config = preferences.value.nodeUpdateConfig(server.id)
                val pending = uiState.value.reports[server.id]?.os?.packages.orEmpty()
                // Detached: an upgrade interrupted at the half-way mark is worse than one that
                // finishes unseen — the apply keeps running in the controller's scope even if
                // the user leaves this screen.
                val opResult = controller.launchDetached {
                    controller.applyOsUpdatesOperation(
                        server = server,
                        vault = vault,
                        triggerSource = TriggerSource.UI,
                        excludedPackages = config.excludedOsPackages,
                        pendingPackages = pending,
                    )
                }.await()
                val result = com.raulshma.grack.core.ssh.OsApplyResult(
                    opResult.receipt.exec,
                    opResult.rebootRecommended,
                    opResult.family,
                )
                val succeeded = result.exec.exitCode == 0
                val banner = if (succeeded) {
                    buildString {
                        append("OS updates on ${server.name}: completed")
                        if (result.rebootRecommended) append(" · reboot recommended")
                    }
                } else {
                    // What the node printed, in plain words — never a bare "exit 1".
                    "OS updates on ${server.name} failed: " +
                        UpdateParsers.explainPrivilegedFailure(result.exec, server.username)
                }
                // Refresh the report so counts drop and the card reflects reality; the banner
                // keeps the apply's verdict and only gains the rescan's problems.
                val note = if (succeeded) scanServer(server, composeWaveBanner = false) else null
                _ephemeral.update { state ->
                    state.copy(
                        rebootRecommended = state.rebootRecommended + (server.id to result.rebootRecommended),
                        statusBanner = note?.let { withScanWarning(banner, it) } ?: banner,
                        statusKind = if (succeeded) {
                            note?.takeIf { it.isProblem }?.kind ?: OperationFeedbackKind.SUCCESS
                        } else {
                            OperationFeedbackKind.RETRYABLE_FAILURE
                        },
                        statusRetryLabel = if (succeeded) "Retry scan" else null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Logger.w(t) { "OS apply failed for ${server.name}" }
                _ephemeral.update {
                    it.copy(
                        statusBanner = "OS apply failed on ${server.name}: ${t.message}",
                        statusKind = OperationFeedbackKind.RETRYABLE_FAILURE,
                        statusRetryLabel = null,
                    )
                }
            } finally {
                _ephemeral.update { state ->
                    state.copy(busyServerIds = state.busyServerIds - server.id)
                }
            }
        }
    }

    private fun executeStackUpdate(server: Server, stack: ComposeStack) {
        viewModelScope.launch {
            _ephemeral.update { it.copy(busyServerIds = it.busyServerIds + server.id) }
            try {
                // Detached (see [executeOsApply]): `pull && up -d` half-done is worse than done unseen.
                val res = controller.launchDetached {
                    controller.applyStackUpdate(
                        server = server,
                        projectName = stack.projectName,
                        workingDir = stack.workingDir,
                        configFiles = stack.configFiles,
                    )
                }.await()
                val succeeded = res.exitCode == 0
                val banner = if (succeeded) {
                    "Stack ${stack.projectName} update on ${server.name}: completed"
                } else {
                    "Stack ${stack.projectName} update on ${server.name} failed: " +
                        UpdateParsers.explainPrivilegedFailure(res, server.username)
                }
                val note = scanServer(server, composeWaveBanner = false)
                _ephemeral.update { state ->
                    state.copy(
                        statusBanner = withScanWarning(banner, note),
                        statusKind = if (succeeded) {
                            note.takeIf { it.isProblem }?.kind ?: OperationFeedbackKind.SUCCESS
                        } else {
                            OperationFeedbackKind.RETRYABLE_FAILURE
                        },
                        statusRetryLabel = if (succeeded) "Retry scan" else null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Logger.w(t) { "Stack update failed for ${server.name}" }
                _ephemeral.update {
                    it.copy(
                        statusBanner = "Stack update failed on ${server.name}: ${t.message}",
                        statusKind = OperationFeedbackKind.RETRYABLE_FAILURE,
                        statusRetryLabel = null,
                    )
                }
            } finally {
                _ephemeral.update { state ->
                    state.copy(busyServerIds = state.busyServerIds - server.id)
                }
            }
        }
    }

    private fun executePull(server: Server, container: ContainerInfo) {
        viewModelScope.launch {
            _ephemeral.update { it.copy(busyServerIds = it.busyServerIds + server.id) }
            try {
                // Detached (see [executeOsApply]).
                val res = controller.launchDetached { controller.applyContainerPull(server, container) }.await()
                val succeeded = res.exitCode == 0
                val banner = if (succeeded) {
                    "Pull ${container.name} on ${server.name}: completed"
                } else {
                    "Pull ${container.name} on ${server.name} failed: " +
                        UpdateParsers.explainPrivilegedFailure(res, server.username)
                }
                val note = scanServer(server, composeWaveBanner = false)
                _ephemeral.update { state ->
                    state.copy(
                        statusBanner = withScanWarning(banner, note),
                        statusKind = if (succeeded) {
                            note.takeIf { it.isProblem }?.kind ?: OperationFeedbackKind.SUCCESS
                        } else {
                            OperationFeedbackKind.RETRYABLE_FAILURE
                        },
                        statusRetryLabel = if (succeeded) "Retry scan" else null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Logger.w(t) { "Container pull failed for ${server.name}" }
                _ephemeral.update {
                    it.copy(
                        statusBanner = "Container pull failed on ${server.name}: ${t.message}",
                        statusKind = OperationFeedbackKind.RETRYABLE_FAILURE,
                        statusRetryLabel = null,
                    )
                }
            } finally {
                _ephemeral.update { state ->
                    state.copy(busyServerIds = state.busyServerIds - server.id)
                }
            }
        }
    }

    override fun onCleared() {
        gate.dispose()
        super.onCleared()
    }

    companion object {
        /** Placeholder for nodes never scanned, so the card can render "not scanned yet". */
        private val NEVER_SCANNED = NodeUpdateReport(scannedAtEpochMs = 0L)
    }
}
