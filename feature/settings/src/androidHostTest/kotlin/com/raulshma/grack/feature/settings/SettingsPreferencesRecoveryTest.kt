package com.raulshma.grack.feature.settings

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.NotificationGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.PlatformSshClient
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class SettingsPreferencesRecoveryTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val preferencesKey = stringPreferencesKey("user_preferences_json")
    private val unrelatedKey = stringPreferencesKey("unrelated_preference")

    private class RecordingPreferencesDataStore(
        private val delegate: DataStore<Preferences>,
    ) : DataStore<Preferences> {
        var writeAttempts = 0
            private set
        var failWrites = false
        var writeGate: CompletableDeferred<Unit>? = null

        override val data: Flow<Preferences> = delegate.data

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            writeAttempts++
            writeGate?.await()
            if (failWrites) throw IOException("disk full")
            return delegate.updateData(transform)
        }
    }

    private data class Harness(
        val repository: GlassrackRepository,
        val viewModel: SettingsViewModel,
        val preferencesDataStore: RecordingPreferencesDataStore,
    )

    private suspend fun TestScope.withHarness(
        raw: String = "{not-json",
        block: suspend (Harness) -> Unit,
    ) {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val queryContext = coroutineContext.minusKey(Job)
        val preferencesFile = File(requireNotNull(System.getProperty("java.io.tmpdir")))
            .resolve("grack-settings-recovery-${UUID.randomUUID()}.preferences_pb")
        val database = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .setQueryCoroutineContext(queryContext)
            .build()
        val dataStoreScope = CoroutineScope(queryContext + SupervisorJob())
        val delegate = PreferenceDataStoreFactory.createWithPath(
            scope = dataStoreScope,
            produceFile = { preferencesFile.absolutePath.toPath() },
        )
        val recordingDataStore = RecordingPreferencesDataStore(delegate)
        val vault = SecureVault(context)
        val viewModelStore = ViewModelStore()
        var controller: HomelabController? = null
        var collector: Job? = null
        try {
            delegate.edit { preferences ->
                preferences[preferencesKey] = raw
                preferences[unrelatedKey] = "preserved"
            }
            val repository = GlassrackRepository(
                db = database,
                vault = vault,
                preferencesStore = PreferencesStore(recordingDataStore),
            )
            // No servers are seeded, so the real transport is constructed but never opens a socket.
            val activeController = HomelabController(
                repository = repository,
                sshClient = PlatformSshClient(vault, repository),
                backgroundDispatcher = coroutineContext + SupervisorJob(),
            )
            controller = activeController
            val viewModel = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        SettingsViewModel(
                            repository = repository,
                            controller = activeController,
                            notificationGate = NotificationGate(context),
                            canAuthenticate = { false },
                            authenticate = { _, _ -> false },
                        ) as T
                },
            )[SettingsViewModel::class.java]
            collector = launch { viewModel.uiState.collect { } }
            testScheduler.runCurrent()
            block(Harness(repository, viewModel, recordingDataStore))
        } finally {
            collector?.cancel()
            controller?.stop()
            viewModelStore.clear()
            dataStoreScope.cancel()
            database.close()
            preferencesFile.delete()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun malformedPreferencesAreExposedAndRecoveryIsIdempotent() = runTest {
        withHarness { harness ->
            val issue = assertNotNull(harness.viewModel.uiState.value.preferencesReadIssue)
            assertEquals(harness.repository.preferencesReadIssue.value, issue)
            assertEquals(UserPreferences(), harness.viewModel.uiState.value.preferences)

            val writeGate = CompletableDeferred<Unit>()
            harness.preferencesDataStore.writeGate = writeGate
            harness.viewModel.recoverPreferencesWithDefaults()
            harness.viewModel.recoverPreferencesWithDefaults()
            assertEquals(1, harness.preferencesDataStore.writeAttempts)

            writeGate.complete(Unit)
            testScheduler.runCurrent()

            assertNull(harness.viewModel.uiState.value.preferencesReadIssue)
            assertEquals("Damaged settings were reset to defaults", harness.viewModel.uiState.value.statusMessage)
            assertEquals(UserPreferences(), harness.repository.preferences.first())
            assertEquals("preserved", harness.preferencesDataStore.data.first()[unrelatedKey])

            // A stale click after success must not overwrite preferences changed since recovery.
            harness.viewModel.recoverPreferencesWithDefaults()
            testScheduler.runCurrent()
            assertEquals(1, harness.preferencesDataStore.writeAttempts)
        }
    }

    @Test
    fun recoveryFailureIsReportedAndCanBeRetried() = runTest {
        withHarness { harness ->
            harness.preferencesDataStore.failWrites = true
            harness.viewModel.recoverPreferencesWithDefaults()
            testScheduler.runCurrent()

            assertEquals("Could not reset settings: disk full", harness.viewModel.uiState.value.statusMessage)
            assertNotNull(harness.viewModel.uiState.value.preferencesReadIssue)
            assertEquals("{not-json", harness.preferencesDataStore.data.first()[preferencesKey])
            assertEquals(1, harness.preferencesDataStore.writeAttempts)

            harness.preferencesDataStore.failWrites = false
            harness.viewModel.recoverPreferencesWithDefaults()
            testScheduler.runCurrent()

            assertEquals("Damaged settings were reset to defaults", harness.viewModel.uiState.value.statusMessage)
            assertNull(harness.viewModel.uiState.value.preferencesReadIssue)
            assertEquals(UserPreferences(), harness.repository.preferences.first())
            assertEquals(2, harness.preferencesDataStore.writeAttempts)
        }
    }

    @Test
    fun recoveryBannerRequiresConfirmationBeforeReplacingPreferences() = runTest {
        withHarness { harness ->
            val context = ApplicationProvider.getApplicationContext<Context>()
            composeTestRule.setContent {
                val state by harness.viewModel.uiState.collectAsState()
                GlassrackTheme(state.preferences) {
                    SettingsScreen(
                        viewModel = harness.viewModel,
                        biometricGate = BiometricGate(context),
                    )
                }
            }
            composeTestRule.waitForIdle()
            testScheduler.runCurrent()

            val issue = assertNotNull(harness.viewModel.uiState.value.preferencesReadIssue)
            repeat(8) {
                if (composeTestRule.onAllNodesWithText("Reset damaged settings")
                    .fetchSemanticsNodes().isNotEmpty()
                ) {
                    return@repeat
                }
                composeTestRule.onRoot().performTouchInput { swipeUp() }
                composeTestRule.waitForIdle()
            }
            composeTestRule.onNodeWithText("Reset damaged settings").performScrollTo()
            composeTestRule.onNode(
                hasContentDescription("Retryable failure: ${issue.message}", substring = true),
            ).assertIsDisplayed()
            composeTestRule.onNodeWithText("Reset damaged settings").performClick()
            composeTestRule.onNodeWithText("Reset damaged settings?").assertIsDisplayed()
            assertEquals(0, harness.preferencesDataStore.writeAttempts)
            assertEquals("{not-json", harness.preferencesDataStore.data.first()[preferencesKey])

            composeTestRule.onNodeWithText("Cancel").performClick()
            composeTestRule.onNodeWithText("Reset damaged settings").performClick()
            composeTestRule.onNode(hasText("Hold: Confirm") and hasClickAction())
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            testScheduler.runCurrent()

            assertEquals(1, harness.preferencesDataStore.writeAttempts)
            assertNull(harness.viewModel.uiState.value.preferencesReadIssue)
            assertEquals(UserPreferences(), harness.repository.preferences.first())
            assertEquals("Damaged settings were reset to defaults", harness.viewModel.uiState.value.statusMessage)
            composeTestRule.onNodeWithContentDescription("Retryable failure: ${issue.message}", substring = true)
                .assertDoesNotExist()
        }
    }
}
