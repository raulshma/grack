package com.raulshma.grack.feature.servers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveHeroCard
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ExpressiveSegmentedPillGroup
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.HoldToConfirmPill
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.NavigationMenuButton
import com.raulshma.grack.core.designsystem.StatusBeacon
import com.raulshma.grack.core.designsystem.VicoSparkline
import com.raulshma.grack.core.designsystem.VicoTelemetryChart
import com.raulshma.grack.core.designsystem.WavyMetricBar
import com.raulshma.grack.core.designsystem.WindowWidths
import com.raulshma.grack.core.designsystem.expressiveHorizontalGroupShape
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.requiresRepair
import com.raulshma.grack.core.ssh.isPending
import com.raulshma.grack.core.ssh.statusLabel
import com.raulshma.grack.core.model.PortForwardTunnel
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.TemperatureUnit
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.nodeUpdateConfig
import com.raulshma.grack.core.model.requiresConfirmation
import com.raulshma.grack.core.security.ObserveAppBackground
import com.raulshma.grack.feature.containers.ContainersPane
import com.raulshma.grack.feature.processes.ProcessesPane
import com.raulshma.grack.feature.processes.ServicesAndCronPane
import org.koin.compose.viewmodel.koinViewModel
import kotlin.random.Random

internal const val ServersInventoryPullToRefreshTag = "servers-inventory-pull-to-refresh"

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ServersScreen(
    selectedServerId: String?,
    onSelectServer: (String?) -> Unit,
    onOpenTerminal: (String, String?) -> Unit,
    /** Node-scoped destinations keep the id in the typed route; no command is saved. */
    onOpenFiles: (String) -> Unit = {},
    onOpenUpdates: (String) -> Unit = {},
    onOpenAudit: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    initialOpenAddSheet: Boolean = false,
    onConsumedOpenAddSheet: () -> Unit = {},
    /** Destructive widget tap staged for in-app confirmation (Phase 8); null when none. */
    pendingWidgetContainerAction: WidgetPendingContainerAction? = null,
    onConsumePendingWidgetAction: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    viewModel: ServersViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val clipboard = LocalClipboardManager.current
    // Only the editor identity is saved. Plaintext credentials and pending consent stay in
    // ordinary memory inside AddEditServerSheet; non-secret fields use their own saveable keys.
    var showAllTunnels by remember { mutableStateOf(false) }
    var editorServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var isNewWizard by rememberSaveable { mutableStateOf(false) }
    // A fingerprint trusted during "Test SSH" has no database row to persist into yet.
    // Keep it in the wizard draft so Save writes it instead of re-prompting on first poll.
    var editorTrustedFingerprint by rememberSaveable { mutableStateOf<String?>(null) }
    val showAddEditWizard = remember(
        editorServerId,
        isNewWizard,
        editorTrustedFingerprint,
        state.servers,
        state.preferences.globalPollIntervalSec,
    ) {
        val id = editorServerId ?: return@remember null
        if (isNewWizard) {
            Server(
                id = id,
                name = "",
                primaryHost = "",
                pollIntervalSec = state.preferences.globalPollIntervalSec,
                hostKeyFingerprint = editorTrustedFingerprint,
            )
        } else {
            state.servers.firstOrNull { it.server.id == id }?.server
        }
    }
    fun openNewEditor() {
        editorServerId = "srv-${Random.nextInt(10000, 99999)}"
        isNewWizard = true
        editorTrustedFingerprint = null
    }

    fun setInventoryFilter(dimension: String, value: String) {
        viewModel.setInventoryFilters { filters ->
            when (dimension) {
                "health" -> filters.copy(health = value)
                "freshness" -> filters.copy(freshness = value)
                "update" -> filters.copy(updateState = value)
                else -> filters
            }
        }
    }


    LaunchedEffect(initialOpenAddSheet) {
        if (initialOpenAddSheet) {
            openNewEditor()
            onConsumedOpenAddSheet()
        }
    }

    // A staged widget action whose node no longer exists can never surface; drop it quietly.
    LaunchedEffect(state.servers) {
        viewModel.clearStalePendingWidgetAction(state.servers.map { it.server.id }.toSet())
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWide = maxWidth >= WindowWidths.twoPaneSplit
        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.width(360.dp).fillMaxHeight(),
                ) {
                    ServersInventoryPane(
                        state = state,
                        selectedId = selectedServerId,
                        onSearch = viewModel::setSearch,
                        onTag = viewModel::setSelectedTag,
                        onClearFilters = viewModel::clearInventoryFilters,
                        onSort = viewModel::setSortOption,
                        onSortDirection = viewModel::setSortDirection,
                        onSelect = onSelectServer,
                        onAddClick = ::openNewEditor,
                        onOpenDrawer = onOpenDrawer,
                        isRefreshing = state.pollingServerIds.isNotEmpty(),
                        onRefresh = viewModel::pollAllServers,
                        onTogglePinned = viewModel::togglePinnedNode,
                        onToggleSelected = viewModel::toggleNodeSelection,
                        onBulkAction = viewModel::runBulkAction,
                        onClearSelection = viewModel::clearNodeSelection,
                        onApplyView = viewModel::applySavedView,
                        onSaveView = viewModel::saveCurrentView,
                        onDeleteView = viewModel::deleteSavedView,
                        onSetFilter = ::setInventoryFilter,
                        onOpenAllTunnels = { showAllTunnels = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                val activeRuntime = state.servers.firstOrNull { it.server.id == selectedServerId }
                if (activeRuntime != null) {
                    ServerDetailPane(
                        runtime = activeRuntime,
                        allState = state,
                        showBack = false,
                        onBack = {},
                        onEdit = {
                            editorServerId = activeRuntime.server.id
                            isNewWizard = false
                        },
                        onDelete = {
                            viewModel.deleteServer(activeRuntime.server.id)
                            onSelectServer(null)
                        },
                        onOpenTerminal = onOpenTerminal,
                        onOpenFiles = onOpenFiles,
                        onOpenUpdates = onOpenUpdates,
                        onOpenAudit = onOpenAudit,
                        pendingWidgetAction = pendingWidgetContainerAction,
                        onConsumePendingWidgetAction = onConsumePendingWidgetAction,
                        viewModel = viewModel,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                } else {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ExpressiveEmptyState(
                            icon = Icons.Rounded.Dns,
                            title = "Select or Add a Node",
                            description = "Choose a server from the inventory or onboard a new SSH host to inspect live telemetry.",
                            actionLabel = "Onboard SSH Node",
                            onAction = ::openNewEditor,
                        )
                    }
                }
            }
        } else {
            val activeRuntime = selectedServerId?.let { id -> state.servers.firstOrNull { it.server.id == id } }
            if (activeRuntime == null) {
                ServersInventoryPane(
                    state = state,
                    selectedId = null,
                    onSearch = viewModel::setSearch,
                    onTag = viewModel::setSelectedTag,
                    onClearFilters = viewModel::clearInventoryFilters,
                    onSort = viewModel::setSortOption,
                    onSortDirection = viewModel::setSortDirection,
                    onSelect = onSelectServer,
                    onAddClick = ::openNewEditor,
                    onOpenDrawer = onOpenDrawer,
                    isRefreshing = state.pollingServerIds.isNotEmpty(),
                    onRefresh = viewModel::pollAllServers,
                    onTogglePinned = viewModel::togglePinnedNode,
                    onToggleSelected = viewModel::toggleNodeSelection,
                    onBulkAction = viewModel::runBulkAction,
                    onClearSelection = viewModel::clearNodeSelection,
                    onApplyView = viewModel::applySavedView,
                    onSaveView = viewModel::saveCurrentView,
                    onDeleteView = viewModel::deleteSavedView,
                    onSetFilter = ::setInventoryFilter,
                    onOpenAllTunnels = { showAllTunnels = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ServerDetailPane(
                    runtime = activeRuntime,
                    allState = state,
                    showBack = true,
                    onBack = { onSelectServer(null) },
                    onEdit = {
                        editorServerId = activeRuntime.server.id
                        isNewWizard = false
                    },
                    onDelete = {
                        viewModel.deleteServer(activeRuntime.server.id)
                        onSelectServer(null)
                    },
                    onOpenTerminal = onOpenTerminal,
                    onOpenFiles = onOpenFiles,
                    onOpenUpdates = onOpenUpdates,
                    onOpenAudit = onOpenAudit,
                    pendingWidgetAction = pendingWidgetContainerAction,
                    onConsumePendingWidgetAction = onConsumePendingWidgetAction,
                    viewModel = viewModel,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }

    showAddEditWizard?.let { draft ->
        AddEditServerSheet(
            initial = draft,
            isNew = isNewWizard,
            allServers = state.servers.map { it.server },
            sshKeys = state.sshKeys,
            sudoSecretServerIds = state.sudoSecretServerIds,
            initialUpdateConfig = state.preferences.nodeUpdateConfig(draft.id),
            testStatus = state.serverStatusMessages[draft.id],
            isTesting = draft.id in state.testingServerIds,
            onTest = { srv, pw -> viewModel.testConnection(srv, pw, trustFirst = false) },
            onSave = { srv, secrets, updateCfg, onResult ->
                viewModel.saveServer(srv, secrets, onResult, nodeUpdateConfig = updateCfg)
            },
            onDismiss = {
                editorServerId = null
                isNewWizard = false
                editorTrustedFingerprint = null
            },
        )
    }

    state.hostKeyChallenge?.let { challenge ->
        HostKeyChallengeDialog(
            challenge = challenge,
            onTrust = {
                if (isNewWizard && editorServerId == challenge.serverId) {
                    editorTrustedFingerprint = challenge.fingerprintSha256
                }
                viewModel.acceptChallenge(challenge)
            },
            onDismiss = { viewModel.dismissChallenge(challenge) },
        )
    }

    if (showAllTunnels) {
        GlobalTunnelsSheet(
            tunnels = state.tunnels,
            servers = state.servers.map { it.server },
            activeTunnelIds = state.activeTunnelIds,
            runtimeByServer = viewModel.networkFilesStates.value,
            onCopyEndpoint = { endpoint -> clipboard.setText(AnnotatedString(endpoint)) },
            onDismiss = { showAllTunnels = false },
            onToggle = { tunnel, server -> viewModel.toggleTunnel(tunnel, server) },
            onMessage = { id, message -> viewModel.setNetworkFilesMessage(id, message) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServersInventoryPane(
    state: ServersUiState,
    selectedId: String?,
    onSearch: (String) -> Unit,
    onTag: (String) -> Unit,
    onClearFilters: () -> Unit,
    onSort: (ServersSortOption) -> Unit,
    onSortDirection: (ServersSortDirection) -> Unit,
    onSelect: (String) -> Unit,
    onAddClick: () -> Unit,
    onOpenDrawer: () -> Unit,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onTogglePinned: (String) -> Unit,
    onToggleSelected: (String) -> Unit,
    onBulkAction: (BulkNodeAction) -> Unit,
    onClearSelection: () -> Unit,
    onApplyView: (com.raulshma.grack.core.model.SavedInventoryView) -> Unit,
    onSaveView: (String) -> Unit,
    onDeleteView: (String) -> Unit,
    onSetFilter: (String, String) -> Unit,
    onOpenAllTunnels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = LocalGlassrackDesign.current
    var viewsExpanded by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var showSaveViewDialog by rememberSaveable { mutableStateOf(false) }
    var newViewName by rememberSaveable { mutableStateOf("") }
    var activeViewId by remember { mutableStateOf<String?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    LaunchedEffect(state.selectedNodeIds.isNotEmpty()) {
        if (state.selectedNodeIds.isNotEmpty()) selectionMode = true
    }
    // Search and tag live in their own controls; the sheet only counts the three triage
    // dimensions it owns so its badge never claims a filter the sheet cannot clear.
    val activeFilterCount = listOf(
        state.inventoryFilters.health != "ALL",
        state.inventoryFilters.freshness != "ALL",
        state.inventoryFilters.updateState != "ALL",
    ).count { it }
    val activeSavedView = state.preferences.savedInventoryViews.firstOrNull { it.id == activeViewId }
    val activeViewName = activeSavedView?.name.orEmpty()
    val activeViewWasEdited = activeSavedView?.toFilters()?.let { it != state.inventoryFilters } == true
    val allTags = remember(state.servers) {
        listOf("All") + state.servers.flatMap { listOf(it.server.groupTag) + it.server.tags }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }
    val filtered = remember(
        state.servers, state.inventoryFilters, state.nodeFreshness, state.preferences.pinnedServerIds,
    ) {
        pinInventory(
            filterInventory(
                entries = state.servers,
                filters = state.inventoryFilters,
                freshness = state.nodeFreshness,
                allServers = state.servers.map { it.server },
            ),
            state.preferences.pinnedServerIds.toSet(),
        )
    }

    // Pull-to-refresh arms only on the inventory list itself: the detail pane (whose header
    // collapses on its own nested scroll chain) is never wrapped, and the empty/filter states
    // have no scrollable child so the gesture cannot fire there either.
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                NavigationMenuButton(onClick = onOpenDrawer)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = inventoryResultSummary(
                            filtered.size,
                            state.servers.size,
                            state.inventoryFilters,
                        ),
                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = onOpenAllTunnels,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 38.dp),
                ) { Text("Tunnels", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold) }
                Button(
                    onClick = onAddClick,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 38.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Node", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        ExpressiveSearchField(
            query = state.searchQuery,
            onQueryChange = onSearch,
            placeholder = "Search nodes, tags, or hosts...",
            modifier = Modifier.padding(horizontal = 16.dp),
        )

        // Unified utility bar: Sort, Filters, Views, Select, and Clear share one compact scrollable row.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InventorySortPill(
                selected = state.sortOption,
                onSelected = onSort,
            )
            if (state.sortOption != ServersSortOption.CUSTOM) {
                Surface(
                    onClick = {
                        onSortDirection(
                            if (state.sortDirection == ServersSortDirection.NATURAL) {
                                ServersSortDirection.REVERSED
                            } else {
                                ServersSortDirection.NATURAL
                            },
                        )
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics {
                        contentDescription = "${state.sortOption.label} sort order, " +
                            if (state.sortDirection == ServersSortDirection.NATURAL) "default" else "reversed"
                    },
                ) {
                    Text(
                        text = if (state.sortDirection == ServersSortDirection.NATURAL) "Default" else "Reverse",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            Surface(
                onClick = { showFilters = true },
                shape = RoundedCornerShape(999.dp),
                color = if (activeFilterCount > 0) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (activeFilterCount > 0) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.testTag("inventory-filters-open"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        Icons.Rounded.FilterList,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (activeFilterCount == 0) "Filters" else "Filters ($activeFilterCount)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Box {
                Surface(
                    onClick = { viewsExpanded = true },
                    shape = RoundedCornerShape(999.dp),
                    color = if (activeSavedView != null) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (activeSavedView != null) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Text(
                        text = if (activeSavedView == null) {
                            "Views"
                        } else {
                            "$activeViewName${if (activeViewWasEdited) " · Edited" else ""}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
                DropdownMenu(expanded = viewsExpanded, onDismissRequest = { viewsExpanded = false }) {
                    state.preferences.savedInventoryViews.forEach { view ->
                        DropdownMenuItem(
                            text = { Text(view.name) },
                            onClick = {
                                viewsExpanded = false
                                activeViewId = view.id
                                onApplyView(view)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Save current view") },
                        onClick = {
                            viewsExpanded = false
                            newViewName = ""
                            showSaveViewDialog = true
                        },
                    )
                    activeViewId?.let { id ->
                        DropdownMenuItem(
                            text = { Text("Delete this view") },
                            onClick = { viewsExpanded = false; onDeleteView(id); activeViewId = null },
                        )
                    }
                }
            }
            Surface(
                onClick = {
                    if (selectionMode) {
                        onClearSelection()
                        selectionMode = false
                    } else {
                        selectionMode = true
                    }
                },
                shape = RoundedCornerShape(999.dp),
                color = if (selectionMode) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (selectionMode) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            ) {
                Text(
                    text = if (selectionMode) "Done (${state.selectedNodeIds.size})" else "Select nodes",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
            if (activeFilterCount > 0 || state.searchQuery.isNotBlank() || state.selectedTag != "All") {
                Surface(
                    onClick = onClearFilters,
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        if (allTags.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                allTags.forEach { tag ->
                    val selected = state.selectedTag == tag
                    Surface(
                        onClick = { onTag(tag) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ) {
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // The list owns the remaining height so the selection bar below can never be pushed
        // off screen by a fillMaxSize() list when a node is selected.
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
            state.servers.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Dns,
                        title = "No Nodes Configured",
                        description = "Add a Linux server, Raspberry Pi, or Docker host over SSH to start monitoring.",
                        actionLabel = "Onboard SSH Node",
                        onAction = onAddClick,
                    )
                }
            }
            filtered.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    ExpressiveCard(
                        tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Text(
                            text = "No Matching Nodes",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = inventoryRecoveryMessage(state.inventoryFilters),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = onClearFilters,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Clear Filters")
                        }
                    }
                }
            }
            else -> {
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.testTag(ServersInventoryPullToRefreshTag),
                ) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        itemsIndexed(filtered, key = { _, rt -> rt.server.id }) { index, rt ->
                            val metric = rt.latestMetric
                            val isPinned = rt.server.id in state.preferences.pinnedServerIds
                            val isNodeChecked = rt.server.id in state.selectedNodeIds
                            val isSelected = rt.server.id == selectedId || (selectionMode && isNodeChecked)
                            val containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            }
                            val contentColor = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                            val mutedColor = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val primaryDisk = remember(metric?.disks) {
                                metric?.disks?.firstOrNull { it.mountPoint == "/" }
                                    ?: metric?.disks?.maxByOrNull { it.usedPercent }
                            }

                            ExpressiveGroupedItem(
                                index = index,
                                count = filtered.size,
                                containerColor = containerColor,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                onClick = {
                                    if (selectionMode) onToggleSelected(rt.server.id) else onSelect(rt.server.id)
                                },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    StatusBeacon(health = rt.health, size = 10.dp)
                                    ExpressiveIconTile(
                                        icon = if (rt.server.capabilities.isRaspberryPi) {
                                            Icons.Rounded.DeveloperBoard
                                        } else {
                                            Icons.Rounded.Dns
                                        },
                                        containerColor = if (isSelected) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        },
                                        contentColor = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        },
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = rt.server.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = contentColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${rt.server.username}@${rt.server.primaryHost}:${rt.server.port}",
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = mutedColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        // The same controller-derived freshness Overview and
                                        // details show: cached data is never called offline.
                                        state.credentialReadiness[rt.server.id]?.takeIf { it.requiresRepair() }?.let { readiness ->
                                            Text(
                                                text = "Credentials need repair: ${readiness.name}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = design.statusFault,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.semantics {
                                                    stateDescription = "Credential readiness: ${readiness.name}; repair required"
                                                },
                                            )
                                        }
                                        state.nodeFreshness[rt.server.id]?.let { freshness ->
                                            Text(
                                                text = freshness.label(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = when (freshness.status) {
                                                    com.raulshma.grack.core.ssh.NodeFreshness.OFFLINE,
                                                    com.raulshma.grack.core.ssh.NodeFreshness.STALE -> design.statusFault
                                                    com.raulshma.grack.core.ssh.NodeFreshness.LIVE -> design.statusOk
                                                    else -> mutedColor
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        if (metric != null && !selectionMode) {
                                            MetricPillBadge(
                                                text = TelemetryDisplayPolicy.latencyOrDash(metric.latencyMs),
                                                containerColor = if (isSelected) {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                                },
                                                contentColor = contentColor,
                                            )
                                        }
                                        IconButton(
                                            onClick = { onTogglePinned(rt.server.id) },
                                            modifier = Modifier.size(48.dp).testTag("inventory-pin-${rt.server.id}"),
                                        ) {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = if (isPinned) {
                                                    "Unpin ${rt.server.name}"
                                                } else {
                                                    "Pin ${rt.server.name}"
                                                },
                                                tint = if (isPinned) {
                                                    if (isSelected) contentColor else MaterialTheme.colorScheme.primary
                                                } else {
                                                    mutedColor.copy(alpha = 0.65f)
                                                },
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        if (selectionMode) {
                                            IconButton(
                                                onClick = { onToggleSelected(rt.server.id) },
                                                modifier = Modifier.size(48.dp).testTag("inventory-select-${rt.server.id}")
                                                    .semantics {
                                                        stateDescription = if (isNodeChecked) {
                                                            "Selected"
                                                        } else {
                                                            "Not selected"
                                                        }
                                                    },
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Check,
                                                    contentDescription = if (isNodeChecked) {
                                                        "Deselect ${rt.server.name}"
                                                    } else {
                                                        "Select ${rt.server.name}"
                                                    },
                                                    tint = if (isNodeChecked) {
                                                        if (isSelected) contentColor else MaterialTheme.colorScheme.primary
                                                    } else {
                                                        mutedColor
                                                    },
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                // Compact inline telemetry + sparkline row: keeps CPU, RAM, Disk, and
                                // recent CPU trend scannable on one line without blank trailing space.
                                if (metric != null || rt.history.size >= 2) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (metric != null) {
                                            val pillBg = if (isSelected) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHigh
                                            }
                                            val cpuBg = if (isSelected) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            }
                                            val cpuFg = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer
                                            }
                                            FlowRow(
                                                modifier = Modifier.weight(1f),
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                MetricPillBadge(
                                                    text = "CPU ${Formatters.formatPercent(metric.cpuPct)}",
                                                    containerColor = cpuBg,
                                                    contentColor = cpuFg,
                                                )
                                                MetricPillBadge(
                                                    text = "RAM ${Formatters.formatPercent(metric.memPct)}",
                                                    containerColor = pillBg,
                                                    contentColor = contentColor,
                                                )
                                                if (primaryDisk != null) {
                                                    MetricPillBadge(
                                                        text = "Disk ${primaryDisk.usedPercent}%",
                                                        containerColor = pillBg,
                                                        contentColor = contentColor,
                                                    )
                                                }
                                                if (selectionMode) {
                                                    MetricPillBadge(
                                                        text = TelemetryDisplayPolicy.latencyOrDash(metric.latencyMs),
                                                        containerColor = pillBg,
                                                        contentColor = contentColor,
                                                    )
                                                } else if (metric.tempC != null) {
                                                    MetricPillBadge(
                                                        text = Formatters.formatTemperature(metric.tempC, state.preferences.temperatureUnit),
                                                        containerColor = pillBg,
                                                        contentColor = contentColor,
                                                    )
                                                } else if (metric.totalContainers > 0) {
                                                    MetricPillBadge(
                                                        text = "Ctrs ${metric.runningContainers}/${metric.totalContainers}",
                                                        containerColor = pillBg,
                                                        contentColor = contentColor,
                                                    )
                                                }
                                            }
                                        } else {
                                            Spacer(Modifier.weight(1f))
                                        }
                                        if (rt.history.size >= 2) {
                                            VicoSparkline(
                                                values = rt.history.map { it.cpuPct },
                                                lineColor = when (rt.health) {
                                                    ServerHealth.ONLINE -> design.statusOk
                                                    ServerHealth.WARNING -> design.statusWarn
                                                    ServerHealth.OFFLINE -> design.statusFault
                                                    ServerHealth.CONNECTING, ServerHealth.UNKNOWN -> design.statusActive
                                                },
                                                modifier = Modifier
                                                    .width(84.dp)
                                                    .height(22.dp)
                                                    .clearAndSetSemantics { },
                                            )
                                        }
                                    }
                                }

                                val freshness = state.nodeFreshness[rt.server.id]
                                val showError = rt.lastError != null &&
                                    freshness?.status != com.raulshma.grack.core.ssh.NodeFreshness.PAUSED
                                val bulkReceipt = state.bulkReceipts[rt.server.id]
                                if (showError || bulkReceipt != null) {
                                    Spacer(Modifier.height(6.dp))
                                    if (showError) {
                                        Text(
                                            text = "Last attempt failed: ${rt.lastError}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) contentColor else design.statusFault,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (bulkReceipt != null) {
                                        Text(
                                            text = bulkReceipt,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (bulkReceipt.startsWith("Blocked") || bulkReceipt.startsWith("Failed")) {
                                                design.statusFault
                                            } else {
                                                mutedColor
                                            },
                                            maxLines = 2,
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

        if (state.selectedNodeIds.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("bulk-action-bar"),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(
                        "${state.selectedNodeIds.size} node(s) selected",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "Poll" to BulkNodeAction.POLL,
                            "Wake" to BulkNodeAction.WAKE,
                            "Check updates" to BulkNodeAction.CHECK_UPDATES,
                        ).forEach { (label, action) ->
                            Button(
                                onClick = { onBulkAction(action) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(label) }
                        }
                    }
                }
            }
        }

        if (showFilters) {
            ModalBottomSheet(onDismissRequest = { showFilters = false }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Filter nodes", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = onClearFilters) { Text("Clear all") }
                    }
                    FilterSection(
                        title = "Health",
                        options = InventoryHealthOptions,
                        selected = state.inventoryFilters.health,
                        tagPrefix = "",
                        onSelected = { onSetFilter("health", it) },
                    )
                    FilterSection(
                        title = "Freshness",
                        options = InventoryFreshnessOptions,
                        selected = state.inventoryFilters.freshness,
                        tagPrefix = "F:",
                        onSelected = { onSetFilter("freshness", it) },
                    )
                    FilterSection(
                        title = "Updates",
                        options = InventoryUpdateOptions,
                        selected = state.inventoryFilters.updateState,
                        tagPrefix = "U:",
                        onSelected = { onSetFilter("update", it) },
                    )
                    FilledTonalButton(
                        onClick = { showFilters = false },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Show ${filtered.size} ${if (filtered.size == 1) "node" else "nodes"}")
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        if (showSaveViewDialog) {
            AlertDialog(
                onDismissRequest = { showSaveViewDialog = false },
                title = { Text("Save inventory view") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Save the current search, tag, health, freshness, and update filters for quick access.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = newViewName,
                            onValueChange = { newViewName = it.take(80) },
                            label = { Text("View name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = newViewName.isNotBlank(),
                        onClick = {
                            onSaveView(newViewName.trim())
                            showSaveViewDialog = false
                        },
                    ) { Text("Save view") }
                },
                dismissButton = {
                    TextButton(onClick = { showSaveViewDialog = false }) { Text("Cancel") }
                },
            )
        }
    }
}

/** One named triage dimension of the filter sheet. Raw values stay in the view state; only
 * the visible label is humanized, so saved views and TalkBack never see an F:/U: prefix. */
@Composable
private fun FilterSection(
    title: String,
    options: List<String>,
    selected: String,
    tagPrefix: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { value ->
                FilterChoiceChip(
                    label = value.lowercase().replaceFirstChar { it.uppercaseChar() },
                    selected = selected == value,
                    onClick = { onSelected(value) },
                    tag = "inventory-filter-$tagPrefix$value",
                )
            }
        }
    }
}

/**
 * Compact sort selector (Phase E): one pill that shows the active order and opens a dropdown
 * of [ServersSortOption] entries. Rendered as the leading item of the inventory filter row;
 * the check column is reserved in every item so opening the menu never shifts label text.
 */
@Composable
private fun FilterChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String? = null,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag ?: "inventory-filter-$label"),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun InventorySortPill(
    selected: ServersSortOption,
    onSelected: (ServersSortOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "Sort · ${selected.label}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            ServersSortOption.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = if (option == selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelected(option)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerDetailPane(
    runtime: ServerRuntimeState,
    allState: ServersUiState,
    showBack: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenTerminal: (String, String?) -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenUpdates: (String) -> Unit,
    onOpenAudit: (String) -> Unit,
    pendingWidgetAction: WidgetPendingContainerAction?,
    onConsumePendingWidgetAction: () -> Unit,
    viewModel: ServersViewModel,
    modifier: Modifier = Modifier,
) {
    val design = LocalGlassrackDesign.current
    val clipboard = LocalClipboardManager.current
    val server = runtime.server
    var selectedTab by rememberSaveable(server.id) { mutableIntStateOf(0) }
    val tabs = listOf("Overview", "Containers", "Processes", "Services", "Network")
    var confirmPowerAction by remember { mutableStateOf<Boolean?>(null) }
    var confirmDeleteNode by remember { mutableStateOf(false) }
    var showNodeActions by rememberSaveable(server.id) { mutableStateOf(false) }
    val tabScrollState = rememberScrollState()
    val tabBringIntoViewRequesters = remember(tabs.size) { List(tabs.size) { BringIntoViewRequester() } }
    LaunchedEffect(selectedTab) {
        tabBringIntoViewRequesters.getOrNull(selectedTab)?.bringIntoView()
    }

    // Phase 5 (request #4): collapsing detail header. One state + one connection cover all
    // five detail tabs; showing a different node resets the header to expanded.
    val settleScope = rememberCoroutineScope()
    val headerState = remember(server.id, settleScope) { CollapsingDetailHeaderState(settleScope) }
    val headerConnection = remember(headerState) { headerState.nestedScrollConnection() }

    val heroContainerColor = when (runtime.health) {
        ServerHealth.OFFLINE -> MaterialTheme.colorScheme.errorContainer
        ServerHealth.WARNING -> design.statusWarnContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val heroContentColor = when (runtime.health) {
        ServerHealth.OFFLINE -> MaterialTheme.colorScheme.onErrorContainer
        ServerHealth.WARNING -> design.onStatusWarnContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val heroBadgeIcon = when (runtime.health) {
        ServerHealth.ONLINE -> Icons.Rounded.CheckCircle
        ServerHealth.WARNING -> Icons.Rounded.Warning
        ServerHealth.OFFLINE -> Icons.Rounded.CloudOff
        ServerHealth.CONNECTING -> Icons.Rounded.Sync
        ServerHealth.UNKNOWN -> Icons.Rounded.Dns
    }
    val subtitleText = remember(server) {
        listOfNotNull(
            server.primaryHost.takeIf { it.isNotBlank() },
            server.capabilities.distro.takeIf { it.isNotBlank() },
            server.capabilities.arch.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    val heroActions = buildList {
        add(HeroActionItem("SSH", Icons.Rounded.Terminal, isPrimaryInHero = true) { onOpenTerminal(server.id, null) })
        add(HeroActionItem("Poll", Icons.Rounded.Refresh) { viewModel.pollServer(server) })
        add(HeroActionItem("Actions", Icons.Rounded.MoreVert) { showNodeActions = true })
        add(HeroActionItem("Reconnect", Icons.Rounded.RestartAlt, showInHero = false) { viewModel.reconnectServer(server) })
        if (server.macAddress.isNotBlank()) {
            add(HeroActionItem("Wake", Icons.Rounded.Bolt, showInHero = false) { viewModel.wakeServer(server) })
        }
        add(HeroActionItem("Edit", Icons.Rounded.Edit, iconOnlyInHero = true, onClick = onEdit))
        add(
            HeroActionItem(
                label = "Delete",
                icon = Icons.Rounded.Delete,
                isDestructive = true,
                iconOnlyInHero = true,
                onClick = {
                    if (requiresConfirmation(actionIsDestructive = true, prefs = allState.preferences)) {
                        confirmDeleteNode = true
                    } else {
                        onDelete()
                    }
                },
            ),
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Blocked host-key challenge: the dialog is dismissed, but the node keeps failing its
        // polls until the key is reviewed — surface a persistent banner instead of silence.
        runtime.pendingHostKeyChallenge?.let { challenge ->
            if (challenge == allState.dismissedHostKeyChallenge) {
                ExpressiveCard(
                    tonalContainerColor = design.statusWarnContainer,
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Security,
                            contentDescription = null,
                            tint = design.onStatusWarnContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Host key needs review — connections to ${server.name} stay blocked",
                            style = MaterialTheme.typography.bodySmall,
                            color = design.onStatusWarnContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.reviewHostKey(challenge) }) {
                            Text("Review host key")
                        }
                    }
                }
            }
        }
        if (showBack) {
            // The whole row is the back target: tapping the label used to do nothing while
            // only the icon worked. One merged node keeps TalkBack from announcing two
            // separate back buttons for the same action.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .clickable(onClick = onBack)
                        .padding(vertical = 2.dp, horizontal = 2.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "Back to Nodes"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp).clearAndSetSemantics { },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = "Back to Nodes",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                runtime.latestMetric?.latencyMs?.let { latencyMs ->
                    MetricPillBadge(
                        text = TelemetryDisplayPolicy.latencyOrDash(latencyMs),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Phase 5: the hero collapses before the active pane's LazyColumn scrolls and expands
        // again from leftover scroll at the top (NestedScrollConnection below); a spring
        // settles mid-way stops, and a tab switch or compact-row tap expands it. Heights are
        // measured, so this works unchanged in the phone and the >=780dp split layout.
        CollapsingDetailHeader(
            state = headerState,
            heroActions = heroActions,
            runtime = runtime,
            containerColor = heroContainerColor,
            contentColor = heroContentColor,
            badgeIcon = heroBadgeIcon,
            hero = { actions ->
                ExpressiveHeroCard(
                    headline = server.name,
                    subtitle = subtitleText.ifBlank { "${server.username}@${server.primaryHost}:${server.port}" },
                    eyebrow = buildString {
                        append(server.groupTag)
                        append(" · ")
                        append(runtime.health.name)
                        allState.nodeFreshness[server.id]?.let { append(" · ${it.label()}") }
                    },
                    containerColor = heroContainerColor,
                    contentColor = heroContentColor,
                    badgeIcon = heroBadgeIcon,
                    badgeShape = ExpressiveBadgeShape.Cookie9Sided,
                    compact = true,
                    body = allState.nodeFreshness[server.id]?.let { freshness ->
                        {
                            Text(
                                text = "Last successful sample: ${freshness.lastSuccessfulSampleLabel()}",
                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                color = heroContentColor.copy(alpha = 0.78f),
                            )
                        }
                    },
                    actions = actions,
                )
            },
        )

        // Hero feedback (Phase 1C item 4): Wake/Poll/Reboot results land in the shared
        // status message; surface them here so they are not only visible in the edit sheet.
        val serverMessage = allState.serverStatusMessages[server.id]
        AnimatedVisibility(visible = serverMessage != null) {
            serverMessage?.let { msg ->
                val isFailed = msg.startsWith("Failed", ignoreCase = true) ||
                    msg.startsWith("WoL error", ignoreCase = true) ||
                    msg.startsWith("Poll failed", ignoreCase = true) ||
                    msg.startsWith("Blocked", ignoreCase = true)
                Surface(
                    color = if (isFailed) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (isFailed) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.clearMessage(server.id) }) {
                            Text("OK")
                        }
                    }
                }
            }
        }

        com.raulshma.grack.core.model.NodeUpdateReport.fromJson(server.updateReportJson)?.maintenance?.let { maintenance ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (maintenance.isPending) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics {
                    stateDescription = "Maintenance status: ${maintenance.statusLabel()}"
                },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Maintenance: ${maintenance.statusLabel()}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (maintenance.isPending) {
                        TextButton(onClick = { viewModel.dismissMaintenance(server) }) { Text("Dismiss") }
                    }
                }
            }
        }
        allState.maintenanceErrors[server.id]?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }

        // One scrollable row: compact pill height keeps all five detail tabs easy to scan
        // while maximizing vertical room for live telemetry below.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(tabScrollState)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, title ->
                val isSelected = selectedTab == idx
                Surface(
                    // Phase 5: switching tabs re-expands the collapsing header.
                    onClick = {
                        selectedTab = idx
                        headerState.expandAnimated()
                    },
                    shape = RoundedCornerShape(999.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .bringIntoViewRequester(tabBringIntoViewRequesters[idx])
                        .heightIn(min = 38.dp)
                        .semantics {
                            selected = isSelected
                            role = Role.Tab
                        },
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // One nested scroll connection for all five tabs: whichever LazyColumn is active
        // dispatches through this container and drives the collapsing header above. No
        // callbacks into the panes (the v4 approach, dropped in v5).
        Box(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(headerConnection),
        ) {
            when (selectedTab) {
                0 -> ServerOverviewTab(
                    runtime = runtime,
                    prefs = allState.preferences,
                    viewModel = viewModel,
                    onWake = { viewModel.wakeServer(server) },
                    onReboot = {
                        if (requiresConfirmation(actionIsDestructive = true, prefs = allState.preferences)) {
                            confirmPowerAction = true
                        } else {
                            viewModel.rebootOrShutdown(server, reboot = true)
                        }
                    },
                    onShutdown = {
                        if (requiresConfirmation(actionIsDestructive = true, prefs = allState.preferences)) {
                            confirmPowerAction = false
                        } else {
                            viewModel.rebootOrShutdown(server, reboot = false)
                        }
                    },
                    onOpenTerminal = { cmd -> onOpenTerminal(server.id, cmd) },
                )
                1 -> ContainersPane(
                    server = server,
                    onOpenExecShell = { id, cmd -> onOpenTerminal(id, cmd) },
                )
                2 -> ProcessesPane(server = server)
                3 -> ServicesAndCronPane(server = server)
                4 -> NetworkTab(
                    server = server,
                    tunnels = allState.tunnels.filter { it.serverId == server.id },
                    activeTunnelIds = allState.activeTunnelIds,
                    prefs = allState.preferences,
                    viewModel = viewModel,
                )
            }
        }
    }

    confirmPowerAction?.let { isReboot ->
        ActionSafetyDialog(
            title = if (isReboot) "Reboot ${server.name}?" else "Shutdown ${server.name}?",
            description = "This sends an immediate power signal to ${server.primaryHost}.",
            confirmationLevel = allState.preferences.destructiveConfirmation,
            onConfirm = {
                confirmPowerAction = null
                viewModel.rebootOrShutdown(server, isReboot)
            },
            onDismiss = { confirmPowerAction = null },
        )
    }

    // Phase 8: a destructive widget tap deep-linked here with the action staged; the
    // in-app dialog completes the UX the widget cannot provide. Execution (or the BLOCKED
    // audit on dismiss) happens from this side; dismissing also clears the deep-link marker.
    if (pendingWidgetAction != null && pendingWidgetAction.serverId == server.id) {
        ActionSafetyDialog(
            title = "${pendingWidgetAction.action.label} ${pendingWidgetAction.containerName}?",
            description = "Requested from a home-screen widget. This will " +
                "${pendingWidgetAction.action.label.lowercase()} container " +
                "'${pendingWidgetAction.containerName}' on ${server.name}.",
            confirmationLevel = allState.preferences.destructiveConfirmation,
            onConfirm = {
                viewModel.confirmPendingWidgetAction(server)
                onConsumePendingWidgetAction()
            },
            onDismiss = {
                viewModel.dismissPendingWidgetAction(server)
                onConsumePendingWidgetAction()
            },
        )
    }

    if (showNodeActions) {
        NodeActionsSheet(
            server = server,
            onDismiss = { showNodeActions = false },
            onOpenFiles = { showNodeActions = false; onOpenFiles(server.id) },
            onOpenTerminal = { showNodeActions = false; onOpenTerminal(server.id, null) },
            onReconnect = { showNodeActions = false; viewModel.reconnectServer(server) },
            onUpdates = { showNodeActions = false; onOpenUpdates(server.id) },
            onLogsServices = {
                showNodeActions = false
                selectedTab = 3
                headerState.expandAnimated()
            },
            onAudit = { showNodeActions = false; onOpenAudit(server.name) },
            onTunnels = {
                showNodeActions = false
                selectedTab = 4
                headerState.expandAnimated()
            },
            onWake = { showNodeActions = false; viewModel.wakeServer(server) },
            onEdit = { showNodeActions = false; onEdit() },
            onDelete = {
                showNodeActions = false
                if (requiresConfirmation(actionIsDestructive = true, prefs = allState.preferences)) {
                    confirmDeleteNode = true
                } else {
                    onDelete()
                }
            },
            onCopyHost = {
                showNodeActions = false
                clipboard.setText(AnnotatedString("ssh ${server.username}@${server.primaryHost} -p ${server.port}"))
                viewModel.setServerMessage(server.id, "Copied SSH endpoint for ${server.name}")
            },
        )
    }

    if (confirmDeleteNode) {
        ActionSafetyDialog(
            title = "Delete ${server.name}?",
            description = "This removes ${server.primaryHost} and its stored configuration from GRack.",
            confirmationLevel = allState.preferences.destructiveConfirmation,
            onConfirm = {
                confirmDeleteNode = false
                onDelete()
            },
            onDismiss = { confirmDeleteNode = false },
        )
    }
}

/**
 * Compact (collapsed) detail header, Phase 5: node name, Cookie9Sided health badge, host +
 * latency, the SSH action, and an overflow menu holding the remaining hero actions. The
 * pinned tab pills below never collapse away. Tapping the row (outside the SSH pill and the
 * overflow) re-expands the hero; interactive elements stay disabled while the row is still
 * fading in so neither header half steals taps mid-transition.
 */
@Composable
internal fun CompactDetailHeaderRow(
    runtime: ServerRuntimeState,
    containerColor: Color,
    contentColor: Color,
    badgeIcon: ImageVector,
    sshAction: HeroActionItem?,
    overflowActions: List<HeroActionItem>,
    isInteractive: Boolean,
    onExpand: () -> Unit,
    onMeasuredHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = LocalGlassrackDesign.current
    val server = runtime.server
    val latency = runtime.latestMetric?.latencyMs
    var overflowExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { onMeasuredHeight(it.height) }
            .clickable(enabled = isInteractive, onClick = onExpand)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ExpressiveShapeBadge(
            shape = ExpressiveBadgeShape.Cookie9Sided,
            containerColor = containerColor,
            contentColor = contentColor,
            size = 30.dp,
            icon = badgeIcon,
            contentDescription = runtime.health.name.lowercase().replaceFirstChar { it.uppercase() },
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = server.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(server.username)
                    append("@")
                    append(server.primaryHost)
                    latency?.let { append(" · ${it}ms") }
                },
                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (sshAction != null) {
            Surface(
                onClick = sshAction.onClick,
                enabled = isInteractive,
                shape = RoundedCornerShape(999.dp),
                color = contentColor.copy(alpha = 0.14f),
                contentColor = contentColor,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = sshAction.icon,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = sshAction.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
        Box {
            IconButton(
                onClick = { overflowExpanded = true },
                enabled = isInteractive,
            ) {
                Icon(
                    Icons.Rounded.MoreVert,
                    contentDescription = "More actions for ${server.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
            ) {
                overflowActions.forEach { action ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = action.label,
                                color = if (action.isDestructive) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    Color.Unspecified
                                },
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = action.icon,
                                contentDescription = null,
                                tint = if (action.isDestructive) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        },
                        onClick = {
                            overflowExpanded = false
                            action.onClick()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerOverviewTab(
    runtime: ServerRuntimeState,
    prefs: UserPreferences,
    viewModel: ServersViewModel,
    onWake: () -> Unit,
    onReboot: () -> Unit,
    onShutdown: () -> Unit,
    onOpenTerminal: (String?) -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val metric = runtime.latestMetric
    val server = runtime.server
    val accent = Color(server.accentColorHex)
    val memorySummary = metric?.let {
        "${Formatters.formatBytes(it.memUsedBytes, prefs.storageUnit)} / " +
            Formatters.formatBytes(it.memTotalBytes, prefs.storageUnit)
    } ?: "—"
    val uptimeSummary = metric?.let { "Up ${Formatters.formatUptime(it.uptimeSec)}" } ?: "Uptime —"
    val primaryDisk = remember(metric?.disks) {
        metric?.disks?.firstOrNull { it.mountPoint == "/" } ?: metric?.disks?.maxByOrNull { it.usedPercent }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Paired 2-column tonal stat cards
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OverviewStatTile(
                        label = "CPU",
                        value = TelemetryDisplayPolicy.percentOrDash(metric?.cpuPct),
                        subtitle = "Load ${TelemetryDisplayPolicy.loadOrDash(metric?.load1m)}",
                        icon = Icons.Rounded.Speed,
                        badgeShape = ExpressiveBadgeShape.Cookie9Sided,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        progress = metric?.let { TelemetryDisplayPolicy.fractionForBar(it.cpuPct) },
                        modifier = Modifier.weight(1f),
                    )
                    OverviewStatTile(
                        label = "Memory",
                        value = TelemetryDisplayPolicy.percentOrDash(metric?.memPct),
                        subtitle = memorySummary,
                        icon = Icons.Rounded.Memory,
                        badgeShape = ExpressiveBadgeShape.Cookie7Sided,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        progress = metric?.let { TelemetryDisplayPolicy.fractionForBar(it.memPct) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OverviewStatTile(
                        label = "Disk",
                        value = primaryDisk?.let { "${it.usedPercent}%" } ?: "—",
                        subtitle = primaryDisk?.let {
                            "${it.mountPoint} · ${Formatters.formatBytes(it.usedBytes, prefs.storageUnit)}"
                        } ?: "No mounts",
                        icon = Icons.Rounded.Storage,
                        badgeShape = ExpressiveBadgeShape.SoftBurst,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        progress = primaryDisk?.let { (it.usedPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.weight(1f),
                    )
                    OverviewStatTile(
                        label = "Temp",
                        value = Formatters.formatTemperature(metric?.tempC, prefs.temperatureUnit),
                        subtitle = uptimeSummary,
                        icon = Icons.Rounded.Thermostat,
                        badgeShape = ExpressiveBadgeShape.Sunny,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Live Telemetry
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpressiveSectionHeader(title = "Live Telemetry")
                ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    WavyMetricBar(
                        label = "CPU Total",
                        valueText = TelemetryDisplayPolicy.percentOrDash(metric?.cpuPct),
                        fraction = TelemetryDisplayPolicy.fractionForBar(metric?.cpuPct),
                        accentColor = accent,
                    )
                    Spacer(Modifier.height(10.dp))
                    WavyMetricBar(
                        label = "Memory",
                        valueText = memorySummary,
                        fraction = TelemetryDisplayPolicy.fractionForBar(metric?.memPct),
                        accentColor = design.statusActive,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Load ${TelemetryDisplayPolicy.loadOrDash(metric?.load1m)} / " +
                            "${TelemetryDisplayPolicy.loadOrDash(metric?.load5m)} / " +
                            "${TelemetryDisplayPolicy.loadOrDash(metric?.load15m)} · " +
                            if (metric == null) "Uptime —" else "Uptime ${Formatters.formatUptime(metric.uptimeSec)}",
                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (runtime.history.size >= 2) {
                        Spacer(Modifier.height(12.dp))
                        VicoTelemetryChart(
                            seriesList = listOf(
                                runtime.history.map { it.cpuPct } to accent,
                                runtime.history.map { it.memPct } to design.statusActive,
                            ),
                            modifier = Modifier.fillMaxWidth().height(170.dp),
                        )
                    }
                }
            }
        }

        // Metric History (Phase D): ServerCat-style lookback charts over the recorded
        // metric samples for this Node, with a live right edge (re-emitted per poll).
        item(key = "node-history") {
            MetricHistorySection(
                viewModel = viewModel,
                serverId = server.id,
                accent = accent,
                prefs = prefs,
            )
        }

        // Disk Mounts
        if (metric != null && metric.disks.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "Disk Mounts", count = metric.disks.size)
                    ExpressiveGroupedCard {
                        metric.disks.forEachIndexed { index, disk ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = metric.disks.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                WavyMetricBar(
                                    label = "${disk.mountPoint} (${disk.filesystem})",
                                    valueText = "${Formatters.formatBytes(disk.usedBytes, prefs.storageUnit)} / ${Formatters.formatBytes(disk.totalBytes, prefs.storageUnit)} (${disk.usedPercent}%)",
                                    fraction = disk.usedPercent / 100f,
                                    accentColor = if (disk.usedPercent > 88) design.statusWarn else design.statusActive,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Raspberry Pi Hardware
        metric?.rpiStats?.let { rpi ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "Raspberry Pi Hardware")
                    val rpiRows = buildList<Pair<String, String>> {
                        if (rpi.boardModel.isNotBlank()) add("Board Model" to rpi.boardModel)
                        add("SoC Temperature" to Formatters.formatTemperature(rpi.socTempC?.toFloat(), prefs.temperatureUnit))
                        add("ARM Clock" to (rpi.cpuFreqMhz?.let { "$it MHz" } ?: "—"))
                        rpi.fanRpm?.let { add("Fan Speed" to "$it RPM") }
                        add(
                            "Power & Thermal Flags" to (rpi.throttledRaw?.let { raw ->
                                "$raw · UV: ${rpi.underVoltageDetected} · Throttled: ${rpi.currentlyThrottled}"
                            } ?: "Not reported"),
                        )
                    }
                    ExpressiveGroupedCard {
                        rpiRows.forEachIndexed { index, (k, v) ->
                            val isAlertRow = k == "Power & Thermal Flags" && (rpi.underVoltageDetected || rpi.currentlyThrottled)
                            ExpressiveGroupedItem(
                                index = index,
                                count = rpiRows.size,
                                containerColor = if (isAlertRow) design.statusFaultContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = k,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isAlertRow) design.onStatusFaultContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = v,
                                        style = MaterialTheme.typography.labelLarge.merge(design.monoNumericStyle),
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (isAlertRow) design.onStatusFaultContainer else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Custom Probes
        if (metric != null && metric.customResults.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "Custom Probes", count = metric.customResults.size)
                    ExpressiveGroupedCard {
                        metric.customResults.forEachIndexed { index, probe ->
                            val ok = probe.exitCode == 0
                            ExpressiveGroupedItem(
                                index = index,
                                count = metric.customResults.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = probe.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MetricPillBadge(
                                        text = "exit ${probe.exitCode}",
                                        containerColor = if (ok) design.statusOkContainer else design.statusFaultContainer,
                                        contentColor = if (ok) design.onStatusOkContainer else design.onStatusFaultContainer,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = probe.output.ifBlank { "(no output)" },
                                    style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ZFS Pools
        if (metric != null && metric.zfsPools.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "ZFS Pools", count = metric.zfsPools.size)
                    ExpressiveGroupedCard {
                        metric.zfsPools.forEachIndexed { index, pool ->
                            val healthy = pool.state.equals("ONLINE", ignoreCase = true)
                            val frac = if (pool.sizeBytes > 0L) {
                                (pool.allocatedBytes.toFloat() / pool.sizeBytes.toFloat()).coerceIn(0f, 1f)
                            } else 0f
                            ExpressiveGroupedItem(
                                index = index,
                                count = metric.zfsPools.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = pool.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    MetricPillBadge(
                                        text = pool.state,
                                        containerColor = if (healthy) design.statusOkContainer else design.statusWarnContainer,
                                        contentColor = if (healthy) design.onStatusOkContainer else design.onStatusWarnContainer,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                WavyMetricBar(
                                    label = "Allocated",
                                    valueText = "${Formatters.formatBytes(pool.allocatedBytes, prefs.storageUnit)} / ${Formatters.formatBytes(pool.sizeBytes, prefs.storageUnit)}",
                                    fraction = frac,
                                    accentColor = if (healthy) design.statusOk else design.statusWarn,
                                )
                                if (pool.scrubStatus.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = pool.scrubStatus,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // S.M.A.R.T. Health
        if (server.capabilities.hasSmartctl) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "S.M.A.R.T. Health")
                    ExpressiveGroupedCard {
                        ExpressiveGroupedItem(
                            index = 0,
                            count = 1,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "smartctl Available",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "Run an interactive SMART drive check in SSH.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onOpenTerminal("sudo smartctl --scan\n") },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Inspect")
                                }
                            }
                        }
                    }
                }
            }
        }

        // GPUs
        if (metric != null && metric.gpus.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "GPUs", count = metric.gpus.size)
                    ExpressiveGroupedCard {
                        metric.gpus.forEachIndexed { index, gpu ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = metric.gpus.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = gpu.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MetricPillBadge(
                                            text = Formatters.formatTemperature(gpu.tempC.toFloat(), prefs.temperatureUnit),
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                        )
                                        gpu.powerWatts?.let { watts ->
                                            MetricPillBadge(
                                                text = "${watts}W",
                                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                WavyMetricBar(
                                    label = "Utilization · VRAM ${gpu.vramUsedMb}/${gpu.vramTotalMb} MB",
                                    valueText = "${gpu.utilizationPct}%",
                                    fraction = gpu.utilizationPct / 100f,
                                    accentColor = design.statusOk,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Power & Wake-on-LAN
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpressiveSectionHeader(title = "Power Controls")
                ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val powerButtons = listOf(
                            Triple("Wake", Icons.Rounded.Bolt, server.macAddress.isNotBlank()) to onWake,
                            Triple("Reboot", Icons.Rounded.RestartAlt, !prefs.safeReadOnlyMode) to onReboot,
                            Triple("Shutdown", Icons.Rounded.PowerSettingsNew, !prefs.safeReadOnlyMode) to onShutdown,
                        )
                        powerButtons.forEachIndexed { idx, (meta, handler) ->
                            val (label, icon, enabled) = meta
                            val isShutdown = label == "Shutdown"
                            Surface(
                                onClick = handler,
                                enabled = enabled,
                                shape = expressiveHorizontalGroupShape(idx, powerButtons.size),
                                color = when {
                                    !enabled -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f)
                                    isShutdown -> MaterialTheme.colorScheme.errorContainer
                                    else -> MaterialTheme.colorScheme.secondaryContainer
                                },
                                contentColor = when {
                                    !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    isShutdown -> MaterialTheme.colorScheme.onErrorContainer
                                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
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

/**
 * Phase D: per-Node metric history with lookback pills, backed by the recorded
 * `metric_samples` history. The flow re-emits on every poll, so the chart's right edge is
 * live; fewer than two in-range samples show the build-up empty state instead of a chart.
 */
@Composable
private fun MetricHistorySection(
    viewModel: ServersViewModel,
    serverId: String,
    accent: Color,
    prefs: UserPreferences,
) {
    val design = LocalGlassrackDesign.current
    val selectedRange by viewModel.metricHistoryRange.collectAsState()
    val pausedReasons by viewModel.pollingPausedReasons.collectAsState()
    val history by remember(serverId) { viewModel.metricHistory(serverId) }
        .collectAsState(MetricHistoryState())

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExpressiveSectionHeader(title = "History")
        ExpressiveSegmentedPillGroup(
            options = MetricHistoryRange.entries,
            selected = selectedRange,
            onSelected = viewModel::setMetricHistoryRange,
            label = { it.label },
            modifier = Modifier.semantics {
                contentDescription = "Select metric history range"
            },
        )
        val series = history.series
        if (series == null) {
            ExpressiveEmptyState(
                icon = Icons.Rounded.History,
                title = "No History Yet",
                description = "History builds as Glassrack polls this Node. Leave the app connected and this chart fills in.",
                outerShape = ExpressiveBadgeShape.Cookie9Sided,
                compact = true,
            )
        } else {
            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                VicoTelemetryChart(
                    seriesList = buildList {
                        add(series.cpuPct to accent)
                        add(series.memPct to design.statusActive)
                        series.tempC?.let { celsius ->
                            add(
                                celsius.map { tempCelsiusToDisplay(it, prefs.temperatureUnit) } to
                                    design.statusWarn,
                            )
                        }
                    },
                    axisLabelStyle = design.monoNumericStyle,
                    modifier = Modifier.fillMaxWidth().height(190.dp),
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    HistoryLegendRow(accent, "CPU")
                    HistoryLegendRow(design.statusActive, "Memory")
                    if (series.tempC != null) {
                        HistoryLegendRow(
                            design.statusWarn,
                            when (prefs.temperatureUnit) {
                                TemperatureUnit.CELSIUS -> "Temp °C"
                                TemperatureUnit.FAHRENHEIT -> "Temp °F"
                            },
                        )
                    }
                }
            }
        }
        if (pausedReasons.isNotEmpty()) {
            Text(
                text = "Polling paused (${pausedReasons.joinToString(", ") { com.raulshma.grack.core.ssh.describePausedReason(it) }}) — " +
                    "history builds when polling resumes.",
                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HistoryLegendRow(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = color,
            modifier = Modifier.size(8.dp),
        ) {}
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun OverviewStatTile(
    label: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    badgeShape: ExpressiveBadgeShape,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    progress: Float? = null,
) {
    val design = LocalGlassrackDesign.current
    ExpressiveCard(
        modifier = modifier,
        tonalContainerColor = containerColor,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor.copy(alpha = 0.84f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineSmall.merge(design.monoNumericStyle),
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ExpressiveShapeBadge(
                shape = badgeShape,
                containerColor = contentColor.copy(alpha = 0.14f),
                contentColor = contentColor,
                size = 32.dp,
                icon = icon,
            )
        }
        if (progress != null) {
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = contentColor.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth().height(4.dp),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = contentColor.copy(alpha = 0.72f),
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.coerceIn(0f, 1f)),
                    ) {}
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
            color = contentColor.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MetricPillBadge(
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
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun NetworkTab(
    server: Server,
    tunnels: List<PortForwardTunnel>,
    activeTunnelIds: Set<String>,
    prefs: UserPreferences,
    viewModel: ServersViewModel,
) {
    val networkFilesStates by viewModel.networkFilesStates.collectAsState()
    val emptyNetFiles = remember(server.id) { NetworkState(serverId = server.id) }
    val netFiles = networkFilesStates[server.id] ?: emptyNetFiles
    val design = LocalGlassrackDesign.current
    val clipboard = LocalClipboardManager.current
    // Add-Tunnel dialog state: null = closed; a draft (possibly prefilled by "Forward this",
    // Phase 8) opens the dialog with its values.
    var tunnelDraft by remember(server.id) { mutableStateOf<TunnelDraft?>(null) }
    var pendingDeleteTunnel by remember(server.id) { mutableStateOf<PortForwardTunnel?>(null) }


    LaunchedEffect(server.id) {
        viewModel.loadNetwork(server)
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        netFiles.statusMessage?.let { msg ->
            item {
                ExpressiveCard(
                    tonalContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { viewModel.clearMessage(server.id) }) {
                            Text("OK")
                        }
                    }
                }
            }
        }


        // Port-Forward Tunnels
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpressiveSectionHeader(
                    title = "Port-Forward Tunnels",
                    count = tunnels.size,
                    actionLabel = "+ Tunnel",
                    onAction = { tunnelDraft = TunnelDraft() },
                )
                if (tunnels.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            text = "Forward remote admin UIs (e.g. 8096, 8123, 8006) securely over SSH. " +
                                TUNNELS_ARE_DEFINITIONS_ONLY,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(10.dp))
                        FilledTonalButton(
                            onClick = { tunnelDraft = TunnelDraft() },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Create Tunnel")
                        }
                    }
                } else {
                    ExpressiveGroupedCard {
                        tunnels.forEachIndexed { index, tun ->
                            val active = tun.id in activeTunnelIds
                            val tunnelState = netFiles.tunnelStates[tun.id] ?: TunnelRuntimeState()
                            val busy = tunnelState.operation != null
                            ExpressiveGroupedItem(
                                index = index,
                                count = tunnels.size,
                                containerColor = when {
                                    tunnelState.lastError != null -> MaterialTheme.colorScheme.errorContainer
                                    active -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                },
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ExpressiveIconTile(
                                            icon = Icons.Rounded.Router,
                                            containerColor = if (active) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                            } else {
                                                MaterialTheme.colorScheme.secondaryContainer
                                            },
                                            size = 36.dp,
                                            iconSize = 18.dp,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = tun.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = "localhost:${tun.localPort} -> " +
                                                    formatSocketEndpoint(tun.remoteHost, tun.remotePort),
                                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(
                                            enabled = !busy,
                                            onClick = {
                                                val endpoint = "localhost:${tun.localPort}"
                                                clipboard.setText(AnnotatedString(endpoint))
                                                viewModel.setNetworkFilesMessage(server.id, "Copied $endpoint")
                                            },
                                        ) {
                                            Icon(
                                                Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy local endpoint for ${tun.label}",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Switch(
                                            checked = active,
                                            enabled = !busy,
                                            onCheckedChange = { viewModel.toggleTunnel(tun, server) },
                                        )
                                    }
                                    Text(
                                        text = when {
                                            tunnelState.operation == TunnelOperation.OPENING -> "Starting tunnel…"
                                            tunnelState.operation == TunnelOperation.CLOSING -> "Stopping tunnel…"
                                            active -> "Active · localhost:${tunnelState.boundLocalPort ?: tun.localPort}"
                                            else -> "Stopped · saved definition only"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (active) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    tunnelState.lastError?.let { error ->
                                        Text(
                                            text = error,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        TextButton(
                                            enabled = !busy,
                                            onClick = { viewModel.toggleTunnel(tun, server) },
                                        ) {
                                            Text(if (active) "Retry close" else "Retry")
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        IconButton(
                                            enabled = !busy,
                                            onClick = {
                                                if (requiresConfirmation(actionIsDestructive = true, prefs = prefs)) {
                                                    pendingDeleteTunnel = tun
                                                } else {
                                                    viewModel.deleteTunnel(tun, server)
                                                }
                                            },
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = "Delete tunnel ${tun.label}",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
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

        // Network loads independently of the file explorer and has its own retry state.
        item(key = "network-load-state") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpressiveSectionHeader(
                    title = "Network Details",
                    actionLabel = "Refresh",
                    onAction = { viewModel.loadNetwork(server) },
                )
                if (netFiles.networkLoad.isLoading) {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = if (netFiles.networkLoad.hasLoaded) "Refreshing network details…" else "Loading network details…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                netFiles.networkLoad.error?.let { error ->
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.errorContainer) {
                        Text(
                            text = "Could not load network details: $error",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.loadNetwork(server) }) { Text("Retry network") }
                    }
                }
                if (netFiles.networkLoad.hasLoaded && !netFiles.networkLoad.isLoading &&
                    netFiles.networkLoad.error == null && netFiles.interfaces.isEmpty() && netFiles.ports.isEmpty()
                ) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            text = "No network interfaces or listening ports were returned.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Network Interfaces
        if (netFiles.interfaces.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "Network Interfaces", count = netFiles.interfaces.size)
                    ExpressiveGroupedCard {
                        netFiles.interfaces.forEachIndexed { index, iface ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = netFiles.interfaces.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.Lan,
                                        containerColor = if (iface.linkUp) design.statusOkContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = if (iface.linkUp) design.onStatusOkContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        size = 36.dp,
                                        iconSize = 18.dp,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = iface.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            MetricPillBadge(
                                                text = if (iface.linkUp) "UP" else "DOWN",
                                                containerColor = if (iface.linkUp) design.statusOkContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = if (iface.linkUp) design.onStatusOkContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Text(
                                            text = iface.ipv4.ifBlank { "No IPv4" },
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "RX ${Formatters.formatBytes(iface.rxBytes, prefs.storageUnit)}",
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        )
                                        Text(
                                            text = "TX ${Formatters.formatBytes(iface.txBytes, prefs.storageUnit)}",
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Listening Ports
        if (netFiles.ports.isNotEmpty()) {
            val shownPorts = netFiles.ports.take(12)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExpressiveSectionHeader(title = "Listening Ports", count = shownPorts.size)
                    ExpressiveGroupedCard {
                        shownPorts.forEachIndexed { index, p ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = shownPorts.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        MetricPillBadge(
                                            text = p.protocol.uppercase(),
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                        Text(
                                            text = "${p.localAddress}:${p.port}",
                                            style = MaterialTheme.typography.labelLarge.merge(design.monoNumericStyle),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Text(
                                        text = p.processName.ifBlank { "—" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    // "Forward this" (Phase 8): opens the tunnel dialog
                                    // prefilled from this port's host/port/process.
                                    IconButton(
                                        onClick = { tunnelDraft = tunnelDraftForPort(p) },
                                    ) {
                                        Icon(
                                            Icons.Rounded.Router,
                                            contentDescription = "Forward this port",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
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


    tunnelDraft?.let { draft ->
        // Prefills (label, ports, host) re-seed whenever a new draft is staged, so
        // "Forward this" on a different port row always starts from that row's values.
        var label by remember(draft) { mutableStateOf(draft.label) }
        var localP by remember(draft) { mutableStateOf(draft.localPort) }
        var remoteH by remember(draft) { mutableStateOf(draft.remoteHost.ifBlank { "127.0.0.1" }) }
        var remoteP by remember(draft) { mutableStateOf(draft.remotePort) }
        val localPortInt = localP.trim().toIntOrNull()
        val remotePortInt = remoteP.trim().toIntOrNull()
        val canSubmit = localPortInt != null && localPortInt in 1..65535 &&
            remotePortInt != null && remotePortInt in 1..65535

        AlertDialog(
            onDismissRequest = { tunnelDraft = null },
            shape = RoundedCornerShape(28.dp),
            title = {
                Text("Add SSH Tunnel", style = MaterialTheme.typography.headlineSmall)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text("Label") },
                        placeholder = { Text("e.g. Web UI") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = localP,
                        onValueChange = { localP = it },
                        label = { Text("Local Port") },
                        placeholder = { Text("8096") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = remoteH,
                        onValueChange = { remoteH = it },
                        label = { Text("Remote Host") },
                        placeholder = { Text("127.0.0.1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = remoteP,
                        onValueChange = { remoteP = it },
                        label = { Text("Remote Port") },
                        placeholder = { Text("8096") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = canSubmit,
                    shape = RoundedCornerShape(999.dp),
                    onClick = {
                        viewModel.createTunnel(
                            serverId = server.id,
                            label = label.trim(),
                            localPort = localPortInt!!,
                            remoteHost = remoteH.trim().ifBlank { "127.0.0.1" },
                            remotePort = remotePortInt!!,
                        )
                        tunnelDraft = null
                    },
                ) {
                    Text("Add Tunnel")
                }
            },
            dismissButton = {
                TextButton(onClick = { tunnelDraft = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    pendingDeleteTunnel?.let { tun ->
        ActionSafetyDialog(
            title = "Delete tunnel ${tun.label}?",
            description = "Removes the forward localhost:${tun.localPort} -> ${tun.remoteHost}:${tun.remotePort} " +
                "from ${server.name}. An active tunnel is closed first.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                pendingDeleteTunnel = null
                viewModel.deleteTunnel(tun, server)
            },
            onDismiss = { pendingDeleteTunnel = null },
        )
    }

}



private val authTypeSaver = Saver<AuthType, String>(save = { it.name }, restore = { AuthType.valueOf(it) })
private val sudoAuthSaver = Saver<SudoAuth, String>(save = { it.name }, restore = { SudoAuth.valueOf(it) })
private val updatePolicySaver = Saver<UpdatePolicy, String>(save = { it.name }, restore = { UpdatePolicy.valueOf(it) })

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun AddEditServerSheet(
    initial: Server,
    isNew: Boolean,
    allServers: List<Server>,
    sshKeys: List<SshKeyRecord>,
    sudoSecretServerIds: Set<String>,
    initialUpdateConfig: NodeUpdateConfig = NodeUpdateConfig(),
    testStatus: String?,
    isTesting: Boolean,
    onTest: (Server, String?) -> Unit,
    onSave: (Server, ServerSecretEdits, NodeUpdateConfig, (Result<Unit>) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(initial.id) { mutableStateOf(initial.name) }
    var groupTag by rememberSaveable(initial.id) { mutableStateOf(initial.groupTag) }
    var tagsCsv by rememberSaveable(initial.id) { mutableStateOf(initial.tags.joinToString(", ")) }
    var primaryHost by rememberSaveable(initial.id) { mutableStateOf(initial.primaryHost) }
    var fallbackHost by rememberSaveable(initial.id) { mutableStateOf(initial.fallbackHost) }
    var portText by rememberSaveable(initial.id) { mutableStateOf(initial.port.toString()) }
    var username by rememberSaveable(initial.id) { mutableStateOf(initial.username) }
    var authType by rememberSaveable(initial.id, stateSaver = authTypeSaver) {
        mutableStateOf(if (initial.authType == AuthType.INTERACTIVE) AuthType.PASSWORD else initial.authType)
    }
    var selectedKeyId by rememberSaveable(initial.id) { mutableStateOf(initial.sshKeyId) }
    // Credentials, clear-secret commands, and pending consent are never saveable.
    var password by remember { mutableStateOf("") }
    var clearSavedPassword by remember { mutableStateOf(false) }
    var sudoAuth by rememberSaveable(initial.id, stateSaver = sudoAuthSaver) { mutableStateOf(initial.sudoAuth) }
    var sudoPassword by remember { mutableStateOf("") }
    var clearSudoPassword by remember { mutableStateOf(false) }
    // Phase 4 AUTO update consent: flipping to AUTO always requires the hold pill,
    // regardless of the global destructiveConfirmation level — enabling it IS the consent.
    var updatePolicyDraft by rememberSaveable(initial.id, stateSaver = updatePolicySaver) {
        mutableStateOf(initial.updatePolicy)
    }
    var updateOsDraft by rememberSaveable(initial.id) { mutableStateOf(initial.updateOs) }
    var updateContainersDraft by rememberSaveable(initial.id) { mutableStateOf(initial.updateContainers) }
    var pendingAutoConsent by remember { mutableStateOf(false) }
    var participatesInUpdates by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.enabled) }
    var includeOsUpdatesDraft by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.includeOsUpdates) }
    var includeContainerUpdatesDraft by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.includeContainerUpdates) }
    var includeComposeStacksDraft by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.includeComposeStacks) }
    var includeStandaloneDraft by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.includeStandaloneContainers) }
    var pruneImagesDraft by rememberSaveable(initial.id) { mutableStateOf(initialUpdateConfig.pruneImagesAfterUpdate) }
    var macAddress by rememberSaveable(initial.id) { mutableStateOf(initial.macAddress) }
    var jumpHostId by rememberSaveable(initial.id) { mutableStateOf(initial.jumpHostServerId) }
    var pollInterval by rememberSaveable(initial.id) { mutableStateOf(initial.pollIntervalSec.toString()) }
    var notes by rememberSaveable(initial.id) { mutableStateOf(initial.notes) }

    val hasStoredPassword = !isNew && initial.authType == AuthType.PASSWORD && initial.credentialVaultId != null
    // Dedicated sudo secret existence comes from the vault-backed set, since the model
    // intentionally carries no column for it (the secret's existence is the state).
    val hasStoredSudoPassword = !isNew &&
        initial.sudoAuth == SudoAuth.SEPARATE_PASSWORD &&
        initial.id in sudoSecretServerIds

    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var showDiscard by remember { mutableStateOf(false) }
    // A pristine form must not shout validation errors at fields the user has not touched.
    // Errors appear only after a Save/Test attempt, then stay visible while the user fixes
    // them — the buttons are enabled so a tap can always reveal what is still missing.
    var errorsRevealed by rememberSaveable(initial.id) { mutableStateOf(false) }

    fun currentDraft() = ServerEditorDraft(
        name = name,
        groupTag = groupTag,
        tagsCsv = tagsCsv,
        primaryHost = primaryHost,
        fallbackHost = fallbackHost,
        portText = portText,
        username = username,
        authType = authType,
        selectedKeyId = selectedKeyId,
        password = password,
        clearLoginPassword = clearSavedPassword,
        sudoAuth = sudoAuth,
        sudoPassword = sudoPassword,
        clearSudoPassword = clearSudoPassword,
        updatePolicy = updatePolicyDraft,
        updateOs = updateOsDraft,
        updateContainers = updateContainersDraft,
        autoConsentPending = pendingAutoConsent,
        macAddress = macAddress,
        jumpHostId = jumpHostId,
        pollInterval = pollInterval,
        notes = notes,
    )
    val draft = currentDraft()
    val validation = validateServerEditorDraft(draft, sshKeys, hasStoredPassword, hasStoredSudoPassword)
    val validatedServer = buildValidatedServer(initial, draft, validation)
    val updateConfigDirty = participatesInUpdates != initialUpdateConfig.enabled ||
        includeOsUpdatesDraft != initialUpdateConfig.includeOsUpdates ||
        includeContainerUpdatesDraft != initialUpdateConfig.includeContainerUpdates ||
        includeComposeStacksDraft != initialUpdateConfig.includeComposeStacks ||
        includeStandaloneDraft != initialUpdateConfig.includeStandaloneContainers ||
        pruneImagesDraft != initialUpdateConfig.pruneImagesAfterUpdate
    val dirty = isServerEditorDirty(initial, draft) || updateConfigDirty
    fun errorFor(field: ServerEditorField): String? =
        if (errorsRevealed) validation.errors[field] else null

    fun clearPlaintextDrafts() {
        password = ""
        sudoPassword = ""
        clearSavedPassword = false
        clearSudoPassword = false
    }
    fun requestDismiss() {
        if (saving) return
        if (dirty) showDiscard = true else {
            clearPlaintextDrafts()
            onDismiss()
        }
    }
    fun discardAndClose() {
        clearPlaintextDrafts()
        showDiscard = false
        onDismiss()
    }

    // Keep shell Back ordered after the local dirty-draft decision. Material's sheet handles
    // the same request, and this explicit handler also covers hosts without sheet Back support.
    BackHandler(enabled = !saving) { requestDismiss() }

    // Background/lock is a privacy boundary, not a dirty-form prompt: drop plaintext and
    // close immediately. Rotation does not trigger ON_STOP and follows normal Compose state.
    ObserveAppBackground {
        clearPlaintextDrafts()
        onDismiss()
    }
    DisposableEffect(Unit) {
        onDispose { clearPlaintextDrafts() }
    }

    ModalBottomSheet(onDismissRequest = { if (!saving) requestDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (isNew) "Onboard SSH Node" else "Edit ${initial.name}",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )

            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "Node & Connection",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Node Name") },
                        placeholder = { Text("e.g. rpi5-core.lan") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("server-editor-name"),
                    )
                    val primaryHostError = errorFor(ServerEditorField.PRIMARY_HOST)
                    OutlinedTextField(
                        value = primaryHost,
                        onValueChange = { primaryHost = it },
                        label = { Text("Primary LAN Host / IP") },
                        isError = primaryHostError != null,
                        supportingText = primaryHostError?.let { { Text(it) } },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("server-editor-host"),
                    )
                    val fallbackHostError = errorFor(ServerEditorField.FALLBACK_HOST)
                    OutlinedTextField(
                        value = fallbackHost,
                        onValueChange = { fallbackHost = it },
                        label = { Text("Fallback Tailscale / DDNS Host (optional)") },
                        isError = fallbackHostError != null,
                        supportingText = fallbackHostError?.let { { Text(it) } },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val usernameError = errorFor(ServerEditorField.USERNAME)
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("SSH User") },
                            isError = usernameError != null,
                            supportingText = usernameError?.let { { Text(it) } },
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.weight(1f).testTag("server-editor-username"),
                        )
                        val portError = errorFor(ServerEditorField.PORT)
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { portText = it },
                            label = { Text("Port") },
                            isError = portError != null,
                            supportingText = portError?.let { { Text(it) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.width(132.dp).testTag("server-editor-port"),
                        )
                    }
                    OutlinedTextField(
                        value = groupTag,
                        onValueChange = { groupTag = it },
                        label = { Text("Rack Group / Tag") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = tagsCsv,
                        onValueChange = { tagsCsv = it },
                        label = { Text("Tags for Snippet Broadcasts (comma-separated)") },
                        placeholder = { Text("e.g. docker, nas, raspberrypi") },
                        supportingText = {
                            Text(
                                text = "Broadcast runbooks target nodes with any of these tags",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "Authentication",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                ExpressiveSegmentedPillGroup(
                    options = listOf(AuthType.KEY, AuthType.PASSWORD),
                    selected = authType,
                    onSelected = { if (!saving) authType = it },
                    label = { if (it == AuthType.KEY) "SSH Key" else "Password" },
                )
                errorFor(ServerEditorField.AUTHENTICATION)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                errorFor(ServerEditorField.SSH_KEY)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(10.dp))
                if (authType == AuthType.KEY) {
                    if (sshKeys.isEmpty()) {
                        Text(
                            text = "No SSH keys in vault yet — create or import one in Settings.",
                            style = MaterialTheme.typography.bodySmall,
                            // Guidance, not a failure: the user has not submitted anything yet.
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            sshKeys.forEach { k ->
                                val selected = selectedKeyId == k.id
                                Surface(
                                    onClick = { if (!saving) selectedKeyId = k.id },
                                    enabled = !saving,
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(Icons.Rounded.Key, null, modifier = Modifier.size(16.dp))
                                        Text(k.alias, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val passwordError = errorFor(ServerEditorField.LOGIN_PASSWORD)
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            if (it.isNotEmpty()) clearSavedPassword = false
                        },
                        label = {
                            Text(
                                if (hasStoredPassword) {
                                    "New Password (leave blank to keep stored)"
                                } else {
                                    "Password (stored in Tink Keystore Vault)"
                                },
                            )
                        },
                        isError = passwordError != null,
                        supportingText = passwordError?.let { { Text(it) } },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("server-editor-password"),
                    )
                    if (hasStoredPassword) {
                        TextButton(
                            onClick = {
                                if (!saving) {
                                    clearSavedPassword = !clearSavedPassword
                                    if (clearSavedPassword) password = ""
                                }
                            },
                            enabled = !saving,
                        ) {
                            Text(
                                if (clearSavedPassword) {
                                    "Stored password will be cleared on save — undo"
                                } else {
                                    "Clear stored password"
                                },
                            )
                        }
                    }
                }
            }

            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "Privilege Escalation",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                ExpressiveSegmentedPillGroup(
                    options = listOf(SudoAuth.NONE, SudoAuth.LOGIN_PASSWORD, SudoAuth.SEPARATE_PASSWORD),
                    selected = sudoAuth,
                    onSelected = { selected ->
                        if (!saving) {
                            sudoAuth = selected
                            if (selected != SudoAuth.SEPARATE_PASSWORD) {
                                sudoPassword = ""
                                clearSudoPassword = false
                            }
                        }
                    },
                    label = {
                        when (it) {
                            SudoAuth.NONE -> "None"
                            SudoAuth.LOGIN_PASSWORD -> "Login Password"
                            SudoAuth.SEPARATE_PASSWORD -> "Separate"
                        }
                    },
                )
                errorFor(ServerEditorField.SUDO_AUTH)?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(8.dp))
                when (sudoAuth) {
                    SudoAuth.NONE -> Text(
                        text = "Root actions and update scans rely on a root login or passwordless " +
                            "sudo; without either, privileged actions run unprivileged and scans " +
                            "list a stale package index.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SudoAuth.LOGIN_PASSWORD -> Text(
                        text = "sudo reuses this node's SSH login password (read from the vault " +
                            "when a privileged command runs)." +
                            if (authType != AuthType.PASSWORD) {
                                " Requires password authentication — this node currently logs in with a key."
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SudoAuth.SEPARATE_PASSWORD -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val sudoPasswordError = errorFor(ServerEditorField.SUDO_PASSWORD)
                        OutlinedTextField(
                            value = sudoPassword,
                            onValueChange = {
                                sudoPassword = it
                                if (it.isNotEmpty()) clearSudoPassword = false
                            },
                            label = {
                                Text(
                                    if (hasStoredSudoPassword) {
                                        "Sudo Password (leave blank to keep stored)"
                                    } else {
                                        "Sudo Password (stored in Tink Keystore Vault)"
                                    },
                                )
                            },
                            isError = sudoPasswordError != null,
                            supportingText = sudoPasswordError?.let { { Text(it) } },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth().testTag("server-editor-sudo-password"),
                        )
                        Text(
                            // sudo authenticates the invoking user: on stock Debian/Mint/Pi OS
                            // this is the login user's password, and the root account's is a
                            // different (usually locked) credential.
                            text = "The password sudo asks for on the node — normally the SSH login " +
                                "user's own password, not root's.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (hasStoredSudoPassword) {
                            TextButton(
                                onClick = {
                                    if (!saving) {
                                        clearSudoPassword = !clearSudoPassword
                                        if (clearSudoPassword) sudoPassword = ""
                                    }
                                },
                                enabled = !saving,
                            ) {
                                Text(
                                    if (clearSudoPassword) {
                                        "Stored sudo password will be cleared on save — undo"
                                    } else {
                                        "Clear stored sudo password"
                                    },
                                )
                            }
                        }
                    }
                }
            }

            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "Updates & Participation",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Participate in updates (scans, batches & schedules)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = participatesInUpdates,
                        onCheckedChange = { participatesInUpdates = it },
                        enabled = !saving,
                    )
                }
                if (participatesInUpdates) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Scan & include OS updates",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = includeOsUpdatesDraft,
                            onCheckedChange = { includeOsUpdatesDraft = it },
                            enabled = !saving,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Scan & include container updates",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = includeContainerUpdatesDraft,
                            onCheckedChange = { includeContainerUpdatesDraft = it },
                            enabled = !saving,
                        )
                    }
                    if (includeContainerUpdatesDraft) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Include Compose stacks",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = includeComposeStacksDraft,
                                onCheckedChange = { includeComposeStacksDraft = it },
                                enabled = !saving,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Include standalone containers",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = includeStandaloneDraft,
                                onCheckedChange = { includeStandaloneDraft = it },
                                enabled = !saving,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Prune dangling images after container updates",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = pruneImagesDraft,
                                onCheckedChange = { pruneImagesDraft = it },
                                enabled = !saving,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Automatic Updates Policy",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    ExpressiveSegmentedPillGroup(
                        options = listOf(UpdatePolicy.MANUAL, UpdatePolicy.AUTO),
                        selected = updatePolicyDraft,
                        onSelected = { selected ->
                            if (!saving) {
                                when (selected) {
                                    UpdatePolicy.MANUAL -> {
                                        updatePolicyDraft = UpdatePolicy.MANUAL
                                        pendingAutoConsent = false
                                    }
                                    UpdatePolicy.AUTO -> pendingAutoConsent = true
                                }
                            }
                        },
                        label = {
                            when (it) {
                                UpdatePolicy.MANUAL -> "Manual"
                                UpdatePolicy.AUTO -> "AUTO"
                            }
                        },
                    )
                    if (pendingAutoConsent || updatePolicyDraft == UpdatePolicy.AUTO) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Auto-apply OS updates (apt/dnf/pacman/apk upgrade)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = updateOsDraft && includeOsUpdatesDraft,
                                onCheckedChange = { updateOsDraft = it },
                                enabled = !saving && includeOsUpdatesDraft && (updatePolicyDraft == UpdatePolicy.AUTO || pendingAutoConsent),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Auto-apply container updates (stack update / pull)",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = updateContainersDraft && includeContainerUpdatesDraft,
                                onCheckedChange = { updateContainersDraft = it },
                                enabled = !saving && includeContainerUpdatesDraft && (updatePolicyDraft == UpdatePolicy.AUTO || pendingAutoConsent),
                            )
                        }
                    }
                    if (pendingAutoConsent) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "AUTO applies updates unattended on a daily schedule — no prompt " +
                                "at run time, whatever the global confirmation level is. Holding " +
                                "below is the consent.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        HoldToConfirmPill(
                            label = "Enable AUTO updates",
                            onConfirmed = {
                                if (!saving) {
                                    updatePolicyDraft = UpdatePolicy.AUTO
                                    pendingAutoConsent = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (updatePolicyDraft == UpdatePolicy.AUTO) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "AUTO is armed: the scheduler scans this node daily and applies " +
                                "the enabled categories (audited as SCHEDULED, a summary notification " +
                                "is posted). Never reboots.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "This node will not take part in cluster scans, batch actions, or scheduled updates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "Hardware & Polling",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val macError = errorFor(ServerEditorField.MAC_ADDRESS)
                    OutlinedTextField(
                        value = macAddress,
                        onValueChange = { macAddress = it },
                        label = { Text("MAC Address for Wake-on-LAN (optional)") },
                        singleLine = true,
                        enabled = !saving,
                        isError = macError != null,
                        supportingText = macError?.let { { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val pollIntervalError = errorFor(ServerEditorField.POLL_INTERVAL)
                    OutlinedTextField(
                        value = pollInterval,
                        onValueChange = { pollInterval = it },
                        label = { Text("Telemetry Poll Interval (sec)") },
                        isError = pollIntervalError != null,
                        supportingText = pollIntervalError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth().testTag("server-editor-poll-interval"),
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes") },
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    val otherNodes = allServers.filter { it.id != initial.id }
                    if (otherNodes.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "SSH Jump Host / Bastion (optional)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val directSelected = jumpHostId == null
                            Surface(
                                onClick = { if (!saving) jumpHostId = null },
                                enabled = !saving,
                                shape = RoundedCornerShape(999.dp),
                                color = if (directSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (directSelected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            ) {
                                Text(
                                    text = "Direct",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                            otherNodes.forEach { j ->
                                val selected = jumpHostId == j.id
                                Surface(
                                    onClick = { if (!saving) jumpHostId = j.id },
                                    enabled = !saving,
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                ) {
                                    Text(
                                        text = j.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isTesting) {
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            AnimatedVisibility(visible = testStatus != null) {
                testStatus?.let { msg ->
                    val isFailed = msg.startsWith("Failed", ignoreCase = true)
                    Surface(
                        color = if (isFailed) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        contentColor = if (isFailed) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            saveError?.let {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Could not save node: $it",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            if (saving) {
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        errorsRevealed = true
                        val server = validatedServer ?: return@FilledTonalButton
                        onTest(server, password.takeIf { it.isNotEmpty() })
                    },
                    enabled = !isTesting && !saving,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).testTag("server-editor-test"),
                ) {
                    Icon(Icons.Rounded.Lan, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Test SSH")
                }
                Button(
                    onClick = {
                        errorsRevealed = true
                        val server = validatedServer ?: return@Button
                        if (saving) return@Button
                        saving = true
                        saveError = null
                        val edits = ServerSecretEdits(
                            loginPassword = password.takeIf { it.isNotEmpty() },
                            clearLoginPassword = clearSavedPassword,
                            sudoPassword = sudoPassword.takeIf { it.isNotEmpty() },
                            clearSudoPassword = clearSudoPassword,
                        )
                        val updatedNodeConfig = initialUpdateConfig.copy(
                            enabled = participatesInUpdates,
                            includeOsUpdates = includeOsUpdatesDraft,
                            includeContainerUpdates = includeContainerUpdatesDraft,
                            includeComposeStacks = includeComposeStacksDraft,
                            includeStandaloneContainers = includeStandaloneDraft,
                            pruneImagesAfterUpdate = pruneImagesDraft,
                        )
                        onSave(server, edits, updatedNodeConfig) { result ->
                            saving = false
                            result.fold(
                                onSuccess = {
                                    clearPlaintextDrafts()
                                    onDismiss()
                                },
                                onFailure = { saveError = it.message ?: "Credential storage failed" },
                            )
                        }
                    },
                    enabled = !saving,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f).testTag("server-editor-save"),
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Saving…")
                    } else {
                        Text("Save Node")
                    }
                }
            }
            TextButton(
                onClick = { requestDismiss() },
                enabled = !saving,
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("server-editor-cancel"),
            ) {
                Text("Cancel")
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDiscard) {
        AlertDialog(
            onDismissRequest = { showDiscard = false },
            icon = {
                Icon(
                    Icons.Rounded.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text("Discard unsaved changes?") },
            text = { Text("This draft has not been saved. Closing it will discard the changes and clear entered passwords.") },
            confirmButton = {
                TextButton(onClick = { discardAndClose() }) {
                    Text("Discard changes", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscard = false }) { Text("Keep editing") }
            },
        )
    }
}

@Composable
private fun HostKeyChallengeDialog(
    challenge: HostKeyChallenge,
    onTrust: () -> Unit,
    onDismiss: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        icon = {
            ExpressiveShapeBadge(
                shape = if (challenge.isMismatch) {
                    ExpressiveBadgeShape.SoftBurst
                } else {
                    ExpressiveBadgeShape.Cookie9Sided
                },
                containerColor = if (challenge.isMismatch) {
                    design.statusFaultContainer
                } else {
                    design.statusWarnContainer
                },
                contentColor = if (challenge.isMismatch) {
                    design.onStatusFaultContainer
                } else {
                    design.onStatusWarnContainer
                },
                size = 48.dp,
                icon = Icons.Rounded.Security,
            )
        },
        title = {
            Text(
                text = if (challenge.isMismatch) "HOST KEY CHANGED" else "Verify SSH Host Fingerprint",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${challenge.host}:${challenge.port} (${challenge.keyType})",
                    style = MaterialTheme.typography.titleSmall.merge(design.monoNumericStyle),
                )
                ExpressiveCard(
                    tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    Text(
                        text = "Received Fingerprint",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = challenge.fingerprintSha256,
                        style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                    )
                }
                challenge.expectedFingerprint?.let { expected ->
                    ExpressiveCard(
                        tonalContainerColor = design.statusFaultContainer,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        Text(
                            text = "Expected Fingerprint",
                            style = MaterialTheme.typography.labelSmall,
                            color = design.onStatusFaultContainer,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = expected,
                            style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                            color = design.onStatusFaultContainer,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onTrust,
                shape = RoundedCornerShape(999.dp),
                colors = if (challenge.isMismatch) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text(if (challenge.isMismatch) "Override & Trust" else "Trust Fingerprint")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Block")
            }
        },
    )
}

/** Global runtime/status view of saved tunnels, backed by controller-owned active state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlobalTunnelsSheet(
    tunnels: List<PortForwardTunnel>,
    servers: List<Server>,
    activeTunnelIds: Set<String>,
    runtimeByServer: Map<String, NetworkState>,
    onCopyEndpoint: (String) -> Unit,
    onDismiss: () -> Unit,
    onToggle: (PortForwardTunnel, Server) -> Unit,
    onMessage: (String, String) -> Unit,
) {
    val byId = servers.associateBy { it.id }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Text("Active & Saved Tunnels", style = MaterialTheme.typography.titleLarge) }
            if (tunnels.isEmpty()) {
                item {
                    Text(
                        "No saved tunnels. Define one in a node's Network tab.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(tunnels) { _, tunnel ->
                val server = byId[tunnel.serverId]
                val active = tunnel.id in activeTunnelIds
                val runtime = runtimeByServer[tunnel.serverId]?.tunnelStates?.get(tunnel.id)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().testTag("global-tunnel-${tunnel.id}"),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${tunnel.label} · ${server?.name ?: tunnel.serverId}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "localhost:${tunnel.localPort} → ${tunnel.remoteHost}:${tunnel.remotePort}",
                            style = MaterialTheme.typography.labelSmall.merge(LocalGlassrackDesign.current.monoNumericStyle),
                        )
                        Text(
                            text = when {
                                runtime?.lastError != null -> "Error: ${runtime.lastError}"
                                active -> "Active · bound to ${runtime?.boundLocalPort ?: tunnel.localPort}"
                                else -> "Saved · not started"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (runtime?.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (server != null) {
                                Button(
                                    onClick = { onToggle(tunnel, server) },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(if (active) "Stop" else "Start") }
                            }
                            TextButton(
                                onClick = {
                                    val endpoint = "localhost:${tunnel.localPort}"
                                    onCopyEndpoint(endpoint)
                                    onMessage(tunnel.serverId, "Copied $endpoint")
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Copy endpoint") }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One node-scoped launcher: every related action stays anchored to [server], and only the
 * safe node id crosses a navigation boundary. Each row is a 48dp target with a real label.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NodeActionsSheet(
    server: Server,
    onDismiss: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenTerminal: () -> Unit,
    onReconnect: () -> Unit,
    onUpdates: () -> Unit,
    onLogsServices: () -> Unit,
    onAudit: () -> Unit,
    onTunnels: () -> Unit,
    onWake: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopyHost: () -> Unit,
) {
    val actions = listOf(
        Triple("Files", Icons.Rounded.Folder, onOpenFiles),
        Triple("SSH", Icons.Rounded.Terminal, onOpenTerminal),
        Triple("Reconnect", Icons.Rounded.RestartAlt, onReconnect),
        Triple("Updates", Icons.Rounded.SystemUpdate, onUpdates),
        Triple("Logs & services", Icons.Rounded.History, onLogsServices),
        Triple("Audit", Icons.Rounded.ReceiptLong, onAudit),
        Triple("Tunnels & network", Icons.Rounded.Lan, onTunnels),
        Triple("Wake", Icons.Rounded.Bolt, onWake),
        Triple("Edit", Icons.Rounded.Edit, onEdit),
        Triple("Delete", Icons.Rounded.Delete, onDelete),
        Triple("Copy host", Icons.Rounded.ContentCopy, onCopyHost),
    )
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                Text(
                    text = "Actions · ${server.name}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            itemsIndexed(actions) { _, (label, icon, action) ->
                Surface(
                    onClick = action,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("node-action-$label"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(icon, contentDescription = null)
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}
