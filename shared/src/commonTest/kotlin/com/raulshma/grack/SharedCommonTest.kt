package com.raulshma.grack

import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.StorageUnit
import com.raulshma.grack.core.model.TemperatureUnit
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.UserPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SharedCommonTest {

    @Test
    fun userPreferencesDefaultsFollowSystemExpressiveTheme() {
        val prefs = UserPreferences()
        assertEquals(ThemeVariant.DYNAMIC_SYSTEM, prefs.themeVariant)
        assertNull(prefs.darkModeOverride)
        assertEquals(0xFF006B7D, prefs.seedColorArgb)
    }

    @Test
    fun formattersRenderMetricsAccurately() {
        assertEquals("1 GiB", Formatters.formatBytes(1024L * 1024L * 1024L, StorageUnit.BINARY_GIB))
        assertEquals("1 GB", Formatters.formatBytes(1_000_000_000L, StorageUnit.SI_GB))
        assertEquals("54°C", Formatters.formatTemperature(54.2f, TemperatureUnit.CELSIUS))
        assertEquals("1d 2h", Formatters.formatUptime(86_400L + 7_200L))
    }

    @Test
    fun serverSelectionPreservesInventoryForBackNavigation() {
        val backStack = mutableListOf<GlassrackRoute>(GlassrackRoute.Overview)
        backStack.navigateTo(GlassrackRoute.Servers())
        backStack.selectServer("mint-repro")

        assertEquals(
            listOf(
                GlassrackRoute.Overview,
                GlassrackRoute.Servers(),
                GlassrackRoute.Servers("mint-repro"),
            ),
            backStack,
        )

        backStack.selectServer(null)

        assertEquals(
            listOf(GlassrackRoute.Overview, GlassrackRoute.Servers()),
            backStack,
        )
    }

    @Test
    fun serverSelectionReplacesDetailWithoutLosingItsOrigin() {
        val backStack = mutableListOf<GlassrackRoute>(GlassrackRoute.Servers("mint-repro"))
        backStack.selectServer("pi-repro")

        assertEquals(listOf<GlassrackRoute>(GlassrackRoute.Servers("pi-repro")), backStack)

        backStack.selectServer(null)

        assertEquals(listOf<GlassrackRoute>(GlassrackRoute.Servers()), backStack)
    }

    @Test
    fun navigationReusesExistingKeysAndKeepsPreviousScreens() {
        val backStack = mutableListOf<GlassrackRoute>(GlassrackRoute.Overview)
        val terminal = GlassrackRoute.Terminal("mint-repro", "uptime")
        backStack.navigateTo(GlassrackRoute.Servers())
        backStack.navigateTo(terminal)

        assertEquals(
            listOf(GlassrackRoute.Overview, GlassrackRoute.Servers(), terminal),
            backStack,
        )

        backStack.navigateTo(GlassrackRoute.Overview)

        assertEquals(
            listOf(GlassrackRoute.Servers(), terminal, GlassrackRoute.Overview),
            backStack,
        )
        assertEquals(3, backStack.distinct().size)
    }
}
