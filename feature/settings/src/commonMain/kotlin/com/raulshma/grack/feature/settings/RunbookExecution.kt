package com.raulshma.grack.feature.settings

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
    val finished: Boolean get() = preview != null && !isRunning && rows.isNotEmpty() &&
        rows.all { it.status != RunbookRowStatus.QUEUED && it.status != RunbookRowStatus.RUNNING }
}
