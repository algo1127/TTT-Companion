package com.ttt.companion.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import kotlinx.coroutines.*
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File

/**
 * Text-to-speech using sherpa-onnx with the Kokoro v0.19 model and Voice FX DSP.
 */
class TtsService(private val context: Context) {

    private val TAG = "TtsService"

    private var tts: OfflineTts? = null
    private val ttsLock = Any()
    private var currentTrack: AudioTrack? = null
    private var stopFlag = false
    private var amplitudeListener: ((Float) -> Unit)? = null

    fun setAmplitudeListener(listener: ((Float) -> Unit)?) {
        amplitudeListener = listener
    }

    // Sequential Queuing to ensure order
    private val textQueue = mutableListOf<String>()
    private val audioQueue = mutableListOf<FloatArray>()
    private var isProcessingQueue = false
    private var isPlayingQueue = false
    private var queueSampleRate = 24000
    private var currentVoiceId = 0
    private var currentSpeed = 1.0f
    private var currentPitch = 1.0f
    private var currentFormant = 1.0f
    private var currentDrive = 0.2f

    sealed class LoadState {
        data object Idle    : LoadState()
        data object Loading : LoadState()
        data object Ready   : LoadState()
        data class Error(val message: String) : LoadState()
    }

    /**
     * Load the Kokoro ONNX model, optionally creating an N-way blended voice recipe.
     */
    suspend fun init(
        referenceWavPath: String, 
        lang: String = "en-us",
        recipe: VoiceRecipe? = null
    ): LoadState = withContext(Dispatchers.IO) {
        try {
            val modelDir    = File(context.filesDir, AudioConfig.TTS_DIR)
            val modelFile   = File(modelDir, AudioConfig.TTS_MODEL_FILE)
            val voicesFile  = File(modelDir, AudioConfig.TTS_VOICES_FILE)
            val tokensFile  = File(modelDir, AudioConfig.TTS_TOKENS_FILE)
            val dataTarFile = File(modelDir, AudioConfig.TTS_DATA_TAR_BZ2)
            val dataDir     = File(modelDir, AudioConfig.TTS_DATA_DIR)

            for (f in listOf(modelFile, voicesFile, tokensFile, dataTarFile)) {
                if (!f.exists()) {
                    Log.e(TAG, "Missing TTS model file: ${f.absolutePath}")
                    return@withContext LoadState.Error("Missing: ${f.name}")
                }
                if (f.length() == 0L) {
                    Log.e(TAG, "TTS file is empty: ${f.absolutePath}")
                    f.delete()
                    return@withContext LoadState.Error("Empty: ${f.name}")
                }
            }

            // Extract espeak-ng-data if not already present
            if (!dataDir.exists()) {
                Log.d(TAG, "Extracting espeak-ng-data.tar.bz2...")
                untar(dataTarFile, modelDir)
            }

            // Handle N-way Voice Blending if requested
            var activeVoicesPath = voicesFile.absolutePath
            Log.d(TAG, "Voices file size: ${voicesFile.length()} bytes")

            if (recipe != null) {
                try {
                    val customVoicesFile = File(modelDir, "voices_custom.bin")
                    blendVoices(voicesFile, customVoicesFile, recipe, targetSid = 0)
                    activeVoicesPath = customVoicesFile.absolutePath
                    Log.i(TAG, "N-way blended voice created at SID 0")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to blend voices, using original", e)
                }
            }

            // Map language to lexicon
            val lexiconFile = when (lang.lowercase()) {
                "en-us" -> File(modelDir, AudioConfig.TTS_LEXICON_EN_US)
                "en-gb" -> File(modelDir, AudioConfig.TTS_LEXICON_EN_GB)
                "zh"    -> File(modelDir, AudioConfig.TTS_LEXICON_ZH)
                else    -> null
            }

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = modelFile.absolutePath,
                        voices = activeVoicesPath,
                        tokens = tokensFile.absolutePath,
                        dataDir = dataDir.absolutePath,
                        lexicon = lexiconFile?.absolutePath ?: "",
                        lang = lang
                    ),
                    numThreads = 6,
                    debug      = false,
                    provider   = "cpu"
                ),
                maxNumSentences = 1
            )

            synchronized(ttsLock) {
                val replacement = OfflineTts(null, config)
                val previous = tts
                tts = replacement
                previous?.free()
            }
            Log.i(TAG, "Kokoro TTS loaded successfully")

            LoadState.Ready
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load TTS", e)
            LoadState.Error(e.message ?: "Unknown TTS init error")
        }
    }

    data class VoiceRecipe(val weights: Map<Int, Float>)   // sid -> weight

    private fun blendVoices(source: File, target: File, recipe: VoiceRecipe, targetSid: Int) {
        val bytes = source.readBytes()
        require(bytes.size % 522_240 == 0) { "Not a Kokoro voices.bin" }
        val vectorSize = 522_240
        val floatCount = vectorSize / 4
        val total = recipe.weights.values.sum()
        require(total > 0f) { "weights must sum > 0" }

        val src = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val out = bytes.copyOf()
        val dst = java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until floatCount) {
            var acc = 0f
            for ((sid, w) in recipe.weights) {
                acc += src.getFloat(sid * vectorSize + i * 4) * (w / total)
            }
            dst.putFloat(targetSid * vectorSize + i * 4, acc)
        }
        target.writeBytes(out)
    }

    private fun untar(tarBz2File: File, targetDir: File) {
        tarBz2File.inputStream().use { fis ->
            BZip2CompressorInputStream(fis).use { bzIn ->
                TarArchiveInputStream(bzIn).use { tarIn ->
                    var entry = tarIn.nextEntry
                    while (entry != null) {
                        val file = File(targetDir, entry.name)
                        if (entry.isDirectory) {
                            file.mkdirs()
                        } else {
                            file.parentFile?.mkdirs()
                            file.outputStream().use { fos ->
                                tarIn.copyTo(fos)
                            }
                        }
                        entry = tarIn.nextEntry
                    }
                }
            }
        }
    }

    private fun sanitizeTextForTts(raw: String): String {
        return raw
            .replace(Regex("\\[expr:[^]]*\\]"), "")
            .replace(Regex("[\\p{So}\\p{Cn}\\p{Cs}\\x{1F300}-\\x{1F9FF}\\x{2600}-\\x{26FF}\\x{2700}-\\x{27BF}]"), "")
            .replace("“", "\"").replace("”", "\"")
            .replace("‘", "'").replace("’", "'")
            .replace("—", " ").replace("–", " ")
            .replace("…", "...")
            .replace(Regex("[^a-zA-Z0-9.,!?'\"\\s-]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    suspend fun speak(text: String, voiceId: Int = 0, speed: Float = 1.0f, pitch: Float = 1.0f, formant: Float = 1.0f, drive: Float = 0.2f) = withContext(Dispatchers.IO) {
        try {
            stopFlag = false
            val sanitized = sanitizeTextForTts(text)
            if (sanitized.isBlank()) return@withContext

            Log.d(TAG, "Generating TTS for: \"$sanitized\" (voice=$voiceId, speed=$speed, pitch=$pitch, formant=$formant)")
            val audio = generate(sanitized, voiceId, speed) ?: run {
                Log.e(TAG, "speak() called before init()")
                return@withContext
            }
            
            if (stopFlag) {
                Log.d(TAG, "TTS generation cancelled by user")
                return@withContext
            }

            val processed = AudioDsp.processVoice(audio.samples, audio.sampleRate, VoiceCfg(pitch = pitch, formant = formant, drive = drive))
            Log.d(TAG, "TTS done — ${processed.size} samples @ ${audio.sampleRate} Hz")
            playPcm(processed, audio.sampleRate)
        } catch (e: Exception) {
            Log.e(TAG, "TTS speak error", e)
        }
    }

    suspend fun enqueue(text: String, voiceId: Int = 0, speed: Float = 1.0f, pitch: Float = 1.0f, formant: Float = 1.0f, drive: Float = 0.2f) = withContext(Dispatchers.IO) {
        synchronized(textQueue) {
            textQueue.add(text)
            currentVoiceId = voiceId
            currentSpeed = speed
            currentPitch = pitch
            currentFormant = formant
            currentDrive = drive
        }
        
        if (!isProcessingQueue) {
            startSynthesisWorker()
        }
    }

    private fun startSynthesisWorker() {
        if (isProcessingQueue) return
        isProcessingQueue = true
        
        CoroutineScope(Dispatchers.IO).launch {
            try {
                while (true) {
                    val text = synchronized(textQueue) {
                        if (textQueue.isEmpty()) null else textQueue.removeAt(0)
                    } ?: break
                    
                    val sanitized = sanitizeTextForTts(text)
                    if (sanitized.isBlank()) continue

                    Log.d(TAG, "Synthesizing: \"$sanitized\"")
                    val audio = generate(sanitized, currentVoiceId, currentSpeed) ?: continue
                    val processed = AudioDsp.processVoice(audio.samples, audio.sampleRate, VoiceCfg(pitch = currentPitch, formant = currentFormant, drive = currentDrive))
                    
                    synchronized(audioQueue) {
                        audioQueue.add(processed)
                        queueSampleRate = audio.sampleRate
                    }
                    Log.d(TAG, "Synthesis complete. Queue size: ${audioQueue.size}")
                }
            } finally {
                isProcessingQueue = false
            }
        }
    }

    suspend fun playQueue(pitch: Float = 1.0f, expectedSentences: Int = 0) = withContext(Dispatchers.IO) {
        if (isPlayingQueue) return@withContext
        isPlayingQueue = true
        stopFlag = false
        
        // Wait until all expected sentences are synthesized in audioQueue (or synthesis worker finishes)
        val waitStart = System.currentTimeMillis()
        while ((expectedSentences > 0 && synchronized(audioQueue) { audioQueue.size < expectedSentences }) && 
               (isProcessingQueue || synchronized(textQueue) { textQueue.isNotEmpty() })) {
            if (System.currentTimeMillis() - waitStart > 10000) break
            if (stopFlag) break
            Thread.sleep(50)
        }
        
        var playedCount = 0
        val startWaitTime = System.currentTimeMillis()
        
        try {
            while ((expectedSentences > 0 && playedCount < expectedSentences) || audioQueue.isNotEmpty()) {
                val samples = synchronized(audioQueue) {
                    if (audioQueue.isEmpty()) null else audioQueue.removeAt(0)
                }
                
                if (samples != null) {
                    playPcm(samples, queueSampleRate)
                    playedCount++
                } else {
                    if (System.currentTimeMillis() - startWaitTime > 15000) {
                        Log.w(TAG, "playQueue timed out")
                        break 
                    }
                    if (stopFlag) break
                    Thread.sleep(50)
                }
            }
        } finally {
            isPlayingQueue = false
            synchronized(textQueue) { textQueue.clear() }
        }
    }

    private fun generate(text: String, voiceId: Int, speed: Float) = synchronized(ttsLock) {
        tts?.generate(text = text, sid = voiceId, speed = speed)
    }

    private fun playPcm(samples: FloatArray, sampleRate: Int) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuf, samples.size * 4))
            .build()

        currentTrack = track
        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        track.play()

        // Align lip sync with speaker hardware audio startup latency (~40ms)
        try {
            Thread.sleep(40)
        } catch (_: Exception) {}

        val totalFrames = samples.size
        val windowSize = (sampleRate * 0.045f).toInt()
        while (track.playbackHeadPosition < totalFrames && !stopFlag) {
            val head = track.playbackHeadPosition.coerceIn(0, totalFrames - 1)
            val end = minOf(head + windowSize, totalFrames)
            val count = end - head
            if (count > 0) {
                var sumSquares = 0.0f
                for (i in head until end) {
                    val s = samples[i]
                    sumSquares += s * s
                }
                val rms = (kotlin.math.sqrt(sumSquares / count) * 3.5f).coerceIn(0.0f, 1.0f)
                amplitudeListener?.invoke(rms)
            }
            try {
                Thread.sleep(30)
            } catch (_: Exception) { break }
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) break
        }

        amplitudeListener?.invoke(0.0f)
        try {
            track.stop()
        } catch (_: Exception) {}
        track.release()
        currentTrack = null
    }

    fun stop() {
        Log.i(TAG, "Stop requested for TTS")
        stopFlag = true
        try {
            currentTrack?.let {
                it.pause()
                it.flush()
                it.stop()
                it.release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping AudioTrack: ${e.message}")
        }
        currentTrack = null
    }

    fun clearQueue() {
        stopFlag = true
        synchronized(textQueue) { textQueue.clear() }
        synchronized(audioQueue) { audioQueue.clear() }
    }

    fun release() {
        synchronized(ttsLock) {
            val engine = tts
            tts = null
            engine?.free()
        }
        Log.d(TAG, "TTS released")
    }

    fun isReady() = synchronized(ttsLock) { tts != null }
}
