package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale

private val Context.bixbyDataStore: DataStore<Preferences> by preferencesDataStore(name = "bixby_settings")

enum class BixbyLanguage(
    val code: String,
    val displayName: String,
    val nativeLabel: String,
    val locale: Locale
) {
    ENGLISH("en-US", "English", "English (US/IN)", Locale.US),
    HINDI("hi-IN", "Hindi", "हिन्दी (Hindi)", Locale.forLanguageTag("hi-IN"));

    companion object {
        fun fromCode(code: String?): BixbyLanguage =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

data class BixbySettings(
    val wakeWordEnabled: Boolean = true,
    val backgroundServiceEnabled: Boolean = false,
    val language: BixbyLanguage = BixbyLanguage.ENGLISH,
    val voiceSpeed: Float = 1.0f,
    val selectedVoiceName: String? = null,
    val liveVoiceMode: Boolean = false,
    val speakResponsesAloud: Boolean = true,
    val wakeThreshold: Float = 0.55f,
    val vadGateEnabled: Boolean = true
)

class BixbyPreferencesRepository(private val context: Context) {

    private object Keys {
        val WAKE_WORD_ENABLED = booleanPreferencesKey("wake_word_enabled")
        val BACKGROUND_SERVICE_ENABLED = booleanPreferencesKey("background_service_enabled")
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val VOICE_SPEED = floatPreferencesKey("voice_speed")
        val SELECTED_VOICE_NAME = stringPreferencesKey("selected_voice_name")
        val LIVE_VOICE_MODE = booleanPreferencesKey("live_voice_mode")
        val SPEAK_RESPONSES_ALOUD = booleanPreferencesKey("speak_responses_aloud")
        val WAKE_THRESHOLD = floatPreferencesKey("wake_threshold")
        val VAD_GATE_ENABLED = booleanPreferencesKey("vad_gate_enabled")
    }

    val settingsFlow: Flow<BixbySettings> = context.bixbyDataStore.data.map { prefs ->
        BixbySettings(
            wakeWordEnabled = prefs[Keys.WAKE_WORD_ENABLED] ?: true,
            backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE_ENABLED] ?: false,
            language = BixbyLanguage.fromCode(prefs[Keys.LANGUAGE_CODE]),
            voiceSpeed = (prefs[Keys.VOICE_SPEED] ?: 1.0f).coerceIn(0.6f, 1.8f),
            selectedVoiceName = prefs[Keys.SELECTED_VOICE_NAME],
            liveVoiceMode = prefs[Keys.LIVE_VOICE_MODE] ?: false,
            speakResponsesAloud = prefs[Keys.SPEAK_RESPONSES_ALOUD] ?: true,
            wakeThreshold = (prefs[Keys.WAKE_THRESHOLD] ?: 0.55f).coerceIn(0.30f, 0.90f),
            vadGateEnabled = prefs[Keys.VAD_GATE_ENABLED] ?: true
        )
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        context.bixbyDataStore.edit { it[Keys.WAKE_WORD_ENABLED] = enabled }
    }

    suspend fun setBackgroundServiceEnabled(enabled: Boolean) {
        context.bixbyDataStore.edit { it[Keys.BACKGROUND_SERVICE_ENABLED] = enabled }
    }

    suspend fun setLanguage(language: BixbyLanguage) {
        context.bixbyDataStore.edit { it[Keys.LANGUAGE_CODE] = language.code }
    }

    suspend fun setVoiceSpeed(speed: Float) {
        context.bixbyDataStore.edit { it[Keys.VOICE_SPEED] = speed.coerceIn(0.6f, 1.8f) }
    }

    suspend fun setSelectedVoiceName(voiceName: String?) {
        context.bixbyDataStore.edit {
            if (voiceName.isNullOrBlank()) {
                it.remove(Keys.SELECTED_VOICE_NAME)
            } else {
                it[Keys.SELECTED_VOICE_NAME] = voiceName
            }
        }
    }

    suspend fun setLiveVoiceMode(enabled: Boolean) {
        context.bixbyDataStore.edit { it[Keys.LIVE_VOICE_MODE] = enabled }
    }

    suspend fun setSpeakResponsesAloud(enabled: Boolean) {
        context.bixbyDataStore.edit { it[Keys.SPEAK_RESPONSES_ALOUD] = enabled }
    }

    suspend fun setWakeThreshold(threshold: Float) {
        context.bixbyDataStore.edit { it[Keys.WAKE_THRESHOLD] = threshold.coerceIn(0.30f, 0.90f) }
    }

    suspend fun setVadGateEnabled(enabled: Boolean) {
        context.bixbyDataStore.edit { it[Keys.VAD_GATE_ENABLED] = enabled }
    }
}
