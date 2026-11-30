package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.PortForwardTunnel

/** One preflight decision for editing or saving a tunnel definition. */
sealed interface TunnelEditDecision {
    data object Allowed : TunnelEditDecision
    data class Rejected(val reason: String) : TunnelEditDecision
}

/**
 * Local ports are a host-wide resource: a duplicate with any other saved definition or live
 * forward is rejected before binding. The tunnel being edited excludes itself.
 */
fun preflightTunnelPort(
    edited: PortForwardTunnel,
    savedTunnels: List<PortForwardTunnel>,
    activeLocalPorts: Map<String, Int>,
): TunnelEditDecision {
    if (edited.localPort !in 1..65535) return TunnelEditDecision.Rejected("Local port must be 1–65535")
    val duplicate = savedTunnels.firstOrNull { other ->
        other.id != edited.id && other.localPort == edited.localPort
    }
    if (duplicate != null) {
        return TunnelEditDecision.Rejected(
            "Local port ${edited.localPort} is already saved as '${duplicate.label}' (${duplicate.serverId})",
        )
    }
    val activeOwner = activeLocalPorts.entries.firstOrNull { (id, port) ->
        id != edited.id && port == edited.localPort
    }
    if (activeOwner != null) {
        return TunnelEditDecision.Rejected("Local port ${edited.localPort} is in use by active forward ${activeOwner.key}")
    }
    return TunnelEditDecision.Allowed
}

/**
 * Creation uses the same host-wide port rule as edit. A new definition has no id to exclude,
 * so every equal local port — on any node — is a collision.
 */
fun preflightTunnelCreation(
    candidate: PortForwardTunnel,
    savedTunnels: List<PortForwardTunnel>,
    activeLocalPorts: Map<String, Int>,
): TunnelEditDecision = preflightTunnelPort(candidate, savedTunnels, activeLocalPorts)

/** An active definition can be relabelled, but its endpoints cannot change underneath it. */
fun preflightTunnelEdit(
    existing: PortForwardTunnel,
    label: String,
    localPort: Int,
    remoteHost: String,
    remotePort: Int,
    active: Boolean,
    savedTunnels: List<PortForwardTunnel>,
    activeLocalPorts: Map<String, Int>,
): TunnelEditDecision {
    if (active && (localPort != existing.localPort || remoteHost != existing.remoteHost || remotePort != existing.remotePort)) {
        return TunnelEditDecision.Rejected("Stop the active forward before changing its endpoints")
    }
    if (remoteHost.isBlank() || remotePort !in 1..65535) {
        return TunnelEditDecision.Rejected("Tunnel needs a remote host and a port from 1 to 65535")
    }
    val candidate = existing.copy(
        label = label.ifBlank { existing.label },
        localPort = localPort,
        remoteHost = remoteHost.trim(),
        remotePort = remotePort,
    )
    return preflightTunnelPort(candidate, savedTunnels, activeLocalPorts)
}
