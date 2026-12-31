package com.renpy.mobile.core.visual

/**
 * 节点图 -> 标准 Ren'Py .rpy 多文件导出（纯 JVM）。
 *
 * 布局对齐 renpy_version（MIT）约定：`game/ve_generated/00_ve_settings.rpy`、
 * `01_ve_definitions.rpy`、`10_ve_story_<label>.rpy`，每节点前带
 * `# @ve:node=<graphId>:<nodeId>` 映射注释（lint 报错跳节点靠它）。
 * 导出为零专有运行时的标准脚本，可在原版 Ren'Py 直接运行。
 */
object RpyExporter {

    /** 相对 game/ 的路径 -> 文件内容。校验有 error 时抛 IllegalArgumentException。 */
    fun export(project: VisualProject): Map<String, String> {
        val errors = VisualValidator.validate(project).filter { it.severity == "error" }
        require(errors.isEmpty()) { "可视化项目校验失败：${errors.joinToString("；") { it.message }}" }
        val files = LinkedHashMap<String, String>()
        files["ve_generated/00_ve_settings.rpy"] = settingsFile(project)
        files["ve_generated/01_ve_definitions.rpy"] = definitionsFile(project)
        for (graph in project.graphs) {
            files["ve_generated/10_ve_story_${fileSafe(graph.label)}.rpy"] = storyFile(project, graph)
        }
        return files
    }

    private fun header(project: VisualProject): String = buildString {
        appendLine("# 由 Ren'PyndIDE 可视化编辑器生成，请勿手改；改动请同步 visual_editor/project.json。")
        if (project.name.isNotEmpty()) appendLine("# 项目：${project.name.replace("\n", " ")}")
        appendLine()
    }

    private fun settingsFile(project: VisualProject): String = header(project) +
        "# 可视化导出设置（预留）。\n"

    private fun definitionsFile(project: VisualProject): String = buildString {
        append(header(project))
        for (ch in project.characters) {
            append("define ${ch.varName} = Character(${quote(ch.name)}")
            if (ch.color.isNotEmpty()) append(", color=${quote(ch.color)}")
            appendLine(")")
        }
        if (project.characters.isNotEmpty()) appendLine()
        for (img in project.images) {
            appendLine("image ${img.name} = ${quote(img.path)}")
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

    private fun storyFile(project: VisualProject, graph: VisualGraph): String = buildString {
        append(header(project))
        appendLine("label ${graph.label}:")
        val emitter = GraphEmitter(project, graph)
        val body = emitter.emit()
        if (body.isBlank()) {
            appendLine("    pass")
        } else {
            append(body)
        }
    }

    /** Ren'Py 双引号字符串字面量：转义反斜杠/引号/换行，并转义文本标签与插值括号。 */
    fun quote(text: String): String {
        val sb = StringBuilder("\"")
        for (c in text) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '[' -> sb.append("[[")
                '{' -> sb.append("{{")
                '%' -> sb.append("%%")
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
     * - 入度 > 1 或成环的节点生成本地 label（`.ve_<nodeId>`），再次到达时输出 jump，
     *   保证循环/汇合结构可运行且不无限展开。
     */
    private class GraphEmitter(
        private val project: VisualProject,
        private val graph: VisualGraph,
    ) {
        private val lines = mutableListOf<String>()
        private val emitted = mutableSetOf<String>()
        private val needsLocalLabel: Set<String> = run {
            val indegree = mutableMapOf<String, Int>()
            for (e in graph.edges) indegree[e.toNodeId] = (indegree[e.toNodeId] ?: 0) + 1
            indegree.filterValues { it > 1 }.keys
        }

        fun emit(): String {
            val start = graph.startNode() ?: graph.nodes.firstOrNull() ?: return ""
            emitChain(start.id, indent = 1, stopIds = emptySet())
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
                    line(indent, "jump ${localLabel(node.id)}")
                    return
                }
                emitted += node.id
                if (node.id in needsLocalLabel && node.type != VisualNodeType.START) {
                    line(indent, "label ${localLabel(node.id)}:")
                    emitNode(node, indent + 1)
                } else {
                    emitNode(node, indent)
                }
                if (node.type == VisualNodeType.JUMP || node.type == VisualNodeType.RETURN) return
                currentId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            }
        }

        private fun emitNode(node: VisualNode, indent: Int) {
            line(indent, "# @ve:node=${graph.id}:${node.id}")
            when (node.type) {
                VisualNodeType.START -> Unit
                VisualNodeType.DIALOGUE -> {
                    val speaker = project.characterById(node.characterId)?.varName
                        ?: node.speaker.ifEmpty { null }
                    if (speaker != null) line(indent, "$speaker ${quote(node.text)}")
                    else line(indent, quote(node.text))
                }
                VisualNodeType.NARRATION -> line(indent, quote(node.text))
                VisualNodeType.COMMENT -> node.text.lineSequence().forEach {
                    line(indent, "# $it")
                }
                VisualNodeType.JUMP -> line(indent, "jump ${node.targetLabel}")
                VisualNodeType.CALL -> line(indent, "call ${node.targetLabel}")
                VisualNodeType.RETURN -> line(indent, "return")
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
                    val secs = node.expression.trim()
                    line(indent, if (secs.isEmpty()) "pause" else "pause $secs")
                }
                VisualNodeType.PYTHON -> node.text.lineSequence().forEach {
                    if (it.isNotBlank()) line(indent, it.trim())
                }
                VisualNodeType.MENU -> emitMenu(node, indent)
                VisualNodeType.CONDITION -> emitCondition(node, indent)
            }
        }

        private fun emitMenu(node: VisualNode, indent: Int) {
            val mergeId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            val stop = setOfNotNull(mergeId)
            line(indent, "menu:")
            if (node.menuPrompt.isNotEmpty()) line(indent + 1, quote(node.menuPrompt))
            node.menuChoices.forEachIndexed { index, choice ->
                val cond = if (choice.condition.isNotEmpty()) " if ${choice.condition}" else ""
                line(indent + 1, "${quote(choice.text)}$cond:")
                val branchId = graph.outgoing(node.id, VisualEdge.choicePort(index))?.toNodeId
                val before = lines.size
                emitChain(branchId, indent + 2, stop)
                if (lines.size == before) line(indent + 2, "pass")
            }
            if (node.menuChoices.isEmpty()) line(indent + 1, "pass")
        }

        private fun emitCondition(node: VisualNode, indent: Int) {
            val mergeId = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
            val stop = setOfNotNull(mergeId)
            line(indent, "if ${node.expression.ifEmpty { "True" }}:")
            var before = lines.size
            emitChain(graph.outgoing(node.id, VisualEdge.PORT_TRUE)?.toNodeId, indent + 1, stop)
            if (lines.size == before) line(indent + 1, "pass")
            val falseId = graph.outgoing(node.id, VisualEdge.PORT_FALSE)?.toNodeId
            if (falseId != null) {
                line(indent, "else:")
                before = lines.size
                emitChain(falseId, indent + 1, stop)
                if (lines.size == before) line(indent + 1, "pass")
            }
        }
    }
}
