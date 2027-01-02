package com.renpy.mobile.core.diagnostic

import java.io.File

/**
 * 编译日志报错块过滤（纯 JVM，可单测）。
 * 把一段 Traceback 回溯与其后的 "While running game code:" 摘要视为一个独立报错块：
 * 命中任一忽略规则（不区分大小写子串）时整块剔除，不会只删一半留下半截栈或重复异常行。
 */
object CompileErrorFilter {

    data class FilterResult(val lines: List<String>, val removedCount: Int)

    private val exceptionLine = Regex("^[A-Za-z_][A-Za-z0-9_.]*(?:Error|Exception)\\s*:")

    private fun isTraceHeader(lowerTrimmed: String): Boolean =
        lowerTrimmed.startsWith("traceback") || lowerTrimmed.startsWith("full traceback")

    /** 从 start（traceback 头）找到该报错块结束行下标（含结束行）。 */
    private fun blockEnd(lines: List<String>, start: Int): Int {
        var end = start
        var k = start + 1
        while (k < lines.size) {
            val raw = lines[k]
            val t = raw.trim()
            val l = t.lowercase()
            if (t.isEmpty() || isTraceHeader(l)) break
            if (l.startsWith("while running game code")) {
                end = k; k++; continue
            }
            if (exceptionLine.containsMatchIn(t) || l.startsWith("file \"") ||
                raw.startsWith(" ") || raw.startsWith("\t")
            ) {
                end = k; k++; continue
            }
            break
        }
        return end
    }

    fun filter(lines: List<String>, rules: List<String>): FilterResult {
        val cleanRules = rules.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanRules.isEmpty()) return FilterResult(lines, 0)
        val drop = BooleanArray(lines.size)
        var i = 0
        while (i < lines.size) {
            val l = lines[i].trim().lowercase()
            if (!isTraceHeader(l)) { i++; continue }
            val end = blockEnd(lines, i)
            val hit = (i..end).any { idx -> cleanRules.any { r -> lines[idx].contains(r, ignoreCase = true) } }
            if (hit) for (k in i..end) drop[k] = true
            i = end + 1
        }
        // 非回溯块的单行报错（如警告、单条 Error 行）也按子串忽略
        for (idx in lines.indices) {
            if (drop[idx]) continue
            if (cleanRules.any { r -> lines[idx].contains(r, ignoreCase = true) }) drop[idx] = true
        }
        val out = ArrayList<String>(lines.size)
        var removed = 0
        for (idx in lines.indices) {
            if (drop[idx]) removed++ else out.add(lines[idx])
        }
        return FilterResult(out, removed)
    }
}

/**
 * 项目级编译报错忽略规则存储（纯 JVM 读写，一行一条，存 <项目>/.renpyndide/ignored_errors.txt）。
 */
object CompileErrorIgnoreStore {
    const val PRESET_NAME = "renpy_common"

    /** Ren'Py 编译期提前执行 common 脚本时 music/load_module/list_files 尚未挂到 renpy 包的已知非致命属性报错。 */
    val PRESET_RENPY_COMMON: List<String> = listOf(
        "module 'renpy' has no attribute 'music'",
        "module 'renpy' has no attribute 'load_module'",
        "module 'renpy' has no attribute 'list_files'",
    )

    private fun storeFile(projectDir: File) = File(projectDir, ".renpyndide/ignored_errors.txt")

    fun load(projectDir: File): List<String> {
        val f = storeFile(projectDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.distinct()
        }.getOrDefault(emptyList())
    }

    fun save(projectDir: File, rules: List<String>) {
        val f = storeFile(projectDir)
        f.parentFile?.mkdirs()
        val clean = rules.map { it.trim().replace("\n", " ") }.filter { it.isNotEmpty() }.distinct()
        f.writeText(clean.joinToString("\n") + if (clean.isEmpty()) "" else "\n", Charsets.UTF_8)
    }

    /** 返回 Pair(是否成功, 中文说明)。 */
    fun applyAction(projectDir: File, actionRaw: String, patternRaw: String, presetRaw: String): Pair<Boolean, String> {
        val action = actionRaw.trim().lowercase().ifBlank { "add" }
        val pattern = patternRaw.trim()
        val preset = presetRaw.trim().lowercase()
        val current = load(projectDir).toMutableList()

        if (preset.isNotEmpty()) {
            if (preset != PRESET_NAME) return false to "未知预设：$presetRaw（目前支持 $PRESET_NAME）"
        }

        when (action) {
            "list" -> {
                if (current.isEmpty()) return true to "当前项目没有设置报错忽略规则"
                return true to "当前共 ${current.size} 条忽略规则：\n" + current.mapIndexed { i, r -> "${i + 1}. $r" }.joinToString("\n")
            }
            "clear" -> {
                current.clear()
            }
            "remove" -> {
                if (pattern.isEmpty()) return false to "remove 操作需要填写 pattern（要移除的关键字）"
                val before = current.size
                current.removeAll { it.equals(pattern, ignoreCase = true) || it.contains(pattern, ignoreCase = true) }
                if (current.size == before) return false to "没有找到匹配该关键字的忽略规则：$pattern"
            }
            "add" -> {
                val toAdd = mutableListOf<String>()
                if (pattern.isNotEmpty()) toAdd += pattern
                if (preset == PRESET_NAME) toAdd += PRESET_RENPY_COMMON
                if (toAdd.isEmpty()) return false to "add 操作需要填写 pattern（报错关键字/异常行）或传 preset=$PRESET_NAME"
                val added = mutableListOf<String>()
                for (r in toAdd) {
                    if (current.none { it.equals(r, ignoreCase = true) }) {
                        current += r
                        added += r
                    }
                }
                save(projectDir, current)
                return if (added.isEmpty()) true to "这些规则已在忽略列表中（当前共 ${current.size} 条）"
                else true to "已添加 ${added.size} 条忽略规则（当前共 ${current.size} 条）：\n" + added.joinToString("\n")
            }
            else -> return false to "不支持的操作 action=$actionRaw（可选 add / remove / clear / list）"
        }

        save(projectDir, current)
        return true to when (action) {
            "clear" -> "已清空当前项目的全部报错忽略规则"
            else -> if (current.isEmpty()) "已移除该忽略规则，当前无剩余规则" else "已更新忽略规则，当前共 ${current.size} 条"
        }
    }
}
