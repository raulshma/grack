package com.raulshma.grack.feature.overview

import org.junit.Assert.assertEquals
import org.junit.Test

/** Job labels share one honest fallback. */
class JobPhaseLabelTest {
    @Test
    fun blankPhasesAreExplicitlyUnknown() {
        assertEquals("running", jobPhaseLabel(" RUNNING "))
        assertEquals("timed out", jobPhaseLabel("TIMED_OUT"))
        assertEquals("unknown phase", jobPhaseLabel(null))
        assertEquals("unknown phase", jobPhaseLabel(" "))
    }
}
