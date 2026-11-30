package com.ttt.companion.ui

import android.util.Log
import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.UsedByGodot

class GodotVrmPlugin(godot: Godot) : GodotPlugin(godot) {

    override fun getPluginName() = "GodotVrmPlugin"

    private var onVrmLoadedCallback: (() -> Unit)? = null
    private var onCameraMovedCallback: ((Float, Float, Float) -> Unit)? = null

    fun setOnVrmLoadedCallback(callback: () -> Unit) {
        onVrmLoadedCallback = callback
    }

    fun setOnCameraMovedCallback(callback: (Float, Float, Float) -> Unit) {
        onCameraMovedCallback = callback
    }

    @UsedByGodot
    fun onVrmLoaded() {
        Log.d("GodotVrmPlugin", "VRM Loaded Signal Received")
        onVrmLoadedCallback?.invoke()
    }

    @UsedByGodot
    fun onCameraMoved(rx: Float, ry: Float, zoom: Float) {
        onCameraMovedCallback?.invoke(rx, ry, zoom)
    }

    @UsedByGodot
    fun hasVaultAnim(animName: String): Boolean {
        val ctx = context ?: return false
        return com.ttt.companion.vrm.AnimVaultNative.hasAnim(ctx, animName)
    }

    @UsedByGodot
    fun fetchVaultAnim(animName: String): ByteArray {
        val ctx = context ?: return ByteArray(0)
        return com.ttt.companion.vrm.AnimVaultNative.loadAnim(ctx, animName) ?: ByteArray(0)
    }

    fun loadVrm(path: String) {
        emitSignal("load_vrm_requested", path)
    }

    fun loadAnim(path: String) {
        emitSignal("load_anim_requested", path)
    }

    fun setSpeaking(speaking: Boolean) {
        emitSignal("speaking_changed", speaking)
    }

    fun setAudioAmplitude(amplitude: Float) {
        emitSignal("audio_amplitude_changed", amplitude)
    }

    fun setCameraLocked(locked: Boolean) {
        emitSignal("camera_lock_changed", locked)
    }

    fun setInitialCamera(rx: Float, ry: Float, zoom: Float) {
        emitSignal("camera_init_requested", rx, ry, zoom)
    }

    fun setEnvironmentBrightness(brightness: Float) {
        emitSignal("brightness_changed", brightness)
    }

    fun setFpsLimit(fps: Int) {
        emitSignal("fps_limit_requested", fps)
    }

    fun setExpression(name: String, intensity: Float = 1.0f, duration: Float = 2.0f) {
        emitSignal("expression_requested", name, intensity, duration)
    }

    fun setGenerating(generating: Boolean) {
        emitSignal("generating_changed", generating)
    }

    override fun getPluginSignals(): Set<org.godotengine.godot.plugin.SignalInfo> {
        return setOf(
            org.godotengine.godot.plugin.SignalInfo("load_vrm_requested", String::class.java),
            org.godotengine.godot.plugin.SignalInfo("load_anim_requested", String::class.java),
            org.godotengine.godot.plugin.SignalInfo("speaking_changed", Boolean::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("audio_amplitude_changed", Float::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("camera_lock_changed", Boolean::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("camera_init_requested", Float::class.javaObjectType, Float::class.javaObjectType, Float::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("brightness_changed", Float::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("fps_limit_requested", Int::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("expression_requested", String::class.java, Float::class.javaObjectType, Float::class.javaObjectType),
            org.godotengine.godot.plugin.SignalInfo("generating_changed", Boolean::class.javaObjectType)
        )
    }
}
