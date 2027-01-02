package com.renpy.mobile.ui

import com.renpy.mobile.model.FileNode

/** 文件树顶部分组（文件 / 当前大纲）与代码片段、目录过滤的纯逻辑层（可纯 JVM 单测）。 */
data class RpyOutlineEntry(val name: String, val kind: String, val line: Int)

object EditorTreePolicy {

    private val ALWAYS_HIDDEN_DIRS = setOf(".git", ".renpyndide", ".idea")
    private val ARTIFACT_DIRS = setOf("saves", "cache", "__pycache__")
    private val ARTIFACT_EXTS = listOf(".rpyc", ".pyo")

    /**
     * 过滤项目树节点：
     * - 始终隐藏 `.git`、`.renpyndide`（快照目录）；
     * - 默认隐藏 `.rpyc/.pyo` 编译产物及 `saves/`、`cache/`、`__pycache__/`；开启「显示编译产物」后保留。
     */
    fun filterTree(nodes: List<FileNode>, showArtifacts: Boolean): List<FileNode> {
        return nodes.mapNotNull { n ->
            if (n.isDirectory) {
                if (n.name in ALWAYS_HIDDEN_DIRS) return@mapNotNull null
                if (!showArtifacts && n.name in ARTIFACT_DIRS) return@mapNotNull null
                val kids = filterTree(n.children, showArtifacts)
                n.copy(children = kids)
            } else {
                val lower = n.name.lowercase()
                if (!showArtifacts && ARTIFACT_EXTS.any { lower.endsWith(it) }) null else n
            }
        }
    }

    private val PURE_HIDDEN_DIR_NAMES = setOf("visual_editor", "saves", "cache", "__pycache__")
    private val PURE_HIDDEN_ROOT_FILES = setOf(
        "android-build.json", "local.properties", "build.gradle", "settings.gradle",
        "gradle.properties", "gradlew", "gradlew.bat",
    )
    private val PURE_HIDDEN_EXTS = listOf(".rpyc", ".pyo")

    /**
     * 纯净文件树过滤：只保留游戏工程本身的源码与资源，隐藏 Ren'PyndIDE 的编辑器状态/备份
     * （visual_editor/ 及 imported_backup 里的旧脚本）、打包配置（android-build.json 等）和运行缓存。
     */
    fun filterPureTree(nodes: List<FileNode>, rootPath: String): List<FileNode> {
        fun relOf(n: FileNode): String {
            val p = n.path.replace('\\', '/')
            val r = rootPath.replace('\\', '/').trimEnd('/')
            return if (p.isNotBlank() && p.startsWith("$r/")) p.removePrefix("$r/") else n.name
        }
        fun walk(list: List<FileNode>): List<FileNode> = list.mapNotNull { n ->
            val rel = relOf(n)
            if (n.isDirectory) {
                val isTop = !rel.contains('/')
                if (n.name in PURE_HIDDEN_DIR_NAMES || (isTop && n.name in setOf(".git", ".gradle", ".idea"))) null
                else n.copy(children = walk(n.children))
            } else {
                val lower = n.name.lowercase()
                val isTop = !rel.contains('/')
                when {
                    PURE_HIDDEN_EXTS.any { lower.endsWith(it) } -> null
                    isTop && n.name in PURE_HIDDEN_ROOT_FILES -> null
                    else -> n
                }
            }
        }
        return walk(nodes)
    }

    /** 解析 Ren'Py 脚本大纲：label / screen / menu / transform / style / define / default / image / python。 */
    fun outline(text: String): List<RpyOutlineEntry> {
        val out = mutableListOf<RpyOutlineEntry>()
        val lines = text.split('\n')
        for ((idx, raw) in lines.withIndex()) {
            val lineNo = idx + 1
            val trimmed = raw.trimStart()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val line = trimmed
            when {
                line.startsWith("label ") -> labelAfter(line, "label ", "label", lineNo)?.let { out.add(it) }
                line.startsWith("screen ") -> labelAfter(line, "screen ", "screen", lineNo)?.let { out.add(it) }
                line.startsWith("transform ") -> labelAfter(line, "transform ", "transform", lineNo)?.let { out.add(it) }
                line.startsWith("style ") -> labelAfter(line, "style ", "style", lineNo)?.let { out.add(it) }
                line == "menu:" || line.startsWith("menu ") -> {
                    val menuName = line.removePrefix("menu").substringBefore(':').trim().trim('"')
                    out.add(RpyOutlineEntry(if (menuName.isBlank()) "menu（菜单）" else "menu $menuName", "menu", lineNo))
                }
                line.startsWith("define ") -> varAfter(line, "define", lineNo)?.let { out.add(it) }
                line.startsWith("default ") -> varAfter(line, "default", lineNo)?.let { out.add(it) }
                line.startsWith("image ") -> imageAfter(line, lineNo)?.let { out.add(it) }
                line == "python:" || line.endsWith("python:") -> out.add(RpyOutlineEntry(line.removeSuffix(":"), "python", lineNo))
            }
        }
        return out
    }

    private fun labelAfter(line: String, prefix: String, kind: String, lineNo: Int): RpyOutlineEntry? {
        if (!line.endsWith(":")) return null
        val rest = line.removePrefix(prefix).removeSuffix(":").trim()
        val name = rest.substringBefore('(').substringBefore(' ').trim()
        return if (name.isNotEmpty()) RpyOutlineEntry(name, kind, lineNo) else null
    }

    private fun imageAfter(line: String, lineNo: Int): RpyOutlineEntry? {
        val rest = line.removePrefix("image ").trim()
        val eq = rest.indexOf('=')
        val colon = rest.lastIndexOf(':')
        val name = when {
            eq >= 0 -> rest.substring(0, eq).trim()
            colon >= 0 && line.endsWith(":") -> rest.substring(0, colon).trim()
            else -> return null
        }
        return if (name.isNotEmpty()) RpyOutlineEntry(name, "image", lineNo) else null
    }

    private fun varAfter(line: String, keyword: String, lineNo: Int): RpyOutlineEntry? {
        val rest = line.removePrefix(keyword).trim()
        val eq = rest.indexOf('=')
        if (eq <= 0) return null
        val name = rest.substring(0, eq).trim()
        return if (name.isNotEmpty()) RpyOutlineEntry(name, "var", lineNo) else null
    }

    /** 代码码头真实片段：点一下插入光标处。 */
    val SNIPPETS: List<Pair<String, String>> = listOf(
        "label " to "label ",
        "scene " to "scene ",
        "show " to "show ",
        "with dissolve" to "with dissolve\n",
        "menu 分支" to "menu:\n    \"选项一\":\n        \n",
        "jump " to "jump ",
        "call " to "call ",
        "play music " to "play music ",
        "play sound " to "play sound ",
        "if 条件" to "if condition:\n    ",
        "pause 1.0" to "pause 1.0\n",
        "return" to "return\n",
    )
}

/** 捏合缩放实时字号量化：按 0.5sp 步进并夹在字号上下限内，避免逐像素抖动触发无意义文本重排。 */
fun quantizePinchFontSp(rawSp: Float, minSp: Float = 6f, maxSp: Float = 72f): Float {
    if (!rawSp.isFinite()) return minSp
    return (kotlin.math.round(rawSp * 2f) / 2f).coerceIn(minSp, maxSp)
}
