package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.SavedInventoryView
import kotlin.test.Test
import kotlin.test.assertEquals

/** Saved-view application and the empty-state recovery share one filter source of truth. */
class InventoryFilterRecoveryTest {

    private val fullyFiltered = InventoryFilters(
        text = "nginx",
        tag = "lab",
        health = "OFFLINE",
        freshness = "STALE",
        updateState = "PENDING",
    )

    @Test
    fun savedViewsRoundTripAllFiveDimensions() {
        val view = SavedInventoryView(
            id = "v1",
            name = "Offline lab",
            searchQuery = "nginx",
            selectedTag = "lab",
            health = "OFFLINE",
            freshness = "STALE",
            updateState = "PENDING",
        )
        assertEquals(view.toFilters(), fullyFiltered)
    }

    @Test
    fun clearingTextAndTagKeepsTriageDimensions() {
        assertEquals(
            InventoryFilters(tag = "All", health = "OFFLINE", freshness = "STALE", updateState = "PENDING"),
            fullyFiltered.clearedTextAndTag(),
        )
    }

    @Test
    fun fullResetClearsEveryDimension() {
        assertEquals(InventoryFilters(), fullyFiltered.cleared())
        assertEquals(InventoryFilters(), InventoryFilters().cleared())
    }
}
