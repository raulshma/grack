package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState

/**
 * Inventory sort options for the servers pane (Phase E). [CUSTOM] keeps the stored order
 * (`Server.sortOrder`, the pre-sort-control default); every other option re-orders the
 * current snapshot without touching stored state — sorting is pure presentation.
 */
enum class ServersSortOption(val label: String) {
    CUSTOM("Custom"),
    NAME("Name"),
    STATUS("Status"),
    CPU("CPU"),
    MEMORY("Memory"),
    LAST_SEEN("Last seen"),
}

/**
 * Parses a persisted sort option. Blank or unknown values (including names dropped by a
 * later enum change) fall back to [ServersSortOption.CUSTOM], so an old saved state can
 * never crash or silently select an unintended order.
 */
fun serversSortOptionFromStored(stored: String?): ServersSortOption =
    ServersSortOption.entries.firstOrNull { it.name == stored } ?: ServersSortOption.CUSTOM

/** Direction of the chosen inventory order, also restored across process death. */
enum class ServersSortDirection(val label: String) {
    /** The option's documented order: A→Z, online first, biggest metric first, newest first. */
    NATURAL("Natural"),
    /** That exact order reversed; CUSTOM has no order to reverse. */
    REVERSED("Reversed"),
}

fun serversSortDirectionFromStored(stored: String?): ServersSortDirection =
    ServersSortDirection.entries.firstOrNull { it.name == stored } ?: ServersSortDirection.NATURAL

/**
 * Rank for the Status sort. The task-specified order is online → offline → degraded
 * ([ServerHealth.WARNING] is the degraded state); the two states the spec does not name
 * slot around it: [ServerHealth.CONNECTING] is transient and sits next to online,
 * [ServerHealth.UNKNOWN] (never polled, no data at all) is last.
 */
private fun statusSortRank(health: ServerHealth): Int = when (health) {
    ServerHealth.ONLINE -> 0
    ServerHealth.CONNECTING -> 1
    ServerHealth.OFFLINE -> 2
    ServerHealth.WARNING -> 3
    ServerHealth.UNKNOWN -> 4
}

/**
 * Sorts the current inventory snapshot for the servers pane. Called per emitted state with
 * the values available in that snapshot, so telemetry updates re-evaluate the keys cleanly:
 * [List.sortedWith] is stable, and every option carries an explicit (or stable-order) name
 * tiebreak, so two snapshots with equal keys never swap rows and the list never thrashes.
 *
 * [ServersSortOption.CUSTOM] is a strict pass-through — the caller hands over the list in
 * stored `sortOrder`, and it is returned untouched. [direction] reverses the chosen order;
 * CUSTOM has no direction to reverse.
 */
fun sortServersForInventory(
    nodes: List<ServerRuntimeState>,
    option: ServersSortOption,
    direction: ServersSortDirection = ServersSortDirection.NATURAL,
): List<ServerRuntimeState> {
    val ordered = when (option) {
        ServersSortOption.CUSTOM -> nodes
        ServersSortOption.NAME -> nodes.sortedWith(nameTiebreak())
        ServersSortOption.STATUS -> nodes.sortedWith(
            compareBy(
                { node: ServerRuntimeState -> statusSortRank(node.health) },
                { node: ServerRuntimeState -> node.server.name.lowercase() },
                { node: ServerRuntimeState -> node.server.name },
                { node: ServerRuntimeState -> node.server.id },
            ),
        )
        ServersSortOption.CPU -> nodes.sortedWith(metricDescendingComparator { it.latestMetric?.cpuPct })
        ServersSortOption.MEMORY -> nodes.sortedWith(metricDescendingComparator { it.latestMetric?.memPct })
        ServersSortOption.LAST_SEEN -> nodes.sortedWith(
            compareBy(
                { node: ServerRuntimeState -> node.lastSeenEpochMs == null },
                { node: ServerRuntimeState -> -(node.lastSeenEpochMs ?: 0L) },
                { node: ServerRuntimeState -> node.server.name.lowercase() },
                { node: ServerRuntimeState -> node.server.name },
                { node: ServerRuntimeState -> node.server.id },
            ),
        )
    }
    return if (direction == ServersSortDirection.REVERSED && option != ServersSortOption.CUSTOM) {
        ordered.reversed()
    } else {
        ordered
    }
}

/** A→Z on the node name, case-insensitive; raw name settles case-only differences. */
private fun nameTiebreak(): Comparator<ServerRuntimeState> = compareBy(
    { node: ServerRuntimeState -> node.server.name.lowercase() },
    { node: ServerRuntimeState -> node.server.name },
    { node: ServerRuntimeState -> node.server.id },
)

/**
 * Descending by the metric value carried by [key]; nodes without telemetry sort after every
 * measured node (they have no value to compete with), then by name.
 */
private fun metricDescendingComparator(
    key: (ServerRuntimeState) -> Float?,
): Comparator<ServerRuntimeState> = compareBy(
    { node: ServerRuntimeState -> key(node) == null },
    { node: ServerRuntimeState -> -(key(node) ?: 0f) },
    { node: ServerRuntimeState -> node.server.name.lowercase() },
    { node: ServerRuntimeState -> node.server.name },
    { node: ServerRuntimeState -> node.server.id },
)
