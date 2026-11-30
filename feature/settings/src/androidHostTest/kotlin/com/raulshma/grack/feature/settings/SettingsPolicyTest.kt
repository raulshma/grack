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
