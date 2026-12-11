package com.example.ai

import android.util.Log
import com.example.BuildConfig
import com.example.commands.AndroidCommandExecutor
import com.example.commands.DeviceCommand
import com.example.commands.PendingDeviceAction
import com.example.data.local.BixbyLanguage
import com.example.data.local.ConversationMessageEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class BixbyTurnResult(
    val replyText: String,
    val commandBadge: String? = null,
    val pendingAction: PendingDeviceAction? = null
)

class BixbyAiRepository(
    private val commandExecutor: AndroidCommandExecutor
) {

    private fun buildSystemInstruction(language: BixbyLanguage): Content {
        val langGuidance = when (language) {
            BixbyLanguage.ENGLISH ->
                "Primary voice language is English, and you also fluently understand Hindi. Respond in English unless the user speaks/writes in Hindi."
            BixbyLanguage.HINDI ->
                "Primary voice language is Hindi (Devanagari script, natural conversational Hindi). You also understand English. Respond in Hindi unless the user explicitly asks in English."
        }
        return content {
            text(
                """
                You are BIXBY, a sharp, futuristic, helpful Android AI voice assistant.
                $langGuidance
                Style rules:
                - For simple questions or confirmations, answer concisely (1 to 3 crisp sentences) so it sounds great spoken aloud.
                - For complex explanations ("explain", "how does", "step by step", "detail"), provide a well-structured detailed answer.
                - When the user asks to open an app (YouTube, WhatsApp, Chrome, or any installed app), open Settings, check current time/date, set an alarm/timer, or dial a number, call the matching tool function immediately.
                - Never fabricate that you opened an app or set an alarm unless the tool function returned success.
                - Do not use excessive markdown formatting like tables or heavy symbols since responses are read aloud.
                """.trimIndent()
            )
        }
    }

    private val bixbyTool: Tool by lazy {
        Tool.functionDeclarations(
            listOf(
                FunctionDeclaration(
                    name = "open_app",
                    description = "Open an installed Android application such as YouTube, WhatsApp, Chrome, or any app by name.",
                    parameters = mapOf(
                        "app_name" to Schema.string(description = "Name of the app to open, e.g., YouTube, WhatsApp, Chrome, Maps")
                    )
                ),
                FunctionDeclaration(
                    name = "open_settings",
                    description = "Open Android system settings or a specific settings section.",
                    parameters = mapOf(
                        "section" to Schema.string(description = "Settings section: main, wifi, bluetooth, display, battery, or sound")
                    ),
                    optionalParameters = listOf("section")
                ),
                FunctionDeclaration(
                    name = "set_alarm",
                    description = "Set an alarm on the Android device using 24-hour time.",
                    parameters = mapOf(
                        "hour_24" to Schema.integer(description = "Hour in 24-hour format (0 to 23)"),
                        "minute" to Schema.integer(description = "Minute (0 to 59)"),
                        "label" to Schema.string(description = "Short label for the alarm")
                    ),
                    optionalParameters = listOf("label")
                ),
                FunctionDeclaration(
                    name = "set_timer",
                    description = "Start a countdown timer in seconds.",
                    parameters = mapOf(
                        "seconds" to Schema.integer(description = "Duration in seconds"),
                        "label" to Schema.string(description = "Short label for the timer")
                    ),
                    optionalParameters = listOf("label")
                ),
                FunctionDeclaration(
                    name = "tell_time_and_date",
                    description = "Get the device's current local time and calendar date.",
                    parameters = emptyMap()
                ),
                FunctionDeclaration(
                    name = "list_installed_apps",
                    description = "List launchable apps installed on this Android device.",
                    parameters = emptyMap()
                ),
                FunctionDeclaration(
                    name = "dial_number",
                    description = "Open the phone dialer with a phone number (does not place call automatically).",
                    parameters = mapOf(
                        "phone_number" to Schema.string(description = "Phone number digits to dial")
                    )
                )
            )
        )
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        language: BixbyLanguage
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
            maxOutputTokens = 2048
        },
        tools = listOf(bixbyTool),
        systemInstruction = buildSystemInstruction(language)
    )

    private val primaryEnglish by lazy { createModel("gemini-4-hydrogen", ThinkingLevel.LOW, BixbyLanguage.ENGLISH) }
    private val fallbackEnglish by lazy { createModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, BixbyLanguage.ENGLISH) }
    private val primaryHindi by lazy { createModel("gemini-4-hydrogen", ThinkingLevel.LOW, BixbyLanguage.HINDI) }
    private val fallbackHindi by lazy { createModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, BixbyLanguage.HINDI) }

    private fun modelsFor(language: BixbyLanguage): Pair<GenerativeModel, GenerativeModel> =
        if (language == BixbyLanguage.HINDI) primaryHindi to fallbackHindi else primaryEnglish to fallbackEnglish

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun sendTurn(
        userMessage: String,
        recentHistory: List<ConversationMessageEntity>,
        language: BixbyLanguage,
        onStreamingText: (String) -> Unit
    ): BixbyTurnResult {
        val chatHistory = recentHistory
            .filter { it.role == "user" || it.role == "model" }
            .takeLast(14)
            .map { msg ->
                content(msg.role) { text(msg.text) }
            }

        val (primary, fallback) = modelsFor(language)

        return runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = chatHistory)
            val accumulatedText = StringBuilder()
            val functionCalls = mutableListOf<FunctionCallPart>()

            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulatedText.append(delta)
                    onStreamingText(accumulatedText.toString())
                }
                if (chunk.functionCalls.isNotEmpty()) {
                    functionCalls.addAll(chunk.functionCalls)
                }
            }

            if (functionCalls.isEmpty()) {
                val reply = accumulatedText.toString().trim()
                return@runWithFallback BixbyTurnResult(
                    replyText = reply.ifBlank {
                        if (language == BixbyLanguage.HINDI) "क्षमा करें, कोई उत्तर नहीं मिला।" else "I didn't receive a response. Please try again."
                    }
                )
            }

            // Handle the tool call
            val call = functionCalls.first()
            val command = mapFunctionCallToCommand(call)
            if (command == null) {
                return@runWithFallback BixbyTurnResult(
                    replyText = accumulatedText.toString().ifBlank { "Unsupported action requested." }
                )
            }

            if (command.requiresConfirmation) {
                val pending = commandExecutor.buildConfirmationPrompt(command)
                val promptText = pending.promptFor(language)
                onStreamingText(promptText)
                return@runWithFallback BixbyTurnResult(
                    replyText = promptText,
                    commandBadge = "Confirm: ${command.label}",
                    pendingAction = pending
                )
            }

            val execResult = commandExecutor.execute(command, language)
            val toolJson: JsonObject = buildJsonObject {
                put("success", execResult.success)
                put("badge", execResult.badge)
                put("message", execResult.spokenMessage)
            }

            // Send tool result back so Gemini can wrap up naturally
            val followUpBuffer = StringBuilder()
            chat.sendMessageStream(
                content("function") {
                    part(FunctionResponsePart(name = call.name, response = toolJson, id = call.id))
                }
            ).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    followUpBuffer.append(delta)
                    onStreamingText(followUpBuffer.toString())
                }
            }

            val finalReply = followUpBuffer.toString().trim().ifBlank { execResult.spokenMessage }
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Executed tool=${call.name}, badge=${execResult.badge}")
            }
            BixbyTurnResult(
                replyText = finalReply,
                commandBadge = execResult.badge
            )
        }
    }

    fun mapFunctionCallToCommand(call: FunctionCallPart): DeviceCommand? {
        val args = call.args
        fun strArg(key: String): String? =
            (args[key] as? JsonPrimitive)?.contentOrNull?.trim()

        fun intArg(key: String): Int? =
            (args[key] as? JsonPrimitive)?.intOrNull
                ?: (args[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

        return when (call.name) {
            "open_app" -> {
                val app = strArg("app_name") ?: return null
                DeviceCommand.OpenApp(
                    appQuery = app,
                    explicitPackage = AndroidCommandExecutor.knownPackageFor(app),
                    requiresConfirmation = AndroidCommandExecutor.isSensitiveAppName(app)
                )
            }
            "open_settings" -> {
                val section = strArg("section") ?: "main"
                DeviceCommand.OpenSettings(section = section, requiresConfirmation = true)
            }
            "set_alarm" -> {
                val hour = intArg("hour_24") ?: return null
                val minute = intArg("minute") ?: 0
                val label = strArg("label") ?: "BIXBY Alarm"
                DeviceCommand.SetAlarm(hour24 = hour, minute = minute, message = label, requiresConfirmation = true)
            }
            "set_timer" -> {
                val seconds = intArg("seconds") ?: return null
                val label = strArg("label") ?: "BIXBY Timer"
                DeviceCommand.SetTimer(seconds = seconds, message = label, requiresConfirmation = true)
            }
            "tell_time_and_date" -> DeviceCommand.TellTimeAndDate
            "list_installed_apps" -> DeviceCommand.ListInstalledApps
            "dial_number" -> {
                val number = strArg("phone_number") ?: return null
                DeviceCommand.DialNumber(phoneNumber = number, requiresConfirmation = true)
            }
            else -> null
        }
    }

    companion object {
        private const val TAG = "BixbyAiRepository"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
    }
}
