package com.ttt.companion.vrm

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object VrmAssetHelper {

    private const val TAG = "VrmAssetHelper"

    /**
     * Ensures the VRM for [characterId] is in filesDir.
     * Preserves custom imported VRM files if already present.
     */
    suspend fun ensureVrm(context: Context, characterId: String): String? =
        withContext(Dispatchers.IO) {
            val assetPath = "characters/$characterId/model.vrm"
            val outPath   = "characters/$characterId/model.vrm"
            val outFile   = File(context.filesDir, outPath)

            if (outFile.exists() && outFile.length() > 0L) {
                Log.i(TAG, "Using existing VRM model: ${outFile.absolutePath}")
                return@withContext outFile.absolutePath
            }

            Log.i(TAG, "Extracting initial VRM asset from APK for $characterId...")
            outFile.parentFile?.mkdirs()
            try {
                context.assets.open(assetPath).use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                Log.i(TAG, "Successfully extracted initial VRM: ${outFile.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to extract initial VRM for $characterId", e)
                if (!outFile.exists()) return@withContext null
            }

            outFile.absolutePath
        }

    /**
     * Ensures the GLB animation file is in filesDir if available.
     */
    suspend fun ensureAnim(context: Context, animName: String): String? =
        withContext(Dispatchers.IO) {
            val assetPath = "anim/$animName.glb"
            val outPath   = "anim/$animName.glb"
            val outFile   = File(context.filesDir, outPath)

            if (outFile.exists() && outFile.length() > 0L) {
                return@withContext outFile.absolutePath
            }

            outFile.parentFile?.mkdirs()
            try {
                context.assets.open(assetPath).use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (_: Exception) {
                if (!outFile.exists()) return@withContext null
            }
            outFile.absolutePath
        }
}
