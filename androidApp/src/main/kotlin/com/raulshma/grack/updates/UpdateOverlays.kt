package com.raulshma.grack.updates

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.raulshma.kairn.core.UpdatePhase
import com.raulshma.kairn.ui.update.UpdateOverlay
import com.raulshma.kairn.ui.update.WhatsNewDialog
import com.raulshma.kairn.whatsnew.WhatsNewBundle

/**
 * Kairn's two public Compose entry points, hosted by the Android activity.
 *
 * Visibility mirrors Kairn's demo: the update overlay owns the screen whenever an action is
 * required, and what's-new only appears when no update decision is pending. The dialog
 * acknowledges content itself after its first composed frame, so no extra ack is done here.
 */
@Composable
fun AppUpdateOverlays(runtime: KairnAppRuntime) {
    val phase by runtime.updateState.collectAsState()
    val whatsNew by runtime.whatsNewState.collectAsState()
    val history by runtime.whatsNewHistory.collectAsState()

    var updateVisible by rememberSaveable { mutableStateOf(false) }
    var whatsNewVisible by rememberSaveable { mutableStateOf(false) }
    var presentedWhatsNew by remember { mutableStateOf<WhatsNewBundle?>(null) }

    LaunchedEffect(phase) {
        when (phase) {
            is UpdatePhase.Available,
            is UpdatePhase.PermissionRequired,
            is UpdatePhase.ReadyToInstall,
            is UpdatePhase.Failed,
            -> updateVisible = true
            is UpdatePhase.Idle,
            is UpdatePhase.UpToDate,
            is UpdatePhase.Disabled,
            -> updateVisible = false
            else -> Unit
        }
    }

    LaunchedEffect(whatsNew.pending, updateVisible) {
        val pending = whatsNew.pending
        if (pending != null && !updateVisible) {
            presentedWhatsNew = pending
            whatsNewVisible = true
        }
    }

    UpdateOverlay(
        phase = phase,
        visible = updateVisible,
        onDismiss = { updateVisible = false },
        onCheck = runtime::checkForUpdates,
        onDownload = runtime::download,
        onInstall = runtime::install,
        onRequestPermission = runtime::requestInstallPermission,
        onRetry = runtime::retry,
        onCancel = runtime::cancel,
        onSnooze = runtime::snooze,
        onSkip = runtime::skip,
    )

    WhatsNewDialog(
        bundle = presentedWhatsNew,
        visible = whatsNewVisible && presentedWhatsNew != null && !updateVisible,
        history = history,
        onMarkSeen = runtime::markWhatsNewSeen,
        onDismiss = { bundle ->
            runtime.dismissWhatsNew(bundle)
            presentedWhatsNew = null
            whatsNewVisible = false
        },
        onAction = runtime::runWhatsNewAction,
    )
}
