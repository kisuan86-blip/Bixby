package com.example.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.tensorflow.lite.Interpreter
import kotlin.math.log10
import kotlin.math.sqrt

data class OpenWakeWordTelemetry(
    val isRunning: Boolean = false,
    val vadSpeechActive: Boolean = false,
    val rmsDb: Float = -60f,
    val lastConfidence: Float = 0f,
    val threshold: Float = 0.55f,
    val vadGateEnabled: Boolean = true
)

/**
 * Genuine 3-stage openWakeWord on-device inference pipeline built on Google AI Edge LiteRT (`litert`).
 *
 * Audio pipeline:
 *  - Captures 16 kHz, 16-bit Mono PCM frames of 1280 samples (80 ms) via `AudioRecord`.
 *  - Runs a lightweight pure-Kotlin RMS Voice Activity Detection (VAD) gate first so neural
 *    inference sleeps during ambient silence to preserve battery.
 *  - Stage 1: `melspectrogram.tflite` extracts 32-bin mel frames from 1280 PCM samples.
 *  - Stage 2: `embedding_model.tflite` encodes a 76-frame mel window into a 96-dim embedding.
 *  - Stage 3: `hey_bixby.tflite` evaluates the rolling embedding window (`[1, N, 96]`) and
 *    triggers activation when confidence >= threshold.
 */
class OpenWakeWordLiteRtEngine(
    private val context: Context,
    private val onWakeDetected: (confidence: Float) -> Unit,
    private val onError: (String, Boolean) -> Unit
) {
    private var scope: CoroutineScope? = null
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null

    private var melInterpreter: Interpreter? = null
    private var embeddingInterpreter: Interpreter? = null
    private var wakeWordInterpreter: Interpreter? = null

    @Volatile
    private var threshold: Float = 0.55f

    @Volatile
    private var vadGateEnabled: Boolean = true

    private var lastTriggerMillis: Long = 0L

    private val _telemetry = MutableStateFlow(OpenWakeWordTelemetry())
    val telemetry: StateFlow<OpenWakeWordTelemetry> = _telemetry.asStateFlow()

    private val _normalizedRms = MutableStateFlow(0f)
    val normalizedRms: StateFlow<Float> = _normalizedRms.asStateFlow()

    fun updateConfig(threshold: Float, vadGateEnabled: Boolean) {
        this.threshold = threshold.coerceIn(0.30f, 0.95f)
        this.vadGateEnabled = vadGateEnabled
        _telemetry.value = _telemetry.value.copy(
            threshold = this.threshold,
            vadGateEnabled = vadGateEnabled
        )
    }

    fun isModelSetReady(): Boolean = WakeWordModelStore.inspectInventory(context).isComplete

    fun start(): Boolean {
        if (captureJob?.isActive == true) return true

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            onError("Microphone permission is required for openWakeWord detection.", true)
            return false
        }

        if (!loadInterpreters()) {
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            releaseInterpreters()
            onError("Device audio hardware does not support 16kHz PCM capture.", false)
            return false
        }

        val bufferBytes = maxOf(minBuf * 2, FRAME_SAMPLES * 2 * 4)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (e: SecurityException) {
            releaseInterpreters()
            onError("Microphone permission denied for AudioRecord.", true)
            return false
        } catch (e: Exception) {
            releaseInterpreters()
            onError("Unable to initialize AudioRecord: ${e.localizedMessage}", false)
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            releaseInterpreters()
            onError("AudioRecord failed to initialize.", false)
            return false
        }

        audioRecord = recorder
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope

        captureJob = newScope.launch {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            runInferenceLoop(recorder)
        }

        _telemetry.value = _telemetry.value.copy(isRunning = true)
        return true
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        scope?.cancel()
        scope = null

        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        releaseInterpreters()
        _normalizedRms.value = 0f
        _telemetry.value = _telemetry.value.copy(
            isRunning = false,
            vadSpeechActive = false,
            rmsDb = -60f
        )
    }

    private fun loadInterpreters(): Boolean {
        val melBuf = WakeWordModelStore.loadModelBuffer(context, WakeWordModelStore.MEL_MODEL_NAME)
        val embBuf = WakeWordModelStore.loadModelBuffer(context, WakeWordModelStore.EMBEDDING_MODEL_NAME)
        val wakeBuf = WakeWordModelStore.loadModelBuffer(context, WakeWordModelStore.WAKE_WORD_MODEL_NAME)

        if (melBuf == null || embBuf == null || wakeBuf == null) {
            onError(
                "Missing openWakeWord .tflite model files. Import melspectrogram.tflite, embedding_model.tflite, and hey_bixby.tflite in Settings.",
                false
            )
            return false
        }

        return try {
            val opts = Interpreter.Options().apply { setNumThreads(2) }
            melInterpreter = Interpreter(melBuf, opts)
            embeddingInterpreter = Interpreter(embBuf, opts)
            wakeWordInterpreter = Interpreter(wakeBuf, opts)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize LiteRT interpreters", e)
            releaseInterpreters()
            onError("Invalid LiteRT wake-word model file: ${e.localizedMessage}", false)
            false
        }
    }

    private fun releaseInterpreters() {
        runCatching { melInterpreter?.close() }
        runCatching { embeddingInterpreter?.close() }
        runCatching { wakeWordInterpreter?.close() }
        melInterpreter = null
        embeddingInterpreter = null
        wakeWordInterpreter = null
    }

    private fun runInferenceLoop(recorder: AudioRecord) {
        val melInterp = melInterpreter ?: return
        val embInterp = embeddingInterpreter ?: return
        val wakeInterp = wakeWordInterpreter ?: return

        val pcmBuffer = ShortArray(FRAME_SAMPLES)
        val floatFrame = FloatArray(FRAME_SAMPLES)

        // Inspect tensor shapes dynamically to support standard openWakeWord exports
        val melInShape = melInterp.getInputTensor(0).shape()
        val melOutShape = melInterp.getOutputTensor(0).shape()
        val embInShape = embInterp.getInputTensor(0).shape()
        val embOutShape = embInterp.getOutputTensor(0).shape()
        val wakeInShape = wakeInterp.getInputTensor(0).shape()

        val melFramesPerChunk = if (melOutShape.size >= 3) melOutShape[melOutShape.size - 2] else 5
        val melBins = melOutShape.lastOrNull() ?: 32
        val embWindowFrames = if (embInShape.size >= 3) embInShape[1] else 76
        val embDim = embOutShape.lastOrNull() ?: 96
        val wakeWindowFrames = if (wakeInShape.size >= 2) wakeInShape[1] else 16

        // Ring buffers pre-allocated once outside the hot audio loop
        val melHistory = Array(embWindowFrames) { FloatArray(melBins) }
        var melFilled = 0
        var melWriteIdx = 0

        val embHistory = Array(wakeWindowFrames) { FloatArray(embDim) }
        var embFilled = 0
        var embWriteIdx = 0

        val melInputFlat = FloatArray(melInShape.fold(1) { acc, v -> acc * v })
        val melOutputFlat = FloatArray(melOutShape.fold(1) { acc, v -> acc * v })
        val embInput = Array(1) { Array(embWindowFrames) { Array(melBins) { FloatArray(1) } } }
        val embOutputFlat = FloatArray(embOutShape.fold(1) { acc, v -> acc * v })
        val wakeInput = Array(1) { Array(wakeWindowFrames) { FloatArray(embDim) } }
        val wakeOutput = Array(1) { FloatArray(1) }

        var vadHangoverFrames = 0
        var consecutiveHits = 0

        try {
            recorder.startRecording()
            while (scope?.isActive == true && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = recorder.read(pcmBuffer, 0, FRAME_SAMPLES, AudioRecord.READ_BLOCKING)
                if (read <= 0) continue

                // Compute frame energy & dBFS for VAD power gating and UI waveform
                var sumSq = 0.0
                for (i in 0 until read) {
                    val s = pcmBuffer[i].toFloat()
                    floatFrame[i] = s
                    sumSq += (s * s)
                }
                val rmsNorm = (sqrt(sumSq / read) / 32768.0).toFloat().coerceIn(0f, 1f)
                val rmsDb = if (rmsNorm > 1e-5f) (20.0 * log10(rmsNorm.toDouble())).toFloat() else -60f
                _normalizedRms.value = ((rmsDb + 55f) / 45f).coerceIn(0.03f, 1f)

                val speechEnergyDetected = rmsDb > VAD_THRESHOLD_DB
                if (speechEnergyDetected) {
                    vadHangoverFrames = VAD_HANGOVER_FRAMES
                } else if (vadHangoverFrames > 0) {
                    vadHangoverFrames--
                }

                val runNeuralStage = !vadGateEnabled || vadHangoverFrames > 0
                if (!runNeuralStage) {
                    consecutiveHits = 0
                    _telemetry.value = _telemetry.value.copy(
                        vadSpeechActive = false,
                        rmsDb = rmsDb
                    )
                    continue
                }

                // Stage 1: Melspectrogram (supports [1, 1280] or [1, N])
                val copyCount = minOf(read, melInputFlat.size)
                System.arraycopy(floatFrame, 0, melInputFlat, 0, copyCount)
                melInterp.run(melInputFlat, melOutputFlat)

                // Normalize mel features (openWakeWord standard: x / 10.0 + 2.0) and push to mel ring
                for (f in 0 until melFramesPerChunk) {
                    val targetRow = melHistory[melWriteIdx]
                    val srcOffset = f * melBins
                    if (srcOffset + melBins <= melOutputFlat.size) {
                        for (b in 0 until melBins) {
                            targetRow[b] = melOutputFlat[srcOffset + b] / 10.0f + 2.0f
                        }
                    }
                    melWriteIdx = (melWriteIdx + 1) % embWindowFrames
                    if (melFilled < embWindowFrames) melFilled++
                }

                if (melFilled < embWindowFrames) {
                    _telemetry.value = _telemetry.value.copy(vadSpeechActive = true, rmsDb = rmsDb)
                    continue
                }

                // Stage 2: Embedding model over rolling 76-frame mel window
                for (t in 0 until embWindowFrames) {
                    val srcIdx = (melWriteIdx + t) % embWindowFrames
                    val row = melHistory[srcIdx]
                    for (b in 0 until melBins) {
                        embInput[0][t][b][0] = row[b]
                    }
                }
                embInterp.run(embInput, embOutputFlat)

                val embDest = embHistory[embWriteIdx]
                val embCopy = minOf(embDim, embOutputFlat.size)
                System.arraycopy(embOutputFlat, 0, embDest, 0, embCopy)
                embWriteIdx = (embWriteIdx + 1) % wakeWindowFrames
                if (embFilled < wakeWindowFrames) embFilled++

                if (embFilled < wakeWindowFrames) {
                    _telemetry.value = _telemetry.value.copy(vadSpeechActive = true, rmsDb = rmsDb)
                    continue
                }

                // Stage 3: Custom "hey_bixby.tflite" classifier
                for (t in 0 until wakeWindowFrames) {
                    val srcIdx = (embWriteIdx + t) % wakeWindowFrames
                    System.arraycopy(embHistory[srcIdx], 0, wakeInput[0][t], 0, embDim)
                }
                wakeOutput[0][0] = 0f
                wakeInterp.run(wakeInput, wakeOutput)

                val confidence = wakeOutput[0][0].coerceIn(0f, 1f)
                _telemetry.value = _telemetry.value.copy(
                    vadSpeechActive = true,
                    rmsDb = rmsDb,
                    lastConfidence = confidence
                )

                val now = System.currentTimeMillis()
                if (confidence >= threshold && now - lastTriggerMillis >= COOLDOWN_MS) {
                    consecutiveHits++
                    if (consecutiveHits >= REQUIRED_CONSECUTIVE_HITS) {
                        lastTriggerMillis = now
                        consecutiveHits = 0
                        // Release AudioRecord before invoking command recognition
                        runCatching {
                            recorder.stop()
                            recorder.release()
                        }
                        audioRecord = null
                        onWakeDetected(confidence)
                        return
                    }
                } else {
                    consecutiveHits = 0
                }
            }
        } catch (e: Exception) {
            if (scope?.isActive == true) {
                Log.e(TAG, "openWakeWord inference loop error", e)
                onError("Wake-word audio loop error: ${e.localizedMessage}", false)
            }
        }
    }

    companion object {
        private const val TAG = "OpenWakeWordLiteRt"
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1280 // 80 ms per frame
        private const val VAD_THRESHOLD_DB = -44f
        private const val VAD_HANGOVER_FRAMES = 18 // ~1.44 s hangover after speech stops
        private const val REQUIRED_CONSECUTIVE_HITS = 2
        private const val COOLDOWN_MS = 2200L
    }
}
