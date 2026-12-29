package com.renpy.mobile.core.project

/**
 * 代码编辑器查找 / 替换 / 跳行纯 JVM 内核（所有偏移量均为 UTF-16 Char 下标，与 Compose TextRange 完全一致）。
 */
object EditorSearchEngine {

    data class Match(val start: Int, val end: Int)

    data class ReplacementOutcome(
        val newText: String,
        val nextStart: Int,
        val nextEnd: Int,
        val replacedCount: Int,
    )

    const val MAX_MATCHES = 20_000

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    /** 非重叠查找全部匹配（受 MAX_MATCHES 保护防超长文件构造超大列表）。 */
    fun findAll(
        text: String,
        query: String,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false,
        maxMatches: Int = MAX_MATCHES,
    ): List<Match> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val out = ArrayList<Match>(minOf(128, maxMatches))
        var from = 0
        val limit = minOf(maxMatches, MAX_MATCHES)
        while (from <= text.length - query.length && out.size < limit) {
            val idx = text.indexOf(query, from, ignoreCase = !caseSensitive)
            if (idx < 0) break
            val end = idx + query.length
            val ok = !wholeWord ||
                ((idx == 0 || !isWordChar(text[idx - 1])) && (end >= text.length || !isWordChar(text[end])))
            if (ok) {
                out.add(Match(idx, end))
                from = end
            } else {
                from = idx + 1
            }
        }
        return out
    }

    /** 光标之后下一个匹配序号（基于 match.start >= cursorOffset，找不到回绕到 0；空列表返回 -1）。 */
    fun nextMatchIndex(matches: List<Match>, cursorOffset: Int): Int {
        if (matches.isEmpty()) return -1
        val found = matches.indexOfFirst { it.start >= cursorOffset }
        return if (found >= 0) found else 0
    }

    /** 光标之前上一个匹配序号（match.end <= cursorOffset，找不到回绕到最后一个；空列表返回 -1）。 */
    fun prevMatchIndex(matches: List<Match>, cursorOffset: Int): Int {
        if (matches.isEmpty()) return -1
        val found = matches.indexOfLast { it.end <= cursorOffset }
        return if (found >= 0) found else matches.lastIndex
    }

    /**
     * 替换当前匹配并选中下一个匹配（VS Code 连续替换体验）：
     * 返回新文本、新文本中下一个匹配的区间、以及本次替换数（0 或 1）。
     */
    fun replaceCurrentAndFindNext(
        text: String,
        match: Match,
        replacement: String,
        query: String,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false,
    ): ReplacementOutcome {
        if (match.start < 0 || match.end > text.length || match.start >= match.end) {
            return ReplacementOutcome(text, -1, -1, 0)
        }
        val newText = text.substring(0, match.start) + replacement + text.substring(match.end)
        val cursorAfterInsert = match.start + replacement.length
        val nextMatches = findAll(newText, query, caseSensitive, wholeWord)
        if (nextMatches.isEmpty()) return ReplacementOutcome(newText, cursorAfterInsert, cursorAfterInsert, 1)
        val idx = nextMatchIndex(nextMatches, cursorAfterInsert)
        val next = nextMatches[idx]
        return ReplacementOutcome(newText, next.start, next.end, 1)
    }

    /** 从后往前用 StringBuilder.replace 替换全部匹配（纯字面量替换，不解析正则 $ / \\），返回新文本与替换次数。 */
    fun replaceAll(
        text: String,
        query: String,
        replacement: String,
        caseSensitive: Boolean = false,
        wholeWord: Boolean = false,
    ): Pair<String, Int> {
        val matches = findAll(text, query, caseSensitive, wholeWord)
        if (matches.isEmpty()) return text to 0
        val sb = StringBuilder(text)
        for (m in matches.asReversed()) sb.replace(m.start, m.end, replacement)
        return sb.toString() to matches.size
    }

    fun totalLineCount(text: String): Int = text.count { it == '\n' } + 1

    /**
     * 计算目标行（1-based，越界自动夹取到首/末行）的 UTF-16 选区区间 [start, endExclusive]，
     * 不含 '\n' 与 '\r'（兼容 CRLF 与 LF，正确处理 emoji 等代理对字符）。
     */
    fun lineSelectionRange(text: String, oneBasedLine: Int): Pair<Int, Int> {
        val target = oneBasedLine.coerceIn(1, totalLineCount(text))
        var lineStart = 0
        var current = 1
        while (current < target) {
            val nl = text.indexOf('\n', lineStart)
            if (nl < 0) return text.length to text.length
            lineStart = nl + 1
            current++
        }
        val nl = text.indexOf('\n', lineStart)
        var end = if (nl < 0) text.length else nl
        if (end > lineStart && text[end - 1] == '\r') end--
        return lineStart to end
    }
}
