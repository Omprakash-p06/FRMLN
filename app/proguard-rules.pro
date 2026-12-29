# Keep JNI / JNA entry points for c2pa-android and androidx.webgpu
-keep class org.contentauth.c2pa.** { *; }
-keep class com.sun.jna.** { *; }
-keep class androidx.webgpu.** { *; }
# JNA desktop window handles are unreachable on Android.
-dontwarn java.awt.Component
-dontwarn java.awt.GraphicsEnvironment
-dontwarn java.awt.HeadlessException
-dontwarn java.awt.Window
