# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.kts.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

-keepclasseswithmembernames class * {
    native <methods>;
}

# libsilk.so 的符号按类名/方法名静态绑定，必须整类保留
-keep class com.xmoieo.silk.SilkCoder { *; }

# ---- Jetpack Compose / Miuix 兜底 ----
-dontwarn androidx.compose.**
-dontwarn kotlinx.coroutines.**

# ---- jump3r（LAME 的纯 Java 移植）----
# 它自带的桌面入口（Main / lowlevel.LameEncoder）依赖 javax.sound.sampled，
# Android 上没有这些类；我们只用 mp3.Lame 这一条低层路径。
-dontwarn javax.sound.**
-dontwarn de.sciss.jump3r.lowlevel.**
-dontwarn de.sciss.jump3r.Main
-keep class de.sciss.jump3r.mp3.** { *; }
-keep class de.sciss.jump3r.mpg.** { *; }
