package com.raulshma.grack.feature.overview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.ActiveJob
import com.raulshma.grack.core.model.AppAlert
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerRuntime
import com.raulshma.grack.core.model.CustomProbeDefinition
import com.raulshma.grack.core.model.DashboardProfile
import com.raulshma.grack.core.model.DashboardTile
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MetricKind
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.TileType
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.requiresConfirmation
import com.raulshma.grack.core.ssh.CommandResolver
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState
import com.raulshma.grack.core.ssh.OperationIntent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.random.Random

/** Last-good container data is deliberately separate from a failed/empty fetch. */
/**
 * Pinned snapshots are keyed by server + container. Testing the server id with a prefix
 * would also match "srv-1" inside "srv-11"; splitting on the colon names exactly one owner.
 */
internal fun pinnedContainerKey(serverId: String, containerName: String): String = "$serverId:$containerName"

internal fun isPinnedKeyForServer(key: String, serverId: String): Boolean =
    ':' in key && key.substringBefore(':') == serverId

data class PinnedContainerSnapshot(
    val container: ContainerInfo? = null,
    val refreshedAtEpochMs: Long? = null,
    val isStale: Boolean = false,
    val error: String? = null,
)

enum class PollStage(val label: String) {
    WAITING("Waiting"),
    CONNECTING("Polling telemetry"),
    REFRESHING_CONTAINERS("Refreshing containers"),
    SUCCEEDED("Updated"),
    PARTIAL("Partial"),
    FAILED("Failed"),
}

data class NodePollProgress(
    val serverId: String,
    val serverName: String,
    val stage: PollStage = PollStage.WAITING,
    val error: String? = null,
)

data class ClusterPollProgress(
    val total: Int = 0,
    val completed: Int = 0,
    val nodes: Map<String, NodePollProgress> = emptyMap(),
) {
    val isRunning: Boolean get() = total > 0 && completed < total
    val succeededCount: Int get() = nodes.values.count { it.stage == PollStage.SUCCEEDED }
    val partialCount: Int get() = nodes.values.count { it.stage == PollStage.PARTIAL }
    val failedCount: Int get() = nodes.values.count { it.stage == PollStage.FAILED }
}

enum class TelemetryFreshness { UNKNOWN, FRESH, STALE }

data class DashboardDeletion(
    val dashboard: DashboardProfile,
    val tiles: List<DashboardTile>,
    val ownedProbes: Map<String, CustomProbeDefinition>,
    val isProfileDeletion: Boolean = false,
)

data class PendingTileContainerAction(
    val server: Server,
    val containerName: String,
    val action: ContainerAction,
    val retryJobId: String? = null,
)

data class OverviewUiState(
    val dashboards: List<DashboardProfile> = emptyList(),
    val selectedDashboardId: String = "dash-main",
    val tiles: List<DashboardTile> = emptyList(),
    val servers: Map<String, ServerRuntimeState> = emptyMap(),
    /** Shared, controller-derived freshness; never recomputed from composition time. */
    val nodeFreshness: Map<String, NodeFreshnessState> = emptyMap(),
    val activeJobs: List<ActiveJob> = emptyList(),
    val auditEntries: List<AuditEntry> = emptyList(),
    val alerts: List<AppAlert> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val isEditMode: Boolean = false,
    val showTilePicker: Boolean = false,
    val showNewDashboardDialog: Boolean = false,
    val showActiveJobsSheet: Boolean = false,
    val pinnedContainerStates: Map<String, PinnedContainerSnapshot> = emptyMap(),
    val pollProgress: ClusterPollProgress = ClusterPollProgress(),
    val refreshingPinnedServerIds: Set<String> = emptySet(),
    val pendingDeletion: DashboardDeletion? = null,
    val retryingJobIds: Set<String> = emptySet(),
    val statusBanner: String? = null,
    val pendingTileContainerAction: PendingTileContainerAction? = null,
)

/**
 * Stage-1 snapshot (Phase 8 combine split): dashboard content — the dashboard list, the
 * effectively selected dashboard and its sorted tiles. Re-runs only when dashboard data
 * or the selection changes.
 */
data class OverviewDashboardContent(
    val dashboards: List<DashboardProfile> = emptyList(),
    val selectedDashboardId: String = "dash-main",
    val tiles: List<DashboardTile> = emptyList(),
)

/**
 * Stage-2 snapshot: the live environment — runtime states, jobs, the audit ledger, alerts and
 * preferences. Re-runs only when one of those changes, not on every editor toggle.
 */
data class OverviewEnvironment(
    val servers: Map<String, ServerRuntimeState> = emptyMap(),
    val nodeFreshness: Map<String, NodeFreshnessState> = emptyMap(),
    val activeJobs: List<ActiveJob> = emptyList(),
    val auditEntries: List<AuditEntry> = emptyList(),
    val alerts: List<AppAlert> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
)

/** Stage-3 snapshot: the four view-local boolean flags (edit mode and sheet visibility). */
data class OverviewEditorFlags(
    val isEditMode: Boolean = false,
    val showTilePicker: Boolean = false,
    val showNewDashboardDialog: Boolean = false,
    val showActiveJobsSheet: Boolean = false,
)

/** Stage-4 snapshot: transient refresh, recovery and interaction state. */
data class OverviewEditorTransient(
    val pinnedContainerStates: Map<String, PinnedContainerSnapshot> = emptyMap(),
    val pollProgress: ClusterPollProgress = ClusterPollProgress(),
    val refreshingPinnedServerIds: Set<String> = emptySet(),
    val pendingDeletion: DashboardDeletion? = null,
    val retryingJobIds: Set<String> = emptySet(),
    val statusBanner: String? = null,
    val pendingTileContainerAction: PendingTileContainerAction? = null,
)

private data class OverviewRecoveryTransient(
    val refreshingPinnedServerIds: Set<String> = emptySet(),
    val pendingDeletion: DashboardDeletion? = null,
    val retryingJobIds: Set<String> = emptySet(),
)

/**
 * Stage-1 reduction: resolves the effective dashboard id (requested if it exists, else the
 * first dashboard, else "dash-main") and its position-sorted tiles.
 */
fun resolveDashboardContent(
    dashboards: List<DashboardProfile>,
    allTiles: List<DashboardTile>,
    requestedDashboardId: String,
): OverviewDashboardContent {
    val effectiveDashId = if (dashboards.any { it.id == requestedDashboardId }) {
        requestedDashboardId
    } else {
        dashboards.firstOrNull()?.id ?: "dash-main"
    }
    return OverviewDashboardContent(
        dashboards = dashboards,
        selectedDashboardId = effectiveDashId,
        tiles = allTiles
            .filter { it.dashboardId == effectiveDashId }
            // Two tiles sharing a position must not swap when the repository emits a new
            // list; the immutable tile id is the deterministic tiebreak.
            .sortedWith(compareBy<DashboardTile> { it.positionIndex }.thenBy { it.id }),
    )
}

/**
 * Final assembly: joins the four staged snapshots into [OverviewUiState] — a pure
 * field-for-field mapping, equivalent to the single 14-flow combine it replaced.
 */
fun assembleOverviewUiState(
    content: OverviewDashboardContent,
    environment: OverviewEnvironment,
    flags: OverviewEditorFlags,
    transient: OverviewEditorTransient,
): OverviewUiState = OverviewUiState(
    dashboards = content.dashboards,
    selectedDashboardId = content.selectedDashboardId,
    tiles = content.tiles,
    servers = environment.servers,
    nodeFreshness = environment.nodeFreshness,
    activeJobs = environment.activeJobs,
    auditEntries = environment.auditEntries,
    alerts = environment.alerts,
    preferences = environment.preferences,
    isEditMode = flags.isEditMode,
    showTilePicker = flags.showTilePicker,
    showNewDashboardDialog = flags.showNewDashboardDialog,
    showActiveJobsSheet = flags.showActiveJobsSheet,
    pinnedContainerStates = transient.pinnedContainerStates,
    pollProgress = transient.pollProgress,
    refreshingPinnedServerIds = transient.refreshingPinnedServerIds,
    pendingDeletion = transient.pendingDeletion,
    retryingJobIds = transient.retryingJobIds,
    statusBanner = transient.statusBanner,
    pendingTileContainerAction = transient.pendingTileContainerAction,
)

/** Shared by the builder and the ViewModel so a stale UI cannot bypass required fields. */
/** Dashboard and tile titles are stored trimmed, so display and validation see one value. */
internal fun normalizeDashboardTitle(raw: String): String = raw.trim()

internal fun tileValidationError(
    tileType: TileType,
    serverId: String?,
    availableServerIds: Set<String>,
    containerName: String?,
    customCommand: String?,
): String? = when {
    tileType != TileType.CLUSTER_AGGREGATE && serverId !in availableServerIds ->
        "Choose an available target server"
    tileType == TileType.PINNED_CONTAINER && containerName.isNullOrBlank() ->
        "Enter the container name"
    tileType == TileType.CUSTOM_COMMAND && customCommand.isNullOrBlank() ->
        "Enter the shell command"
    else -> null
}

internal fun customProbeIdForTile(tileId: String): String = "custom_$tileId"

/**
 * Auto-probes have no ownership column in the existing model. Exact id + command matching is
 * therefore required; a probe the user renamed/re-wrote is preserved rather than guessed at.
 */
internal fun removeOwnedCustomProbe(server: Server, tile: DashboardTile): Server? {
    if (tile.tileType != TileType.CUSTOM_COMMAND || tile.customCommand.isNullOrBlank()) return null
    val probeId = customProbeIdForTile(tile.id)
    val owned = server.customProbes.firstOrNull {
        it.id == probeId && it.command == tile.customCommand
    } ?: return null
    return server.copy(customProbes = server.customProbes.filterNot { it.id == probeId })
}

internal fun telemetryFreshness(runtime: ServerRuntimeState?): TelemetryFreshness = when {
    runtime?.latestMetric == null -> TelemetryFreshness.UNKNOWN
    runtime.health == ServerHealth.OFFLINE || runtime.lastError != null -> TelemetryFreshness.STALE
    else -> TelemetryFreshness.FRESH
}

internal fun telemetryStatusLabel(runtime: ServerRuntimeState?, nowEpochMs: Long): String = when (
    telemetryFreshness(runtime)
) {
    TelemetryFreshness.UNKNOWN -> "Unknown"
    TelemetryFreshness.STALE -> "Stale · ${Formatters.formatWidgetAge(runtime?.latestMetric?.timestampEpochMs, nowEpochMs)}"
    TelemetryFreshness.FRESH -> Formatters.formatWidgetAge(runtime?.latestMetric?.timestampEpochMs, nowEpochMs)
}

/** A throughput tile shows both directions; upload must not be hidden behind the download arrow. */
internal fun formatNetworkThroughput(metric: MetricSnapshot): String =
    "↓ ${Formatters.formatBitrate(metric.netRxBps)} · ↑ ${Formatters.formatBitrate(metric.netTxBps)}"

/** Load is a three-window average; raw floats expose long machine-dependent decimals. */
internal fun formatLoadAverage(metric: MetricSnapshot): String {
    fun window(value: Float): String {
        if (!value.isFinite()) return "—"
        val rounded = (value * 100f).roundToInt() / 100f
        return rounded.toString()
    }
    return "1m ${window(metric.load1m)} · 5m ${window(metric.load5m)} · 15m ${window(metric.load15m)}"
}

/** Formats a supported metric without converting absent telemetry or unsupported probes to zero. */
internal fun formatMetricValue(
    kind: MetricKind,
    metric: MetricSnapshot?,
    server: Server?,
    preferences: UserPreferences,
): String {
    if (metric == null) return "Unknown"
    return when (kind) {
        MetricKind.CPU_PCT -> Formatters.formatPercent(metric.cpuPct)
        MetricKind.RAM_PCT -> if (metric.memTotalBytes > 0L) {
            Formatters.formatPercent(metric.memPct)
        } else {
            "Unknown"
        }
        MetricKind.DISK_PCT -> metric.disks.firstOrNull()?.let { disk ->
            // Disk percent is an integer from the probe; route it through the same formatter
            // as CPU/RAM so every percentage tile rounds and renders identically.
            Formatters.formatPercent(disk.usedPercent.toFloat())
        } ?: "Unknown"
        MetricKind.TEMP_C -> metric.tempC?.let {
            Formatters.formatTemperature(it, preferences.temperatureUnit)
        } ?: "Unknown"
        MetricKind.UPTIME -> if (metric.uptimeSec > 0L) Formatters.formatUptime(metric.uptimeSec) else "Unknown"
        MetricKind.LOAD_AVG -> formatLoadAverage(metric)
        MetricKind.CONTAINER_COUNT -> if (server?.capabilities?.hasDocker == true || server?.capabilities?.hasPodman == true) {
            "${metric.runningContainers}/${metric.totalContainers}"
        } else {
            "Unknown"
        }
        MetricKind.NET_THROUGHPUT -> formatNetworkThroughput(metric)
    }
}

/** An empty rack is not "telemetry unknown": there is nothing to report on yet. */
internal fun clusterHeroHeadline(
    serverCount: Int,
    unknownCount: Int,
    attentionCount: Int,
    alertCount: Int,
): String = when {
    serverCount == 0 -> "No nodes yet"
    unknownCount == serverCount -> "Telemetry Unknown"
    unknownCount > 0 -> "$unknownCount ${if (unknownCount == 1) "Node" else "Nodes"} Reporting Unknown"
    attentionCount == 0 && alertCount == 0 -> "Cluster Healthy"
    attentionCount > 0 -> "$attentionCount ${if (attentionCount == 1) "Node Needs" else "Nodes Need"} Attention"
    else -> "$alertCount Active ${if (alertCount == 1) "Alert" else "Alerts"}"
}

internal fun pinnedContainerStatus(snapshot: PinnedContainerSnapshot?, nowEpochMs: Long): String = when {
    snapshot == null -> "Unknown"
    snapshot.container == null -> snapshot.error?.takeIf(String::isNotBlank) ?: "Unknown"
    snapshot.isStale -> "Stale · ${Formatters.formatWidgetAge(snapshot.refreshedAtEpochMs, nowEpochMs)}"
    else -> snapshot.container.statusText.ifBlank { snapshot.container.state.name.lowercase().replace('_', ' ') }
}

/**
 * Counts one freshness truth per node. A node with no freshness entry yet is UNKNOWN, never
 * silently treated as live; the summary is presentation-only and never changes stored state.
 */
data class ClusterFreshnessSummary(
    val staleCount: Int,
    val cachedCount: Int,
    val pausedCount: Int,
    val offlineCount: Int,
    val unknownCount: Int,
    /** Added last with a default so older positional constructors keep compiling. */
    val liveCount: Int = 0,
) {
    val needsAttentionCount: Int get() = staleCount + offlineCount

    /** Compact, honest wording for the hero subtitle; an empty rack says so explicitly. */
    fun summaryText(nodeCount: Int): String {
        if (nodeCount == 0) return "No nodes to report on"
        val parts = buildList {
            if (liveCount > 0) add("$liveCount live")
            if (staleCount > 0) add("$staleCount stale")
            if (cachedCount > 0) add("$cachedCount cached")
            if (pausedCount > 0) add("$pausedCount paused")
            if (offlineCount > 0) add("$offlineCount offline")
            if (unknownCount > 0) add("$unknownCount unknown")
        }
        return parts.joinToString(" · ").ifEmpty { "All nodes current" }
    }
}

fun summarizeClusterFreshness(
    servers: Map<String, ServerRuntimeState>,
    freshness: Map<String, NodeFreshnessState>,
): ClusterFreshnessSummary {
    var stale = 0
    var live = 0
    var cached = 0
    var paused = 0
    var offline = 0
    var unknown = 0
    servers.keys.forEach { id ->
        when (freshness[id]?.status ?: NodeFreshness.UNKNOWN) {
            NodeFreshness.LIVE -> live++
            NodeFreshness.CACHED -> cached++
            NodeFreshness.STALE -> stale++
            NodeFreshness.PAUSED -> paused++
            NodeFreshness.OFFLINE -> offline++
            NodeFreshness.UNKNOWN -> unknown++
        }
    }
    return ClusterFreshnessSummary(
        staleCount = stale,
        liveCount = live,
        cachedCount = cached,
        pausedCount = paused,
        offlineCount = offline,
        unknownCount = unknown,
    )
}

internal fun pollResultSummary(progress: ClusterPollProgress): String = when {
    progress.total == 0 -> "No nodes to poll"
    progress.isRunning -> buildString {
        append("${progress.completed}/${progress.total} nodes refreshed")
        // A wave already failing must not read as plain progress until it finishes.
        if (progress.failedCount > 0) append(" · ${progress.failedCount} failed so far")
        if (progress.partialCount > 0) append(" · ${progress.partialCount} partial so far")
    }
    progress.failedCount == progress.total -> "All ${progress.total} nodes failed to refresh"
    progress.failedCount > 0 || progress.partialCount > 0 ->
        "${progress.succeededCount}/${progress.total} nodes refreshed · ${progress.failedCount} failed · ${progress.partialCount} partial"
    else -> "All ${progress.total} nodes refreshed"
}

/** Queued/connecting/running are live work; terminal phases are not. */
internal fun countInProgressJobs(jobs: List<ActiveJob>): Int = jobs.count {
    it.phase == JobPhase.QUEUED || it.phase == JobPhase.CONNECTING || it.phase == JobPhase.RUNNING
}

/**
 * The active-jobs sheet header reports live work separately from finished outcomes; a
 * cancelled job is an outcome, not work still in progress.
 */
internal fun activeJobsSummary(jobs: List<ActiveJob>): String {
    if (jobs.isEmpty()) return "No active jobs"
    val inProgress = jobs.count {
        it.phase == JobPhase.QUEUED || it.phase == JobPhase.CONNECTING || it.phase == JobPhase.RUNNING
    }
    val failed = jobs.count { it.phase == JobPhase.FAILED }
    val cancelled = jobs.count { it.phase == JobPhase.CANCELLED }
    val succeeded = jobs.count { it.phase == JobPhase.SUCCEEDED }
    return buildList {
        if (inProgress > 0) add("$inProgress in progress")
        if (failed > 0) add("$failed failed")
        if (cancelled > 0) add("$cancelled cancelled")
        if (succeeded > 0) add("$succeeded succeeded")
    }.joinToString(" · ")
}

/** Existing audit rows already contain everything needed to link a finished job to its ledger entry. */
internal fun findAuditEntryForJob(
    job: ActiveJob,
    audits: List<AuditEntry>,
    maxSkewMs: Long = 60_000L,
): AuditEntry? {
    val finishedAt = job.startedEpochMs + job.elapsedMs
    return audits.asSequence()
        .filter {
            it.serverId == job.serverId &&
                it.actionTitle == job.title &&
                it.commandSanitized == job.commandPreview &&
                // Neither a refusal nor a cancellation is this job's execution outcome,
                // however close in time either is.
                it.outcome != AuditOutcome.BLOCKED && it.outcome != AuditOutcome.CANCELLED &&
                kotlin.math.abs((it.timestampEpochMs + it.durationMs) - finishedAt) <= maxSkewMs
        }
        .minByOrNull { kotlin.math.abs((it.timestampEpochMs + it.durationMs) - finishedAt) }
}

/** A retry target is only safe when the title and the command name exactly the same container. */
data class RetryActionTarget(val action: ContainerAction, val containerName: String)

/**
 * Recovery is intentionally allowlisted. A nonzero process exit is a definitive failed desired
 * state for start/stop/restart; transport failures (-1), cancellation, snippets, image removal,
 * compose recreation and unknown commands are never retried automatically from this surface.
 */
internal fun resolveRetryTarget(job: ActiveJob): RetryActionTarget? {
    val exitCode = job.exitCode
    if (job.phase != JobPhase.FAILED || exitCode == null || exitCode <= 0) return null
    val action = ContainerAction.entries.firstOrNull { candidate ->
        job.title.startsWith("Container ${candidate.label}: ")
    } ?: return null
    if (action !in setOf(ContainerAction.START, ContainerAction.STOP, ContainerAction.RESTART)) return null
    val parts = job.commandPreview.trim().split(Regex("\\s+"))
    if (parts.size != 3 || parts.first() !in setOf("docker", "podman")) return null
    val verb = when (action) {
        ContainerAction.START -> "start"
        ContainerAction.STOP -> "stop"
        ContainerAction.RESTART -> "restart"
        else -> return null
    }
    if (parts[1] != verb) return null
    val titleContainer = job.title.removePrefix("Container ${action.label}: ").trim()
    val commandContainer = parts[2].trim()
    if (titleContainer.isEmpty() || commandContainer.isEmpty() || titleContainer != commandContainer) return null
    return RetryActionTarget(action, titleContainer)
}

internal fun retryContainerAction(job: ActiveJob): ContainerAction? = resolveRetryTarget(job)?.action

class OverviewViewModel(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
) : ViewModel() {

    private val _selectedDashboardId = MutableStateFlow("dash-main")
    private val _isEditMode = MutableStateFlow(false)
    private val _showTilePicker = MutableStateFlow(false)
    private val _showNewDashboardDialog = MutableStateFlow(false)
    private val _showActiveJobsSheet = MutableStateFlow(false)
    private val _pinnedContainers = MutableStateFlow<Map<String, PinnedContainerSnapshot>>(emptyMap())
    private val _pollProgress = MutableStateFlow(ClusterPollProgress())
    private val _refreshingPinnedServers = MutableStateFlow<Set<String>>(emptySet())
    private val _pendingDeletion = MutableStateFlow<DashboardDeletion?>(null)
    private val _retryingJobs = MutableStateFlow<Set<String>>(emptySet())
    private val _statusBanner = MutableStateFlow<String?>(null)
    private val _pendingTileAction = MutableStateFlow<PendingTileContainerAction?>(null)
    private val pollMutex = Mutex()
    private val pinnedMutex = Mutex()
    private val mutationMutex = Mutex()
    private var undoExpiryJob: Job? = null
    private var undoRestoreJob: Job? = null

    /**
     * The 14-flow monolithic combine (which re-ran in full on every emission, mixing
     * repository data, controller state and view-local flags) is split into four staged
     * combines: one emission now only re-runs its own stage plus the cheap final assembly.
     */
    private val dashboardContent: StateFlow<OverviewDashboardContent> =
        combine(
            repository.dashboards,
            repository.dashboardTiles,
            _selectedDashboardId,
        ) { dashboards, allTiles, requestedDash ->
            resolveDashboardContent(dashboards, allTiles, requestedDash)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewDashboardContent())

    private val environment: StateFlow<OverviewEnvironment> =
        combine(
            controller.runtimeStates,
            controller.nodeFreshness,
            repository.activeJobs,
            repository.auditEntries,
            controller.activeAlerts,
            repository.preferences,
        ) { arr ->
            @Suppress("UNCHECKED_CAST")
            OverviewEnvironment(
                servers = arr[0] as Map<String, ServerRuntimeState>,
                nodeFreshness = arr[1] as Map<String, NodeFreshnessState>,
                activeJobs = arr[2] as List<ActiveJob>,
                auditEntries = arr[3] as List<AuditEntry>,
                alerts = arr[4] as List<AppAlert>,
                preferences = arr[5] as UserPreferences,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewEnvironment())

    private val editorFlags: StateFlow<OverviewEditorFlags> =
        combine(
            _isEditMode,
            _showTilePicker,
            _showNewDashboardDialog,
            _showActiveJobsSheet,
        ) { editMode, showPicker, showNewDash, showJobs ->
            OverviewEditorFlags(
                isEditMode = editMode,
                showTilePicker = showPicker,
                showNewDashboardDialog = showNewDash,
                showActiveJobsSheet = showJobs,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewEditorFlags())

    private val recoveryTransient: StateFlow<OverviewRecoveryTransient> =
        combine(
            _refreshingPinnedServers,
            _pendingDeletion,
            _retryingJobs,
        ) { refreshing, deletion, retrying ->
            OverviewRecoveryTransient(refreshing, deletion, retrying)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewRecoveryTransient())

    private val editorTransient: StateFlow<OverviewEditorTransient> =
        combine(
            _pinnedContainers,
            _pollProgress,
            _statusBanner,
            _pendingTileAction,
            recoveryTransient,
        ) { pinned, poll, banner, pendingTileAction, recovery ->
            OverviewEditorTransient(
                pinnedContainerStates = pinned,
                pollProgress = poll,
                refreshingPinnedServerIds = recovery.refreshingPinnedServerIds,
                pendingDeletion = recovery.pendingDeletion,
                retryingJobIds = recovery.retryingJobIds,
                statusBanner = banner,
                pendingTileContainerAction = pendingTileAction,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewEditorTransient())

    val uiState: StateFlow<OverviewUiState> =
        combine(dashboardContent, environment, editorFlags, editorTransient, ::assembleOverviewUiState)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverviewUiState())

    init {
        refreshPinnedContainers()
    }

    fun selectDashboard(id: String) {
        _selectedDashboardId.value = id
    }

    fun toggleEditMode() {
        _isEditMode.update { !it }
    }

    fun setShowTilePicker(show: Boolean) {
        _showTilePicker.value = show
    }

    fun setShowNewDashboardDialog(show: Boolean) {
        _showNewDashboardDialog.value = show
    }

    fun setShowActiveJobsSheet(show: Boolean) {
        _showActiveJobsSheet.value = show
    }

    fun toggleSafeMode() {
        viewModelScope.launch {
            repository.updatePreferences { it.copy(safeReadOnlyMode = !it.safeReadOnlyMode) }
        }
    }

    fun refreshAll() {
        // tryLock is synchronous: a second tap cannot slip in before the first coroutine starts.
        if (!pollMutex.tryLock()) return
        viewModelScope.launch {
            try {
                val servers = repository.getServersOnce()
                _pollProgress.value = ClusterPollProgress(
                    total = servers.size,
                    nodes = servers.associate { server ->
                        server.id to NodePollProgress(server.id, server.name)
                    },
                )
                if (servers.isEmpty()) {
                    _statusBanner.value = "No nodes to poll yet"
                    return@launch
                }
                servers.map { server -> launch { pollNode(server) } }.joinAll()
                _statusBanner.value = pollResultSummary(_pollProgress.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Poll failed: ${t.message ?: "unknown error"}"
            } finally {
                pollMutex.unlock()
            }
        }
    }

    private suspend fun pollNode(server: Server) {
        var error: String? = null
        try {
            updateNodePoll(server.id, PollStage.CONNECTING)
            controller.pollServerOnce(server)
            val runtime = controller.runtimeStates.value[server.id]
            error = if (runtime?.health == ServerHealth.OFFLINE || runtime?.lastError != null) {
                runtime?.lastError ?: "Node is offline"
            } else {
                null
            }
            if (error != null) {
                markPinnedContainersStale(server, error)
                updateNodePoll(server.id, PollStage.FAILED, error)
            } else {
                updateNodePoll(server.id, PollStage.REFRESHING_CONTAINERS)
                val pinnedError = refreshPinnedServer(server)
                if (pinnedError == null) {
                    updateNodePoll(server.id, PollStage.SUCCEEDED)
                } else {
                    updateNodePoll(server.id, PollStage.PARTIAL, pinnedError)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            error = t.message ?: "Connection failed"
            markPinnedContainersStale(server, error)
            updateNodePoll(server.id, PollStage.FAILED, error)
        } finally {
            _pollProgress.update { it.copy(completed = (it.completed + 1).coerceAtMost(it.total)) }
        }
    }

    private fun updateNodePoll(serverId: String, stage: PollStage, error: String? = null) {
        _pollProgress.update { progress ->
            val previous = progress.nodes[serverId]
            progress.copy(
                nodes = progress.nodes + (
                    serverId to (previous ?: NodePollProgress(serverId, serverId)).copy(
                        stage = stage,
                        error = error,
                    )
                ),
            )
        }
    }

    private fun markPinnedContainersStale(server: Server, error: String) {
        _pinnedContainers.update { snapshots ->
            snapshots.mapValues { (key, snapshot) ->
                if (isPinnedKeyForServer(key, server.id)) {
                    snapshot.copy(
                        isStale = snapshot.container != null,
                        error = error,
                    )
                } else {
                    snapshot
                }
            }
        }
    }

    private fun refreshPinnedContainers() {
        viewModelScope.launch {
            try {
                repository.getServersOnce().forEach { server -> refreshPinnedServer(server) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Container refresh failed: ${t.message ?: "unknown error"}"
            }
        }
    }

    fun retryPinnedContainers(serverId: String) {
        if (!pinnedMutex.tryLock()) return
        viewModelScope.launch {
            try {
                val server = repository.getServerById(serverId)
                if (server == null) {
                    _statusBanner.value = "Container retry failed: node no longer exists"
                } else {
                    val error = refreshPinnedServerLocked(server)
                    _statusBanner.value = if (error == null) {
                        "${server.name}: pinned containers refreshed"
                    } else {
                        "${server.name}: $error"
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Container retry failed: ${t.message ?: "unknown error"}"
            } finally {
                pinnedMutex.unlock()
            }
        }
    }

    /**
     * Returns a user-visible problem, or null. A server refresh is serialized so a manual retry
     * and Poll Now cannot overwrite each other's last-good snapshots.
     */
    private suspend fun refreshPinnedServer(server: Server): String? =
        pinnedMutex.withLock { refreshPinnedServerLocked(server) }

    /**
     * Empty output is not proof of removal because the existing core probe masks runtime errors;
     * an authoritative non-empty list whose count matches telemetry may clear a missing row.
     */
    private suspend fun refreshPinnedServerLocked(server: Server): String? {
        _refreshingPinnedServers.update { it + server.id }
        try {
            val targets = repository.dashboardTiles.first()
                .filter { it.tileType == TileType.PINNED_CONTAINER && it.serverId == server.id }
                .mapNotNull { it.containerName?.trim()?.takeIf(String::isNotEmpty) }
                .distinct()
            if (targets.isEmpty()) {
                _pinnedContainers.update { snapshots -> snapshots.filterKeys { !isPinnedKeyForServer(it, server.id) } }
                return null
            }
            val previous = _pinnedContainers.value
            return try {
                val fetched = controller.fetchContainers(server)
                val byName = fetched.associateBy { it.name }
                val runtime = controller.runtimeStates.value[server.id]
                val authoritativeCount = fetched.isNotEmpty() &&
                    runtime?.lastError == null &&
                    runtime?.latestMetric?.totalContainers == fetched.size
                val refreshedAt = currentTimeEpochMs()
                val next = previous.filterKeys { !isPinnedKeyForServer(it, server.id) }.toMutableMap()
                var retainedMissing = false
                targets.forEach { name ->
                    val key = pinnedContainerKey(server.id, name)
                    val fresh = byName[name]
                    val old = previous[key]
                    when {
                        fresh != null -> next[key] = PinnedContainerSnapshot(fresh, refreshedAt)
                        old?.container != null && !authoritativeCount -> {
                            next[key] = old.copy(
                                isStale = true,
                                error = "Not present in the latest partial refresh",
                            )
                            retainedMissing = true
                        }
                        else -> next[key] = PinnedContainerSnapshot(error = "Not found in the latest refresh")
                    }
                }
                _pinnedContainers.value = next
                if (retainedMissing) "Some pinned containers were not found; last-good data retained" else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                val reason = t.message ?: "Connection failed"
                _pinnedContainers.update { snapshots ->
                    snapshots.mapValues { (key, snapshot) ->
                        if (isPinnedKeyForServer(key, server.id)) {
                            snapshot.copy(isStale = snapshot.container != null, error = reason)
                        } else {
                            snapshot
                        }
                    } + targets.associate { name ->
                        pinnedContainerKey(server.id, name) to (previous[pinnedContainerKey(server.id, name)]
                            ?: PinnedContainerSnapshot()).copy(
                                isStale = previous[pinnedContainerKey(server.id, name)]?.container != null,
                                error = reason,
                            )
                    }
                }
                reason
            }
        } finally {
            _refreshingPinnedServers.update { it - server.id }
        }
    }

    fun createDashboard(title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            mutationMutex.withLock {
                val id = "dash-${Random.nextLong(Long.MIN_VALUE, Long.MAX_VALUE)}"
                val nextOrder = repository.dashboards.first().size
                repository.upsertDashboard(
                    DashboardProfile(id = id, title = normalizeDashboardTitle(title), sortOrder = nextOrder),
                )
                _selectedDashboardId.value = id
                _showNewDashboardDialog.value = false
            }
        }
    }

    fun addTile(
        tileType: TileType,
        serverId: String?,
        metricKind: MetricKind,
        titleOverride: String,
        containerName: String?,
        customCommand: String?,
        spanX: Int,
    ) {
        val normalizedContainer = containerName?.trim()?.takeIf(String::isNotEmpty)
        val normalizedCommand = customCommand?.trim()?.takeIf(String::isNotEmpty)
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val servers = repository.getServersOnce()
                    val validationError = tileValidationError(
                        tileType = tileType,
                        serverId = serverId,
                        availableServerIds = servers.mapTo(mutableSetOf()) { it.id },
                        containerName = normalizedContainer,
                        customCommand = normalizedCommand,
                    )
                    if (validationError != null) {
                        _statusBanner.value = validationError
                        return@withLock
                    }
                    val targetServer = serverId?.let { repository.getServerById(it) }
                    if (tileType != TileType.CLUSTER_AGGREGATE && targetServer == null) {
                        _statusBanner.value = "Choose an available target server"
                        return@withLock
                    }
                    val currentTiles = repository.dashboardTiles.first()
                        .filter { it.dashboardId == uiState.value.selectedDashboardId }
                    val tile = DashboardTile(
                        id = "tile-${Random.nextLong(Long.MIN_VALUE, Long.MAX_VALUE)}",
                        dashboardId = uiState.value.selectedDashboardId,
                        serverId = if (tileType == TileType.CLUSTER_AGGREGATE) null else serverId,
                        tileType = tileType,
                        metricKind = metricKind,
                        titleOverride = normalizeDashboardTitle(titleOverride),
                        containerName = normalizedContainer,
                        customCommand = normalizedCommand,
                        spanX = spanX.coerceIn(1, 2),
                        spanY = 1,
                        positionIndex = currentTiles.size,
                    )
                    val probe = if (tileType == TileType.CUSTOM_COMMAND && targetServer != null) {
                        CustomProbeDefinition(
                            id = customProbeIdForTile(tile.id),
                            label = tile.titleOverride.ifBlank { "Custom Probe" },
                            command = normalizedCommand.orEmpty(),
                        )
                    } else {
                        null
                    }
                    var probeWritten = false
                    try {
                        if (probe != null && targetServer != null) {
                            repository.upsertServer(targetServer.copy(customProbes = targetServer.customProbes + probe))
                            probeWritten = true
                        }
                        repository.upsertTile(tile)
                    } catch (cancelled: CancellationException) {
                        if (probeWritten && targetServer != null) {
                            withContext(NonCancellable) { compensateCustomProbe(targetServer, tile) }
                        }
                        throw cancelled
                    } catch (t: Throwable) {
                        // The existing repository has no cross-table transaction. Compensate only
                        // our exact probe if the tile write failed; never delete a user's probe.
                        if (probeWritten && targetServer != null) {
                            withContext(NonCancellable) { compensateCustomProbe(targetServer, tile) }
                        }
                        _statusBanner.value = "Could not add tile: ${t.message ?: "unknown error"}"
                        return@withLock
                    }
                    _showTilePicker.value = false
                }
                refreshPinnedContainers()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Could not add tile: ${t.message ?: "unknown error"}"
            }
        }
    }

    private suspend fun compensateCustomProbe(server: Server, tile: DashboardTile) {
        val current = repository.getServerById(server.id) ?: return
        val updated = removeOwnedCustomProbe(current, tile) ?: return
        repository.upsertServer(updated)
    }

    fun moveTile(fromIndex: Int, toIndex: Int) {
        val current = uiState.value.tiles.toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices) return
        val item = current.removeAt(fromIndex)
        current.add(toIndex, item)
        viewModelScope.launch {
            repository.reorderTiles(current)
        }
    }

    fun toggleTileSpan(tile: DashboardTile) {
        val nextSpan = if (tile.spanX == 2) 1 else 2
        viewModelScope.launch {
            repository.upsertTile(tile.copy(spanX = nextSpan))
        }
    }

    fun deleteTile(tileId: String) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val tile = repository.dashboardTiles.first().firstOrNull { it.id == tileId } ?: return@withLock
                    val dashboard = repository.dashboards.first().firstOrNull { it.id == tile.dashboardId }
                    if (dashboard == null) {
                        _statusBanner.value = "Cannot delete tile: its dashboard profile is missing"
                        return@withLock
                    }
                    val server = tile.serverId?.let { repository.getServerById(it) }
                    val ownedProbe = server?.customProbes?.firstOrNull {
                        tile.tileType == TileType.CUSTOM_COMMAND &&
                            it.id == customProbeIdForTile(tile.id) &&
                            it.command == tile.customCommand
                    }
                    val snapshot = DashboardDeletion(
                        dashboard = dashboard,
                        tiles = listOf(tile),
                        ownedProbes = listOfNotNull(ownedProbe).associateBy { it.id },
                    )
                    // Keep the recovery snapshot even if a later write fails: undo is idempotent.
                    showUndo(snapshot)
                    val updatedServer = server?.let { removeOwnedCustomProbe(it, tile) }
                    repository.deleteTile(tileId)
                    if (updatedServer != null) repository.upsertServer(updatedServer)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Could not delete tile: ${t.message ?: "unknown error"}"
            }
        }
    }

    fun deleteDashboard(dashboardId: String) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val dashboards = repository.dashboards.first()
                    val dashboard = dashboards.firstOrNull { it.id == dashboardId } ?: return@withLock
                    if (dashboards.size <= 1) {
                        _statusBanner.value = "Keep at least one dashboard profile"
                        return@withLock
                    }
                    val tiles = repository.dashboardTiles.first().filter { it.dashboardId == dashboardId }
                    val servers = repository.getServersOnce().associateBy { it.id }
                    val ownedProbes = mutableMapOf<String, CustomProbeDefinition>()
                    tiles.forEach { tile ->
                        val server = tile.serverId?.let(servers::get)
                        if (server != null && tile.tileType == TileType.CUSTOM_COMMAND && !tile.customCommand.isNullOrBlank()) {
                            val probeId = customProbeIdForTile(tile.id)
                            val owned = server.customProbes.firstOrNull {
                                it.id == probeId && it.command == tile.customCommand
                            }
                            if (owned != null) ownedProbes[owned.id] = owned
                        }
                    }
                    val snapshot = DashboardDeletion(dashboard, tiles, ownedProbes, isProfileDeletion = true)
                    // Keep the recovery snapshot even if a later write fails: undo is idempotent.
                    showUndo(snapshot)
                    // Remove probes before the profile's cascading tile delete, retaining only
                    // exact owned probes. If a later write fails, undo can restore the snapshot.
                    val updatedServers = servers.values.mapNotNull { server ->
                        val ownedIds = ownedProbes.filterValues { probe ->
                            tiles.any { it.serverId == server.id && customProbeIdForTile(it.id) == probe.id }
                        }.keys
                        val updated = server.copy(customProbes = server.customProbes.filterNot { it.id in ownedIds })
                        updated.takeIf { it.customProbes != server.customProbes }
                    }
                    updatedServers.forEach { repository.upsertServer(it) }
                    repository.deleteDashboard(dashboardId)
                    if (dashboardId == _selectedDashboardId.value) {
                        _selectedDashboardId.value = dashboards.first { it.id != dashboardId }.id
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Could not delete profile: ${t.message ?: "unknown error"}"
            }
        }
    }

    fun undoDeletion() {
        val snapshot = _pendingDeletion.value ?: return
        if (undoRestoreJob?.isActive == true) return
        undoExpiryJob?.cancel()
        undoRestoreJob = viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    repository.upsertDashboard(snapshot.dashboard)
                    snapshot.tiles.forEach { repository.upsertTile(it) }
                    snapshot.ownedProbes.values.groupBy { probe ->
                        snapshot.tiles.first { customProbeIdForTile(it.id) == probe.id }.serverId
                    }.forEach { (serverId, probes) ->
                        val server = serverId?.let { repository.getServerById(it) } ?: return@forEach
                        val existingIds = server.customProbes.mapTo(mutableSetOf()) { it.id }
                        val missing = probes.filterNot { it.id in existingIds }
                        if (missing.isNotEmpty()) repository.upsertServer(server.copy(customProbes = server.customProbes + missing))
                    }
                    _selectedDashboardId.value = snapshot.dashboard.id
                    _pendingDeletion.value = null
                    _statusBanner.value = "Deletion undone"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "Undo failed: ${t.message ?: "unknown error"}"
            }
        }
    }

    private fun showUndo(snapshot: DashboardDeletion) {
        undoExpiryJob?.cancel()
        _pendingDeletion.value = snapshot
        undoExpiryJob = viewModelScope.launch {
            delay(UNDO_WINDOW_MS)
            _pendingDeletion.value = null
        }
    }

    fun triggerPinnedContainer(server: Server, containerName: String, action: ContainerAction) {
        requestPinnedContainer(server, containerName, action)
    }

    fun confirmTileContainerAction() {
        // Atomic consumption makes a repeated confirm/dismiss callback a no-op, not a second audit.
        val pending = _pendingTileAction.getAndUpdate { null } ?: return
        if (uiState.value.preferences.safeReadOnlyMode) {
            _statusBanner.value = "Blocked: Safe Read-Only Mode is active"
            recordBlocked(pending, "Blocked: Safe Read-Only Mode is active")
            pending.retryJobId?.let(::clearRetryingJob)
            return
        }
        executeTileContainerAction(pending)
    }

    fun dismissTileContainerAction() {
        val pending = _pendingTileAction.getAndUpdate { null } ?: return
        if (pending.action.isDestructive) {
            _statusBanner.value = "Blocked: confirmation dismissed"
            recordBlocked(pending, "Dismissed the confirmation")
        }
        pending.retryJobId?.let(::clearRetryingJob)
    }

    /** Leaving Overview with a staged tile confirmation refuses it, never silently drops it. */
    fun cancelPendingTileAction() {
        val pending = _pendingTileAction.getAndUpdate { null } ?: return
        if (pending.action.isDestructive) {
            _statusBanner.value = "Blocked: confirmation closed before approval"
            recordBlocked(pending, "Confirmation screen closed before approval")
        }
        pending.retryJobId?.let(::clearRetryingJob)
    }

    private fun executeTileContainerAction(pending: PendingTileContainerAction) {
        viewModelScope.launch {
            try {
                val container = pinnedContainer(pending.server, pending.containerName)
                val res = controller.performContainerAction(pending.server, container, pending.action)
                val refreshError = refreshPinnedServer(pending.server)
                val outcome = if (res.exitCode == 0) {
                    "${container.name}: ${pending.action.label} succeeded"
                } else {
                    "${container.name}: ${pending.action.label} failed (exit ${res.exitCode})"
                }
                // A successful action whose refresh failed is only partially successful;
                // hiding that would leave stale pinned tiles looking current.
                _statusBanner.value = if (refreshError == null) {
                    outcome
                } else {
                    "$outcome · refresh: $refreshError"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _statusBanner.value = "${pending.containerName}: ${pending.action.label} failed: ${t.message ?: "unknown error"}"
            } finally {
                pending.retryJobId?.let(::clearRetryingJob)
            }
        }
    }

    private fun pinnedContainer(server: Server, containerName: String): ContainerInfo =
        _pinnedContainers.value[pinnedContainerKey(server.id, containerName)]?.container
            ?: ContainerInfo(
                id = containerName,
                shortId = containerName,
                name = containerName,
                image = "unknown",
                runtime = controller.containerRuntimeFor(server),
            )

    private fun recordBlocked(pending: PendingTileContainerAction, reason: String) {
        val container = pinnedContainer(pending.server, pending.containerName)
        viewModelScope.launch {
            // Ledger bookkeeping must survive closing the screen while Room is writing.
            withContext(NonCancellable) {
                controller.recordBlockedAction(
                    server = pending.server,
                    category = AuditCategory.CONTAINER,
                    actionTitle = "Container ${pending.action.label}: ${container.name}",
                    command = CommandResolver.resolve(
                        pending.server,
                        OperationIntent.Container(container, pending.action),
                    ).command,
                    reason = reason,
                )
            }
        }
    }

    fun retryJob(jobId: String) {
        val job = repository.activeJobs.value.firstOrNull { it.id == jobId } ?: return
        val target = resolveRetryTarget(job) ?: run {
            _statusBanner.value = "This job is not safe to retry automatically"
            return
        }
        val action = target.action
        if (jobId in _retryingJobs.value) return
        _retryingJobs.update { it + jobId }
        viewModelScope.launch {
            try {
                val server = repository.getServersOnce().firstOrNull { it.id == job.serverId }
                if (server == null) {
                    clearRetryingJob(jobId)
                    _statusBanner.value = "Cannot retry: node no longer exists"
                } else {
                    requestPinnedContainer(server, target.containerName, action, retryJobId = jobId)
                }
            } catch (cancelled: CancellationException) {
                clearRetryingJob(jobId)
                throw cancelled
            } catch (t: Throwable) {
                clearRetryingJob(jobId)
                _statusBanner.value = "Cannot retry: ${t.message ?: "unknown error"}"
            }
        }
    }

    private fun requestPinnedContainer(
        server: Server,
        containerName: String,
        action: ContainerAction,
        retryJobId: String? = null,
    ) {
        val prefs = uiState.value.preferences
        val pending = PendingTileContainerAction(server, containerName, action, retryJobId)
        if (prefs.safeReadOnlyMode) {
            _statusBanner.value = "Blocked: Safe Read-Only Mode is active"
            recordBlocked(pending, "Blocked: Safe Read-Only Mode is active")
            retryJobId?.let(::clearRetryingJob)
            return
        }
        if (requiresConfirmation(actionIsDestructive = action.isDestructive, prefs = prefs)) {
            _pendingTileAction.value = pending
            return
        }
        executeTileContainerAction(pending)
    }

    private fun clearRetryingJob(jobId: String) {
        _retryingJobs.update { it - jobId }
    }

    fun clearCompletedJobs() = repository.clearCompletedJobs()
    fun clearStatusBanner() { _statusBanner.value = null }

    private companion object {
        const val UNDO_WINDOW_MS = 8_000L
    }
}
