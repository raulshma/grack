package com.raulshma.grack.feature.settings

import com.raulshma.grack.core.model.AlertMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure editor/clamp rules shared by the settings screen, its ViewModel and backup restore. */
class SettingsPolicyTest {

    @Test
    fun scrollbackIsClampedToWhatTheTerminalEngineAccepts() {
        assertEquals(
            SettingsViewModel.MIN_SCROLLBACK_LINES,
            clampedScrollback(Int.MIN_VALUE),
        )
        assertEquals(
            SettingsViewModel.MAX_SCROLLBACK_LINES,
            clampedScrollback(Int.MAX_VALUE),
        )
        assertEquals(500, clampedScrollback(500))
        assertEquals(SettingsViewModel.MAX_SCROLLBACK_LINES, clampedScrollback(1001))
    }

    @Test
    fun createdEntitiesGetStableUniqueIds() {
        val existing = setOf("snip-10000", "rule-10000")
        assertEquals("snip-10001", nextEntityId("snip", existing))
        assertEquals("rule-10001", nextEntityId("rule", existing))
        assertEquals("snip-10002", nextEntityId("snip", existing + "snip-10001"))
    }

    @Test
    fun aConfirmationStillPendingIsNotAFinishedRun() {
        val preview = RunbookExecutionPreview(
            runbookId = "r",
            runbookName = "r",
            resolvedCommand = "true",
            variables = emptyList(),
            missingVariables = emptyList(),
            targetIds = listOf("srv-1"),
            targetNames = listOf("node"),
            createdAtEpochMs = 0L,
        )
        val state = RunbookExecutionState(
            preview = preview,
            rows = listOf(RunbookNodeRow("srv-1", "node", RunbookRowStatus.SUCCESS)),
            pendingConfirmation = true,
        )
        assertEquals(false, state.finished)
        assertEquals(false, state.copy(isAuthenticating = true, pendingConfirmation = false).finished)
        assertEquals(true, state.copy(pendingConfirmation = false).finished)
        assertEquals("No nodes available", runbookTargetLabel(emptyList(), emptyList()))
        assertEquals("No nodes selected", runbookProgressLabel(RunbookExecutionState()))
        assertEquals(
            "1/2 finished · 1 in progress",
            runbookProgressLabel(
                RunbookExecutionState(
                    rows = listOf(
                        RunbookNodeRow("a", "a", RunbookRowStatus.SUCCESS),
                        RunbookNodeRow("b", "b", RunbookRowStatus.RUNNING),
                    ),
                ),
            ),
        )
    }

    @Test
    fun anOfflineThresholdMustBeAWholePollCount() {
        assertNull(alertThresholdError(AlertMetric.SERVER_OFFLINE, "3"))
        assertNotNull(alertThresholdError(AlertMetric.SERVER_OFFLINE, "3.5"))
        assertNotNull(alertThresholdError(AlertMetric.SERVER_OFFLINE, "0.5"))
        assertNull(alertThresholdError(AlertMetric.CPU_PCT, "42.5"))
        assertEquals(
            "1–100 whole failed polls; the engine alerts after 3 failed polls",
            alertThresholdHint(AlertMetric.SERVER_OFFLINE),
        )
    }
}
