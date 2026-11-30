package com.raulshma.grack.feature.terminal

import com.raulshma.grack.core.terminal.ExtraKeyCode
import com.raulshma.grack.core.terminal.ManagedTerminalTab
import com.raulshma.grack.core.terminal.TerminalConnectionState

/** A key confirmation without its captured key cannot deliver anything; report it instead. */
internal fun broadcastKeyError(kind: TerminalConfirmationKind, hasKey: Boolean): String? =
    if (kind == TerminalConfirmationKind.BROADCAST_KEY && !hasKey) {
        "Cannot send the confirmed key: its key code was missing"
    } else {
        null
    }

/** CTRL/ALT are latched locally around the next keystroke, never broadcast as input. */
fun isLocalModifierKey(code: ExtraKeyCode): Boolean =
    code == ExtraKeyCode.CTRL || code == ExtraKeyCode.ALT

/** A captured tab that is still connected and so can receive the confirmed input. */
data class BroadcastTarget(val id: String, val name: String)

fun connectedBroadcastTargets(tabs: List<ManagedTerminalTab>): List<BroadcastTarget> =
    tabs.filter { it.state == TerminalConnectionState.CONNECTED }
        // One tab is one target; a duplicate snapshot must not inflate the confirmation count.
        .distinctBy { it.tabId }
        .map { BroadcastTarget(it.tabId, it.title.ifBlank { it.tabId }) }
        // Stable order keeps the confirmation list from reshuffling on unrelated recomposition.
        .sortedWith(
            compareBy<BroadcastTarget, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        )

/**
 * A confirmation is captured before the dialog opens. Tabs can disconnect or close while it
 * is up, so delivery is rechecked: skipped targets are reported and never silently counted.
 */
data class ConfirmationDelivery(
    val targetTabIds: List<String>,
    val skippedTabIds: List<String>,
    val complete: Boolean,
)

fun reconcileConfirmationTargets(
    pending: TerminalConfirmation,
    tabs: List<ManagedTerminalTab>,
): ConfirmationDelivery {
    val byId = tabs.associateBy { it.tabId }
    // A duplicate in the captured list is one target, not two; otherwise delivery reports
    // inflate the count and a skipped tab is listed twice.
    val requested = pending.targetTabIds.distinct()
    val deliverable = requested.filter { id -> byId[id]?.state == TerminalConnectionState.CONNECTED }
    val skipped = requested.filterNot { it in deliverable }
    return ConfirmationDelivery(deliverable, skipped, complete = skipped.isEmpty())
}
