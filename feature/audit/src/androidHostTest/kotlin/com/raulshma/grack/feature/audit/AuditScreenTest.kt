package com.raulshma.grack.feature.audit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.AuditChainVerification
import com.raulshma.grack.core.model.UserPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w412dp-h915dp-xxhdpi")
class AuditScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun mountHero(state: AuditUiState) {
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                Box(Modifier.fillMaxSize()) {
                    AuditVerificationAnnouncement(state.verification)
                    AuditVerificationHero(
                        state = state,
                        onVerify = {},
                        onPrune = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun pendingVerificationDoesNotClaimSuccessOrEnableMutatingActions() {
        mountHero(AuditUiState())

        composeTestRule.onNodeWithText("Verification Pending").assertIsDisplayed()
        composeTestRule.onNodeWithText("Checking the SHA-256 ledger. No integrity result yet.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Chain Verified").assertDoesNotExist()
        composeTestRule.onNodeWithText("Verifying…").assertIsNotEnabled()
        composeTestRule.onNodeWithText("Prune").assertIsNotEnabled()
        composeTestRule.onNodeWithTag(AuditVerificationAnnouncementTag).assertTextEquals("")
    }

    @Test
    fun verifiedStatusWithoutAResultStillRendersAsPending() {
        mountHero(
            AuditUiState(
                verification = AuditVerificationState(
                    status = AuditVerificationStatus.VERIFIED,
                    result = null,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Verification Pending").assertIsDisplayed()
        composeTestRule.onNodeWithText("Chain Verified").assertDoesNotExist()
    }

    @Test
    fun validVerificationRendersSuccessAndAnnouncesCompletion() {
        mountHero(
            AuditUiState(
                verification = AuditVerificationState(
                    status = AuditVerificationStatus.VERIFIED,
                    result = AuditChainVerification(totalEntries = 3, isValid = true),
                    revision = 1,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Chain Verified").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 SHA-256 chained events intact").assertIsDisplayed()
        composeTestRule.onNodeWithText("Verification Pending").assertDoesNotExist()
        composeTestRule.onNodeWithText("Verify").assertIsEnabled()
        composeTestRule.onNodeWithText("Prune").assertIsEnabled()
        val announcement = composeTestRule
            .onNodeWithTag(AuditVerificationAnnouncementTag)
            .assertTextEquals("Audit chain verified. 3 SHA-256 chained events are intact.")
            .fetchSemanticsNode()
        assertEquals(
            androidx.compose.ui.semantics.LiveRegionMode.Polite,
            announcement.config[SemanticsProperties.LiveRegion],
        )
    }

    @Test
    fun invalidVerificationRendersFailureAndAnnouncesTheBrokenEntry() {
        mountHero(
            AuditUiState(
                verification = AuditVerificationState(
                    status = AuditVerificationStatus.FAILED,
                    result = AuditChainVerification(
                        totalEntries = 5,
                        isValid = false,
                        brokenEntryId = "audit-broken",
                    ),
                    revision = 2,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Chain Verification Failed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Hash mismatch at entry audit-broken (5 scanned)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Chain Verified").assertDoesNotExist()
        composeTestRule.onNodeWithText("Verify").assertIsEnabled()
        val announcement = composeTestRule
            .onNodeWithTag(AuditVerificationAnnouncementTag)
            .assertTextEquals("Audit chain verification failed. Hash mismatch at entry audit-broken.")
            .fetchSemanticsNode()
        assertEquals(
            androidx.compose.ui.semantics.LiveRegionMode.Polite,
            announcement.config[SemanticsProperties.LiveRegion],
        )
    }

    @Test
    fun exportMenuLabelsEveryFormatAsTheFullLedger() {
        var selectedFormat: String? = null
        var selectedScope: AuditExportScope? = null
        val expanded = mutableStateOf(true)
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                AuditExportMenu(
                    expanded = expanded.value,
                    currentViewEventCount = 2,
                    onExpandedChange = { expanded.value = it },
                    onExportFormat = { format, scope ->
                        selectedFormat = format
                        selectedScope = scope
                    },
                )
            }
        }

        composeTestRule.onNodeWithText("FULL AUDIT LEDGER").assertIsDisplayed()
        composeTestRule.onNodeWithText("Includes every event. Search and filters are not applied.").assertIsDisplayed()
        composeTestRule.onNodeWithText("Export full ledger as JSON").assertIsDisplayed()
        composeTestRule.onNodeWithText("Export full ledger as CSV").assertIsDisplayed()
        composeTestRule.onNodeWithText("Export full ledger as Markdown").assertIsDisplayed()
        composeTestRule.onNodeWithText("Export full ledger as JSON").performClick()

        assertEquals("json", selectedFormat)
        assertEquals(AuditExportScope.FULL_LEDGER, selectedScope)
        assertEquals("grack-audit-full-ledger", AuditExportContract.FILE_NAME)
        assertFalse(AuditExportContract.menuLabel("csv").contains("filtered", ignoreCase = true))
        assertTrue(AuditExportContract.successMessage("json").contains("full audit ledger"))
    }

    @Test
    fun currentViewExportSectionStatesItsScopeAndDisablesWhenEmpty() {
        var selectedScope: AuditExportScope? = null
        val expanded = mutableStateOf(true)
        val currentViewEventCount = mutableStateOf(3)
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                AuditExportMenu(
                    expanded = expanded.value,
                    currentViewEventCount = currentViewEventCount.value,
                    onExpandedChange = { expanded.value = it },
                    onExportFormat = { _, scope -> selectedScope = scope },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("CURRENT VIEW").assertIsDisplayed()
        composeTestRule.onNodeWithText(
            "Applies the active search, category, outcome, and date range. 3 events in scope.",
        ).assertIsDisplayed()
        composeTestRule.onNodeWithText("Export current view as CSV")
            .assertIsDisplayed()
            .performClick()
        assertEquals(AuditExportScope.CURRENT_VIEW, selectedScope)
        assertTrue(AuditExportContract.FILTERED_FILE_NAME.contains("-filtered"))
        assertTrue(AuditExportContract.filteredSuccessMessage("md", 2).contains("2 filtered audit events"))

        // An empty current view must not offer a misleading empty export.
        expanded.value = true
        currentViewEventCount.value = 0
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(
            "Applies the active search, category, outcome, and date range. " +
                "Nothing to export: no events match.",
        ).assertExists()
        composeTestRule.onNodeWithText("Export current view as CSV").assertIsNotEnabled()
        composeTestRule.onNodeWithText("Export full ledger as CSV").assertIsEnabled()
    }

    @Test
    fun dateRangePillRowSelectsARangeAndTheTimelineHeaderNamesIt() {
        val selected = mutableStateOf(AuditDateRange.ANY)
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                AuditPillRow(
                    options = AuditDateRange.entries,
                    label = { it.label },
                    selectedOption = selected.value,
                    onSelect = { selected.value = it },
                )
            }
        }
        composeTestRule.waitForIdle()

        AuditDateRange.entries.forEach { range ->
            composeTestRule.onNodeWithText(range.label).assertIsDisplayed()
        }
        composeTestRule.onNodeWithText("Any time").assertIsSelected()
        composeTestRule.onNodeWithText("Last 24 hours").assertIsNotSelected()
        composeTestRule.onNodeWithText("Last 24 hours").performClick()
        composeTestRule.waitForIdle()

        assertEquals(AuditDateRange.LAST_24_HOURS, selected.value)
        composeTestRule.onNodeWithText("Last 24 hours").assertIsSelected()
        composeTestRule.onNodeWithText("Any time").assertIsNotSelected()
        assertEquals("Timeline", auditTimelineTitle(AuditDateRange.ANY))
        assertEquals("Timeline · Last 24 hours", auditTimelineTitle(AuditDateRange.LAST_24_HOURS))
    }

    @Test
    fun failedActionFeedbackExposesAWorkingRetry() {
        var retries = 0
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                AuditActionFeedbackCard(
                    feedback = AuditActionFeedback(
                        message = "Could not export the full audit ledger. Try again.",
                        severity = AuditFeedbackSeverity.FAILURE,
                        retryAction = AuditRetryAction.EXPORT,
                    ),
                    onRetry = { retries++ },
                    onDismiss = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(AuditFeedbackCardTag).assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
