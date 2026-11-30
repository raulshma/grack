package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.PortForwardTunnel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Failure classification is a pure contract; the explanation must never hide the real cause. */
class TunnelPolicyTest {
    private val tunnel = PortForwardTunnel(
        id = "t-1",
        serverId = "srv-1",
        label = "web",
        localPort = 8080,
        remotePort = 80,
    )

    @Test
    fun tunnelIdGenerationIsBoundedAndCollisionFree() {
        val existing = (10_000..10_020).mapTo(mutableSetOf()) { "tun-$it" }
        val next = nextTunnelId(existing, attempt = 3, sizeFallback = existing.size)
        assertTrue(next !in existing)
        assertEquals(next, nextTunnelId(existing, attempt = 3, sizeFallback = existing.size))
        val outside = nextTunnelId(emptySet(), attempt = 0)
        assertTrue(outside.startsWith("tun-"))
    }

    @Test
    fun everyKnownCauseIsClassifiedFromNestedExceptions() {
        assertEquals(TunnelFailureKind.PORT_IN_USE, tunnelFailureKind(Exception("Address already in use")))
        assertEquals(
            TunnelFailureKind.PORT_IN_USE,
            tunnelFailureKind(Exception("forward", Exception("Bind failed: cannot bind"))),
        )
        assertEquals(
            TunnelFailureKind.PERMISSION_DENIED,
            tunnelFailureKind(Exception("outer", IllegalStateException("EACCES"))),
        )
        assertEquals(TunnelFailureKind.CONNECTION_REFUSED, tunnelFailureKind(Exception("Connection refused")))
        assertEquals(TunnelFailureKind.TIMEOUT, tunnelFailureKind(Exception("timed out")))
        assertEquals(TunnelFailureKind.UNKNOWN, tunnelFailureKind(Exception("something odd")))
        assertEquals(TunnelFailureKind.UNKNOWN, tunnelFailureKind(Exception()))
    }

    @Test
    fun causeCyclesAndDeepChainsTerminateAtTheSharedDepthCap() {
        val a = Exception("a")
        val b = Exception("b", a)
        a.initCause(b)
        assertEquals(TunnelFailureKind.UNKNOWN, tunnelFailureKind(a))

        var chain: Throwable = Exception("leaf: connection refused")
        repeat(TUNNEL_CAUSE_DEPTH + 4) { chain = Exception("wrapper $it", chain) }
        // The reason at the bottom is intentionally beyond the cap: unknown is honest here.
        assertEquals(TunnelFailureKind.UNKNOWN, tunnelFailureKind(chain))
    }

    @Test
    fun explanationKeepsTheRecoveryInstructionForEachClass() {
        assertTrue(
            tunnelFailureExplanation(Exception("bind failed"), tunnel).startsWith("Local port 8080 is already in use"),
        )
        assertTrue(
            tunnelFailureExplanation(Exception("EACCES"), tunnel).contains("unprivileged port"),
        )
        assertTrue(
            tunnelFailureExplanation(Exception("connection refused"), tunnel).contains("127.0.0.1:80"),
        )
        assertTrue(
            tunnelFailureExplanation(Exception("timed out"), tunnel).startsWith("The tunnel attempt timed out"),
        )
        assertTrue(
            tunnelFailureExplanation(Exception("mystery"), tunnel).startsWith("Tunnel failed: mystery"),
        )
    }
}
