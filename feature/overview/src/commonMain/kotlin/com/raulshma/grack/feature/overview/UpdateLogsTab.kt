@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.raulshma.grack.feature.overview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UpdateLogEntry
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdateLogStatus
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.launch

@Composable
internal fun UpdateLogsTab(
    state: UpdatesUiState,
    onSelectKind: (UpdatesLogFilterKind) -> Unit,
    onSelectServer: (String?) -> Unit,
    onSelectLog: (String) -> Unit,
    onClearCompleted: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val logs = state.filteredLogs
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.runningLogCount > 0) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LoadingIndicator(modifier = Modifier.size(18.dp))
                    Text(
                        text = "${state.runningLogCount} live operation(s) streaming — tap any entry to follow output",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UpdatesLogFilterKind.entries.forEach { kind ->
                val selected = state.logFilterKind == kind
                Surface(
                    onClick = { onSelectKind(kind) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        text = kind.label,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterNodeChip("All nodes", state.logFilterServerId == null) { onSelectServer(null) }
            state.servers.forEach { srv ->
                FilterNodeChip(srv.name, state.logFilterServerId == srv.id) { onSelectServer(srv.id) }
            }
            if (state.updateLogs.any { !it.isRunning }) {
                TextButton(onClick = onClearCompleted) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Clear")
                }
            }
        }

        if (logs.isEmpty()) {
            ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = "No scan or update logs recorded yet. Run a scan, apply an update, or launch a batch to view live and complete output here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(logs, key = { it.id }) { entry ->
                    UpdateLogRowCard(
                        entry = entry,
                        onClick = { onSelectLog(entry.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FilterNodeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun UpdateLogRowCard(
    entry: UpdateLogEntry,
    onClick: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val (bg, fg) = when (entry.status) {
        UpdateLogStatus.RUNNING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        UpdateLogStatus.SUCCEEDED -> design.statusOkContainer to design.onStatusOkContainer
        UpdateLogStatus.PARTIAL -> design.statusWarnContainer to design.onStatusWarnContainer
        UpdateLogStatus.FAILED, UpdateLogStatus.TIMEOUT -> design.statusFaultContainer to design.onStatusFaultContainer
        UpdateLogStatus.CANCELLED, UpdateLogStatus.BLOCKED -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val tailPreview = remember(entry.logText) {
        entry.logText.lineSequence()
            .filter { it.isNotBlank() }
            .toList()
            .takeLast(3)
            .joinToString("\n")
    }
    ExpressiveCard(
        tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = onClick,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.isRunning) {
                    LoadingIndicator(modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        imageVector = when (entry.status) {
                            UpdateLogStatus.SUCCEEDED -> Icons.Rounded.CheckCircle
                            UpdateLogStatus.FAILED, UpdateLogStatus.TIMEOUT -> Icons.Rounded.ErrorOutline
                            else -> Icons.Rounded.Terminal
                        },
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${entry.kind.label()} · ${entry.triggerSource.name} · ${Formatters.formatTimestamp(entry.startedEpochMs)}",
                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = bg,
                    contentColor = fg,
                ) {
                    Text(
                        text = if (entry.isRunning) {
                            "LIVE · ${Formatters.formatDuration(entry.durationMs)}"
                        } else {
                            "${entry.status.name} · ${Formatters.formatDuration(entry.durationMs)}"
                        },
                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            if (entry.summary.isNotBlank()) {
                Text(
                    text = entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (tailPreview.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = tailPreview,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun UpdateLogViewerDialog(
    entry: UpdateLogEntry,
    onDismiss: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var followLive by remember(entry.id) { mutableStateOf(entry.isRunning) }
    var searchQuery by remember(entry.id) { mutableStateOf("") }
    var saveFeedback by remember(entry.id) { mutableStateOf<String?>(null) }

    val saverLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        if (file != null) {
            scope.launch {
                runCatching {
                    val content = buildString {
                        appendLine("# ${entry.title}")
                        appendLine("# Status: ${entry.status.name} | Source: ${entry.triggerSource.name} | Duration: ${entry.durationMs}ms | Exit: ${entry.exitCode ?: "—"}")
                        if (entry.summary.isNotBlank()) appendLine("# Summary: ${entry.summary}")
                        appendLine()
                        append(entry.logText)
                    }
                    file.writeString(content)
                }.onSuccess {
                    saveFeedback = "Saved log file"
                }.onFailure {
                    saveFeedback = "Could not save log file"
                }
            }
        }
    }

    val displayedText = remember(entry.logText, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            entry.logText.ifBlank { "(no output captured yet)" }
        } else {
            val matching = entry.logText.lineSequence()
                .filter { it.contains(q, ignoreCase = true) }
                .joinToString("\n")
            matching.ifBlank { "(no lines match '$q')" }
        }
    }

    LaunchedEffect(entry.logText.length, followLive) {
        if (followLive) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.isRunning) {
                    LoadingIndicator(modifier = Modifier.size(20.dp))
                }
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${entry.status.name} · ${entry.triggerSource.name} · ${Formatters.formatDuration(entry.durationMs)}" +
                        (entry.exitCode?.let { " · exit $it" } ?: ""),
                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.summary.isNotBlank()) {
                    Text(
                        text = entry.summary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Filter log lines...", style = MaterialTheme.typography.bodySmall) },
                        singleLine = true,
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Switch(checked = followLive, onCheckedChange = { followLive = it })
                        Text("Follow live", style = MaterialTheme.typography.labelMedium)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { clipboard.setText(AnnotatedString(entry.logText)) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy")
                        }
                        TextButton(
                            onClick = {
                                val safeName = entry.title.lowercase()
                                    .replace(Regex("[^a-z0-9]+"), "-")
                                    .trim('-')
                                    .ifBlank { "update-log" }
                                saverLauncher.launch(
                                    suggestedName = safeName,
                                    defaultExtension = "log",
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save")
                        }
                    }
                }
                saveFeedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 320.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = displayedText,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss, shape = RoundedCornerShape(999.dp)) {
                Text("Close")
            }
        },
    )
}

private fun UpdateLogKind.label(): String = when (this) {
    UpdateLogKind.SCAN -> "Scan"
    UpdateLogKind.OS_APPLY -> "OS Apply"
    UpdateLogKind.STACK_UPDATE -> "Stack Update"
    UpdateLogKind.CONTAINER_PULL -> "Container Pull"
    UpdateLogKind.IMAGE_PRUNE -> "Image Prune"
    UpdateLogKind.BATCH_RUN -> "Batch Run"
}
