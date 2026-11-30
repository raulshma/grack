package com.raulshma.grack.feature.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tab state labels never present a blank as a live connection. */
class TerminalStateLabelTest {
    @Test
    fun blankStatesAreExplicitlyUnknown() {
        assertEquals("reconnecting", terminalStateLabel(" RECONNECTING "))
        assertEquals("unknown state", terminalStateLabel(null))
        assertEquals("unknown state", terminalStateLabel("  "))
    }
}
