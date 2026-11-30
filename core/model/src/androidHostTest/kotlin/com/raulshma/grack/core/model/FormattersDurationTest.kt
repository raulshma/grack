package com.raulshma.grack.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** Elapsed-time wording shared by audit entries, active jobs and operation receipts. */
class FormattersDurationTest {

    @Test
    fun subSecondDurationsKeepMilliseconds() {
        assertEquals("0ms", Formatters.formatDuration(0L))
        assertEquals("450ms", Formatters.formatDuration(450L))
        assertEquals("999ms", Formatters.formatDuration(999L))
    }

    @Test
    fun secondsDropATrailingDecimalZero() {
        assertEquals("1s", Formatters.formatDuration(1_000L))
        assertEquals("1.5s", Formatters.formatDuration(1_500L))
        assertEquals("12s", Formatters.formatDuration(12_000L))
        assertEquals("59.9s", Formatters.formatDuration(59_900L))
    }

    @Test
    fun aFullMinuteRollsIntoMinutesAndSeconds() {
        assertEquals("1m 0s", Formatters.formatDuration(60_000L))
        assertEquals("1m 1s", Formatters.formatDuration(61_000L))
        assertEquals("1m 30s", Formatters.formatDuration(90_000L))
        assertEquals("2m 5s", Formatters.formatDuration(125_000L))
        assertEquals("59m 59s", Formatters.formatDuration(3_599_000L))
    }

    @Test
    fun anHourRollsIntoHoursAndMinutes() {
        assertEquals("1h", Formatters.formatDuration(3_600_000L))
        assertEquals("1h 2m", Formatters.formatDuration(3_720_000L))
        assertEquals("5h 30m", Formatters.formatDuration(5 * 3_600_000L + 30 * 60_000L))
    }

    @Test
    fun negativeDurationsDoNotRenderAsNegativeTime() {
        assertEquals("0ms", Formatters.formatDuration(-250L))
    }
}
