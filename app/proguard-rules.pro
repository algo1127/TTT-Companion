-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep Godot plugin methods annotated with @UsedByGodot
-keep class * extends org.godotengine.godot.plugin.GodotPlugin {
    @org.godotengine.godot.plugin.UsedByGodot <methods>;
}
-keep class org.godotengine.godot.** { *; }
-dontwarn org.godotengine.godot.**

# Keep JNI native method names & vault bridge entrypoints
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.ttt.companion.vrm.AnimVaultNative { *; }

# Keep third-party native / reflection SDKs
-keep class com.geniex.sdk.** { *; }
-dontwarn com.geniex.sdk.**
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-keep class io.github.ljcamargo.** { *; }
-dontwarn io.github.ljcamargo.**
-keep class de.kherud.** { *; }
-dontwarn de.kherud.**

# Room persistence
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**

# Strip verbose/debug/info logs from release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
