package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.Formatters
import kotlin.math.roundToInt

/**
 * Absent or non-finite telemetry must read as unknown, never as a real 0% idle node. The
 * bar geometry may still be zero, but the displayed value carries the uncertainty honestly.
 */
object TelemetryDisplayPolicy {
    fun percentOrDash(pct: Float?): String = if (pct == null || !pct.isFinite()) {
        "—"
    } else {
        Formatters.formatPercent(pct)
    }

    fun loadOrDash(load: Float?): String = if (load == null || !load.isFinite()) {
        "—"
    } else {
        ((load * 100f).roundToInt() / 100f).toString()
    }

    /** Latency is measured in whole milliseconds; absent or negative readings are unknown. */
    fun latencyOrDash(ms: Int?): String = if (ms == null || ms < 0) "—" else "$ms ms"

    fun fractionForBar(pct: Float?): Float =
        if (pct == null || !pct.isFinite()) 0f else (pct.coerceIn(0f, 100f) / 100f)
}
