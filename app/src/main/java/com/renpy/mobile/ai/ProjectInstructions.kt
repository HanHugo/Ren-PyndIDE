package com.renpy.mobile.ai

import java.io.File

/**
 * 项目级指令文件注入（对齐 dsh-Go 的 dsh-agent-instructions）：
 * 自动读取工程根目录下的约定文件，作为系统提示词后缀注入；限制 64KB，按 UTF-8 字符边界截断。
 * 纯 Kotlin 实现，便于 JVM 单测。
 */
object ProjectInstructions {

    const val MAX_BYTES = 65_536
    private val CANDIDATE_NAMES = listOf("AGENTS.md", "RENPY_AGENT.md", "CLAUDE.md")

    fun findInstructionFile(projectRoot: File): File? {
        for (name in CANDIDATE_NAMES) {
            val f = File(projectRoot, name)
            if (f.isFile && f.canRead() && f.length() > 0L) return f
        }
        return null
    }

    fun load(projectRoot: File, maxBytes: Int = MAX_BYTES): String {
        val file = findInstructionFile(projectRoot) ?: return ""
        return runCatching { readUtf8Capped(file, maxBytes) }.getOrDefault("")
    }

    internal fun readUtf8Capped(file: File, maxBytes: Int): String {
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return ""
        if (bytes.size <= maxBytes) return String(bytes, Charsets.UTF_8).trim()
        var end = maxBytes
        // 避免切坏 UTF-8 多字节序列（回退到非续字节 10xxxxxx 之前）
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return String(bytes, 0, end, Charsets.UTF_8).trim()
    }

    /** 拼到系统提示词末尾的后缀；无约定文件时为空串（不破坏请求前缀缓存）。 */
    fun systemSuffix(projectRoot: File): String {
        val file = findInstructionFile(projectRoot) ?: return ""
        val body = runCatching { readUtf8Capped(file, MAX_BYTES) }.getOrDefault("")
        if (body.isBlank()) return ""
        return "\n\n【项目约定（${file.name}）】\n$body"
    }
}
