package com.raulshma.grack

import androidx.navigation3.runtime.NavKey
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.StorageUnit
import com.raulshma.grack.core.model.TemperatureUnit
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.UserPreferences
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        val backStack = mutableListOf<NavKey>(GlassrackRoute.Overview)
        backStack.navigateTo(GlassrackRoute.Servers())
        backStack.selectServer("mint-repro")

        assertEquals(
            listOf<NavKey>(
                GlassrackRoute.Overview,
                GlassrackRoute.Servers(),
                GlassrackRoute.Servers("mint-repro"),
            ),
            backStack,
        )

        backStack.selectServer(null)

        assertEquals(
            listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Servers()),
            backStack,
        )
    }

    @Test
    fun serverSelectionReplacesDetailWithoutLosingItsOrigin() {
        val backStack = mutableListOf<NavKey>(GlassrackRoute.Servers("mint-repro"))
        backStack.selectServer("pi-repro")

        assertEquals(listOf<NavKey>(GlassrackRoute.Servers("pi-repro")), backStack)

        backStack.selectServer(null)

        assertEquals(listOf<NavKey>(GlassrackRoute.Servers()), backStack)
    }

    @Test
    fun navigationReusesExistingKeysAndKeepsPreviousScreens() {
        val backStack = mutableListOf<NavKey>(GlassrackRoute.Overview)
        val terminal = GlassrackRoute.Terminal("mint-repro")
        backStack.navigateTo(GlassrackRoute.Servers())
        backStack.navigateTo(terminal)

        assertEquals(
            listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Servers(), terminal),
            backStack,
        )

        backStack.navigateTo(GlassrackRoute.Overview)

        assertEquals(
            listOf<NavKey>(GlassrackRoute.Servers(), terminal, GlassrackRoute.Overview),
            backStack,
        )
        assertEquals(3, backStack.distinct().size)
    }

    @Test
    fun backExitsTerminalBeforeNodeDetailAndDetailBeforeInventory() {
        val backStack = mutableListOf<NavKey>(
            GlassrackRoute.Overview,
            GlassrackRoute.Servers(),
            GlassrackRoute.Servers("mint-repro"),
            GlassrackRoute.Terminal("mint-repro"),
        )

        assertTrue(backStack.popForBack())
        assertEquals(
            listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Servers(), GlassrackRoute.Servers("mint-repro")),
            backStack,
        )
        assertTrue(backStack.popForBack())
        assertEquals(listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Servers()), backStack)
        assertTrue(backStack.popForBack())
        assertEquals(listOf<NavKey>(GlassrackRoute.Overview), backStack)
        assertFalse(backStack.popForBack())
        assertEquals(listOf<NavKey>(GlassrackRoute.Overview), backStack)
    }

    @Test
    fun explicitMissingTargetNeverBecomesFirstNodeOrNoSelection() {
        val servers = listOf(testServer("mint-repro"), testServer("pi-repro"))

        assertEquals(NodeTargetStatus.NONE, nodeTargetStatus(null, servers, serversLoaded = false))
        assertEquals(NodeTargetStatus.LOADING, nodeTargetStatus("deleted", servers, serversLoaded = false))
        assertEquals(NodeTargetStatus.AVAILABLE, nodeTargetStatus("pi-repro", servers, serversLoaded = true))
        assertEquals(NodeTargetStatus.UNAVAILABLE, nodeTargetStatus("deleted", servers, serversLoaded = true))
    }

    @Test
    fun appLockFailsClosedWhilePreferencesLoadOrAuthenticationIsMissing() {
        assertFalse(canRenderAppContent(preferencesLoaded = false, biometricAppLock = false, authenticated = false))
        assertFalse(canRenderAppContent(preferencesLoaded = true, biometricAppLock = true, authenticated = false))
        assertTrue(canRenderAppContent(preferencesLoaded = true, biometricAppLock = false, authenticated = false))
        assertTrue(canRenderAppContent(preferencesLoaded = true, biometricAppLock = true, authenticated = true))
    }

    @Test
    fun unavailableBiometricsRejectEvenReportedAuthenticationSuccess() = runTest {
        var promptCalled = false
        val result = authenticateIfAvailable(
            canAuthenticate = { false },
            authenticate = { _, _ ->
                promptCalled = true
                true
            },
        )

        assertFalse(result)
        assertFalse(promptCalled)
    }

    @Test
    fun terminalRoutePersistsOnlySafeNodeIdentity() {
        val route = GlassrackRoute.Terminal("mint-repro")
        val json = Json {
            serializersModule = GlassrackRouteSavedStateConfiguration.serializersModule
        }
        val serializer = PolymorphicSerializer(NavKey::class)
        val encoded = json.encodeToString(serializer, route)

        assertEquals(route, json.decodeFromString(serializer, encoded))
        val descriptor = serializer<GlassrackRoute.Terminal>().descriptor
        assertEquals(listOf("serverId"), (0 until descriptor.elementsCount).map(descriptor::getElementName))
        assertFalse(encoded.contains("command", ignoreCase = true))
        assertFalse(encoded.contains("uptime", ignoreCase = true))
    }

    @Test
    fun filesRoutePersistsOnlySafeNodeIdentity() {
        val route = GlassrackRoute.Files("mint-repro")
        val json = Json {
            serializersModule = GlassrackRouteSavedStateConfiguration.serializersModule
        }
        val serializer = PolymorphicSerializer(NavKey::class)
        val encoded = json.encodeToString(serializer, route)

        assertEquals(route, json.decodeFromString(serializer, encoded))
        val descriptor = serializer<GlassrackRoute.Files>().descriptor
        assertEquals(listOf("selectedServerId"), (0 until descriptor.elementsCount).map(descriptor::getElementName))
        assertFalse(encoded.contains("path", ignoreCase = true))
    }

    @Test
    fun backClearsFilesNodeBeforeLeavingTheDestination() {
        val backStack = mutableListOf<NavKey>(GlassrackRoute.Overview)
        backStack.navigateTo(GlassrackRoute.Files())
        backStack.selectFilesNode("mint-repro")

        assertEquals(
            listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Files(), GlassrackRoute.Files("mint-repro")),
            backStack,
        )

        assertTrue(backStack.popForBack())
        assertEquals(listOf<NavKey>(GlassrackRoute.Overview, GlassrackRoute.Files()), backStack)
        assertTrue(backStack.popForBack())
        assertEquals(listOf<NavKey>(GlassrackRoute.Overview), backStack)
        assertFalse(backStack.popForBack())
    }

    private fun testServer(id: String) = Server(
        id = id,
        name = id,
        primaryHost = "$id.local",
    )
}
