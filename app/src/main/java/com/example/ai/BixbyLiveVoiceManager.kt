package com.example.ai

import android.annotation.SuppressLint
import android.util.Log
import com.example.commands.AndroidCommandExecutor
import com.example.commands.DeviceCommand
import com.example.commands.PendingDeviceAction
import com.example.data.local.BixbyLanguage
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveAudioConversationConfig
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

sealed interface LiveConnectionState {
    data object Disconnected : LiveConnectionState
    data object Connecting : LiveConnectionState
    data class Active(val modelName: String) : LiveConnectionState
    data class Error(val message: String) : LiveConnectionState
}

/**
 * Manages real-time full-duplex voice conversations with the Gemini Live API via Firebase AI Logic.
 * Supports natural voice interruptions (barge-in), live transcriptions, and device tool calls.
 */
@OptIn(PublicPreviewAPI::class)
class BixbyLiveVoiceManager(
    private val commandExecutor: AndroidCommandExecutor
) {
    private var activeSession: LiveSession? = null
    private var sessionJob: Job? = null

    private val _connectionState = MutableStateFlow<LiveConnectionState>(LiveConnectionState.Disconnected)
    val connectionState: StateFlow<LiveConnectionState> = _connectionState.asStateFlow()

    private val _liveUserTranscript = MutableStateFlow("")
    val liveUserTranscript: StateFlow<String> = _liveUserTranscript.asStateFlow()

    private val _liveModelTranscript = MutableStateFlow("")
    val liveModelTranscript: StateFlow<String> = _liveModelTranscript.asStateFlow()

    private val liveTools: Tool by lazy {
        Tool.functionDeclarations(
            listOf(
                FunctionDeclaration(
                    name = "open_app",
                    description = "Open an installed Android app like YouTube, WhatsApp, Chrome.",
                    parameters = mapOf("app_name" to Schema.string("App name"))
                ),
                FunctionDeclaration(
                    name = "open_settings",
                    description = "Open Android system settings.",
                    parameters = mapOf("section" to Schema.string("Settings section")),
                    optionalParameters = listOf("section")
                ),
                FunctionDeclaration(
                    name = "set_alarm",
                    description = "Set an alarm on the device.",
                    parameters = mapOf(
                        "hour_24" to Schema.integer("Hour 0-23"),
                        "minute" to Schema.integer("Minute 0-59"),
                        "label" to Schema.string("Alarm label")
                    ),
                    optionalParameters = listOf("label")
                ),
                FunctionDeclaration(
                    name = "tell_time_and_date",
                    description = "Get current local device time and date.",
                    parameters = emptyMap()
                )
            )
        )
    }

    @SuppressLint("MissingPermission")
    fun startLiveSession(
        scope: CoroutineScope,
        language: BixbyLanguage,
        onTranscriptCompleted: (role: String, text: String, badge: String?) -> Unit,
        onSensitiveActionRequested: (PendingDeviceAction) -> Unit
    ) {
        if (sessionJob?.isActive == true) return
        _connectionState.value = LiveConnectionState.Connecting
        _liveUserTranscript.value = ""
        _liveModelTranscript.value = ""

        sessionJob = scope.launch(Dispatchers.IO) {
            try {
                val (session, modelUsed) = connectWithFallback(language)
                activeSession = session
                _connectionState.value = LiveConnectionState.Active(modelUsed)

                val userBuffer = StringBuilder()
                val modelBuffer = StringBuilder()

                val audioConfig = liveAudioConversationConfig {
                    enableInterruptions = true
                    transcriptHandler = { inputTranscription, outputTranscription ->
                        val inText = inputTranscription?.text.orEmpty()
                        if (inText.isNotBlank()) {
                            if (modelBuffer.isNotBlank()) {
                                onTranscriptCompleted("model", modelBuffer.toString().trim(), "Gemini Live")
                                modelBuffer.clear()
                                _liveModelTranscript.value = ""
                            }
                            userBuffer.append(inText)
                            _liveUserTranscript.value = userBuffer.toString()
                        }

                        val outText = outputTranscription?.text.orEmpty()
                        if (outText.isNotBlank()) {
                            if (userBuffer.isNotBlank()) {
                                onTranscriptCompleted("user", userBuffer.toString().trim(), "Live Voice")
                                userBuffer.clear()
                                _liveUserTranscript.value = ""
                            }
                            modelBuffer.append(outText)
                            _liveModelTranscript.value = modelBuffer.toString()
                        }
                    }
                    functionCallHandler = { callPart ->
                        handleLiveToolCall(
                            callPart = callPart,
                            language = language,
                            onSensitiveActionRequested = onSensitiveActionRequested
                        )
                    }
                    goAwayHandler = { _ ->
                        Log.w(TAG, "Gemini Live server requested session wrap-up (GoAway)")
                    }
                }

                session.startAudioConversation(audioConfig)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini Live session failed", e)
                _connectionState.value = LiveConnectionState.Error(
                    e.localizedMessage ?: "Unable to start Gemini Live voice session."
                )
            }
        }
    }

    private suspend fun connectWithFallback(language: BixbyLanguage): Pair<LiveSession, String> {
        val systemText = if (language == BixbyLanguage.HINDI) {
            "You are BIXBY, a futuristic Samsung-inspired Android voice assistant. Speak naturally in Hindi or English matching the user, keep answers concise, and use device tools when asked."
        } else {
            "You are BIXBY, a futuristic Samsung-inspired Android voice assistant. Speak naturally in English or Hindi matching the user, keep answers concise, and use device tools when asked."
        }

        val config = liveGenerationConfig {
            responseModality = ResponseModality.AUDIO
            inputAudioTranscription = AudioTranscriptionConfig()
            outputAudioTranscription = AudioTranscriptionConfig()
        }

        return try {
            val primary = Firebase.ai.liveModel(
                modelName = PRIMARY_LIVE_MODEL,
                generationConfig = config,
                tools = listOf(liveTools),
                systemInstruction = content { text(systemText) }
            )
            primary.connect() to PRIMARY_LIVE_MODEL
        } catch (e: Exception) {
            val msg = e.message.orEmpty().lowercase()
            if ("403" in msg || "app check" in msg) {
                throw e
            }
            Log.w(TAG, "Primary live model failed ($PRIMARY_LIVE_MODEL), trying $FALLBACK_LIVE_MODEL", e)
            val fallback = Firebase.ai.liveModel(
                modelName = FALLBACK_LIVE_MODEL,
                generationConfig = config,
                tools = listOf(liveTools),
                systemInstruction = content { text(systemText) }
            )
            fallback.connect() to FALLBACK_LIVE_MODEL
        }
    }

    private fun handleLiveToolCall(
        callPart: FunctionCallPart,
        language: BixbyLanguage,
        onSensitiveActionRequested: (PendingDeviceAction) -> Unit
    ): FunctionResponsePart {
        val args = callPart.args
        fun strArg(key: String): String? = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()
        fun intArg(key: String): Int? =
            (args[key] as? JsonPrimitive)?.intOrNull
                ?: (args[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

        val command: DeviceCommand? = when (callPart.name) {
            "open_app" -> strArg("app_name")?.let {
                DeviceCommand.OpenApp(
                    appQuery = it,
                    explicitPackage = AndroidCommandExecutor.knownPackageFor(it),
                    requiresConfirmation = AndroidCommandExecutor.isSensitiveAppName(it)
                )
            }
            "open_settings" -> DeviceCommand.OpenSettings(
                section = strArg("section") ?: "main",
                requiresConfirmation = true
            )
            "set_alarm" -> {
                val h = intArg("hour_24")
                val m = intArg("minute") ?: 0
                if (h != null) DeviceCommand.SetAlarm(h, m, strArg("label") ?: "BIXBY Alarm", true) else null
            }
            "tell_time_and_date" -> DeviceCommand.TellTimeAndDate
            else -> null
        }

        if (command == null) {
            return FunctionResponsePart(
                name = callPart.name,
                response = buildJsonObject { put("error", "Unknown command") },
                id = callPart.id
            )
        }

        if (command.requiresConfirmation) {
            val pending = commandExecutor.buildConfirmationPrompt(command)
            onSensitiveActionRequested(pending)
            return FunctionResponsePart(
                name = callPart.name,
                response = buildJsonObject {
                    put("status", "confirmation_card_shown")
                    put("instruction", "Ask the user to tap Confirm on the screen before this sensitive action executes.")
                },
                id = callPart.id
            )
        }

        val result = commandExecutor.execute(command, language)
        return FunctionResponsePart(
            name = callPart.name,
            response = buildJsonObject {
                put("success", result.success)
                put("message", result.spokenMessage)
            },
            id = callPart.id
        )
    }

    suspend fun stopLiveSession() {
        runCatching { activeSession?.stopAudioConversation() }
        runCatching { activeSession?.close() }
        activeSession = null
        sessionJob?.cancel()
        sessionJob = null
        _liveUserTranscript.value = ""
        _liveModelTranscript.value = ""
        _connectionState.value = LiveConnectionState.Disconnected
    }

    companion object {
        private const val TAG = "BixbyLiveVoiceManager"
        private const val PRIMARY_LIVE_MODEL = "gemini-3.8-live"
        private const val FALLBACK_LIVE_MODEL = "gemini-2.5-flash-native-audio-preview-12-2025"
    }
}
