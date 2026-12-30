package com.renpy.mobile.core.diagnostic

/**
 * 从 RAPT / Gradle / AAPT2 / Termux 完整 build.log 中提炼真实错误行（纯 JVM，可单测）。
 *
 * 解决旧版只取末尾 3000 字符、UI 只留末 300 行，导致「What went wrong」正文和
 * AAPT 资源缺失行被后面的 Gradle 总结/堆栈刷掉，用户只看到「退出码 X，请查看 build.log」的问题。
 */
object BuildErrorParser {
    const val MARKER_START = "=== 关键错误摘要 ==="
    const val MARKER_END = "=== 关键错误摘要结束 ==="

    private val resourceNotFound = Regex("""resource\s+.+?\s+not\s+found""", RegexOption.IGNORE_CASE)
    private val nativeErrorLine = Regex("""^[^:]+:\d+:\s*(fatal\s+)?error:""", RegexOption.IGNORE_CASE)
    private val kotlinErrorLine = Regex("""^e:\s.*""")
    private val taskFailed = Regex("""^> Task \S+ FAILED""", RegexOption.IGNORE_CASE)

    fun formatSummaryBlock(errors: List<String>): String =
        MARKER_START + "\n" + errors.joinToString("\n") + "\n" + MARKER_END

    /** 实时转发到 UI 的构建关键错误行（AAPT/Gradle 报错行不以 [apk] 开头，不能因此漏掉）。 */
    fun isBuildErrorLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        return lower.contains("error:") ||
            resourceNotFound.containsMatchIn(t) ||
            lower.startsWith("fail ") ||
            lower.contains("failed") ||
            lower.startsWith("failure:") ||
            lower.contains("what went wrong") ||
            lower.contains("build failed")
    }

    private val runTagRegex = Regex("""runTag=([A-Z0-9]+)""")

    /**
     * 复制/导出日志的数据源选择：只有磁盘 build.log 与当前任务日志带同一个 runTag 时才用磁盘全量日志；
     * 否则一律使用当前任务自己的日志，杜绝预编译失败/提前返回/未重跑时把上一次残留 build.log 当成新错误发出去。
     */
    fun selectBuildLogForCopy(uiLog: String, diskLog: String): String {
        val uiTag = runTagRegex.find(uiLog)?.groupValues?.get(1)
        val diskTag = runTagRegex.find(diskLog)?.groupValues?.get(1)
        if (!uiTag.isNullOrEmpty() && uiTag == diskTag) return diskLog
        if (uiLog.isNotBlank()) return uiLog
        return diskLog
    }

    /** 优先取打包器已提炼好的摘要块，避免 UI 端重复解析超长日志。 */
    fun fromLogLines(lines: List<String>): List<String> {
        val joined = lines.joinToString("\n")
        val s = joined.lastIndexOf(MARKER_START)
        if (s >= 0) {
            val e = joined.indexOf(MARKER_END, s)
            if (e > s) {
                return joined.substring(s + MARKER_START.length, e)
                    .lines().map { it.trim() }.filter { it.isNotEmpty() }
            }
        }
        return extractBuildErrors(joined)
    }

    fun extractBuildErrors(log: String, maxLines: Int = 40, maxChars: Int = 6000): List<String> {
        if (log.isBlank()) return emptyList()
        val lines = log.lines().map { it.trimEnd('\r') }
        val out = LinkedHashSet<String>()
        var chars = 0

        fun add(line: String) {
            val t = line.trim()
            if (t.isEmpty() || t in out || t.startsWith("at ")) return
            if (chars + t.length > maxChars) return
            out.add(t)
            chars += t.length
        }

        var i = 0
        while (i < lines.size && out.size < maxLines) {
            val raw = lines[i]
            val trimmed = raw.trim()
            val lower = trimmed.lowercase()

            when {
                // Gradle 「What went wrong:」段落：下面紧跟的缩进 "> ..." 才是真实原因。
                lower.contains("what went wrong:") -> {
                    add(trimmed)
                    var j = i + 1
                    var scanned = 0
                    while (j < lines.size && scanned < 24 && out.size < maxLines) {
                        val l = lines[j].trim()
                        val ll = l.lowercase()
                        if (ll.startsWith("* try:") || ll.startsWith("* exception") ||
                            ll.startsWith("* run with") || l == "FAILURE: Build failed with an exception."
                        ) break
                        if (l.isNotEmpty() && !l.startsWith("at ")) add(l)
                        scanned++
                        j++
                    }
                    i = (j - 1).coerceAtLeast(i + 1)
                }

                // Python / RAPT 驱动 traceback：跳过中间 File 帧，抓最后的异常行。
                lower.contains("traceback (most recent call last)") -> {
                    add(trimmed)
                    var j = i + 1
                    var scanned = 0
                    var lastExc: String? = null
                    while (j < lines.size && scanned < 30) {
                        val l = lines[j].trim()
                        if (l.isEmpty() || l.startsWith("FAIL ") || l.startsWith("INFO ") || l.startsWith("OK ")) break
                        if (!l.startsWith("File \"") && !l.startsWith("~~~") && !l.startsWith("^^^^") &&
                            l != "Traceback (most recent call last):"
                        ) {
                            lastExc = l
                        }
                        scanned++
                        j++
                    }
                    lastExc?.let { add(it) }
                    i = (j - 1).coerceAtLeast(i + 1)
                }

                taskFailed.matches(trimmed) -> add(trimmed)

                lower.startsWith("fail ") ||
                    lower.startsWith("error:") ||
                    kotlinErrorLine.matches(trimmed) ||
                    nativeErrorLine.matches(trimmed) ||
                    lower.contains("aapt: error:") ||
                    lower.contains("aapt2: error:") ||
                    resourceNotFound.containsMatchIn(trimmed) ||
                    lower.contains("manifest merger failed") ||
                    lower.contains("zip end header not found") ||
                    lower.contains("password was incorrect") ||
                    lower.contains("keystore file not found") ||
                    lower.contains("could not load keystore") ||
                    lower.contains("incompatible classes were found") -> add(trimmed)
            }
            i++
        }
        return out.toList()
    }

    /** 放进 BuildResult.message 的简洁摘要：既带退出码，又直接列出前几条真实原因。 */
    fun summarizeBuildFailure(exitCode: Int, noApk: Boolean, errors: List<String>): String {
        val base = when {
            exitCode != 0 -> "打包失败（退出码 $exitCode）"
            noApk -> "打包结束但未找到 APK 文件"
            else -> "打包失败"
        }
        if (errors.isEmpty()) return base + "，完整日志可点下方「导出日志」保存"
        val head = errors.take(4).joinToString("\n")
        val tail = if (errors.size > 4) "\n…（共 ${errors.size} 条关键错误，完整内容见下方详情或导出日志）" else ""
        return "$base：\n$head$tail"
    }
}
