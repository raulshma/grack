package com.raulshma.grack.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** Runbook row labels share one documented fallback. */
class RunbookRowLabelTest {
    @Test
    fun blankStatusesAreExplicitlyUnknown() {
        assertEquals("in progress", runbookRowLabel(" IN_PROGRESS "))
        assertEquals("unknown status", runbookRowLabel(null))
        assertEquals("unknown status", runbookRowLabel("  "))
    }
}
