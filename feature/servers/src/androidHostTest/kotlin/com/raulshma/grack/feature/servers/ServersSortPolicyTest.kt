package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Pure policy for the inventory sort control (Phase E): option parsing with a lenient
 * fallback, per-option ordering with name tiebreaks, stability for equal keys, and Custom
 * being a strict pass-through of the caller's (stored sortOrder) snapshot. No Android or
 * Room dependencies.
 */
class ServersSortPolicyTest {

    private fun node(
        id: String,
        name: String,
        sortOrder: Int = 0,
        health: ServerHealth = ServerHealth.UNKNOWN,
        cpuPct: Float? = null,
        memPct: Float? = null,
        lastSeenEpochMs: Long? = null,
    ): ServerRuntimeState {
        val metric = if (cpuPct == null && memPct == null) {
            null
        } else {
            // 8 GiB total; memPct is derived from the used bytes, so the caller states the
            // percentage it wants the node to carry.
            val used = ((memPct ?: 0f) / 100f * 8L * 1024 * 1024 * 1024).toLong()
            com.raulshma.grack.core.model.MetricSnapshot(
                serverId = id,
                timestampEpochMs = lastSeenEpochMs ?: 0L,
                cpuPct = cpuPct ?: 0f,
                memUsedBytes = used,
                memTotalBytes = 8L * 1024 * 1024 * 1024,
            )
        }
        return ServerRuntimeState(
            server = Server(id = id, name = name, primaryHost = "10.0.0.1", sortOrder = sortOrder),
            health = health,
            latestMetric = metric,
            lastSeenEpochMs = lastSeenEpochMs,
        )
    }

    @Test
    fun identicalNamesAreSettledByIdSoSnapshotsNeverThrash() {
        val a = node("srv-a", "node", cpuPct = 10f)
        val b = node("srv-b", "node", cpuPct = 10f)
        assertEquals(
            listOf("srv-a", "srv-b"),
            sortServersForInventory(listOf(b, a), ServersSortOption.CPU)
                .map { it.server.id },
        )
        assertEquals(
            listOf("srv-a", "srv-b"),
            sortServersForInventory(listOf(a, b), ServersSortOption.STATUS)
                .map { it.server.id },
        )
    }

    @Test
    fun customIsAPassThroughOfTheStoredOrder() {
        val snapshot = listOf(
            node("srv-c", "zeta", sortOrder = 2),
            node("srv-a", "alpha", sortOrder = 0),
            node("srv-b", "mike", sortOrder = 1),
        )

        val result = sortServersForInventory(snapshot, ServersSortOption.CUSTOM)

        assertSame(snapshot, result)
        assertEquals(listOf("srv-c", "srv-a", "srv-b"), result.map { it.server.id })
    }

    @Test
    fun nameSortsCaseInsensitivelyAZ() {
        val nodes = listOf(
            node("srv-3", "zeta"),
            node("srv-1", "Alpha"),
            node("srv-2", "mike"),
        )

        val result = sortServersForInventory(nodes, ServersSortOption.NAME)

        assertEquals(listOf("srv-1", "srv-2", "srv-3"), result.map { it.server.id })
    }

    @Test
    fun nameSortBreaksCaseOnlyTiesDeterministically() {
        val nodes = listOf(
            node("srv-2", "alpha"),
            node("srv-1", "Alpha"),
        )

        // Equal ignoring case: the raw name settles it, so the order never flips between
        // emissions of otherwise identical snapshots.
        val result = sortServersForInventory(nodes, ServersSortOption.NAME)

        assertEquals(listOf("srv-1", "srv-2"), result.map { it.server.id })
    }

    @Test
    fun statusOrdersOnlineOfflineThenDegradedWithNameTiebreak() {
        val onlineB = node("srv-b", "bravo", health = ServerHealth.ONLINE)
        val offline = node("srv-o", "oscar", health = ServerHealth.OFFLINE)
        val degraded = node("srv-d", "delta", health = ServerHealth.WARNING)
        val onlineA = node("srv-a", "alpha", health = ServerHealth.ONLINE)
        val connecting = node("srv-c", "charlie", health = ServerHealth.CONNECTING)
        val unknown = node("srv-u", "uniform", health = ServerHealth.UNKNOWN)

        val result = sortServersForInventory(
            listOf(degraded, onlineB, offline, unknown, onlineA, connecting),
            ServersSortOption.STATUS,
        )

        // Online (tiebreak by name: alpha before bravo), then offline, then the degraded
        // node; connecting rides next to online and never-polled is last.
        assertEquals(
            listOf("srv-a", "srv-b", "srv-c", "srv-o", "srv-d", "srv-u"),
            result.map { it.server.id },
        )
    }

    @Test
    fun cpuSortsDescendingAndNodesWithoutTelemetryGoLast() {
        val busy = node("srv-busy", "busy", cpuPct = 92f)
        val idle = node("srv-idle", "idle", cpuPct = 3f)
        val mid = node("srv-mid", "mid", cpuPct = 41f)
        val noMetric = node("srv-none", "never polled")

        val result = sortServersForInventory(listOf(noMetric, idle, mid, busy), ServersSortOption.CPU)

        assertEquals(listOf("srv-busy", "srv-mid", "srv-idle", "srv-none"), result.map { it.server.id })
    }

    @Test
    fun memorySortsDescendingByTheDerivedMemoryPercentage() {
        val full = node("srv-full", "full", memPct = 93.75f)
        val half = node("srv-half", "half", memPct = 50f)
        val noMetric = node("srv-none", "never polled")

        val result = sortServersForInventory(listOf(noMetric, full, half), ServersSortOption.MEMORY)

        assertEquals(listOf("srv-full", "srv-half", "srv-none"), result.map { it.server.id })
    }

    @Test
    fun metricSortsBreakValueTiesByName() {
        val bravo = node("srv-b", "bravo", cpuPct = 50f)
        val alpha = node("srv-a", "alpha", cpuPct = 50f)

        val result = sortServersForInventory(listOf(bravo, alpha), ServersSortOption.CPU)

        assertEquals(listOf("srv-a", "srv-b"), result.map { it.server.id })
    }

    @Test
    fun lastSeenSortsMostRecentPollFirstAndNeverSeenNodesLast() {
        val old = node("srv-old", "old", lastSeenEpochMs = 100L)
        val fresh = node("srv-fresh", "fresh", lastSeenEpochMs = 300L)
        val neverSeen = node("srv-new", "brand new")

        val result = sortServersForInventory(listOf(neverSeen, old, fresh), ServersSortOption.LAST_SEEN)

        assertEquals(listOf("srv-fresh", "srv-old", "srv-new"), result.map { it.server.id })
    }

    @Test
    fun equalKeysKeepTheIncomingSnapshotOrder() {
        // Identical sort keys on every axis: stability, not the comparator, decides —
        // consecutive snapshots with equal values must not swap rows (no thrash).
        val first = node("srv-1", "twin", health = ServerHealth.ONLINE, cpuPct = 10f)
        val second = node("srv-2", "twin", health = ServerHealth.ONLINE, cpuPct = 10f)

        ServersSortOption.entries.forEach { option ->
            if (option == ServersSortOption.CUSTOM) return@forEach
            val result = sortServersForInventory(listOf(first, second), option)
            assertEquals(listOf("srv-1", "srv-2"), result.map { it.server.id }, "option=$option")
        }
    }

    @Test
    fun reversedDirectionFlipsTheNaturalOrderButNeverTheCustomSnapshot() {
        val nodes = listOf(
            node("srv-1", "alpha", sortOrder = 0, health = ServerHealth.ONLINE),
            node("srv-2", "beta", sortOrder = 1, health = ServerHealth.OFFLINE),
            node("srv-3", "charlie", sortOrder = 2, health = ServerHealth.WARNING),
        )
        assertEquals(
            listOf("srv-1", "srv-2", "srv-3"),
            sortServersForInventory(nodes, ServersSortOption.NAME).map { it.server.id },
        )
        assertEquals(
            listOf("srv-3", "srv-2", "srv-1"),
            sortServersForInventory(nodes, ServersSortOption.NAME, ServersSortDirection.REVERSED)
                .map { it.server.id },
        )
        assertEquals(
            listOf("srv-1", "srv-2", "srv-3"),
            sortServersForInventory(nodes, ServersSortOption.CUSTOM, ServersSortDirection.REVERSED)
                .map { it.server.id },
            "CUSTOM is a pass-through in both directions",
        )
        assertEquals(ServersSortDirection.NATURAL, serversSortDirectionFromStored(null))
        assertEquals(ServersSortDirection.REVERSED, serversSortDirectionFromStored("REVERSED"))
        assertEquals(ServersSortDirection.NATURAL, serversSortDirectionFromStored("REMOVED_DIRECTION"))
    }

    @Test
    fun storedOptionParsingFallsBackToCustomForUnknownOrLegacyValues() {
        assertEquals(ServersSortOption.NAME, serversSortOptionFromStored("NAME"))
        assertEquals(ServersSortOption.CUSTOM, serversSortOptionFromStored("CUSTOM"))
        assertEquals(ServersSortOption.CUSTOM, serversSortOptionFromStored(null))
        assertEquals(ServersSortOption.CUSTOM, serversSortOptionFromStored(""))
        // A name dropped by a later enum change must never crash or silently mis-sort.
        assertEquals(ServersSortOption.CUSTOM, serversSortOptionFromStored("REMOVED_OPTION"))
        assertTrue(ServersSortOption.entries.size == 6)
    }
}
