package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.ServerHealth

/** One honest freshness truth shared by Overview, inventory and node details. */
enum class NodeFreshness {
    /** No sample has ever been seen for this node. */
    UNKNOWN,
    /** A sample arrived within the configured poll interval. */
    LIVE,
    /** The newest sample is older than one interval but inside the grace window. */
    CACHED,
    /** The newest sample is outside the grace window; it is retained but not current. */
    STALE,
    /** A current poll attempt failed, so the node is unreachable right now. */
    OFFLINE,
    /** Continuous polling is suspended; cached truth is not the same as unreachable. */
    PAUSED,
}

/** Inputs to the pure freshness decision. No clocks, flows or platform APIs live here. */
data class FreshnessInput(
    val lastSampleEpochMs: Long?,
    val health: ServerHealth,
    val lastError: String?,
    val pausedReasons: Set<String>,
    val pollIntervalSec: Int,
)

data class NodeFreshnessState(
    val status: NodeFreshness,
    val pausedReasons: Set<String> = emptySet(),
    val lastSampleEpochMs: Long? = null,
    val ageMs: Long? = null,
    val health: ServerHealth = ServerHealth.UNKNOWN,
    val lastError: String? = null,
) {
    /** Short status line for compact rows; [nowEpochMs] is injected so tests stay exact. */
    fun label(nowEpochMs: Long = lastSampleEpochMs?.plus(ageMs ?: 0L) ?: 0L): String = when (status) {
        NodeFreshness.UNKNOWN -> "Unknown"
        NodeFreshness.LIVE -> "Live · ${ageLabel(nowEpochMs)}"
        NodeFreshness.CACHED -> "Cached · ${ageLabel(nowEpochMs)}"
        NodeFreshness.STALE -> "Stale · ${ageLabel(nowEpochMs)}"
        NodeFreshness.OFFLINE -> "Offline · ${ageLabel(nowEpochMs)}"
        NodeFreshness.PAUSED -> "Paused · ${pausedReasons.joinToString(", ") { describePausedReason(it) }}"
    }

    fun ageLabel(nowEpochMs: Long = lastSampleEpochMs?.plus(ageMs ?: 0L) ?: 0L): String =
        Formatters.formatWidgetAge(lastSampleEpochMs, nowEpochMs)

    /** The last *successful* sample time, never the time of a failed attempt. */
    fun lastSuccessfulSampleLabel(): String =
        if (lastSampleEpochMs == null) "No successful sample yet"
        else Formatters.formatTimestamp(lastSampleEpochMs)
}

/**
 * Failure truth wins over a pause: one-shot polls deliberately bypass the pause gate, so a
 * current failed attempt is real even while continuous polling is suspended. Otherwise a
 * pause is reported as such instead of being misread as dead hardware. Sample age only
 * decides LIVE/CACHED/STALE after those two checks.
 */
fun resolveNodeFreshness(input: FreshnessInput, nowEpochMs: Long): NodeFreshnessState {
    val intervalMs = input.pollIntervalSec.coerceAtLeast(2) * 1_000L
    val age = input.lastSampleEpochMs?.let { (nowEpochMs - it).coerceAtLeast(0L) }
    val status = when {
        input.health == ServerHealth.OFFLINE -> NodeFreshness.OFFLINE
        input.pausedReasons.isNotEmpty() -> NodeFreshness.PAUSED
        input.lastSampleEpochMs == null -> NodeFreshness.UNKNOWN
        (age ?: 0L) < intervalMs -> NodeFreshness.LIVE
        (age ?: 0L) < intervalMs * FRESHNESS_GRACE_INTERVALS -> NodeFreshness.CACHED
        else -> NodeFreshness.STALE
    }
    return NodeFreshnessState(
        status = status,
        pausedReasons = input.pausedReasons,
        lastSampleEpochMs = input.lastSampleEpochMs,
        ageMs = age,
        health = input.health,
        lastError = input.lastError,
    )
}

/** A live sample stays "live" for one interval, then two grace intervals as "cached". */
const val FRESHNESS_GRACE_INTERVALS: Int = 2

fun describePausedReason(reason: String): String = when (reason) {
    "background" -> "app in background"
    "metered" -> "metered network"
    "user" -> "paused by you"
    else -> reason.replace('_', ' ')
}
