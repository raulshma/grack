package com.raulshma.grack.feature.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** Remote counts are pluralized and never fabricate a real value from a negative. */
class RemoteEntryCountLabelTest {
    @Test
    fun countsAreHonestAndPluralized() {
        assertEquals("0 entries", remoteEntryCountLabel(0))
        assertEquals("1 entry", remoteEntryCountLabel(1))
        assertEquals("12 entries", remoteEntryCountLabel(12))
        assertEquals("unknown entries", remoteEntryCountLabel(-1))
    }
}
