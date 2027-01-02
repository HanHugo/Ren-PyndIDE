# R8 代码裁剪与资源压缩规则
-dontwarn moe.shizuku.**
-dontwarn rikka.**
-dontwarn dev.rikka.**
-dontwarn org.jetbrains.annotations.**

# Shizuku：SilentInstaller 通过反射调用隐藏 API 与 ShizukuBinder 服务类
-keep class moe.shizuku.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class dev.rikka.** { *; }
-keep interface rikka.shizuku.** { *; }

# Termux 终端：TerminalScreen 反射 mEmulator / getScreen / getTranscriptText，且 JNI 通过名字回调
-keep class com.termux.** { *; }

# SDL / Ren'Py 桥接：C/C++ 层 JNI FindClass 与方法名回调，以及 Class.forName("org.renpy.android.PythonSDLActivity")
-keep class org.libsdl.** { *; }
-keep class org.renpy.** { *; }

# 所有 native 方法保持方法名与签名
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# ViewModel 无参构造
-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    public <init>();
}

-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
