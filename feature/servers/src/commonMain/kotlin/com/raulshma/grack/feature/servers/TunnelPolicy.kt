package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.PortForwardTunnel

enum class TunnelOperation { OPENING, CLOSING }

data class TunnelRuntimeState(
    val operation: TunnelOperation? = null,
    val lastError: String? = null,
    val boundLocalPort: Int? = null,
)

const val TUNNELS_ARE_DEFINITIONS_ONLY =
    "Tunnel definitions are saved. Live forwards are not restored after app restart; start them explicitly."

fun formatSocketEndpoint(host: String, port: Int): String =
    if (':' in host && !host.startsWith('[')) "[$host]:$port" else "$host:$port"

/** Turns transport/JSch bind failures into a recovery instruction instead of a raw exception. */
fun tunnelFailureExplanation(error: Throwable, tunnel: PortForwardTunnel): String {
    val messages = mutableListOf<String>()
    var current: Throwable? = error
    repeat(8) {
        val item = current ?: return@repeat
        messages += item.message.orEmpty()
        current = item.cause
    }
    val detail = messages.filter { it.isNotBlank() }.joinToString(": ").lowercase()
    return when {
        "address already in use" in detail || "cannot bind" in detail || "bind failed" in detail ||
            "port ${tunnel.localPort} in use" in detail -> {
            "Local port ${tunnel.localPort} is already in use on this device. Stop that listener " +
                "or choose another local port, then retry."
        }
        "permission denied" in detail || "access is denied" in detail || "eacces" in detail -> {
            "This device could not bind local port ${tunnel.localPort}. Choose an unprivileged port " +
                "above 1023 and retry."
        }
        "connection refused" in detail -> {
            "The SSH connection or ${formatSocketEndpoint(tunnel.remoteHost, tunnel.remotePort)} " +
                "refused the forward. Check the node connection and remote endpoint, then retry."
        }
        "timeout" in detail || "timed out" in detail -> {
            "The tunnel attempt timed out. Check the node connection and remote endpoint, then retry."
        }
        else -> "Tunnel failed: ${error.message ?: "The SSH transport did not provide a reason"}. Retry after checking the node connection and ports."
    }
}
