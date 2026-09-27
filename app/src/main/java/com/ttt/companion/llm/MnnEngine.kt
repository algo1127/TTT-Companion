package com.ttt.companion.llm

import android.content.Context
import android.util.Log
import com.ttt.companion.model.CharacterProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Alibaba MNN Engine implementation using Maven dependency com.alibaba.android:mnn and JNI native bridge.
 */
class MnnEngine(private val context: Context) : LlmEngine {
    private val TAG = "MnnEngine"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _events = MutableSharedFlow<LlmEngine.Event>(extraBufferCapacity = 64)
    override val events = _events.asSharedFlow()

    override val engineName: String = "Alibaba MNN"
    override val computeUnit: String 
        get() = currentComputeUnit

    private var currentComputeUnit: String = "Vulkan / CPU"
    private var isLoaded: Boolean = false
    private var loadedModelDir: String? = null
    private var currentProfile: CharacterProfile? = null
    private var isGenerating: Boolean = false

    companion object {
        init {
            try {
                System.loadLibrary("MNN")
                System.loadLibrary("llm")
                System.loadLibrary("mnn_jni")
                Log.i("MnnEngine", "Successfully loaded MNN native libraries")
            } catch (e: UnsatisfiedLinkError) {
                Log.e("MnnEngine", "Failed to load MNN native libraries", e)
            }
        }
    }

    private external fun nativeInit(modelPath: String, contextSize: Int): Boolean
    private external fun nativeGenerate(prompt: String, callback: TokenCallback)
    private external fun nativeStop()
    private external fun nativeRelease()

    inner class TokenCallback(private val onTokenReceived: (String) -> Unit) {
        @Suppress("unused")
        fun onToken(token: String) {
            if (isGenerating) {
                onTokenReceived(token)
            }
        }
    }

    override suspend fun loadModel(profile: CharacterProfile, contextSize: Int): LlmService.LoadState {
        val modelDir = File(profile.modelPath).parentFile ?: File(profile.modelPath)
        
        if (isLoaded && loadedModelDir == modelDir.absolutePath) {
            return LlmService.LoadState.Ready
        }

        unload()

        return try {
            if (!modelDir.exists()) {
                return LlmService.LoadState.Error("MNN model directory not found: ${modelDir.absolutePath}")
            }

            val configFile = File(modelDir, "llm_config.json")
            if (!configFile.exists()) {
                return LlmService.LoadState.Error("MNN llm_config.json missing in ${modelDir.absolutePath}")
            }

            Log.i(TAG, "Initializing MNN JNI SDK from ${configFile.absolutePath} with contextSize=$contextSize")
            
            val success = nativeInit(configFile.absolutePath, contextSize)
            if (!success) {
                return LlmService.LoadState.Error("Failed to initialize native MNN engine")
            }
            
            isLoaded = true
            loadedModelDir = modelDir.absolutePath
            currentProfile = profile
            currentComputeUnit = "Vulkan / CPU"

            _events.emit(LlmEngine.Event.Loaded)
            LlmService.LoadState.Ready
        } catch (e: Exception) {
            Log.e(TAG, "MNN Load error", e)
            LlmService.LoadState.Error(e.message ?: "Unknown MNN initialization error")
        }
    }

    override suspend fun predict(
        prompt: String,
        tempOverride: Float?,
        stopWords: List<String>,
        useCache: Boolean,
        imagePath: String?,
        maxImageDim: Int
    ) {
        if (!isLoaded) throw IllegalStateException("MnnEngine not initialized")
        
        scope.launch {
            val startTime = System.currentTimeMillis()
            var firstTokenTime = 0L
            var tokenCount = 0
            isGenerating = true

            try {
                _events.emit(LlmEngine.Event.Started)

                val callback = TokenCallback { token ->
                    if (!isGenerating) return@TokenCallback
                    if (firstTokenTime == 0L) {
                        firstTokenTime = System.currentTimeMillis()
                    }
                    tokenCount++
                    _events.tryEmit(LlmEngine.Event.Ongoing(token))
                }

                Log.i(TAG, "Sending full ChatML prompt to MNN (length=${prompt.length})")
                nativeGenerate(prompt, callback)

                val totalTime = System.currentTimeMillis() - startTime
                val ttft = if (firstTokenTime > 0) firstTokenTime - startTime else totalTime
                val tps = if (totalTime > 0) (tokenCount * 1000f) / totalTime else 0f

                val metrics = LlmEngine.Metrics(
                    ttft = ttft,
                    totalTime = totalTime,
                    tokenCount = tokenCount,
                    tokensPerSec = tps
                )

                _events.emit(LlmEngine.Event.Done(metrics))
            } catch (e: Exception) {
                Log.e(TAG, "Prediction error", e)
                _events.emit(LlmEngine.Event.Error(e.message ?: "MNN prediction error"))
            } finally {
                isGenerating = false
            }
        }
    }

    override fun unload() {
        if (isLoaded) {
            try {
                nativeRelease()
            } catch (e: Exception) {
                Log.e(TAG, "Error releasing native engine", e)
            }
        }
        isLoaded = false
        loadedModelDir = null
        currentProfile = null
        isGenerating = false
    }

    override suspend fun stop() {
        isGenerating = false
        try {
            nativeStop()
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping native engine", e)
        }
    }
}
