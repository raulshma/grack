package com.raulshma.grack.feature.overview

import com.raulshma.grack.core.model.ActiveJob
import com.raulshma.grack.core.model.AppAlert
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.CustomProbeDefinition
import com.raulshma.grack.core.model.DashboardProfile
import com.raulshma.grack.core.model.DashboardTile
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MetricKind
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.TileType
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase 8 combine split: the 14-flow monolithic combine in [OverviewViewModel] was replaced
 * by four staged combines whose reductions are the pure functions under test here. The
 * equivalence contract: for identical inputs the staged reductions compose to exactly the
 * same [OverviewUiState] the single combine used to produce, field for field.
 */
class OverviewStateReducerTest {

    private val dashboards = listOf(
        DashboardProfile(id = "dash-main", title = "Main Rack", sortOrder = 0),
        DashboardProfile(id = "dash-second", title = "Second", sortOrder = 1),
    )

    private val tiles = listOf(
        DashboardTile(
            id = "tile-1",
            dashboardId = "dash-main",
            serverId = "srv-1",
            tileType = TileType.SINGLE_METRIC,
            titleOverride = "",
            spanX = 1,
            spanY = 1,
            positionIndex = 1,
        ),
        DashboardTile(
            id = "tile-0",
            dashboardId = "dash-main",
            serverId = "srv-1",
            tileType = TileType.SINGLE_METRIC,
            titleOverride = "",
            spanX = 2,
            spanY = 1,
            positionIndex = 0,
        ),
        DashboardTile(
            id = "tile-other",
            dashboardId = "dash-second",
            serverId = null,
            tileType = TileType.SINGLE_METRIC,
            titleOverride = "",
            spanX = 1,
            spanY = 1,
            positionIndex = 0,
        ),
    )

    private val servers = mapOf(
        "srv-1" to ServerRuntimeState(
            server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5"),
        ),
    )

    private val jobs = listOf(
        ActiveJob(
            id = "job-1",
            serverId = "srv-1",
            serverName = "node-a",
            title = "Container Stop: web",
            commandPreview = "docker stop web",
            phase = JobPhase.RUNNING,
            startedEpochMs = 1_000L,
        ),
    )

    private val alerts = listOf(
        AppAlert(
            id = "rule-1-srv-1",
            ruleId = "rule-1",
            serverId = "srv-1",
            serverName = "node-a",
            message = "CPU high",
            timestampEpochMs = 2_000L,
        ),
    )

    private val prefs = UserPreferences(safeReadOnlyMode = true)

    private val pending = PendingTileContainerAction(
        server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5"),
        containerName = "web",
        action = ContainerAction.STOP,
    )

    @Test
    fun dashboardAndTileTitlesAreStoredInOneNormalizedForm() {
        assertEquals("Main Rack", normalizeDashboardTitle("  Main Rack \n"))
        assertEquals("", normalizeDashboardTitle(" \t "))
    }

    @Test
    fun tilesWithEqualPositionsKeepAStableOrder() {
        val a = tiles[0].copy(id = "tile-a", positionIndex = 0)
        val b = tiles[1].copy(id = "tile-b", positionIndex = 0)
        assertEquals(
            listOf("tile-a", "tile-b"),
            resolveDashboardContent(dashboards, listOf(b, a), "dash-main").tiles.map { it.id },
        )
        assertEquals(
            listOf("tile-a", "tile-b"),
            resolveDashboardContent(dashboards, listOf(a, b), "dash-main").tiles.map { it.id },
        )
    }

    @Test
    fun anEmptyRackIsNotReportedAsUnknownTelemetry() {
        assertEquals("No nodes yet", clusterHeroHeadline(0, 0, 0, 0))
        assertEquals("Telemetry Unknown", clusterHeroHeadline(2, 2, 0, 0))
        assertEquals("2 Nodes Reporting Unknown", clusterHeroHeadline(3, 2, 0, 0))
        assertEquals("Cluster Healthy", clusterHeroHeadline(3, 0, 0, 0))
        assertEquals("1 Node Needs Attention", clusterHeroHeadline(3, 0, 1, 0))
        assertEquals("2 Active Alerts", clusterHeroHeadline(3, 0, 0, 2))
        assertEquals("Unknown", pinnedContainerStatus(PinnedContainerSnapshot(error = "  "), 1_000L))
    }

    @Test
    fun pinnedKeysBelongToExactlyOneServer() {
        assertEquals("srv-1:web", pinnedContainerKey("srv-1", "web"))
        assertTrue(isPinnedKeyForServer(pinnedContainerKey("srv-1", "web"), "srv-1"))
        assertFalse(isPinnedKeyForServer(pinnedContainerKey("srv-11", "web"), "srv-1"))
        assertFalse(isPinnedKeyForServer("srv-1", "srv-1"))
    }

    @Test
    fun aRunningWaveAlreadyReportsItsFailuresAndLiveNodes() {
        val progress = ClusterPollProgress(
            total = 4,
            completed = 2,
            nodes = mapOf(
                "a" to NodePollProgress("a", "a", PollStage.FAILED),
                "b" to NodePollProgress("b", "b", PollStage.SUCCEEDED),
            ),
        )
        assertTrue(progress.isRunning)
        assertEquals("2/4 nodes refreshed · 1 failed so far", pollResultSummary(progress))

        val summary = summarizeClusterFreshness(
            mapOf(
                "a" to ServerRuntimeState(server = Server(id = "a", name = "a", primaryHost = "10.0.0.1")),
                "b" to ServerRuntimeState(server = Server(id = "b", name = "b", primaryHost = "10.0.0.2")),
            ),
            mapOf(
                "a" to NodeFreshnessState(NodeFreshness.LIVE),
                "b" to NodeFreshnessState(NodeFreshness.STALE),
            ),
        )
        assertEquals(1, summary.liveCount)
        assertEquals("1 live · 1 stale", summary.summaryText(2))
    }

    @Test
    fun theJobsPillCountsQueuedWorkAsLive() {
        assertEquals(
            1,
            countInProgressJobs(listOf(jobs.first().copy(phase = JobPhase.QUEUED))),
        )
        assertEquals(
            0,
            countInProgressJobs(listOf(jobs.first().copy(phase = JobPhase.SUCCEEDED))),
        )
    }

    @Test
    fun activeJobsSummarySeparatesLiveWorkFromOutcomes() {
        assertEquals("No active jobs", activeJobsSummary(emptyList()))
        assertEquals("2 in progress", activeJobsSummary(jobs + jobs.map { it.copy(id = "job-2", phase = JobPhase.QUEUED) }))
        assertEquals(
            "1 in progress · 1 failed · 1 cancelled · 1 succeeded",
            activeJobsSummary(
                listOf(
                    jobs.first(),
                    jobs.first().copy(id = "job-2", phase = JobPhase.FAILED),
                    jobs.first().copy(id = "job-3", phase = JobPhase.CANCELLED),
                    jobs.first().copy(id = "job-4", phase = JobPhase.SUCCEEDED),
                ),
            ),
        )
    }

    @Test
    fun stageOneResolvesTheRequestedDashboardAndItsSortedTiles() {
        val content = resolveDashboardContent(dashboards, tiles, "dash-second")

        assertEquals("dash-second", content.selectedDashboardId)
        assertEquals(listOf("dash-main", "dash-second"), content.dashboards.map { it.id })
        assertEquals(listOf("tile-other"), content.tiles.map { it.id })
    }

    @Test
    fun stageOneSortsTilesByPositionIndex() {
        val content = resolveDashboardContent(dashboards, tiles, "dash-main")

        assertEquals(listOf("tile-0", "tile-1"), content.tiles.map { it.id })
    }

    @Test
    fun stageOneFallsBackToTheFirstDashboardForAnUnknownId() {
        val content = resolveDashboardContent(dashboards, tiles, "dash-missing")

        assertEquals("dash-main", content.selectedDashboardId)
        assertEquals(listOf("tile-0", "tile-1"), content.tiles.map { it.id })
    }

    @Test
    fun stageOneWithNoDashboardsYieldsTheDefaultId() {
        // Behavior preserved from the single combine: tiles are filtered by the effective
        // dashboard id ("dash-main" here) even when no dashboard rows exist yet.
        val content = resolveDashboardContent(emptyList(), tiles, "dash-missing")

        assertEquals("dash-main", content.selectedDashboardId)
        assertEquals(listOf("tile-0", "tile-1"), content.tiles.map { it.id })
    }

    @Test
    fun stagedAssemblyEqualsTheDirectOverviewUiStateConstruction() {
        val content = resolveDashboardContent(dashboards, tiles, "dash-main")
        val environment = OverviewEnvironment(
            servers = servers,
            activeJobs = jobs,
            alerts = alerts,
            preferences = prefs,
        )
        val flags = OverviewEditorFlags(
            isEditMode = true,
            showTilePicker = true,
            showNewDashboardDialog = false,
            showActiveJobsSheet = true,
        )
        val transient = OverviewEditorTransient(
            pinnedContainerStates = mapOf(
                "srv-1:web" to PinnedContainerSnapshot(
                    container = ContainerInfo(id = "abc", shortId = "abc", name = "web", image = "nginx"),
                    refreshedAtEpochMs = 1_000L,
                ),
            ),
            pollProgress = ClusterPollProgress(total = 1, completed = 1, nodes = mapOf("srv-1" to NodePollProgress("srv-1", "node-a", PollStage.SUCCEEDED))),
            refreshingPinnedServerIds = setOf("srv-1"),
            pendingDeletion = DashboardDeletion(dashboards.first(), tiles.take(1), emptyMap()),
            retryingJobIds = setOf("job-1"),
            statusBanner = "web: Stop (exit 0)",
            pendingTileContainerAction = pending,
        )

        // The reference shape the old single combine produced for the same inputs.
        val expected = OverviewUiState(
            dashboards = dashboards,
            selectedDashboardId = "dash-main",
            tiles = tiles.filter { it.dashboardId == "dash-main" }.sortedBy { it.positionIndex },
            servers = servers,
            activeJobs = jobs,
            alerts = alerts,
            preferences = prefs,
            isEditMode = true,
            showTilePicker = true,
            showNewDashboardDialog = false,
            showActiveJobsSheet = true,
            pinnedContainerStates = transient.pinnedContainerStates,
            pollProgress = transient.pollProgress,
            refreshingPinnedServerIds = transient.refreshingPinnedServerIds,
            pendingDeletion = transient.pendingDeletion,
            retryingJobIds = transient.retryingJobIds,
            statusBanner = "web: Stop (exit 0)",
            pendingTileContainerAction = pending,
        )

        assertEquals(expected, assembleOverviewUiState(content, environment, flags, transient))
    }

    @Test
    fun missingTelemetryIsUnknownAndFailedRefreshRetainsStaleAge() {
        val server = servers.getValue("srv-1").server
        val metric = MetricSnapshot(serverId = server.id, timestampEpochMs = 10_000L, cpuPct = 12f)
        val unknown = ServerRuntimeState(server = server)
        val stale = unknown.copy(
            health = ServerHealth.OFFLINE,
            latestMetric = metric,
            lastError = "connection dropped",
        )

        assertEquals(TelemetryFreshness.UNKNOWN, telemetryFreshness(unknown))
        assertEquals("Unknown", telemetryStatusLabel(unknown, 10_000L + 300_000L))
        assertEquals(TelemetryFreshness.STALE, telemetryFreshness(stale))
        assertEquals("Stale · Updated 5m ago", telemetryStatusLabel(stale, 10_000L + 300_000L))
        MetricKind.entries.forEach { kind ->
            assertEquals("Unknown", formatMetricValue(kind, null, server, UserPreferences()), kind.name)
        }
    }

    @Test
    fun pinnedLastGoodDataIsStaleWithAgeAndUnknownHasNoFakeContainer() {
        val container = ContainerInfo(id = "abc", shortId = "abc", name = "web", image = "nginx")
        val snapshot = PinnedContainerSnapshot(container, refreshedAtEpochMs = 1_000L, isStale = true)

        assertEquals("Stale · Updated 2m ago", pinnedContainerStatus(snapshot, 121_000L))
        assertEquals("Unknown", pinnedContainerStatus(null, 121_000L))
        assertEquals("connection failed", pinnedContainerStatus(PinnedContainerSnapshot(error = "connection failed"), 121_000L))
    }

    @Test
    fun tileValidationAndOwnedProbeCleanupAreConservative() {
        assertEquals(
            "Choose an available target server",
            tileValidationError(TileType.COMPOSITE_NODE, null, setOf("srv-1"), null, null),
        )
        assertEquals(
            "Enter the container name",
            tileValidationError(TileType.PINNED_CONTAINER, "srv-1", setOf("srv-1"), " ", null),
        )
        assertEquals(
            "Enter the shell command",
            tileValidationError(TileType.CUSTOM_COMMAND, "srv-1", setOf("srv-1"), null, ""),
        )
        assertNull(tileValidationError(TileType.CLUSTER_AGGREGATE, null, emptySet(), null, null))

        val tile = DashboardTile(
            id = "tile-custom",
            dashboardId = "dash-main",
            serverId = "srv-1",
            tileType = TileType.CUSTOM_COMMAND,
            customCommand = "uptime",
        )
        val owned = CustomProbeDefinition(customProbeIdForTile(tile.id), "Custom Probe", "uptime")
        val unrelated = CustomProbeDefinition("custom_user", "Mine", "df -h")
        val server = servers.getValue("srv-1").server.copy(customProbes = listOf(owned, unrelated))
        assertEquals(listOf(unrelated), removeOwnedCustomProbe(server, tile)?.customProbes)
        assertNull(removeOwnedCustomProbe(server, tile.copy(customCommand = "uptime; edited")))
    }

    @Test
    fun pollSummaryDistinguishesPartialAndFailedResults() {
        val nodes = listOf(
            NodePollProgress("a", "a", PollStage.SUCCEEDED),
            NodePollProgress("b", "b", PollStage.PARTIAL, "container runtime unavailable"),
            NodePollProgress("c", "c", PollStage.FAILED, "offline"),
        ).associateBy { it.serverId }
        val progress = ClusterPollProgress(total = 3, completed = 3, nodes = nodes)

        assertFalse(progress.isRunning)
        assertEquals(1, progress.succeededCount)
        assertEquals(1, progress.partialCount)
        assertEquals(1, progress.failedCount)
        assertEquals("1/3 nodes refreshed · 1 failed · 1 partial", pollResultSummary(progress))
    }

    @Test
    fun jobRecoveryCorrelatesAuditAndRetriesOnlyDefinitiveIdempotentFailures() {
        val job = ActiveJob(
            id = "job-1",
            serverId = "srv-1",
            serverName = "node-a",
            title = "Container Start: web",
            commandPreview = "docker start web",
            phase = JobPhase.FAILED,
            startedEpochMs = 1_000L,
            elapsedMs = 500L,
            exitCode = 1,
        )
        val audit = AuditEntry(
            id = "aud-1",
            timestampEpochMs = 1_400L,
            serverId = "srv-1",
            serverNameSnapshot = "node-a",
            category = com.raulshma.grack.core.model.AuditCategory.CONTAINER,
            actionTitle = job.title,
            commandSanitized = job.commandPreview,
            triggerSource = TriggerSource.UI,
            outcome = AuditOutcome.FAILED,
            exitCode = 1,
            durationMs = 500L,
        )

        assertEquals(audit, findAuditEntryForJob(job, listOf(audit)))
        assertEquals(ContainerAction.START, retryContainerAction(job))
        assertEquals(ContainerAction.RESTART, retryContainerAction(job.copy(title = "Container Restart: web", commandPreview = "docker restart web")))
        assertEquals(ContainerAction.STOP, retryContainerAction(job.copy(title = "Container Stop: web", commandPreview = "docker stop web")))
        assertNull(retryContainerAction(job.copy(exitCode = -1)))
        assertNull(retryContainerAction(job.copy(phase = JobPhase.CANCELLED)))
        assertNull(retryContainerAction(job.copy(title = "Container Remove: web", commandPreview = "docker rm -f web")))
        assertNull(retryContainerAction(job.copy(title = "Run backup", commandPreview = "bash backup.sh")))
        assertNull(retryContainerAction(job.copy(phase = JobPhase.RUNNING, exitCode = null)))
    }

    @Test
    fun clusterFreshnessCountsEveryNodeAndNeverCallsAnUnreportedNodeLive() {
        val node = { id: String, health: ServerHealth -> ServerRuntimeState(server = Server(id = id, name = id, primaryHost = "10.0.0.1"), health = health) }
        val servers = mapOf(
            "a" to node("a", ServerHealth.ONLINE),
            "b" to node("b", ServerHealth.ONLINE),
            "c" to node("c", ServerHealth.OFFLINE),
            "d" to node("d", ServerHealth.UNKNOWN),
            "e" to node("e", ServerHealth.ONLINE),
        )
        val freshness = mapOf(
            "a" to NodeFreshnessState(status = NodeFreshness.LIVE),
            "b" to NodeFreshnessState(status = NodeFreshness.CACHED),
            "c" to NodeFreshnessState(status = NodeFreshness.OFFLINE),
            "d" to NodeFreshnessState(status = NodeFreshness.PAUSED),
            // "e" has no entry: it must be reported unknown, not silently live.
        )
        val summary = summarizeClusterFreshness(servers, freshness)
        assertEquals(0, summary.staleCount)
        assertEquals(1, summary.cachedCount)
        assertEquals(1, summary.pausedCount)
        assertEquals(1, summary.offlineCount)
        assertEquals(1, summary.unknownCount)
        assertEquals(1, summary.needsAttentionCount)
        assertEquals("1 live · 1 cached · 1 paused · 1 offline · 1 unknown", summary.summaryText(5))
        assertEquals("All nodes current", ClusterFreshnessSummary(0, 0, 0, 0, 0).summaryText(5))
        assertEquals("No nodes to report on", summarizeClusterFreshness(emptyMap(), emptyMap()).summaryText(0))
    }

    @Test
    fun retryTargetRequiresTheTitleAndCommandToNameTheSameContainer() {
        val job = ActiveJob(
            id = "job-1",
            serverId = "srv-1",
            serverName = "node-a",
            title = "Container Stop: web",
            commandPreview = "docker stop web",
            phase = JobPhase.FAILED,
            startedEpochMs = 1_000L,
            exitCode = 1,
        )
        assertEquals(RetryActionTarget(ContainerAction.STOP, "web"), resolveRetryTarget(job))
        assertNull(resolveRetryTarget(job.copy(commandPreview = "docker stop db")))
        assertNull(resolveRetryTarget(job.copy(commandPreview = "docker stop web extra")))
        assertEquals(RetryActionTarget(ContainerAction.STOP, "web"), resolveRetryTarget(job.copy(commandPreview = "podman stop web")))
        assertNull(resolveRetryTarget(job.copy(title = "Container Stop: web", commandPreview = "docker restart web")))
    }

    @Test
    fun auditCorrelationRejectsDistantAndRefusedRows() {
        val job = ActiveJob(
            id = "job-2",
            serverId = "srv-1",
            serverName = "node-a",
            title = "Container Start: web",
            commandPreview = "docker start web",
            phase = JobPhase.FAILED,
            startedEpochMs = 1_000L,
            elapsedMs = 500L,
            exitCode = 1,
        )
        fun audit(id: String, at: Long, outcome: AuditOutcome) = AuditEntry(
            id = id,
            timestampEpochMs = at,
            serverId = "srv-1",
            serverNameSnapshot = "node-a",
            category = com.raulshma.grack.core.model.AuditCategory.CONTAINER,
            actionTitle = job.title,
            commandSanitized = job.commandPreview,
            triggerSource = TriggerSource.UI,
            outcome = outcome,
            durationMs = 500L,
        )
        val near = audit("near", 1_400L, AuditOutcome.FAILED)
        val far = audit("far", 900_000L, AuditOutcome.FAILED)
        val refused = audit("refused", 1_400L, AuditOutcome.BLOCKED)

        assertEquals(near, findAuditEntryForJob(job, listOf(far, refused, near)))
        assertNull(findAuditEntryForJob(job, listOf(far, refused)))
        assertEquals(far, findAuditEntryForJob(job, listOf(far, refused), maxSkewMs = 1_000_000L))
    }

    @Test
    fun throughputShowsBothDirectionsAndLoadShowsAllThreeWindows() {
        val metric = MetricSnapshot(
            serverId = "srv-1",
            timestampEpochMs = 1_000L,
            netRxBps = 1_000_000L,
            netTxBps = 125_000_000L,
            load1m = 0.123456f,
            load5m = 1.5f,
            load15m = 2.0f,
        )
        assertEquals("↓ 8.0 Mbps · ↑ 1.0 Gbps", formatNetworkThroughput(metric))
        assertEquals("1m 0.12 · 5m 1.5 · 15m 2.0", formatLoadAverage(metric))
        assertEquals(
            "↓ 0 bps · ↑ 0 bps",
            formatNetworkThroughput(metric.copy(netRxBps = 0L, netTxBps = 0L)),
        )
        assertEquals(
            "↓ 8.0 Mbps · ↑ 1.0 Gbps",
            formatMetricValue(MetricKind.NET_THROUGHPUT, metric, null, UserPreferences()),
        )
        assertEquals(
            "1m 0.12 · 5m 1.5 · 15m 2.0",
            formatMetricValue(MetricKind.LOAD_AVG, metric, null, UserPreferences()),
        )
    }

    @Test
    fun assemblyOfAllDefaultsEqualsTheBareOverviewUiState() {
        assertEquals(
            OverviewUiState(),
            assembleOverviewUiState(
                resolveDashboardContent(emptyList(), emptyList(), "dash-main"),
                OverviewEnvironment(),
                OverviewEditorFlags(),
                OverviewEditorTransient(),
            ),
        )
    }
}
