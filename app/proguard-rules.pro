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

# app_process 外部进程入口：按类名命令行参数启动 main，R8 不得改名类或 main 方法、不得删 main 方法体
-keep class com.renpy.mobile.engine.CompilerEntry { *; }
-keep class com.renpy.mobile.engine.AiToolEntry { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    public static void main(java.lang.String[]);
}
