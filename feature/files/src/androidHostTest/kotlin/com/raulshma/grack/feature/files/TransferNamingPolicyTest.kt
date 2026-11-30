package com.raulshma.grack.feature.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** Receipt labels keep an honest fallback rather than presenting a blank as success. */
class TransferNamingPolicyTest {
    @Test
    fun blankOutcomesAreExplicitlyUnknown() {
        assertEquals("success", transferOutcomeLabel(" SUCCESS "))
        assertEquals("timed out", transferOutcomeLabel("TIMED_OUT"))
        assertEquals("unknown outcome", transferOutcomeLabel(null))
        assertEquals("unknown outcome", transferOutcomeLabel("  "))
    }
}
