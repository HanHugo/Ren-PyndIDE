package com.renpy.mobile.core.diff

/**
 * 纯 JVM 行级 LCS Diff（借鉴 Claude Code / dsh-Go 工具行的 `+N −M` 徽标与红删绿增 Diff 井）：
 * - 先做公共前后缀裁剪，把 DP 规模压到最小改动区间；
 * - 裁剪后区间乘积超过 [maxCells] 时退化为「保留公共前缀后的整段删除+新增」，保证超大文件绝不卡死；
 * - 不依赖 org.json / Android 框架，可直接跑 JVM 单元测试。
 */
object LineDiff {

    enum class Kind { CONTEXT, ADD, DEL }

    data class Line(val kind: Kind, val text: String)

    data class Result(val lines: List<Line>, val added: Int, val removed: Int)

    private fun splitLines(text: String): List<String> =
        if (text.isEmpty()) emptyList() else text.removeSuffix("\n").split("\n")

    fun compute(oldText: String, newText: String, maxCells: Long = 1_000_000L): Result {
        if (oldText == newText) {
            val all = splitLines(oldText).map { Line(Kind.CONTEXT, it) }
            return Result(all, 0, 0)
        }
        val a = splitLines(oldText)
        val b = splitLines(newText)
        var prefix = 0
        val minLen = minOf(a.size, b.size)
        while (prefix < minLen && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < minLen - prefix && a[a.size - 1 - suffix] == b[b.size - 1 - suffix]) suffix++

        val aMid = a.subList(prefix, a.size - suffix)
        val bMid = b.subList(prefix, b.size - suffix)
        val out = ArrayList<Line>()

        for (i in 0 until prefix) out.add(Line(Kind.CONTEXT, a[i]))

        if (aMid.size.toLong() * bMid.size.toLong() > maxCells) {
            for (line in aMid) out.add(Line(Kind.DEL, line))
            for (line in bMid) out.add(Line(Kind.ADD, line))
        } else {
            val n = aMid.size
            val m = bMid.size
            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in n - 1 downTo 0) {
                for (j in m - 1 downTo 0) {
                    dp[i][j] = if (aMid[i] == bMid[j]) dp[i + 1][j + 1] + 1
                    else maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
            var i = 0
            var j = 0
            while (i < n || j < m) {
                when {
                    i < n && j < m && aMid[i] == bMid[j] -> { out.add(Line(Kind.CONTEXT, aMid[i])); i++; j++ }
                    i < n && (j == m || dp[i + 1][j] >= dp[i][j + 1]) -> { out.add(Line(Kind.DEL, aMid[i])); i++ }
                    else -> { out.add(Line(Kind.ADD, bMid[j])); j++ }
                }
            }
        }

        for (i in a.size - suffix until a.size) out.add(Line(Kind.CONTEXT, a[i]))
        var add = 0
        var del = 0
        for (l in out) {
            if (l.kind == Kind.ADD) add++
            else if (l.kind == Kind.DEL) del++
        }
        return Result(out, add, del)
    }

    /** 只保留改动点上下 [contextLines] 行上下文（合并相邻 hunk），输出带 `-` / `+` / `  ` 前缀的文本行列表。 */
    fun snippet(oldText: String, newText: String, contextLines: Int = 2, maxOutputLines: Int = 160): List<String> {
        val lines = compute(oldText, newText).lines
        if (lines.isEmpty()) return emptyList()
        val keep = BooleanArray(lines.size)
        for (i in lines.indices) {
            if (lines[i].kind != Kind.CONTEXT) {
                val s = maxOf(0, i - contextLines)
                val e = minOf(lines.size - 1, i + contextLines)
                for (k in s..e) keep[k] = true
            }
        }
        val out = ArrayList<String>()
        var skippedSinceLast = false
        for (i in lines.indices) {
            if (!keep[i]) { skippedSinceLast = true; continue }
            if (skippedSinceLast && out.isNotEmpty()) out.add("  …")
            skippedSinceLast = false
            val prefix = when (lines[i].kind) {
                Kind.ADD -> "+ "
                Kind.DEL -> "- "
                Kind.CONTEXT -> "  "
            }
            out.add(prefix + lines[i].text)
            if (out.size >= maxOutputLines) {
                out.add("  …（已截断，仅显示前 $maxOutputLines 行变更）")
                break
            }
        }
        return out
    }
}
