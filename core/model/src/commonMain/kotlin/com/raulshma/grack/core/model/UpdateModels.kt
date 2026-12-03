package com.raulshma.grack.core.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The package-manager family of a node, resolved from `capabilities.distroId` (Phase 1A).
 * Drives the update-check script, the apply script and the reboot-recommendation probe.
 */
@Serializable
enum class DistroFamily {
    /** apt-based: debian, ubuntu, raspbian, linuxmint, pop, kali, ... */
    DEBIAN,

    /** dnf-based: fedora, rhel, rocky, almalinux, centos, ol, amzn, ... */
    RHEL,

    /** pacman-based: arch, manjaro, endeavouros, cachyos, ... */
    ARCH,

    /** apk-based: alpine. */
    ALPINE,

    /** Unknown or unsupported distro: update scanning reports UNSUPPORTED, applying is refused. */
    UNSUPPORTED,
}

/** Maps an os-release `ID=` (lowercase) to its package-manager family. */
fun distroFamilyForDistroId(distroId: String): DistroFamily {
    val id = distroId.trim().lowercase()
    return when {
        id.isEmpty() -> DistroFamily.UNSUPPORTED
        id in DEBIAN_DISTRO_IDS -> DistroFamily.DEBIAN
        id in RHEL_DISTRO_IDS -> DistroFamily.RHEL
        id in ARCH_DISTRO_IDS -> DistroFamily.ARCH
        id == "alpine" -> DistroFamily.ALPINE
        else -> DistroFamily.UNSUPPORTED
    }
}

private val DEBIAN_DISTRO_IDS =
    setOf("debian", "ubuntu", "raspbian", "linuxmint", "linux-mint", "pop", "kali", "devuan", "mx", "astra", "elbrus")

private val RHEL_DISTRO_IDS =
    setOf("fedora", "rhel", "redhat", "rocky", "almalinux", "centos", "ol", "amzn", "rocky-linux", "suse", "opensuse")

private val ARCH_DISTRO_IDS = setOf("arch", "archarm", "manjaro", "endeavouros", "cachyos", "artix", "garuda")

/** Outcome of one node's OS update-check probe. */
@Serializable
enum class OsScanStatus {
    /** Probe ran against a freshly refreshed index; the package list below is authoritative (possibly empty). */
    OK,

    /** The distro family is unsupported or its check tool is missing (e.g. no `checkupdates`). */
    UNSUPPORTED,

    /** The probe failed (connection, package-manager error such as `dnf` exit 1). */
    FAILED,

    /**
     * The listing ran, but the package index could not be refreshed first — apt and apk need
     * root for that. [OsUpdateSection.packages] is then a lower bound from the stale index,
     * never proof that the node is up to date; [OsUpdateSection.detail] says why the refresh
     * did not happen and what to change on the node.
     */
    STALE,

    /** OS updates were intentionally disabled for this node in its update configuration. */
    DISABLED,
}

/** One pending OS package update. [currentVersion] is unavailable from `dnf check-update`. */
@Serializable
data class OsPackageUpdate(
    val packageName: String,
    val currentVersion: String? = null,
    val candidateVersion: String? = null,
)

/** OS half of a node's update scan report (persisted as `servers.updateReportJson`). */
@Serializable
data class OsUpdateSection(
    val family: DistroFamily,
    val status: OsScanStatus,
    val packages: List<OsPackageUpdate> = emptyList(),
    /** Extra context for non-OK statuses (why the scan failed or is unsupported). */
    val detail: String = "",
)

/**
 * Update verdict per container image. Store- and registry-aware (Phase 3B):
 * - [PINNED]: the image reference is digest-pinned (`name@sha256:...`) — never floated.
 * - [LOCAL]: the image has no `RepoDigests` (built locally, never pulled).
 * - [UP_TO_DATE]: local `RepoDigests` matches the remote index digest (buildx), or on the
 *   classic store the local image id (config digest) is present in the remote manifest list.
 * - [UPDATE_AVAILABLE]: the remote index digest differs from the local `RepoDigests`.
 * - [UNKNOWN]: Podman (digest semantics differ), the containerd image store without buildx,
 *   or a registry error — never guessed.
 */
@Serializable
enum class ContainerUpdateStatus {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    PINNED,
    LOCAL,
    UNKNOWN,
}

/** One container's update verdict in a persisted scan report. */
@Serializable
data class ContainerUpdateEntry(
    val containerName: String,
    val image: String,
    val composeProject: String? = null,
    /** Stack working dir (`com.docker.compose.project.working_dir`), for the Update-stack action. */
    val composeWorkingDir: String? = null,
    /** Stack `config_files` label, forwarded to `compose -f` on update. */
    val composeConfigFiles: String? = null,
    val status: ContainerUpdateStatus,
    /** Local `RepoDigests` value, when known. */
    val localRepoDigest: String = "",
    /** Remote digest the local one was compared against (index digest via buildx, when known). */
    val remoteDigest: String = "",
)

/**
 * Everything Phase 3B knows about a node's updates: the OS section, per-container verdicts,
 * and whether an OS apply concluded that a reboot is recommended. Serialized into
 * `servers.updateReportJson` (schema v2 column) so the Overview card renders counts without
 * scanning again.
 */
/** Lifecycle of one post-apply maintenance window; persisted inside the update report. */
@Serializable
enum class MaintenanceState {
    AWAITING_REBOOT,
    NODE_RETURNED,
    HEALTH_VERIFIED,
    RESCAN_COMPLETE,
    MANUAL_RECOVERY,
    DISMISSED,
}

@Serializable
data class MaintenanceReceipt(
    val requestedAtEpochMs: Long,
    val state: MaintenanceState,
    val rebootEvidenceAtEpochMs: Long? = null,
    val rescanAtEpochMs: Long? = null,
    val auditId: String? = null,
    val failure: String? = null,
)

@Serializable
data class NodeUpdateReport(
    val scannedAtEpochMs: Long,
    val os: OsUpdateSection? = null,
    val containers: List<ContainerUpdateEntry> = emptyList(),
    /** Set after a successful OS apply whose reboot-recommendation probe returned true. */
    val rebootRecommended: Boolean = false,
    /**
     * Why the container verdicts are not a complete registry check — Podman (no registry
     * comparison at all), a registry pass that failed or timed out, lookups the registry
     * refused — or "" when they are. When set after a failed pass, [containers] still holds
     * the previous scan's verdicts.
     */
    val containerScanDetail: String = "",
    /** Durable post-update recovery state; absent for nodes without a pending maintenance. */
    val maintenance: MaintenanceReceipt? = null,
) {
    val osUpdateCount: Int get() = os?.packages?.size ?: 0
    val containerUpdateCount: Int get() = containers.count { it.status == ContainerUpdateStatus.UPDATE_AVAILABLE }
    /** Containers whose currency could not be determined (registry silent, no buildx, Podman). */
    val undeterminedContainerCount: Int get() = containers.count { it.status == ContainerUpdateStatus.UNKNOWN }
    val hasAnyUpdates: Boolean get() = osUpdateCount > 0 || containerUpdateCount > 0

    /** How the container verdicts split, for the card, the scan banner and the scan's ledger entry. */
    val containerTally: ContainerTally
        get() = ContainerTally(
            withUpdates = containerUpdateCount,
            upToDate = containers.count { it.status == ContainerUpdateStatus.UP_TO_DATE },
            pinnedOrLocal = containers.count { it.status == ContainerUpdateStatus.PINNED || it.status == ContainerUpdateStatus.LOCAL },
            undetermined = undeterminedContainerCount,
        )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Parses a persisted `updateReportJson`; null when unset or unparseable. */
        fun fromJson(raw: String?): NodeUpdateReport? =
            raw?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.decodeFromString<NodeUpdateReport>(it) }.getOrNull() }
    }
}

/** How a report's container verdicts split; every container is in exactly one bucket. */
@Immutable
data class ContainerTally(
    val withUpdates: Int = 0,
    val upToDate: Int = 0,
    val pinnedOrLocal: Int = 0,
    val undetermined: Int = 0,
)

/**
 * Applies the persisted scan report's container verdicts to freshly fetched containers:
 * containers whose name appears with [ContainerUpdateStatus.UPDATE_AVAILABLE] get
 * [ContainerInfo.updateAvailable] set, so the Containers tab badge survives re-polls.
 */
fun List<ContainerInfo>.withUpdateFlags(report: NodeUpdateReport?): List<ContainerInfo> {
    if (report == null) return this
    val updateNames = report.containers
        .filter { it.status == ContainerUpdateStatus.UPDATE_AVAILABLE }
        .map { it.containerName }
        .toSet()
    if (updateNames.isEmpty()) return this
    return map { if (it.name in updateNames) it.copy(updateAvailable = true) else it }
}

// ---------------------------------------------------------------------------
// Per-node update preferences, batch actions, batch schedules, and logs
// ---------------------------------------------------------------------------

/**
 * Per-node update preferences stored in `UserPreferences.nodeUpdateConfigs`, keyed by server ID.
 * Controls whether the node participates in updates, which update categories are wanted,
 * per-package/container/stack exclusions, and post-update cleanup.
 */
@Immutable
@Serializable
data class NodeUpdateConfig(
    /** Whether this node participates in cluster-wide scans, batch actions, and scheduled updates. */
    val enabled: Boolean = true,
    /** Whether OS package updates are checked and eligible for apply/batch on this node. */
    val includeOsUpdates: Boolean = true,
    /** Whether container updates are checked and eligible for apply/batch on this node. */
    val includeContainerUpdates: Boolean = true,
    /** Whether Compose stack updates are eligible on this node. */
    val includeComposeStacks: Boolean = true,
    /** Whether standalone (non-Compose) container pulls are eligible on this node. */
    val includeStandaloneContainers: Boolean = true,
    /** OS package names excluded from pending counts and OS apply actions on this node. */
    val excludedOsPackages: Set<String> = emptySet(),
    /** Container names excluded from pending counts and container/stack update actions on this node. */
    val excludedContainers: Set<String> = emptySet(),
    /** Compose project names excluded from pending counts and stack update actions on this node. */
    val excludedStacks: Set<String> = emptySet(),
    /** Prune dangling container images after container updates succeed on this node. */
    val pruneImagesAfterUpdate: Boolean = false,
) {
    /** True when [pkg] is not in [excludedOsPackages]. */
    fun isPackageEligible(pkg: OsPackageUpdate): Boolean =
        includeOsUpdates && pkg.packageName !in excludedOsPackages

    /** Returns only the OS packages that are eligible under this node's config. */
    fun eligibleOsPackages(packages: List<OsPackageUpdate>): List<OsPackageUpdate> =
        if (!includeOsUpdates) emptyList() else packages.filter { it.packageName !in excludedOsPackages }

    /** True when [entry] is eligible for update under this node's container & exclusion rules. */
    fun isContainerEligible(entry: ContainerUpdateEntry): Boolean {
        if (!includeContainerUpdates) return false
        if (entry.containerName in excludedContainers) return false
        val project = entry.composeProject?.takeIf { it.isNotBlank() }
        return if (project != null) {
            includeComposeStacks && project !in excludedStacks
        } else {
            includeStandaloneContainers
        }
    }

    /** Returns only container entries eligible under this node's config. */
    fun eligibleContainers(entries: List<ContainerUpdateEntry>): List<ContainerUpdateEntry> =
        if (!includeContainerUpdates) emptyList() else entries.filter(::isContainerEligible)

    /** Summary label for UI chips/subtitles. */
    fun summaryLabel(): String {
        if (!enabled) return "Excluded from updates"
        val categories = buildList {
            if (includeOsUpdates) add("OS")
            if (includeContainerUpdates) {
                when {
                    includeComposeStacks && includeStandaloneContainers -> add("Containers")
                    includeComposeStacks -> add("Stacks")
                    includeStandaloneContainers -> add("Standalone")
                }
            }
        }
        val exclusions = excludedOsPackages.size + excludedContainers.size + excludedStacks.size
        val base = if (categories.isEmpty()) "No update types selected" else categories.joinToString(" · ")
        val extra = buildList {
            if (exclusions > 0) add("$exclusions excluded")
            if (pruneImagesAfterUpdate) add("Prune images")
        }
        return if (extra.isEmpty()) base else "$base · ${extra.joinToString(" · ")}"
    }
}

/** Filters a node's [NodeUpdateReport] counts to only eligible (non-excluded) items. */
fun NodeUpdateReport.eligibleOsCount(config: NodeUpdateConfig): Int =
    config.eligibleOsPackages(os?.packages.orEmpty()).size

/** Filters a node's [NodeUpdateReport] container update count to only eligible (non-excluded) items. */
fun NodeUpdateReport.eligibleContainerUpdateCount(config: NodeUpdateConfig): Int =
    config.eligibleContainers(containers).count { it.status == ContainerUpdateStatus.UPDATE_AVAILABLE }

/** How a batch update action picks its target nodes (always intersected with participating nodes). */
@Serializable
enum class BatchTargetMode {
    ALL_PARTICIPATING,
    BY_TAGS,
    SELECTED_NODES,
}

/** Cadence for a scheduled batch update action. */
@Serializable
enum class UpdateBatchScheduleCadence {
    INTERVAL,
    DAILY,
    WEEKLY,
}

/** Schedule configuration attached to an [UpdateBatchAction]. */
@Immutable
@Serializable
data class UpdateBatchSchedule(
    val cadence: UpdateBatchScheduleCadence = UpdateBatchScheduleCadence.DAILY,
    /** Used when [cadence] is [UpdateBatchScheduleCadence.INTERVAL] (15..720 minutes). */
    val intervalMinutes: Int = 360,
    /** Preferred local hour (0..23) for DAILY/WEEKLY runs. */
    val hourOfDay: Int = 3,
    /** Preferred local minute (0..59) for DAILY/WEEKLY runs. */
    val minuteOfHour: Int = 0,
    /** ISO day of week (1=Monday .. 7=Sunday) for WEEKLY runs. */
    val weekdayIso: Int = 7,
) {
    fun displayLabel(): String = when (cadence) {
        UpdateBatchScheduleCadence.INTERVAL -> if (intervalMinutes >= 60 && intervalMinutes % 60 == 0) {
            "Every ${intervalMinutes / 60}h"
        } else {
            "Every ${intervalMinutes}m"
        }
        UpdateBatchScheduleCadence.DAILY -> "Daily · ${formatClock(hourOfDay, minuteOfHour)}"
        UpdateBatchScheduleCadence.WEEKLY -> "Weekly (${weekdayShortLabel(weekdayIso)}) · ${formatClock(hourOfDay, minuteOfHour)}"
    }

    private fun formatClock(hour: Int, minute: Int): String =
        "${hour.coerceIn(0, 23).toString().padStart(2, '0')}:${minute.coerceIn(0, 59).toString().padStart(2, '0')}"
}

fun weekdayShortLabel(weekdayIso: Int): String = when (weekdayIso) {
    1 -> "Mon"
    2 -> "Tue"
    3 -> "Wed"
    4 -> "Thu"
    5 -> "Fri"
    6 -> "Sat"
    7 -> "Sun"
    else -> "Sun"
}

/**
 * User-configured batch action for updates (manual and/or scheduled).
 * Always respects each node's [NodeUpdateConfig] participation and exclusions.
 */
@Immutable
@Serializable
data class UpdateBatchAction(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val scanBeforeApply: Boolean = true,
    val applyOsUpdates: Boolean = false,
    val applyComposeStacks: Boolean = true,
    val applyStandaloneContainers: Boolean = true,
    val pruneDanglingImages: Boolean = false,
    val rescanAfterApply: Boolean = true,
    val targetMode: BatchTargetMode = BatchTargetMode.ALL_PARTICIPATING,
    val targetTags: List<String> = emptyList(),
    val targetServerIds: Set<String> = emptySet(),
    val continueOnError: Boolean = true,
    val maxConcurrency: Int = 1,
    val schedule: UpdateBatchSchedule? = null,
    val lastRunEpochMs: Long? = null,
    val lastRunStatus: String? = null,
    val lastRunSummary: String? = null,
) {
    val hasMutatingSteps: Boolean
        get() = applyOsUpdates || applyComposeStacks || applyStandaloneContainers || pruneDanglingImages

    fun stepLabels(): List<String> = buildList {
        if (scanBeforeApply) add("Scan")
        if (applyOsUpdates) add("OS")
        if (applyComposeStacks) add("Stacks")
        if (applyStandaloneContainers) add("Containers")
        if (pruneDanglingImages) add("Prune")
        if (rescanAfterApply && hasMutatingSteps) add("Rescan")
    }
}

/** Resolves participating servers targeted by [action], preserving server list order. */
fun resolveBatchTargets(
    servers: List<Server>,
    nodeConfigs: Map<String, NodeUpdateConfig>,
    action: UpdateBatchAction,
): List<Server> {
    val participating = servers.filter { (nodeConfigs[it.id]?.enabled ?: true) }
    return when (action.targetMode) {
        BatchTargetMode.ALL_PARTICIPATING -> participating
        BatchTargetMode.BY_TAGS -> if (action.targetTags.isEmpty()) {
            participating
        } else {
            participating.filter { srv -> srv.tags.any { it in action.targetTags } }
        }
        BatchTargetMode.SELECTED_NODES -> participating.filter { it.id in action.targetServerIds }
    }
}

/** Kind of operation captured in [UpdateLogEntry]. */
@Serializable
enum class UpdateLogKind {
    SCAN,
    OS_APPLY,
    STACK_UPDATE,
    CONTAINER_PULL,
    IMAGE_PRUNE,
    BATCH_RUN,
}

/** Execution status of an [UpdateLogEntry]. */
@Serializable
enum class UpdateLogStatus {
    RUNNING,
    SUCCEEDED,
    PARTIAL,
    FAILED,
    CANCELLED,
    TIMEOUT,
    BLOCKED,
}

/** Live and persisted complete log for a single update scan, apply, or batch run. */
@Immutable
@Serializable
data class UpdateLogEntry(
    val id: String,
    val kind: UpdateLogKind,
    val status: UpdateLogStatus,
    val triggerSource: TriggerSource,
    val serverId: String? = null,
    val serverName: String,
    val title: String,
    val summary: String = "",
    val batchId: String? = null,
    val startedEpochMs: Long,
    val finishedEpochMs: Long? = null,
    val durationMs: Long = 0L,
    val exitCode: Int? = null,
    val logText: String = "",
) {
    val isRunning: Boolean get() = status == UpdateLogStatus.RUNNING
}

/** Per-node outcome inside a completed [BatchUpdateRunSummary]. */
@Immutable
data class BatchNodeOutcome(
    val serverId: String,
    val serverName: String,
    val succeeded: Boolean,
    val skippedReason: String? = null,
    val detail: String = "",
)

/** Summary produced by running an [UpdateBatchAction]. */
@Immutable
data class BatchUpdateRunSummary(
    val batchId: String,
    val batchName: String,
    val logId: String,
    val targetCount: Int,
    val succeededCount: Int,
    val failedCount: Int,
    val skippedCount: Int,
    val blockedCount: Int,
    val nodeOutcomes: List<BatchNodeOutcome> = emptyList(),
    val failureMessage: String? = null,
) {
    val hasFailures: Boolean get() = failedCount > 0 || failureMessage != null

    fun toHeadline(): String = when {
        targetCount == 0 -> "$batchName: no participating target nodes"
        failedCount == 0 && blockedCount == 0 ->
            "$batchName: $succeededCount/${targetCount - skippedCount} node(s) succeeded" +
                if (skippedCount > 0) " ($skippedCount skipped)" else ""
        else ->
            "$batchName: $succeededCount ok · $failedCount failed" +
                if (blockedCount > 0) " · $blockedCount blocked" else "" +
                if (skippedCount > 0) " · $skippedCount skipped" else ""
    }
}
