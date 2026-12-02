package com.raulshma.grack.feature.files

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.StorageUnit
import com.raulshma.grack.core.security.ObserveAppBackground
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import org.koin.compose.koinInject

internal const val FilesPullToRefreshTag = "files-pull-to-refresh"

/**
 * Standalone Files destination: pick a node, browse its remote directories, edit text files
 * and stream files between the device and that node. Node↔node copies use the same surface.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
fun FilesScreen(
    selectedServerId: String?,
    onSelectServer: (String?) -> Unit,
    onBack: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: FilesViewModel = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val fileStates by viewModel.fileStates.collectAsState()
    val transferReceipts by viewModel.transferReceipts.collectAsState()
    val staged by viewModel.stagedNodeCopy.collectAsState()
    val folderSizes by viewModel.folderSizes.collectAsState()
    val folderSizeGeneration by viewModel.folderSizeGeneration.collectAsState()
    val prefs = uiState.preferences
    val design = LocalGlassrackDesign.current
    val requestedId = selectedServerId ?: uiState.selectedServerId
    val server = uiState.servers.firstOrNull { it.id == requestedId }
    val netFiles = requestedId?.let { fileStates[it] } ?: FilesState(serverId = requestedId.orEmpty())

    // App lock/background must not leave remote file plaintext in memory.
    ObserveAppBackground(onBackground = viewModel::clearSensitiveEditorDrafts)

    // Leaving the screen never leaves a staged confirmation or a staged copy selection pending;
    // the gate records the refusal (BLOCKED ledger entry) exactly as the Containers pane does.
    DisposableEffect(viewModel) {
        onDispose {
            viewModel.cancelPendingActions()
            viewModel.clearNodeCopySelection()
        }
    }

    LaunchedEffect(requestedId) {
        if (requestedId != null && requestedId != uiState.selectedServerId) {
            viewModel.selectServer(requestedId)
        }
    }
    LaunchedEffect(server?.id) {
        // selectServer starts the persisted-path listing synchronously; ensureFilesLoaded is a
        // no-op then, and only fills in a cold-start node the ViewModel restored from preferences.
        if (server != null) viewModel.ensureFilesLoaded(server)
    }

    var nodeMenuExpanded by remember { mutableStateOf(false) }
    var showTransferReceipts by remember { mutableStateOf(false) }
    var transferOverwriteConfirmed by remember { mutableStateOf(false) }
    var pendingDownloadEntry by remember { mutableStateOf<com.raulshma.grack.core.model.RemoteFileEntry?>(null) }
    var pendingDownloadServerId by remember { mutableStateOf<String?>(null) }
    var sortExpanded by remember { mutableStateOf(false) }
    var pathInput by remember(server?.id) { mutableStateOf(netFiles.currentPath) }
    var pathError by remember(server?.id) { mutableStateOf(false) }
    var showDiscardFile by remember(server?.id) { mutableStateOf(false) }
    var showFullPath by remember(server?.id) { mutableStateOf(false) }
    var actionsEntryPath by remember(server?.id) { mutableStateOf<String?>(null) }
    var copyDialogOpen by remember(server?.id) { mutableStateOf(false) }
    var targetMenuExpanded by remember { mutableStateOf(false) }
    var copyTargetId by remember(server?.id) { mutableStateOf<String?>(null) }
    var copyTargetDir by remember(server?.id) { mutableStateOf("/") }
    var copyTargetError by remember(server?.id) { mutableStateOf(false) }
    var pickerPath by remember(server?.id) { mutableStateOf("/") }
    var pickerFiles by remember(server?.id) {
        mutableStateOf<List<com.raulshma.grack.core.model.RemoteFileEntry>>(emptyList())
    }
    var pickerError by remember(server?.id) { mutableStateOf<String?>(null) }
    var showNewFolderDialog by remember(server?.id) { mutableStateOf(false) }
    var newFolderName by remember(server?.id) { mutableStateOf("") }
    var renameTargetPath by remember(server?.id) { mutableStateOf<String?>(null) }
    var renameName by remember(server?.id) { mutableStateOf("") }
    var moveDialogOpen by remember(server?.id) { mutableStateOf(false) }
    var moveTargetDir by remember(server?.id) { mutableStateOf("/") }
    var moveTargetError by remember(server?.id) { mutableStateOf(false) }
    val stagedPaths = staged?.paths.orEmpty()
    val stagedSourceId = staged?.sourceServerId
    val stagedSourceName = uiState.servers.firstOrNull { it.id == stagedSourceId }?.name ?: "another node"
    val isStagedOnCurrentNode = server != null && server.id == stagedSourceId
    val nodeFolderSizes = folderSizes[server?.id].orEmpty()
    // Size probes stream in one by one; re-deriving the whole list on every tick is wasted work
    // unless the user is actually sorting by size.
    val sizeSortKey = if (netFiles.fileSort == RemoteFileSort.SIZE) nodeFolderSizes else emptyMap()
    val shownFiles = remember(
        netFiles.files,
        netFiles.fileQuery,
        netFiles.fileSort,
        netFiles.showHiddenFiles,
        sizeSortKey,
    ) {
        filterAndSortRemoteFiles(
            files = netFiles.files,
            query = netFiles.fileQuery,
            sort = netFiles.fileSort,
            folderSizeBytes = { entry -> nodeFolderSizes[entry.fullPath]?.bytes },
            showHidden = netFiles.showHiddenFiles,
        )
    }

    LaunchedEffect(netFiles.pendingTransferConfirmation) {
        transferOverwriteConfirmed = false
    }

    var pathHistory by remember(server?.id) { mutableStateOf<List<String>>(emptyList()) }
    var pendingBackExit by remember(server?.id) { mutableStateOf(false) }

    LaunchedEffect(server?.id, netFiles.currentPath) {
        pathInput = netFiles.currentPath
        pathError = false
        // Local UI state resets on navigation; staged copy selection deliberately survives.
        showFullPath = false
        actionsEntryPath = null
        copyDialogOpen = false
        showNewFolderDialog = false
        renameTargetPath = null
        moveDialogOpen = false
        moveTargetError = false
    }

    LaunchedEffect(server?.id, netFiles.currentPath, netFiles.filesLoad.hasLoaded, netFiles.filesLoad.error) {
        val activeServer = server ?: return@LaunchedEffect
        val normalized = normalizeRemotePath(netFiles.currentPath) ?: "/"
        if (pathHistory.isEmpty()) {
            val expectedStart = prefs.lastFilesPathsByServerId[activeServer.id] ?: "/"
            if (netFiles.filesLoad.hasLoaded || netFiles.filesLoad.error != null || normalized == expectedStart) {
                pathHistory = listOf(normalized)
            }
        }
    }

    LaunchedEffect(pendingBackExit) {
        if (pendingBackExit) {
            delay(DOUBLE_BACK_EXIT_WINDOW_MS)
            pendingBackExit = false
        }
    }

    fun browseTo(targetPath: String, isParentStep: Boolean = false) {
        val activeServer = server ?: return
        val normalized = normalizeRemotePath(targetPath) ?: return
        pendingBackExit = false
        val currentNorm = normalizeRemotePath(netFiles.currentPath) ?: "/"
        val base = pathHistory.ifEmpty { listOf(currentNorm) }
        pathHistory = pushRemotePathHistory(base, normalized, isParentStep = isParentStep)
        viewModel.loadFiles(activeServer, normalized)
    }

    val modalOrEditorOpen = netFiles.openedFilePath != null ||
        showTransferReceipts ||
        actionsEntryPath != null ||
        copyDialogOpen ||
        showNewFolderDialog ||
        renameTargetPath != null ||
        moveDialogOpen ||
        netFiles.pendingTransferConfirmation != null ||
        netFiles.pendingConfirmation != null

    BackHandler(enabled = !modalOrEditorOpen) {
        val step = popRemotePathHistory(pathHistory)
        val activeServer = server
        if (step.navigateToPath != null && activeServer != null) {
            pathHistory = step.nextHistory
            pendingBackExit = false
            viewModel.loadFiles(activeServer, step.navigateToPath)
        } else if (pendingBackExit) {
            pendingBackExit = false
            onBack()
        } else {
            pendingBackExit = true
        }
    }

    val saverLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { destination ->
        val entry = pendingDownloadEntry
        val sourceServerId = pendingDownloadServerId
        pendingDownloadEntry = null
        pendingDownloadServerId = null
        val sourceServer = uiState.servers.firstOrNull { it.id == sourceServerId }
        if (destination != null && entry != null && sourceServer != null) {
            viewModel.prepareFileDownload(sourceServer, entry, destination)
        }
    }
    val pickerLauncher = rememberFilePickerLauncher(
        type = FileKitType.File(),
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { source ->
        if (source != null && server != null) {
            viewModel.prepareFileUpload(server, source)
        }
    }

    if (showTransferReceipts) {
        TransferReceiptsSheet(
            receipts = transferReceipts,
            onDismiss = { showTransferReceipts = false },
            onRetryFailed = {
                showTransferReceipts = false
                viewModel.retryFailedTransfers()
            },
            onRetry = { receipt ->
                showTransferReceipts = false
                val payload = receipt.retry
                if (payload is FileTransferRetryPayload.Download) {
                    pendingDownloadServerId = payload.serverId
                    pendingDownloadEntry = payload.entry
                    saverLauncher.launch(
                        suggestedName = payload.entry.name,
                        extension = payload.entry.name.substringAfterLast('.', "").ifEmpty { null },
                    )
                } else {
                    viewModel.retryTransfer(receipt.id)
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalIconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("files-back-button"),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        modifier = Modifier.size(18.dp),
                    )
                }
                // Node picker lives on this screen, not in a node detail pane.
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    FilledTonalButton(
                        onClick = { nodeMenuExpanded = true },
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Text(
                            text = if (server != null) server.name else "Select a node",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = nodeMenuExpanded,
                        onDismissRequest = { nodeMenuExpanded = false },
                    ) {
                        uiState.servers.forEach { node ->
                            DropdownMenuItem(
                                text = { Text(node.name) },
                                onClick = {
                                    nodeMenuExpanded = false
                                    viewModel.selectServer(node.id)
                                    onSelectServer(node.id)
                                },
                            )
                        }
                    }
                }
                if (server != null && netFiles.filesLoad.hasLoaded) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            text = "${shownFiles.size}",
                            style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            if (viewModel.sftpSupported && server != null) {
                FilledTonalIconButton(
                    enabled = !netFiles.filesLoad.isLoading,
                    onClick = { viewModel.loadFiles(server, netFiles.currentPath) },
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (viewModel.sftpSupported && server != null) {
            if (stagedPaths.isNotEmpty()) {
                val stagedSource = uiState.servers.firstOrNull { it.id == stagedSourceId }
                NodeSelectionBar(
                    stagedPaths = stagedPaths,
                    stagedSourceName = stagedSource?.name ?: stagedSourceName,
                    isStagedOnCurrentNode = isStagedOnCurrentNode,
                    canCopyToTarget = isStagedOnCurrentNode || stagedSource != null,
                    readOnly = prefs.safeReadOnlyMode,
                    onClear = { viewModel.clearNodeCopySelection() },
                    onRename = { path ->
                        renameTargetPath = path
                        renameName = path.substringAfterLast('/')
                    },
                    onMove = {
                        moveTargetDir = parentRemotePath(netFiles.currentPath)
                        moveTargetError = false
                        moveDialogOpen = true
                    },
                    onDelete = {
                        viewModel.requestDelete(server, stagedPaths.toList())
                        viewModel.clearNodeCopySelection()
                    },
                    onCopyToNode = { copyDialogOpen = true },
                    onCopyHere = {
                        stagedSource?.let { sourceNode ->
                            viewModel.copyStagedToHere(sourceNode, server, netFiles.currentPath)
                        }
                    },
                )
            }

            // Sticky path bar and search field stay pinned above the scrollable directory listing.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 2.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ExpressiveCard(
                    tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = compactRemotePathLabel(netFiles.currentPath),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { showFullPath = !showFullPath },
                            )
                            IconButton(
                                enabled = netFiles.currentPath != "/" && !netFiles.filesLoad.isLoading,
                                onClick = {
                                    browseTo(
                                        targetPath = parentRemotePath(netFiles.currentPath),
                                        isParentStep = true,
                                    )
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowUpward,
                                    contentDescription = "Parent directory",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = { showFullPath = !showFullPath },
                                modifier = Modifier.size(36.dp).testTag("remote-path-reveal"),
                            ) {
                                Icon(
                                    Icons.Rounded.Info,
                                    contentDescription = if (showFullPath) "Hide absolute path" else "Show absolute path",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        if (showFullPath) {
                            val enteredPath = normalizeRemotePath(pathInput)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(end = 8.dp, bottom = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Absolute remote path",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                SelectionContainer {
                                    Text(
                                        text = netFiles.currentPath,
                                        style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                OutlinedTextField(
                                    value = pathInput,
                                    onValueChange = {
                                        pathInput = it
                                        pathError = false
                                    },
                                    label = { Text("Absolute Remote Path") },
                                    placeholder = { Text("/var/lib/docker") },
                                    singleLine = true,
                                    isError = pathError,
                                    supportingText = if (pathError) {
                                        { Text("Enter an absolute path beginning with /") }
                                    } else null,
                                    modifier = Modifier.fillMaxWidth().testTag("remote-path-input"),
                                )
                                FilledTonalButton(
                                    enabled = enteredPath != null && !netFiles.filesLoad.isLoading,
                                    onClick = {
                                        if (enteredPath == null) pathError = true else browseTo(enteredPath)
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                ) { Text("Go") }
                            }
                        }
                    }
                }

                if (netFiles.filesLoad.error == null && netFiles.files.isNotEmpty()) {
                    ExpressiveSearchField(
                        query = netFiles.fileQuery,
                        onQueryChange = { viewModel.setFileQuery(server.id, it) },
                        placeholder = "Search this folder",
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                !viewModel.sftpSupported -> {
                    ExpressiveCard(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Text(
                            text = "SFTP is not available on this platform. Remote files cannot be browsed " +
                                "or transferred here; choose a node to inspect its identity.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                server == null -> {
                    ExpressiveCard(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Text(
                            text = if (requestedId != null) {
                                "That node is unavailable. It may have been removed or is offline."
                            } else if (uiState.servers.isEmpty()) {
                                "Add a node to browse its files."
                            } else {
                                "Choose a node above to browse its files."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    // Pull-to-refresh re-lists the current directory — the same call as the Refresh
                    // button above; the spinner rides the existing filesLoad busy state, so it ends
                    // exactly when the listing completes or fails.
                    PullToRefreshBox(
                        isRefreshing = netFiles.filesLoad.isLoading,
                        onRefresh = { viewModel.loadFiles(server, netFiles.currentPath) },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(FilesPullToRefreshTag),
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            netFiles.statusMessage?.let { msg ->
                                item(key = "status-message") {
                                    ExpressiveCard(
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        tonalContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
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

                            if (netFiles.activeTransfers.isNotEmpty()) {
                                item(key = "active-file-transfers") {
                                    Column(
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ExpressiveSectionHeader(
                                            title = "File Transfers",
                                            count = netFiles.activeTransfers.size,
                                        )
                                        ExpressiveGroupedCard {
                                            netFiles.activeTransfers.forEachIndexed { index, transfer ->
                                                ActiveTransferRow(
                                                    transfer = transfer,
                                                    storageUnit = prefs.storageUnit,
                                                    count = netFiles.activeTransfers.size,
                                                    index = index,
                                                    onCancel = { viewModel.cancelFileTransfer(server.id, transfer.id) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (prefs.safeReadOnlyMode) {
                                item(key = "safe-read-only-notice") {
                                    Text(
                                        text = "Uploads, editor saves, folder management and node copies are blocked by Safe Read-Only Mode.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                            }

                            if (netFiles.openedFileLoading) {
                                item(key = "opened-file-loading") {
                                    Column(
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text(
                                            text = "Opening remote file…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            if (netFiles.filesLoad.isLoading) {
                                item(key = "files-loading") {
                                    Column(
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text(
                                            text = if (netFiles.filesLoad.hasLoaded) "Refreshing ${netFiles.currentPath}…" else "Loading ${netFiles.currentPath}…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            netFiles.filesLoad.error?.let { error ->
                                item(key = "files-load-error") {
                                    val permissionDenied = isRemoteFilePermissionError(error)
                                    ExpressiveCard(
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        tonalContainerColor = if (permissionDenied) {
                                            MaterialTheme.colorScheme.errorContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerLow
                                        },
                                    ) {
                                        Text(
                                            text = if (permissionDenied) {
                                                "Permission denied while listing ${netFiles.currentPath}. Check ${server.username}'s " +
                                                    "access or sudo credentials in Edit Node; directory reads are not silently elevated."
                                            } else {
                                                "Could not list ${netFiles.currentPath}: $error"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (permissionDenied) {
                                                MaterialTheme.colorScheme.onErrorContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                        Spacer(Modifier.height(8.dp))
                                        TextButton(onClick = { viewModel.loadFiles(server, netFiles.currentPath) }) {
                                            Text("Retry files")
                                        }
                                    }
                                }
                            }

                            when {
                                !netFiles.filesLoad.hasLoaded && !netFiles.filesLoad.isLoading && netFiles.filesLoad.error == null -> {
                                    item(key = "files-initial") {
                                        ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                            Text(
                                                text = "Choose a remote directory to browse.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                                netFiles.filesLoad.hasLoaded && !netFiles.filesLoad.isLoading &&
                                    netFiles.filesLoad.error == null && netFiles.files.isEmpty() -> {
                                    item(key = "files-empty") {
                                        ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                            Text(
                                                text = "This folder is empty.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            if (!prefs.safeReadOnlyMode) {
                                                Spacer(Modifier.height(4.dp))
                                                TextButton(onClick = {
                                                    newFolderName = ""
                                                    showNewFolderDialog = true
                                                }) { Text("New folder") }
                                            }
                                        }
                                    }
                                }
                                netFiles.files.isNotEmpty() && shownFiles.isEmpty() -> {
                                    item(key = "files-no-match") {
                                        ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                            Text(
                                                text = "No files match your search.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            TextButton(onClick = { viewModel.setFileQuery(server.id, "") }) { Text("Clear search") }
                                        }
                                    }
                                }
                                shownFiles.isNotEmpty() -> {
                                    itemsIndexed(shownFiles, key = { _, entry -> entry.fullPath }) { index, entry ->
                                        val isSelected = entry.fullPath in stagedPaths
                                        ExpressiveGroupedItem(
                                            index = index,
                                            count = shownFiles.size,
                                            containerColor = if (isSelected) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                            modifier = Modifier.combinedClickable(
                                                onClick = {
                                                    if (entry.isDirectory) {
                                                        browseTo(entry.fullPath)
                                                    } else {
                                                        viewModel.openRemoteFile(server, entry.fullPath)
                                                    }
                                                },
                                                onLongClick = { actionsEntryPath = entry.fullPath },
                                            ),
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                ExpressiveIconTile(
                                                    icon = if (entry.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                                                    containerColor = when {
                                                        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                        entry.isDirectory -> MaterialTheme.colorScheme.primaryContainer
                                                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                                    },
                                                    contentColor = when {
                                                        isSelected -> MaterialTheme.colorScheme.onPrimaryContainer
                                                        entry.isDirectory -> MaterialTheme.colorScheme.onPrimaryContainer
                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    size = 36.dp,
                                                    iconSize = 18.dp,
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = remoteEntryDisplayName(entry.name, entry.fullPath),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    val sizeState = nodeFolderSizes[entry.fullPath]
                                                    val detail = if (!entry.isDirectory) {
                                                        Formatters.formatBytes(entry.sizeBytes, prefs.storageUnit)
                                                    } else when {
                                                        sizeState?.isLoading == true -> "measuring…"
                                                        sizeState?.bytes != null -> {
                                                            val count = sizeState.itemCount?.let { " · $it items" }.orEmpty()
                                                            "${Formatters.formatBytes(sizeState.bytes, prefs.storageUnit)} on disk$count"
                                                        }
                                                        sizeState?.error != null -> "size unavailable"
                                                        else -> "measuring…"
                                                    }
                                                    Text(
                                                        text = "${entry.permissions} · $detail",
                                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                        color = if (isSelected) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    LaunchedEffect(server.id, entry.fullPath, folderSizeGeneration) {
                                                        if (entry.isDirectory) viewModel.requestFolderSize(server, entry)
                                                    }
                                                }
                                                FileActionsOverflow(
                                                    entry = entry,
                                                    selected = isSelected,
                                                    sheetOpen = actionsEntryPath == entry.fullPath,
                                                    onSheetOpenChange = { open ->
                                                        actionsEntryPath = if (open) entry.fullPath else null
                                                    },
                                                    readOnly = prefs.safeReadOnlyMode,
                                                    onDownload = {
                                                        pendingDownloadServerId = server.id
                                                        pendingDownloadEntry = entry
                                                        saverLauncher.launch(
                                                            suggestedName = entry.name,
                                                            extension = entry.name.substringAfterLast('.', "").ifEmpty { null },
                                                        )
                                                    },
                                                    onEdit = { viewModel.openRemoteFile(server, entry.fullPath) },
                                                    onToggleSelect = {
                                                        viewModel.toggleNodeCopySelection(server, entry.fullPath)
                                                    },
                                                    onRename = {
                                                        renameTargetPath = entry.fullPath
                                                        renameName = entry.name
                                                    },
                                                    onDelete = { viewModel.requestDelete(server, listOf(entry.fullPath)) },
                                                )
                                                if (entry.isDirectory) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.ChevronRight,
                                                        contentDescription = "Open directory",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = pendingBackExit,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .testTag("files-double-back-hint")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(
                        text = "Press back again to exit Files",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }

        val listingReady = viewModel.sftpSupported &&
            server != null &&
            !netFiles.filesLoad.isLoading &&
            netFiles.filesLoad.error == null &&
            netFiles.files.isNotEmpty()

        FilesStickyFooter(
            canUpload = viewModel.sftpSupported && server != null && !prefs.safeReadOnlyMode,
            canCreateFolder = viewModel.sftpSupported && server != null && !prefs.safeReadOnlyMode && !netFiles.filesLoad.isLoading,
            listingReady = listingReady,
            fileSort = netFiles.fileSort,
            sortExpanded = sortExpanded,
            onSortExpandedChange = { sortExpanded = it },
            onSelectSort = { option ->
                server?.let { viewModel.setFileSort(it.id, option) }
                sortExpanded = false
            },
            showHiddenFiles = netFiles.showHiddenFiles,
            onToggleHidden = {
                server?.let { viewModel.setShowHiddenFiles(it.id, !netFiles.showHiddenFiles) }
            },
            onUploadClick = pickerLauncher::launch,
            onNewFolderClick = {
                newFolderName = ""
                showNewFolderDialog = true
            },
            receiptsCount = transferReceipts.size,
            activeTransferCount = netFiles.activeTransfers.size,
            receiptsOpen = showTransferReceipts,
            onReceiptsClick = { showTransferReceipts = true },
        )

        if (viewModel.sftpSupported && server != null) {

        netFiles.openedFilePath?.let { path ->
            val fileDirty = netFiles.openedFileDraft != netFiles.openedFileOriginal
            fun requestCloseFile() {
                if (netFiles.isSavingFile) return
                if (fileDirty) showDiscardFile = true else viewModel.closeRemoteFile(server.id)
            }
            fun discardAndCloseFile() {
                showDiscardFile = false
                viewModel.closeRemoteFile(server.id)
            }
            BackHandler(enabled = !netFiles.isSavingFile) { requestCloseFile() }
            ModalBottomSheet(onDismissRequest = { requestCloseFile() }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = path,
                        style = MaterialTheme.typography.titleMedium.merge(design.monoNumericStyle),
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ) {
                        Text(
                            text = "Saving automatically creates a .bak backup",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    OutlinedTextField(
                        value = netFiles.openedFileDraft,
                        onValueChange = { viewModel.updateFileDraft(server.id, it) },
                        enabled = !netFiles.isSavingFile,
                        isError = netFiles.openedFileError != null,
                        supportingText = netFiles.openedFileError?.let { error -> { Text(error) } },
                        modifier = Modifier.fillMaxWidth().height(280.dp),
                        textStyle = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                        shape = RoundedCornerShape(18.dp),
                    )
                    if (netFiles.isSavingFile) {
                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Saving with backup…", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(
                            enabled = !netFiles.isSavingFile,
                            onClick = { requestCloseFile() },
                        ) {
                            Text("Cancel")
                        }
                        Button(
                            enabled = !prefs.safeReadOnlyMode && !netFiles.isSavingFile,
                            onClick = { viewModel.saveRemoteFile(server) },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("Save + Backup")
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
            if (showDiscardFile) {
                AlertDialog(
                    onDismissRequest = { showDiscardFile = false },
                    icon = {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    title = { Text("Discard file changes?") },
                    text = { Text("The edited remote file has not been saved. Closing it will discard this draft.") },
                    confirmButton = {
                        TextButton(onClick = { discardAndCloseFile() }) {
                            Text("Discard changes", color = MaterialTheme.colorScheme.error)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDiscardFile = false }) { Text("Keep editing") }
                    },
                )
            }
        }

        // Size gate plus upload/node-copy conflict preflight. Downloads stay chooser-mediated:
        // this dialog never claims to detect collisions in the system-selected local destination.
        netFiles.pendingTransferConfirmation?.let { pending ->
            val direction = pending.direction
            val targetName = uiState.servers.firstOrNull { it.id == pending.targetServerId }?.name
            val collisions = pending.collisionTargetPaths
            val consent = if (transferOverwriteConfirmed) collisions else emptySet()
            AlertDialog(
                onDismissRequest = { viewModel.dismissPendingTransfer(server.id) },
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text(
                        text = when (direction) {
                            FileTransferDirection.DOWNLOAD -> "Download Large File?"
                            FileTransferDirection.UPLOAD -> "Confirm Upload"
                            FileTransferDirection.NODE_TO_NODE -> "Confirm Node Copy"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (direction != FileTransferDirection.NODE_TO_NODE) {
                            Text(
                                text = "${Formatters.formatBytes(pending.totalBytes, prefs.storageUnit)} — ${pending.localName}",
                                style = MaterialTheme.typography.titleMedium.merge(design.monoNumericStyle),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = when (direction) {
                                FileTransferDirection.DOWNLOAD ->
                                    "Streams ${pending.remotePath} from ${server.name}. The system saver chooses the local destination and handles any existing-file choice."
                                FileTransferDirection.UPLOAD ->
                                    "Streams ${pending.localName} to ${pending.remotePath} on ${server.name}."
                                FileTransferDirection.NODE_TO_NODE ->
                                    "${transferBatchSummary(pending.targets)} to ${targetName ?: "the selected node"}. " +
                                        if (pending.requiresSizeConfirmation) {
                                            "This confirms the selected files over 100 MB."
                                        } else {
                                            "Review destination conflicts before copying."
                                        }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (collisions.isNotEmpty()) {
                            Text(
                                text = "Existing destinations — skipped unless overwrite is approved:",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            collisions.forEach { path ->
                                Text(
                                    text = path,
                                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = transferOverwriteConfirmed,
                                    onCheckedChange = { transferOverwriteConfirmed = it },
                                )
                                Text("Overwrite only the destinations listed above")
                            }
                            Text(
                                text = "Each approved overwrite keeps the previous content at <target>.bak.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val newCount = pending.targets.count { it.disposition == TransferDisposition.NEW }
                        if (direction == FileTransferDirection.NODE_TO_NODE && newCount > 0) {
                            Text(
                                text = "$newCount new destination(s) will be copied. " +
                                    "Unapproved collisions are skipped without an operation audit.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        shape = RoundedCornerShape(999.dp),
                        onClick = { viewModel.confirmPendingTransfer(server.id, consent) },
                    ) {
                        Text(
                            when {
                                direction == FileTransferDirection.DOWNLOAD -> "Download Anyway"
                                direction == FileTransferDirection.UPLOAD && collisions.isNotEmpty() && consent.isEmpty() ->
                                    "Upload (skip existing)"
                                direction == FileTransferDirection.NODE_TO_NODE && collisions.isNotEmpty() && consent.isEmpty() ->
                                    "Copy (skip existing)"
                                direction == FileTransferDirection.NODE_TO_NODE -> "Copy"
                                else -> "Upload Anyway"
                            },
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissPendingTransfer(server.id) }) {
                        Text("Cancel")
                    }
                },
            )
        }

        if (copyDialogOpen) {
            val source = uiState.servers.firstOrNull { it.id == stagedSourceId } ?: server
            val targets = uiState.servers.filter { it.id != source.id }
            val target = targets.firstOrNull { it.id == copyTargetId }
            val resolvedDir = normalizeRemotePath(copyTargetDir)
            LaunchedEffect(target?.id) {
                pickerPath = "/"
                copyTargetDir = "/"
                pickerError = null
                pickerFiles = emptyList()
            }
            LaunchedEffect(target?.id, pickerPath) {
                val destination = target ?: return@LaunchedEffect
                try {
                    pickerFiles = viewModel.listRemoteDirectories(destination, pickerPath)
                    pickerError = null
                } catch (failed: Throwable) {
                    pickerFiles = emptyList()
                    pickerError = failed.message ?: "Destination folders could not be listed"
                }
            }
            AlertDialog(
                onDismissRequest = { copyDialogOpen = false },
                shape = RoundedCornerShape(28.dp),
                title = { Text("Copy to another node", style = MaterialTheme.typography.headlineSmall) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "${stagedPaths.size} ${if (stagedPaths.size == 1) "item" else "items"} from ${source.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { targetMenuExpanded = true },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Dns,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = target?.name ?: "Choose destination node",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowDropDown,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = targetMenuExpanded,
                                onDismissRequest = { targetMenuExpanded = false },
                            ) {
                                targets.forEach { node ->
                                    DropdownMenuItem(
                                        text = { Text(node.name) },
                                        onClick = {
                                            copyTargetId = node.id
                                            targetMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = pickerPath,
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        enabled = pickerPath != "/" && target != null,
                                        onClick = { pickerPath = parentRemotePath(pickerPath) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.ArrowUpward,
                                            contentDescription = "Parent folder",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    TextButton(
                                        enabled = target != null,
                                        onClick = { copyTargetDir = pickerPath },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) { Text("Use this folder") }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp, max = 140.dp)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    pickerFiles.forEach { folder ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    pickerPath = folder.fullPath
                                                    copyTargetDir = folder.fullPath
                                                    copyTargetError = false
                                                }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Folder,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = folder.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                    if (pickerFiles.isEmpty() && pickerError == null && target != null) {
                                        Text(
                                            text = "No subfolders here.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                                        )
                                    }
                                    pickerError?.let { error ->
                                        Text(text = error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        OutlinedTextField(
                            value = copyTargetDir,
                            onValueChange = {
                                copyTargetDir = it
                                copyTargetError = false
                            },
                            label = { Text("Destination directory") },
                            placeholder = { Text("/srv/backups") },
                            singleLine = true,
                            isError = copyTargetError,
                            modifier = Modifier.fillMaxWidth().testTag("copy-target-dir-input"),
                        )
                        if (copyTargetError) {
                            Text(
                                text = "Enter an absolute path beginning with /",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                stagedPaths.take(3).forEach { path ->
                                    Text(
                                        text = "$path → ${remotePathForUpload(copyTargetDir, path.substringAfterLast('/'))}",
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (stagedPaths.size > 3) {
                                    Text(
                                        text = "+${stagedPaths.size - 3} more item(s)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Folders copy their files and subfolders recursively. Destination conflicts and the 100 MB per-file gate are checked next; existing files are skipped unless approved.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = target != null && stagedPaths.isNotEmpty(),
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            if (resolvedDir == null) {
                                copyTargetError = true
                            } else if (target != null) {
                                viewModel.copyFilesToNode(source, stagedPaths.toList(), target, resolvedDir)
                                viewModel.clearNodeCopySelection()
                                copyDialogOpen = false
                            }
                        },
                    ) { Text("Copy") }
                },
                dismissButton = {
                    TextButton(onClick = { copyDialogOpen = false }) { Text("Cancel") }
                },
            )
        }

        if (showNewFolderDialog) {
            val candidate = newFolderName.trim()
            val nameError = remoteEntryNameError(candidate)
            AlertDialog(
                onDismissRequest = { showNewFolderDialog = false },
                shape = RoundedCornerShape(28.dp),
                title = { Text("New folder", style = MaterialTheme.typography.headlineSmall) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Creates the folder in ${netFiles.currentPath} on ${server.name}. " +
                                "Missing parents are created on the way.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = newFolderName,
                            onValueChange = { newFolderName = it },
                            label = { Text("Folder name") },
                            placeholder = { Text("backups") },
                            singleLine = true,
                            isError = nameError != null,
                            supportingText = nameError?.let { error -> { Text(error) } },
                            modifier = Modifier.fillMaxWidth().testTag("new-folder-name-input"),
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = nameError == null,
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            viewModel.createDirectory(server, candidate)
                            newFolderName = ""
                            showNewFolderDialog = false
                        },
                    ) { Text("Create") }
                },
                dismissButton = {
                    TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
                },
            )
        }

        renameTargetPath?.let { targetPath ->
            val candidate = renameName.trim()
            val nameError = remoteEntryNameError(candidate)
            val currentName = targetPath.substringAfterLast('/')
            AlertDialog(
                onDismissRequest = { renameTargetPath = null },
                shape = RoundedCornerShape(28.dp),
                title = { Text("Rename", style = MaterialTheme.typography.headlineSmall) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Renames '$targetPath' on ${server.name}. " +
                                "If that name is taken, the previous target stays at <name>.bak.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = renameName,
                            onValueChange = { renameName = it },
                            label = { Text("New name") },
                            singleLine = true,
                            isError = nameError != null,
                            supportingText = nameError?.let { error -> { Text(error) } },
                            modifier = Modifier.fillMaxWidth().testTag("rename-name-input"),
                        )
                        Text(
                            text = "$targetPath → ${remotePathForUpload(parentRemotePath(targetPath), candidate)}",
                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = nameError == null && candidate != currentName,
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            viewModel.requestRename(server, targetPath, candidate)
                            renameTargetPath = null
                        },
                    ) { Text("Rename") }
                },
                dismissButton = {
                    TextButton(onClick = { renameTargetPath = null }) { Text("Cancel") }
                },
            )
        }

        if (moveDialogOpen) {
            val resolvedDir = normalizeRemotePath(moveTargetDir)
            AlertDialog(
                onDismissRequest = { moveDialogOpen = false },
                shape = RoundedCornerShape(28.dp),
                title = { Text("Move", style = MaterialTheme.typography.headlineSmall) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${stagedPaths.size} item(s) from ${server.name}")
                        OutlinedTextField(
                            value = moveTargetDir,
                            onValueChange = {
                                moveTargetDir = it
                                moveTargetError = false
                            },
                            label = { Text("Destination directory") },
                            placeholder = { Text("/srv/archive") },
                            singleLine = true,
                            isError = moveTargetError,
                            supportingText = if (moveTargetError) {
                                { Text("Enter an absolute path beginning with /") }
                            } else null,
                            modifier = Modifier.fillMaxWidth().testTag("move-dir-input"),
                        )
                        stagedPaths.forEach { path ->
                            Text(
                                text = "$path → ${remotePathForUpload(moveTargetDir, path.substringAfterLast('/'))}",
                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "An existing target is kept at <target>.bak. Moving a folder into itself is refused.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = stagedPaths.isNotEmpty(),
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            if (resolvedDir == null) {
                                moveTargetError = true
                            } else {
                                viewModel.requestMove(server, stagedPaths.toList(), resolvedDir)
                                viewModel.clearNodeCopySelection()
                                moveDialogOpen = false
                            }
                        },
                    ) { Text("Move") }
                },
                dismissButton = {
                    TextButton(onClick = { moveDialogOpen = false }) { Text("Cancel") }
                },
            )
        }

        // Destructive file management (delete / rename / move) crosses the gate: the
        // Confirmation level preference renders this dialog, hold-to-confirm or biometrics.
        netFiles.pendingConfirmation?.let { pending ->
            ActionSafetyDialog(
                title = pending.dialogTitle,
                description = pending.dialogDescription,
                confirmationLevel = prefs.destructiveConfirmation,
                onConfirm = viewModel::confirmPendingAction,
                onDismiss = viewModel::dismissPendingAction,
            )
        }
        }
    }
}

/** Contextual selection card for staged manage and node-to-node copy actions. */
@Composable
private fun NodeSelectionBar(
    stagedPaths: Set<String>,
    stagedSourceName: String,
    isStagedOnCurrentNode: Boolean,
    canCopyToTarget: Boolean,
    readOnly: Boolean,
    onClear: () -> Unit,
    onRename: (String) -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onCopyToNode: () -> Unit,
    onCopyHere: () -> Unit,
) {
    val summaryText = if (isStagedOnCurrentNode) {
        if (stagedPaths.size == 1) {
            "1 selected · ${stagedPaths.single().substringAfterLast('/').ifEmpty { "/" }}"
        } else {
            "${stagedPaths.size} items selected"
        }
    } else {
        "${stagedPaths.size} staged from $stagedSourceName"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("files-selection-bar"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onClear)
                        .heightIn(min = 32.dp)
                        .testTag("files-clear-selection-button")
                        .semantics { contentDescription = "Clear selection" },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Clear",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (isStagedOnCurrentNode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(
                            enabled = !readOnly && stagedPaths.size == 1,
                            onClick = { onRename(stagedPaths.single()) },
                            modifier = Modifier.size(38.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        ) {
                            Icon(
                                Icons.Rounded.DriveFileRenameOutline,
                                contentDescription = "Rename selected item",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        FilledTonalIconButton(
                            enabled = !readOnly,
                            onClick = onMove,
                            modifier = Modifier.size(38.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.DriveFileMove,
                                contentDescription = "Move selected items",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        FilledTonalIconButton(
                            enabled = !readOnly,
                            onClick = onDelete,
                            modifier = Modifier.size(38.dp),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete selected items",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        enabled = !readOnly && canCopyToTarget,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(38.dp)
                            .testTag("files-copy-to-node-button"),
                        onClick = onCopyToNode,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Copy to node",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    OutlinedButton(
                        enabled = !readOnly,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp),
                        onClick = onCopyToNode,
                    ) {
                        Text(
                            text = "Other node…",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Button(
                        enabled = !readOnly && canCopyToTarget,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(38.dp)
                            .testTag("files-copy-here-button"),
                        onClick = onCopyHere,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Copy here",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** Persistent bottom dock holding primary Files actions so top chrome stays compact. */
@Composable
private fun FilesStickyFooter(
    canUpload: Boolean,
    canCreateFolder: Boolean,
    listingReady: Boolean,
    fileSort: RemoteFileSort,
    sortExpanded: Boolean,
    onSortExpandedChange: (Boolean) -> Unit,
    onSelectSort: (RemoteFileSort) -> Unit,
    showHiddenFiles: Boolean,
    onToggleHidden: () -> Unit,
    onUploadClick: () -> Unit,
    onNewFolderClick: () -> Unit,
    receiptsCount: Int,
    activeTransferCount: Int,
    receiptsOpen: Boolean,
    onReceiptsClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        tonalElevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("files-sticky-footer"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilesFooterAction(
                icon = Icons.Rounded.FileUpload,
                label = "Upload",
                enabled = canUpload,
                highlighted = canUpload,
                onClick = onUploadClick,
                modifier = Modifier.weight(1f),
            )
            FilesFooterAction(
                icon = Icons.Rounded.CreateNewFolder,
                label = "New Folder",
                enabled = canCreateFolder,
                onClick = onNewFolderClick,
                modifier = Modifier.weight(1f),
            )
            Box(modifier = Modifier.weight(1f)) {
                FilesFooterAction(
                    icon = Icons.AutoMirrored.Rounded.Sort,
                    label = "Sort · ${fileSort.label}",
                    contentDescription = "Sort files, currently ${fileSort.label}",
                    enabled = listingReady,
                    onClick = { onSortExpandedChange(true) },
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(
                    expanded = sortExpanded,
                    onDismissRequest = { onSortExpandedChange(false) },
                ) {
                    visibleRemoteFileSortOptions().forEach { option ->
                        DropdownMenuItem(
                            text = { Text("Sort: ${option.label}") },
                            onClick = { onSelectSort(option) },
                        )
                    }
                }
            }
            FilesFooterAction(
                icon = if (showHiddenFiles) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                label = if (showHiddenFiles) "Hidden on" else "Hidden off",
                contentDescription = if (showHiddenFiles) "Hide dotfiles" else "Show dotfiles",
                enabled = listingReady,
                selected = showHiddenFiles,
                onClick = onToggleHidden,
                modifier = Modifier.weight(1f),
            )
            FilesFooterAction(
                icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                label = if (activeTransferCount > 0) "Receipts ($activeTransferCount)" else "Receipts",
                contentDescription = "Transfer receipts",
                enabled = true,
                selected = receiptsOpen || activeTransferCount > 0,
                onClick = onReceiptsClick,
                modifier = Modifier
                    .weight(1f)
                    .testTag("transfer-receipts-button")
                    .semantics {
                        stateDescription = "$receiptsCount retained transfer receipt(s)"
                    },
            )
        }
    }
}

@Composable
private fun FilesFooterAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    selected: Boolean = false,
    contentDescription: String? = null,
) {
    val pillColor = when {
        !enabled -> Color.Transparent
        highlighted -> MaterialTheme.colorScheme.primaryContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> Color.Transparent
    }
    val iconColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        highlighted -> MaterialTheme.colorScheme.onPrimaryContainer
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val textColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
        highlighted || selected -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
            .padding(horizontal = 2.dp, vertical = 4.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 44.dp, height = 26.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(pillColor),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted || selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One running transfer: direction icon, name, path, progress bar and a Cancel pill. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ActiveTransferRow(
    transfer: ActiveFileTransfer,
    storageUnit: StorageUnit,
    index: Int,
    count: Int,
    onCancel: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val isDownload = transfer.direction == FileTransferDirection.DOWNLOAD
    val isNodeCopy = transfer.direction == FileTransferDirection.NODE_TO_NODE
    ExpressiveGroupedItem(
        index = index,
        count = count,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().semantics {
                stateDescription = "Transfer ${transfer.localFileName}: ${transfer.percent}% complete, " +
                    if (isNodeCopy) "node copy" else if (isDownload) "download" else "upload"
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ExpressiveIconTile(
                icon = when {
                    isNodeCopy -> Icons.Rounded.Sync
                    isDownload -> Icons.Rounded.FileDownload
                    else -> Icons.Rounded.FileUpload
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                size = 38.dp,
                iconSize = 19.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transfer.localFileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (isNodeCopy && transfer.targetPath != null) {
                        "${transfer.remotePath} → ${transfer.targetPath}"
                    } else {
                        transfer.remotePath
                    },
                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onCancel) {
                Text("Cancel")
            }
        }

        Spacer(Modifier.height(8.dp))

        val fraction = transfer.fraction
        if (fraction != null) {
            LinearWavyProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "${transfer.percent}% · " +
                    "${Formatters.formatBytes(transfer.bytesTransferred, storageUnit)} / " +
                    Formatters.formatBytes(transfer.totalBytes, storageUnit),
                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = Formatters.formatBytes(transfer.bytesTransferred, storageUnit),
                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** A 48dp overflow affordance and a long-press trigger share one options sheet per row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileActionsOverflow(
    entry: com.raulshma.grack.core.model.RemoteFileEntry,
    selected: Boolean,
    sheetOpen: Boolean,
    onSheetOpenChange: (Boolean) -> Unit,
    readOnly: Boolean,
    onDownload: () -> Unit,
    onEdit: () -> Unit,
    onToggleSelect: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val actionState = buildString {
        if (selected) append("Selected for node copy. ")
        if (entry.isDirectory) append("Folder; download and edit are unavailable. ")
        if (readOnly) append("Safe Read-Only Mode; node copy selection, rename and delete are unavailable.")
        if (isEmpty()) append("File actions available.")
    }
    IconButton(
        onClick = { onSheetOpenChange(true) },
        modifier = Modifier
            .size(48.dp)
            .semantics { stateDescription = actionState },
    ) {
        Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = "Actions for ${entry.name}",
        )
    }
    if (sheetOpen) {
        ModalBottomSheet(onDismissRequest = { onSheetOpenChange(false) }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(entry.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text = entry.fullPath,
                    style = MaterialTheme.typography.labelSmall.merge(LocalGlassrackDesign.current.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!entry.isDirectory) {
                    FileActionItem(
                        label = "Download",
                        icon = Icons.Rounded.FileDownload,
                        stateDescription = "Opens the system saver for ${entry.name}",
                        onClick = {
                            onSheetOpenChange(false)
                            onDownload()
                        },
                    )
                    FileActionItem(
                        label = "Edit",
                        icon = Icons.Rounded.Edit,
                        stateDescription = "Opens ${entry.name} in the text editor",
                        onClick = {
                            onSheetOpenChange(false)
                            onEdit()
                        },
                    )
                }
                FileActionItem(
                    label = if (selected) "Deselect for node copy" else "Select for node copy",
                    icon = Icons.Rounded.Sync,
                    enabled = !readOnly,
                    stateDescription = when {
                        readOnly -> "Unavailable in Safe Read-Only Mode"
                        selected -> "Selected for node copy"
                        else -> "Not selected for node copy"
                    },
                    onClick = {
                        onSheetOpenChange(false)
                        onToggleSelect()
                    },
                )
                FileActionItem(
                    label = "Rename",
                    icon = Icons.Rounded.DriveFileRenameOutline,
                    enabled = !readOnly,
                    stateDescription = if (readOnly) "Unavailable in Safe Read-Only Mode" else "Renames ${entry.name}",
                    onClick = {
                        onSheetOpenChange(false)
                        onRename()
                    },
                )
                FileActionItem(
                    label = "Delete",
                    icon = Icons.Rounded.DeleteOutline,
                    enabled = !readOnly,
                    destructive = true,
                    stateDescription = if (readOnly) "Unavailable in Safe Read-Only Mode" else "Deletes ${entry.name}",
                    onClick = {
                        onSheetOpenChange(false)
                        onDelete()
                    },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun FileActionItem(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    destructive: Boolean = false,
    stateDescription: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (destructive) MaterialTheme.colorScheme.error else LocalContentColor.current,
            )
        },
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .semantics { this.stateDescription = stateDescription },
    )
}

/** Session history is screen-level, not stored in any node's [FilesState]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TransferReceiptsSheet(
    receipts: List<FileTransferReceipt>,
    onDismiss: () -> Unit,
    onRetryFailed: () -> Unit,
    onRetry: (FileTransferReceipt) -> Unit,
) {
    val failedCount = receipts.count { it.retryable }
    val newest = receipts.lastOrNull()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Transfer receipts", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            // One polite announcement per newly completed receipt; the text only changes when
            // a terminal outcome is retained, so screen readers do not repeat the whole list.
            newest?.let {
                Text(
                    text = "Latest: ${it.outcome.name} · ${it.localFileName}",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Text(
                text = "Session only · newest first · up to $MAX_RETAINED_TRANSFER_RECEIPTS attempts across all nodes",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (failedCount > 0) {
                Button(
                    onClick = onRetryFailed,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    enabled = true,
                ) {
                    Text("Retry failed ($failedCount) — rechecks destinations first")
                }
            }
        }
        if (receipts.isEmpty()) {
            Text(
                text = "No completed transfers yet.",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(receipts.asReversed(), key = { it.id }) { receipt ->
                    TransferReceiptRow(receipt, onRetry)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TransferReceiptRow(
    receipt: FileTransferReceipt,
    onRetry: (FileTransferReceipt) -> Unit,
) {
    val outcomeColor = when (receipt.outcome) {
        FileTransferOutcome.SUCCESS -> MaterialTheme.colorScheme.primary
        FileTransferOutcome.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.error
    }
    val direction = when (receipt.direction) {
        FileTransferDirection.DOWNLOAD -> "Download"
        FileTransferDirection.UPLOAD -> "Upload"
        FileTransferDirection.NODE_TO_NODE -> "Node copy"
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "${receipt.outcome.name} · $direction",
                style = MaterialTheme.typography.labelLarge,
                color = outcomeColor,
                fontWeight = FontWeight.SemiBold,
            )
            Text(receipt.localFileName, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${receipt.serverName}: ${receipt.remotePath}",
                style = MaterialTheme.typography.labelSmall.merge(LocalGlassrackDesign.current.monoNumericStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            receipt.targetPath?.let { path ->
                Text(
                    text = "→ ${receipt.targetServerName ?: receipt.targetServerId.orEmpty()}: $path",
                    style = MaterialTheme.typography.labelSmall.merge(LocalGlassrackDesign.current.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "Measured duration: ${receipt.durationMs} ms" +
                    if (receipt.auditId != null) " · Audit ${receipt.auditId}" else " · No operation audit",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            receipt.error?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = outcomeColor)
            }
            if (receipt.retryable) {
                TextButton(onClick = { onRetry(receipt) }) {
                    Text(
                        if (receipt.direction == FileTransferDirection.DOWNLOAD) {
                            "Retry ${receipt.localFileName} with system saver"
                        } else {
                            "Retry ${receipt.localFileName}"
                        },
                    )
                }
            }
        }
    }
}
