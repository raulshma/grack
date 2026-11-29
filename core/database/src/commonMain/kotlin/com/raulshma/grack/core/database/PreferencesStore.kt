package com.raulshma.grack.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

expect fun createPreferencesDataStore(platformContext: DatabasePlatformContext): DataStore<Preferences>

data class PreferencesReadIssue(
    val detectedAtEpochMs: Long,
    val message: String = "Saved settings could not be read. Default settings are active until the damaged data is reset.",
)

class PreferencesStore(private val dataStore: DataStore<Preferences>) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val prefsKey = stringPreferencesKey("user_preferences_json")
    private val _readIssue = MutableStateFlow<PreferencesReadIssue?>(null)
    val readIssue: StateFlow<PreferencesReadIssue?> = _readIssue.asStateFlow()

    val preferences: Flow<UserPreferences> = dataStore.data.map { prefs ->
        val raw = prefs[prefsKey]
        when {
            raw.isNullOrBlank() -> {
                _readIssue.value = null
                UserPreferences()
            }
            else -> {
                try {
                    json.decodeFromString<UserPreferences>(raw).also { _readIssue.value = null }
                } catch (t: IllegalArgumentException) {
                    _readIssue.value = PreferencesReadIssue(currentTimeEpochMs())
                    UserPreferences()
                }
            }
        }
    }

    suspend fun current(): UserPreferences = preferences.first()

    suspend fun recoverWithDefaults() {
        dataStore.edit { prefs ->
            prefs[prefsKey] = json.encodeToString(UserPreferences())
        }
        _readIssue.value = null
    }

    suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        dataStore.edit { prefs ->
            val currentVal = prefs[prefsKey]?.let {
                runCatching { json.decodeFromString<UserPreferences>(it) }.getOrNull()
            } ?: UserPreferences()
            val updated = transform(currentVal)
            prefs[prefsKey] = json.encodeToString(updated)
        }
    }
}
