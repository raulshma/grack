package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.SavedInventoryView
import kotlin.test.Test
import kotlin.test.assertEquals

/** Saved-view application and the empty-state recovery share one filter source of truth. */
class InventoryFilterRecoveryTest {

    @Test
    fun pastedInventoryQueriesAreNormalizedOnce() {
        assertEquals("10.0.0.5", normalizeInventoryQuery("  10.0.0.5  "))
        assertEquals("web", normalizeInventoryQuery(" WEB "))
        assertEquals("", normalizeInventoryQuery(" \t "))
    }

    @Test
    fun emptyStateNamesAllActiveTriageDimensionsAndSavedViewIdsNeverCollide() {
        assertEquals("No nodes match the current view.", inventoryRecoveryMessage(InventoryFilters()))
        assertEquals(
            "No nodes match the current search, health, update state filters.",
            inventoryRecoveryMessage(
                InventoryFilters(text = "web", health = "ONLINE", updateState = "PENDING"),
            ),
        )
        val saved = listOf(
            SavedInventoryView(id = "view-100000", name = "one"),
            SavedInventoryView(id = "view-100001", name = "two"),
        )
        assertEquals("view-100002", nextSavedViewId(saved, 0))
        assertEquals("view-100002", nextSavedViewId(saved, 2))
    }

    @Test
    fun resultSummaryNamesTheSliceAndEveryActiveDimension() {
        assertEquals("0 nodes", inventoryResultSummary(0, 0, InventoryFilters()))
        assertEquals("1 node", inventoryResultSummary(1, 1, InventoryFilters()))
        assertEquals("2 of 9 nodes", inventoryResultSummary(2, 9, InventoryFilters()))
        assertEquals("2 of 9 nodes · filtered", inventoryResultSummary(2, 9, InventoryFilters(text = "web")))
        assertEquals("9 nodes · filtered", inventoryResultSummary(9, 9, InventoryFilters(tag = "web")))
        assertEquals("9 nodes · filtered", inventoryResultSummary(9, 9, InventoryFilters(health = "ONLINE")))
        assertEquals("9 nodes · filtered", inventoryResultSummary(9, 9, InventoryFilters(freshness = "STALE")))
        assertEquals("9 nodes · filtered", inventoryResultSummary(9, 9, InventoryFilters(updateState = "PENDING")))
        assertEquals("9 nodes", inventoryResultSummary(9, 9, InventoryFilters(text = " ")))
    }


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
