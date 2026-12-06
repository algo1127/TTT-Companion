package com.ttt.companion.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Streaming VAD pipeline with circular pre-roll buffer, multi-stage endpointing,
 * speculative Whisper transcription overlap, dynamic patience heuristics, and speaker verification.
 */
class VadAudioPipeline(
    private val context: Context,
    private val sttService: SttService,
    private val speakerService: SpeakerRecognitionService
) {

    private val TAG = "VadAudioPipeline"

    enum class PipelineState { IDLE, CAPTURING, SOFT_END }
    enum class UtteranceState { IDLE, LISTENING, TRANSCRIBING }

    @Volatile var pipelineState = PipelineState.IDLE
        private set

    @Volatile var isHandsFreeEnabled = false
    @Volatile var isTtsActive = false
    @Volatile private var conversationTurnActive = false

    private val preRollBuffer = PreRollBuffer(AudioConfig.STT_SAMPLE_RATE)
    private var vad: Vad? = null

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var audioLoopJob: Job? = null
    private var speculativeJob: Job? = null

    private val utteranceSamples = mutableListOf<Float>()
    private var bufferVersion = 0L
    private var lastVoiceSample = 0L
    private var ttsEndSample = 0L
    private var confirmedSpeech = false
    private var noiseFloor = 0.02f
    private var voicedStreak = 0

    private var speculativeResult: SpeculativeResult? = null

    private var amplitudeListener: ((Float) -> Unit)? = null
    private var onSpeechRecognizedListener: ((String) -> Unit)? = null
    private var onUtteranceStateChangedListener: ((UtteranceState) -> Unit)? = null

    data class SpeculativeResult(
        val embedding: FloatArray?,
        val version: Long
    )


    fun setAmplitudeListener(listener: ((Float) -> Unit)?) {
        amplitudeListener = listener
    }

    fun setOnSpeechRecognizedListener(listener: ((String) -> Unit)?) {
        onSpeechRecognizedListener = listener
    }

    fun setOnUtteranceStateChangedListener(listener: ((UtteranceState) -> Unit)?) {
        onUtteranceStateChangedListener = listener
    }

    fun beginConversationTurn() {
        conversationTurnActive = true
    }

    fun finishConversationTurn() {
        conversationTurnActive = false
        onUtteranceStateChangedListener?.invoke(UtteranceState.IDLE)
    }

    fun initVad(): Boolean {
        return try {
            val vadFile = File(context.filesDir, "${AudioConfig.VAD_DIR}/${AudioConfig.VAD_MODEL_FILE}")
            if (!vadFile.exists() || vadFile.length() < 1024) {
                Log.w(TAG, "Silero VAD model missing: ${vadFile.absolutePath}")
                return false
            }

            val vadConfig = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadFile.absolutePath,
                    threshold = 0.5f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.25f,
                    windowSize = 512
                ),
                sampleRate = AudioConfig.STT_SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false
            )

            vad = Vad(config = vadConfig)
            Log.i(TAG, "Silero VAD initialized successfully")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Silero VAD", e)
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun startPipeline() {
        if (audioLoopJob?.isActive == true) return

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "RECORD_AUDIO permission not granted")
            return
        }

        audioLoopJob = scope.launch {
            runAudioLoop()
        }
        Log.i(TAG, "Streaming VAD Audio Pipeline started")
    }

    fun stopPipeline() {
        audioLoopJob?.cancel()
        audioLoopJob = null
        speculativeJob?.cancel()
        speculativeJob = null
        pipelineState = PipelineState.IDLE
        utteranceSamples.clear()
        preRollBuffer.clear()
        conversationTurnActive = false
        Log.i(TAG, "Streaming VAD Audio Pipeline stopped")
    }

    fun notifyTtsState(active: Boolean) {
        isTtsActive = active
        if (active) {
            ttsEndSample = preRollBuffer.now()
            if (pipelineState != PipelineState.IDLE) {
                resetToIdle()
            }
        } else {
            ttsEndSample = preRollBuffer.now()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runAudioLoop() {
        val sampleRate = AudioConfig.STT_SAMPLE_RATE
        val channelCfg = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val frameSize = 512 // 32ms frames @ 16kHz
        val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelCfg, encoding).coerceAtLeast(4096)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate, channelCfg, encoding, minBufferSize
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord init failed")
            recorder.release()
            return
        }

        val readBuffer = ShortArray(frameSize)
        val floatFrame = FloatArray(frameSize)

        try {
            recorder.startRecording()

            while (scope.isActive) {
                val read = recorder.read(readBuffer, 0, frameSize)
                if (read <= 0) continue

                var sumSq = 0.0f
                for (i in 0 until read) {
                    val norm = readBuffer[i] / 32768.0f
                    floatFrame[i] = norm
                    sumSq += norm * norm
                }
                val frameRms = sqrt(sumSq / read)
                amplitudeListener?.invoke((frameRms * 4.0f).coerceIn(0.0f, 1.0f))

                preRollBuffer.write(floatFrame)

                processFrame(floatFrame, frameRms)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Audio loop error", e)
        } finally {
            try { recorder.stop() } catch (_: Exception) {}
            recorder.release()
        }
    }

    private fun processFrame(frame: FloatArray, frameRms: Float) {
        if (isTtsActive || conversationTurnActive) {
            voicedStreak = 0
            return
        }

        // RMS voiced energy detection: 3x noise floor threshold
        val voiced = frameRms > (noiseFloor * 3.0f).coerceAtLeast(0.015f)

        if (!voiced && pipelineState == PipelineState.IDLE) {
            // Update dynamic noise floor baseline during idle silence
            noiseFloor = (0.98f * noiseFloor + 0.02f * frameRms).coerceIn(0.005f, 0.1f)
        }

        if (voiced) {
            lastVoiceSample = preRollBuffer.now()
            voicedStreak++
        } else {
            voicedStreak = 0
        }

        when (pipelineState) {
            PipelineState.IDLE -> {
                if (voicedStreak >= 3 && isHandsFreeEnabled && !isTtsActive) {
                    // Start capture: seed utterance with pre-roll buffer from after last TTS end
                    val seedStart = max(0L, max(preRollBuffer.now() - 16000L, ttsEndSample))
                    val seed = preRollBuffer.snapshot(after = seedStart)
                    utteranceSamples.clear()
                    utteranceSamples.addAll(seed.toList())

                    bufferVersion++
                    confirmedSpeech = false
                    vad?.clear()

                    pipelineState = PipelineState.CAPTURING
                    onUtteranceStateChangedListener?.invoke(UtteranceState.LISTENING)
                    Log.d(TAG, "State -> CAPTURING (seeded ${seed.size} samples)")
                }
            }

            PipelineState.CAPTURING -> {
                utteranceSamples.addAll(frame.toList())

                vad?.acceptWaveform(frame)
                while (vad != null && !vad!!.empty()) {
                    vad!!.pop()
                    confirmedSpeech = true
                }

                val silenceMs = (preRollBuffer.now() - lastVoiceSample) * 1000L / AudioConfig.STT_SAMPLE_RATE

                if (confirmedSpeech && silenceMs >= 600L) {
                    pipelineState = PipelineState.SOFT_END
                    Log.d(TAG, "State -> SOFT_END (speech confirmed, silence=${silenceMs}ms)")

                    val snap = utteranceSamples.toFloatArray()
                    val ver = bufferVersion

                    speculativeJob?.cancel()
                    speculativeJob = scope.launch {
                        val embedding = if (speakerService.hasEnrolledProfile()) {
                            speakerService.extract(snap)
                        } else null
                        if (isActive && ver == bufferVersion) {
                            speculativeResult = SpeculativeResult(embedding, ver)
                            Log.d(TAG, "Speculative speaker embedding cached")
                        }
                    }
                }

                if (utteranceSamples.size > AudioConfig.STT_SAMPLE_RATE * 20) {
                    Log.w(TAG, "Utterance exceeded 20s hard cap — finalizing")
                    finalizeUtterance()
                }
            }

            PipelineState.SOFT_END -> {
                utteranceSamples.addAll(frame.toList())

                if (voiced) {
                    // Instant RMS resume!
                    speculativeJob?.cancel()
                    speculativeJob = null
                    speculativeResult = null
                    pipelineState = PipelineState.CAPTURING
                    Log.d(TAG, "SOFT_END -> Resumed to CAPTURING via RMS energy spike")
                } else {
                    val silenceMs = (preRollBuffer.now() - lastVoiceSample) * 1000L / AudioConfig.STT_SAMPLE_RATE
                    if (silenceMs >= 1400L) {
                        Log.d(TAG, "Finalizing utterance after ${silenceMs}ms of silence")
                        finalizeUtterance()
                    }
                }
            }
        }
    }

    private fun finalizeUtterance() {
        if (pipelineState == PipelineState.IDLE) return

        val audio = utteranceSamples.toFloatArray()
        val ver = bufferVersion
        val spec = speculativeResult?.takeIf { it.version == ver }

        conversationTurnActive = true
        onUtteranceStateChangedListener?.invoke(UtteranceState.TRANSCRIBING)
        resetToIdle()

        scope.launch {
            try {
                val hasEnrolledProfile = speakerService.hasEnrolledProfile()
                val embedding = if (hasEnrolledProfile) {
                    spec?.embedding ?: speakerService.extract(audio)
                } else null
                val durationSec = audio.size.toFloat() / AudioConfig.STT_SAMPLE_RATE

                if (hasEnrolledProfile && embedding != null) {
                    val verification = speakerService.verifyEmbedding(
                        embedding = embedding,
                        durationSec = durationSec,
                        snr = 1.0f,
                        isContextActive = true
                    )

                    if (!verification.isOwner) {
                        Log.w(TAG, "Speaker verification rejected turn (sim=${"%.2f".format(verification.similarity)} < thresh=${"%.2f".format(verification.threshold)})")
                        finishConversationTurn()
                        return@launch
                    }
                }

                val text = sttService.transcribe(audio)

                if (text.isBlank() || isWhisperSilenceHallucination(text)) {
                    Log.d(TAG, "Discarding blank or hallucination transcript: \"$text\"")
                    finishConversationTurn()
                    return@launch
                }

                Log.i(TAG, "Accepted Turn: \"$text\"")
                onUtteranceStateChangedListener?.invoke(UtteranceState.IDLE)
                onSpeechRecognizedListener?.invoke(text) ?: finishConversationTurn()
            } catch (e: kotlinx.coroutines.CancellationException) {
                finishConversationTurn()
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to process captured utterance", e)
                finishConversationTurn()
            }
        }
    }

    private fun resetToIdle() {
        pipelineState = PipelineState.IDLE
        utteranceSamples.clear()
        speculativeJob?.cancel()
        speculativeJob = null
        speculativeResult = null
        confirmedSpeech = false
        voicedStreak = 0
    }

    private fun isWhisperSilenceHallucination(text: String): Boolean {
        val lower = text.lowercase().trim()
        val hallucinations = listOf(
            "you", "thank you.", "thank you", "subtitles by",
            "thank you for watching", "bye.", "subscribe", "[blank_audio]"
        )
        return hallucinations.any { lower == it || lower.startsWith(it) }
    }

    fun release() {
        stopPipeline()
        vad?.release()
        vad = null
    }
}
