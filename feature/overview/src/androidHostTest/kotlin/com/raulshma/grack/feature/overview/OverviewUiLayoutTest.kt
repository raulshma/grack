package com.raulshma.grack.feature.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.DistroFamily
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.OsPackageUpdate
import com.raulshma.grack.core.model.OsScanStatus
import com.raulshma.grack.core.model.OsUpdateSection
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.NodeFreshness
import com.raulshma.grack.core.ssh.NodeFreshnessState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w392dp-h851dp-xxhdpi")
class OverviewUiLayoutTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleServer = Server(
        id = "srv-1",
        name = "Docker-Test-Node",
        primaryHost = "192.168.1.201",
    )

    private val sampleServers = mapOf(
        sampleServer.id to ServerRuntimeState(
            server = sampleServer,
            health = ServerHealth.ONLINE,
            latestMetric = MetricSnapshot(
                serverId = sampleServer.id,
                timestampEpochMs = 1_000L,
                cpuPct = 24f,
                latencyMs = 135,
            ),
        ),
    )

    private val sampleFreshness = mapOf(
        sampleServer.id to NodeFreshnessState(
            status = NodeFreshness.LIVE,
            lastSampleEpochMs = 1_000L,
            ageMs = 0L,
            health = ServerHealth.ONLINE,
        ),
    )

    @Test
    fun heroUpdatesAndEmptyDashboardFitComfortablyAboveFold() {
        var pollClicks = 0
        var sshClicks = 0
        var scanClicks = 0
        var addTileClicks = 0

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ClusterHeroCard(
                        servers = sampleServers,
                        onlineCount = 1,
                        offlineCount = 0,
                        attentionCount = 0,
                        alertCount = 0,
                        freshnessSummary = summarizeClusterFreshness(sampleServers, sampleFreshness),
                        isPolling = false,
                        onPollCluster = { pollClicks++ },
                        onQuickSsh = { sshClicks++ },
                    )
                    UpdatesCard(
                        state = UpdatesUiState(
                            servers = listOf(sampleServer),
                            reports = mapOf(sampleServer.id to NodeUpdateReport(scannedAtEpochMs = 0L)),
                        ),
                        onScanNow = { scanClicks++ },
                        onOpenSheet = {},
                    )
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Dashboard,
                        title = "Build This Dashboard",
                        description = "Pin live gauges, Raspberry Pi health tiles, or container controls to this view.",
                        actionLabel = "Add Dashboard Tile",
                        onAction = { addTileClicks++ },
                        compact = true,
                        modifier = Modifier.testTag("empty-dashboard-card"),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Cluster Healthy").assertIsDisplayed()
        composeTestRule.onNodeWithText("Not scanned yet · 1 node").assertIsDisplayed()
        composeTestRule.onNodeWithText("Add Dashboard Tile").assertIsDisplayed()

        // The entire stack leaves room below for top bar + floating nav bar on a 851dp phone.
        val emptyCardBottom = composeTestRule.onNodeWithTag("empty-dashboard-card").getBoundsInRoot().bottom
        assertTrue(emptyCardBottom < 560.dp, "Expected compact overview stack bottom < 560dp, was $emptyCardBottom")

        composeTestRule.onNodeWithText("Poll Cluster").performClick()
        composeTestRule.onNodeWithText("Quick SSH").performClick()
        composeTestRule.onNodeWithText("Scan now").performClick()
        composeTestRule.onNodeWithText("Add Dashboard Tile").performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, pollClicks)
            assertEquals(1, sshClicks)
            assertEquals(1, scanClicks)
            assertEquals(1, addTileClicks)
        }
    }

    @Test
    fun updatesCardExpandsNodeRowsWhenUpdatesAreFound() {
        val reportWithUpdates = NodeUpdateReport(
            scannedAtEpochMs = 2_000L,
            os = OsUpdateSection(
                family = DistroFamily.DEBIAN,
                status = OsScanStatus.OK,
                packages = listOf(OsPackageUpdate("curl"), OsPackageUpdate("openssl")),
            ),
            rebootRecommended = true,
        )

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                UpdatesCard(
                    state = UpdatesUiState(
                        servers = listOf(sampleServer),
                        reports = mapOf(sampleServer.id to reportWithUpdates),
                        rebootRecommended = mapOf(sampleServer.id to true),
                    ),
                    onScanNow = {},
                    onOpenSheet = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("2 OS · 0 containers").assertIsDisplayed()
        composeTestRule.onNodeWithText("Docker-Test-Node").assertIsDisplayed()
        composeTestRule.onNodeWithText("Reboot recommended").assertIsDisplayed()
    }
}
