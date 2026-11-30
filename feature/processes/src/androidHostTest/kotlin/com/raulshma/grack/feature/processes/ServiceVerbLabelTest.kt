package com.raulshma.grack.feature.processes

import org.junit.Assert.assertEquals
import org.junit.Test

/** Confirmation wording has a stable verb form. */
class ServiceVerbLabelTest {
    @Test
    fun verbsAreNormalizedAndBlankOnesAreUnknown() {
        assertEquals("restart", serviceVerbLabel(" RESTART "))
        assertEquals("unknown action", serviceVerbLabel(null))
        assertEquals("unknown action", serviceVerbLabel("  "))
    }
}
