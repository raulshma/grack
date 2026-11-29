package com.raulshma.grack.worker

import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TelemetryRefreshClassifierTest {
    private val started = 10_000L
    private val server = Server(id = "node-a", name = "Alpha", primaryHost = "alpha.local")

    @Test
    fun `fresh runtime sample is a successful node result`() {
        val result = TelemetryRefreshClassifier.nodeResult(
            server.id,
            state(health = ServerHealth.ONLINE, timestamp = started, error = null),
            started,
        )
        assertTrue(result.succeeded)
        assertFalse(result.terminal)
    }

    @Test
    fun `partial failure does not repoll healthy nodes`() {
        val classification = TelemetryRefreshClassifier.classify(
            listOf(
                NodeRefreshResult("a", succeeded = true),
                NodeRefreshResult("b", succeeded = false, terminal = true, detail = "authentication failed"),
            ),
            attempt = 1,
            maxAttempts = 3,
        )
        assertEquals(TelemetryRefreshOutcome.PARTIAL_FAILURE, classification.outcome)
        assertFalse(classification.shouldRetry)
        assertEquals(1, classification.succeeded)
        assertEquals(1, classification.failed)
        assertEquals(1, classification.terminal)
    }

    @Test
    fun `transport failure retries only while attempt budget remains`() {
        val transport = TelemetryRefreshClassifier.nodeResult(
            server.id,
            state(health = ServerHealth.OFFLINE, timestamp = started - 1, error = "No route to host"),
            started,
        )
        assertFalse(transport.terminal)

        val retry = TelemetryRefreshClassifier.classify(listOf(transport), attempt = 1, maxAttempts = 3)
        assertEquals(TelemetryRefreshOutcome.RETRYABLE_ALL_NODE_FAILURE, retry.outcome)
        assertTrue(retry.shouldRetry)

        val exhausted = TelemetryRefreshClassifier.classify(listOf(transport), attempt = 3, maxAttempts = 3)
        assertEquals(TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE, exhausted.outcome)
        assertFalse(exhausted.shouldRetry)
    }

    @Test
    fun `authentication and host-key failures are terminal without retry`() {
        val authentication = TelemetryRefreshClassifier.nodeResult(
            server.id,
            state(health = ServerHealth.UNKNOWN, timestamp = null, error = "Authentication failed"),
            started,
        )
        val terminal = TelemetryRefreshClassifier.classify(listOf(authentication), attempt = 1, maxAttempts = 3)
        assertTrue(authentication.terminal)
        assertEquals(TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE, terminal.outcome)
        assertFalse(terminal.shouldRetry)
    }

    @Test
    fun `empty node list is explicit and successful`() {
        val classification = TelemetryRefreshClassifier.classify(emptyList(), attempt = 1, maxAttempts = 3)
        assertEquals(TelemetryRefreshOutcome.NO_NODES, classification.outcome)
        assertFalse(classification.shouldRetry)
        assertEquals("No nodes configured", classification.summary)
    }

    private fun state(health: ServerHealth, timestamp: Long?, error: String?) = ServerRuntimeState(
        server = server,
        health = health,
        latestMetric = timestamp?.let { MetricSnapshot(serverId = server.id, timestampEpochMs = it) },
        lastError = error,
    )
}
