package com.raulshma.grack.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** Schedule rows have one honest empty-state wording. */
class ScheduleLabelTest {
    @Test
    fun blankSchedulesAreExplicitlyUnscheduled() {
        assertEquals("daily 03:00", scheduleLabel(" daily 03:00 "))
        assertEquals("Unscheduled", scheduleLabel(null))
        assertEquals("Unscheduled", scheduleLabel("  "))
    }
}
