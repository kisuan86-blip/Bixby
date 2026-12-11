package com.example.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.local.BixbyLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

enum class WakeEngineBackend(val label: String, val isStrictlyOnDevice: Boolean) {
    OPEN_WAKE_WORD_LITERT("openWakeWord (LiteRT On-Device)", true),
    ANDROID_ON_DEVICE_API31("Android On-Device SpeechRecognizer (Fallback)", true),
    ANDROID_OFFLINE_PREFER("Android Offline SpeechRecognizer (Fallback)", true),
    UNAVAILABLE("No Local Wake Engine Available", false)
}

enum class RecognizerMode {
    STOPPED,
    WAKE_STANDBY,
    COMMAND_CAPTURE
}

sealed interface WakeWordEvent {
    data class WakeDetected(val trailingCommand: String?, val confidence: Float = 1.0f) : WakeWordEvent
    data class CommandRecognized(val text: String) : WakeWordEvent
    data class Error(val message: String, val isPermissionError: Boolean = false) : WakeWordEvent
}

/**
 * Coordinates strictly on-device "Hey Bixby" wake-word detection and command capture.
 *
 * Standby priority:
 *  1. `OpenWakeWordLiteRtEngine` when all 3 `.tflite` model files (`melspectrogram.tflite`,
 *     `embedding_model.tflite`, `hey_bixby.tflite`) are present in assets or imported storage.
 *  2. Android's built-in on-device `SpeechRecognizer` (`createOnDeviceSpeechRecognizer` on API 31+
 *     or `EXTRA_PREFER_OFFLINE` on older APIs) when custom `.tflite` models are not yet installed.
 *
 * Never streams standby audio to Gemini. Starts command recognition ONLY after detecting "Hey Bixby".
 */
class LocalWakeWordDetector(
    private val context: Context,
    private val onEvent: (WakeWordEvent) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var currentMode: RecognizerMode = RecognizerMode.STOPPED
    private var currentLanguage: BixbyLanguage = BixbyLanguage.ENGLISH
    private var wakeTriggeredInCurrentCycle = false
    private var consecutiveErrorCount = 0

    private val openWakeWordEngine = OpenWakeWordLiteRtEngine(
        context = context,
        onWakeDetected = { confidence ->
            mainHandler.post {
                if (currentMode == RecognizerMode.WAKE_STANDBY) {
                    currentMode = RecognizerMode.STOPPED
                    _mode.value = RecognizerMode.STOPPED
                    _rmsLevel.value = 0f
                    onEvent(WakeWordEvent.WakeDetected(trailingCommand = null, confidence = confidence))
                }
            }
        },
        onError = { message, isPermission ->
            mainHandler.post {
                currentMode = RecognizerMode.STOPPED
                _mode.value = RecognizerMode.STOPPED
                _rmsLevel.value = 0f
                onEvent(WakeWordEvent.Error(message, isPermissionError = isPermission))
            }
        }
    )

    private val _mode = MutableStateFlow(RecognizerMode.STOPPED)
    val mode: StateFlow<RecognizerMode> = _mode.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _backend = MutableStateFlow(detectBackend())
    val backend: StateFlow<WakeEngineBackend> = _backend.asStateFlow()

    val openWakeWordTelemetry: StateFlow<OpenWakeWordTelemetry> = openWakeWordEngine.telemetry

    fun updateOpenWakeWordConfig(threshold: Float, vadGateEnabled: Boolean) {
        openWakeWordEngine.updateConfig(threshold, vadGateEnabled)
    }

    fun detectBackend(): WakeEngineBackend {
        return when {
            openWakeWordEngine.isModelSetReady() ->
                WakeEngineBackend.OPEN_WAKE_WORD_LITERT

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
                WakeEngineBackend.ANDROID_ON_DEVICE_API31

            SpeechRecognizer.isRecognitionAvailable(context) ->
                WakeEngineBackend.ANDROID_OFFLINE_PREFER

            else -> WakeEngineBackend.UNAVAILABLE
        }
    }

    fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startWakeStandby(language: BixbyLanguage) {
        mainHandler.post {
            if (!hasMicPermission()) {
                onEvent(WakeWordEvent.Error("Microphone permission is required for Hey Bixby.", isPermissionError = true))
                stopInternal()
                return@post
            }
            val detected = detectBackend()
            _backend.value = detected
            if (detected == WakeEngineBackend.UNAVAILABLE) {
                onEvent(WakeWordEvent.Error("No on-device wake-word engine or SpeechRecognizer is available on this device."))
                stopInternal()
                return@post
            }

            currentLanguage = language
            currentMode = RecognizerMode.WAKE_STANDBY
            _mode.value = RecognizerMode.WAKE_STANDBY
            _partialTranscript.value = ""
            consecutiveErrorCount = 0

            if (detected == WakeEngineBackend.OPEN_WAKE_WORD_LITERT) {
                destroyRecognizer()
                val started = openWakeWordEngine.start()
                if (!started) {
                    stopInternal()
                }
            } else {
                openWakeWordEngine.stop()
                startListeningCycle()
            }
        }
    }

    fun startCommandCapture(language: BixbyLanguage) {
        mainHandler.post {
            if (!hasMicPermission()) {
                onEvent(WakeWordEvent.Error("Microphone permission is required to listen.", isPermissionError = true))
                stopInternal()
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(context) &&
                !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            ) {
                onEvent(WakeWordEvent.Error("Speech recognition service is unavailable on this device. You can still type commands below."))
                stopInternal()
                return@post
            }
            // Ensure openWakeWord AudioRecord releases mic hardware before command capture
            openWakeWordEngine.stop()
            currentLanguage = language
            currentMode = RecognizerMode.COMMAND_CAPTURE
            _mode.value = RecognizerMode.COMMAND_CAPTURE
            _partialTranscript.value = ""
            consecutiveErrorCount = 0
            startListeningCycle()
        }
    }

    fun stop() {
        mainHandler.post { stopInternal() }
    }

    private fun stopInternal() {
        mainHandler.removeCallbacksAndMessages(null)
        currentMode = RecognizerMode.STOPPED
        _mode.value = RecognizerMode.STOPPED
        _rmsLevel.value = 0f
        _partialTranscript.value = ""
        openWakeWordEngine.stop()
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        runCatching {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    private fun createRecognizerForMode(mode: RecognizerMode): SpeechRecognizer? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Falling back to standard SpeechRecognizer", e)
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        }
    }

    private fun startListeningCycle() {
        if (currentMode == RecognizerMode.STOPPED) return
        mainHandler.removeCallbacksAndMessages(null)
        wakeTriggeredInCurrentCycle = false
        destroyRecognizer()

        val recognizer = createRecognizerForMode(currentMode)
        if (recognizer == null) {
            onEvent(WakeWordEvent.Error("Could not initialize SpeechRecognizer."))
            stopInternal()
            return
        }
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(createListener())

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, currentLanguage.code)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, currentLanguage.code)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (currentMode == RecognizerMode.WAKE_STANDBY) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            } else {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
            }
        }

        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "startListening failed", e)
            onEvent(WakeWordEvent.Error("Failed to start microphone listener: ${e.localizedMessage}"))
            stopInternal()
        }
    }

    private fun createListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            consecutiveErrorCount = 0
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.04f, 1f)
            _rmsLevel.value = normalized
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _rmsLevel.value = 0.05f
        }

        override fun onError(error: Int) {
            _rmsLevel.value = 0f
            if (currentMode == RecognizerMode.STOPPED) return
            if (wakeTriggeredInCurrentCycle) return

            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                stopInternal()
                onEvent(WakeWordEvent.Error("Microphone permission denied.", isPermissionError = true))
                return
            }

            if (currentMode == RecognizerMode.WAKE_STANDBY) {
                // Battery-conscious standby backoff for silence/timeouts
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 400L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_CLIENT -> {
                        consecutiveErrorCount++
                        (600L * consecutiveErrorCount.coerceAtMost(4))
                    }
                    else -> {
                        consecutiveErrorCount++
                        if (consecutiveErrorCount >= 6) {
                            Log.w(TAG, "Standby pausing after repeated error=$error")
                            stopInternal()
                            onEvent(WakeWordEvent.Error("On-device wake listener paused (speech service error $error)."))
                            return
                        }
                        1000L
                    }
                }
                mainHandler.postDelayed({
                    if (currentMode == RecognizerMode.WAKE_STANDBY) {
                        startListeningCycle()
                    }
                }, delayMs)
            } else {
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap the orb or say \"Hey Bixby\" to try again."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Speech recognition network error. Check connectivity or use on-device pack."
                    SpeechRecognizer.ERROR_AUDIO -> "Microphone audio capture error."
                    else -> "Speech recognition error ($error)."
                }
                currentMode = RecognizerMode.STOPPED
                _mode.value = RecognizerMode.STOPPED
                destroyRecognizer()
                onEvent(WakeWordEvent.Error(msg))
            }
        }

        override fun onResults(results: Bundle?) {
            _rmsLevel.value = 0f
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val best = matches.firstOrNull().orEmpty().trim()
            if (currentMode == RecognizerMode.WAKE_STANDBY) {
                if (!wakeTriggeredInCurrentCycle) {
                    val matchedWake = matches.firstNotNullOfOrNull { extractWakeCommand(it) }
                    if (matchedWake != null) {
                        wakeTriggeredInCurrentCycle = true
                        currentMode = RecognizerMode.STOPPED
                        _mode.value = RecognizerMode.STOPPED
                        destroyRecognizer()
                        onEvent(WakeWordEvent.WakeDetected(matchedWake.trailingCommand))
                        return
                    }
                }
                mainHandler.postDelayed({
                    if (currentMode == RecognizerMode.WAKE_STANDBY) {
                        startListeningCycle()
                    }
                }, 250L)
            } else if (currentMode == RecognizerMode.COMMAND_CAPTURE) {
                currentMode = RecognizerMode.STOPPED
                _mode.value = RecognizerMode.STOPPED
                destroyRecognizer()
                if (best.isNotBlank()) {
                    _partialTranscript.value = best
                    onEvent(WakeWordEvent.CommandRecognized(best))
                } else {
                    onEvent(WakeWordEvent.Error("No speech recognized."))
                }
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val best = matches.firstOrNull().orEmpty().trim()
            if (best.isBlank()) return

            if (currentMode == RecognizerMode.COMMAND_CAPTURE) {
                _partialTranscript.value = best
            } else if (currentMode == RecognizerMode.WAKE_STANDBY && !wakeTriggeredInCurrentCycle) {
                val match = matches.firstNotNullOfOrNull { extractWakeCommand(it) }
                if (match != null && match.trailingCommand.isNullOrBlank()) {
                    wakeTriggeredInCurrentCycle = true
                    currentMode = RecognizerMode.STOPPED
                    _mode.value = RecognizerMode.STOPPED
                    destroyRecognizer()
                    onEvent(WakeWordEvent.WakeDetected(null))
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    data class WakeMatch(val trailingCommand: String?)

    companion object {
        private const val TAG = "LocalWakeWordDetector"

        private val WAKE_PREFIXES = listOf(
            "hey bixby",
            "hi bixby",
            "ok bixby",
            "okay bixby",
            "hello bixby",
            "hey bigsby",
            "hey bix bee",
            "a bixby",
            "हे बिक्सबी",
            "हाय बिक्सबी",
            "ओके बिक्सबी",
            "बिक्सबी",
            "bixby"
        )

        fun extractWakeCommand(rawTranscript: String): WakeMatch? {
            val normalized = rawTranscript
                .lowercase()
                .replace(Regex("[,!?.।]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (normalized.isEmpty()) return null

            for (phrase in WAKE_PREFIXES) {
                val idx = normalized.indexOf(phrase)
                if (idx >= 0) {
                    val beforeOk = idx == 0 || normalized[idx - 1] == ' '
                    val afterIdx = idx + phrase.length
                    val afterOk = afterIdx == normalized.length || normalized[afterIdx] == ' '
                    if (beforeOk && afterOk) {
                        val trailing = normalized.substring(afterIdx).trim().ifBlank { null }
                        return WakeMatch(trailing)
                    }
                }
            }

            val tokens = normalized.split(" ")
            for (i in 0 until tokens.size - 1) {
                val first = tokens[i]
                val second = tokens[i + 1]
                if ((first == "hey" || first == "hi" || first == "हे") &&
                    (levenshtein(second, "bixby") <= 2 || second.startsWith("bix"))
                ) {
                    val trailing = tokens.drop(i + 2).joinToString(" ").trim().ifBlank { null }
                    return WakeMatch(trailing)
                }
            }
            return null
        }

        private fun levenshtein(a: String, b: String): Int {
            if (abs(a.length - b.length) > 3) return 99
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val temp = dp[j]
                    dp[j] = if (a[i - 1] == b[j - 1]) {
                        prev
                    } else {
                        1 + minOf(prev, dp[j], dp[j - 1])
                    }
                    prev = temp
                }
            }
            return dp[b.length]
        }
    }
}
