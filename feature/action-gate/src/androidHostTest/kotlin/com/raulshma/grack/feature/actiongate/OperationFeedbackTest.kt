package com.raulshma.grack.feature.actiongate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The feedback contract shared by every gated action's ViewModel. */
class OperationFeedbackTest {

    private val primary = OperationFeedback(OperationOutcome.TERMINAL_FAILURE, "Stop failed")

    @Test
    fun refreshRetryWinsWhenItOffersOne() {
        var primaryCalls = 0
        var refreshCalls = 0
        val withPrimaryRetry = primary.copy(onRetry = { primaryCalls++; Unit })
        val refresh = OperationFeedback(
            OperationOutcome.RETRYABLE_FAILURE,
            "Refresh failed",
            onRetry = { refreshCalls++; Unit },
        )

        val merged = withPrimaryRetry.withRefreshFailure(refresh, hasLastGoodData = true)

        assertTrue(merged.refreshFailed)
        assertTrue(merged.message.contains("Stop failed"))
        assertTrue(merged.message.contains("Refresh failed"))
        assertTrue(merged.message.contains("Showing last-known data"))
        merged.onRetry?.invoke()
        assertEquals(1, refreshCalls)
        assertEquals(0, primaryCalls)
    }

    @Test
    fun primaryRetrySurvivesARefreshThatOffersNone() {
        var calls = 0
        val retry: () -> Unit = { calls++ }
        val merged = primary.copy(onRetry = retry).withRefreshFailure(
            OperationFeedback(OperationOutcome.TIMED_OUT, "Refresh timed out"),
            hasLastGoodData = false,
        )

        assertSame(retry, merged.onRetry)
        merged.onRetry?.invoke()
        assertEquals(1, calls)
        assertFalse(merged.message.contains("Showing last-known data"))
        // The refresh failure is still stated honestly even though no retry is offered.
        assertTrue(merged.message.contains("Refresh timed out"))
    }

    @Test
    fun noRetryOnEitherSideStaysNull() {
        val merged = primary.withRefreshFailure(
            OperationFeedback(OperationOutcome.RETRYABLE_FAILURE, "Refresh failed"),
            hasLastGoodData = false,
        )
        assertNull(merged.onRetry)
        assertTrue(merged.refreshFailed)
    }

    @Test
    fun detailBudgetHasOneNamedConstant() {
        assertEquals(400, MAX_OPERATION_DETAIL_CHARS)
        assertEquals(MAX_OPERATION_DETAIL_CHARS, operationDetail("a".repeat(1000)).length)
    }

    @Test
    fun announcementsNameTheOutcomeBeforeTheDetail() {
        assertEquals(
            "Blocked: Stop failed",
            OperationFeedback(OperationOutcome.BLOCKED, "Stop failed").announcement(),
        )
        assertEquals(
            "Timed out: Stop failed",
            OperationFeedback(OperationOutcome.TIMED_OUT, "Stop failed").announcement(),
        )
    }

    @Test
    fun detailNeverExceedsItsBudgetWhenTheHeadIsLargerThanTheMax() {
        val detail = operationDetail("abcdefghij", maxChars = 5, headChars = 10)
        assertEquals(5, detail.length)
        assertEquals("abcd…", detail)
    }

    @Test
    fun retryAffordanceOnlyAppearsForASafeCallback() {
        assertNull(primary.safeRetryLabel())
        assertNull(
            OperationFeedback(OperationOutcome.BLOCKED, "blocked", onRetry = {}).safeRetryLabel(),
        )
        assertNull(
            OperationFeedback(OperationOutcome.CANCELLED, "cancelled", onRetry = {}).safeRetryLabel(),
        )
        assertEquals(
            "Retry",
            OperationFeedback(OperationOutcome.RETRYABLE_FAILURE, "failed", onRetry = {}).safeRetryLabel(),
        )
    }

    @Test
    fun aCancelledRefreshSaysCancelledAndProgrammingErrorsAreTerminal() {
        val merged = primary.withRefreshFailure(
            OperationFeedback(OperationOutcome.CANCELLED, "Stopped refreshing"),
            hasLastGoodData = true,
        )
        assertTrue(merged.message.contains("Refresh cancelled: Stopped refreshing"))
        assertFalse(merged.message.contains("Refresh failed"))

        assertEquals(
            OperationOutcome.TERMINAL_FAILURE,
            IllegalArgumentException("bad node id").toOperationFeedback("restart web").outcome,
        )
        assertEquals(
            OperationOutcome.RETRYABLE_FAILURE,
            java.io.IOException("connection reset").toOperationFeedback("restart web").outcome,
        )
        assertEquals(
            OperationOutcome.TIMED_OUT,
            com.raulshma.grack.core.ssh.SshExecResult(-1, "", "Timeout after 15s", 15L)
                .toOperationFeedback("Completed", "restart web").outcome,
        )
    }

    @Test
    fun longOutputKeepsTheFinalErrorInsteadOfOnlyItsHead() {
        val head = "starting update".repeat(40)
        val tail = "E: unable to lock apt database"
        val detail = operationDetail("$head\n$tail")

        assertTrue(detail.length <= 400)
        assertTrue(detail.contains("…"))
        assertTrue(detail.contains(tail))
        assertTrue(detail.startsWith("starting update"))
        // Small budgets still keep a usable head and the exact tail.
        assertEquals("a b…y z", operationDetail("a\nb\nc\n\nx\ny\nz", maxChars = 7, headChars = 3))
    }

    @Test
    fun aThrownZeroExitResultIsNeverReportedAsSuccess() {
        val result = com.raulshma.grack.core.ssh.SshExecResult(
            exitCode = 0,
            stdout = "",
            stderr = "",
            durationMs = 0L,
        )
        val feedback = com.raulshma.grack.core.ssh.SshCommandException(result)
            .toOperationFeedback("Restart nginx")
        assertEquals(OperationOutcome.RETRYABLE_FAILURE, feedback.outcome)
        assertFalse(feedback.message.startsWith("Completed"))
    }

    @Test
    fun operationDetailSanitizesAndCollapsesOutput() {
        assertEquals("docker stop web", operationDetail("  docker stop web \n"))
        assertEquals("", operationDetail(" \n\t "))
        assertEquals("a b c", operationDetail("a\nb\n\nc"))
    }
}
