package com.example.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.data.local.BixbyLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class TtsVoiceOption(
    val name: String,
    val localeDisplay: String,
    val languageTag: String,
    val isNetworkRequired: Boolean
)

class BixbyTtsManager(context: Context) {

    private var tts: TextToSpeech? = null
    private var isReady = false
    private var currentLanguage: BixbyLanguage = BixbyLanguage.ENGLISH
    private var currentSpeed: Float = 1.0f
    private var currentVoiceName: String? = null
    private var onSpeechFinishedCallback: (() -> Unit)? = null

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    private val _ttsError = MutableStateFlow<String?>(null)
    val ttsError: StateFlow<String?> = _ttsError.asStateFlow()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                isReady = true
                _ttsError.value = null
                attachProgressListener()
                applyConfiguration()
                refreshAvailableVoices()
            } else {
                isReady = false
                _ttsError.value = "Text-to-Speech engine unavailable on this device (status=$status)."
                Log.e(TAG, "TextToSpeech init failed with status=$status")
            }
        }
    }

    private fun attachProgressListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _isSpeaking.value = true
            }

            override fun onDone(utteranceId: String?) {
                _isSpeaking.value = false
                onSpeechFinishedCallback?.invoke()
                onSpeechFinishedCallback = null
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _isSpeaking.value = false
                onSpeechFinishedCallback = null
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _isSpeaking.value = false
                onSpeechFinishedCallback = null
                Log.w(TAG, "TTS utterance error code=$errorCode")
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                _isSpeaking.value = false
                onSpeechFinishedCallback = null
            }
        })
    }

    fun updateSettings(
        language: BixbyLanguage,
        speed: Float,
        voiceName: String?
    ) {
        currentLanguage = language
        currentSpeed = speed.coerceIn(0.6f, 1.8f)
        currentVoiceName = voiceName
        if (isReady) {
            applyConfiguration()
            refreshAvailableVoices()
        }
    }

    private fun applyConfiguration() {
        val engine = tts ?: return
        val targetLocale = currentLanguage.locale
        val langResult = engine.setLanguage(targetLocale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Locale $targetLocale missing or unsupported; falling back to default")
        }
        engine.setSpeechRate(currentSpeed)

        val desiredVoice = currentVoiceName
        if (!desiredVoice.isNullOrBlank()) {
            val match = runCatching {
                engine.voices?.firstOrNull { it.name == desiredVoice }
            }.getOrNull()
            if (match != null) {
                engine.voice = match
            }
        }
    }

    fun refreshAvailableVoices() {
        val engine = tts ?: return
        val rawVoices: Set<Voice> = runCatching { engine.voices }.getOrNull().orEmpty()
        val langPrefix = currentLanguage.locale.language
        val mapped = rawVoices
            .filter { voice ->
                voice.locale.language == langPrefix || voice.locale.language == "en" || voice.locale.language == "hi"
            }
            .sortedWith(
                compareByDescending<Voice> { it.locale.language == langPrefix }
                    .thenBy { it.isNetworkConnectionRequired }
                    .thenBy { it.name }
            )
            .take(24)
            .map { voice ->
                TtsVoiceOption(
                    name = voice.name,
                    localeDisplay = voice.locale.getDisplayName(Locale.getDefault()),
                    languageTag = voice.locale.toLanguageTag(),
                    isNetworkRequired = voice.isNetworkConnectionRequired
                )
            }
        _availableVoices.value = mapped
    }

    fun speak(
        text: String,
        languageOverride: BixbyLanguage? = null,
        onDone: (() -> Unit)? = null
    ) {
        val cleanText = sanitizeForSpeech(text)
        if (cleanText.isBlank()) {
            onDone?.invoke()
            return
        }
        val engine = tts
        if (!isReady || engine == null) {
            onDone?.invoke()
            return
        }

        // Auto-detect Devanagari script to speak Hindi cleanly even when English is selected
        val containsDevanagari = cleanText.any { it in '\u0900'..'\u097F' }
        val effectiveLanguage = when {
            languageOverride != null -> languageOverride
            containsDevanagari -> BixbyLanguage.HINDI
            else -> currentLanguage
        }
        if (effectiveLanguage != currentLanguage || containsDevanagari) {
            engine.setLanguage(effectiveLanguage.locale)
        } else {
            applyConfiguration()
        }

        engine.setSpeechRate(currentSpeed)
        onSpeechFinishedCallback = onDone
        _isSpeaking.value = true
        val utteranceId = UUID.randomUUID().toString()
        engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stop() {
        onSpeechFinishedCallback = null
        runCatching { tts?.stop() }
        _isSpeaking.value = false
    }

    fun shutdown() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        isReady = false
    }

    private fun sanitizeForSpeech(input: String): String {
        return input
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[*_`#>]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "BixbyTtsManager"
    }
}
