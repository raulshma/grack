package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.ServerHealth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure freshness policy: exact boundaries and precedence, independent of any clock. */
class NodeFreshnessPolicyTest {

    private fun input(
        sample: Long?,
        health: ServerHealth = ServerHealth.ONLINE,
        error: String? = null,
        paused: Set<String> = emptySet(),
        intervalSec: Int = 5,
    ) = FreshnessInput(sample, health, error, paused, intervalSec)

    @Test
    fun noSampleIsUnknownAndNeverOffline() {
        val state = resolveNodeFreshness(input(null), nowEpochMs = 600_000L)
        assertEquals(NodeFreshness.UNKNOWN, state.status)
        assertEquals("Unknown", state.label())
        assertEquals("No successful sample yet", state.lastSuccessfulSampleLabel())
    }

    @Test
    fun exactAgeBoundariesSeparateLiveCachedAndStale() {
        val sample = 100_000L
        val intervalMs = 5_000L
        assertEquals(NodeFreshness.LIVE, resolveNodeFreshness(input(sample), sample + intervalMs - 1).status)
        assertEquals(NodeFreshness.CACHED, resolveNodeFreshness(input(sample), sample + intervalMs).status)
        val staleAt = sample + intervalMs * FRESHNESS_GRACE_INTERVALS
        assertEquals(NodeFreshness.CACHED, resolveNodeFreshness(input(sample), staleAt - 1).status)
        assertEquals(NodeFreshness.STALE, resolveNodeFreshness(input(sample), staleAt).status)
    }

    @Test
    fun coldCachedDataIsNotCalledOffline() {
        val state = resolveNodeFreshness(
            input(sample = 100_000L, health = ServerHealth.UNKNOWN),
            nowEpochMs = 100_000L + 60_000L,
        )
        assertEquals(NodeFreshness.STALE, state.status)
        assertTrue(!state.label().contains("Offline"))
    }

    @Test
    fun currentFailedAttemptProducesOfflineEvenWhilePaused() {
        val state = resolveNodeFreshness(
            input(
                sample = 100_000L,
                health = ServerHealth.OFFLINE,
                error = "connection refused",
                paused = setOf("metered"),
            ),
            nowEpochMs = 101_000L,
        )
        assertEquals(NodeFreshness.OFFLINE, state.status)
        assertTrue(state.label().startsWith("Offline"))
    }

    @Test
    fun pausedPollingIsDistinctFromUnreachableHardware() {
        val state = resolveNodeFreshness(
            input(sample = 100_000L, paused = setOf("background", "metered")),
            nowEpochMs = 100_000L + 600_000L,
        )
        assertEquals(NodeFreshness.PAUSED, state.status)
        assertEquals("Paused · app in background, metered network", state.label())
        assertTrue(!state.label().contains("Offline"))
    }

    @Test
    fun hostKeyWarningKeepsTheLastSuccessfulSample() {
        val state = resolveNodeFreshness(
            input(sample = 100_000L, health = ServerHealth.WARNING, error = "host key rejected"),
            nowEpochMs = 102_000L,
        )
        assertEquals(NodeFreshness.LIVE, state.status)
        assertEquals(100_000L, state.lastSampleEpochMs)
        assertTrue(state.label().startsWith("Live"))
    }
}
