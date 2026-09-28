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
                try {
                    System.loadLibrary("MNN_Vulkan")
                    Log.i("MnnEngine", "Loaded MNN_Vulkan backend library")
                } catch (e: UnsatisfiedLinkError) {
                    Log.w("MnnEngine", "MNN_Vulkan library not loaded: ${e.message}")
                }
                try {
                    System.loadLibrary("MNN_CL")
                    Log.i("MnnEngine", "Loaded MNN_CL backend library")
                } catch (e: UnsatisfiedLinkError) {
                    Log.w("MnnEngine", "MNN_CL library not loaded: ${e.message}")
                }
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
    private external fun nativeReset()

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

            val configFile = File(modelDir, "config.json")
            if (!configFile.exists()) {
                return LlmService.LoadState.Error("MNN config.json missing in ${modelDir.absolutePath}")
            }

            try {
                var content = configFile.readText()
                val cacheDir = context.cacheDir.absolutePath

                // Force CPU backend, 6 threads, and high-performance core pinning (power: 1)
                content = content.replace(Regex("\"backend_type\"\\s*:\\s*\"[^\"]+\""), "\"backend_type\": \"cpu\"")
                if (content.contains("\"thread_num\"")) {
                    content = content.replace(Regex("\"thread_num\"\\s*:\\s*\\d+"), "\"thread_num\": 6")
                } else {
                    content = content.trimEnd().removeSuffix("}") + ",\n    \"thread_num\": 6\n}"
                }

                if (content.contains("\"power\"")) {
                    content = content.replace(Regex("\"power\"\\s*:\\s*\\d+"), "\"power\": 1")
                } else {
                    content = content.trimEnd().removeSuffix("}") + ",\n    \"power\": 1\n}"
                }

                if (content.contains("\"max_seq_len\"")) {
                    content = content.replace(Regex("\"max_seq_len\"\\s*:\\s*\\d+"), "\"max_seq_len\": 1024")
                } else {
                    content = content.trimEnd().removeSuffix("}") + ",\n    \"max_seq_len\": 1024\n}"
                }

                if (!content.contains("use_mmap")) {
                    content = content.trimEnd().removeSuffix("}") + ",\n    \"use_mmap\": true,\n    \"kvcache_mmap\": false\n}"
                } else {
                    if (content.contains("kvcache_mmap")) {
                        content = content.replace(Regex("\"kvcache_mmap\"\\s*:\\s*(true|false)"), "\"kvcache_mmap\": false")
                    } else {
                        content = content.trimEnd().removeSuffix("}") + ",\n    \"kvcache_mmap\": false\n}"
                    }
                }

                if (content.contains("\"tmp_path\"")) {
                    content = content.replace(Regex("\"tmp_path\"\\s*:\\s*\"[^\"]+\""), "\"tmp_path\": \"$cacheDir\"")
                } else {
                    content = content.trimEnd().removeSuffix("}") + ",\n    \"tmp_path\": \"$cacheDir\"\n}"
                }

                configFile.writeText(content)
                currentComputeUnit = "CPU (6 Cores, Perf)"
                Log.i(TAG, "Enforced CPU config.json (backend=cpu, thread_num=6, power=1, use_mmap=true)")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enforce OpenCL in config.json", e)
                currentComputeUnit = "OpenCL / CPU"
            }

            Log.i(TAG, "Initializing MNN JNI SDK from ${configFile.absolutePath} with contextSize=$contextSize")
            
            val success = nativeInit(configFile.absolutePath, contextSize)
            if (!success) {
                return LlmService.LoadState.Error("Failed to initialize native MNN engine")
            }
            nativeReset()
            
            isLoaded = true
            loadedModelDir = modelDir.absolutePath
            currentProfile = profile
            currentComputeUnit = "OpenCL / CPU"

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
