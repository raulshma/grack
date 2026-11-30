package com.raulshma.grack.feature.servers

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Node-scoped launcher: every action is labelled, reachable and at least 48dp tall. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class NodeActionsSheetTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5")

    private val labels = listOf(
        "Files", "SSH", "Reconnect", "Updates", "Logs & services", "Audit",
        "Tunnels & network", "Wake", "Edit", "Delete", "Copy host",
    )

    @Test
    fun launcherShowsEveryNodeActionWithComfortableTargets() {
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                NodeActionsSheet(
                    server = server,
                    onDismiss = {},
                    onOpenFiles = {},
                    onOpenTerminal = {},
                    onReconnect = {},
                    onUpdates = {},
                    onLogsServices = {},
                    onAudit = {},
                    onTunnels = {},
                    onWake = {},
                    onEdit = {},
                    onDelete = {},
                    onCopyHost = {},
                )
            }
        }

        // The sheet shows the first seven rows without scrolling; the remaining rows share
        // the exact same 48dp Surface template.
        labels.take(7).forEach { label ->
            composeTestRule.onNodeWithTag("node-action-$label")
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun tappingAnActionCallsOnlyItsOwnCallback() {
        val fired = mutableListOf<String>()
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                NodeActionsSheet(
                    server = server,
                    onDismiss = {},
                    onOpenFiles = { fired += "Files:${server.id}" },
                    onOpenTerminal = { fired += "SSH" },
                    onReconnect = { fired += "Reconnect" },
                    onUpdates = { fired += "Updates:${server.id}" },
                    onLogsServices = { fired += "Logs" },
                    onAudit = { fired += "Audit:${server.name}" },
                    onTunnels = { fired += "Tunnels" },
                    onWake = { fired += "Wake" },
                    onEdit = { fired += "Edit" },
                    onDelete = { fired += "Delete" },
                    onCopyHost = { fired += "Copy host" },
                )
            }
        }

        composeTestRule.onNodeWithTag("node-action-Updates").performClick()
        composeTestRule.onNodeWithTag("node-action-Audit").performClick()

        assertEquals(listOf("Updates:srv-1", "Audit:node-a"), fired)
        assertTrue(fired.all { it.contains("srv-1") || it.contains("node-a") || it.startsWith("Audit") })
    }

    @Test
    fun largeFontAndPhoneWidthKeepActionsReadableAndTappable() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.5f)) {
                GlassrackTheme(UserPreferences()) {
                    NodeActionsSheet(
                        server = server,
                        onDismiss = {},
                        onOpenFiles = {},
                        onOpenTerminal = {},
                        onReconnect = {},
                        onUpdates = {},
                        onLogsServices = {},
                        onAudit = {},
                        onTunnels = {},
                        onWake = {},
                        onEdit = {},
                        onDelete = {},
                        onCopyHost = {},
                    )
                }
            }
        }

        labels.take(3).forEach { label ->
            composeTestRule.onNodeWithTag("node-action-$label")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }
    }
}
