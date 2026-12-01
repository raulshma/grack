package com.raulshma.grack.feature.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

/** History edge labels never fabricate totals from invalid counts. */
class HistoryEdgeLabelTest {
    @Test
    fun filteredSlicesAreNamedAndInvalidCountsAreUnknown() {
        assertEquals("0 commands", historyEdgeLabel(0, 0))
        assertEquals("1 command", historyEdgeLabel(1, 1))
        assertEquals("2 of 5 commands", historyEdgeLabel(2, 5))
        assertEquals("Unknown history", historyEdgeLabel(-1, 5))
    }
}
