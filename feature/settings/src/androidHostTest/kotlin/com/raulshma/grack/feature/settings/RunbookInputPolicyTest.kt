package com.raulshma.grack.feature.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Live variable readiness and honest cancellation settlement for a runbook sheet. */
class RunbookInputPolicyTest {

    private val preview = RunbookExecutionPreview(
        runbookId = "snip-1",
        runbookName = "Restart sshd",
        resolvedCommand = "systemctl restart {{service}}",
        variables = listOf("service", "delay"),
        missingVariables = listOf("service", "delay"),
        targetIds = listOf("srv-1"),
        targetNames = listOf("node1"),
        createdAtEpochMs = 1_000L,
    )

    @Test
    fun readinessFollowsTheValuesCurrentlyTyped() {
        assertEquals(listOf("service", "delay"), RunbookInputPolicy.missingFor(preview, emptyMap()))
        assertEquals(listOf("delay"), RunbookInputPolicy.missingFor(preview, mapOf("service" to "sshd")))
        assertEquals(
            listOf("delay"),
            RunbookInputPolicy.missingFor(preview, mapOf("service" to "sshd", "delay" to " ")),
        )
        assertTrue(RunbookInputPolicy.readyFor(preview, mapOf("service" to "sshd", "delay" to "0")))
        assertFalse(RunbookInputPolicy.readyFor(preview, emptyMap()))
        assertFalse(RunbookInputPolicy.readyFor(preview.copy(targetIds = emptyList()), mapOf("service" to "a", "delay" to "0")))
    }

    @Test
    fun aLiterallyTypedPlaceholderIsNotAFilledValue() {
        assertEquals(
            listOf("service"),
            RunbookInputPolicy.missingFor(
                preview,
                mapOf("service" to "{{service}}", "delay" to "0"),
            ),
        )
        assertFalse(
            RunbookInputPolicy.readyFor(
                preview,
                mapOf("service" to "{{service}}", "delay" to "0"),
            ),
        )
        assertTrue(
            RunbookInputPolicy.readyFor(preview, mapOf("service" to "sshd", "delay" to "0")),
        )
    }

    @Test
    fun cancellingAnInFlightBiometricPromptStopsTheSpinnerToo() {
        val state = RunbookExecutionState(
            preview = preview,
            isRunning = true,
            pendingConfirmation = true,
            isAuthenticating = true,
        )
        val cancelled = state.withCancelledNodes("Cancelled during biometrics")
        assertFalse(cancelled.isAuthenticating)
        assertFalse(cancelled.isRunning)
        assertFalse(cancelled.pendingConfirmation)
    }

    @Test
    fun cancellingSettlesRunningAndQueuedRowsAndClearsTheSpinner() {
        val state = RunbookExecutionState(
            preview = preview,
            isRunning = true,
            pendingConfirmation = true,
            rows = listOf(
                RunbookNodeRow("srv-1", "node1", RunbookRowStatus.RUNNING),
                RunbookNodeRow("srv-2", "node2", RunbookRowStatus.QUEUED),
                RunbookNodeRow("srv-3", "node3", RunbookRowStatus.SUCCESS),
            ),
        )
        val cancelled = state.withCancelledNodes("Cancelled before dispatch")
        assertFalse(cancelled.isRunning)
        assertFalse(cancelled.pendingConfirmation)
        assertEquals(RunbookRowStatus.CANCELLED, cancelled.rows[0].status)
        assertEquals("Cancelled before dispatch", cancelled.rows[1].error)
        assertEquals(RunbookRowStatus.SUCCESS, cancelled.rows[2].status)
        assertTrue(cancelled.finished)
    }
}
