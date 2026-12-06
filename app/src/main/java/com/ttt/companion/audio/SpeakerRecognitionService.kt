package com.ttt.companion.audio

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Handles CAM++ ONNX speaker embedding extraction, voice profile enrollment quality control,
 * threshold calibration, immutable anchor protection, adaptive pool updates, and speaker verification.
 */
class SpeakerRecognitionService(private val context: Context) {

    private val TAG = "SpeakerRecognition"

    private var extractor: SpeakerEmbeddingExtractor? = null

    private val anchors = mutableListOf<FloatArray>()
    private val dynamicPool = mutableListOf<FloatArray>()
    private var calibratedThreshold = 0.50f

    // Logistic decision head weights: (cosine, duration, snr, context, bias)
    private var weights = floatArrayOf(8.0f, 0.5f, 0.1f, 1.2f, -4.5f)

    data class VerificationResult(
        val isOwner: Boolean,
        val similarity: Float,
        val threshold: Float,
        val confidenceScore: Float
    )

    data class EnrollmentQualityResult(
        val isValid: Boolean,
        val minSimilarity: Float,
        val averageSimilarity: Float,
        val calibratedThreshold: Float,
        val message: String
    )

    suspend fun init(): Boolean = withContext(Dispatchers.IO) {
        try {
            val modelFile = File(context.filesDir, "${AudioConfig.SPEAKER_DIR}/${AudioConfig.SPEAKER_MODEL_FILE}")
            if (!modelFile.exists() || modelFile.length() < 1024) {
                Log.w(TAG, "Speaker model file missing or corrupted: ${modelFile.absolutePath}")
                return@withContext false
            }

            val config = SpeakerEmbeddingExtractorConfig(
                model = modelFile.absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu"
            )

            extractor = SpeakerEmbeddingExtractor(config = config)
            Log.i(TAG, "SpeakerEmbeddingExtractor (CAM++) initialized successfully")

            loadProfileFromDisk()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize SpeakerRecognitionService", e)
            false
        }
    }

    fun isReady(): Boolean = extractor != null && anchors.isNotEmpty()

    /**
     * Extracts speaker embedding vector from 16kHz float PCM samples.
     */
    suspend fun extract(samples: FloatArray, sampleRate: Int = AudioConfig.STT_SAMPLE_RATE): FloatArray? =
        withContext(Dispatchers.IO) {
            val ext = extractor ?: run {
                Log.e(TAG, "extract() called before init()")
                return@withContext null
            }
            if (samples.isEmpty()) return@withContext null

            try {
                val stream = ext.createStream()
                stream.acceptWaveform(samples = samples, sampleRate = sampleRate)
                stream.inputFinished()
                if (!ext.isReady(stream)) {
                    stream.release()
                    return@withContext null
                }
                val embedding = ext.compute(stream)
                stream.release()
                embedding
            } catch (e: Exception) {
                Log.e(TAG, "Failed to extract speaker embedding", e)
                null
            }
        }

    /**
     * Computes Cosine Similarity between two float vectors.
     */
    fun cosineSimilarity(v1: FloatArray, v2: FloatArray): Float {
        if (v1.size != v2.size || v1.isEmpty()) return 0f
        var dot = 0.0f
        var norm1 = 0.0f
        var norm2 = 0.0f
        for (i in v1.indices) {
            dot += v1[i] * v2[i]
            norm1 += v1[i] * v1[i]
            norm2 += v2[i] * v2[i]
        }
        val denom = sqrt(norm1) * sqrt(norm2)
        return if (denom > 1e-6f) (dot / denom).coerceIn(-1.0f, 1.0f) else 0f
    }

    /**
     * Enrollment Quality Control: verifies 4–6 sample embeddings for consistency,
     * computes initial threshold, and saves profile to disk.
     */
    suspend fun processEnrollment(utteranceEmbeddings: List<FloatArray>): EnrollmentQualityResult =
        withContext(Dispatchers.IO) {
            if (utteranceEmbeddings.size < 4) {
                return@withContext EnrollmentQualityResult(
                    isValid = false,
                    minSimilarity = 0f,
                    averageSimilarity = 0f,
                    calibratedThreshold = 0.50f,
                    message = "Please record at least 4 voice samples."
                )
            }

            val sims = mutableListOf<Float>()
            for (i in utteranceEmbeddings.indices) {
                for (j in i + 1 until utteranceEmbeddings.size) {
                    sims.add(cosineSimilarity(utteranceEmbeddings[i], utteranceEmbeddings[j]))
                }
            }

            val minSim = sims.minOrNull() ?: 0f
            val avgSim = sims.average().toFloat()

            if (minSim < 0.55f) {
                return@withContext EnrollmentQualityResult(
                    isValid = false,
                    minSimilarity = minSim,
                    averageSimilarity = avgSim,
                    calibratedThreshold = 0.50f,
                    message = "Voice samples were inconsistent (min score: ${"%.2f".format(minSim)}). Please re-record in a quiet room."
                )
            }

            val std = sqrt(sims.map { (it - avgSim).pow(2) }.average()).toFloat()
            val threshold = (avgSim - 2.5f * std).coerceIn(0.35f, 0.65f)

            anchors.clear()
            anchors.addAll(utteranceEmbeddings)
            dynamicPool.clear()
            calibratedThreshold = threshold

            saveProfileToDisk()

            Log.i(TAG, "Enrollment successful: ${anchors.size} anchors, avgSim=${"%.2f".format(avgSim)}, threshold=${"%.2f".format(threshold)}")

            EnrollmentQualityResult(
                isValid = true,
                minSimilarity = minSim,
                averageSimilarity = avgSim,
                calibratedThreshold = threshold,
                message = "Voice profile successfully enrolled!"
            )
        }

    /**
     * Verifies whether [samples] match the enrolled owner profile.
     */
    suspend fun verify(
        samples: FloatArray,
        durationSec: Float,
        isContextActive: Boolean
    ): VerificationResult = withContext(Dispatchers.IO) {
        val emb = extract(samples) ?: return@withContext VerificationResult(false, 0f, calibratedThreshold, 0f)
        verifyEmbedding(emb, durationSec, samplesRms(samples), isContextActive)
    }

    /**
     * Verifies an already extracted speaker [embedding].
     */
    fun verifyEmbedding(
        embedding: FloatArray,
        durationSec: Float,
        snr: Float,
        isContextActive: Boolean
    ): VerificationResult {
        if (anchors.isEmpty()) {
            // No profile enrolled yet -> allow all speech
            return VerificationResult(true, 1.0f, calibratedThreshold, 1.0f)
        }

        val allVectors = anchors + dynamicPool
        var maxSim = -1.0f
        for (v in allVectors) {
            val sim = cosineSimilarity(embedding, v)
            if (sim > maxSim) maxSim = sim
        }

        val contextScore = if (isContextActive) 1.0f else 0.0f
        val logit = weights[0] * maxSim +
                weights[1] * durationSec +
                weights[2] * snr +
                weights[3] * contextScore +
                weights[4]
        val confScore = (1.0f / (1.0f + exp(-logit))).coerceIn(0.0f, 1.0f)

        // Short utterance (< 0.8s) policy
        val effectiveThreshold = if (durationSec < 0.8f && isContextActive) {
            (calibratedThreshold - 0.08f).coerceAtLeast(0.35f)
        } else {
            calibratedThreshold
        }

        val isOwner = maxSim >= effectiveThreshold && confScore >= 0.45f

        if (isOwner) {
            onAccepted(embedding, maxSim)
        }

        return VerificationResult(isOwner, maxSim, effectiveThreshold, confScore)
    }

    /**
     * Adaptive pool update: adds high-confidence embeddings to dynamic pool (max 20).
     */
    private fun onAccepted(embedding: FloatArray, sim: Float) {
        if (sim < calibratedThreshold + 0.15f) return // Guard against borderline accepts

        if (dynamicPool.size < 20) {
            dynamicPool.add(embedding)
        } else {
            // Replace most redundant embedding in dynamic pool
            val redundantIdx = findMostRedundantDynamicIndex()
            if (redundantIdx >= 0) {
                dynamicPool[redundantIdx] = embedding
            }
        }
        saveProfileToDisk()
    }

    private fun findMostRedundantDynamicIndex(): Int {
        if (dynamicPool.isEmpty()) return -1
        var maxAvgSim = -1.0f
        var bestIdx = 0
        for (i in dynamicPool.indices) {
            var sum = 0.0f
            for (j in dynamicPool.indices) {
                if (i != j) sum += cosineSimilarity(dynamicPool[i], dynamicPool[j])
            }
            val avg = sum / max(1, dynamicPool.size - 1)
            if (avg > maxAvgSim) {
                maxAvgSim = avg
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun samplesRms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0f
        for (s in samples) sum += s * s
        return sqrt(sum / samples.size)
    }

    @Synchronized
    private fun saveProfileToDisk() {
        try {
            val file = File(context.filesDir, "speaker_anchors.bin")
            DataOutputStream(FileOutputStream(file)).use { dos ->
                dos.writeInt(anchors.size)
                dos.writeInt(dynamicPool.size)
                dos.writeFloat(calibratedThreshold)

                for (w in weights) dos.writeFloat(w)

                for (vec in anchors) {
                    dos.writeInt(vec.size)
                    for (f in vec) dos.writeFloat(f)
                }

                for (vec in dynamicPool) {
                    dos.writeInt(vec.size)
                    for (f in vec) dos.writeFloat(f)
                }
            }
            Log.d(TAG, "Saved speaker profile to disk (${anchors.size} anchors, ${dynamicPool.size} dynamic)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save speaker profile to disk", e)
        }
    }

    @Synchronized
    private fun loadProfileFromDisk() {
        try {
            val file = File(context.filesDir, "speaker_anchors.bin")
            if (!file.exists()) return

            DataInputStream(FileInputStream(file)).use { dis ->
                val anchorCount = dis.readInt()
                val dynamicCount = dis.readInt()
                calibratedThreshold = dis.readFloat()

                for (i in weights.indices) weights[i] = dis.readFloat()

                anchors.clear()
                for (i in 0 until anchorCount) {
                    val size = dis.readInt()
                    val vec = FloatArray(size) { dis.readFloat() }
                    anchors.add(vec)
                }

                dynamicPool.clear()
                for (i in 0 until dynamicCount) {
                    val size = dis.readInt()
                    val vec = FloatArray(size) { dis.readFloat() }
                    dynamicPool.add(vec)
                }
            }
            Log.i(TAG, "Loaded speaker profile from disk (${anchors.size} anchors, ${dynamicPool.size} dynamic, threshold=${"%.2f".format(calibratedThreshold)})")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load speaker profile from disk", e)
        }
    }

    fun hasEnrolledProfile(): Boolean = anchors.isNotEmpty()

    fun getCalibratedThreshold(): Float = calibratedThreshold
}
