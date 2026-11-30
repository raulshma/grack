package com.raulshma.grack.feature.actiongate

/** One word for the ledger-facing severity of an operation outcome; color is supplemental. */
internal fun feedbackSeverityLabel(outcome: OperationOutcome): String = when (outcome) {
    OperationOutcome.SUCCESS -> "Success"
    OperationOutcome.BLOCKED -> "Blocked"
    OperationOutcome.CANCELLED -> "Cancelled"
    OperationOutcome.TIMED_OUT -> "Timeout"
    OperationOutcome.RETRYABLE_FAILURE, OperationOutcome.TERMINAL_FAILURE -> "Failure"
}
