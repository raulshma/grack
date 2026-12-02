package com.raulshma.grack.feature.servers

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.DiskMount
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w392dp-h851dp-xxhdpi")
class ServersUiLayoutTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val server = Server(
        id = "srv-1",
        name = "Docker-Test-Node",
        groupTag = "Homelab",
        primaryHost = "192.168.1.201",
        port = 2222,
        username = "tester",
        macAddress = "AA:BB:CC:DD:EE:FF",
    )

    private val metric = MetricSnapshot(
        serverId = server.id,
        timestampEpochMs = 2_000L,
        cpuPct = 24f,
        memUsedBytes = 9_300_000_000L,
        memTotalBytes = 15_400_000_000L,
        load1m = 1.39f,
        uptimeSec = 277_200L,
        latencyMs = 135,
        disks = listOf(
            DiskMount(
                filesystem = "/dev/sda1",
                mountPoint = "/",
                usedBytes = 164_000_000_000L,
                totalBytes = 269_700_000_000L,
                usedPercent = 61,
            ),
        ),
    )

    private val runtime = ServerRuntimeState(
        server = server,
        health = ServerHealth.ONLINE,
        latestMetric = metric,
        history = persistentListOf(
            metric.copy(timestampEpochMs = 1_000L, cpuPct = 18f),
            metric,
        ),
    )

    @Test
    fun inventoryControlsShareOneRowAndNodeCardDisplaysInlineTelemetry() {
        var selectedIds by mutableStateOf(emptySet<String>())
        var pinnedIds by mutableStateOf(emptyList<String>())
        var openedNodeId: String? = null

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences(pinnedServerIds = pinnedIds)) {
                ServersInventoryPane(
                    state = ServersUiState(
                        servers = listOf(runtime),
                        nodeFreshness = mapOf(
                            server.id to NodeFreshnessState(
                                status = NodeFreshness.LIVE,
                                lastSampleEpochMs = 2_000L,
                                ageMs = 0L,
                                health = ServerHealth.ONLINE,
                            ),
                        ),
                        preferences = UserPreferences(pinnedServerIds = pinnedIds),
                        selectedNodeIds = selectedIds,
                    ),
                    selectedId = null,
                    onSearch = {},
                    onTag = {},
                    onClearFilters = {},
                    onSort = {},
                    onSortDirection = {},
                    onSelect = { openedNodeId = it },
                    onAddClick = {},
                    onOpenDrawer = {},
                    isRefreshing = false,
                    onRefresh = {},
                    onTogglePinned = { id ->
                        pinnedIds = if (id in pinnedIds) pinnedIds - id else pinnedIds + id
                    },
                    onToggleSelected = { id ->
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    },
                    onBulkAction = {},
                    onClearSelection = { selectedIds = emptySet() },
                    onApplyView = {},
                    onSaveView = {},
                    onDeleteView = {},
                    onSetFilter = { _, _ -> },
                    onOpenAllTunnels = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        composeTestRule.waitForIdle()

        // Sort, Filters, Views, and Select nodes all live on the same unified control bar.
        val sortTop = composeTestRule.onNodeWithText("Sort · Custom").getBoundsInRoot().top
        val filtersTop = composeTestRule.onNodeWithTag("inventory-filters-open").getBoundsInRoot().top
        val viewsTop = composeTestRule.onNodeWithText("Views").getBoundsInRoot().top
        val selectTop = composeTestRule.onNodeWithText("Select nodes").getBoundsInRoot().top
        assertTrue(abs(sortTop.value - filtersTop.value) < 4f, "Sort and Filters should align on one row")
        assertTrue(abs(filtersTop.value - viewsTop.value) < 4f, "Filters and Views should align on one row")
        assertTrue(abs(viewsTop.value - selectTop.value) < 4f, "Views and Select nodes should align on one row")

        // Inline telemetry pills are immediately visible on the node card.
        composeTestRule.onNodeWithText("Docker-Test-Node").assertIsDisplayed()
        composeTestRule.onNodeWithText("135 ms").assertIsDisplayed()
        composeTestRule.onNodeWithText("CPU 24%").assertIsDisplayed()
        composeTestRule.onNodeWithText("RAM 60%").assertIsDisplayed()
        composeTestRule.onNodeWithText("Disk 61%").assertIsDisplayed()

        // Pinning and selection controls work without losing any functionality.
        composeTestRule.onNodeWithTag("inventory-pin-srv-1").performClick()
        composeTestRule.runOnIdle { assertEquals(listOf("srv-1"), pinnedIds) }

        composeTestRule.onNodeWithText("Select nodes").performClick()
        composeTestRule.onNodeWithTag("inventory-select-srv-1").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("bulk-action-bar").assertIsDisplayed()
        composeTestRule.runOnIdle { assertEquals(setOf("srv-1"), selectedIds) }

        composeTestRule.onNodeWithText("Done (1)").performClick()
        composeTestRule.onNodeWithText("Docker-Test-Node").performClick()
        composeTestRule.runOnIdle { assertEquals("srv-1", openedNodeId) }
    }

    @Test
    fun detailHeroActionsFitOnASingleRowOnPhoneWidth() {
        val fired = mutableListOf<String>()
        val actions = listOf(
            HeroActionItem("SSH", Icons.Rounded.Terminal, isPrimaryInHero = true) { fired += "SSH" },
            HeroActionItem("Poll", Icons.Rounded.Refresh) { fired += "Poll" },
            HeroActionItem("Actions", Icons.Rounded.MoreVert) { fired += "Actions" },
            HeroActionItem("Reconnect", Icons.Rounded.RestartAlt, showInHero = false) { fired += "Reconnect" },
            HeroActionItem("Wake", Icons.Rounded.Bolt, showInHero = false) { fired += "Wake" },
            HeroActionItem("Edit", Icons.Rounded.Edit, iconOnlyInHero = true) { fired += "Edit" },
            HeroActionItem("Delete", Icons.Rounded.Delete, isDestructive = true, iconOnlyInHero = true) { fired += "Delete" },
        )

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                HeroActionPillRow(
                    actions = actions,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    enabled = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                )
            }
        }
        composeTestRule.waitForIdle()

        val sshTop = composeTestRule.onNodeWithText("SSH").getBoundsInRoot().top
        val deleteTop = composeTestRule.onNodeWithContentDescription("Delete").getBoundsInRoot().top
        assertTrue(abs(sshTop.value - deleteTop.value) < 4f, "Visible hero actions should stay on one row (ssh=$sshTop, delete=$deleteTop)")

        composeTestRule.onNodeWithText("SSH").performClick()
        composeTestRule.onNodeWithContentDescription("Edit").performClick()
        composeTestRule.onNodeWithContentDescription("Delete").performClick()
        composeTestRule.runOnIdle { assertEquals(listOf("SSH", "Edit", "Delete"), fired) }
    }

    @Test
    fun overviewStatTileSupportsCompactProgressLayout() {
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    OverviewStatTile(
                        label = "CPU",
                        value = "24%",
                        subtitle = "Load 1.39",
                        icon = Icons.Rounded.Speed,
                        badgeShape = ExpressiveBadgeShape.Cookie9Sided,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        progress = 0.24f,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("CPU").assertIsDisplayed()
        composeTestRule.onNodeWithText("24%").assertIsDisplayed()
        composeTestRule.onNodeWithText("Load 1.39").assertIsDisplayed()
        val height = composeTestRule.onNodeWithText("Load 1.39").getBoundsInRoot().bottom
        assertTrue(height < 110.dp, "Compact stat tile should stay under 110dp from root top, was $height")
    }
}
