package com.raulshma.grack.feature.actiongate

import org.junit.Assert.assertEquals
import org.junit.Test

/** Outcomes are named consistently for logs and screen readers. */
class FeedbackSeverityLabelTest {
    @Test
    fun everyOutcomeHasOneSeverityWord() {
        assertEquals("Success", feedbackSeverityLabel(OperationOutcome.SUCCESS))
        assertEquals("Blocked", feedbackSeverityLabel(OperationOutcome.BLOCKED))
        assertEquals("Cancelled", feedbackSeverityLabel(OperationOutcome.CANCELLED))
        assertEquals("Timeout", feedbackSeverityLabel(OperationOutcome.TIMED_OUT))
        assertEquals("Failure", feedbackSeverityLabel(OperationOutcome.RETRYABLE_FAILURE))
        assertEquals("Failure", feedbackSeverityLabel(OperationOutcome.TERMINAL_FAILURE))
    }
}
