@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.raulshma.grack.feature.overview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.OperationAction
import com.raulshma.grack.core.designsystem.OperationFeedback
import com.raulshma.grack.core.designsystem.OperationFeedbackBanner
import com.raulshma.grack.core.designsystem.OperationFeedbackKind
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.BatchTargetMode
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerUpdateStatus
import com.raulshma.grack.core.model.DistroFamily
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.OsPackageUpdate
import com.raulshma.grack.core.model.OsScanStatus
import com.raulshma.grack.core.model.OsUpdateSection
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateBatchSchedule
import com.raulshma.grack.core.model.UpdateBatchScheduleCadence
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.eligibleContainerUpdateCount
import com.raulshma.grack.core.model.eligibleOsCount
import com.raulshma.grack.core.model.resolveBatchTargets

/**
 * Overview-tab Updates card and its enhanced sheet: per-node update config, participation
 * toggles, pending updates, batch actions + schedules, and live + complete scan/update logs.
 */
@Composable
fun UpdatesCard(
    state: UpdatesUiState,
    onScanNow: () -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = LocalGlassrackDesign.current
    val scanning = state.isScanning || state.busyServerIds.isNotEmpty() || state.runningBatchIds.isNotEmpty()
    val participating = state.participatingServers
    val unscannedCount = participating.count { (state.reports[it.id]?.scannedAtEpochMs ?: 0L) == 0L }
    val showNodeRows = participating.isNotEmpty() && (
        state.hasAnyUpdates ||
            state.hasUnreliableCounts ||
            participating.any { state.rebootRecommended[it.id] == true } ||
            participating.any { srv ->
                val cfg = state.nodeConfig(srv.id)
                val r = state.reports[srv.id] ?: return@any false
                (cfg.includeOsUpdates && (r.os?.status == OsScanStatus.FAILED || r.os?.status == OsScanStatus.STALE)) ||
                    (cfg.includeContainerUpdates && unfinishedContainerText(r) != null)
            }
        )
    val excludedSuffix = if (state.excludedServerCount > 0) " · ${state.excludedServerCount} excluded" else ""
    ExpressiveCard(
        modifier = modifier,
        tonalContainerColor = if (state.hasAnyUpdates) {
            design.statusWarnContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        onClick = onOpenSheet,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    ExpressiveShapeBadge(
                        shape = ExpressiveBadgeShape.SoftBurst,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        size = 34.dp,
                        icon = Icons.Rounded.SystemUpdateAlt,
                    )
                    Column {
                        Text(
                            text = "Updates",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            // A zero is only good news when every participating node could actually be checked.
                            text = when {
                                state.servers.isNotEmpty() && participating.isEmpty() ->
                                    "All ${state.servers.size} nodes excluded from updates"
                                state.hasAnyUpdates ->
                                    "${state.totalOsUpdates} OS · ${state.totalContainerUpdates} containers$excludedSuffix"
                                state.hasUnreliableCounts ->
                                    "No updates found — some nodes could not be checked fully$excludedSuffix"
                                participating.isNotEmpty() && unscannedCount == participating.size ->
                                    "Not scanned yet · ${participating.size} ${if (participating.size == 1) "node" else "nodes"}$excludedSuffix"
                                unscannedCount > 0 ->
                                    "No pending updates · $unscannedCount not scanned$excludedSuffix"
                                else -> "No pending updates found$excludedSuffix"
                            },
                            style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (scanning) {
                    LoadingIndicator(modifier = Modifier.size(26.dp))
                } else {
                    Surface(
                        onClick = onScanNow,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Scan now",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            if (showNodeRows) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    participating.take(3).forEach { server ->
                        val report = state.reports[server.id] ?: return@forEach
                        val cfg = state.nodeConfig(server.id)
                        val reboot = state.rebootRecommended[server.id] == true
                        val osCount = report.eligibleOsCount(cfg)
                        val ctrCount = report.eligibleContainerUpdateCount(cfg)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Dns,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = server.name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (reboot) {
                                RebootRecommendedChip()
                            }
                            Text(
                                text = when {
                                    report.scannedAtEpochMs == 0L -> "not scanned"
                                    cfg.includeOsUpdates && report.os?.status == OsScanStatus.STALE ->
                                        "$osCount+ OS · $ctrCount ctr · stale index"
                                    cfg.includeOsUpdates && report.os?.status == OsScanStatus.FAILED -> "OS scan failed"
                                    else ->
                                        "$osCount OS · $ctrCount ctr" +
                                            if (cfg.includeContainerUpdates && unfinishedContainerText(report) != null) " · check incomplete" else ""
                                },
                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (participating.size > 3) {
                        Text(
                            text = "+ ${participating.size - 3} more nodes",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RebootRecommendedChip() {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.RestartAlt,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "Reboot recommended",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Enhanced Updates sheet with 4 tabs:
 * - Pending: per-node pending OS/container updates + apply actions
 * - Nodes: configure which nodes participate and per-node update rules/exclusions
 * - Batch: configure & run batch update actions and their schedules
 * - Logs: view live and complete logs of scans, applies, and batch runs
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesSheet(
    state: UpdatesUiState,
    onDismiss: () -> Unit,
    onScanNow: () -> Unit,
    onRetryScan: (Server) -> Unit,
    onViewAudit: (Server) -> Unit,
    onApplyOs: (Server) -> Unit,
    onUpdateStack: (Server, projectName: String, workingDir: String?, configFiles: String?) -> Unit,
    onPullContainer: (Server, ContainerInfo) -> Unit,
    onShowAllNodes: () -> Unit = {},
    onSelectTab: (UpdatesSheetTab) -> Unit = {},
    onToggleNodeParticipating: (String, Boolean) -> Unit = { _, _ -> },
    onSetAllNodesParticipating: (Boolean) -> Unit = {},
    onSaveNodeConfig: (Server, NodeUpdateConfig, UpdatePolicy, Boolean, Boolean) -> Unit = { _, _, _, _, _ -> },
    onSaveBatchAction: (UpdateBatchAction) -> Unit = {},
    onDeleteBatchAction: (String) -> Unit = {},
    onToggleBatchEnabled: (UpdateBatchAction, Boolean) -> Unit = { _, _ -> },
    onRunBatchAction: (UpdateBatchAction) -> Unit = {},
    onOpenLogsForServer: (String?) -> Unit = {},
    onSelectLogFilterKind: (UpdatesLogFilterKind) -> Unit = {},
    onSelectLogFilterServer: (String?) -> Unit = {},
    onSelectLog: (String?) -> Unit = {},
    onClearCompletedLogs: () -> Unit = {},
) {
    var editingNodeId by remember { mutableStateOf<String?>(null) }
    var editingBatch by remember { mutableStateOf<UpdateBatchAction?>(null) }
    var creatingBatch by remember { mutableStateOf(false) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExpressiveSectionHeader(
                title = "Updates",
                count = state.totalOsUpdates + state.totalContainerUpdates,
                actionLabel = if (state.isScanning) null else "Scan now",
                onAction = onScanNow,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UpdatesSheetTab.entries.forEach { tab ->
                    val selected = state.activeTab == tab
                    val label = when (tab) {
                        UpdatesSheetTab.LOGS -> if (state.runningLogCount > 0) {
                            "${tab.label} (${state.runningLogCount} live)"
                        } else {
                            tab.label
                        }
                        UpdatesSheetTab.BATCH -> if (state.batchActions.isNotEmpty()) {
                            "${tab.label} (${state.batchActions.size})"
                        } else {
                            tab.label
                        }
                        UpdatesSheetTab.NODES -> "${tab.label} (${state.participatingServers.size}/${state.servers.size})"
                        UpdatesSheetTab.PENDING -> tab.label
                    }
                    Surface(
                        onClick = { onSelectTab(tab) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            when (state.activeTab) {
                UpdatesSheetTab.PENDING -> PendingUpdatesTab(
                    state = state,
                    onShowAllNodes = onShowAllNodes,
                    onOpenNodeConfig = { srv -> editingNodeId = srv.id },
                    onOpenNodesTab = { onSelectTab(UpdatesSheetTab.NODES) },
                    onOpenLogsForServer = { srv -> onOpenLogsForServer(srv.id) },
                    onRetryScan = onRetryScan,
                    onViewAudit = onViewAudit,
                    onApplyOs = onApplyOs,
                    onUpdateStack = onUpdateStack,
                    onPullContainer = onPullContainer,
                )
                UpdatesSheetTab.NODES -> NodesConfigurationTab(
                    state = state,
                    onToggleParticipating = onToggleNodeParticipating,
                    onSetAllParticipating = onSetAllNodesParticipating,
                    onConfigureNode = { srv -> editingNodeId = srv.id },
                )
                UpdatesSheetTab.BATCH -> BatchUpdatesTab(
                    state = state,
                    onNewBatch = { creatingBatch = true },
                    onQuickAddPreset = { preset -> onSaveBatchAction(preset) },
                    onEditBatch = { editingBatch = it },
                    onDeleteBatch = onDeleteBatchAction,
                    onToggleEnabled = onToggleBatchEnabled,
                    onRunBatch = onRunBatchAction,
                    onViewLogs = { onSelectTab(UpdatesSheetTab.LOGS) },
                )
                UpdatesSheetTab.LOGS -> UpdateLogsTab(
                    state = state,
                    onSelectKind = onSelectLogFilterKind,
                    onSelectServer = onSelectLogFilterServer,
                    onSelectLog = { id -> onSelectLog(id) },
                    onClearCompleted = onClearCompletedLogs,
                )
            }

            state.statusBanner?.let { banner ->
                val canRetry = !state.isScanning && state.statusKind in setOf(
                    OperationFeedbackKind.RETRYABLE_FAILURE,
                    OperationFeedbackKind.STALE,
                )
                OperationFeedbackBanner(
                    feedback = OperationFeedback(
                        kind = state.statusKind,
                        message = banner,
                        retry = state.statusRetryLabel?.let { label ->
                            if (canRetry) OperationAction(label, onScanNow) else null
                        },
                    ),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    editingNodeId?.let { id ->
        val srv = state.servers.firstOrNull { it.id == id }
        if (srv != null) {
            NodeUpdateConfigDialog(
                server = srv,
                initialConfig = state.nodeConfig(srv.id),
                report = state.reports[srv.id],
                onSave = { config, policy, autoOs, autoCtr ->
                    onSaveNodeConfig(srv, config, policy, autoOs, autoCtr)
                },
                onDismiss = { editingNodeId = null },
            )
        }
    }

    if (creatingBatch || editingBatch != null) {
        UpdateBatchEditorDialog(
            initial = editingBatch,
            servers = state.servers,
            nodeConfigs = state.preferences.nodeUpdateConfigs,
            onSave = onSaveBatchAction,
            onDismiss = {
                creatingBatch = false
                editingBatch = null
            },
        )
    }

    state.selectedLog?.let { entry ->
        UpdateLogViewerDialog(
            entry = entry,
            onDismiss = { onSelectLog(null) },
        )
    }
}

@Composable
private fun PendingUpdatesTab(
    state: UpdatesUiState,
    onShowAllNodes: () -> Unit,
    onOpenNodeConfig: (Server) -> Unit,
    onOpenNodesTab: () -> Unit,
    onOpenLogsForServer: (Server) -> Unit,
    onRetryScan: (Server) -> Unit,
    onViewAudit: (Server) -> Unit,
    onApplyOs: (Server) -> Unit,
    onUpdateStack: (Server, projectName: String, workingDir: String?, configFiles: String?) -> Unit,
    onPullContainer: (Server, ContainerInfo) -> Unit,
) {
    val shownServers = state.focusedServerId?.let { id -> state.servers.filter { it.id == id } }
        ?: state.servers

    state.focusedServerId?.let { focusId ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Focused on ${state.servers.firstOrNull { it.id == focusId }?.name ?: focusId}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onShowAllNodes) { Text("Show all nodes") }
        }
    }

    if (shownServers.isEmpty()) {
        Text(
            text = "Add a node to scan for updates.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (state.focusedServerId == null && state.participatingServers.isEmpty()) {
        ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "All ${state.servers.size} node(s) are currently excluded from updates.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FilledTonalButton(onClick = onOpenNodesTab, shape = RoundedCornerShape(999.dp)) {
                    Text("Configure Participating Nodes")
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(400.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(shownServers, key = { it.id }) { server ->
                val report = state.reports[server.id]
                val config = state.nodeConfig(server.id)
                val health = state.serverHealth[server.id]
                val busy = server.id in state.busyServerIds
                val reachable = health == ServerHealth.ONLINE || health == ServerHealth.WARNING
                NodeUpdatesSection(
                    server = server,
                    config = config,
                    report = report,
                    reachable = reachable,
                    busy = busy,
                    rebootRecommended = state.rebootRecommended[server.id] == true,
                    onConfigure = { onOpenNodeConfig(server) },
                    onOpenLogs = { onOpenLogsForServer(server) },
                    onRetryScan = { onRetryScan(server) },
                    onViewAudit = { onViewAudit(server) },
                    onApplyOs = { onApplyOs(server) },
                    onUpdateStack = { project, dir, files -> onUpdateStack(server, project, dir, files) },
                    onPullContainer = { container -> onPullContainer(server, container) },
                )
            }
        }
    }
}

@Composable
private fun NodesConfigurationTab(
    state: UpdatesUiState,
    onToggleParticipating: (String, Boolean) -> Unit,
    onSetAllParticipating: (Boolean) -> Unit,
    onConfigureNode: (Server) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${state.participatingServers.size} of ${state.servers.size} participating",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { onSetAllParticipating(true) },
                    enabled = state.excludedServerCount > 0,
                ) { Text("Enable all") }
                TextButton(
                    onClick = { onSetAllParticipating(false) },
                    enabled = state.participatingServers.isNotEmpty(),
                ) { Text("Disable all") }
            }
        }

        if (state.servers.isEmpty()) {
            Text(
                text = "Add a node in Servers to configure updates.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.servers, key = { it.id }) { server ->
                    val cfg = state.nodeConfig(server.id)
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = server.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val policyText = if (server.updatePolicy == UpdatePolicy.AUTO) "AUTO (Daily)" else "Manual"
                                Text(
                                    text = "${cfg.summaryLabel()} · $policyText",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onConfigureNode(server) }) {
                                Icon(Icons.Rounded.Tune, contentDescription = "Configure ${server.name}")
                            }
                            Switch(
                                checked = cfg.enabled,
                                onCheckedChange = { onToggleParticipating(server.id, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchUpdatesTab(
    state: UpdatesUiState,
    onNewBatch: () -> Unit,
    onQuickAddPreset: (UpdateBatchAction) -> Unit,
    onEditBatch: (UpdateBatchAction) -> Unit,
    onDeleteBatch: (String) -> Unit,
    onToggleEnabled: (UpdateBatchAction, Boolean) -> Unit,
    onRunBatch: (UpdateBatchAction) -> Unit,
    onViewLogs: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Batch Actions & Schedules",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            FilledTonalButton(
                onClick = onNewBatch,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("New Batch")
            }
        }

        if (state.batchActions.isEmpty()) {
            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Create reusable batch update actions and schedules across your participating nodes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onQuickAddPreset(
                                    UpdateBatchAction(
                                        id = "batch-containers-${currentTimeEpochMs()}",
                                        name = "Container Update Wave",
                                        scanBeforeApply = true,
                                        applyOsUpdates = false,
                                        applyComposeStacks = true,
                                        applyStandaloneContainers = true,
                                        pruneDanglingImages = true,
                                        rescanAfterApply = true,
                                        targetMode = BatchTargetMode.ALL_PARTICIPATING,
                                    ),
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("+ Container Wave") }
                        FilledTonalButton(
                            onClick = {
                                onQuickAddPreset(
                                    UpdateBatchAction(
                                        id = "batch-full-${currentTimeEpochMs()}",
                                        name = "Full Cluster Patch",
                                        scanBeforeApply = true,
                                        applyOsUpdates = true,
                                        applyComposeStacks = true,
                                        applyStandaloneContainers = true,
                                        rescanAfterApply = true,
                                        targetMode = BatchTargetMode.ALL_PARTICIPATING,
                                        schedule = UpdateBatchSchedule(
                                            cadence = UpdateBatchScheduleCadence.WEEKLY,
                                            weekdayIso = 7,
                                            hourOfDay = 3,
                                            minuteOfHour = 0,
                                        ),
                                        enabled = false,
                                    ),
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                        ) { Text("+ Full Weekly Patch") }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.batchActions, key = { it.id }) { batch ->
                    val running = batch.id in state.runningBatchIds
                    val targets = resolveBatchTargets(state.servers, state.preferences.nodeUpdateConfigs, batch)
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = batch.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${batch.stepLabels().joinToString(" → ")} · ${targets.size} node(s)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (batch.schedule != null) {
                                    Switch(
                                        checked = batch.enabled,
                                        onCheckedChange = { onToggleEnabled(batch, it) },
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (batch.schedule != null && batch.enabled) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (batch.schedule != null && batch.enabled) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(12.dp))
                                        Text(
                                            text = batch.schedule?.let {
                                                if (batch.enabled) it.displayLabel() else "${it.displayLabel()} (paused)"
                                            } ?: "Manual only",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                                Text(
                                    text = if (batch.maxConcurrency <= 1) "Sequential" else "${batch.maxConcurrency}x parallel",
                                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            batch.lastRunSummary?.let { lastSummary ->
                                Text(
                                    text = "Last: $lastSummary",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = { onRunBatch(batch) },
                                    enabled = !running,
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    if (running) {
                                        LoadingIndicator(modifier = Modifier.size(16.dp))
                                    } else {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (running) "Running..." else "Run now")
                                }
                                TextButton(onClick = { onEditBatch(batch) }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Edit")
                                }
                                TextButton(onClick = onViewLogs) {
                                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Logs")
                                }
                                IconButton(onClick = { onDeleteBatch(batch.id) }, enabled = !running) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete batch")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeUpdatesSection(
    server: Server,
    config: NodeUpdateConfig,
    report: NodeUpdateReport?,
    reachable: Boolean,
    busy: Boolean,
    rebootRecommended: Boolean,
    onConfigure: () -> Unit,
    onOpenLogs: () -> Unit,
    onRetryScan: () -> Unit,
    onViewAudit: () -> Unit,
    onApplyOs: () -> Unit,
    onUpdateStack: (project: String, workingDir: String?, configFiles: String?) -> Unit,
    onPullContainer: (ContainerInfo) -> Unit,
) {
    val design = LocalGlassrackDesign.current
    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = config.summaryLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = report?.let { r ->
                        if (r.scannedAtEpochMs == 0L) {
                            "never scanned"
                        } else {
                            Formatters.formatWidgetAge(r.scannedAtEpochMs, currentTimeEpochMs())
                        }
                    } ?: "never scanned",
                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilledTonalButton(
                    onClick = onRetryScan,
                    enabled = !busy,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Retry scan")
                }
                TextButton(onClick = onConfigure, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Configure")
                }
                TextButton(onClick = onOpenLogs, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Logs")
                }
                TextButton(onClick = onViewAudit, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("View audit")
                }
            }

            if (!config.enabled) {
                Text(
                    text = "This node is excluded from updates. Tap Configure to re-enable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (busy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoadingIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        text = "Working...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (report == null || report.scannedAtEpochMs == 0L) {
                Text(
                    text = "Tap \"Scan now\" to check this node.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val eligibleOs = config.eligibleOsPackages(report.os?.packages.orEmpty())
                val excludedOsCount = (report.os?.packages?.size ?: 0) - eligibleOs.size
                if (!config.includeOsUpdates) {
                    SectionLine("OS packages: disabled in node configuration")
                } else {
                    report.os?.let { os ->
                        when (os.status) {
                            OsScanStatus.OK -> {
                                val exclNote = if (excludedOsCount > 0) " ($excludedOsCount excluded)" else ""
                                SectionLine(
                                    if (eligibleOs.isEmpty()) {
                                        "OS packages (${familyLabel(os.family)}): up to date$exclNote"
                                    } else {
                                        "OS packages (${familyLabel(os.family)}): ${eligibleOs.size} pending$exclNote"
                                    },
                                )
                                OsPackageList(eligibleOs)
                            }
                            OsScanStatus.STALE -> {
                                SectionLine(
                                    "OS packages (${familyLabel(os.family)}): ${eligibleOs.size}+ pending — index not refreshed",
                                )
                                OsPackageList(eligibleOs)
                                Text(
                                    text = os.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            OsScanStatus.UNSUPPORTED -> SectionLine("OS updates: unsupported (${os.detail})")
                            OsScanStatus.FAILED -> SectionLine("OS scan failed (${os.detail})")
                            OsScanStatus.DISABLED -> SectionLine("OS updates: disabled in node configuration")
                        }
                    }
                }

                val containerUpdates = config.eligibleContainers(report.containers).filter {
                    it.status == ContainerUpdateStatus.UPDATE_AVAILABLE
                }
                val excludedContainerUpdates = report.containers.count {
                    it.status == ContainerUpdateStatus.UPDATE_AVAILABLE && !config.isContainerEligible(it)
                }
                if (!config.includeContainerUpdates) {
                    SectionLine("Containers: disabled in node configuration")
                } else {
                    val tally = report.containerTally
                    val containerParts = listOfNotNull(
                        containerUpdates.size.takeIf { it > 0 }?.let { "$it with updates" },
                        tally.upToDate.takeIf { it > 0 }?.let { "$it up to date" },
                        tally.pinnedOrLocal.takeIf { it > 0 }?.let { "$it pinned or local" },
                        tally.undetermined.takeIf { it > 0 }?.let { "$it undetermined" },
                        excludedContainerUpdates.takeIf { it > 0 }?.let { "$it excluded" },
                    )
                    if (report.containers.isEmpty()) {
                        SectionLine("Containers: nothing to check on this node")
                    } else {
                        SectionLine(
                            "Containers: " + containerParts.joinToString(" · ").ifBlank { "no eligible updates" },
                        )
                        unfinishedContainerText(report)?.let { reason ->
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        containerUpdates.forEach { entry ->
                            Text(
                                text = "· ${entry.containerName} (${entry.image})",
                                style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (rebootRecommended) {
                        RebootRecommendedChip()
                    }
                    val os = report.os
                    val osPending = config.includeOsUpdates &&
                        os != null &&
                        (os.status == OsScanStatus.OK || os.status == OsScanStatus.STALE) &&
                        eligibleOs.isNotEmpty()
                    if (osPending && reachable) {
                        FilledTonalButton(
                            onClick = onApplyOs,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Apply OS updates")
                        }
                    }
                    containerUpdates
                        .filter { !it.composeProject.isNullOrBlank() }
                        .groupBy { it.composeProject!! }
                        .forEach { (project, entries) ->
                            val dir = entries.firstNotNullOfOrNull { it.composeWorkingDir }
                            val files = entries.firstNotNullOfOrNull { it.composeConfigFiles }
                            FilledTonalButton(
                                onClick = { onUpdateStack(project, dir, files) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.ViewInAr, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Update stack: $project")
                            }
                        }
                    containerUpdates
                        .filter { it.composeProject.isNullOrBlank() }
                        .forEach { entry ->
                            FilledTonalButton(
                                onClick = {
                                    onPullContainer(
                                        ContainerInfo(
                                            id = entry.containerName,
                                            shortId = entry.containerName,
                                            name = entry.containerName,
                                            image = entry.image,
                                        ),
                                    )
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pull ${entry.containerName}")
                            }
                        }
                }
                if (!reachable) {
                    Text(
                        text = "Node is offline; apply actions are unavailable.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The first [OS_PACKAGES_SHOWN] pending packages of a section, then a "+ N more" line. */
@Composable
private fun OsPackageList(packages: List<OsPackageUpdate>) {
    val design = LocalGlassrackDesign.current
    packages.take(OS_PACKAGES_SHOWN).forEach { pkg ->
        Text(
            text = "· ${pkg.packageName} ${pkg.currentVersion.orEmpty()} → ${pkg.candidateVersion.orEmpty()}",
            style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
    if (packages.size > OS_PACKAGES_SHOWN) {
        Text(
            text = "+ ${packages.size - OS_PACKAGES_SHOWN} more packages",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private const val OS_PACKAGES_SHOWN = 6

@Composable
private fun SectionLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Short package-manager label for the OS section header. */
private fun familyLabel(family: DistroFamily): String = when (family) {
    DistroFamily.DEBIAN -> "apt"
    DistroFamily.RHEL -> "dnf"
    DistroFamily.ARCH -> "pacman"
    DistroFamily.ALPINE -> "apk"
    DistroFamily.UNSUPPORTED -> "unknown"
}
