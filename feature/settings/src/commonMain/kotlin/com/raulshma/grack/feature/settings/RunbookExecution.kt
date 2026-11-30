package com.raulshma.grack.feature.settings

/**
 * Readiness from the values currently typed in the sheet, not from the preview snapshot.
 * Requiring a "Refresh preview" after filling variables used to leave Execute disabled with
 * no explanation beyond a stale "Missing variables" list.
 */
object RunbookInputPolicy {
    private val PLACEHOLDER = Regex("\\{\\{[^}]+\\}\\}")

    fun missingFor(preview: RunbookExecutionPreview, values: Map<String, String>): List<String> =
        preview.variables.filter { name ->
            val value = values[name]
            value.isNullOrBlank() || PLACEHOLDER.containsMatchIn(value)
            // A literally typed "{{token}}" is not a substitution: sending it would execute
            // the placeholder text rather than the value the operator meant to supply.
        }

    fun readyFor(preview: RunbookExecutionPreview, values: Map<String, String>): Boolean =
        missingFor(preview, values).isEmpty() && preview.targetIds.isNotEmpty()
}

/** Re-preparing over a staged gate would leave confirm() holding the old snapshot. */
internal fun canReprepareRunbook(state: RunbookExecutionState): Boolean =
    !state.isRunning && !state.pendingConfirmation && !state.isAuthenticating

/** Sheet subtitle: terminal nodes over the whole captured target set, plus live work. */
internal fun runbookProgressLabel(state: RunbookExecutionState): String {
    val rows = state.rows
    if (rows.isEmpty()) return "No nodes selected"
    val terminal = rows.count {
        it.status == RunbookRowStatus.SUCCESS || it.status == RunbookRowStatus.FAILED ||
            it.status == RunbookRowStatus.CANCELLED || it.status == RunbookRowStatus.BLOCKED
    }
    val running = rows.count { it.status == RunbookRowStatus.RUNNING || it.status == RunbookRowStatus.QUEUED }
    return buildList {
        add("$terminal/${rows.size} finished")
        if (running > 0) add("$running in progress")
        if (!state.pendingConfirmation && !state.isAuthenticating && terminal == rows.size) add("complete")
    }.joinToString(" · ")
}

/** Cancelling a run must settle the whole sheet, not leave it spinning with stale rows. */
fun RunbookExecutionState.withCancelledNodes(reason: String): RunbookExecutionState = copy(
    isRunning = false,
    pendingConfirmation = false,
    // A biometric prompt can still be in flight when cancel lands; leaving this flag set
    // kept the spinner on after the sheet had already been cancelled.
    isAuthenticating = false,
    rows = rows.map { row ->
        if (row.status == RunbookRowStatus.QUEUED || row.status == RunbookRowStatus.RUNNING) {
            row.copy(status = RunbookRowStatus.CANCELLED, error = reason)
        } else row
    },
)

/** Session-local state of one runbook execution center. Nothing here is persisted. */
enum class RunbookRowStatus { QUEUED, RUNNING, SUCCESS, FAILED, CANCELLED, BLOCKED }

/**
 * Immutable preview: command and targets are snapshotted once, so an edit made while the
 * runbook runs can never change what a node receives.
 */
data class RunbookExecutionPreview(
    val runbookId: String,
    val runbookName: String,
    val resolvedCommand: String,
    val variables: List<String>,
    val missingVariables: List<String>,
    val targetIds: List<String>,
    val targetNames: List<String>,
    val createdAtEpochMs: Long,
) {
    val canExecute: Boolean get() = missingVariables.isEmpty() && targetIds.isNotEmpty()
}

data class RunbookNodeRow(
    val serverId: String,
    val serverName: String,
    val status: RunbookRowStatus,
    val output: String = "",
    val error: String? = null,
    val auditId: String? = null,
    val durationMs: Long = 0L,
)

data class RunbookExecutionState(
    val preview: RunbookExecutionPreview? = null,
    val rows: List<RunbookNodeRow> = emptyList(),
    val isRunning: Boolean = false,
    val pendingConfirmation: Boolean = false,
    val isAuthenticating: Boolean = false,
) {
    // A sheet waiting on a confirmation is not finished even if all captured rows are
    // already terminal: it still needs an operator decision to settle.
    val finished: Boolean get() = preview != null && !isRunning && !pendingConfirmation &&
        !isAuthenticating && rows.isNotEmpty() &&
        rows.all { it.status != RunbookRowStatus.QUEUED && it.status != RunbookRowStatus.RUNNING }
}
