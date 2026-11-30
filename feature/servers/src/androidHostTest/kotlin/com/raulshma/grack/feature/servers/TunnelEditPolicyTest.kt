package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.PortForwardTunnel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Duplicate ports, self-exclusion and active-edit restrictions before binding. */
class TunnelEditPolicyTest {

    private val saved = PortForwardTunnel("t1", "srv-1", "web", 8080, remoteHost = "127.0.0.1", remotePort = 80)

    @Test
    fun duplicateSavedPortIsRejectedAcrossNodes() {
        val other = saved.copy(id = "t2", serverId = "srv-2", label = "other", localPort = 8080)
        val decision = preflightTunnelPort(saved.copy(id = "t3"), savedTunnels = listOf(saved, other), activeLocalPorts = emptyMap())
        assertTrue(decision is TunnelEditDecision.Rejected)
        assertTrue((decision as TunnelEditDecision.Rejected).reason.contains("8080"))
    }

    @Test
    fun creationAppliesTheSameHostWidePortPreflight() {
        val candidate = saved.copy(id = "new", serverId = "srv-3", label = "new", localPort = 8080)
        val decision = preflightTunnelCreation(candidate, listOf(saved), emptyMap())
        assertTrue(decision is TunnelEditDecision.Rejected)
        assertTrue((decision as TunnelEditDecision.Rejected).reason.contains("8080"))

        val free = preflightTunnelCreation(candidate.copy(localPort = 9090), listOf(saved), emptyMap())
        assertEquals(TunnelEditDecision.Allowed, free)
        val live = preflightTunnelCreation(candidate.copy(localPort = 9090), listOf(saved), mapOf("live" to 9090))
        assertTrue(live is TunnelEditDecision.Rejected)
    }

    @Test
    fun editingTheSameTunnelExcludesItsOwnPort() {
        assertEquals(TunnelEditDecision.Allowed, preflightTunnelPort(saved, listOf(saved), emptyMap()))
    }

    @Test
    fun activeForwardPortIsAlsoACollision() {
        val decision = preflightTunnelPort(
            saved.copy(id = "t3", localPort = 9000),
            savedTunnels = listOf(saved),
            activeLocalPorts = mapOf("t-live" to 9000),
        )
        assertTrue(decision is TunnelEditDecision.Rejected)
    }

    @Test
    fun labelOnlyEditIsAllowedWhileActiveButEndpointsAreNot() {
        assertEquals(
            TunnelEditDecision.Allowed,
            preflightTunnelEdit(saved, "renamed", 8080, "127.0.0.1", 80, true, listOf(saved), emptyMap()),
        )
        val blocked = preflightTunnelEdit(saved, "renamed", 9090, "127.0.0.1", 80, true, listOf(saved), emptyMap())
        assertTrue(blocked is TunnelEditDecision.Rejected)
        assertTrue((blocked as TunnelEditDecision.Rejected).reason.contains("Stop"))
        assertEquals(
            TunnelEditDecision.Allowed,
            preflightTunnelEdit(saved, "renamed", 9090, "127.0.0.1", 80, false, listOf(saved), emptyMap()),
        )
    }
}
