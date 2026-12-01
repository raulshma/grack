package com.raulshma.grack.feature.processes

import org.junit.Assert.assertEquals
import org.junit.Test

/** Signal labels are stable, explicit and never blank. */
class ProcessSignalLabelTest {
    @Test
    fun signalNamesAreCanonical() {
        assertEquals("SIGTERM", processSignalLabel(" sigterm "))
        assertEquals("UNKNOWN SIGNAL", processSignalLabel(null))
        assertEquals("UNKNOWN SIGNAL", processSignalLabel("  "))
    }
}
