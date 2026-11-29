package com.raulshma.grack.core.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.UserPreferences
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class PreferencesStoreRecoveryTest {
    private val prefsKey = stringPreferencesKey("user_preferences_json")

    private suspend fun withStore(
        scope: CoroutineScope,
        raw: String,
        block: suspend (PreferencesStore) -> Unit,
    ) {
        val path = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-prefs-recovery-${UUID.randomUUID()}.preferences_pb")
        val dataScope = CoroutineScope(scope.coroutineContext + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.createWithPath(
            scope = dataScope,
            produceFile = { path.absolutePath.toPath() },
        )
        try {
            dataStore.edit { it[prefsKey] = raw }
            block(PreferencesStore(dataStore))
        } finally {
            dataScope.cancel()
            path.delete()
        }
    }

    @Test
    fun malformedJsonUsesDefaultsAndExposesRecoveryUntilReset() = runTest {
        withStore(this, "{not-json") { store ->
            assertEquals(UserPreferences(), store.current())
            assertNotNull(store.readIssue.value)

            store.recoverWithDefaults()

            assertEquals(UserPreferences(), store.current())
            assertNull(store.readIssue.value)
        }
    }

    @Test
    fun unknownKeysRemainToleratedWithoutReportingCorruption() = runTest {
        withStore(this, """{"themeVariant":"AMOLED_OBSIDIAN","futureSetting":true}""") { store ->
            assertEquals(ThemeVariant.AMOLED_OBSIDIAN, store.current().themeVariant)
            assertNull(store.readIssue.value)
        }
    }
}
