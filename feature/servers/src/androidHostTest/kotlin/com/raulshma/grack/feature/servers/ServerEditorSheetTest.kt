package com.raulshma.grack.feature.servers

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The onboarding sheet must not greet a new user with a wall of red validation errors.
 * It was mounted on a real phone with every field marked invalid before a single tap, and
 * Save/Test were disabled, so the user could not even discover which field to fix first.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w412dp-h915dp-xxhdpi")
class ServerEditorSheetTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val hostError = "Enter a hostname, IPv4 address or IPv6 address without a scheme, port or path"

    private fun mountNewNodeSheet() {
        composeTestRule.setContent {
            GlassrackTheme(UserPreferences()) {
                AddEditServerSheet(
                    initial = Server(id = "new", name = "", primaryHost = "", authType = AuthType.PASSWORD),
                    isNew = true,
                    allServers = emptyList(),
                    sshKeys = emptyList(),
                    sudoSecretServerIds = emptySet(),
                    testStatus = null,
                    isTesting = false,
                    onTest = { _, _ -> },
                    onSave = { _, _, _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun pristineFormShowsNoValidationErrorsAndSubmitIsAvailable() {
        mountNewNodeSheet()

        composeTestRule.onNodeWithText(hostError).assertDoesNotExist()
        composeTestRule.onNodeWithText("Enter the SSH user explicitly; spaces and blank users are not allowed")
            .assertDoesNotExist()
        composeTestRule.onNodeWithText("Save Node").assertIsEnabled()
        composeTestRule.onNodeWithText("Test SSH").assertIsEnabled()
    }

    @Test
    fun pressingSaveRevealsTheRealMissingFields() {
        mountNewNodeSheet()

        composeTestRule.onNodeWithText("Save Node").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(hostError).assertExists()
        composeTestRule.onNodeWithText("Enter a password, or keep an existing stored password")
            .assertExists()
    }
}
