package com.raulshma.grack.feature.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/** Partial broadcast delivery is stated honestly instead of being reported as full success. */
class TerminalDeliverySummaryTest {

    @Test
    fun skippedTargetsAreAlwaysVisible() {
        assertEquals("Nothing to send", deliverySummary(0, 0))
        assertEquals("1 target received input", deliverySummary(1, 0))
        assertEquals("3 targets received input", deliverySummary(3, 0))
        assertEquals("1 target was skipped", deliverySummary(0, 1))
        assertEquals("2 targets were skipped", deliverySummary(0, 2))
        assertEquals("2 delivered · 1 skipped", deliverySummary(2, 1))
    }
}
