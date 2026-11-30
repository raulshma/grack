package com.raulshma.grack.feature.servers


import com.raulshma.grack.core.model.SavedInventoryView
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Filter combinations, endpoint search, pinning and saved-view conversion. */
class InventoryTriagePolicyTest {

    private val jump = Server(id = "jump", name = "jumpbox", primaryHost = "10.0.0.1")
    private val node = Server(
        id = "n1",
        name = "web-01",
        primaryHost = "10.0.0.5",
        fallbackHost = "192.168.1.5",
        jumpHostServerId = "jump",
        tags = listOf("prod", "web"),
        updateReportJson = """{"scannedAtEpochMs":1,"os":null,"containers":[]}""",
    )
    private val other = Server(id = "n2", name = "db-01", primaryHost = "10.0.0.9")
    private val entry = ServerRuntimeState(server = node, health = ServerHealth.ONLINE)
    private val otherEntry = ServerRuntimeState(server = other, health = ServerHealth.OFFLINE)
    private val servers = listOf(jump, node, other)
    private val freshness = mapOf(
        "n1" to NodeFreshnessState(status = NodeFreshness.LIVE),
        "n2" to NodeFreshnessState(status = NodeFreshness.STALE),
    )

    @Test
    fun searchFindsFallbackAndJumpEndpoints() {
        assertEquals(listOf("n1"), filterInventory(listOf(entry, otherEntry), InventoryFilters(text = "192.168.1.5"), freshness, servers).map { it.server.id })
        assertEquals(listOf("n1"), filterInventory(listOf(entry, otherEntry), InventoryFilters(text = "10.0.0.1"), freshness, servers).map { it.server.id })
        assertEquals(listOf("n1"), filterInventory(listOf(entry, otherEntry), InventoryFilters(text = "WEB-01"), freshness, servers).map { it.server.id })
    }

    @Test
    fun allFiltersCombineWithAnd() {
        val matches = filterInventory(
            listOf(entry, otherEntry),
            InventoryFilters(text = "web", tag = "prod", health = "ONLINE", freshness = "LIVE", updateState = "CLEAR"),
            freshness,
            servers,
        )
        assertEquals(listOf("n1"), matches.map { it.server.id })

        val impossible = filterInventory(
            listOf(entry, otherEntry),
            InventoryFilters(tag = "prod", health = "OFFLINE"),
            freshness,
            servers,
        )
        assertTrue(impossible.isEmpty())
    }

    @Test
    fun pinnedNodesFloatToTheTopWithoutDroppingAnything() {
        val pinned = pinInventory(listOf(entry, otherEntry), setOf("n2"))
        assertEquals(listOf("n2", "n1"), pinned.map { it.server.id })
    }

    @Test
    fun savedViewConvertsEveryDimension() {
        val view = SavedInventoryView("v1", "Production web", "web", "prod", "ONLINE", "LIVE", "CLEAR")
        assertEquals(InventoryFilters("web", "prod", "ONLINE", "LIVE", "CLEAR"), view.toFilters())
    }
}
