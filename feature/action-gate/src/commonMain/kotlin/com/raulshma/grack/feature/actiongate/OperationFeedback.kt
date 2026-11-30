package com.raulshma.grack.feature.actiongate

import com.raulshma.grack.core.security.CommandSanitizer
import com.raulshma.grack.core.ssh.SshCommandException
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.UnsupportedSshOperationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

/** User-facing result classes. Color is supplementary; the wording carries the meaning. */
enum class OperationOutcome {
    SUCCESS,
    BLOCKED,
    CANCELLED,
    TIMED_OUT,
    RETRYABLE_FAILURE,
    TERMINAL_FAILURE,
}

fun OperationOutcome.isFailure(): Boolean = this != OperationOutcome.SUCCESS

data class OperationFeedback(
    val outcome: OperationOutcome,
    val message: String,
    /** Only safe, idempotent work (usually a refresh) may offer an automatic retry. */
    val onRetry: (() -> Unit)? = null,
    val refreshFailed: Boolean = false,
)

fun operationDetail(raw: String): String = CommandSanitizer.sanitize(raw)
    .lineSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .joinToString(" ")
    .take(400)

fun SshExecResult.toOperationFeedback(
    successMessage: String,
    actionDescription: String,
    failureDetail: String? = null,
): OperationFeedback {
    if (exitCode == 0) return OperationFeedback(OperationOutcome.SUCCESS, successMessage)

    val output = operationDetail(stderr.ifBlank { stdout })
    val timedOut = exitCode == 124 ||
        (exitCode < 0 && output.contains("timed out", ignoreCase = true))
    return when {
        timedOut -> OperationFeedback(
            OperationOutcome.TIMED_OUT,
            "Timed out: $actionDescription did not finish within the allowed time. " +
                "Check the node's current state before trying again.",
        )
        exitCode < 0 -> OperationFeedback(
            OperationOutcome.RETRYABLE_FAILURE,
            "Connection failure: $actionDescription could not be completed because SSH transport failed. " +
                "Check the node connection before trying again.",
        )
        else -> {
            val detail = operationDetail(failureDetail.orEmpty()).ifBlank { output }
                .ifBlank { "the command returned exit code $exitCode" }
            OperationFeedback(
                OperationOutcome.TERMINAL_FAILURE,
                "Command failed: $actionDescription. $detail.",
            )
        }
    }
}

fun Throwable.toOperationFeedback(
    actionDescription: String,
    onRetry: (() -> Unit)? = null,
): OperationFeedback = when (this) {
    is TimeoutCancellationException -> OperationFeedback(
        OperationOutcome.TIMED_OUT,
        "Timed out: $actionDescription did not finish within the allowed time. " +
            "Check the node's current state before trying again.",
        onRetry,
    )
    is CancellationException -> OperationFeedback(
        OperationOutcome.CANCELLED,
        "Cancelled: $actionDescription was stopped. Check the node's current state before trying again.",
    )
    is SshCommandException -> result.toOperationFeedback(
        successMessage = "Completed: $actionDescription.",
        actionDescription = actionDescription,
    ).copy(onRetry = onRetry)
    is UnsupportedSshOperationException -> OperationFeedback(
        OperationOutcome.TERMINAL_FAILURE,
        // The capability gap is platform-wide (iOS has no live SSH), never node-specific.
        "Unavailable: $actionDescription is not supported on this device. ${operationDetail(message.orEmpty())}",
        null,
    )
    else -> OperationFeedback(
        OperationOutcome.RETRYABLE_FAILURE,
        "Connection failure: $actionDescription could not be completed because SSH transport failed. " +
            "Check the node connection and try again.",
        onRetry,
    )
}

fun cancelledOperationFeedback(actionDescription: String) = OperationFeedback(
    OperationOutcome.CANCELLED,
    "Cancelled: $actionDescription was stopped. Check the node's current state before trying again.",
)

/**
 * A follow-up refresh may only replace the primary retry when it offers one itself; otherwise
 * dropping the primary's retry would leave the user unable to retry the action that failed.
 */
internal fun mergedRetry(primary: OperationFeedback, refresh: OperationFeedback): (() -> Unit)? =
    refresh.onRetry ?: primary.onRetry

fun OperationFeedback.withRefreshFailure(
    failure: OperationFeedback,
    hasLastGoodData: Boolean,
): OperationFeedback = copy(
    message = buildString {
        append(message)
        append("\nRefresh failed: ")
        append(failure.message)
        if (hasLastGoodData) append("\nShowing last-known data until a refresh succeeds.")
    },
    onRetry = mergedRetry(this, failure),
    refreshFailed = true,
)
