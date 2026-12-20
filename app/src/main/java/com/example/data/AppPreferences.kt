package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.media.QualityPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "sawt_stick_prefs")

data class UserSettings(
    val defaultDurationSec: Int = 5,
    val smartAutoSelect: Boolean = true,
    val roundedStickerBorder: Boolean = true,
    val defaultQuality: QualityPreset = QualityPreset.BALANCED,
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val DEFAULT_DURATION_SEC = intPreferencesKey("default_duration_sec")
        val SMART_AUTO_SELECT = booleanPreferencesKey("smart_auto_select")
        val ROUNDED_BORDER = booleanPreferencesKey("rounded_border")
        val QUALITY_PRESET = stringPreferencesKey("quality_preset")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val qualityName = prefs[Keys.QUALITY_PRESET]
        UserSettings(
            defaultDurationSec = (prefs[Keys.DEFAULT_DURATION_SEC] ?: 5).coerceIn(3, 10),
            smartAutoSelect = prefs[Keys.SMART_AUTO_SELECT] ?: true,
            roundedStickerBorder = prefs[Keys.ROUNDED_BORDER] ?: true,
            defaultQuality = QualityPreset.entries.find { it.name == qualityName }
                ?: QualityPreset.BALANCED,
        )
    }

    suspend fun setDefaultDurationSec(seconds: Int) {
        context.dataStore.edit { it[Keys.DEFAULT_DURATION_SEC] = seconds.coerceIn(3, 10) }
    }

    suspend fun setSmartAutoSelect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SMART_AUTO_SELECT] = enabled }
    }

    suspend fun setRoundedStickerBorder(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ROUNDED_BORDER] = enabled }
    }

    suspend fun setDefaultQuality(preset: QualityPreset) {
        context.dataStore.edit { it[Keys.QUALITY_PRESET] = preset.name }
    }
}
