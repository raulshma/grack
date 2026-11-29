package com.raulshma.grack

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.worker.AndroidScheduleHealth
import com.raulshma.grack.worker.BackgroundRefreshHealth

/** Android-only recovery surfaces; shared navigation/features remain untouched. */
@Composable
fun AndroidSurfaceOverlay(
    scheduleHealth: AndroidScheduleHealth,
    refreshHealth: BackgroundRefreshHealth,
    refreshStale: Boolean,
    notificationsDenied: Boolean,
    wakeChooserVisible: Boolean,
    wakeServers: List<Server>,
    terminalChooserVisible: Boolean,
    terminalServers: List<Server>,
    recoveryVisible: Boolean,
    hostMessage: String?,
    onMessageConsumed: () -> Unit,
    onDismissNotificationRecovery: () -> Unit,
    onDismissScheduleRecovery: () -> Unit,
    onDismissRefreshRecovery: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    onWake: (Server) -> Unit,
    onTerminal: (Server) -> Unit,
    onDismissChooser: () -> Unit,
    onResumeRecovery: () -> Unit,
    onDismissRecoveryDialog: () -> Unit,
    onRetryRefresh: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    var dismissedNotification by remember { mutableStateOf(false) }
    var dismissedSchedule by remember { mutableStateOf<String?>(null) }
    var dismissedRefresh by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(hostMessage) {
        if (hostMessage != null) {
            snackbarHostState.showSnackbar(hostMessage)
            onMessageConsumed()
        }
    }

    Box {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (notificationsDenied && !dismissedNotification) {
                RecoveryBanner(
                    title = "Notifications are blocked",
                    text = "Alerts, worker exhaustion, and widget outcomes may be silent. Enable notifications for contextual recovery.",
                    action = "Settings",
                    onAction = onOpenNotificationSettings,
                    onDismiss = { dismissedNotification = true; onDismissNotificationRecovery() },
                )
            }
            if (scheduleHealth.needsAttention && dismissedSchedule != scheduleHealth.summary) {
                RecoveryBanner(
                    title = "Scheduled work needs attention",
                    text = scheduleHealth.summary,
                    action = if (scheduleHealth.canResume) "Resume" else "Review",
                    onAction = if (scheduleHealth.canResume) onResumeRecovery else onOpenSettings,
                    onDismiss = { dismissedSchedule = scheduleHealth.summary; onDismissScheduleRecovery() },
                )
            }
            if ((refreshHealth.needsAttention || refreshStale) && dismissedRefresh != refreshHealth.summary) {
                RecoveryBanner(
                    title = if (refreshStale && !refreshHealth.needsAttention) "Background cache is stale" else "Background refresh needs attention",
                    text = refreshHealth.summary,
                    action = "Retry",
                    onAction = onRetryRefresh,
                    onDismiss = { dismissedRefresh = refreshHealth.summary; onDismissRefreshRecovery() },
                )
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
    }

    if (wakeChooserVisible) {
        NodeChooserDialog(
            title = "Choose node to wake",
            text = "Only nodes with a configured MAC address can receive a magic packet.",
            servers = wakeServers,
            emptyText = "No node has a MAC address. Add one in the node editor, then try again.",
            onSelect = onWake,
            onDismiss = onDismissChooser,
        )
    }
    if (terminalChooserVisible) {
        NodeChooserDialog(
            title = "Choose SSH node",
            text = "Select an explicit target. No live session is restored after process death.",
            servers = terminalServers,
            emptyText = "The affected node is unavailable or no longer configured.",
            onSelect = onTerminal,
            onDismiss = onDismissChooser,
        )
    }
    if (recoveryVisible) {
        AlertDialog(
            onDismissRequest = onDismissRecoveryDialog,
            title = { Text("Resume scheduled work?") },
            text = {
                Text(
                    if (scheduleHealth.needsAttention) {
                        "${scheduleHealth.summary}. Resume clears stopped failure streaks and re-arms exhausted desired work. Confirmation-required runbooks remain blocked."
                    } else {
                        "No resumable schedules need recovery."
                    },
                )
            },
            confirmButton = {
                Button(onClick = onResumeRecovery, enabled = scheduleHealth.canResume) { Text("Resume") }
            },
            dismissButton = { TextButton(onClick = onDismissRecoveryDialog) { Text("Cancel") } },
        )
    }
}

@Composable
private fun RecoveryBanner(
    title: String,
    text: String,
    action: String,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(text, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun NodeChooserDialog(
    title: String,
    text: String,
    servers: List<Server>,
    emptyText: String,
    onSelect: (Server) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (servers.isEmpty()) Text(emptyText, style = MaterialTheme.typography.bodyMedium)
                servers.forEach { server ->
                    TextButton(
                        onClick = { onSelect(server) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(server.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${server.primaryHost}:${server.port}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
