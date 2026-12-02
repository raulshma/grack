package com.raulshma.grack.feature.processes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ExpressiveSegmentedPillGroup
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.expressiveHorizontalGroupShape
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.ProcessSignal
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit
import com.raulshma.grack.feature.actiongate.OperationFeedback
import com.raulshma.grack.feature.actiongate.OperationOutcome
import org.koin.compose.viewmodel.koinViewModel

private data class ConnectedPillAction(
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProcessesPane(
    server: Server,
    modifier: Modifier = Modifier,
    viewModel: ProcessesViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val design = LocalGlassrackDesign.current
    var selectedProc by remember { mutableStateOf<ProcessInfo?>(null) }

    LaunchedEffect(server.id) { viewModel.loadProcesses(server) }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.cancelPendingActions()
            viewModel.closeJournal()
        }
    }

    val filtered = remember(state.processes, state.query, state.sort, state.sortDirection) {
        filterAndSortProcesses(state.processes, state.query, state.sort, state.sortDirection)
    }

    val sortOptions = remember { visibleProcessSortOptions() }
    // Keep the detail sheet on the current snapshot for that PID; a recycled or exited PID
    // must never keep stale metrics or offer signals against a different process.
    val shownProc = remember(selectedProc, state.processes) {
        resolvedSelectedProcess(selectedProc, state.processes)
    }
    LaunchedEffect(selectedProc, shownProc) {
        if (selectedProc != null && shownProc == null) selectedProc = null
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExpressiveSearchField(
                query = state.query,
                onQueryChange = viewModel::setQuery,
                placeholder = "Search PID, user, or command...",
            )

            // Give the four sort pills the whole width: squeezing them next to the
            // direction and refresh buttons truncated labels to "C..."/"M..." on phones.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ExpressiveSegmentedPillGroup(
                    options = sortOptions,
                    selected = if (state.sort in sortOptions) state.sort else ProcessSort.CPU,
                    onSelected = viewModel::setSort,
                    label = { sort ->
                        when (sort) {
                            ProcessSort.CPU -> "CPU"
                            ProcessSort.MEMORY -> "MEM"
                            ProcessSort.PID -> "PID"
                            ProcessSort.COMMAND -> "CMD"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = {
                        viewModel.setSortDirection(
                            if (state.sortDirection == ProcessSortDirection.DESCENDING) {
                                ProcessSortDirection.ASCENDING
                            } else {
                                ProcessSortDirection.DESCENDING
                            },
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.semantics {
                        contentDescription = "Process sort direction, currently ${state.sortDirection.label}"
                    },
                ) { Text(if (state.sortDirection == ProcessSortDirection.DESCENDING) "Desc" else "Asc", maxLines = 1) }
                FilledTonalButton(
                    onClick = { viewModel.loadProcesses(server) },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        // Decorative: the button's "Refresh" text is already read by TalkBack.
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh", maxLines = 1)
                }
            }
        }

        Text(
            text = processResultSummary(filtered.size, state.processes.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )

        ProcessFeedbackBanner(
            feedback = state.feedback,
            onDismiss = viewModel::clearMessage,
        )

        if (state.isLoading) {
            LinearWavyProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        if (filtered.isEmpty() && !state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                val hasQuery = state.query.isNotBlank()
                val unavailable = !hasQuery && state.feedback?.refreshFailed == true
                ExpressiveEmptyState(
                    icon = Icons.Rounded.Memory,
                    title = when {
                        hasQuery -> "No Matching Processes"
                        unavailable -> "Processes unavailable"
                        else -> "No Processes Loaded"
                    },
                    description = when {
                        hasQuery -> "No running processes match '${state.query.trim()}'."
                        unavailable -> "The last refresh did not complete. Retry to load process telemetry."
                        else -> "Active process telemetry from ${server.name} will appear here."
                    },
                    actionLabel = if (hasQuery) "Clear Search" else "Refresh",
                    onAction = {
                        if (hasQuery) viewModel.setQuery("") else viewModel.loadProcesses(server)
                    },
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // The summary line above already states the count; a second "Processes 5"
                // section header repeated it and pushed the first row behind the nav bar.
                itemsIndexed(filtered, key = { _, proc -> proc.pid }) { index, proc ->
                    ProcessGroupedRow(
                        index = index,
                        count = filtered.size,
                        proc = proc,
                        safeReadOnlyMode = prefs.safeReadOnlyMode,
                        onInspect = { selectedProc = proc },
                        onSignal = { sig -> viewModel.requestSignal(server, proc, sig) },
                    )
                }
            }
        }
    }

    shownProc?.let { proc ->
        ModalBottomSheet(onDismissRequest = { selectedProc = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Process PID ${proc.pid}",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${proc.user} · state ${proc.state} · ${proc.elapsed}",
                            style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = proc.command,
                            style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                        )
                    }
                }
                ExpressiveSectionHeader(title = "Send Signal")
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ProcessSignal.entries.forEachIndexed { index, sig ->
                        ExpressiveGroupedItem(
                            index = index,
                            count = ProcessSignal.entries.size,
                            containerColor = if (sig.isDestructive && !prefs.safeReadOnlyMode) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            onClick = if (!prefs.safeReadOnlyMode) {
                                {
                                    selectedProc = null
                                    viewModel.requestSignal(server, proc, sig)
                                }
                            } else null,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = sig.signalName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "SIG ${sig.code}",
                                    style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    state.pendingConfirmation?.let { pending ->
        ActionSafetyDialog(
            title = pending.dialogTitle,
            description = pending.dialogDescription,
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = viewModel::confirmPendingConfirmation,
            onDismiss = viewModel::dismissPendingConfirmation,
        )
    }
}

@Composable
private fun ProcessGroupedRow(
    index: Int,
    count: Int,
    proc: ProcessInfo,
    safeReadOnlyMode: Boolean,
    onInspect: () -> Unit,
    onSignal: (ProcessSignal) -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val cpuWarn = proc.cpuPct >= 50f
    val memWarn = proc.memPct >= 50f

    ExpressiveGroupedItem(
        index = index,
        count = count,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = onInspect,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = proc.command,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "PID ${proc.pid} · ${proc.user} · ${proc.state} · ${proc.elapsed}",
                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TonalMetricPill(
                    text = "CPU ${formatPctOneDecimal(proc.cpuPct)}",
                    containerColor = if (cpuWarn) design.statusWarnContainer else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (cpuWarn) design.onStatusWarnContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                )
                TonalMetricPill(
                    text = "MEM ${formatPctOneDecimal(proc.memPct)}",
                    containerColor = if (memWarn) design.statusWarnContainer else MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = if (memWarn) design.onStatusWarnContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }

            ConnectedActionPillRow(
                actions = listOf(
                    ConnectedPillAction(
                        label = "TERM",
                        enabled = !safeReadOnlyMode,
                        isDestructive = false,
                        onClick = { onSignal(ProcessSignal.SIGTERM) },
                    ),
                    ConnectedPillAction(
                        label = "KILL",
                        enabled = !safeReadOnlyMode,
                        isDestructive = true,
                        onClick = { onSignal(ProcessSignal.SIGKILL) },
                    ),
                ),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ServicesAndCronPane(
    server: Server,
    modifier: Modifier = Modifier,
    viewModel: ProcessesViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val design = LocalGlassrackDesign.current

    LaunchedEffect(server.id) { viewModel.loadServicesAndCron(server) }
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.cancelPendingActions()
            viewModel.closeJournal()
        }
    }

    val filteredUnits = remember(state.units, state.serviceQuery, state.serviceFilter) {
        filterSystemdUnits(state.units, state.serviceQuery, state.serviceFilter)
    }

    val filteredCrons = remember(state.crons, state.serviceQuery) {
        filterCronEntries(state.crons, state.serviceQuery)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExpressiveSearchField(
                query = state.serviceQuery,
                onQueryChange = viewModel::setServiceQuery,
                placeholder = "Search systemd units or cron jobs...",
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = { viewModel.loadServicesAndCron(server) },
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    // Decorative: the button's "Refresh" text is already read by TalkBack.
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("Refresh", maxLines = 1)
            }
        }

        ExpressiveSegmentedPillGroup(
            options = visibleServiceStateFilters(),
            selected = state.serviceFilter,
            onSelected = viewModel::setServiceFilter,
            label = { it.label },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .semantics { contentDescription = "Filter systemd units by state" },
        )

        ProcessFeedbackBanner(
            feedback = state.feedback,
            onDismiss = viewModel::clearMessage,
        )

        if (state.isLoading) {
            LinearWavyProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        if (filteredUnits.isEmpty() && filteredCrons.isEmpty() && !state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
            ) {
                val hasQuery = state.serviceQuery.isNotBlank() || state.serviceFilter != ServiceStateFilter.ALL
                val unavailable = !hasQuery && state.feedback?.refreshFailed == true
                ExpressiveEmptyState(
                    icon = Icons.Rounded.SettingsApplications,
                    title = when {
                        hasQuery -> "No Matching Services or Crons"
                        unavailable -> "Services unavailable"
                        else -> "No Units or Cron Jobs"
                    },
                    description = when {
                        hasQuery -> if (state.serviceQuery.isNotBlank()) {
                            "No systemd units or cron entries match '${state.serviceQuery.trim()}'."
                        } else {
                            "No systemd units match the ${state.serviceFilter.label.lowercase()} state filter."
                        }
                        unavailable -> "The last refresh did not complete. Retry to load services and cron jobs."
                        else -> "Systemd units and scheduled cron jobs discovered on ${server.name} will appear here."
                    },
                    actionLabel = if (hasQuery) "Clear Search" else "Refresh",
                    onAction = {
                        if (hasQuery) {
                            viewModel.setServiceQuery("")
                            viewModel.setServiceFilter(ServiceStateFilter.ALL)
                        } else {
                            viewModel.loadServicesAndCron(server)
                        }
                    },
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                item(key = "units-header") {
                    ExpressiveSectionHeader(
                        title = "Systemd Units",
                        count = filteredUnits.size,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }

                if (filteredUnits.isEmpty()) {
                    item(key = "units-empty") {
                        ExpressiveCard(
                            tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = "No matching systemd units.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    itemsIndexed(filteredUnits, key = { _, unit -> "unit-${unit.name}" }) { index, unit ->
                        SystemdUnitGroupedRow(
                            index = index,
                            count = filteredUnits.size,
                            unit = unit,
                            safeReadOnlyMode = prefs.safeReadOnlyMode,
                            onVerb = { verb -> viewModel.performServiceVerb(server, unit, verb) },
                            onLogs = { viewModel.openJournal(server, unit) },
                        )
                    }
                }

                item(key = "cron-header") {
                    ExpressiveSectionHeader(
                        title = "Scheduled Cron Jobs",
                        count = filteredCrons.size,
                        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
                    )
                }

                if (filteredCrons.isEmpty()) {
                    item(key = "crons-empty") {
                        ExpressiveCard(
                            tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = if (state.crons.isEmpty()) {
                                    "No scheduled cron jobs found on this host."
                                } else {
                                    "No cron jobs match '${state.serviceQuery.trim()}'."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    itemsIndexed(filteredCrons, key = { idx, cron -> "cron-$idx-${cron.schedule}-${cron.command}" }) { index, cron ->
                        CronGroupedRow(
                            index = index,
                            count = filteredCrons.size,
                            cron = cron,
                        )
                    }
                }
            }
        }
    }

    state.journalUnit?.let { unit ->
        ModalBottomSheet(onDismissRequest = viewModel::closeJournal) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "journalctl · ${unit.name}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (unit.description.isNotBlank()) {
                            Text(
                                text = unit.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FilledTonalIconButton(
                        onClick = { viewModel.openJournal(server, unit) },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload journalctl")
                    }
                }

                if (state.isJournalLoading) {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                ProcessFeedbackBanner(
                    feedback = state.journalFeedback,
                    onDismiss = viewModel::clearJournalFeedback,
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                ) {
                    Text(
                        text = state.journalLogs,
                        style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                        modifier = Modifier
                            .padding(14.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    state.pendingConfirmation?.let { pending ->
        ActionSafetyDialog(
            title = pending.dialogTitle,
            description = pending.dialogDescription,
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = viewModel::confirmPendingConfirmation,
            onDismiss = viewModel::dismissPendingConfirmation,
        )
    }
}

@Composable
private fun SystemdUnitGroupedRow(
    index: Int,
    count: Int,
    unit: SystemdUnit,
    safeReadOnlyMode: Boolean,
    onVerb: (String) -> Unit,
    onLogs: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val (badgeShape, badgeBg, badgeFg, badgeIcon) = when (unit.activeState) {
        SystemdActiveState.ACTIVE -> Quad(
            ExpressiveBadgeShape.Cookie9Sided,
            design.statusOkContainer,
            design.onStatusOkContainer,
            Icons.Rounded.PlayArrow,
        )
        SystemdActiveState.FAILED -> Quad(
            ExpressiveBadgeShape.SoftBurst,
            design.statusFaultContainer,
            design.onStatusFaultContainer,
            Icons.Rounded.Error,
        )
        SystemdActiveState.RELOADING,
        SystemdActiveState.ACTIVATING,
        SystemdActiveState.DEACTIVATING -> Quad(
            ExpressiveBadgeShape.Sunny,
            design.statusActiveContainer,
            design.onStatusActiveContainer,
            Icons.Rounded.Sync,
        )
        SystemdActiveState.INACTIVE,
        SystemdActiveState.UNKNOWN -> Quad(
            ExpressiveBadgeShape.Diamond,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Rounded.Stop,
        )
    }

    val primary = serviceActionSetFor(unit.activeState)
    val actions = listOf(
        ConnectedPillAction(
            label = if (primary.primaryIsStop) "Stop" else "Start",
            icon = if (primary.primaryIsStop) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
            enabled = !safeReadOnlyMode,
            isDestructive = primary.primaryIsStop,
            onClick = { onVerb(primary.primaryVerb) },
        ),
        ConnectedPillAction(
            label = "Restart",
            icon = Icons.Rounded.Refresh,
            enabled = !safeReadOnlyMode,
            isDestructive = false,
            onClick = { onVerb("restart") },
        ),
        ConnectedPillAction(
            label = "Logs",
            icon = Icons.Rounded.Description,
            enabled = true,
            isDestructive = false,
            onClick = onLogs,
        ),
    )

    ExpressiveGroupedItem(
        index = index,
        count = count,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExpressiveShapeBadge(
                shape = badgeShape,
                containerColor = badgeBg,
                contentColor = badgeFg,
                size = 40.dp,
                icon = badgeIcon,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = unit.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    TonalMetricPill(
                        text = unit.activeState.name.lowercase(),
                        containerColor = badgeBg,
                        contentColor = badgeFg,
                    )
                }
                if (unit.description.isNotBlank()) {
                    Text(
                        text = unit.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        ConnectedActionPillRow(
            actions = actions,
            modifier = Modifier.fillMaxWidth(),
            fillWidth = true,
        )
    }
}

@Composable
private fun CronGroupedRow(
    index: Int,
    count: Int,
    cron: CronEntry,
) {
    val design = LocalGlassrackDesign.current
    ExpressiveGroupedItem(
        index = index,
        count = count,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExpressiveIconTile(
                icon = Icons.Rounded.Schedule,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                size = 38.dp,
                iconSize = 19.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TonalMetricPill(
                        text = cron.schedule,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    if (cron.source.isNotBlank()) {
                        Text(
                            text = cron.source,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = cron.command,
                    style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ProcessFeedbackBanner(
    feedback: OperationFeedback?,
    onDismiss: () -> Unit,
) {
    AnimatedVisibility(visible = feedback != null) {
        val current = feedback ?: return@AnimatedVisibility
        val design = LocalGlassrackDesign.current
        val containerColor = when (current.outcome) {
            OperationOutcome.SUCCESS -> design.statusOkContainer
            OperationOutcome.BLOCKED, OperationOutcome.CANCELLED,
            OperationOutcome.TIMED_OUT, OperationOutcome.RETRYABLE_FAILURE -> design.statusWarnContainer
            OperationOutcome.TERMINAL_FAILURE -> design.statusFaultContainer
        }
        val contentColor = when (current.outcome) {
            OperationOutcome.SUCCESS -> design.onStatusOkContainer
            OperationOutcome.BLOCKED, OperationOutcome.CANCELLED,
            OperationOutcome.TIMED_OUT, OperationOutcome.RETRYABLE_FAILURE -> design.onStatusWarnContainer
            OperationOutcome.TERMINAL_FAILURE -> design.onStatusFaultContainer
        }
        ExpressiveCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            tonalContainerColor = containerColor,
            shape = RoundedCornerShape(18.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = current.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                    modifier = Modifier.weight(1f),
                )
                current.onRetry?.let { retry ->
                    TextButton(onClick = retry) { Text("Retry") }
                }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun TonalMetricPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    val design = LocalGlassrackDesign.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ConnectedActionPillRow(
    actions: List<ConnectedPillAction>,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
) {
    Row(
        modifier = if (fillWidth) modifier else modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        actions.forEachIndexed { index, action ->
            val shape = expressiveHorizontalGroupShape(index, actions.size)
            val containerColor = when {
                !action.enabled -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                action.isDestructive -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val contentColor = when {
                !action.enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                action.isDestructive -> MaterialTheme.colorScheme.onErrorContainer
                else -> MaterialTheme.colorScheme.onSurface
            }
            Surface(
                onClick = action.onClick,
                enabled = action.enabled,
                shape = shape,
                color = containerColor,
                contentColor = contentColor,
                modifier = if (fillWidth) Modifier.weight(1f) else Modifier,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (action.icon != null) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = action.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

// formatPctOneDecimal lives in ProcessDisplayPolicy so the guard is shared and unit-tested.
