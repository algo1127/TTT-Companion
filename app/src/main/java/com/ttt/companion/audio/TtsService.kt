package com.ttt.companion.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import kotlinx.coroutines.*
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File

/**
 * Text-to-speech using sherpa-onnx with the Kokoro v0.19 model.
 */
class TtsService(private val context: Context) {

    private val TAG = "TtsService"

    private var tts: OfflineTts? = null
    private val ttsLock = Any()
    private var currentTrack: AudioTrack? = null
    private var stopFlag = false

    // Sequential Queuing to ensure order
    private val textQueue = mutableListOf<String>()
    private val audioQueue = mutableListOf<FloatArray>()
    private var isProcessingQueue = false
    private var isPlayingQueue = false
    private var queueSampleRate = 24000
    private var currentVoiceId = 0
    private var currentSpeed = 1.0f

    sealed class LoadState {
        data object Idle    : LoadState()
        data object Loading : LoadState()
        data object Ready   : LoadState()
        data class Error(val message: String) : LoadState()
    }

    /**
     * Load the Kokoro ONNX model, optionally creating a blended voice.
     */
    suspend fun init(
        referenceWavPath: String, 
        lang: String = "en-us",
        blend: BlendConfig? = null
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

            // Ensure espeak-ng-data directory and phontab exist
            val actualDataDir = when {
                File(dataDir, "phontab").exists() -> dataDir
                File(dataDir, "espeak-ng-data/phontab").exists() -> File(dataDir, "espeak-ng-data")
                else -> {
                    Log.d(TAG, "Extracting or re-extracting espeak-ng-data.tar.bz2...")
                    dataDir.deleteRecursively()
                    untar(dataTarFile, modelDir)
                    if (File(dataDir, "phontab").exists()) dataDir 
                    else if (File(dataDir, "espeak-ng-data/phontab").exists()) File(dataDir, "espeak-ng-data")
                    else dataDir
                }
            }
            Log.d(TAG, "Using espeak-ng-data dir: ${actualDataDir.absolutePath}")

            // Handle Voice Blending if requested
            var activeVoicesPath = voicesFile.absolutePath
            Log.d(TAG, "Voices file size: ${voicesFile.length()} bytes")

            if (blend != null) {
                try {
                    val customVoicesFile = File(modelDir, "voices_custom.bin")
                    createBlendedVoices(voicesFile, customVoicesFile, blend)
                    activeVoicesPath = customVoicesFile.absolutePath
                    Log.i(TAG, "Custom blended voice created at SID ${blend.customSid}")
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to blend voices, using original", e)
                }
            }

            // Map language to lexicon
            val lexiconFile = when (lang.lowercase().replace("_", "-")) {
                "en-us", "en" -> File(modelDir, AudioConfig.TTS_LEXICON_EN_US)
                "en-gb"       -> File(modelDir, AudioConfig.TTS_LEXICON_EN_GB)
                "zh"          -> File(modelDir, AudioConfig.TTS_LEXICON_ZH)
                else          -> File(modelDir, AudioConfig.TTS_LEXICON_EN_US)
            }
            val validLexiconPath = if (lexiconFile.exists() && lexiconFile.length() > 0L) {
                lexiconFile.absolutePath
            } else ""

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = modelFile.absolutePath,
                        voices = activeVoicesPath,
                        tokens = tokensFile.absolutePath,
                        dataDir = actualDataDir.absolutePath,
                        lexicon = validLexiconPath,
                        lang = lang
                    ),
                    numThreads = 2,
                    debug      = false,
                    provider   = "cpu"
                ),
                maxNumSentences = 1
            )

            synchronized(ttsLock) {
                tts?.free()
                tts = OfflineTts(null, config)
            }
            Log.i(TAG, "Kokoro TTS loaded successfully")

            LoadState.Ready
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load TTS", e)
            LoadState.Error(e.message ?: "Unknown TTS init error")
        }
    }

    private fun createBlendedVoices(source: File, target: File, blend: BlendConfig) {
        val originalBytes = source.readBytes()
        val speakerCount = 51 
        val vectorSize = originalBytes.size / speakerCount 
        
        Log.d(TAG, "Blending. File size: ${originalBytes.size}, Speakers: $speakerCount, Vector: $vectorSize bytes")

        val offsetA = blend.voiceASid.coerceIn(0, speakerCount - 1) * vectorSize
        val offsetB = blend.voiceBSid.coerceIn(0, speakerCount - 1) * vectorSize
        val offsetTarget = blend.customSid.coerceIn(0, speakerCount - 1) * vectorSize 
        
        if (offsetA + vectorSize > originalBytes.size || 
            offsetB + vectorSize > originalBytes.size ||
            offsetTarget + vectorSize > originalBytes.size) {
            throw Exception("Voice ID out of range for blending")
        }

        val ratioA = blend.ratio
        val ratioB = 1.0f - ratioA

        val workingBytes = originalBytes.copyOf()
        val floatCount = vectorSize / 4
        for (i in 0 until floatCount) {
            val byteIdx = i * 4
            val valA = java.nio.ByteBuffer.wrap(originalBytes, offsetA + byteIdx, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).float
            val valB = java.nio.ByteBuffer.wrap(originalBytes, offsetB + byteIdx, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).float
            
            val mixed = (valA * ratioA) + (valB * ratioB)
            
            java.nio.ByteBuffer.wrap(workingBytes, offsetTarget + byteIdx, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(mixed)
        }
        target.writeBytes(workingBytes)
    }

    data class BlendConfig(
        val voiceASid: Int,
        val voiceBSid: Int,
        val ratio: Float,
        val customSid: Int
    )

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

    private fun sanitizeText(input: String): String {
        val out = java.lang.StringBuilder()
        for (i in 0 until input.length) {
            val c = input[i]
            val code = c.code
            if ((code in 97..122) || (code in 65..90) || (code in 48..57) || code == 32 || code == 46 || code == 44 || code == 63 || code == 33 || code == 39) {
                out.append(c)
            }
        }
        return out.toString().trim()
    }

    suspend fun speak(text: String, voiceId: Int = 0, speed: Float = 1.0f, pitch: Float = 1.0f) = withContext(Dispatchers.IO) {
        val engine = tts ?: run {
            Log.e(TAG, "speak() called before init()")
            return@withContext
        }

        val cleanText = sanitizeText(text)
        if (cleanText.isEmpty()) return@withContext

        val validVoiceId = voiceId.coerceIn(0, 50)

        try {
            stopFlag = false
            Log.d(TAG, "Generating TTS for: \"$cleanText\" (voice=$validVoiceId, speed=$speed, pitch=$pitch)")
            
            val audio: GeneratedAudio? = synchronized(ttsLock) {
                if (tts == null) null else engine.generate(text = cleanText, sid = validVoiceId, speed = speed)
            }
            if (audio == null) return@withContext

            if (stopFlag) {
                Log.d(TAG, "TTS generation cancelled by user")
                return@withContext
            }

            Log.d(TAG, "TTS done — ${audio.samples.size} samples @ ${audio.sampleRate} Hz")
            playPcm(audio.samples, audio.sampleRate, pitch = pitch)
        } catch (e: Exception) {
            Log.e(TAG, "TTS speak error", e)
        }
    }

    suspend fun enqueue(text: String, voiceId: Int = 0, speed: Float = 1.0f) = withContext(Dispatchers.IO) {
        synchronized(textQueue) {
            textQueue.add(text)
            currentVoiceId = voiceId.coerceIn(0, 50)
            currentSpeed = speed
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
                    
                    val engine = tts ?: continue
                    val cleanText = sanitizeText(text)
                    if (cleanText.isEmpty()) continue
                    
                    Log.d(TAG, "Synthesizing: \"$cleanText\"")
                    val audio: GeneratedAudio? = synchronized(ttsLock) {
                        if (tts == null) null else engine.generate(text = cleanText, sid = currentVoiceId, speed = currentSpeed)
                    }
                    if (audio == null) continue

                    synchronized(audioQueue) {
                        audioQueue.add(audio.samples)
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
        
        var playedCount = 0
        val startWaitTime = System.currentTimeMillis()
        
        try {
            while (playedCount < expectedSentences || audioQueue.isNotEmpty()) {
                val samples = synchronized(audioQueue) {
                    if (audioQueue.isEmpty()) null else audioQueue.removeAt(0)
                }
                
                if (samples != null) {
                    playPcm(samples, queueSampleRate, pitch = pitch)
                    playedCount++
                } else {
                    if (System.currentTimeMillis() - startWaitTime > 15000) {
                        Log.w(TAG, "playQueue timed out")
                        break 
                    }
                    if (stopFlag) break
                    Thread.sleep(100)
                }
            }
        } finally {
            isPlayingQueue = false
            synchronized(textQueue) { textQueue.clear() }
        }
    }

    private fun playPcm(samples: FloatArray, sampleRate: Int, pitch: Float = 1.0f) {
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
            .setBufferSizeInBytes(samples.size * 4)
            .build()

        if (pitch != 1.0f) {
            try {
                val params = track.playbackParams
                params.pitch = pitch
                track.playbackParams = params
            } catch (e: Exception) {
                Log.w(TAG, "Failed to set pitch: ${e.message}")
            }
        }

        currentTrack = track
        track.play()
        
        val chunkSize = 4096
        var written = 0
        while (written < samples.size && !stopFlag) {
            val toWrite = minOf(chunkSize, samples.size - written)
            track.write(samples, written, toWrite, AudioTrack.WRITE_BLOCKING)
            written += toWrite
        }
        
        val frames = samples.size
        while (track.playbackHeadPosition < frames && !stopFlag) {
            try {
                Thread.sleep(10)
            } catch (_: Exception) { break }
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) break
        }

        track.stop()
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
            tts?.free()
            tts = null
        }
        Log.d(TAG, "TTS released")
    }

    fun isReady() = tts != null
}
