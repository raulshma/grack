package com.raulshma.grack.worker

import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState

/** What one node's one-shot poll did, derived without inventing a second SSH execution path. */
data class NodeRefreshResult(
    val serverId: String,
    val succeeded: Boolean,
    val terminal: Boolean = false,
    val detail: String? = null,
)

enum class RefreshFailureKind {
    RETRYABLE_TRANSPORT,
    TERMINAL,
}

enum class TelemetryRefreshOutcome {
    COMPLETE,
    PARTIAL_FAILURE,
    RETRYABLE_ALL_NODE_FAILURE,
    TERMINAL_ALL_NODE_FAILURE,
    NO_NODES,
}

data class TelemetryRefreshClassification(
    val outcome: TelemetryRefreshOutcome,
    val shouldRetry: Boolean,
    val succeeded: Int,
    val failed: Int,
    val terminal: Int,
) {
    val summary: String
        get() = when (outcome) {
            TelemetryRefreshOutcome.COMPLETE -> "$succeeded node(s) refreshed"
            TelemetryRefreshOutcome.PARTIAL_FAILURE -> "$succeeded refreshed, $failed failed; cached widgets were updated"
            TelemetryRefreshOutcome.RETRYABLE_ALL_NODE_FAILURE -> "All $failed node(s) failed; transport retry scheduled"
            TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE -> "All $failed node(s) failed; polling requires recovery"
            TelemetryRefreshOutcome.NO_NODES -> "No nodes configured"
        }
}

object TelemetryRefreshClassifier {
    /**
     * [HomelabController.pollServerOnce] owns transport/audit/alert behavior and exposes its
     * resulting runtime state. A new sample at/after the attempt is success; an explicit host-key
     * challenge or authentication/configuration failure is terminal, while connection/timeout
     * failures remain retryable. Cancellation is never converted into a poll result.
     */
    fun nodeResult(
        serverId: String,
        after: ServerRuntimeState?,
        startedEpochMs: Long,
    ): NodeRefreshResult {
        val state = after ?: return NodeRefreshResult(serverId, false, detail = "Node disappeared during refresh")
        if (state.pendingHostKeyChallenge != null) {
            return NodeRefreshResult(serverId, false, terminal = true, detail = state.lastError)
        }
        val freshSample = state.latestMetric?.timestampEpochMs?.let { it >= startedEpochMs } == true
        if (freshSample && state.health != ServerHealth.OFFLINE && state.lastError == null) {
            return NodeRefreshResult(serverId, true)
        }
        val error = state.lastError.orEmpty().lowercase()
        val terminal = TERMINAL_MARKERS.any(error::contains)
        return NodeRefreshResult(serverId, false, terminal = terminal, detail = state.lastError)
    }

    fun classify(
        results: List<NodeRefreshResult>,
        attempt: Int,
        maxAttempts: Int,
    ): TelemetryRefreshClassification {
        if (results.isEmpty()) {
            return TelemetryRefreshClassification(TelemetryRefreshOutcome.NO_NODES, false, 0, 0, 0)
        }
        val succeeded = results.count { it.succeeded }
        val failed = results.size - succeeded
        val terminal = results.count { !it.succeeded && it.terminal }
        if (failed == 0) {
            return TelemetryRefreshClassification(TelemetryRefreshOutcome.COMPLETE, false, succeeded, 0, 0)
        }
        if (succeeded > 0) {
            // A healthy node must not be polled again merely because another node is down.
            return TelemetryRefreshClassification(TelemetryRefreshOutcome.PARTIAL_FAILURE, false, succeeded, failed, terminal)
        }
        val retry = terminal == 0 && attempt < maxAttempts
        return TelemetryRefreshClassification(
            outcome = if (retry) {
                TelemetryRefreshOutcome.RETRYABLE_ALL_NODE_FAILURE
            } else {
                TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE
            },
            shouldRetry = retry,
            succeeded = 0,
            failed = failed,
            terminal = terminal,
        )
    }

    private val TERMINAL_MARKERS = listOf(
        "host key",
        "authentication",
        "auth fail",
        "permission denied",
        "unknown host",
        "configuration",
    )
}
