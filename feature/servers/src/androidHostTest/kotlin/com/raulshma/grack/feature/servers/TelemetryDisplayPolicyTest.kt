package com.raulshma.grack.feature.servers

import kotlin.test.Test
import kotlin.test.assertEquals

/** Missing telemetry never reads as a real idle node. */
class TelemetryDisplayPolicyTest {

    @Test
    fun absentAndNonFinitePercentagesReadAsDash() {
        assertEquals("—", TelemetryDisplayPolicy.percentOrDash(null))
        assertEquals("—", TelemetryDisplayPolicy.percentOrDash(Float.NaN))
        assertEquals("—", TelemetryDisplayPolicy.percentOrDash(Float.POSITIVE_INFINITY))
        assertEquals("13%", TelemetryDisplayPolicy.percentOrDash(12.6f))
        assertEquals("100%", TelemetryDisplayPolicy.percentOrDash(150f))
        assertEquals("0%", TelemetryDisplayPolicy.percentOrDash(-5f))
    }

    @Test
    fun latencyUsesTheSameHonestGuard() {
        assertEquals("—", TelemetryDisplayPolicy.latencyOrDash(null))
        assertEquals("—", TelemetryDisplayPolicy.latencyOrDash(-1))
        assertEquals("0 ms", TelemetryDisplayPolicy.latencyOrDash(0))
        assertEquals("42 ms", TelemetryDisplayPolicy.latencyOrDash(42))
    }

    @Test
    fun loadUsesTheSameHonestGuard() {
        assertEquals("—", TelemetryDisplayPolicy.loadOrDash(null))
        assertEquals("—", TelemetryDisplayPolicy.loadOrDash(Float.NaN))
        assertEquals("1.25", TelemetryDisplayPolicy.loadOrDash(1.25f))
        assertEquals("0.1", TelemetryDisplayPolicy.loadOrDash(0.1f))
    }

    @Test
    fun barFractionsAreClampedAndUnknownIsEmpty() {
        assertEquals(0f, TelemetryDisplayPolicy.fractionForBar(null))
        assertEquals(0f, TelemetryDisplayPolicy.fractionForBar(Float.NaN))
        assertEquals(0f, TelemetryDisplayPolicy.fractionForBar(-10f))
        assertEquals(1f, TelemetryDisplayPolicy.fractionForBar(250f))
        assertEquals(0.5f, TelemetryDisplayPolicy.fractionForBar(50f))
    }
}
