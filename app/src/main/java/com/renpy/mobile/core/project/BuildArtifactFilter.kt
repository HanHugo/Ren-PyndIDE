package com.renpy.mobile.core.project

/**
 * 发行包过滤规则（纯 JVM，可单测）：
 * 预览调试器注入的控制台后门脚本与命令/输出临时文件绝不能打进用户正式或测试 APK；
 * SDK 的 __pycache__ 缓存也不带入发行包，避免预览运行缓存污染打包产物。
 */
object BuildArtifactFilter {

    private val DEBUG_TRANSIENT_NAMES = setOf(
        "debug_console.rpy",
        "debug_console.rpyc",
        "debug_cmd.txt",
        "debug_out.txt",
    )

    fun isDebugTransientName(name: String): Boolean = name.lowercase() in DEBUG_TRANSIENT_NAMES

    /** 判断相对路径是否应在复制发行 distribution 时跳过。 */
    fun shouldSkip(relPath: String, skipDebugArtifacts: Boolean = true): Boolean {
        val parts = relPath.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.any { it == "__pycache__" }) return true
        val name = parts.lastOrNull() ?: return false
        return skipDebugArtifacts && isDebugTransientName(name)
    }
}
