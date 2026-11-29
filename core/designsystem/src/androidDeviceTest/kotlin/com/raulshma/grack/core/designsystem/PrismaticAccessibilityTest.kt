package com.raulshma.grack.core.designsystem

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.UserPreferences
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrismaticAccessibilityTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun statusBeaconExposesEveryHealthAsText() {
        val health = mutableStateOf(ServerHealth.ONLINE)

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences(useExpressiveMotion = false)) {
                StatusBeacon(health = health.value)
            }
        }

        val labels = mapOf(
            ServerHealth.ONLINE to "Online",
            ServerHealth.WARNING to "Warning",
            ServerHealth.OFFLINE to "Offline",
            ServerHealth.CONNECTING to "Connecting",
            ServerHealth.UNKNOWN to "Unknown",
        )
        labels.forEach { (value, label) ->
            composeTestRule.runOnIdle { health.value = value }
            composeTestRule.onNodeWithContentDescription(label).assertExists()
        }
    }

    @Test
    fun reducedMotionTokensFollowExpressiveMotionPreference() {
        var useExpressiveMotion by mutableStateOf(false)
        var observedReduceMotion: Boolean? = null

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences(useExpressiveMotion = useExpressiveMotion)) {
                SideEffect {
                    observedReduceMotion = LocalGlassrackDesign.current.reduceMotion
                }
            }
        }

        composeTestRule.runOnIdle { assertTrue(observedReduceMotion == true) }
        composeTestRule.runOnIdle { useExpressiveMotion = true }
        composeTestRule.runOnIdle { assertFalse(observedReduceMotion == true) }
    }

    @Test
    fun searchFieldHasLabelLargeFontHeightAndAccessibleClearTarget() {
        var query by mutableStateOf("node-a")

        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 3f)) {
                GlassrackTheme(UserPreferences(useExpressiveMotion = false)) {
                    ExpressiveSearchField(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = "Search nodes",
                        modifier = Modifier.testTag("search-field"),
                    )
                }
            }
        }

        composeTestRule.onNode(
            hasSetTextAction() and hasContentDescription("Search nodes"),
        ).assertExists()
        composeTestRule.onNodeWithTag("search-field").assertHeightIsAtLeast(60.dp)
        composeTestRule.onNodeWithContentDescription("Clear search")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.runOnIdle { assertEquals("", query) }
    }

    @Test
    fun holdToConfirmSupportsAccessibilityClickEnterAndSpace() {
        var confirmations = 0

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences(useExpressiveMotion = false)) {
                HoldToConfirmPill(
                    label = "Restart",
                    onConfirmed = { confirmations++ },
                )
            }
        }

        val button = composeTestRule.onNode(hasText("Hold: Restart") and hasClickAction())
        button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        button.performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.runOnIdle { assertEquals(1, confirmations) }

        button.performSemanticsAction(SemanticsActions.RequestFocus)
        button.performKeyInput { pressKey(Key.Enter) }
        composeTestRule.runOnIdle { assertEquals(2, confirmations) }

        button.performSemanticsAction(SemanticsActions.RequestFocus)
        button.performKeyInput { pressKey(Key.Spacebar) }
        composeTestRule.runOnIdle { assertEquals(3, confirmations) }
    }

    @Test
    fun feedbackBannerAnnouncesActionsAndBothProgressModes() {
        var retries = 0
        var audits = 0
        var feedback by mutableStateOf(
            OperationFeedback(
                kind = OperationFeedbackKind.RETRYABLE_FAILURE,
                message = "Node unavailable",
                retry = OperationAction("Retry") { retries++ },
                audit = OperationAction("Audit") { audits++ },
            ),
        )

        composeTestRule.setContent {
            GlassrackTheme(UserPreferences(useExpressiveMotion = false)) {
                OperationFeedbackBanner(feedback = feedback)
            }
        }

        composeTestRule.onNodeWithContentDescription("Retryable failure: Node unavailable")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.onNodeWithText("Audit").performClick()
        composeTestRule.runOnIdle {
            assertEquals(1, retries)
            assertEquals(1, audits)
        }

        composeTestRule.runOnIdle {
            feedback = OperationFeedback(OperationFeedbackKind.LOADING, "Reconnecting")
        }
        composeTestRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo.Indeterminate,
            ),
        ).assertExists()

        composeTestRule.runOnIdle { feedback = feedback.copy(progress = 0.4f) }
        composeTestRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                ProgressBarRangeInfo(current = 0.4f, range = 0f..1f),
            ),
        ).assertExists()
    }
}
