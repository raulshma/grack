package com.raulshma.grack.feature.terminal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.NavigationMenuButton
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.effectivePreset
import com.raulshma.grack.core.terminal.ExtraKeyCode
import com.raulshma.grack.core.terminal.ManagedTerminalTab
import com.raulshma.grack.core.terminal.TerminalConnectionState
import com.raulshma.grack.core.terminal.TerminalSurface
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(
    pendingOpenServerId: String? = null,
    pendingInitialCommand: String? = null,
    onConsumedPendingLaunch: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: TerminalViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val clipboard = LocalClipboardManager.current
    val design = LocalGlassrackDesign.current
    val scope = rememberCoroutineScope()

    // Session log export (Phase F) follows the audit screen's FileKit saver contract:
    // the payload is built first and refuses an empty transcript before any file is written.
    val logSaverLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        if (file != null) {
            scope.launch {
                try {
                    val transcript = viewModel.buildSessionLogExport()
                    if (transcript == null) {
                        viewModel.reportEmptySessionLogExport()
                    } else {
                        file.writeString(transcript)
                        viewModel.reportSessionLogExportSuccess(transcript.length)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    viewModel.reportSessionLogExportFailure()
                }
            }
        }
    }

    LaunchedEffect(pendingOpenServerId, pendingInitialCommand) {
        if (pendingOpenServerId != null) {
            // Route restoration only restores this UI route. It does not open a new live
            // session or reconnect an app-scoped tab; only an explicit pending intent does.
            viewModel.openSessionForServer(pendingOpenServerId, pendingInitialCommand)
            onConsumedPendingLaunch()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Expressive Editorial Header
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NavigationMenuButton(onClick = onOpenDrawer)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = "${state.tabs.size} sessions",
                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = { viewModel.setShowSnippets(true) },
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Snippets", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = { viewModel.setShowServerPicker(true) },
                    enabled = state.servers.isNotEmpty(),
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("New Tab", maxLines = 1)
                }
            }
        }

        // Session Tab Strip
        if (state.tabs.isNotEmpty()) {
            val stripActiveTab = state.tabs.firstOrNull { it.tabId == state.activeTabId }
            // Wrap the strip: the Capture/toggle controls used to be clipped at the phone
            // edge, so they looked unavailable until the strip was scrolled by accident.
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.tabs.forEach { tab ->
                    val selected = tab.tabId == state.activeTabId
                    val containerColor = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val contentColor = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        onClick = { viewModel.selectTab(tab.tabId) },
                        shape = RoundedCornerShape(999.dp),
                        color = containerColor,
                        contentColor = contentColor,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = tab.title,
                                style = MaterialTheme.typography.labelLarge.merge(design.monoNumericStyle),
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(
                                onClick = { viewModel.closeTab(tab.tabId) },
                                modifier = Modifier.size(20.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close tab ${tab.title}",
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }

                Surface(
                    onClick = viewModel::toggleBroadcast,
                    shape = RoundedCornerShape(999.dp),
                    color = if (state.broadcastEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (state.broadcastEnabled) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                    Text(
                        text = "Broadcast${if (state.tabs.isEmpty()) "" else " · ${state.tabs.size}"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    }
                }

                // Phase F session log capture: an opt-in recorder for the ACTIVE session
                // only. Start/stop writes nothing to preferences; the transcript lives in
                // the session manager until the tab closes.
                if (stripActiveTab != null) {
                    Surface(
                        onClick = { viewModel.setSessionLogCapture(!state.captureEnabled) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (state.captureEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (state.captureEnabled) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .testTag("terminal-capture-toggle")
                            .semantics {
                                contentDescription = if (state.captureEnabled) {
                                    "Stop capture"
                                } else {
                                    "Capture session log"
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (state.captureEnabled) "Stop capture" else "Capture log",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            logSaverLauncher.launch(
                                suggestedName = "grack-session-${stripActiveTab.title}",
                                defaultExtension = "log",
                            )
                        },
                        enabled = state.hasSessionLog,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .testTag("terminal-export-log")
                            .semantics { contentDescription = "Export session log" },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileDownload,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Export log",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(visible = state.errorMessage != null) {
            ExpressiveCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                tonalContainerColor = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::clearError) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        AnimatedVisibility(visible = state.captureNotice != null) {
            ExpressiveCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                tonalContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.captureNotice.orEmpty(),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::clearCaptureNotice) {
                        Text("Dismiss", color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
        }

        val activeTab = state.tabs.firstOrNull { it.tabId == state.activeTabId }
        // Phase 7 reconnect banner: automatic retries run first (RECONNECTING); once they
        // are exhausted (DISCONNECTED) the banner offers a manual retry.
        val activeConnection = activeTab?.state
        AnimatedVisibility(
            visible = activeTab != null && activeConnection != TerminalConnectionState.CONNECTED,
        ) {
            val reconnecting = activeConnection == TerminalConnectionState.RECONNECTING
            ExpressiveCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                tonalContainerColor = if (reconnecting) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (reconnecting) {
                            val attempt = activeTab?.reconnectAttempt ?: 0
                            "Connection lost — reconnecting (attempt $attempt of 3)…"
                        } else {
                            "Connection to ${activeTab?.title.orEmpty()} lost"
                        },
                        color = if (reconnecting) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    activeTab?.failureReason?.takeIf { it.isNotBlank() }?.let { reason ->
                        Text(
                            text = "Last failure: $reason",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (!reconnecting) {
                        FilledTonalButton(
                            onClick = viewModel::reconnectActive,
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Reconnect")
                        }
                    }
                }
            }
        }
        when {
            state.servers.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Terminal,
                        title = "No SSH Hosts Configured",
                        description = "Add an SSH node in the Nodes tab before opening an interactive terminal session.",
                        outerShape = ExpressiveBadgeShape.Cookie12Sided,
                    )
                }
            }

            activeTab == null -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ExpressiveEmptyState(
                            icon = Icons.Rounded.Terminal,
                            title = "No Active SSH Sessions",
                            description = "Pick a configured node below or tap New Tab to launch an interactive PTY shell.",
                            actionLabel = "New Tab",
                            onAction = { viewModel.setShowServerPicker(true) },
                            outerShape = ExpressiveBadgeShape.Cookie12Sided,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        ) {
                            state.servers.forEach { srv ->
                                FilledTonalButton(
                                    onClick = { viewModel.openSessionForServer(srv.id) },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Icon(Icons.Rounded.Dns, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(srv.name, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                // The full notice used to occupy ~5 lines on a phone, squeezing the live
                // terminal surface to zero height. Keep the essentials visible and put the
                // detail behind a small toggle.
                var showNoticeDetails by remember { mutableStateOf(false) }
                var reviewExpanded by remember { mutableStateOf(false) }
                ExpressiveCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    tonalContainerColor = if (state.broadcastEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (state.broadcastEnabled) {
                                "Broadcast ready: ${connectedBroadcastTargets(state.tabs).size} of ${state.tabs.size} tabs — " +
                                    connectedBroadcastTargets(state.tabs).joinToString { it.name }
                            } else {
                                "Broadcast input and keys will ask for confirmation."
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = "Command recording: ${if (state.preferences.recordTerminalCommands) "ON" else "OFF"} · " +
                                "This session's commands only",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { showNoticeDetails = !showNoticeDetails },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text(
                                text = if (showNoticeDetails) "Less" else "Details",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (showNoticeDetails) {
                            Text(
                                text = "History is memory-only. It covers commands submitted through GRack, " +
                                    "not everything typed in the terminal. The live terminal transcript is not " +
                                    "a persistent history and may be lost when a session closes.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                // Phase F pinch-to-zoom: the effective font size is the pinch override
                // while one is in flight, otherwise the persisted preference value.
                val terminalAppearance = state.preferences.terminalAppearance.let {
                    it.copy(
                        themePreset = it.effectivePreset(design.isAmoled),
                        fontSizeSp = state.terminalFontSizeSp,
                    )
                }
                var fontSizePillVisible by remember { mutableStateOf(false) }
                var fontSizePillGeneration by remember { mutableIntStateOf(0) }
                LaunchedEffect(fontSizePillGeneration) {
                    if (fontSizePillGeneration == 0) return@LaunchedEffect
                    fontSizePillVisible = true
                    delay(1_400)
                    fontSizePillVisible = false
                }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(terminalAppearance.themePreset.backgroundArgb),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        TerminalSurface(
                            controller = activeTab.controller,
                            appearance = terminalAppearance,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(24.dp))
                                .terminalPinchZoom { scale ->
                                    viewModel.onTerminalPinchZoom(scale)
                                    fontSizePillGeneration += 1
                                },
                            onResize = { cols, rows -> viewModel.resizeTerminal(cols, rows) },
                        )
                        if (fontSizePillVisible) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 10.dp)
                                    .testTag("terminal-font-size-pill"),
                            ) {
                                Text(
                                    text = "${state.terminalFontSizeSp.toInt()} sp",
                                    style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                // Explicit review surface for external intents, history taps, and snippets.
                // Nothing in this field is sent until the user presses Run.
                ExpressiveCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val reviewOpen = reviewExpanded || activeTab.reviewCommand.isNotBlank()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Review command · ${activeTab.title}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { reviewExpanded = !reviewOpen },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp),
                            ) {
                                Text(if (reviewOpen) "Hide" else "Open", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (reviewOpen) {
                            OutlinedTextField(
                                value = activeTab.reviewCommand,
                                onValueChange = viewModel::updateReviewCommand,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Command to review") },
                                placeholder = { Text("Type or choose a history command") },
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(14.dp),
                            )
                            Text(
                                text = "Not sent yet. Reconnect never replays it; closing this tab clears it.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = viewModel::submitReviewCommand,
                                    enabled = activeTab.reviewCommand.isNotBlank() &&
                                        activeTab.state == TerminalConnectionState.CONNECTED,
                                    shape = RoundedCornerShape(999.dp),
                                ) { Text("Run") }
                                TextButton(
                                    onClick = viewModel::clearReviewCommand,
                                    enabled = activeTab.reviewCommand.isNotEmpty(),
                                ) { Text("Clear") }
                            }
                        } else {
                            Text(
                                text = "Nothing staged. Tap Open to review a command before it reaches the shell.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Tactile Extra-Keys Dock
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Wrap the key dock: arrow-right and Ctrl+A used to sit off-screen,
                        // reachable only by scrolling a strip that looks like plain padding.
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ExtraKeyButton("ESC") { viewModel.sendExtraKey(ExtraKeyCode.ESC) }
                            ExtraKeyButton("TAB") { viewModel.sendExtraKey(ExtraKeyCode.TAB) }
                            ExtraKeyButton(
                                label = "CTRL",
                                isActive = state.ctrlLatched,
                                onClick = { viewModel.sendExtraKey(ExtraKeyCode.CTRL) },
                            )
                            ExtraKeyButton(
                                label = "ALT",
                                isActive = state.altLatched,
                                onClick = { viewModel.sendExtraKey(ExtraKeyCode.ALT) },
                            )
                            ExtraKeyButton("↑") { viewModel.sendExtraKey(ExtraKeyCode.UP) }
                            ExtraKeyButton("↓") { viewModel.sendExtraKey(ExtraKeyCode.DOWN) }
                            ExtraKeyButton("←") { viewModel.sendExtraKey(ExtraKeyCode.LEFT) }
                            ExtraKeyButton("→") { viewModel.sendExtraKey(ExtraKeyCode.RIGHT) }
                            // One continuous wrapping row packs all keys into as few lines as
                            // fit; two separate rows wasted the leftover space after the arrows.
                            ExtraKeyButton("|") { viewModel.sendExtraKey(ExtraKeyCode.PIPE) }
                            ExtraKeyButton("~") { viewModel.sendExtraKey(ExtraKeyCode.TILDE) }
                            ExtraKeyButton("/") { viewModel.sendExtraKey(ExtraKeyCode.SLASH) }
                            ExtraKeyButton("-") { viewModel.sendExtraKey(ExtraKeyCode.DASH) }
                            ExtraKeyButton(":") { viewModel.sendExtraKey(ExtraKeyCode.COLON) }
                            ExtraKeyButton("Ctrl+C") { viewModel.sendExtraKey(ExtraKeyCode.CTRL_C) }
                            ExtraKeyButton("Ctrl+D") { viewModel.sendExtraKey(ExtraKeyCode.CTRL_D) }
                            // Phase 7: paste goes through the emulator's pasteText
                            // (bracketed paste), not a blind byte write.
                            Surface(
                                onClick = {
                                    val text = clipboard.getText()?.text
                                    if (!text.isNullOrEmpty()) viewModel.pasteFromClipboard(text)
                                },
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentPaste, null, modifier = Modifier.size(14.dp))
                                    Text(
                                        text = "Paste",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Surface(
                                onClick = { viewModel.setShowHistory(true) },
                                enabled = state.commandHistory.isNotEmpty(),
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.History, null, modifier = Modifier.size(14.dp))
                                    Text(
                                        text = "History",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(82.dp))
    }

    if (state.showServerPicker) {
        ModalBottomSheet(onDismissRequest = { viewModel.setShowServerPicker(false) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpressiveSectionHeader(
                    title = "Open SSH Tab",
                    count = state.servers.size,
                )
                if (state.servers.isEmpty()) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Terminal,
                        title = "No SSH Hosts Configured",
                        description = "Add an SSH node in the Nodes tab before opening an interactive terminal session.",
                        outerShape = ExpressiveBadgeShape.Cookie12Sided,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        itemsIndexed(state.servers, key = { _, srv -> srv.id }) { index, srv ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = state.servers.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = {
                                    viewModel.setShowServerPicker(false)
                                    viewModel.openSessionForServer(srv.id)
                                },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.Dns,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = srv.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "${srv.username}@${srv.primaryHost}:${srv.port}",
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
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

    if (state.showHistoryDrawer) {
        ModalBottomSheet(onDismissRequest = { viewModel.setShowHistory(false) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val shownHistory = filterCommandHistory(state.commandHistory, state.historyQuery)
                ExpressiveSectionHeader(
                    title = "Command History",
                    count = if (state.historyQuery.isBlank()) state.commandHistory.size else shownHistory.size,
                )
                Text(
                    text = historyResultSummary(shownHistory.size, state.commandHistory.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.commandHistory.isNotEmpty()) {
                    ExpressiveSearchField(
                        query = state.historyQuery,
                        onQueryChange = viewModel::setHistoryQuery,
                        placeholder = "Search recorded commands...",
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Search command history" },
                    )
                }
                Text(
                    text = "Recording ${if (state.preferences.recordTerminalCommands) "ON" else "OFF"}. " +
                        "Taps load the review field without running. Session-memory only; " +
                        "commands typed directly in the emulator may not be included.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.commandHistory.isEmpty()) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.History,
                        title = "No Commands Recorded",
                        description = "Commands sent from GRack to this node appear here (governed by the command-recording preference).",
                        outerShape = ExpressiveBadgeShape.Cookie9Sided,
                    )
                } else if (shownHistory.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            text = "No commands match '${state.historyQuery.trim()}'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { viewModel.setHistoryQuery("") }) { Text("Clear search") }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        itemsIndexed(
                            shownHistory,
                            key = { index, _ -> "history-$index" },
                        ) { index, command ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = shownHistory.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = {
                                    viewModel.setShowHistory(false)
                                    viewModel.stageHistoryCommand(command)
                                },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.History,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        text = command,
                                        style = MaterialTheme.typography.labelLarge.merge(design.monoNumericStyle),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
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

    if (state.showSnippetsDrawer) {
        ModalBottomSheet(onDismissRequest = { viewModel.setShowSnippets(false) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExpressiveSectionHeader(
                    title = "Runbooks & Snippets",
                    count = state.snippets.size,
                )
                if (state.snippets.isEmpty()) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Bolt,
                        title = "No Snippets Saved",
                        description = "Create reusable command runbooks in Settings to execute them in any active shell.",
                        outerShape = ExpressiveBadgeShape.Cookie9Sided,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        itemsIndexed(state.snippets, key = { _, snip -> snip.id }) { index, snip ->
                            ExpressiveGroupedItem(
                                index = index,
                                count = state.snippets.size,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                onClick = { viewModel.triggerSnippet(snip) },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.Bolt,
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = snip.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = snip.commandTemplate,
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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

    state.pendingConfirmation?.let { pending ->
        val delivery = reconcileConfirmationTargets(pending, state.tabs)
        val title = when (pending.kind) {
            TerminalConfirmationKind.SNIPPET -> "Confirm snippet · ${pending.snippetName.orEmpty()}"
            TerminalConfirmationKind.BROADCAST_INPUT,
            TerminalConfirmationKind.BROADCAST_KEY,
            -> "Confirm broadcast to ${pending.targetTabIds.size} tabs"
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissPendingConfirmation,
            shape = RoundedCornerShape(28.dp),
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pending.command?.takeIf { it.isNotBlank() }?.let { command ->
                        Text(
                            text = command,
                            style = MaterialTheme.typography.bodyMedium.merge(design.monoNumericStyle),
                        )
                    }
                    pending.key?.let { key ->
                        Text(
                            text = "Key: $key",
                            style = MaterialTheme.typography.bodyMedium.merge(design.monoNumericStyle),
                        )
                    }
                    if (!delivery.complete) {
                        Text(
                            text = "${delivery.skippedTabIds.size} target(s) no longer connected and will be skipped",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        text = "Targets (${delivery.targetTabIds.size}): ${delivery.targetTabIds.map { id -> state.tabs.firstOrNull { it.tabId == id }?.title ?: id }.joinToString()}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (pending.kind != TerminalConfirmationKind.SNIPPET) {
                        Text(
                            text = "This sends the exact input to every listed tab.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::confirmPendingExecution,
                    shape = RoundedCornerShape(999.dp),
                ) { Text("Confirm & send") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPendingConfirmation) { Text("Cancel") }
            },
        )
    }

    state.pendingSnippetVariables?.let { (snippet, vars) ->
        val values = remember(snippet.id) { mutableStateMapOf<String, String>() }
        val snippetStatus = evaluateSnippetInputs(snippet.commandTemplate, values.toMap())
        AlertDialog(
            onDismissRequest = viewModel::dismissSnippetVars,
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = "Fill Parameters · ${snippet.name}",
                    style = MaterialTheme.typography.headlineSmall,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    vars.forEach { key ->
                        OutlinedTextField(
                            value = values[key].orEmpty(),
                            onValueChange = { values[key] = it },
                            label = { Text(key) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                    Text(
                        text = previewCommandForDisplay(snippetStatus),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.submitSnippetWithVars(values.toMap()) },
                    // The same policy gates the button and the submission: a typed
                    // "{{placeholder}}" is not a filled parameter.
                    enabled = snippetStatus.canRun,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Run")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissSnippetVars) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ExtraKeyButton(
    label: String,
    isActive: Boolean = false,
    onClick: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val containerColor = if (isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val contentColor = if (isActive) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        // Compact enough that all eight modifiers/symbols share a row on a phone. Roomy
        // padding made the dock four rows tall and pushed its last keys under the nav bar.
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
            fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
