package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.TemperatureUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Pure policy for the node detail History section (Phase D): range durations, even
 * downsampling to the chart-point cap, and the per-sample series construction with
 * carry-forward of the optional temperature reading. No Android or Room dependencies.
 */
class MetricHistoryPolicyTest {

    private fun sample(
        timestampEpochMs: Long,
        cpuPct: Float = 0f,
        tempC: Float? = null,
    ) = MetricSnapshot(
        serverId = "srv-1",
        timestampEpochMs = timestampEpochMs,
        cpuPct = cpuPct,
        memUsedBytes = 4L * 1024 * 1024 * 1024,
        memTotalBytes = 8L * 1024 * 1024 * 1024,
        tempC = tempC,
    )

    @Test
    fun nonFiniteTemperaturesAreTreatedAsChartGaps() {
        assertEquals(listOf(10f, 10f, 20f), listOf<Float?>(null, 10f, 20f).carriedForwardForChart())
        assertEquals(
            listOf(10f, 10f, 10f, 20f),
            listOf<Float?>(Float.NaN, 10f, Float.POSITIVE_INFINITY, 20f).carriedForwardForChart(),
        )
        assertNull(listOf<Float?>(Float.NaN, null).carriedForwardForChart())
    }

    @Test
    fun rangeDurationsMatchTheirLabels() {
        assertEquals(60L * 60 * 1000, MetricHistoryRange.LAST_HOUR.durationMs)
        assertEquals(6L * 60 * 60 * 1000, MetricHistoryRange.LAST_6_HOURS.durationMs)
        assertEquals(24L * 60 * 60 * 1000, MetricHistoryRange.LAST_24_HOURS.durationMs)
        assertEquals(7L * 24 * 60 * 60 * 1000, MetricHistoryRange.LAST_7_DAYS.durationMs)
        assertEquals(4, MetricHistoryRange.entries.size)
    }

    @Test
    fun downsampleKeepsListsAlreadyWithinTheCapUntouched() {
        val samples = (0 until 10).map { it.toFloat() }
        assertEquals(samples, downsampleEvenly(samples, MetricHistoryMaxChartPoints))
    }

    @Test
    fun downsampleCapsPointsAndKeepsBothEdges() {
        val samples = (0 until 1000).map { it.toFloat() }
        val charted = downsampleEvenly(samples, 100)

        assertEquals(100, charted.size)
        assertEquals(0f, charted.first())
        assertEquals(999f, charted.last())
        // Ascending order preserved, one point per chosen index (never a backwards chart).
        assertTrue(charted.zipWithNext().all { (a, b) -> b > a })
    }

    @Test
    fun downsampleToTwoPointsKeepsExactlyTheEdges() {
        val samples = (0 until 500).map { it.toFloat() }
        assertEquals(listOf(0f, 499f), downsampleEvenly(samples, 2))
    }

    @Test
    fun downsampleOfShortOrEmptyInputIsANoOp() {
        assertTrue(downsampleEvenly(emptyList<Float>(), 10).isEmpty())
        assertEquals(listOf(7f), downsampleEvenly(listOf(7f), 10))
    }

    @Test
    fun seriesIsOmittedForFewerThanTwoSamples() {
        assertNull(buildMetricHistorySeries(emptyList()))
        assertNull(buildMetricHistorySeries(listOf(sample(1L))))
    }

    @Test
    fun seriesCarriesTemperatureForwardToStayIndexAligned() {
        val samples = listOf(
            sample(1L, cpuPct = 1f, tempC = 45f),
            sample(2L, cpuPct = 2f), // poll answered without a temperature reading
            sample(3L, cpuPct = 3f, tempC = 52f),
        )

        val series = buildMetricHistorySeries(samples)!!

        assertEquals(listOf(1f, 2f, 3f), series.cpuPct)
        assertEquals(listOf(50f, 50f, 50f), series.memPct)
        assertEquals(listOf(45f, 45f, 52f), series.tempC)
    }

    @Test
    fun seriesOmitsTemperatureNoSampleEverReported() {
        val series = buildMetricHistorySeries(
            listOf(sample(1L, cpuPct = 1f), sample(2L, cpuPct = 2f)),
        )!!

        assertNull(series.tempC)
    }

    @Test
    fun temperatureRendersInThePreferredUnit() {
        assertEquals(100f, tempCelsiusToDisplay(100f, TemperatureUnit.CELSIUS))
        assertEquals(212f, tempCelsiusToDisplay(100f, TemperatureUnit.FAHRENHEIT))
    }
}
