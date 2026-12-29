package com.renpy.mobile.core.kernel

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 日志脱敏器：在内存、导出与审计落盘前统一抹除凭据与私钥口令。 */
object Redactor {
    private val patterns: List<Pair<Regex, String>> = listOf(
        Regex("""gh[pousr]_[A-Za-z0-9_]{12,}""") to "[REDACTED_GH_TOKEN]",
        Regex("""github_pat_[A-Za-z0-9_]{12,}""") to "[REDACTED_GH_TOKEN]",
        Regex("""\bsk-[A-Za-z0-9_-]{12,}""") to "[REDACTED_API_KEY]",
        Regex("""(?i)((?:storePassword|keyPassword|password|passwd|apiKey|api_key|token|secret|authorization)\s*["']?\s*[=:]\s*["']?)([^\s,;"']+)""") to "\$1[REDACTED]",
    )

    fun redact(input: String): String {
        var out = input
        for ((re, repl) in patterns) out = re.replace(out, repl)
        return out
    }
}

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class DiagnosticEntry(
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val detail: String? = null,
)

/**
 * 微内核结构化诊断总线：内存环形缓冲 + 实时订阅 + 一键导出脱敏 zip 包。
 * 纯 JVM 实现，便于在单元测试中直接验证脱敏、容量截断与导出内容。
 */
class DiagnosticBus(
    private val capacity: Int = 2000,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    init { require(capacity > 0) { "capacity 必须为正" } }

    private val buffer = ArrayDeque<DiagnosticEntry>()
    private val listeners = CopyOnWriteArrayList<(DiagnosticEntry) -> Unit>()

    private fun add(entry: DiagnosticEntry) {
        synchronized(buffer) {
            if (buffer.size >= capacity) buffer.removeFirst()
            buffer.addLast(entry)
        }
        for (l in listeners) {
            try { l(entry) } catch (_: Throwable) {}
        }
    }

    fun log(level: LogLevel, tag: String, message: String, detail: String? = null, error: Throwable? = null) {
        val detailText = buildString {
            if (!detail.isNullOrBlank()) append(detail)
            if (error != null) {
                if (isNotEmpty()) append('\n')
                append(error.stackTraceText())
            }
        }.let { if (it.isBlank()) null else Redactor.redact(it.take(16_000)) }
        add(DiagnosticEntry(clock(), level, tag.take(64), Redactor.redact(message).take(2_000), detailText))
    }

    fun info(tag: String, message: String, detail: String? = null) = log(LogLevel.INFO, tag, message, detail)
    fun warn(tag: String, message: String, detail: String? = null) = log(LogLevel.WARN, tag, message, detail)
    fun error(tag: String, message: String, error: Throwable? = null) = log(LogLevel.ERROR, tag, message, error = error)

    fun entries(): List<DiagnosticEntry> = synchronized(buffer) { buffer.toList() }

    fun clear() = synchronized(buffer) { buffer.clear() }

    fun addListener(l: (DiagnosticEntry) -> Unit): () -> Unit {
        listeners.add(l)
        return { listeners.remove(l) }
    }

    private fun formatEntry(e: DiagnosticEntry): String {
        val ts = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(e.timestampMs))
        val base = "$ts [${e.level}] [${e.tag}] ${e.message}"
        return if (e.detail.isNullOrBlank()) base else "$base\n${e.detail.prependIndent("    ")}"
    }

    /** 导出诊断 zip（含 diagnostics.log 与可选的构建日志片段，全部经过 Redactor 脱敏）。 */
    fun exportZip(outDir: File, extraLogs: Map<String, String> = emptyMap()): File {
        require(outDir.exists() || outDir.mkdirs()) { "无法创建诊断导出目录：${outDir}" }
        val out = File(outDir, "renpyndide-diagnostics-${clock()}.zip")
        val all = entries()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { zos ->
            zos.putNextEntry(ZipEntry("diagnostics.log"))
            zos.write(all.joinToString("\n") { formatEntry(it) }.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            for ((rawName, content) in extraLogs) {
                val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "extra" }
                zos.putNextEntry(ZipEntry("extra/$safeName"))
                zos.write(Redactor.redact(content).take(500_000).toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out
    }

    private fun Throwable.stackTraceText(): String {
        val sw = StringWriter()
        printStackTrace(PrintWriter(sw))
        return sw.toString()
    }
}
