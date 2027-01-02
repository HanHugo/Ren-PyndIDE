package com.renpy.mobile.core.visual

import java.io.File

/**
 * 可视化画布增强纯逻辑（纯 JVM，可单测）：
 * - 网格吸附 / 自动分层排版 / 克隆防重叠落点
 * - 缺失 screen 骨架生成与写入工程
 */
object GraphAutoLayout {

    const val CARD_WIDTH = 260.0
    const val GAP_X = 110.0
    const val GAP_Y = 96.0
    const val GRID = 20

    fun snap(value: Double, grid: Int = GRID): Double {
        if (grid <= 0) return value
        return kotlin.math.round(value / grid) * grid.toDouble()
    }

    /** 卡片在画布上的估算高度（排版留距用，宁大勿小避免卡片叠压）。 */
    fun estimateHeight(node: VisualNode): Double = when (node.type) {
        VisualNodeType.DIALOGUE, VisualNodeType.NARRATION -> 156.0
        VisualNodeType.MENU -> 170.0 + 44.0 * node.menuChoices.size.coerceAtMost(8)
        VisualNodeType.SCREEN -> 108.0
        VisualNodeType.START -> 88.0
        else -> 112.0
    }

    /**
     * 按连线拓扑深度从上到下分层排布：START 可达节点按层排列，每层按原坐标 (y,x) 保序、每行最多 4 张；
     * 不可达节点放到最底层作为「未连入段落」。结果居中并对齐 20 网格。
     */
    fun layout(
        graph: VisualGraph,
        heightOf: (VisualNode) -> Double = ::estimateHeight,
    ): Map<String, Pair<Double, Double>> {
        if (graph.nodes.isEmpty()) return emptyMap()
        val byId = graph.nodes.associateBy { it.id }
        val outAdj = graph.edges.groupBy({ it.fromNodeId }, { it.toNodeId })
        val reachable = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        graph.nodes.filter { it.type == VisualNodeType.START }.forEach {
            if (reachable.add(it.id)) queue.add(it.id)
        }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (next in outAdj[cur].orEmpty()) {
                if (byId.containsKey(next) && reachable.add(next)) queue.add(next)
            }
        }

        // 只沿可达边求最长深度（迭代松弛 n 轮上限，环路安全）
        val n = reachable.size.coerceAtLeast(1)
        val depth = HashMap<String, Int>()
        graph.nodes.filter { it.id in reachable }.forEach { depth[it.id] = 0 }
        repeat(n) {
            var changed = false
            for (edge in graph.edges) {
                if (edge.fromNodeId in reachable && edge.toNodeId in reachable && edge.fromNodeId != edge.toNodeId) {
                    val cand = (depth[edge.fromNodeId] ?: 0) + 1
                    if (cand < n && cand > (depth[edge.toNodeId] ?: 0)) {
                        depth[edge.toNodeId] = cand
                        changed = true
                    }
                }
            }
            if (!changed) return@repeat
        }

        val layers = mutableListOf<List<VisualNode>>()
        val maxDepth = depth.values.maxOrNull() ?: 0
        for (d in 0..maxDepth) {
            val rowNodes = graph.nodes.filter { depth[it.id] == d }.sortedWith(compareBy({ it.y }, { it.x }))
            rowNodes.chunked(4).forEach { layers.add(it) }
        }
        val unreachable = graph.nodes.filter { it.id !in reachable }.sortedWith(compareBy({ it.y }, { it.x }))
        unreachable.chunked(4).forEach { layers.add(it) }
        // 全是不可达节点时避免全挤一行
        if (layers.isEmpty()) {
            graph.nodes.sortedWith(compareBy({ it.y }, { it.x })).chunked(4).forEach { layers.add(it) }
        }

        val widths = layers.map { row -> row.size * CARD_WIDTH + (row.size - 1).coerceAtLeast(0) * GAP_X }
        val maxRowW = widths.maxOrNull() ?: CARD_WIDTH
        val centerX = graph.nodes.filter { it.type == VisualNodeType.START }.firstOrNull()?.x
            ?: graph.nodes.map { it.x }.average()
        val result = LinkedHashMap<String, Pair<Double, Double>>()
        var y = snap(graph.nodes.minOf { it.y }, GRID)
        layers.forEachIndexed { index, row ->
            val rowW = widths[index]
            var x = centerX - rowW / 2.0
            var rowMaxH = 0.0
            for (node in row) {
                result[node.id] = snap(x, GRID) to snap(y, GRID)
                x += CARD_WIDTH + GAP_X
                rowMaxH = maxOf(rowMaxH, heightOf(node))
            }
            y += rowMaxH + GAP_Y
        }
        return result
    }

    /** 克隆卡片落点：默认放在原卡片右下方，若与现有卡片重叠则逐次下移直到不重叠。 */
    fun clonePosition(
        graph: VisualGraph,
        source: VisualNode,
        heightOf: (VisualNode) -> Double = ::estimateHeight,
    ): Pair<Double, Double> {
        val h = heightOf(source)
        var x = snap(source.x + 60.0, GRID)
        var y = snap(source.y + h + GAP_Y - 30.0, GRID)
        fun overlaps(cx: Double, cy: Double): Boolean = graph.nodes.any { other ->
            if (other.id == source.id) return@any false
            val oh = heightOf(other)
            val dx = kotlin.math.abs(cx - other.x)
            val dy = kotlin.math.abs(cy - other.y)
            dx < CARD_WIDTH - 20.0 && dy < maxOf(h, oh) - 10.0
        }
        var guard = 0
        while (overlaps(x, y) && guard < 100) {
            y = snap(y + 60.0, GRID)
            guard++
        }
        return x to y
    }
}

object ScreenSkeleton {

    private val IDENT = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    private val GENERATED_FILE = "game/ve_screens.rpy"

    fun isValidName(name: String): Boolean = IDENT.matches(name.trim())

    fun build(name: String): String {
        val clean = name.trim()
        require(isValidName(clean)) { "screen 名称须为英文/下划线标识符（如 main_menu）" }
        return buildString {
            appendLine("screen $clean():")
            appendLine("    modal True")
            appendLine()
            appendLine("    frame:")
            appendLine("        xalign 0.5")
            appendLine("        yalign 0.5")
            appendLine("        xpadding 40")
            appendLine("        ypadding 32")
            appendLine()
            appendLine("        vbox:")
            appendLine("            spacing 18")
            appendLine("            text \"$clean\" size 34 xalign 0.5")
            appendLine("            textbutton \"返回\" action Return(True)")
        }
    }

    private fun screenPattern(name: String): Regex =
        Regex("(?m)^\\s*screen\\s+${Regex.escape(name)}\\s*[(:]")

    /** 检查工程 game/ 下是否已有同名 screen 定义（排除可视化自动生成的导出目录）。 */
    fun hasScreenDefinition(projectRoot: File, name: String): Boolean {
        val gameDir = File(projectRoot, "game")
        if (!gameDir.isDirectory) return false
        val pattern = screenPattern(name.trim())
        return gameDir.walkTopDown().any { f ->
            if (f.isFile && f.extension.equals("rpy", ignoreCase = true) &&
                !f.path.replace('\\', '/').contains("/ve_generated/")
            ) {
                runCatching { f.readText(Charsets.UTF_8).contains(pattern) }.getOrDefault(false)
            } else false
        }
    }

    /** 在 `game/ve_screens.rpy` 追加缺失的 screen 骨架；已存在同名 screen 时不重复写。 */
    fun createInProject(projectRoot: File, name: String): Pair<Boolean, String> {
        val clean = name.trim()
        if (!isValidName(clean)) return false to "screen 名称须为英文/下划线标识符（如 main_menu）"
        if (hasScreenDefinition(projectRoot, clean)) {
            return true to "工程中已存在该界面定义"
        }
        val file = File(projectRoot, GENERATED_FILE)
        file.parentFile?.mkdirs()
        val existing = if (file.isFile) file.readText(Charsets.UTF_8) else {
            "# 由可视化编辑器创建的基础界面骨架，可直接编辑布局。\n\n"
        }
        val content = existing.trimEnd('\n') + "\n\n" + build(clean) + "\n"
        return try {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (tmp.renameTo(file)) {
                true to "已创建 screen $clean（game/ve_screens.rpy）"
            } else {
                false to "写入失败"
            }
        } catch (e: Exception) {
            false to "创建失败：${e.message ?: clean}"
        }
    }
}

/**
 * 可视化画布私有存储（隐藏在 `.renpyndide/visual-editor/`，不污染项目根目录，也不出现在 IDE 文件树）。
 * 包含 project.json 画布存档与原脚本导入备份；游戏运行时只读 game/ve_generated/ 下的导出脚本。
 */
object VisualStorage {
    const val STORAGE_DIR = ".renpyndide/visual-editor"
    const val PROJECT_JSON = "$STORAGE_DIR/project.json"
    const val BACKUP_DIR = "$STORAGE_DIR/imported_backup/game"
    const val ORIGINAL_BACKUP_DIR = "$STORAGE_DIR/original_backup"
    const val LEGACY_DIR = "visual_editor"

    private fun mergeMoveDir(from: File, to: File) {
        if (!from.isDirectory) return
        to.mkdirs()
        from.listFiles()?.forEach { child ->
            val dest = File(to, child.name)
            if (child.isDirectory) {
                mergeMoveDir(child, dest)
                child.delete()
            } else {
                if (!dest.exists()) {
                    child.renameTo(dest) || run {
                        child.copyTo(dest, overwrite = false)
                        child.delete()
                        true
                    }
                } else {
                    // 目标已有同名文件：保留两边，改名为 .migrated 备份不覆盖
                    val alt = File(to, child.name + ".migrated")
                    child.renameTo(alt)
                }
            }
        }
        from.delete()
    }

    /**
     * 把旧版 `<project>/visual_editor/` 下的全部数据无丢失迁入 `.renpyndide/visual-editor/` 并清空旧目录。
     * 返回是否有实际迁移动作。幂等，可重复调用。
     */
    fun migrateLegacyStorage(projectRoot: File): Boolean {
        val legacy = File(projectRoot, LEGACY_DIR)
        if (!legacy.exists()) return false
        val target = File(projectRoot, STORAGE_DIR).apply { mkdirs() }
        val moved = mutableListOf<String>()

        val legacyJson = File(legacy, "project.json")
        if (legacyJson.isFile) {
            val dest = File(projectRoot, PROJECT_JSON)
            if (!dest.exists()) {
                dest.parentFile?.mkdirs()
                if (!legacyJson.renameTo(dest)) {
                    legacyJson.copyTo(dest, overwrite = false)
                    legacyJson.delete()
                }
            } else {
                val archived = File(target, "project.legacy.json")
                if (!archived.exists()) legacyJson.renameTo(archived) else legacyJson.renameTo(File(target, "project.legacy.${System.currentTimeMillis()}.json"))
            }
            moved += "project.json"
        }

        legacy.listFiles()?.forEach { child ->
            val dest = File(target, child.name)
            if (child.isDirectory) {
                mergeMoveDir(child, dest)
            } else if (!dest.exists()) {
                child.renameTo(dest)
            } else {
                child.delete() // 目标同名新文件已存在且非 project.json（其它无状态文件）
            }
        }
        // 只删除已清空的 visual_editor 目录（含空子目录）；若仍有未知残留不强行删非空内容
        fun deleteEmptyTree(dir: File): Boolean {
            if (!dir.exists()) return true
            val children = dir.listFiles() ?: return true
            for (c in children) if (c.isDirectory) deleteEmptyTree(c)
            if (dir.listFiles()?.isEmpty() == true) return dir.delete()
            return false
        }
        deleteEmptyTree(legacy)
        return moved.isNotEmpty() || !legacy.exists()
    }

    private val STORY_LABEL_RE = Regex("(?m)^label\\s+[A-Za-z_][A-Za-z0-9_]*\\s*[:(]")

    /** 只把含顶层 label 的剧情脚本交给可视化接管；options/gui/screens 等纯配置文件留在 game/ 不动。 */
    fun hasStoryLabel(text: String): Boolean = STORY_LABEL_RE.containsMatchIn(text)

    /**
     * 把旧版从 game/ 移到 imported_backup/game/ 的脚本放回原位（game/<rel> 不存在时才恢复，绝不覆盖现有文件）。
     * 同时清掉隐藏 project.json 里的 importedSources 标记，并清理已清空的 imported_backup 空目录。
     * 返回恢复回 game/ 的文件数。
     */
    fun recoverMovedScripts(projectRoot: File): Int {
        runCatching { migrateLegacyStorage(projectRoot) }
        val backupGame = File(projectRoot, BACKUP_DIR)
        var restored = 0
        if (backupGame.isDirectory) {
            val files = backupGame.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".rpy", ignoreCase = true) }
                .sortedBy { it.path }.toList()
            for (f in files) {
                val rel = f.relativeTo(backupGame).path.replace('\\', '/')
                val dest = File(projectRoot, "game/$rel")
                if (!dest.exists()) {
                    dest.parentFile?.mkdirs()
                    try {
                        f.copyTo(dest, overwrite = false)
                        if (dest.isFile && dest.length() == f.length()) {
                            f.delete()
                            restored++
                        }
                    } catch (_: Exception) {
                        // 单个文件恢复失败不影响其它文件，原件保留在隐藏备份里
                    }
                }
            }
            // 只清理已空的目录，未恢复的冲突原件仍保留在隐藏目录不丢
            fun pruneEmpty(dir: File) {
                if (!dir.isDirectory) return
                dir.listFiles()?.forEach { if (it.isDirectory) pruneEmpty(it) }
                if (dir.listFiles()?.isEmpty() == true) dir.delete()
            }
            pruneEmpty(backupGame)
            val importedRoot = File(projectRoot, "$STORAGE_DIR/imported_backup")
            if (importedRoot.listFiles()?.isEmpty() == true) importedRoot.delete()
        }

        // 清掉画布存档里旧的 importedSources（旧逻辑会在保存时把 game/ 原脚本移走）
        val pj = File(projectRoot, PROJECT_JSON)
        if (pj.isFile) {
            runCatching {
                val proj = VisualCodec.decode(pj.readText(Charsets.UTF_8))
                if (proj.extra.containsKey("importedSources")) {
                    val clean = proj.copy(extra = proj.extra - "importedSources")
                    pj.writeText(VisualCodec.encode(clean), Charsets.UTF_8)
                }
            }
        }
        return restored
    }
}
