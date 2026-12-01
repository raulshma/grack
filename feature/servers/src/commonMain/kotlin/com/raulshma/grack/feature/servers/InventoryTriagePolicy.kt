package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SavedInventoryView
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState

/** AND-combined inventory filters. String names map to saved-view fields in preferences. */
data class InventoryFilters(
    val text: String = "",
    val tag: String = "All",
    val health: String = "ALL",
    val freshness: String = "ALL",
    val updateState: String = "ALL",
)

val InventoryHealthOptions = listOf("ALL", "ONLINE", "WARNING", "OFFLINE", "CONNECTING", "UNKNOWN")
val InventoryFreshnessOptions = listOf("ALL", "LIVE", "CACHED", "STALE", "OFFLINE", "PAUSED", "UNKNOWN")
val InventoryUpdateOptions = listOf("ALL", "PENDING", "CLEAR", "UNSCANNED")

/** Recovery from an empty view: keep the triage dimensions, clear only search and tag. */
fun InventoryFilters.clearedTextAndTag(): InventoryFilters = copy(text = "", tag = "All")

/** The "No Matching Nodes" recovery must reset every dimension, not just text and tag. */
fun InventoryFilters.cleared(): InventoryFilters = InventoryFilters()

/** Pasted inventory queries are normalized once, including case and surrounding whitespace. */
internal fun normalizeInventoryQuery(raw: String): String = raw.trim().lowercase()

/**
 * Search covers every endpoint a human might paste: primary host, fallback host and the
 * resolved jump endpoint. All five filter dimensions combine with AND.
 */
fun filterInventory(
    entries: List<ServerRuntimeState>,
    filters: InventoryFilters,
    freshness: Map<String, NodeFreshnessState> = emptyMap(),
    allServers: List<Server> = emptyList(),
): List<ServerRuntimeState> {
    val byId = allServers.associateBy { it.id }
    val query = normalizeInventoryQuery(filters.text)
    return entries.filter { rt ->
        val server = rt.server
        val jumpEndpoint = server.jumpHostServerId?.let { byId[it]?.primaryHost }.orEmpty()
        val textOk = query.isEmpty() || listOf(
            server.name, server.primaryHost, server.fallbackHost, jumpEndpoint,
            server.groupTag, server.notes,
        ).any { it.contains(query, ignoreCase = true) } || server.tags.any { it.contains(query, ignoreCase = true) }
        val tagOk = filters.tag == "All" || server.groupTag == filters.tag || filters.tag in server.tags
        val healthOk = filters.health == "ALL" || rt.health.name == filters.health
        val freshnessOk = filters.freshness == "ALL" ||
            freshness[server.id]?.status?.name == filters.freshness
        val report = NodeUpdateReport.fromJson(server.updateReportJson)
        val updateOk = when (filters.updateState) {
            "ALL" -> true
            "PENDING" -> report?.hasAnyUpdates == true
            "CLEAR" -> report != null && !report.hasAnyUpdates
            "UNSCANNED" -> report == null
            else -> true
        }
        textOk && tagOk && healthOk && freshnessOk && updateOk
    }
}

/**
 * Inventory header count. A filtered view reports both the visible slice and the rack total,
 * and says when triage dimensions are narrowing it — a bare count invites the wrong conclusion.
 */
fun inventoryResultSummary(visible: Int, total: Int, filters: InventoryFilters): String {
    val base = if (visible == total) {
        "$total ${if (total == 1) "node" else "nodes"}"
    } else {
        "$visible of $total nodes"
    }
    val active = filters.text.isNotBlank() || filters.tag != "All" ||
        filters.health != "ALL" || filters.freshness != "ALL" || filters.updateState != "ALL"
    return if (active) "$base · filtered" else base
}

/** All five triage dimensions are named in the empty state so none is a hidden cause. */
fun inventoryRecoveryMessage(filters: InventoryFilters): String {
    val active = buildList {
        if (filters.text.isNotBlank()) add("search")
        if (filters.tag != "All") add("tag")
        if (filters.health != "ALL") add("health")
        if (filters.freshness != "ALL") add("freshness")
        if (filters.updateState != "ALL") add("update state")
    }
    return if (active.isEmpty()) {
        "No nodes match the current view."
    } else {
        "No nodes match the current ${active.joinToString(", ")} filters."
    }
}

/** A saved view id must never collide with one already stored, even across rapid saves. */
internal fun nextSavedViewId(existing: List<SavedInventoryView>, attempt: Int = 0): String {
    val ids = existing.mapTo(mutableSetOf()) { it.id }
    var candidate = "view-${100_000 + (kotlin.math.abs(attempt) % 900_000)}"
    while (candidate in ids) {
        candidate = "view-${candidate.removePrefix("view-").toInt() + 1}"
    }
    return candidate
}

/** Pinned nodes float to the top; ordering inside each group is left to the sort policy. */
fun pinInventory(entries: List<ServerRuntimeState>, pinnedIds: Set<String>): List<ServerRuntimeState> {
    if (pinnedIds.isEmpty()) return entries
    val pinned = entries.filter { it.server.id in pinnedIds }
    val rest = entries.filterNot { it.server.id in pinnedIds }
    return pinned + rest
}

fun SavedInventoryView.toFilters() = InventoryFilters(
    text = searchQuery,
    tag = selectedTag,
    health = health,
    freshness = freshness,
    updateState = updateState,
)
