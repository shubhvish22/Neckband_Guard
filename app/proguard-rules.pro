# R8 / ProGuard optimization & hardening rules for Bluetooth Guard

# Preserve minimal source line info for readable crash reports without exposing file paths
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep manifest-declared entry points
-keep class com.example.MainActivity { *; }
-keep class com.example.service.BluetoothGuardService { *; }
-keep class com.example.service.BluetoothGuardTileService { *; }
-keep class com.example.receiver.BootReceiver { *; }

# Keep AndroidX DataStore Preferences & Protobuf lite structures
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}
-keep class androidx.datastore.preferences.** { *; }
-keep class androidx.datastore.core.** { *; }

# Keep Jetpack Compose stability & runtime entrypoints
-keepclassmembers class androidx.compose.runtime.** { *; }
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

# Keep Kotlin Coroutines & service dispatchers
-keepnames class kotlinx.coroutines.android.AndroidDispatcherFactory
-keepnames class kotlinx.coroutines.android.AndroidExceptionPreHandler
-dontwarn kotlinx.coroutines.flow.**

# Keep BluetoothDevice.isConnected() reflective check used as a secondary fallback
-keepclassmembers class android.bluetooth.BluetoothDevice {
    public boolean isConnected();
}

# Strip verbose and debug logging calls in release builds
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
