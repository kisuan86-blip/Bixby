package com.example.ui.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.BixbyAiRepository
import com.example.ai.BixbyLiveVoiceManager
import com.example.ai.LiveConnectionState
import com.example.audio.ActivationChimePlayer
import com.example.audio.BixbyTtsManager
import com.example.audio.LocalWakeWordDetector
import com.example.audio.OpenWakeWordTelemetry
import com.example.audio.RecognizerMode
import com.example.audio.TtsVoiceOption
import com.example.audio.WakeEngineBackend
import com.example.audio.WakeWordEvent
import com.example.audio.WakeWordModelInventory
import com.example.audio.WakeWordModelStore
import com.example.commands.AndroidCommandExecutor
import com.example.commands.PendingDeviceAction
import com.example.data.local.BixbyDatabase
import com.example.data.local.BixbyLanguage
import com.example.data.local.BixbyPreferencesRepository
import com.example.data.local.BixbySettings
import com.example.data.local.ConversationMessageEntity
import com.example.service.BixbyServiceBus
import com.example.service.BixbyWakeWordService
import com.example.service.ServiceBusEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AssistantOrbPhase(val badgeLabel: String) {
    IDLE("IDLE"),
    WAKE_STANDBY("WAKE STANDBY"),
    LISTENING("ACTIVATED • LISTENING"),
    THINKING("PROCESSING"),
    SPEAKING("SPEAKING"),
    LIVE_ACTIVE("GEMINI LIVE"),
    ERROR("ERROR")
}

data class BixbyUiState(
    val settings: BixbySettings = BixbySettings(),
    val orbPhase: AssistantOrbPhase = AssistantOrbPhase.IDLE,
    val rmsLevel: Float = 0f,
    val partialTranscript: String = "",
    val streamingReply: String = "",
    val statusCaption: String = "Tap the orb or say \"Hey Bixby\"",
    val errorMessage: String? = null,
    val modelImportNotice: String? = null,
    val pendingAction: PendingDeviceAction? = null,
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val isBackgroundServiceRunning: Boolean = false,
    val wakeEngineBackend: WakeEngineBackend = WakeEngineBackend.UNAVAILABLE,
    val modelInventory: WakeWordModelInventory = WakeWordModelInventory(),
    val wakeTelemetry: OpenWakeWordTelemetry = OpenWakeWordTelemetry(),
    val liveConnectionState: LiveConnectionState = LiveConnectionState.Disconnected,
    val liveUserTranscript: String = "",
    val liveModelTranscript: String = "",
    val availableVoices: List<TtsVoiceOption> = emptyList()
)

class BixbyViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = BixbyPreferencesRepository(appContext)
    private val conversationDao = BixbyDatabase.getInstance(appContext).conversationDao()
    private val commandExecutor = AndroidCommandExecutor(appContext)
    private val aiRepository = BixbyAiRepository(commandExecutor)
    private val liveVoiceManager = BixbyLiveVoiceManager(commandExecutor)
    private val ttsManager = BixbyTtsManager(appContext)

    private val wakeDetector = LocalWakeWordDetector(appContext) { event ->
        handleWakeDetectorEvent(event)
    }

    private var activeInferenceJob: Job? = null
    private var isUiVisible = false

    private val _transientState = MutableStateFlow(
        BixbyUiState(
            hasMicPermission = checkMicPermission(),
            hasNotificationPermission = checkNotificationPermission(),
            isIgnoringBatteryOptimizations = checkBatteryOptimizationExempt(),
            wakeEngineBackend = wakeDetector.detectBackend(),
            modelInventory = WakeWordModelStore.inspectInventory(appContext)
        )
    )

    val messages: StateFlow<List<ConversationMessageEntity>> = conversationDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val settingsFlow: StateFlow<BixbySettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BixbySettings())

    val uiState: StateFlow<BixbyUiState> = combine(
        _transientState,
        settingsFlow,
        wakeDetector.mode,
        wakeDetector.rmsLevel,
        wakeDetector.partialTranscript,
        wakeDetector.openWakeWordTelemetry,
        ttsManager.isSpeaking,
        ttsManager.availableVoices,
        BixbyServiceBus.isBackgroundServiceRunning,
        liveVoiceManager.connectionState,
        liveVoiceManager.liveUserTranscript,
        liveVoiceManager.liveModelTranscript
    ) { values ->
        val base = values[0] as BixbyUiState
        val settings = values[1] as BixbySettings
        val recMode = values[2] as RecognizerMode
        val rms = values[3] as Float
        val partial = values[4] as String
        val telemetry = values[5] as OpenWakeWordTelemetry
        val isSpeaking = values[6] as Boolean
        val voices = values[7] as List<TtsVoiceOption>
        val serviceRunning = values[8] as Boolean
        val liveState = values[9] as LiveConnectionState
        val liveUser = values[10] as String
        val liveModel = values[11] as String

        val phase = when {
            liveState is LiveConnectionState.Active || liveState is LiveConnectionState.Connecting ->
                AssistantOrbPhase.LIVE_ACTIVE
            recMode == RecognizerMode.COMMAND_CAPTURE ->
                AssistantOrbPhase.LISTENING
            activeInferenceJob?.isActive == true ->
                AssistantOrbPhase.THINKING
            isSpeaking ->
                AssistantOrbPhase.SPEAKING
            base.errorMessage != null ->
                AssistantOrbPhase.ERROR
            recMode == RecognizerMode.WAKE_STANDBY || (settings.wakeWordEnabled && serviceRunning) ->
                AssistantOrbPhase.WAKE_STANDBY
            else -> AssistantOrbPhase.IDLE
        }

        val caption = when (phase) {
            AssistantOrbPhase.LIVE_ACTIVE -> when (liveState) {
                is LiveConnectionState.Connecting -> "Connecting Gemini Live…"
                is LiveConnectionState.Active ->
                    if (settings.language == BixbyLanguage.HINDI) "Gemini Live सक्रिय — बोलें"
                    else "Gemini Live active — speak naturally"
                else -> "Gemini Live"
            }
            AssistantOrbPhase.LISTENING ->
                if (settings.language == BixbyLanguage.HINDI) "सक्रिय — सुन रहा हूँ…"
                else "Activated — Listening…"
            AssistantOrbPhase.THINKING ->
                if (settings.language == BixbyLanguage.HINDI) "प्रोसेस कर रहा हूँ…"
                else "Processing…"
            AssistantOrbPhase.SPEAKING ->
                if (settings.language == BixbyLanguage.HINDI) "बोल रहा हूँ — रोकने के लिए टैप करें"
                else "Speaking — tap orb to interrupt"
            AssistantOrbPhase.WAKE_STANDBY ->
                if (settings.language == BixbyLanguage.HINDI) "\"Hey Bixby\" बोलें या ऑर्ब टैप करें"
                else "Say \"Hey Bixby\" or tap orb"
            AssistantOrbPhase.ERROR ->
                base.errorMessage ?: "An error occurred"
            AssistantOrbPhase.IDLE ->
                if (settings.language == BixbyLanguage.HINDI) "बात करने के लिए माइक्रोफ़ोन टैप करें"
                else "Tap the microphone to talk to BIXBY"
        }

        base.copy(
            settings = settings,
            orbPhase = phase,
            rmsLevel = rms,
            partialTranscript = partial,
            statusCaption = caption,
            isBackgroundServiceRunning = serviceRunning,
            wakeTelemetry = telemetry,
            liveConnectionState = liveState,
            liveUserTranscript = liveUser,
            liveModelTranscript = liveModel,
            availableVoices = voices,
            wakeEngineBackend = wakeDetector.detectBackend(),
            modelInventory = WakeWordModelStore.inspectInventory(appContext)
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _transientState.value)

    init {
        viewModelScope.launch {
            settingsFlow.collect { settings ->
                ttsManager.updateSettings(
                    language = settings.language,
                    speed = settings.voiceSpeed,
                    voiceName = settings.selectedVoiceName
                )
                wakeDetector.updateOpenWakeWordConfig(
                    threshold = settings.wakeThreshold,
                    vadGateEnabled = settings.vadGateEnabled
                )
            }
        }

        viewModelScope.launch {
            liveVoiceManager.connectionState.collect { liveState ->
                if (liveState is LiveConnectionState.Error) {
                    _transientState.update { it.copy(errorMessage = liveState.message) }
                }
            }
        }

        viewModelScope.launch {
            BixbyServiceBus.events.collect { event ->
                when (event) {
                    is ServiceBusEvent.WakeWordTriggered -> {
                        onWakePhraseDetected(event.trailingCommand)
                    }
                    is ServiceBusEvent.CommandCapturedInService -> {
                        submitUserInput(event.command)
                    }
                    is ServiceBusEvent.StoppedFromNotification -> {
                        wakeDetector.stop()
                        ttsManager.stop()
                        _transientState.update { it.copy(errorMessage = null) }
                    }
                    is ServiceBusEvent.ServiceError -> {
                        _transientState.update { it.copy(errorMessage = event.message) }
                    }
                }
            }
        }
    }

    fun onUiForegroundChanged(inForeground: Boolean) {
        isUiVisible = inForeground
        BixbyServiceBus.setUiInForeground(inForeground)
        refreshSystemStatuses()

        val settings = settingsFlow.value
        if (inForeground) {
            BixbyWakeWordService.pauseStandby(appContext)
            syncForegroundStandby()
        } else {
            wakeDetector.stop()
            if (settings.wakeWordEnabled && settings.backgroundServiceEnabled && checkMicPermission()) {
                BixbyWakeWordService.resumeStandby(appContext)
            }
        }
    }

    fun refreshSystemStatuses() {
        _transientState.update {
            it.copy(
                hasMicPermission = checkMicPermission(),
                hasNotificationPermission = checkNotificationPermission(),
                isIgnoringBatteryOptimizations = checkBatteryOptimizationExempt(),
                wakeEngineBackend = wakeDetector.detectBackend(),
                modelInventory = WakeWordModelStore.inspectInventory(appContext)
            )
        }
        ttsManager.refreshAvailableVoices()
    }

    fun importWakeWordModels(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val (importedCount, warning) = WakeWordModelStore.importModels(appContext, uris)
        val inventory = WakeWordModelStore.inspectInventory(appContext)
        val backend = wakeDetector.detectBackend()
        val notice = buildString {
            append("Imported $importedCount model file(s). ")
            if (inventory.isComplete) {
                append("openWakeWord LiteRT engine is now active!")
            } else {
                append("Waiting for remaining files.")
            }
            if (!warning.isNullOrBlank()) {
                append(" $warning")
            }
        }
        _transientState.update {
            it.copy(
                modelInventory = inventory,
                wakeEngineBackend = backend,
                modelImportNotice = notice
            )
        }
        if (inventory.isComplete && settingsFlow.value.wakeWordEnabled && isUiVisible) {
            wakeDetector.stop()
            syncForegroundStandby()
        }
    }

    fun clearImportedWakeWordModels() {
        wakeDetector.stop()
        WakeWordModelStore.clearImportedModels(appContext)
        _transientState.update {
            it.copy(
                modelInventory = WakeWordModelStore.inspectInventory(appContext),
                wakeEngineBackend = wakeDetector.detectBackend(),
                modelImportNotice = "Cleared imported .tflite models. Reverted to Android On-Device SpeechRecognizer fallback."
            )
        }
        syncForegroundStandby()
    }

    fun handlePendingIntentCommand(command: String?) {
        if (!command.isNullOrBlank()) {
            submitUserInput(command)
        }
    }

    fun onMicPermissionResult(granted: Boolean) {
        refreshSystemStatuses()
        if (granted) {
            _transientState.update { it.copy(errorMessage = null) }
            syncForegroundStandby()
        } else {
            _transientState.update {
                it.copy(
                    errorMessage = "Microphone permission denied. Voice & wake-word features require microphone access, or you can type commands below."
                )
            }
        }
    }

    private fun syncForegroundStandby() {
        val settings = settingsFlow.value
        if (!isUiVisible) return
        if (settings.liveVoiceMode) return
        if (settings.wakeWordEnabled &&
            checkMicPermission() &&
            activeInferenceJob?.isActive != true &&
            !ttsManager.isSpeaking.value &&
            wakeDetector.mode.value != RecognizerMode.COMMAND_CAPTURE
        ) {
            wakeDetector.startWakeStandby(settings.language)
        } else if (!settings.wakeWordEnabled && wakeDetector.mode.value == RecognizerMode.WAKE_STANDBY) {
            wakeDetector.stop()
        }
    }

    fun onOrbOrMicClicked() {
        _transientState.update { it.copy(errorMessage = null) }
        val currentPhase = uiState.value.orbPhase
        val settings = settingsFlow.value

        when (currentPhase) {
            AssistantOrbPhase.SPEAKING,
            AssistantOrbPhase.THINKING -> {
                interruptAssistant()
            }
            AssistantOrbPhase.LISTENING -> {
                wakeDetector.stop()
                syncForegroundStandby()
            }
            AssistantOrbPhase.LIVE_ACTIVE -> {
                stopLiveConversation()
            }
            else -> {
                if (!checkMicPermission()) {
                    _transientState.update {
                        it.copy(errorMessage = "Please grant Microphone permission to speak to BIXBY.")
                    }
                    return
                }
                if (settings.liveVoiceMode) {
                    startLiveConversation()
                } else {
                    ActivationChimePlayer.play()
                    ttsManager.stop()
                    wakeDetector.startCommandCapture(settings.language)
                }
            }
        }
    }

    fun interruptAssistant() {
        activeInferenceJob?.cancel()
        activeInferenceJob = null
        ttsManager.stop()
        _transientState.update { it.copy(streamingReply = "") }
        if (liveVoiceManager.connectionState.value !is LiveConnectionState.Disconnected) {
            stopLiveConversation()
            return
        }
        if (wakeDetector.mode.value == RecognizerMode.COMMAND_CAPTURE) {
            wakeDetector.stop()
        }
        syncForegroundStandby()
    }

    fun stopListeningImmediately() {
        viewModelScope.launch {
            activeInferenceJob?.cancel()
            activeInferenceJob = null
            ttsManager.stop()
            wakeDetector.stop()
            liveVoiceManager.stopLiveSession()
            prefsRepo.setWakeWordEnabled(false)
            prefsRepo.setBackgroundServiceEnabled(false)
            prefsRepo.setLiveVoiceMode(false)
            BixbyWakeWordService.stop(appContext)
            _transientState.update {
                it.copy(
                    streamingReply = "",
                    pendingAction = null,
                    errorMessage = null
                )
            }
        }
    }

    fun toggleLiveVoiceMode(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setLiveVoiceMode(enabled)
            if (enabled) {
                if (!checkMicPermission()) {
                    prefsRepo.setLiveVoiceMode(false)
                    _transientState.update {
                        it.copy(errorMessage = "Microphone permission is required for Gemini Live voice mode.")
                    }
                    return@launch
                }
                wakeDetector.stop()
                ttsManager.stop()
                BixbyWakeWordService.pauseStandby(appContext)
                startLiveConversation()
            } else {
                stopLiveConversation()
            }
        }
    }

    private fun startLiveConversation() {
        val settings = settingsFlow.value
        wakeDetector.stop()
        ttsManager.stop()
        liveVoiceManager.startLiveSession(
            scope = viewModelScope,
            language = settings.language,
            onTranscriptCompleted = { role, text, badge ->
                viewModelScope.launch {
                    conversationDao.insert(
                        ConversationMessageEntity(
                            role = role,
                            text = text,
                            commandBadge = badge,
                            isLiveTurn = true
                        )
                    )
                }
            },
            onSensitiveActionRequested = { pending ->
                _transientState.update { it.copy(pendingAction = pending) }
            }
        )
    }

    private fun stopLiveConversation() {
        viewModelScope.launch {
            liveVoiceManager.stopLiveSession()
            prefsRepo.setLiveVoiceMode(false)
            syncForegroundStandby()
        }
    }

    private fun handleWakeDetectorEvent(event: WakeWordEvent) {
        when (event) {
            is WakeWordEvent.WakeDetected -> {
                onWakePhraseDetected(event.trailingCommand)
            }
            is WakeWordEvent.CommandRecognized -> {
                submitUserInput(event.text)
            }
            is WakeWordEvent.Error -> {
                _transientState.update {
                    it.copy(
                        errorMessage = event.message,
                        hasMicPermission = !event.isPermissionError && checkMicPermission()
                    )
                }
                if (!event.isPermissionError) {
                    viewModelScope.launch {
                        delay(1200L)
                        syncForegroundStandby()
                    }
                }
            }
        }
    }

    private fun onWakePhraseDetected(trailingCommand: String?) {
        ActivationChimePlayer.play()
        ttsManager.stop()
        _transientState.update { it.copy(errorMessage = null) }
        val settings = settingsFlow.value
        if (!trailingCommand.isNullOrBlank()) {
            submitUserInput(trailingCommand)
        } else {
            wakeDetector.startCommandCapture(settings.language)
        }
    }

    fun submitUserInput(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank()) return
        _transientState.update { it.copy(errorMessage = null) }

        val settings = settingsFlow.value

        val currentPending = _transientState.value.pendingAction
        if (currentPending != null) {
            val lower = text.lowercase()
            when {
                isAffirmative(lower) -> {
                    viewModelScope.launch {
                        conversationDao.insert(ConversationMessageEntity(role = "user", text = text))
                    }
                    confirmPendingAction()
                    return
                }
                isNegative(lower) -> {
                    viewModelScope.launch {
                        conversationDao.insert(ConversationMessageEntity(role = "user", text = text))
                    }
                    cancelPendingAction()
                    return
                }
            }
        }

        if (wakeDetector.mode.value == RecognizerMode.WAKE_STANDBY) {
            wakeDetector.stop()
        }
        ttsManager.stop()

        activeInferenceJob?.cancel()
        activeInferenceJob = viewModelScope.launch {
            conversationDao.insert(ConversationMessageEntity(role = "user", text = text))

            val directCommand = commandExecutor.tryMatchDirectCommand(text, settings.language)
            if (directCommand != null) {
                if (directCommand.requiresConfirmation) {
                    val pending = commandExecutor.buildConfirmationPrompt(directCommand)
                    val prompt = pending.promptFor(settings.language)
                    _transientState.update { it.copy(pendingAction = pending, streamingReply = "") }
                    conversationDao.insert(
                        ConversationMessageEntity(
                            role = "model",
                            text = prompt,
                            commandBadge = "Confirm: ${directCommand.label}"
                        )
                    )
                    speakAndResumeStandby(prompt, settings)
                } else {
                    val result = commandExecutor.execute(directCommand, settings.language)
                    conversationDao.insert(
                        ConversationMessageEntity(
                            role = "model",
                            text = result.spokenMessage,
                            commandBadge = result.badge
                        )
                    )
                    speakAndResumeStandby(result.spokenMessage, settings)
                }
                return@launch
            }

            try {
                val recent = conversationDao.getRecent(limit = 16).reversed()
                val turnResult = aiRepository.sendTurn(
                    userMessage = text,
                    recentHistory = recent,
                    language = settings.language,
                    onStreamingText = { partial ->
                        _transientState.update { it.copy(streamingReply = partial) }
                    }
                )

                _transientState.update {
                    it.copy(
                        streamingReply = "",
                        pendingAction = turnResult.pendingAction
                    )
                }

                conversationDao.insert(
                    ConversationMessageEntity(
                        role = "model",
                        text = turnResult.replyText,
                        commandBadge = turnResult.commandBadge
                    )
                )

                speakAndResumeStandby(turnResult.replyText, settings)
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Gemini request timed out", e)
                _transientState.update {
                    it.copy(
                        streamingReply = "",
                        errorMessage = "Request timed out. Please check your connection and try again."
                    )
                }
                syncForegroundStandby()
            } catch (e: CancellationException) {
                _transientState.update { it.copy(streamingReply = "") }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini request failed", e)
                val friendly = mapFriendlyAiError(e)
                _transientState.update {
                    it.copy(
                        streamingReply = "",
                        errorMessage = friendly
                    )
                }
                syncForegroundStandby()
            }
        }
    }

    fun confirmPendingAction() {
        val pending = _transientState.value.pendingAction ?: return
        val settings = settingsFlow.value
        _transientState.update { it.copy(pendingAction = null) }

        val result = commandExecutor.execute(pending.command, settings.language)
        viewModelScope.launch {
            conversationDao.insert(
                ConversationMessageEntity(
                    role = "model",
                    text = result.spokenMessage,
                    commandBadge = result.badge
                )
            )
            speakAndResumeStandby(result.spokenMessage, settings)
        }
    }

    fun cancelPendingAction() {
        val settings = settingsFlow.value
        _transientState.update { it.copy(pendingAction = null) }
        val msg = if (settings.language == BixbyLanguage.HINDI) {
            "ठीक है, मैंने वह कार्रवाई रद्द कर दी है।"
        } else {
            "Okay, I cancelled that action."
        }
        viewModelScope.launch {
            conversationDao.insert(
                ConversationMessageEntity(role = "model", text = msg, commandBadge = "Cancelled")
            )
            speakAndResumeStandby(msg, settings)
        }
    }

    private fun speakAndResumeStandby(text: String, settings: BixbySettings) {
        if (settings.speakResponsesAloud) {
            ttsManager.speak(text) {
                viewModelScope.launch {
                    delay(200L)
                    syncForegroundStandby()
                }
            }
        } else {
            syncForegroundStandby()
        }
    }

    fun clearError() {
        _transientState.update { it.copy(errorMessage = null) }
        syncForegroundStandby()
    }

    fun clearHistory() {
        viewModelScope.launch {
            conversationDao.clearAll()
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setWakeWordEnabled(enabled)
            if (enabled) {
                if (!checkMicPermission()) {
                    _transientState.update {
                        it.copy(errorMessage = "Grant Microphone permission to enable \"Hey Bixby\" wake word.")
                    }
                    prefsRepo.setWakeWordEnabled(false)
                    return@launch
                }
                delay(100L)
                syncForegroundStandby()
            } else {
                wakeDetector.stop()
                if (settingsFlow.value.backgroundServiceEnabled) {
                    prefsRepo.setBackgroundServiceEnabled(false)
                    BixbyWakeWordService.stop(appContext)
                }
            }
        }
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled) {
                if (!checkMicPermission()) {
                    _transientState.update {
                        it.copy(errorMessage = "Microphone permission is required before starting background wake-word listening.")
                    }
                    return@launch
                }
                prefsRepo.setWakeWordEnabled(true)
                prefsRepo.setBackgroundServiceEnabled(true)
                try {
                    BixbyWakeWordService.start(appContext)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to start BixbyWakeWordService", e)
                    prefsRepo.setBackgroundServiceEnabled(false)
                    _transientState.update {
                        it.copy(errorMessage = "Could not start background microphone service: ${e.localizedMessage}")
                    }
                }
            } else {
                prefsRepo.setBackgroundServiceEnabled(false)
                BixbyWakeWordService.stop(appContext)
            }
        }
    }

    fun setLanguage(language: BixbyLanguage) {
        viewModelScope.launch {
            prefsRepo.setLanguage(language)
            if (wakeDetector.mode.value == RecognizerMode.WAKE_STANDBY) {
                wakeDetector.stop()
                delay(150L)
                wakeDetector.startWakeStandby(language)
            }
        }
    }

    fun setVoiceSpeed(speed: Float) {
        viewModelScope.launch {
            prefsRepo.setVoiceSpeed(speed)
        }
    }

    fun setSelectedVoice(voiceName: String?) {
        viewModelScope.launch {
            prefsRepo.setSelectedVoiceName(voiceName)
        }
    }

    fun setSpeakResponsesAloud(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setSpeakResponsesAloud(enabled)
            if (!enabled) ttsManager.stop()
        }
    }

    fun setWakeThreshold(threshold: Float) {
        viewModelScope.launch {
            prefsRepo.setWakeThreshold(threshold)
        }
    }

    fun setVadGateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setVadGateEnabled(enabled)
        }
    }

    fun testVoicePreview() {
        val settings = settingsFlow.value
        val sample = if (settings.language == BixbyLanguage.HINDI) {
            "नमस्ते, मैं बिक्सबी हूँ। मैं आपकी सहायता के लिए तैयार हूँ।"
        } else {
            "Hello, I am BIXBY. Ready whenever you say Hey Bixby."
        }
        ttsManager.speak(sample)
    }

    fun openAppPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    private fun checkMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun checkNotificationPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun checkBatteryOptimizationExempt(): Boolean {
        val pm = appContext.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(appContext.packageName)
    }

    private fun mapFriendlyAiError(e: Exception): String {
        val msg = e.localizedMessage.orEmpty()
        return when {
            "unknownhost" in msg.lowercase() || "network" in msg.lowercase() || "unable to resolve" in msg.lowercase() ->
                "Network error: Unable to reach Gemini AI. Check your internet connection."
            "403" in msg || "app check" in msg.lowercase() ->
                "App Check attestation failed (HTTP 403): $msg"
            else -> msg.ifBlank { "Unable to reach Gemini AI right now." }
        }
    }

    private fun isAffirmative(lower: String): Boolean =
        lower in setOf("yes", "yeah", "yep", "confirm", "ok", "okay", "sure", "do it", "proceed", "हाँ", "हां", "जी", "ठीक है")

    private fun isNegative(lower: String): Boolean =
        lower in setOf("no", "nope", "cancel", "stop", "don't", "never mind", "नहीं", "रद्द करो", "मत करो")

    override fun onCleared() {
        wakeDetector.stop()
        ttsManager.shutdown()
        viewModelScope.launch {
            liveVoiceManager.stopLiveSession()
        }
        super.onCleared()
    }

    companion object {
        private const val TAG = "BixbyViewModel"
    }
}
