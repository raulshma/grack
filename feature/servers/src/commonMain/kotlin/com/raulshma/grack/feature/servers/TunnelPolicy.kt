package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.PortForwardTunnel

/** Tunnel ids are generated from a bounded attempt sequence, never an unbounded random loop. */
internal fun nextTunnelId(existing: Set<String>, attempt: Int, sizeFallback: Int = 0): String {
    val base = 10_000 + (kotlin.math.abs(attempt) % 90_000)
    var candidate = "tun-$base"
    var step = 0
    while (candidate in existing && step < 90_000) {
        step++
        candidate = "tun-${10_000 + ((base - 10_000 + step) % 90_000)}"
    }
    // A saturated namespace still gets a distinct id from the current definition count.
    return if (candidate in existing) "tun-$sizeFallback-$attempt" else candidate
}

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

enum class TunnelFailureKind { PORT_IN_USE, PERMISSION_DENIED, CONNECTION_REFUSED, TIMEOUT, UNKNOWN }

/** Nested JSch causes carry the real reason; the cap keeps a cause cycle from hanging the UI. */
internal const val TUNNEL_CAUSE_DEPTH = 8

/** One shared traversal: nested JSch causes carry the actual reason, bounded at 8 levels. */
private fun tunnelFailureDetail(error: Throwable): String {
    val messages = mutableListOf<String>()
    var current: Throwable? = error
    repeat(TUNNEL_CAUSE_DEPTH) {
        val item = current ?: return@repeat
        messages += item.message.orEmpty()
        current = if (item.cause === item) null else item.cause
    }
    return messages.filter { it.isNotBlank() }.joinToString(": ").lowercase()
}

/** Pure classification shared by the explanation, feedback telemetry and tests. */
fun tunnelFailureKind(error: Throwable): TunnelFailureKind {
    val detail = tunnelFailureDetail(error)
    return when {
        "address already in use" in detail || "cannot bind" in detail || "bind failed" in detail ->
            TunnelFailureKind.PORT_IN_USE
        "permission denied" in detail || "access is denied" in detail || "eacces" in detail ->
            TunnelFailureKind.PERMISSION_DENIED
        "connection refused" in detail -> TunnelFailureKind.CONNECTION_REFUSED
        "timeout" in detail || "timed out" in detail -> TunnelFailureKind.TIMEOUT
        else -> TunnelFailureKind.UNKNOWN
    }
}

/** Turns transport/JSch bind failures into a recovery instruction instead of a raw exception. */
fun tunnelFailureExplanation(error: Throwable, tunnel: PortForwardTunnel): String {
    val detail = tunnelFailureDetail(error)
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
