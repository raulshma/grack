package com.raulshma.grack.feature.servers

import androidx.compose.runtime.Immutable
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.TemperatureUnit
import kotlin.math.roundToInt

/**
 * Lookback windows for the node detail History chart. Mirrors the Audit ledger's pill
 * vocabulary in style but is deliberately local to this feature, so the two screens can
 * evolve their ranges independently.
 */
enum class MetricHistoryRange(
    val label: String,
    /** How far back from "now" the window reaches. */
    val durationMs: Long,
) {
    LAST_HOUR("Last hour", 60L * 60 * 1000),
    LAST_6_HOURS("6 hours", 6L * 60 * 60 * 1000),
    LAST_24_HOURS("24 hours", 24L * 60 * 60 * 1000),
    LAST_7_DAYS("7 days", 7L * 24 * 60 * 60 * 1000),
}

/** Chart-point ceiling per series for the History chart; keeps rendering bounded. */
const val MetricHistoryMaxChartPoints = 500

/**
 * Evenly strides [samples] down to at most [maxPoints] entries, preserving the first and the
 * last sample so the window's edges never drift, and keeping ascending order. A list already
 * within the cap (or a degenerate [maxPoints]) is returned unchanged.
 */
fun <T> downsampleEvenly(samples: List<T>, maxPoints: Int): List<T> {
    if (samples.size <= maxPoints || maxPoints < 2) return samples
    val step = samples.lastIndex.toDouble() / (maxPoints - 1)
    val indices = ArrayList<Int>(maxPoints)
    for (i in 0 until maxPoints) {
        val index = (i * step).roundToInt()
        // Adjacent points can round onto the same sample near the edges; keep one per index.
        if (indices.isEmpty() || indices.last() != index) indices.add(index)
    }
    return indices.map(samples::get)
}

/** The series the History chart draws for a set of samples. */
@Immutable
data class MetricHistorySeries(
    val cpuPct: List<Float>,
    val memPct: List<Float>,
    /** Sample temperature in °C; null when no sample reports a temperature. */
    val tempC: List<Float>?,
)

/** History slice the node detail Overview tab renders for the selected range. */
@Immutable
data class MetricHistoryState(
    val samples: List<MetricSnapshot> = emptyList(),
    val series: MetricHistorySeries? = null,
)

/**
 * Builds the charted series from ascending samples. Returns null for fewer than two samples —
 * a single point is not a chart, and the UI shows the build-up empty state instead. The
 * optional temperature reading is carried forward from the last sample that reported it so
 * the series stays index-aligned with CPU; it is omitted entirely when no sample ever reports
 * one. (Per-sample disk usage is not an entity column — it lives only in the payload JSON,
 * which the history query deliberately does not decode — so there is no disk series here.)
 */
fun buildMetricHistorySeries(samples: List<MetricSnapshot>): MetricHistorySeries? {
    if (samples.size < 2) return null
    return MetricHistorySeries(
        cpuPct = samples.map { it.cpuPct },
        memPct = samples.map { it.memPct },
        tempC = samples.map { it.tempC }.carriedForwardForChart(),
    )
}

/**
 * Fills gaps in an optional reading for charting only (never persisted or exported): leading
 * gaps take the first reported value, every other gap takes the previous reported value.
 * Returns null when the reading was never reported at all.
 */
internal fun List<Float?>.carriedForwardForChart(): List<Float>? {
    // NaN/Infinity would break the chart axis; treat them as gaps, like null, so the leading
    // gap falls back to the first finite reading and later gaps carry the last finite one.
    val reportable = map { it?.takeIf(Float::isFinite) }
    val firstKnown = reportable.firstOrNull { it != null } ?: return null
    var current = firstKnown
    return reportable.map { value ->
        if (value != null) current = value
        current
    }
}

/** Renders a °C sample value in the user's preferred temperature unit (chart axis + legend). */
fun tempCelsiusToDisplay(tempC: Float, unit: TemperatureUnit): Float = when (unit) {
    TemperatureUnit.CELSIUS -> tempC
    TemperatureUnit.FAHRENHEIT -> tempC * 9f / 5f + 32f
}
