package com.raulshma.grack.feature.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ActiveJobsPill
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveHeroCard
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ExpressiveSegmentedPillGroup
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.NavigationMenuButton
import com.raulshma.grack.core.designsystem.SafeModeBadge
import com.raulshma.grack.core.designsystem.StatusBeacon
import com.raulshma.grack.core.designsystem.VicoSparkline
import com.raulshma.grack.core.designsystem.WavyHeroGauge
import com.raulshma.grack.core.designsystem.WavyMetricBar
import com.raulshma.grack.core.designsystem.WindowWidths
import com.raulshma.grack.core.designsystem.expressiveHorizontalGroupShape
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.ActiveJob
import com.raulshma.grack.core.model.AppAlert
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerState
import com.raulshma.grack.core.model.ComposeStack
import com.raulshma.grack.core.model.DashboardTile
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MetricKind
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.TileType
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import org.koin.compose.viewmodel.koinViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

internal const val OverviewPullToRefreshTag = "overview-pull-to-refresh"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
fun OverviewScreen(
    onOpenServerDetail: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
    // Quick SSH targets an explicit node chooser, never the first node in the map.
    onQuickSsh: () -> Unit = {},
    onAddNode: () -> Unit = {},
    onOpenAudit: (String) -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    /** Memory-only intent from a node's action launcher; never saved into navigation state. */
    focusUpdatesServerId: String? = null,
    onConsumeUpdatesFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: OverviewViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val design = LocalGlassrackDesign.current
    val updatesViewModel: UpdatesViewModel = koinViewModel()
    val updatesState by updatesViewModel.uiState.collectAsState()
    DisposableEffect(viewModel, updatesViewModel) {
        onDispose {
            viewModel.cancelPendingTileAction()
            updatesViewModel.cancelPendingActions()
        }
    }
    LaunchedEffect(focusUpdatesServerId) {
        if (!focusUpdatesServerId.isNullOrBlank()) {
            updatesViewModel.setShowSheet(true, focusUpdatesServerId)
            onConsumeUpdatesFocus()
        }
    }
    val gridState = rememberLazyGridState()
    val hasHeroCard by rememberUpdatedState(state.servers.isNotEmpty())
    val reorderableState = rememberReorderableLazyGridState(gridState) { from, to ->
        // Fixed grid items ahead of the tiles: the hero card plus the Updates card.
        val offset = if (hasHeroCard) 2 else 0
        val fromIdx = from.index - offset
        val toIdx = to.index - offset
        if (fromIdx >= 0 && toIdx >= 0) {
            viewModel.moveTile(fromIdx, toIdx)
        }
    }

    var showAlertsSheet by remember { mutableStateOf(false) }
    BackHandler(enabled = state.isEditMode) {
        viewModel.toggleEditMode()
    }

    val runningJobsCount = countInProgressJobs(state.activeJobs)
    val onlineCount = state.servers.values.count {
        it.health == ServerHealth.ONLINE || it.health == ServerHealth.WARNING
    }
    val offlineCount = state.servers.values.count { it.health == ServerHealth.OFFLINE }
    val attentionCount = state.servers.values.count {
        it.health == ServerHealth.OFFLINE || it.health == ServerHealth.WARNING
    }

    Box(modifier = modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NavigationMenuButton(onClick = onOpenDrawer)
                NodeStatusHeaderPill(
                    totalServers = state.servers.size,
                    onlineCount = onlineCount,
                    offlineCount = offlineCount,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.servers.isNotEmpty()) {
                    FilledTonalIconButton(
                        onClick = viewModel::refreshAll,
                        enabled = !state.pollProgress.isRunning,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    ) {
                        if (state.pollProgress.isRunning) {
                            LoadingIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Poll all nodes",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                SafeModeBadge(
                    isSafeMode = state.preferences.safeReadOnlyMode,
                    onToggle = viewModel::toggleSafeMode,
                )
                FilledTonalIconButton(
                    onClick = viewModel::toggleEditMode,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (state.isEditMode) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (state.isEditMode) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ),
                ) {
                    Icon(
                        imageVector = if (state.isEditMode) Icons.Rounded.Close else Icons.Rounded.Edit,
                        contentDescription = if (state.isEditMode) "Done editing" else "Edit dashboard",
                    )
                }
            }
        }

        // Unified Dashboard Profile Switcher + Live Jobs / Alerts Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.dashboards.forEach { dash ->
                    val selected = dash.id == state.selectedDashboardId
                    DashboardPillChip(
                        label = dash.title,
                        selected = selected,
                        onClick = { viewModel.selectDashboard(dash.id) },
                    )
                }
                DashboardPillChip(
                    label = "+ Profile",
                    selected = false,
                    onClick = { viewModel.setShowNewDashboardDialog(true) },
                )
                if (state.isEditMode) {
                    FilledTonalIconButton(
                        onClick = { viewModel.deleteDashboard(state.selectedDashboardId) },
                        enabled = state.dashboards.size > 1,
                        modifier = Modifier.size(36.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete dashboard profile",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Surface(
                        onClick = { viewModel.setShowTilePicker(true) },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Tile",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActiveJobsPill(
                    runningCount = runningJobsCount,
                    latestTitle = state.activeJobs.firstOrNull()?.title,
                    onClick = { viewModel.setShowActiveJobsSheet(true) },
                )
                if (state.alerts.isNotEmpty()) {
                    val hasCritical = state.alerts.any { it.severity == ServerHealth.OFFLINE }
                    val alertBg = if (hasCritical) design.statusFaultContainer else design.statusWarnContainer
                    val alertFg = if (hasCritical) design.onStatusFaultContainer else design.onStatusWarnContainer
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = alertBg,
                        contentColor = alertFg,
                        onClick = { showAlertsSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = alertFg,
                            )
                            Text(
                                text = "${state.alerts.size}",
                                style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                fontWeight = FontWeight.SemiBold,
                                color = alertFg,
                            )
                        }
                    }
                }
            }
        }

        PollProgressStrip(progress = state.pollProgress)

        AnimatedVisibility(visible = state.statusBanner != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.statusBanner.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = viewModel::clearStatusBanner,
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("OK")
                    }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columnCount = when {
                maxWidth >= WindowWidths.navigationRail -> 4
                maxWidth >= WindowWidths.twoPaneSplit -> 3
                else -> 2
            }
            // Pull-to-refresh reuses the Poll Now path verbatim: the spinner is driven by the
            // same pollProgress the header pill shows, so it ends exactly when refreshAll ends.
            PullToRefreshBox(
                isRefreshing = state.pollProgress.isRunning,
                onRefresh = viewModel::refreshAll,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(OverviewPullToRefreshTag),
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    state = gridState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(design.cardSpacing),
                    verticalArrangement = Arrangement.spacedBy(design.cardSpacing),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (state.servers.isEmpty()) {
                        item(key = "empty-rack", span = { GridItemSpan(maxLineSpan) }) {
                            ExpressiveEmptyState(
                                icon = Icons.Rounded.Dns,
                                title = "Your Rack is Empty",
                                description = "Connect a Linux host, Raspberry Pi, or Docker server over SSH to inspect live telemetry and workloads.",
                                actionLabel = "Add Your First Node",
                                onAction = onAddNode,
                            )
                        }
                    } else {
                        item(key = "cluster-hero", span = { GridItemSpan(maxLineSpan) }) {
                            ClusterHeroCard(
                                servers = state.servers,
                                onlineCount = onlineCount,
                                offlineCount = offlineCount,
                                attentionCount = attentionCount,
                                alertCount = state.alerts.size,
                                freshnessSummary = summarizeClusterFreshness(state.servers, state.nodeFreshness),
                                isPolling = state.pollProgress.isRunning,
                                onPollCluster = viewModel::refreshAll,
                                onQuickSsh = onQuickSsh,
                            )
                        }

                        item(key = "updates-card", span = { GridItemSpan(maxLineSpan) }) {
                            UpdatesCard(
                                state = updatesState,
                                onScanNow = updatesViewModel::scanNow,
                                onOpenSheet = { updatesViewModel.setShowSheet(true) },
                            )
                        }

                        if (state.tiles.isEmpty()) {
                            item(key = "empty-dashboard", span = { GridItemSpan(maxLineSpan) }) {
                                ExpressiveEmptyState(
                                    icon = Icons.Rounded.Dashboard,
                                    title = "Build This Dashboard",
                                    description = "Pin live gauges, Raspberry Pi health tiles, or container controls to this view.",
                                    actionLabel = "Add Dashboard Tile",
                                    onAction = { viewModel.setShowTilePicker(true) },
                                    compact = true,
                                )
                            }
                        } else {
                            items(
                                items = state.tiles,
                                key = { it.id },
                                span = { GridItemSpan(it.spanX.coerceIn(1, minOf(2, columnCount))) },
                            ) { tile ->
                                ReorderableItem(reorderableState, key = tile.id) { _ ->
                                    Box {
                                        DashboardTileCard(
                                            tile = tile,
                                            servers = state.servers,
                                            nodeFreshness = state.nodeFreshness,
                                            pinnedContainers = state.pinnedContainerStates,
                                            refreshingPinnedServerIds = state.refreshingPinnedServerIds,
                                            alerts = state.alerts,
                                            prefs = state.preferences,
                                            isEditMode = state.isEditMode,
                                            onOpenServer = onOpenServerDetail,
                                            onOpenTerminal = onOpenTerminal,
                                            onContainerAction = viewModel::triggerPinnedContainer,
                                            onRetryPinned = viewModel::retryPinnedContainers,
                                            onToggleSpan = { viewModel.toggleTileSpan(tile) },
                                            onDelete = { viewModel.deleteTile(tile.id) },
                                            dragHandleModifier = if (state.isEditMode) Modifier.draggableHandle() else Modifier,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.pendingDeletion?.let { deletion ->
        val snackbarData = remember(deletion) {
            object : SnackbarData {
                override val visuals = object : SnackbarVisuals {
                    override val message = if (deletion.isProfileDeletion) {
                        "${deletion.dashboard.title} deleted"
                    } else {
                        "Tile deleted"
                    }
                    override val actionLabel = "Undo"
                    override val withDismissAction = true
                    override val duration = SnackbarDuration.Indefinite
                }
                override fun performAction() = viewModel.undoDeletion()
                override fun dismiss() = Unit
            }
        }
        Snackbar(
            snackbarData = snackbarData,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 96.dp),
        )
    }
    }

    if (state.showNewDashboardDialog) {
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.setShowNewDashboardDialog(false) },
            shape = RoundedCornerShape(28.dp),
            title = { Text("New Dashboard Profile", style = MaterialTheme.typography.headlineSmall) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Dashboard Name (e.g. Pi Cluster)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.createDashboard(title) },
                    enabled = title.isNotBlank(),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.setShowNewDashboardDialog(false) },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (state.showTilePicker) {
        TileBuilderModalSheet(
            servers = state.servers.values.map { it.server },
            onAddTile = viewModel::addTile,
            onDismiss = { viewModel.setShowTilePicker(false) },
        )
    }

    if (state.showActiveJobsSheet) {
        ActiveJobsModalSheet(
            jobs = state.activeJobs,
            audits = state.auditEntries,
            retryingJobIds = state.retryingJobIds,
            onOpenAudit = onOpenAudit,
            onRetryJob = viewModel::retryJob,
            onClearFinished = viewModel::clearCompletedJobs,
            onDismiss = { viewModel.setShowActiveJobsSheet(false) },
        )
    }

    if (showAlertsSheet) {
        AlertsFeedModalSheet(
            alerts = state.alerts,
            onOpenServer = { serverId ->
                showAlertsSheet = false
                onOpenServerDetail(serverId)
            },
            onDismiss = { showAlertsSheet = false },
        )
    }

    // Dashboard tile taps honour the destructive-confirmation gate like every pane.
    state.pendingTileContainerAction?.let { pending ->
        ActionSafetyDialog(
            title = "${pending.action.label} ${pending.containerName}?",
            description = "This will ${pending.action.label.lowercase()} container '${pending.containerName}' " +
                "on ${pending.server.name}.",
            confirmationLevel = state.preferences.destructiveConfirmation,
            onConfirm = { viewModel.confirmTileContainerAction() },
            onDismiss = viewModel::dismissTileContainerAction,
        )
    }

    // Updates card: enhanced sheet (pending, per-node config, batch actions/schedules, live/complete logs).
    if (updatesState.showSheet) {
        UpdatesSheet(
            state = updatesState,
            onDismiss = { updatesViewModel.setShowSheet(false) },
            onShowAllNodes = updatesViewModel::clearUpdatesFocus,
            onScanNow = updatesViewModel::scanNow,
            onRetryScan = updatesViewModel::retryScan,
            onViewAudit = { server ->
                updatesViewModel.setShowSheet(false)
                onOpenAudit(server.name)
            },
            onApplyOs = updatesViewModel::requestOsApply,
            onUpdateStack = { server, project, dir, files ->
                updatesViewModel.requestStackUpdate(
                    server,
                    ComposeStack(
                        projectName = project,
                        workingDir = dir,
                        configFiles = files,
                    ),
                )
            },
            onPullContainer = updatesViewModel::requestPull,
            onSelectTab = updatesViewModel::setActiveTab,
            onToggleNodeParticipating = updatesViewModel::setNodeParticipating,
            onSetAllNodesParticipating = updatesViewModel::setAllNodesParticipating,
            onSaveNodeConfig = updatesViewModel::saveNodeUpdateConfig,
            onSaveBatchAction = updatesViewModel::saveBatchAction,
            onDeleteBatchAction = updatesViewModel::deleteBatchAction,
            onToggleBatchEnabled = updatesViewModel::toggleBatchActionEnabled,
            onRunBatchAction = updatesViewModel::requestRunBatchAction,
            onOpenLogsForServer = updatesViewModel::openLogsForServer,
            onSelectLogFilterKind = updatesViewModel::setLogFilterKind,
            onSelectLogFilterServer = updatesViewModel::setLogFilterServerId,
            onSelectLog = updatesViewModel::selectLog,
            onClearCompletedLogs = updatesViewModel::clearCompletedLogs,
        )
    }

    // One staged destructive intent, with its confirmation copy behind the same interface.
    updatesState.pendingConfirmation?.let { pending ->
        ActionSafetyDialog(
            title = pending.dialogTitle,
            description = pending.dialogDescription,
            confirmationLevel = state.preferences.destructiveConfirmation,
            onConfirm = updatesViewModel::confirmPendingConfirmation,
            onDismiss = updatesViewModel::dismissPendingConfirmation,
        )
    }
}

@Composable
private fun NodeStatusHeaderPill(
    totalServers: Int,
    onlineCount: Int,
    offlineCount: Int,
) {
    val design = LocalGlassrackDesign.current
    val (bg, fg, label) = when {
        totalServers == 0 -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "No nodes",
        )
        offlineCount > 0 -> Triple(
            design.statusFaultContainer,
            design.onStatusFaultContainer,
            "$onlineCount/$totalServers online",
        )
        onlineCount < totalServers -> Triple(
            design.statusWarnContainer,
            design.onStatusWarnContainer,
            "$onlineCount/$totalServers online",
        )
        else -> Triple(
            design.statusOkContainer,
            design.onStatusOkContainer,
            "$onlineCount/$totalServers online",
        )
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        contentColor = fg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (totalServers > 0) {
                val health = when {
                    offlineCount > 0 -> ServerHealth.OFFLINE
                    onlineCount < totalServers -> ServerHealth.WARNING
                    else -> ServerHealth.ONLINE
                }
                StatusBeacon(health = health, size = 8.dp)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
        }
    }
}

@Composable
private fun DashboardPillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PollProgressStrip(progress: ClusterPollProgress) {
    if (progress.total == 0) return
    val design = LocalGlassrackDesign.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = pollResultSummary(progress)
            },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = pollResultSummary(progress),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            progress.nodes.values.forEach { node ->
                val (containerColor, contentColor) = when (node.stage) {
                    PollStage.SUCCEEDED -> design.statusOkContainer to design.onStatusOkContainer
                    PollStage.PARTIAL -> design.statusWarnContainer to design.onStatusWarnContainer
                    PollStage.FAILED -> design.statusFaultContainer to design.onStatusFaultContainer
                    PollStage.WAITING -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerColor,
                    contentColor = contentColor,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when {
                            progress.isRunning && node.stage !in setOf(PollStage.SUCCEEDED, PollStage.PARTIAL, PollStage.FAILED) ->
                                LoadingIndicator(modifier = Modifier.size(13.dp))
                            node.stage == PollStage.SUCCEEDED ->
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(13.dp))
                            node.stage == PollStage.PARTIAL ->
                                Icon(Icons.Rounded.Warning, contentDescription = null, modifier = Modifier.size(13.dp))
                            node.stage == PollStage.FAILED ->
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, modifier = Modifier.size(13.dp))
                        }
                        Column {
                            Text(
                                text = "${node.serverName}: ${node.stage.label}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            node.error?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ClusterHeroCard(
    servers: Map<String, ServerRuntimeState>,
    onlineCount: Int,
    offlineCount: Int,
    attentionCount: Int,
    alertCount: Int,
    freshnessSummary: ClusterFreshnessSummary,
    isPolling: Boolean,
    onPollCluster: () -> Unit,
    onQuickSsh: (() -> Unit)?,
) {
    val design = LocalGlassrackDesign.current
    val unknownCount = servers.values.count { it.latestMetric == null }
    val (containerColor, contentColor, badgeIcon) = when {
        unknownCount == servers.size -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Rounded.Dns,
        )
        offlineCount > 0 -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.ErrorOutline,
        )
        attentionCount > 0 || alertCount > 0 -> Triple(
            design.statusWarnContainer,
            design.onStatusWarnContainer,
            Icons.Rounded.Warning,
        )
        else -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            Icons.Rounded.Verified,
        )
    }

    val headline = clusterHeroHeadline(servers.size, unknownCount, attentionCount, alertCount)
    val reportingCount = servers.values.count { it.latestMetric != null }
    val summary = "$onlineCount/${servers.size} online · $reportingCount/${servers.size} reporting · $alertCount ${if (alertCount == 1) "alert" else "alerts"}"

    val actionCount = if (onQuickSsh != null) 2 else 1
    val freshnessText = freshnessSummary.summaryText(servers.size)
    ExpressiveHeroCard(
        eyebrow = "LIVE CLUSTER PULSE · $freshnessText",
        headline = headline,
        subtitle = summary,
        containerColor = containerColor,
        contentColor = contentColor,
        badgeIcon = badgeIcon,
        badgeShape = ExpressiveBadgeShape.Cookie9Sided,
        compact = true,
        modifier = Modifier.semantics(mergeDescendants = false) {
            contentDescription = "$headline. $summary. Node freshness: $freshnessText"
        },
        actions = {
            Button(
                onClick = onPollCluster,
                enabled = !isPolling,
                shape = expressiveHorizontalGroupShape(index = 0, count = actionCount),
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentColor,
                    contentColor = containerColor,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                if (isPolling) {
                    LoadingIndicator(modifier = Modifier.size(15.dp))
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text(if (isPolling) "Polling…" else "Poll Cluster", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            if (onQuickSsh != null) {
                FilledTonalButton(
                    onClick = onQuickSsh,
                    shape = expressiveHorizontalGroupShape(index = 1, count = actionCount),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = contentColor.copy(alpha = 0.14f),
                        contentColor = contentColor,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Quick SSH", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DashboardTileCard(
    tile: DashboardTile,
    servers: Map<String, ServerRuntimeState>,
    nodeFreshness: Map<String, com.raulshma.grack.core.ssh.NodeFreshnessState>,
    pinnedContainers: Map<String, PinnedContainerSnapshot>,
    refreshingPinnedServerIds: Set<String>,
    alerts: List<AppAlert>,
    prefs: UserPreferences,
    isEditMode: Boolean,
    onOpenServer: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
    onContainerAction: (Server, String, ContainerAction) -> Unit,
    onRetryPinned: (String) -> Unit,
    onToggleSpan: () -> Unit,
    onDelete: () -> Unit,
    dragHandleModifier: Modifier,
) {
    val design = LocalGlassrackDesign.current
    val runtime = tile.serverId?.let { servers[it] }
    val metric = runtime?.latestMetric
    val nowEpochMs = currentTimeEpochMs()
    val sharedFreshness = tile.serverId?.let { nodeFreshness[it] }
    val freshnessLabel = if (sharedFreshness != null) {
        val base = sharedFreshness.label(nowEpochMs)
        val sample = sharedFreshness.lastSampleEpochMs?.let { Formatters.formatTimestamp(it) }
        if (sample != null) "$base · Last sample: $sample" else base
    } else {
        telemetryStatusLabel(runtime, nowEpochMs)
    }

    val isRpiFault = tile.tileType == TileType.RPI_HEALTH &&
        (metric?.rpiStats?.underVoltageDetected == true || metric?.rpiStats?.currentlyThrottled == true)
    val isRpiWarn = tile.tileType == TileType.RPI_HEALTH && (metric?.tempC?.let { it > 75f } == true)

    val (tonalContainer, explicitContentColor) = when (tile.tileType) {
        TileType.CLUSTER_AGGREGATE -> {
            if (alerts.isNotEmpty()) {
                design.statusWarnContainer to design.onStatusWarnContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
            }
        }
        TileType.RPI_HEALTH -> when {
            isRpiFault -> design.statusFaultContainer to design.onStatusFaultContainer
            isRpiWarn -> design.statusWarnContainer to design.onStatusWarnContainer
            else -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        }
        TileType.PINNED_CONTAINER -> {
            val snapshot = tile.serverId?.let { pinnedContainers["$it:${tile.containerName ?: "container"}"] }
            when {
                snapshot?.isStale == true -> design.statusWarnContainer to design.onStatusWarnContainer
                snapshot?.container?.state == ContainerState.RUNNING ->
                    MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface
            }
        }
        TileType.COMPOSITE_NODE -> when (runtime?.health) {
            ServerHealth.OFFLINE -> design.statusFaultContainer to design.onStatusFaultContainer
            ServerHealth.WARNING -> design.statusWarnContainer to design.onStatusWarnContainer
            else -> design.rackSurface to MaterialTheme.colorScheme.onSurface
        }
        TileType.SINGLE_METRIC -> {
            if (tile.metricKind == MetricKind.TEMP_C || tile.metricKind == MetricKind.NET_THROUGHPUT) {
                MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                design.rackSurfaceElevated to MaterialTheme.colorScheme.onSurface
            }
        }
        TileType.CUSTOM_COMMAND -> design.rackSurface to MaterialTheme.colorScheme.onSurface
    }

    val accentColor = when {
        tile.tileType == TileType.CLUSTER_AGGREGATE && alerts.isNotEmpty() -> design.statusWarn
        tile.tileType == TileType.RPI_HEALTH && isRpiFault -> design.statusFault
        tile.tileType == TileType.RPI_HEALTH && isRpiWarn -> design.statusWarn
        runtime != null -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primary
    }

    ExpressiveCard(
        tonalContainerColor = tonalContainer,
        onClick = if (!isEditMode && runtime != null) {
            { onOpenServer(runtime.server.id) }
        } else {
            null
        },
    ) {
        CompositionLocalProvider(LocalContentColor provides explicitContentColor) {
            if (isEditMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = explicitContentColor.copy(alpha = 0.1f),
                        modifier = dragHandleModifier,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragIndicator,
                                contentDescription = "Reorder",
                                modifier = Modifier.size(16.dp),
                            )
                            Text("Drag", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton(
                            onClick = onToggleSpan,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(Icons.Rounded.AspectRatio, contentDescription = "Resize", modifier = Modifier.size(16.dp))
                        }
                        FilledTonalIconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(30.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        ) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            when (tile.tileType) {
                TileType.CLUSTER_AGGREGATE -> {
                    val allMetrics = servers.values.mapNotNull { it.latestMetric }
                    val avgCpu = allMetrics.takeIf { it.isNotEmpty() }
                        ?.map { it.cpuPct }?.average()?.toFloat()
                    val online = servers.values.count { it.health == ServerHealth.ONLINE || it.health == ServerHealth.WARNING }
                    val containerServers = servers.values.filter {
                        it.server.capabilities.hasDocker || it.server.capabilities.hasPodman
                    }
                    val containerMetrics = containerServers.mapNotNull { it.latestMetric }
                    val containersKnown = containerServers.isNotEmpty() && containerMetrics.size == containerServers.size
                    val runningCtrs = containerMetrics.sumOf { it.runningContainers }
                    val totalCtrs = containerMetrics.sumOf { it.totalContainers }
                    val memoryKnown = allMetrics.size == servers.size && allMetrics.all { it.memTotalBytes > 0L }
                    val usedMem = allMetrics.sumOf { it.memUsedBytes }
                    val totalMem = allMetrics.sumOf { it.memTotalBytes }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        WavyHeroGauge(
                            progress = (avgCpu ?: 0f) / 100f,
                            centerPrimary = avgCpu?.let(Formatters::formatPercent) ?: "Unknown",
                            centerSecondary = "CPU · ${allMetrics.size}/${servers.size} REPORTING",
                            size = 94.dp,
                            color = accentColor,
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tile.titleOverride.ifBlank { "Cluster Pulse" },
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                ExpressiveShapeBadge(
                                    shape = ExpressiveBadgeShape.Cookie9Sided,
                                    containerColor = explicitContentColor.copy(alpha = 0.14f),
                                    contentColor = explicitContentColor,
                                    size = 28.dp,
                                    icon = when {
                                        allMetrics.isEmpty() -> Icons.Rounded.Dns
                                        alerts.isNotEmpty() -> Icons.Rounded.Warning
                                        else -> Icons.Rounded.Verified
                                    },
                                )
                            }
                            Text(
                                text = "$online/${servers.size} Nodes Online",
                                style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (containersKnown) "$runningCtrs/$totalCtrs Containers Up" else "Containers Unknown",
                                style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                            )
                            Text(
                                text = if (memoryKnown) {
                                    "RAM ${Formatters.formatBytes(usedMem, prefs.storageUnit)} / ${Formatters.formatBytes(totalMem, prefs.storageUnit)}"
                                } else {
                                    "RAM Unknown"
                                },
                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                color = explicitContentColor.copy(alpha = 0.78f),
                            )
                        }
                    }
                }

                TileType.COMPOSITE_NODE -> {
                    if (runtime == null) {
                        Text("Node removed", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                StatusBeacon(health = runtime.health, size = 12.dp)
                                Column {
                                    Text(
                                        text = runtime.server.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${runtime.server.primaryHost} · ${metric?.latencyMs?.let { "$it ms" } ?: "Unknown"}",
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        color = explicitContentColor.copy(alpha = 0.74f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = freshnessLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = explicitContentColor.copy(alpha = 0.74f),
                                    )
                                }
                            }
                            FilledTonalIconButton(
                                onClick = { onOpenTerminal(runtime.server.id) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Rounded.Terminal, contentDescription = "SSH", modifier = Modifier.size(17.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        if (metric == null) {
                            Text("CPU Unknown", style = MaterialTheme.typography.labelMedium)
                        } else {
                            WavyMetricBar(
                                label = "CPU",
                                valueText = Formatters.formatPercent(metric.cpuPct),
                                fraction = metric.cpuPct / 100f,
                                accentColor = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        if (metric == null || metric.memTotalBytes <= 0L) {
                            Text("RAM Unknown", style = MaterialTheme.typography.labelMedium)
                        } else {
                            WavyMetricBar(
                                label = "RAM",
                                valueText = "${Formatters.formatBytes(metric.memUsedBytes, prefs.storageUnit)} / ${Formatters.formatBytes(metric.memTotalBytes, prefs.storageUnit)}",
                                fraction = metric.memPct / 100f,
                                accentColor = design.statusActive,
                            )
                        }
                        if (runtime.history.size >= 2) {
                            Spacer(Modifier.height(10.dp))
                            VicoSparkline(
                                values = runtime.history.map { it.cpuPct },
                                lineColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp),
                            )
                        }
                    }
                }

                TileType.RPI_HEALTH -> {
                    val rpi = metric?.rpiStats
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = tile.titleOverride.ifBlank { runtime?.server?.name ?: "Raspberry Pi" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ExpressiveShapeBadge(
                            shape = ExpressiveBadgeShape.Cookie7Sided,
                            containerColor = explicitContentColor.copy(alpha = 0.14f),
                            contentColor = explicitContentColor,
                            size = 34.dp,
                            icon = Icons.Rounded.Thermostat,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = metric?.tempC?.let {
                            Formatters.formatTemperature(it, prefs.temperatureUnit)
                        } ?: "Unknown",
                        style = MaterialTheme.typography.displaySmall.merge(design.monoNumericStyle),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append(rpi?.cpuFreqMhz?.let { "$it MHz" } ?: "Unknown")
                            rpi?.fanRpm?.let { append(" · $it RPM") }
                        },
                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                        color = explicitContentColor.copy(alpha = 0.78f),
                    )
                    Spacer(Modifier.height(6.dp))
                    val throttleLabel = when {
                        rpi?.underVoltageDetected == true -> "UNDER-VOLT"
                        rpi?.currentlyThrottled == true -> "THROTTLED"
                        else -> rpi?.throttledRaw?.let { "POWER OK ($it)" } ?: "POWER Unknown"
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = explicitContentColor.copy(alpha = 0.14f),
                        contentColor = explicitContentColor,
                    ) {
                        Text(
                            text = throttleLabel,
                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = freshnessLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = explicitContentColor.copy(alpha = 0.78f),
                    )
                }

                TileType.SINGLE_METRIC -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${runtime?.server?.name ?: "Node"} · ${tile.metricKind.name.replace("_", " ")}",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ExpressiveShapeBadge(
                            shape = ExpressiveBadgeShape.Cookie9Sided,
                            containerColor = explicitContentColor.copy(alpha = 0.12f),
                            contentColor = explicitContentColor,
                            size = 30.dp,
                            icon = Icons.Rounded.Memory,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    val valueStr = formatMetricValue(tile.metricKind, metric, runtime?.server, prefs)
                    Text(
                        text = valueStr,
                        style = MaterialTheme.typography.displaySmall.merge(design.monoNumericStyle),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = freshnessLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = explicitContentColor.copy(alpha = 0.74f),
                    )
                }

                TileType.PINNED_CONTAINER -> {
                    val ctrName = tile.containerName ?: "container"
                    val snapshot = tile.serverId?.let { pinnedContainers["$it:$ctrName"] }
                    val ctr = snapshot?.container
                    val running = ctr?.state == ContainerState.RUNNING
                    val refreshing = tile.serverId in refreshingPinnedServerIds
                    val beaconHealth = when {
                        snapshot?.isStale == true -> ServerHealth.WARNING
                        ctr == null -> ServerHealth.UNKNOWN
                        running -> ServerHealth.ONLINE
                        else -> ServerHealth.OFFLINE
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ExpressiveShapeBadge(
                                shape = ExpressiveBadgeShape.Cookie9Sided,
                                containerColor = explicitContentColor.copy(alpha = 0.14f),
                                contentColor = explicitContentColor,
                                size = 36.dp,
                                icon = Icons.Rounded.ViewInAr,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    StatusBeacon(
                                        health = beaconHealth,
                                        size = 9.dp,
                                    )
                                    Text(
                                        text = tile.titleOverride.ifBlank { ctrName },
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = listOfNotNull(
                                        runtime?.server?.name,
                                        pinnedContainerStatus(snapshot, nowEpochMs),
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                    color = explicitContentColor.copy(alpha = 0.78f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (runtime != null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (snapshot?.container == null || snapshot.isStale || refreshing) {
                                    FilledTonalIconButton(
                                        enabled = !refreshing && runtime != null,
                                        onClick = { runtime?.let { onRetryPinned(it.server.id) } },
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        if (refreshing) {
                                            LoadingIndicator(modifier = Modifier.size(18.dp))
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = "Retry pinned container refresh",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                                FilledTonalIconButton(
                                    onClick = {
                                        onContainerAction(
                                            runtime.server,
                                            ctrName,
                                            if (running) ContainerAction.STOP else ContainerAction.START,
                                        )
                                    },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = if (running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = if (running) "Stop" else "Start",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = { onContainerAction(runtime.server, ctrName, ContainerAction.RESTART) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Restart",
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                TileType.CUSTOM_COMMAND -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tile.titleOverride.ifBlank { "Custom Probe" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ExpressiveShapeBadge(
                            shape = ExpressiveBadgeShape.Cookie9Sided,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            size = 28.dp,
                            icon = Icons.Rounded.Terminal,
                        )
                    }
                    val probe = metric?.customResults?.firstOrNull { it.command == tile.customCommand }
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = when {
                                probe != null -> probe.output.ifBlank { "(pending poll)" }
                                metric == null -> "Unknown · no telemetry yet"
                                else -> "$ ${tile.customCommand.orEmpty()}"
                            },
                            style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = freshnessLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = explicitContentColor.copy(alpha = 0.74f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TileBuilderModalSheet(
    servers: List<Server>,
    onAddTile: (TileType, String?, MetricKind, String, String?, String?, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedType by remember { mutableStateOf(TileType.COMPOSITE_NODE) }
    var selectedServerId by remember { mutableStateOf(servers.firstOrNull()?.id) }
    var selectedMetric by remember { mutableStateOf(MetricKind.CPU_PCT) }
    var titleOverride by remember { mutableStateOf("") }
    var containerName by remember { mutableStateOf("") }
    var customCmd by remember { mutableStateOf("") }
    var spanX by remember { mutableIntStateOf(2) }
    val availableServerIds = remember(servers) { servers.mapTo(mutableSetOf()) { it.id } }
    val validationError = tileValidationError(
        tileType = selectedType,
        serverId = selectedServerId,
        availableServerIds = availableServerIds,
        containerName = containerName,
        customCommand = customCmd,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Add Dashboard Tile", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "Pin live gauges, Raspberry Pi health, or container controls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ExpressiveSectionHeader("Tile Type")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TileType.entries.forEach { t ->
                    DashboardPillChip(
                        label = t.name.replace("_", " "),
                        selected = selectedType == t,
                        onClick = { selectedType = t },
                    )
                }
            }

            if (selectedType != TileType.CLUSTER_AGGREGATE) {
                ExpressiveSectionHeader("Target Server")
                if (servers.isEmpty()) {
                    Text(
                        text = "Add a node before creating this tile.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        servers.forEach { srv ->
                            DashboardPillChip(
                                label = srv.name,
                                selected = selectedServerId == srv.id,
                                onClick = { selectedServerId = srv.id },
                            )
                        }
                    }
                }
            }

            if (selectedType == TileType.SINGLE_METRIC) {
                ExpressiveSectionHeader("Metric")
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MetricKind.entries.forEach { m ->
                        DashboardPillChip(
                            label = m.name.replace("_", " "),
                            selected = selectedMetric == m,
                            onClick = { selectedMetric = m },
                        )
                    }
                }
            }

            val inputCount = 1 +
                (if (selectedType == TileType.PINNED_CONTAINER) 1 else 0) +
                (if (selectedType == TileType.CUSTOM_COMMAND) 1 else 0)
            var inputIdx = 0
            ExpressiveGroupedCard(itemSpacing = 2.dp) {
                ExpressiveGroupedItem(index = inputIdx++, count = inputCount) {
                    OutlinedTextField(
                        value = titleOverride,
                        onValueChange = { titleOverride = it },
                        label = { Text("Custom Title (optional)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (selectedType == TileType.PINNED_CONTAINER) {
                    ExpressiveGroupedItem(index = inputIdx++, count = inputCount) {
                        OutlinedTextField(
                            value = containerName,
                            onValueChange = { containerName = it },
                            label = { Text("Container Name (e.g. jellyfin)") },
                            isError = containerName.isBlank(),
                            supportingText = if (containerName.isBlank()) {
                                { Text("Required") }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (selectedType == TileType.CUSTOM_COMMAND) {
                    ExpressiveGroupedItem(index = inputIdx, count = inputCount) {
                        OutlinedTextField(
                            value = customCmd,
                            onValueChange = { customCmd = it },
                            label = { Text("Shell Command (e.g. pihole -c -e)") },
                            isError = customCmd.isBlank(),
                            supportingText = if (customCmd.isBlank()) {
                                { Text("Required") }
                            } else {
                                null
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            ExpressiveSectionHeader("Grid Width")
            ExpressiveSegmentedPillGroup(
                options = listOf(1, 2),
                selected = spanX,
                onSelected = { spanX = it },
                label = { if (it == 1) "1 Column" else "2 Columns" },
            )

            validationError?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Button(
                onClick = {
                    onAddTile(selectedType, selectedServerId, selectedMetric, titleOverride, containerName, customCmd, spanX)
                },
                enabled = validationError == null,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(vertical = 14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Tile to Dashboard", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActiveJobsModalSheet(
    jobs: List<ActiveJob>,
    audits: List<AuditEntry>,
    retryingJobIds: Set<String>,
    onOpenAudit: (String) -> Unit,
    onRetryJob: (String) -> Unit,
    onClearFinished: () -> Unit,
    onDismiss: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExpressiveSectionHeader(
                title = "Active & Recent Jobs",
                count = jobs.size,
                actionLabel = if (jobs.isNotEmpty()) "Clear Finished" else null,
                onAction = onClearFinished,
            )
            Text(
                text = activeJobsSummary(jobs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (jobs.isEmpty()) {
                ExpressiveCard(
                    tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Text(
                        text = "No jobs executed yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(jobs, key = { _, job -> job.id }) { idx, job ->
                        val badgeColor = when (job.phase) {
                            JobPhase.SUCCEEDED -> design.statusOkContainer to design.onStatusOkContainer
                            JobPhase.FAILED -> design.statusFaultContainer to design.onStatusFaultContainer
                            JobPhase.CANCELLED -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
                            JobPhase.QUEUED -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                            JobPhase.CONNECTING -> design.statusWarnContainer to design.onStatusWarnContainer
                            JobPhase.RUNNING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        }
                        val phaseLabel = when (job.phase) {
                            JobPhase.QUEUED -> "Queued"
                            JobPhase.CONNECTING -> "Connecting"
                            JobPhase.RUNNING -> "Running"
                            JobPhase.SUCCEEDED -> "Succeeded"
                            JobPhase.FAILED -> "Failed"
                            JobPhase.CANCELLED -> "Cancelled"
                        }
                        val phaseIcon = when (job.phase) {
                            JobPhase.SUCCEEDED -> Icons.Rounded.CheckCircle
                            JobPhase.FAILED -> Icons.Rounded.ErrorOutline
                            JobPhase.CANCELLED -> Icons.Rounded.Cancel
                            JobPhase.QUEUED -> Icons.Rounded.HourglassTop
                            else -> Icons.Rounded.Terminal
                        }
                        val audit = remember(job.id, job.title, job.commandPreview, audits) {
                            findAuditEntryForJob(job, audits)
                        }
                        val retryAction = retryContainerAction(job)
                        var expanded by remember(job.id) { mutableStateOf(false) }
                        ExpressiveGroupedItem(
                            index = idx,
                            count = jobs.size,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (job.phase == JobPhase.RUNNING || job.phase == JobPhase.CONNECTING) {
                                    LoadingIndicator(
                                        modifier = Modifier.size(28.dp),
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    ExpressiveShapeBadge(
                                        shape = ExpressiveBadgeShape.Cookie9Sided,
                                        containerColor = badgeColor.first,
                                        contentColor = badgeColor.second,
                                        size = 32.dp,
                                        icon = phaseIcon,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${job.title} · ${job.serverName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "$ ${job.commandPreview}",
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = badgeColor.first,
                                    contentColor = badgeColor.second,
                                ) {
                                    Text(
                                        text = "$phaseLabel · ${Formatters.formatDuration(job.elapsedMs)}" +
                                            if (job.exitCode != null) " · exit ${job.exitCode}" else "",
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            if (job.liveOutput.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                SelectionContainer {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = job.liveOutput,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = if (expanded) Int.MAX_VALUE else 4,
                                            overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { expanded = !expanded }
                                                .padding(10.dp),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TextButton(onClick = { expanded = !expanded }) {
                                        Text(if (expanded) "Show less" else "Show all retained output")
                                    }
                                    TextButton(
                                        onClick = { clipboard.setText(AnnotatedString(job.liveOutput)) },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text("Copy")
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TextButton(
                                    enabled = audit != null,
                                    onClick = { audit?.let { onOpenAudit(it.actionTitle) } },
                                ) {
                                    Text(if (audit == null && job.phase in setOf(JobPhase.RUNNING, JobPhase.CONNECTING, JobPhase.QUEUED)) {
                                        "Audit pending"
                                    } else {
                                        "View audit"
                                    })
                                }
                                if (retryAction != null) {
                                    val retrying = job.id in retryingJobIds
                                    FilledTonalButton(
                                        enabled = !retrying,
                                        onClick = { onRetryJob(job.id) },
                                    ) {
                                        if (retrying) {
                                            LoadingIndicator(modifier = Modifier.size(16.dp))
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Spacer(Modifier.width(5.dp))
                                        Text(if (retrying) "Retrying…" else "Retry ${retryAction.label}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertsFeedModalSheet(
    alerts: List<AppAlert>,
    onOpenServer: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExpressiveSectionHeader(title = "Active Alerts", count = alerts.size)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(alerts, key = { _, alert -> alert.id }) { idx, alert ->
                    val isFault = alert.severity == ServerHealth.OFFLINE
                    val bg = if (isFault) design.statusFaultContainer else design.statusWarnContainer
                    val fg = if (isFault) design.onStatusFaultContainer else design.onStatusWarnContainer
                    ExpressiveGroupedItem(
                        index = idx,
                        count = alerts.size,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        onClick = { onOpenServer(alert.serverId) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ExpressiveShapeBadge(
                                shape = ExpressiveBadgeShape.Cookie9Sided,
                                containerColor = bg,
                                contentColor = fg,
                                size = 40.dp,
                                icon = Icons.Rounded.NotificationsActive,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(alert.serverName, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = alert.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
