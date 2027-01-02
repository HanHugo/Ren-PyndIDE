package com.renpy.mobile.core.visual

/**
 * 节点图 -> 标准 Ren'Py .rpy 多文件导出（纯 JVM）。
 *
 * 布局对齐 renpy_version（MIT）约定：`game/ve_generated/00_ve_settings.rpy`、
 * `01_ve_definitions.rpy`、`05_ve_raw_top_level.rpy`（未结构化的顶层原样语句块）、
 * `10_ve_story_<label>.rpy`，每节点前带 `# @ve:node=<graphId>:<nodeId>` 映射注释
 * （START 节点用 `# @ve:start=<graphId>:<nodeId>`，避免导入时猜测入口）。
 * 导出为零专有运行时的标准脚本，可在原版 Ren'Py 直接运行。
 */
object RpyExporter {

    /** 可视化导出文件头标记，清理旧文件时只删带此标记的文件。 */
    const val GENERATOR_MARK = "由 Ren'PyndIDE 可视化编辑器生成"

    /** 相对 game/ 的路径 -> 文件内容。校验有 error 时抛 IllegalArgumentException。 */
    fun export(
        project: VisualProject,
        externalLabels: Map<String, String> = emptyMap(),
    ): Map<String, String> {
        val errors = VisualValidator.validate(project, externalLabels).filter { it.severity == "error" }
        require(errors.isEmpty()) { "可视化项目校验失败：${errors.joinToString("；") { it.message }}" }
        val files = LinkedHashMap<String, String>()
        files["ve_generated/00_ve_settings.rpy"] = settingsFile(project)
        files["ve_generated/01_ve_definitions.rpy"] = definitionsFile(project)
        val rawLines = rawTopLevelLines(project)
        if (rawLines.isNotEmpty()) {
            files["ve_generated/05_ve_raw_top_level.rpy"] = buildString {
                append(header(project))
                rawLines.forEach { line -> appendLine(line) }
            }
        }
        val storyGroups = LinkedHashMap<String, MutableList<VisualGraph>>()
        for (graph in project.graphs) {
            storyGroups.getOrPut(storyTargetRelativePath(graph)) { mutableListOf() }.add(graph)
        }
        for ((target, graphs) in storyGroups) {
            files[target] = storyFile(project, graphs)
        }
        return files
    }

    private fun header(project: VisualProject): String = buildString {
        appendLine("# $GENERATOR_MARK，请勿手改；请回到可视化编辑器修改后重新导出。")
        if (project.name.isNotEmpty()) appendLine("# 项目：${project.name.replace("\n", " ")}")
        appendLine()
    }

    private fun settingsFile(project: VisualProject): String = header(project) +
        "# 可视化导出设置（预留）。\n"

    private fun rawTopLevelLines(project: VisualProject): List<String> {
        val raw = project.extra["rawDefinitions"] as? List<*> ?: return emptyList()
        return raw.mapNotNull { (it as? String)?.trimEnd('\r', '\n') }.filter { it.isNotBlank() }
    }

    private fun definitionsFile(project: VisualProject): String = buildString {
        append(header(project))
        for (ch in project.characters) {
            append("define ${ch.varName} = Character(${quote(ch.name)}")
            if (ch.color.isNotEmpty()) append(", color=${quote(ch.color)}")
            val extraArgs = (ch.extra["characterArgs"] as? String)?.trim().orEmpty()
            if (extraArgs.isNotEmpty()) append(", $extraArgs")
            appendLine(")")
        }
        if (project.characters.isNotEmpty()) appendLine()
        for (img in project.images) {
            val expression = img.extra["expression"] as? String
            appendLine("image ${img.name} = ${if (!expression.isNullOrEmpty()) expression else quote(img.path)}")
        }
        if (project.images.isNotEmpty()) appendLine()
        for (v in project.variables) {
            val kw = if (v.isDefault) "default" else "define"
            appendLine("$kw ${v.name} = ${v.defaultExpression.ifEmpty { "0" }}")
        }
        // 舞台自定义摆位 transform（预设 left/center/right 不需要）
        val stageNodes = project.graphs.flatMap { g ->
            g.nodes.filter {
                (it.type == VisualNodeType.SHOW || it.type == VisualNodeType.SCENE) &&
                    StagePlacement.hasCustom(it)
            }.map { g to it }
        }
        if (stageNodes.isNotEmpty()) {
            appendLine()
            for ((graph, node) in stageNodes) {
                val p = StagePlacement.of(node)
                appendLine("transform ${StagePlacement.transformName(graph.id, node.id)}:")
                appendLine("    xalign ${formatNum(p.xalign)}")
                appendLine("    yalign ${formatNum(p.yalign)}")
                if (kotlin.math.abs(p.zoom - 1.0) > StagePlacement.EPS) {
                    appendLine("    zoom ${formatNum(p.zoom)}")
                }
            }
        }
    }

    private fun formatNum(v: Double): String {
        val s = String.format(java.util.Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
        return if (s.isEmpty() || s == "-0") "0" else s
    }

    /** 已接管的剧情 label 写回原脚本路径（原地留在 game/）；新建/无来源 graph 写到 ve_generated/。 */
    fun storyTargetRelativePath(graph: VisualGraph): String {
        val src = (graph.extra["sourceFile"] as? String).orEmpty().trim().replace('\\', '/')
        val parts = src.split('/')
        val safe = src.endsWith(".rpy", ignoreCase = true) &&
            !src.startsWith("/") && !src.startsWith(".") &&
            parts.none { it.isBlank() || it == "." || it == ".." } &&
            !src.startsWith("ve_generated/") && !src.startsWith("cache/") &&
            !src.startsWith("visual_editor/") && !src.contains("imported_backup") && !src.contains("..")
        return if (safe) src else "ve_generated/10_ve_story_${fileSafe(graph.label)}.rpy"
    }

    private fun storyFile(project: VisualProject, graphs: List<VisualGraph>): String = buildString {
        append(header(project))
        for (graph in graphs) {
            val params = (graph.extra["labelParams"] as? String).orEmpty()
            appendLine("label ${graph.label}$params:")
            val emitter = GraphEmitter(project, graph)
            val body = emitter.emit()
            if (body.isBlank()) {
                appendLine("    pass")
            } else {
                append(body)
            }
            appendLine()
        }
    }

    /**
     * Ren'Py 双引号字符串字面量：只做 Python 字符串层转义（反斜杠/引号/换行/制表符）。
     * 不转义 `[]{}%`，从而保留 Ren'Py 自身的变量插值 `[x]`、文本标签 `{b}` 与转义 `[[`/`{{`/`%%`。
     * 与 [RpyImporter.unquote] 严格互逆。
     */
    fun quote(text: String): String {
        val sb = StringBuilder("\"")
        for (c in text) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    private fun fileSafe(label: String): String =
        label.replace(Regex("[^A-Za-z0-9_]"), "_")

    /**
     * 沿边结构化展开节点图：
     * - next 边顺序执行；menu/condition 的分支递归展开，汇合点为其 next 目标；
     * - 入度 > 1 的节点生成本地 label（`.ve_<nodeId>`），再次到达时输出 jump，保证不无限展开；
     * - 主链未覆盖到的非 START 节点在 label 末尾保留输出，确保导入的语句不会因重排而丢失。
     */
    private class GraphEmitter(
        private val project: VisualProject,
        private val graph: VisualGraph,
    ) {
        private val lines = mutableListOf<String>()
        private val emitted = mutableSetOf<String>()
        private val definedLocalLabels = mutableSetOf<String>()
        private val needsLocalLabel: Set<String> = run {
            val indegree = mutableMapOf<String, Int>()
            for (e in graph.edges) indegree[e.toNodeId] = (indegree[e.toNodeId] ?: 0) + 1
            indegree.filterValues { it > 1 }.keys
        }

        fun emit(): String {
            val start = graph.startNode() ?: graph.nodes.firstOrNull() ?: return ""
            emitChain(start.id, indent = 1, stopIds = emptySet())
            val leftovers = graph.nodes.filter { it.type != VisualNodeType.START && it.id !in emitted }
            if (leftovers.isNotEmpty()) {
                // 确保主链以 return/jump 收尾，不会顺序落入下方保留节点
                val lastCode = lines.lastOrNull { !it.trimStart().startsWith("#") }?.trim()
                if (lastCode == null || !(lastCode.startsWith("return") || lastCode.startsWith("jump "))) {
                    line(1, "return")
                }
                for (node in leftovers) {
                    if (node.id in emitted) continue
                    emitChain(node.id, indent = 1, stopIds = emptySet())
                }
            }
            return lines.joinToString("\n") + if (lines.isEmpty()) "" else "\n"
        }

        private fun line(indent: Int, text: String) {
            lines += "    ".repeat(indent) + text
        }

        private fun localLabel(nodeId: String): String =
            ".ve_" + nodeId.replace(Regex("[^A-Za-z0-9_]"), "_")

        /** 从 [nodeId] 沿 next 链展开，直到链尾、[stopIds] 汇合点或已展开节点。 */
        private fun emitChain(nodeId: String?, indent: Int, stopIds: Set<String>) {
            var currentId = nodeId
            while (currentId != null && currentId !in stopIds) {
                val node = graph.nodeById(currentId) ?: return
                if (node.id in emitted) {
                    if (node.id in definedLocalLabels) {
                        line(indent, "jump ${localLabel(node.id)}")
                    } else {
                        line(indent, "jump ${graph.label}")
                    }
                    return
                }
                emitted += node.id
                if (node.id in needsLocalLabel && node.type != VisualNodeType.START) {
                    val lbl = localLabel(node.id)
                    definedLocalLabels += lbl
                    line(indent, "label $lbl:")
                    emitNode(node, indent + 1)
                } else {
                    emitNode(node, indent)
                }
                if (node.type == VisualNodeType.JUMP || node.type == VisualNodeType.RETURN) return
                currentId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            }
        }

        private fun emitNode(node: VisualNode, indent: Int) {
            if (node.type == VisualNodeType.START) {
                line(indent, "# @ve:start=${graph.id}:${node.id}")
            } else {
                line(indent, "# @ve:node=${graph.id}:${node.id}")
            }
            when (node.type) {
                VisualNodeType.START -> Unit
                VisualNodeType.DIALOGUE -> {
                    val speaker = project.characterById(node.characterId)?.varName
                        ?: node.speaker.ifEmpty { null }
                    val attrs = (node.extra["attributes"] as? String)?.takeIf { it.isNotEmpty() }
                        ?.let { " $it" } ?: ""
                    if (speaker != null) line(indent, "$speaker$attrs ${quote(node.text)}")
                    else line(indent, quote(node.text))
                }
                VisualNodeType.NARRATION -> line(indent, quote(node.text))
                VisualNodeType.COMMENT -> node.text.lineSequence().forEach {
                    line(indent, "# $it")
                }
                VisualNodeType.JUMP -> line(indent, "jump ${node.targetLabel}")
                VisualNodeType.CALL -> {
                    val args = (node.extra["callArgs"] as? String)?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
                    line(indent, "call ${node.targetLabel}$args")
                }
                VisualNodeType.RETURN -> {
                    val value = (node.extra["returnValue"] as? String)?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
                    line(indent, "return$value")
                }
                VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE -> {
                    val kw = node.type.wire
                    val sb = StringBuilder("$kw ${node.imageName}")
                    if (node.type != VisualNodeType.HIDE) {
                        when {
                            StagePlacement.hasCustom(node) ->
                                sb.append(" at ${StagePlacement.transformName(graph.id, node.id)}")
                            node.atPosition.isNotEmpty() -> sb.append(" at ${node.atPosition}")
                        }
                    }
                    if (node.layer.isNotEmpty()) sb.append(" onlayer ${node.layer}")
                    if (node.transition.isNotEmpty()) sb.append(" with ${node.transition}")
                    line(indent, sb.toString())
                }
                VisualNodeType.ASSIGN ->
                    line(indent, "\$ ${node.expression} = ${node.valueExpression.ifEmpty { "None" }}")
                VisualNodeType.PAUSE -> {
                    val pauseArgs = (node.extra["pauseArgs"] as? String)?.trim().orEmpty()
                    if (pauseArgs.isNotEmpty()) {
                        line(indent, "pause $pauseArgs")
                    } else {
                        val secs = node.expression.trim()
                        line(indent, if (secs.isEmpty()) "pause" else "pause $secs")
                    }
                }
                VisualNodeType.PYTHON -> emitRawBlock(node.text, indent)
                VisualNodeType.MENU -> emitMenu(node, indent)
                VisualNodeType.CONDITION -> emitCondition(node, indent)
                VisualNodeType.SCREEN -> {
                    val name = node.screenName.trim()
                    if (name.isEmpty()) {
                        line(indent, "# ve: screen 节点未填写界面名称（请在编辑器中补全）")
                        line(indent, "pass")
                    } else {
                        val rawArgs = (node.extra["screenArgs"] as? String)?.trim().orEmpty()
                        val args = when {
                            rawArgs.isEmpty() -> ""
                            rawArgs.startsWith("(") -> rawArgs
                            else -> "($rawArgs)"
                        }
                        val callPrefix = when (node.screenMode) {
                            "show" -> "show screen "
                            "hide" -> "hide screen "
                            else -> "call screen "
                        }
                        var stmt = "$callPrefix$name$args"
                        if (node.screenMode != "hide" && node.transition.isNotEmpty()) stmt += " with ${node.transition}"
                        if (node.screenMode == "hide") {
                            line(indent, stmt)
                        } else {
                            // call/show 未定义界面会抛 ScreenNotFound 崩溃，用官方 renpy.has_screen 守卫
                            line(indent, "if renpy.has_screen(${quote(name)}):")
                            line(indent + 1, stmt)
                        }
                    }
                }
            }
        }

        /** 保留节点内相对缩进原样输出（降级语句块如 python: / while: 不能压平缩进）。 */
        private fun emitRawBlock(text: String, indent: Int) {
            val rows = text.lineSequence().toList()
            val nonBlank = rows.filter { it.isNotBlank() }
            val minLead = nonBlank.minOfOrNull { ln -> ln.takeWhile { it == ' ' }.length } ?: 0
            for (r in rows) {
                if (r.isBlank()) continue
                val relative = r.drop(minLead).trimEnd()
                lines += "    ".repeat(indent) + relative
            }
        }

        private fun emitMenu(node: VisualNode, indent: Int) {
            val mergeId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            val stop = setOfNotNull(mergeId)
            val menuName = (node.extra["menuName"] as? String)?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
            line(indent, "menu$menuName:")
            if (node.menuPrompt.isNotEmpty()) line(indent + 1, quote(node.menuPrompt))
            node.menuChoices.forEachIndexed { index, choice ->
                val cond = if (choice.condition.isNotEmpty()) " if ${choice.condition}" else ""
                line(indent + 1, "${quote(choice.text)}$cond:")
                val branchId = graph.outgoing(node.id, VisualEdge.choicePort(index))?.toNodeId
                val before = lines.size
                emitChain(branchId, indent + 2, stop)
                if (lines.size == before) line(indent + 2, "pass")
            }
        }

        private fun emitCondition(node: VisualNode, indent: Int) {
            val mergeId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            val stop = setOfNotNull(mergeId)
            line(indent, "if ${node.expression.ifEmpty { "True" }}:")
            val before = lines.size
            emitChain(graph.outgoing(node.id, VisualEdge.PORT_TRUE)?.toNodeId, indent + 1, stop)
            if (lines.size == before) line(indent + 1, "pass")
            val falseId = graph.outgoing(node.id, VisualEdge.PORT_FALSE)?.toNodeId
            if (falseId != null) {
                line(indent, "else:")
                val beforeElse = lines.size
                emitChain(falseId, indent + 1, stop)
                if (lines.size == beforeElse) line(indent + 1, "pass")
            }
        }
    }
}
