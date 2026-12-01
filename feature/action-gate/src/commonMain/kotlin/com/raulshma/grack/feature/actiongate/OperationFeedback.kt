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

/** Screen-reader wording names the outcome before the detail; color alone never carries it. */
internal fun OperationFeedback.announcement(): String {
    val outcome = when (outcome) {
        OperationOutcome.SUCCESS -> "Success"
        OperationOutcome.BLOCKED -> "Blocked"
        OperationOutcome.CANCELLED -> "Cancelled"
        OperationOutcome.TIMED_OUT -> "Timed out"
        OperationOutcome.RETRYABLE_FAILURE -> "Connection failure"
        OperationOutcome.TERMINAL_FAILURE -> "Command failed"
    }
    return "$outcome: $message"
}

/**
 * Only a retryable failure with an explicit safe callback may show a retry affordance: a
 * BLOCKED/CANCELLED refusal or a terminal command error has nothing safe to replay.
 */
fun OperationFeedback.safeRetryLabel(): String? =
    if (outcome == OperationOutcome.RETRYABLE_FAILURE && onRetry != null) "Retry" else null

data class OperationFeedback(
    val outcome: OperationOutcome,
    val message: String,
    /** Only safe, idempotent work (usually a refresh) may offer an automatic retry. */
    val onRetry: (() -> Unit)? = null,
    val refreshFailed: Boolean = false,
)

/**
 * Sanitized, single-line detail for a failure message. Long SSH/apt output usually puts the
 * actionable error in its *last* lines, so overflow keeps both the head and the tail with an
 * explicit ellipsis instead of silently truncating to the head.
 */
const val MAX_OPERATION_DETAIL_CHARS = 400

fun operationDetail(raw: String, maxChars: Int = MAX_OPERATION_DETAIL_CHARS, headChars: Int = 200): String {
    val normalized = CommandSanitizer.sanitize(raw)
        .lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .joinToString(" ")
    if (normalized.length <= maxChars) return normalized
    // Reserve one character for the ellipsis so even a tiny budget is respected exactly.
    val head = headChars.coerceAtMost((maxChars - 1).coerceAtLeast(0))
    val tailChars = (maxChars - head - 1).coerceAtLeast(0)
    return normalized.take(head) + "…" + normalized.takeLast(tailChars)
}

fun SshExecResult.toOperationFeedback(
    successMessage: String,
    actionDescription: String,
    failureDetail: String? = null,
): OperationFeedback {
    if (exitCode == 0) return OperationFeedback(OperationOutcome.SUCCESS, successMessage)

    val output = operationDetail(stderr.ifBlank { stdout })
    val timedOut = exitCode == 124 ||
        (exitCode < 0 && listOf("timed out", "timeout", "time out").any { it in output.lowercase() })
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
    // A thrown exception is a failure even if the captured result carries exit code 0;
    // rendering it as SUCCESS would hide the transport error behind a green checkmark.
    is SshCommandException -> if (result.exitCode == 0) {
        OperationFeedback(
            OperationOutcome.RETRYABLE_FAILURE,
            "Connection failure: $actionDescription could not be completed because SSH transport " +
                "reported no exit status. Check the node connection before trying again.",
            onRetry,
        )
    } else {
        result.toOperationFeedback(
            successMessage = "Completed: $actionDescription.",
            actionDescription = actionDescription,
        ).copy(onRetry = onRetry)
    }
    is UnsupportedSshOperationException -> OperationFeedback(
        OperationOutcome.TERMINAL_FAILURE,
        // The capability gap is platform-wide (iOS has no live SSH), never node-specific.
        "Unavailable: $actionDescription is not supported on this device. ${operationDetail(message.orEmpty())}",
        null,
    )
    // Programming/input errors will not be fixed by a retry; transport failures will.
    is IllegalArgumentException, is IllegalStateException, is IndexOutOfBoundsException -> OperationFeedback(
        OperationOutcome.TERMINAL_FAILURE,
        "Could not complete $actionDescription: ${operationDetail(message.orEmpty())}" +
            ". Fix the reported problem and try again.",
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
        append(
            if (failure.outcome == OperationOutcome.CANCELLED) "\nRefresh cancelled: "
            else "\nRefresh failed: ",
        )
        append(failure.message)
        if (hasLastGoodData) append("\nShowing last-known data until a refresh succeeds.")
    },
    onRetry = mergedRetry(this, failure),
    refreshFailed = true,
)
