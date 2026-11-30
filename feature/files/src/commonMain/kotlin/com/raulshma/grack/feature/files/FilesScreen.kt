package com.raulshma.grack.feature.files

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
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
import com.raulshma.grack.core.designsystem.NavigationMenuButton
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
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: FilesViewModel = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val fileStates by viewModel.fileStates.collectAsState()
    val prefs = uiState.preferences
    val design = LocalGlassrackDesign.current
    val requestedId = selectedServerId ?: uiState.selectedServerId
    val server = uiState.servers.firstOrNull { it.id == requestedId }
    val netFiles = requestedId?.let { fileStates[it] } ?: FilesState(serverId = requestedId.orEmpty())

    // App lock/background must not leave remote file plaintext in memory.
    ObserveAppBackground(onBackground = viewModel::clearSensitiveEditorDrafts)

    // Leaving the screen never leaves a staged confirmation silently pending; the gate
    // records the refusal (BLOCKED ledger entry) exactly as the Containers pane does.
    DisposableEffect(viewModel) {
        onDispose { viewModel.cancelPendingActions() }
    }

    LaunchedEffect(requestedId) {
        if (requestedId != null && requestedId != uiState.selectedServerId) {
            viewModel.selectServer(requestedId)
        }
    }
    LaunchedEffect(server?.id) {
        if (server != null && !viewModel.filesState(server.id).filesLoad.hasLoaded) {
            viewModel.loadFiles(server, "/")
        }
    }

    var nodeMenuExpanded by remember { mutableStateOf(false) }
    var pendingDownloadEntry by remember(server?.id) { mutableStateOf<com.raulshma.grack.core.model.RemoteFileEntry?>(null) }
    var fileSearch by remember(server?.id) { mutableStateOf("") }
    var fileSort by remember(server?.id) { mutableStateOf(RemoteFileSort.NAME) }
    var sortExpanded by remember { mutableStateOf(false) }
    var pathInput by remember(server?.id) { mutableStateOf(netFiles.currentPath) }
    var pathError by remember(server?.id) { mutableStateOf(false) }
    var showDiscardFile by remember(server?.id) { mutableStateOf(false) }
    var selectedPaths by remember(server?.id) { mutableStateOf<Set<String>>(emptySet()) }
    var copyDialogOpen by remember(server?.id) { mutableStateOf(false) }
    var targetMenuExpanded by remember { mutableStateOf(false) }
    var copyTargetId by remember(server?.id) { mutableStateOf<String?>(null) }
    var copyTargetDir by remember(server?.id) { mutableStateOf("/") }
    var copyTargetError by remember(server?.id) { mutableStateOf(false) }
    var copyOverwriteConfirmed by remember(server?.id) { mutableStateOf(false) }
    var copyLargeConfirmed by remember(server?.id) { mutableStateOf(false) }
    var showNewFolderDialog by remember(server?.id) { mutableStateOf(false) }
    var newFolderName by remember(server?.id) { mutableStateOf("") }
    var renameTargetPath by remember(server?.id) { mutableStateOf<String?>(null) }
    var renameName by remember(server?.id) { mutableStateOf("") }
    var moveDialogOpen by remember(server?.id) { mutableStateOf(false) }
    var moveTargetDir by remember(server?.id) { mutableStateOf("/") }
    var moveTargetError by remember(server?.id) { mutableStateOf(false) }
    val shownFiles = remember(netFiles.files, fileSearch, fileSort) {
        filterAndSortRemoteFiles(netFiles.files, fileSearch, fileSort)
    }

    LaunchedEffect(server?.id, netFiles.currentPath) {
        pathInput = netFiles.currentPath
        pathError = false
        // Selections are absolute paths in the directory that was visible when picked;
        // navigating elsewhere must not carry them into a copy action.
        selectedPaths = emptySet()
        copyDialogOpen = false
        copyOverwriteConfirmed = false
        copyLargeConfirmed = false
        showNewFolderDialog = false
        renameTargetPath = null
        moveDialogOpen = false
        moveTargetError = false
    }

    val saverLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { destination ->
        val entry = pendingDownloadEntry
        pendingDownloadEntry = null
        if (destination != null && entry != null && server != null) {
            viewModel.prepareFileDownload(server, entry, destination)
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

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NavigationMenuButton(onClick = onOpenDrawer)
            // Node picker lives on this screen, not in a node detail pane.
            Box {
                FilledTonalButton(
                    onClick = { nodeMenuExpanded = true },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(if (server != null) "Node: ${server.name}" else "Select a node")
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
        }

        if (!viewModel.sftpSupported) {
            ExpressiveCard(
                modifier = Modifier.padding(top = 12.dp),
                tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    text = "SFTP is not available on this platform. Remote files cannot be browsed " +
                        "or transferred here; choose a node to inspect its identity.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        if (server == null) {
            ExpressiveCard(
                modifier = Modifier.padding(top = 12.dp),
                tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Text(
                    text = if (requestedId != null) {
                        "That node is unavailable. It may have been removed or is offline."
                    } else {
                        "Add a node to browse its files."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        if (selectedPaths.isNotEmpty()) {
            ExpressiveCard(
                tonalContainerColor = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${selectedPaths.size} selected",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { selectedPaths = emptySet() }) { Text("Clear") }
                        FilledTonalButton(
                            enabled = !prefs.safeReadOnlyMode,
                            onClick = {
                                copyOverwriteConfirmed = false
                                copyLargeConfirmed = false
                                copyDialogOpen = true
                            },
                        ) { Text("Copy to node…") }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Rename is a single-target verb; the per-row pill covers it too.
                        TextButton(
                            enabled = !prefs.safeReadOnlyMode && selectedPaths.size == 1,
                            onClick = {
                                val only = selectedPaths.single()
                                renameTargetPath = only
                                renameName = only.substringAfterLast('/')
                            },
                        ) {
                            Icon(Icons.Rounded.DriveFileRenameOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Rename")
                        }
                        TextButton(
                            enabled = !prefs.safeReadOnlyMode,
                            onClick = {
                                // Prefill with the parent directory: the one move that needs
                                // no typing most often, and never a same-directory no-op.
                                moveTargetDir = parentRemotePath(netFiles.currentPath)
                                moveTargetError = false
                                moveDialogOpen = true
                            },
                        ) {
                            Icon(Icons.Rounded.DriveFileMove, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Move…")
                        }
                        TextButton(
                            enabled = !prefs.safeReadOnlyMode,
                            onClick = {
                                viewModel.requestDelete(server, selectedPaths.toList())
                                selectedPaths = emptySet()
                            },
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }

        // Pull-to-refresh re-lists the current directory — the same call as the Refresh
        // button above; the spinner rides the existing filesLoad busy state, so it ends
        // exactly when the listing completes or fails.
        PullToRefreshBox(
            isRefreshing = netFiles.filesLoad.isLoading,
            onRefresh = { viewModel.loadFiles(server, netFiles.currentPath) },
            modifier = Modifier
                .weight(1f)
                .testTag(FilesPullToRefreshTag),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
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

                if (netFiles.activeTransfers.isNotEmpty()) {
                    item(key = "active-file-transfers") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

                // Remote File Explorer
                item(key = "remote-file-explorer") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExpressiveSectionHeader(
                            title = "Remote File Explorer",
                            count = netFiles.files.size,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                enabled = netFiles.currentPath != "/" && !netFiles.filesLoad.isLoading,
                                onClick = { viewModel.loadFiles(server, parentRemotePath(netFiles.currentPath)) },
                            ) { Text("Parent Dir") }
                            TextButton(
                                enabled = !netFiles.filesLoad.isLoading,
                                onClick = { viewModel.loadFiles(server, netFiles.currentPath) },
                            ) { Text("Refresh") }
                            FilledTonalButton(
                                enabled = !prefs.safeReadOnlyMode && !netFiles.filesLoad.isLoading,
                                onClick = {
                                    newFolderName = ""
                                    showNewFolderDialog = true
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("New Folder")
                            }
                        }

                        ExpressiveCard(
                            tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Path",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    remotePathBreadcrumbs(netFiles.currentPath).forEach { crumb ->
                                        TextButton(
                                            enabled = crumb.path != netFiles.currentPath && !netFiles.filesLoad.isLoading,
                                            onClick = { viewModel.loadFiles(server, crumb.path) },
                                        ) { Text(crumb.label) }
                                    }
                                }
                            }
                        }

                        val enteredPath = normalizeRemotePath(pathInput)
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            FilledTonalButton(
                                enabled = enteredPath != null && !netFiles.filesLoad.isLoading,
                                onClick = {
                                    if (enteredPath == null) pathError = true else viewModel.loadFiles(server, enteredPath)
                                },
                                shape = RoundedCornerShape(999.dp),
                            ) { Text("Go") }
                            FilledTonalButton(
                                enabled = !prefs.safeReadOnlyMode,
                                onClick = pickerLauncher::launch,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Upload File Here")
                            }
                        }
                        if (prefs.safeReadOnlyMode) {
                            Text(
                                text = "Uploads, editor saves, folder management and node copies are blocked by Safe Read-Only Mode.",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        if (netFiles.openedFileLoading) {
                            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "Opening remote file…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (netFiles.filesLoad.isLoading) {
                            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = if (netFiles.filesLoad.hasLoaded) "Refreshing ${netFiles.currentPath}…" else "Loading ${netFiles.currentPath}…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        netFiles.filesLoad.error?.let { error ->
                            val permissionDenied = isRemoteFilePermissionError(error)
                            ExpressiveCard(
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

                        if (!netFiles.filesLoad.isLoading && netFiles.filesLoad.error == null && netFiles.files.isNotEmpty()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ExpressiveSearchField(
                                    query = fileSearch,
                                    onQueryChange = { fileSearch = it },
                                    placeholder = "Search this folder",
                                    modifier = Modifier.weight(1f),
                                )
                                Box {
                                    FilledTonalButton(
                                        onClick = { sortExpanded = true },
                                        shape = RoundedCornerShape(999.dp),
                                    ) { Text(fileSort.label) }
                                    DropdownMenu(
                                        expanded = sortExpanded,
                                        onDismissRequest = { sortExpanded = false },
                                    ) {
                                        RemoteFileSort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text("Sort: ${option.label}") },
                                                onClick = {
                                                    fileSort = option
                                                    sortExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        when {
                            !netFiles.filesLoad.hasLoaded && !netFiles.filesLoad.isLoading && netFiles.filesLoad.error == null -> {
                                ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Text(
                                        text = "Choose a remote directory to browse.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            netFiles.filesLoad.hasLoaded && !netFiles.filesLoad.isLoading &&
                                netFiles.filesLoad.error == null && netFiles.files.isEmpty() -> {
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
                            netFiles.files.isNotEmpty() && shownFiles.isEmpty() -> {
                                ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Text(
                                        text = "No files match your search.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(onClick = { fileSearch = "" }) { Text("Clear search") }
                                }
                            }
                            shownFiles.isNotEmpty() -> ExpressiveGroupedCard {
                                shownFiles.forEachIndexed { index, entry ->
                                    ExpressiveGroupedItem(
                                        index = index,
                                        count = shownFiles.size,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        onClick = {
                                            if (entry.isDirectory) {
                                                viewModel.loadFiles(server, entry.fullPath)
                                            } else {
                                                viewModel.openRemoteFile(server, entry.fullPath)
                                            }
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            ExpressiveIconTile(
                                                icon = if (entry.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                                                containerColor = if (entry.isDirectory) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                                },
                                                contentColor = if (entry.isDirectory) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                size = 38.dp,
                                                iconSize = 19.dp,
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "${entry.permissions} · ${Formatters.formatBytes(entry.sizeBytes, prefs.storageUnit)}",
                                                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (!entry.isDirectory) {
                                                    TransferPill(
                                                        label = "Download",
                                                        icon = Icons.Rounded.FileDownload,
                                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        onClick = {
                                                            pendingDownloadEntry = entry
                                                            saverLauncher.launch(
                                                                suggestedName = entry.name,
                                                                extension = entry.name.substringAfterLast('.', "").ifEmpty { null },
                                                            )
                                                        },
                                                    )
                                                    TransferPill(
                                                        label = "Edit",
                                                        icon = null,
                                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        onClick = { viewModel.openRemoteFile(server, entry.fullPath) },
                                                    )
                                                    val isSelected = entry.fullPath in selectedPaths
                                                    TransferPill(
                                                        enabled = !prefs.safeReadOnlyMode,
                                                        label = if (isSelected) "Selected" else "Copy",
                                                        icon = null,
                                                        containerColor = if (isSelected) {
                                                            MaterialTheme.colorScheme.tertiaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                                        },
                                                        contentColor = if (isSelected) {
                                                            MaterialTheme.colorScheme.onTertiaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        onClick = {
                                                            selectedPaths = if (isSelected) {
                                                                selectedPaths - entry.fullPath
                                                            } else {
                                                                selectedPaths + entry.fullPath
                                                            }
                                                        },
                                                    )
                                                }
                                                TransferPill(
                                                    enabled = !prefs.safeReadOnlyMode,
                                                    label = "Rename",
                                                    icon = null,
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    onClick = {
                                                        renameTargetPath = entry.fullPath
                                                        renameName = entry.name
                                                    },
                                                )
                                                TransferPill(
                                                    enabled = !prefs.safeReadOnlyMode,
                                                    label = "Delete",
                                                    icon = null,
                                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                                    onClick = { viewModel.requestDelete(server, listOf(entry.fullPath)) },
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
        }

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

        // Size gate: anything above 100 MB needs an explicit confirmation.
        netFiles.pendingTransferConfirmation?.let { pending ->
            val direction = pending.direction
            AlertDialog(
                onDismissRequest = { viewModel.dismissPendingTransfer(server.id) },
                shape = RoundedCornerShape(28.dp),
                title = {
                    Text(
                        text = if (direction == FileTransferDirection.DOWNLOAD) "Download Large File?" else "Upload Large File?",
                        style = MaterialTheme.typography.headlineSmall,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${Formatters.formatBytes(pending.totalBytes, prefs.storageUnit)} — ${pending.localName}",
                            style = MaterialTheme.typography.titleMedium.merge(LocalGlassrackDesign.current.monoNumericStyle),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (direction == FileTransferDirection.DOWNLOAD) {
                                "Streams ${pending.remotePath} from ${server.name} to the picked location on this device."
                            } else {
                                "Streams ${pending.localName} to ${pending.remotePath} on ${server.name}. " +
                                    "Overwriting keeps the previous content at a .bak backup."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Button(
                        shape = RoundedCornerShape(999.dp),
                        onClick = { viewModel.confirmPendingTransfer(server.id) },
                    ) {
                        Text(if (direction == FileTransferDirection.DOWNLOAD) "Download Anyway" else "Upload Anyway")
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
            val targets = uiState.servers.filter { it.id != server.id }
            val target = targets.firstOrNull { it.id == copyTargetId }
            val resolvedDir = normalizeRemotePath(copyTargetDir)
            val needsLargeConfirm = requiresCopyConfirmation(netFiles.files, selectedPaths)
            AlertDialog(
                onDismissRequest = { copyDialogOpen = false },
                shape = RoundedCornerShape(28.dp),
                title = { Text("Copy to another node", style = MaterialTheme.typography.headlineSmall) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${selectedPaths.size} file(s) from ${server.name}")
                        Box {
                            FilledTonalButton(onClick = { targetMenuExpanded = true }) {
                                Text(target?.name ?: "Choose destination node")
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
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (copyTargetError) {
                            Text(
                                text = "Enter an absolute path beginning with /",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        selectedPaths.forEach { path ->
                            Text(
                                text = "$path → ${remotePathForUpload(copyTargetDir, path.substringAfterLast('/'))}",
                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = copyOverwriteConfirmed,
                                onCheckedChange = { copyOverwriteConfirmed = it },
                            )
                            Text("Overwrite existing targets (previous content kept as .bak)")
                        }
                        if (needsLargeConfirm) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = copyLargeConfirmed,
                                    onCheckedChange = { copyLargeConfirmed = it },
                                )
                                Text("A selected file is over 100 MB — copy anyway")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = target != null && selectedPaths.isNotEmpty() && copyOverwriteConfirmed &&
                            (!needsLargeConfirm || copyLargeConfirmed),
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            if (resolvedDir == null) {
                                copyTargetError = true
                            } else if (target != null) {
                                viewModel.copyFilesToNode(server, selectedPaths.toList(), target, resolvedDir)
                                selectedPaths = emptySet()
                                copyOverwriteConfirmed = false
                                copyLargeConfirmed = false
                                copyDialogOpen = false
                            }
                        },
                    ) { Text("Copy") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        copyOverwriteConfirmed = false
                        copyLargeConfirmed = false
                        copyDialogOpen = false
                    }) { Text("Cancel") }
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
                        Text("${selectedPaths.size} item(s) from ${server.name}")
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
                        selectedPaths.forEach { path ->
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
                        enabled = selectedPaths.isNotEmpty(),
                        shape = RoundedCornerShape(999.dp),
                        onClick = {
                            if (resolvedDir == null) {
                                moveTargetError = true
                            } else {
                                viewModel.requestMove(server, selectedPaths.toList(), resolvedDir)
                                selectedPaths = emptySet()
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
            modifier = Modifier.fillMaxWidth(),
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

/** Small clickable pill used for the per-file Download/Edit affordances. */
@Composable
private fun TransferPill(
    label: String,
    icon: ImageVector?,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        enabled = enabled,
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}
