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
     * Resolves an animation asset from the encrypted native vault (strictly in-memory,
     * never extracted to filesDir). Cleans up any legacy plaintext cached .glb files.
     */
    suspend fun ensureAnim(context: Context, animName: String): String? =
        withContext(Dispatchers.IO) {
            // Remove any legacy plaintext .glb left in filesDir from older builds
            val legacyFile = File(context.filesDir, "anim/$animName.glb")
            if (legacyFile.exists()) {
                legacyFile.delete()
            }

            if (AnimVaultNative.hasAnim(context, animName)) {
                return@withContext "vault://$animName"
            }

            // Check for unencrypted animation assets (.json, .vrma, .glb) in APK assets
            val extensions = listOf("json", "vrma", "glb")
            for (ext in extensions) {
                val assetPath = "anim/$animName.$ext"
                val outFile = File(context.filesDir, assetPath)
                try {
                    context.assets.open(assetPath).use { input ->
                        outFile.parentFile?.mkdirs()
                        if (ext == "json") {
                            val rawText = input.bufferedReader().readText()
                            outFile.writeText(rawText)
                        } else {
                            outFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        Log.i(TAG, "Extracted animation asset ($ext): ${outFile.absolutePath}")
                        return@withContext outFile.absolutePath
                    }
                } catch (_: Exception) {
                    // Try next extension
                }
                if (outFile.exists() && outFile.length() > 0L) {
                    return@withContext outFile.absolutePath
                }
            }

            return@withContext null
        }
}
