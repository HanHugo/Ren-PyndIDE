package com.renpy.mobile.core.visual

/**
 * 现有 Ren'Py .rpy 脚本 -> 节点图导入（纯 JVM）。
 *
 * 与 [RpyExporter] 配对做往返：导出文件里的 `# @ve:node=<graphId>:<nodeId>` 与
 * `# @ve:start=<graphId>:<nodeId>` 注释在导入时恢复 graph/node id；手写脚本按语法
 * 解析成节点，无法识别的语句降级为 PYTHON 原样节点（保留相对缩进，整块再导出）。
 *
 * 保真约定：字符串层只做反斜杠转义，Ren'Py 的 `[x]` 插值、`{b}` 标签、`[[`/`%%` 原样保留；
 * label 参数、对话属性、call/return 参数、Character 额外参数写入 extra 并由导出器还原；
 * 无法结构化的顶层 screen/style/transform/init 块按原始缩进存入 project.extra["rawDefinitions"]，
 * 由导出器写入 05_ve_raw_top_level.rpy。
 */
object RpyImporter {

    data class ImportResult(val project: VisualProject, val warnings: List<String>)

    /** 单文件导入。 */
    fun importScript(text: String, projectName: String = ""): ImportResult =
        importFiles(mapOf("script.rpy" to text), projectName, trackSourceFile = false)

    /** 多文件导入（路径 -> 内容），定义与 label 跨文件合并。 */
    fun importFiles(
        files: Map<String, String>,
        projectName: String = "",
        trackSourceFile: Boolean = false,
    ): ImportResult {
        val state = State(trackSourceFile = trackSourceFile)
        // 预扫描舞台 transform 定义（文件顺序不保证定义在前）
        for (text in files.values) scanStageTransforms(text, state.stageTransforms)
        for ((path, text) in files) {
            state.currentFile = path
            Parser(state, preprocess(text)).parseTopLevel()
        }
        // 对话说话人回填 characterId
        val byVar = state.characters.associateBy { it.varName }
        val graphs = state.graphs.map { g ->
            g.copy(nodes = g.nodes.map { n ->
                if (n.type == VisualNodeType.DIALOGUE && n.characterId.isEmpty()) {
                    byVar[n.speaker]?.let { n.copy(characterId = it.id, speaker = "") } ?: n
                } else n
            })
        }
        val extra = mutableMapOf<String, Any?>()
        if (state.rawDefinitions.isNotEmpty()) extra["rawDefinitions"] = state.rawDefinitions.toList()
        val project = VisualProject(
            name = projectName,
            graphs = graphs,
            characters = state.characters,
            images = state.images,
            variables = state.variables,
            activeGraphId = graphs.firstOrNull()?.id ?: "",
            extra = extra,
        )
        if (state.rawScreenBlocks > 0) {
            state.warnings += "已原样保留 ${state.rawScreenBlocks} 个 screen 界面块（不参与节点图编辑，保存导出时完整写回 game/ve_generated/05_ve_raw_top_level.rpy）"
        }
        val otherRaw = state.rawInitBlocks + state.rawStyleBlocks +
            state.rawTransformBlocks + state.rawOtherTopBlocks
        if (otherRaw > 0) {
            state.warnings += "已原样保留 $otherRaw 个初始化/样式/其它顶层代码块（保存导出时完整写回，不会丢失）"
        }
        return ImportResult(project, state.warnings)
    }

    // ---------- 预处理 ----------

    private data class RawLine(val indent: Int, val content: String)

    /** 去空行、展开 tab、合并括号未闭合与三引号未闭合的续行。 */
    private fun preprocess(text: String): List<RawLine> {
        val out = mutableListOf<RawLine>()
        var pending: RawLine? = null
        for (raw in text.lineSequence()) {
            val expanded = raw.replace("\t", "    ")
            if (expanded.isBlank()) continue
            val indent = expanded.takeWhile { it == ' ' }.length
            val content = expanded.trim()
            val cur = pending
            if (cur != null) {
                val joined = cur.copy(content = cur.content + "\n" + content)
                if (isBalanced(joined.content)) { out += joined; pending = null } else pending = joined
                continue
            }
            val line = RawLine(indent, content)
            if (isBalanced(content) || content.startsWith("#")) out += line else pending = line
        }
        pending?.let { out += it }
        return out
    }

    private fun isBalanced(s: String): Boolean {
        var depth = 0
        var quote: Char? = null
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == '\\') i++
                else if (c == quote) quote = null
            } else when (c) {
                '"', '\'' -> quote = c
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
            }
            i++
        }
        return depth <= 0 && quote == null
    }

    // ---------- 状态 ----------

    private class State(val trackSourceFile: Boolean = false) {
        val graphs = mutableListOf<VisualGraph>()
        val characters = mutableListOf<VisualCharacter>()
        val images = mutableListOf<VisualImageDef>()
        val variables = mutableListOf<VisualVariable>()
        val rawDefinitions = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        var rawScreenBlocks = 0; var rawInitBlocks = 0; var rawStyleBlocks = 0
        var rawTransformBlocks = 0; var rawOtherTopBlocks = 0
        /** transform ve_pos_* 名 -> (xalign, yalign, zoom)。 */
        val stageTransforms = mutableMapOf<String, Triple<Double, Double, Double>>()
        var currentFile = ""
        var charSeq = 0; var imageSeq = 0; var varSeq = 0
    }

    /** 解析中间项：节点 + 分支子序列；gotoLocal 为 jump .ve_x 的伪项。 */
    private class Item(
        val node: VisualNode? = null,
        val branches: List<Pair<String, List<Item>>> = emptyList(),
        val gotoLocal: String = "",
    )

    private class Parser(private val state: State, private val lines: List<RawLine>) {
        private var pos = 0
        private var nodeSeq = 0
        private var edgeSeq = 0
        private val usedNodeIds = mutableSetOf<String>()
        private var currentGraphId = ""
        private var currentLabel = ""
        private val localLabelTargets = mutableMapOf<String, String>()

        fun parseTopLevel() {
            while (pos < lines.size) {
                val line = lines[pos]
                val c = line.content
                when {
                    c.startsWith("#") -> pos++
                    c.startsWith("label ") -> parseLabel()
                    c.startsWith("define ") || c.startsWith("default ") -> { parseDefinition(c); pos++ }
                    c.startsWith("image ") -> { parseImageDef(c); pos++ }
                    // 舞台 transform 已预扫描还原到节点 extra，不进 rawDefinitions
                    c.startsWith("transform ve_pos_") -> { pos++; collectBlock(line.indent) }
                    c == "init:" || (c.startsWith("init ") && c.endsWith(":")) -> {
                        pos++
                        val block = collectBlock(line.indent)
                        // 纯 define/default/image/注释的 init 块可以拆成定义；混有 Python 等语句时
                        // 连 init 头整块原样保留，避免剥掉块头后语句失效。
                        val splittable = block.isNotEmpty() && block.all { b ->
                            b.content.startsWith("#") ||
                                (b.content.startsWith("define ") || b.content.startsWith("default ") ||
                                    b.content.startsWith("image ")) && !b.content.contains('\n')
                        }
                        if (splittable) {
                            for (b in block) {
                                when {
                                    b.content.startsWith("define ") || b.content.startsWith("default ") ->
                                        parseDefinition(b.content)
                                    b.content.startsWith("image ") -> parseImageDef(b.content)
                                }
                            }
                        } else {
                            state.rawInitBlocks++
                            rawTop(line)
                            block.forEach { rawTop(it) }
                        }
                    }
                    else -> {
                        when {
                            c == "screen:" || c.startsWith("screen ") || c.startsWith("screen:") -> state.rawScreenBlocks++
                            c == "style:" || c.startsWith("style ") -> state.rawStyleBlocks++
                            c == "transform:" || c.startsWith("transform ") -> state.rawTransformBlocks++
                            else -> state.rawOtherTopBlocks++
                        }
                        rawTop(line); pos++; collectBlock(line.indent).forEach { rawTop(it) }
                    }
                }
            }
        }

        /** 原样保留到 rawDefinitions（按块汇总提示，不逐行刷警告）。 */
        private fun rawTop(line: RawLine) {
            state.rawDefinitions += " ".repeat(line.indent) + line.content
        }

        /** 收集 indent 大于 [parentIndent] 的后续行（不含父行）。 */
        private fun collectBlock(parentIndent: Int): List<RawLine> {
            val out = mutableListOf<RawLine>()
            while (pos < lines.size && lines[pos].indent > parentIndent) out += lines[pos++]
            return out
        }

        // ---------- 定义 ----------

        private fun parseDefinition(c: String) {
            val isDefault = c.startsWith("default ")
            val rest = c.removePrefix(if (isDefault) "default " else "define ").trim()
            val eq = rest.indexOf('=')
            if (eq < 0) { state.rawDefinitions += c; return }
            val name = rest.substring(0, eq).trim()
            val expr = rest.substring(eq + 1).trim()
            if (!VisualValidator.isValidIdentifier(name)) {
                state.rawDefinitions += c
                state.warnings += "${state.currentFile}: 定义名非简单标识符，原样保存：$name"
                return
            }
            val charMatch = Regex("""^Character\s*\((.*)\)$""", RegexOption.DOT_MATCHES_ALL).matchEntire(expr)
            if (!isDefault && charMatch != null) {
                val args = splitArgs(charMatch.groupValues[1])
                val firstArg = args.firstOrNull()?.trim()
                // 首参不是字符串字面量（如 Character(_("名字")) 或动态表达式）时按原样定义保留
                if (firstArg != null && firstArg.isNotEmpty() && unquote(firstArg) == null) {
                    state.rawDefinitions += c
                    state.warnings += "${state.currentFile}: Character 参数非字面量字符串，原样保存"
                    return
                }
                val displayName = firstArg?.let { unquote(it) } ?: name
                val color = args.firstOrNull { it.trim().startsWith("color=") }
                    ?.substringAfter('=')?.trim()?.let { unquote(it) } ?: ""
                val otherArgs = args.drop(1).filter { !it.trim().startsWith("color=") }
                state.characters += VisualCharacter(
                    id = "c${++state.charSeq}", varName = name, name = displayName, color = color,
                    extra = if (otherArgs.isEmpty()) emptyMap()
                    else mapOf("characterArgs" to otherArgs.joinToString(", ") { it.trim() }),
                )
                if (otherArgs.isNotEmpty()) {
                    state.warnings += "${state.currentFile}: Character $name 的额外参数导出时不还原：${otherArgs.joinToString()}"
                }
                return
            }
            state.variables += VisualVariable(
                id = "v${++state.varSeq}", name = name,
                defaultExpression = expr, isDefault = isDefault,
            )
        }

        private fun parseImageDef(c: String) {
            val rest = c.removePrefix("image ").trim()
            val eq = rest.indexOf('=')
            if (eq < 0) { state.rawDefinitions += c; return }
            val name = rest.substring(0, eq).trim()
            val expr = rest.substring(eq + 1).trim()
            val path = unquote(expr)
            if (path == null) {
                state.warnings += "${state.currentFile}: image $name 为表达式定义，导出会被引号化：$expr"
            }
            state.images += VisualImageDef(
                id = "i${++state.imageSeq}", name = name, path = path ?: expr,
                extra = if (path == null) mapOf("expression" to expr) else emptyMap(),
            )
        }

        // ---------- label / 图 ----------

        private fun parseLabel() {
            val line = lines[pos++]
            val header = line.content.removePrefix("label ").removeSuffix(":").trim()
            val paren = header.indexOf('(')
            val rawName = if (paren >= 0) header.substring(0, paren).trim() else header
            val params = if (paren >= 0) header.substring(paren) else ""
            val label = when {
                rawName.startsWith(".") && currentLabel.isNotEmpty() -> currentLabel + rawName
                else -> rawName
            }
            if (!rawName.startsWith(".")) currentLabel = label
            usedNodeIds.clear(); localLabelTargets.clear()
            nodeSeq = 0; edgeSeq = 0
            currentGraphId = "g_" + label.replace(Regex("[^A-Za-z0-9_]"), "_")
            val blockLines = collectBlock(line.indent)
            val items = BlockParser(blockLines.toMutableList()).parseSequence(blockLines.firstOrNull()?.indent ?: line.indent + 4)
            val nodes = mutableListOf<VisualNode>()
            val edges = mutableListOf<VisualEdge>()
            collectNodes(items, nodes)
            // 保证有 start 节点
            val startItem = items.firstOrNull()
            if (startItem?.node?.type != VisualNodeType.START) {
                val start = VisualNode(uniqueId("start"), VisualNodeType.START, y = -140.0)
                nodes.add(0, start)
                val firstId = firstNodeId(items)
                if (firstId != null) edges += edge(start.id, firstId, VisualEdge.PORT_NEXT)
            }
            linkSequence(items, mergeTarget = null, edges = edges)
            autoLayout(nodes, edges)
            val gExtra = mutableMapOf<String, Any?>()
            if (params.isNotEmpty()) gExtra["labelParams"] = params
            if (state.trackSourceFile) gExtra["sourceFile"] = state.currentFile
            val graph = VisualGraph(
                id = currentGraphId, label = label, nodes = nodes, edges = edges,
                extra = gExtra,
            )
            if (state.graphs.any { it.label == label }) {
                state.warnings += "${state.currentFile}: label 重复，后者覆盖风险：$label"
            }
            state.graphs += graph
        }

        private fun collectNodes(items: List<Item>, out: MutableList<VisualNode>) {
            for (item in items) {
                item.node?.let { out += it }
                item.branches.forEach { collectNodes(it.second, out) }
            }
        }

        private fun firstNodeId(items: List<Item>): String? {
            for (item in items) {
                if (item.gotoLocal.isNotEmpty()) return localLabelTargets[item.gotoLocal]
                item.node?.let { return it.id }
            }
            return null
        }

        private fun edge(from: String, to: String, port: String) =
            VisualEdge("e${++edgeSeq}", from, to, port)

        /**
         * 链接序列：顺序 next 边；分支尾 -> mergeTarget；
         * menu/condition 的 next -> 汇合点；jump/return 不连 next；
         * gotoLocal 伪项把前驱 next 改指向本地 label 的首节点。
         */
        private fun linkSequence(items: List<Item>, mergeTarget: String?, edges: MutableList<VisualEdge>) {
            items.forEachIndexed { i, item ->
                val nextId = firstNodeId(items.drop(i + 1)) ?: mergeTarget
                val node = item.node ?: return@forEachIndexed
                if (item.branches.isNotEmpty() || node.type == VisualNodeType.MENU ||
                    node.type == VisualNodeType.CONDITION
                ) {
                    if (nextId != null) edges += edge(node.id, nextId, VisualEdge.PORT_NEXT)
                    for ((port, branch) in item.branches) {
                        val branchFirst = firstNodeId(branch)
                        when {
                            branchFirst != null -> edges += edge(node.id, branchFirst, port)
                            nextId != null -> edges += edge(node.id, nextId, port)
                        }
                        linkSequence(branch, mergeTarget = nextId, edges = edges)
                    }
                } else if (node.type != VisualNodeType.JUMP && node.type != VisualNodeType.RETURN) {
                    if (nextId != null) edges += edge(node.id, nextId, VisualEdge.PORT_NEXT)
                }
            }
        }

        private fun uniqueId(preferred: String): String {
            var id = preferred
            var n = 2
            while (!usedNodeIds.add(id)) id = "${preferred}_${n++}"
            return id
        }

        private fun nextNodeId(recovered: String?): String =
            uniqueId(recovered?.takeIf { it.isNotEmpty() } ?: "n${++nodeSeq}")

        private fun layout(node: VisualNode, @Suppress("UNUSED_PARAMETER") depth: Int): VisualNode = node

        /**
         * 分层网格自动排布（单位 dp）：按从入口出发的最长链路深度分行、同排按列错开。
         * 行高按该行最高卡片动态计算（menu 卡片比普通卡片高），任何节点都不重叠。
         */
        private fun autoLayout(nodes: MutableList<VisualNode>, edges: List<VisualEdge>) {
            if (nodes.isEmpty()) return
            val ids = nodes.map { it.id }.toSet()
            val adj = nodes.associate { n ->
                n.id to edges.filter { it.fromNodeId == n.id && it.toNodeId != n.id }
                    .map { it.toNodeId }.filter { it in ids }.distinct()
            }
            val row = HashMap<String, Int>().apply { put(nodes.first().id, 0) }
            repeat(nodes.size) {
                for ((from, tos) in adj) {
                    val r = row[from] ?: continue
                    for (to in tos) if ((row[to] ?: -1) < r + 1) row[to] = r + 1
                }
            }
            // 不可达（游离）节点放到现有最大行之后，不挤在 row=0
            var nextFreeRow = (row.values.maxOrNull() ?: 0) + 1
            for (n in nodes) if (n.id !in row) row[n.id] = nextFreeRow++

            val grouped = nodes.withIndex().groupBy { row[it.value.id] ?: 0 }
                .toSortedMap()
            val colOf = HashMap<String, Int>()
            var curY = 0.0
            for ((_, list) in grouped) {
                val sorted = list.sortedBy { it.index }
                val usedCols = mutableSetOf<Int>()
                var maxH = 0.0
                for (indexed in sorted) {
                    val n = indexed.value
                    var col = 0
                    while (col in usedCols) col++
                    usedCols += col
                    colOf[n.id] = col
                    val h = if (n.type == VisualNodeType.MENU) {
                        88.0 + n.menuChoices.size.coerceAtMost(6) * 26.0
                    } else 88.0
                    if (h > maxH) maxH = h
                }
                for (indexed in sorted) {
                    nodes[indexed.index] = indexed.value.copy(
                        x = (colOf[indexed.value.id] ?: 0) * 320.0,
                        y = curY,
                    )
                }
                curY += maxH + 64.0
            }
        }

        // ---------- 块内解析 ----------

        private inner class BlockParser(private val block: MutableList<RawLine>) {
            private var p = 0
            private var pendingVeId: String? = null

            fun parseSequence(indent: Int, depth: Int = 0): List<Item> {
                val items = mutableListOf<Item>()
                while (p < block.size) {
                    val line = block[p]
                    if (line.indent < indent) break
                    if (line.indent > indent) { // 无头缩进块：整体降级
                        val sub = collectSub(indent)
                        items += pythonItem(sub, depth)
                        continue
                    }
                    val c = line.content
                    val veStart = Regex("""^#\s*@ve:start=([^:\s]+):(\S+)\s*$""").matchEntire(c)
                    val ve = Regex("""^#\s*@ve:node=([^:\s]+):(\S+)\s*$""").matchEntire(c)
                    when {
                        veStart != null -> {
                            // START 节点有独立标记，绝不靠「后无语句」猜测
                            pendingVeId = null
                            currentGraphId = veStart.groupValues[1]
                            val sid = uniqueId(veStart.groupValues[2])
                            items += Item(layout(VisualNode(sid, VisualNodeType.START), depth))
                            p++
                        }
                        ve != null -> {
                            currentGraphId = ve.groupValues[1]
                            pendingVeId = ve.groupValues[2]
                            p++
                        }
                        c.startsWith("#") -> items += parseComment(indent, depth)
                        c == "pass" -> { pendingVeId = null; p++ }
                        c.startsWith("label .") -> items += parseLocalLabel(indent, depth)
                        c.startsWith("menu") && (c == "menu:" || c.startsWith("menu ") || c.startsWith("menu:")) ->
                            items += parseMenu(indent, depth)
                        c.startsWith("if ") && c.endsWith(":") -> items += parseCondition(indent, depth)
                        else -> items += parseStatement(indent, depth)
                    }
                }
                pendingVeId = null
                return items
            }

            private fun collectSub(parentIndent: Int): List<RawLine> {
                val out = mutableListOf<RawLine>()
                while (p < block.size && block[p].indent > parentIndent) out += block[p++]
                return out
            }

            private fun takeVeId(): String? = pendingVeId.also { pendingVeId = null }

            private fun parseComment(indent: Int, depth: Int): Item {
                val veId = takeVeId()
                val texts = mutableListOf<String>()
                while (p < block.size && block[p].indent == indent &&
                    block[p].content.startsWith("#") &&
                    !block[p].content.contains("@ve:node=")
                ) {
                    texts += block[p].content.removePrefix("#").trim()
                    p++
                }
                return Item(layout(
                    VisualNode(nextNodeId(veId), VisualNodeType.COMMENT, text = texts.joinToString("\n")),
                    depth,
                ))
            }

            private fun parseLocalLabel(indent: Int, depth: Int): List<Item> {
                val header = block[p].content.removePrefix("label ").removeSuffix(":").trim()
                p++
                val subIndent = block.getOrNull(p)?.indent ?: indent + 4
                val items = parseSequence(subIndent, depth)
                firstNodeId(items)?.let { localLabelTargets[header] = it }
                return items
            }

            private fun parseMenu(indent: Int, depth: Int): Item {
                val veId = takeVeId()
                val header = block[p].content; p++
                val menuName = header.removePrefix("menu").removeSuffix(":").trim()
                var prompt = ""
                var promptSpeaker = ""
                val choices = mutableListOf<VisualMenuChoice>()
                val branches = mutableListOf<Pair<String, List<Item>>>()
                val childIndent = block.getOrNull(p)?.indent ?: indent + 4
                while (p < block.size && block[p].indent == childIndent) {
                    val c = block[p].content
                    val choiceMatch = Regex("""^("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*')\s*(?:if\s+(.+?))?\s*:$""")
                        .matchEntire(c)
                    val say = parseSay(c)
                    when {
                        choiceMatch != null -> {
                            p++
                            choices += VisualMenuChoice(
                                text = unquote(choiceMatch.groupValues[1]) ?: "",
                                condition = choiceMatch.groupValues[2].trim(),
                            )
                            val branchIndent = block.getOrNull(p)?.indent ?: childIndent + 4
                            branches += VisualEdge.choicePort(choices.lastIndex) to
                                parseSequence(branchIndent, depth + 1)
                        }
                        say != null && choices.isEmpty() -> {
                            prompt = say.second; promptSpeaker = say.first; p++
                        }
                        c.startsWith("#") -> p++
                        else -> { // menu 内未知行降级为选项分支外的 python 节点并入上一分支
                            val item = parseStatement(childIndent, depth + 1)
                            if (branches.isEmpty()) {
                                choices += VisualMenuChoice("")
                                branches += VisualEdge.choicePort(0) to listOf(item)
                            } else {
                                val last = branches.removeAt(branches.lastIndex)
                                branches += last.first to (last.second + item)
                            }
                        }
                    }
                }
                val extra = mutableMapOf<String, Any?>()
                if (menuName.isNotEmpty()) extra["menuName"] = menuName
                if (promptSpeaker.isNotEmpty()) extra["promptSpeaker"] = promptSpeaker
                val node = layout(
                    VisualNode(
                        nextNodeId(veId), VisualNodeType.MENU,
                        menuPrompt = prompt, menuChoices = choices, extra = extra,
                    ), depth,
                )
                return Item(node, branches)
            }

            private fun parseCondition(indent: Int, depth: Int): Item {
                val veId = takeVeId()
                val expr = block[p].content.removePrefix("if ").removeSuffix(":").trim(); p++
                val trueIndent = block.getOrNull(p)?.indent ?: indent + 4
                val trueBranch = parseSequence(trueIndent, depth + 1)
                var falseBranch: List<Item> = emptyList()
                var hasFalse = false
                if (p < block.size && block[p].indent == indent) {
                    val c = block[p].content
                    when {
                        c.startsWith("elif ") && c.endsWith(":") -> {
                            // elif 改写为嵌套 condition 放在 false 分支
                            block[p] = RawLine(indent, "if " + c.removePrefix("elif "))
                            falseBranch = listOf(parseCondition(indent, depth + 1))
                            hasFalse = true
                        }
                        c == "else:" -> {
                            p++
                            val elseIndent = block.getOrNull(p)?.indent ?: indent + 4
                            falseBranch = parseSequence(elseIndent, depth + 1)
                            hasFalse = true
                        }
                    }
                }
                val node = layout(
                    VisualNode(nextNodeId(veId), VisualNodeType.CONDITION, expression = expr), depth,
                )
                val branches = mutableListOf(VisualEdge.PORT_TRUE to trueBranch)
                if (hasFalse) branches += VisualEdge.PORT_FALSE to falseBranch
                return Item(node, branches)
            }

            private fun pythonItem(lines: List<RawLine>, depth: Int, veId: String? = null): Item {
                val base = lines.minOfOrNull { it.indent } ?: 0
                val text = lines.joinToString("\n") { " ".repeat(it.indent - base) + it.content }
                return Item(layout(
                    VisualNode(nextNodeId(veId), VisualNodeType.PYTHON, text = text), depth,
                ))
            }

            private fun parseStatement(indent: Int, depth: Int): Item {
                val veId = takeVeId()
                val line = block[p]
                val c = line.content
                // 带子块的未知语句（while/for/python:/screen 等）整块降级
                val hasBlock = p + 1 < block.size && block[p + 1].indent > indent
                fun degrade(): Item {
                    val lines = mutableListOf(block[p++])
                    lines += collectSub(indent)
                    return pythonItem(lines, depth, veId)
                }
                fun node(n: VisualNode): Item { p++; return Item(layout(n, depth)) }

                return when {
                    c.startsWith("jump ") -> {
                        val target = c.removePrefix("jump ").trim()
                        when {
                            target.startsWith(".") -> { takeVeId(); p++; Item(gotoLocal = target) }
                            (VisualValidator.isValidLabel(target) && target !in RENPY_STATEMENT_KEYWORDS) ->
                                node(VisualNode(nextNodeId(veId), VisualNodeType.JUMP, targetLabel = target))
                            else -> degrade()
                        }
                    }
                    c.startsWith("call screen ") || c == "call screen" -> degrade()
                    c.startsWith("call ") -> {
                        val rest = c.removePrefix("call ").trim()
                        val target = rest.split(Regex("\\s+")).first()
                        if (VisualValidator.isValidLabel(target) && !hasBlock) {
                            val extra = if (rest.length > target.length)
                                mapOf<String, Any?>("callArgs" to rest.substring(target.length).trim())
                            else emptyMap()
                            node(VisualNode(nextNodeId(veId), VisualNodeType.CALL,
                                targetLabel = target, extra = extra))
                        } else degrade()
                    }
                    c == "return" || c.startsWith("return ") -> {
                        val value = c.removePrefix("return").trim()
                        node(VisualNode(nextNodeId(veId), VisualNodeType.RETURN,
                            extra = if (value.isEmpty()) emptyMap()
                            else mapOf("returnValue" to value)))
                    }
                    c.startsWith("scene ") || c == "scene" ||
                        c.startsWith("show ") || c.startsWith("hide ") -> {
                        if (hasBlock) degrade() else parseImageStatement(c, veId, depth)
                            .also { p++ }
                    }
                    c.startsWith("$ ") || c.startsWith("$\t") -> {
                        val stmt = c.substring(1).trim()
                        val assign = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*(\+|-|\*|/|//|%|\*\*)?=(?!=)\s*(.+)$""")
                            .matchEntire(stmt)
                        if (assign != null) {
                            val name = assign.groupValues[1]
                            val op = assign.groupValues[2]
                            val rhs = assign.groupValues[3].trim()
                            val value = if (op.isEmpty()) rhs else "$name $op ($rhs)"
                            node(VisualNode(nextNodeId(veId), VisualNodeType.ASSIGN,
                                expression = name, valueExpression = value))
                        } else degrade()
                    }
                    c == "pause" || c.startsWith("pause ") -> {
                        val rest = c.removePrefix("pause").trim()
                        val secs = rest.split(Regex("\\s+")).firstOrNull() ?: ""
                        node(VisualNode(nextNodeId(veId), VisualNodeType.PAUSE,
                            expression = if (secs.toDoubleOrNull() != null) secs else "",
                            extra = if (rest.isNotEmpty() && rest != secs)
                                mapOf("pauseArgs" to rest) else emptyMap()))
                    }
                    else -> {
                        val say = parseSay(c)
                        if (say != null && !hasBlock) {
                            val (speaker, text, attrs) = say
                            if (speaker.isEmpty()) {
                                node(VisualNode(nextNodeId(veId), VisualNodeType.NARRATION, text = text))
                            } else {
                                node(VisualNode(nextNodeId(veId), VisualNodeType.DIALOGUE,
                                    text = text, speaker = speaker,
                                    extra = if (attrs.isEmpty()) emptyMap()
                                    else mapOf("attributes" to attrs)))
                            }
                        } else degrade()
                    }
                }
            }

            private fun parseImageStatement(c: String, veId: String?, depth: Int): Item {
                val type = when {
                    c.startsWith("scene") -> VisualNodeType.SCENE
                    c.startsWith("show") -> VisualNodeType.SHOW
                    else -> VisualNodeType.HIDE
                }
                var rest = c.removePrefix(type.wire).trim()
                var transition = ""
                val withIdx = Regex("""\s+with\s+(.+)$""").find(rest)
                if (withIdx != null) {
                    transition = withIdx.groupValues[1].trim()
                    rest = rest.substring(0, withIdx.range.first).trim()
                }
                var at = ""; var layer = ""
                val tokens = rest.split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
                val imageTokens = mutableListOf<String>()
                var i = 0
                while (i < tokens.size) {
                    when (tokens[i]) {
                        "at" -> { at = tokens.getOrNull(i + 1) ?: ""; i += 2 }
                        "onlayer" -> { layer = tokens.getOrNull(i + 1) ?: ""; i += 2 }
                        "behind", "zorder", "as" -> i += 2 // 导出器不支持，丢弃并警告
                        else -> { imageTokens += tokens[i]; i++ }
                    }
                }
                if (tokens.any { it in setOf("behind", "zorder", "as") }) {
                    state.warnings += "${state.currentFile}: 图片语句子句导出时不还原：$c"
                }
                // at ve_pos_* 还原舞台自定义位置到 extra
                val stage = state.stageTransforms[at]
                val extra = if (stage != null) mapOf<String, Any?>(
                    StagePlacement.KEY_X to stage.first,
                    StagePlacement.KEY_Y to stage.second,
                    StagePlacement.KEY_ZOOM to stage.third,
                ) else emptyMap()
                if (stage == null && StagePlacement.isStageTransform(at)) {
                    state.warnings += "${state.currentFile}: 舞台 transform 未找到定义：$at"
                }
                return Item(layout(
                    VisualNode(nextNodeId(veId), type, imageName = imageTokens.joinToString(" "),
                        atPosition = if (stage != null) "" else at,
                        layer = layer, transition = transition, extra = extra), depth,
                ))
            }
        }
    }

    /** 扫描 `transform ve_pos_*:` 块，提取 xalign/yalign/zoom。 */
    private fun scanStageTransforms(
        text: String,
        out: MutableMap<String, Triple<Double, Double, Double>>,
    ) {
        var current: String? = null
        var x = 0.5; var y = 1.0; var zoom = 1.0
        fun flush() {
            current?.let { out[it] = Triple(x, y, zoom) }
            current = null; x = 0.5; y = 1.0; zoom = 1.0
        }
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            val header = Regex("""^transform\s+(ve_pos_[A-Za-z0-9_]+)\s*:$""").matchEntire(line)
            when {
                header != null -> { flush(); current = header.groupValues[1] }
                current != null && line.startsWith("xalign ") ->
                    x = line.removePrefix("xalign ").trim().toDoubleOrNull() ?: x
                current != null && line.startsWith("yalign ") ->
                    y = line.removePrefix("yalign ").trim().toDoubleOrNull() ?: y
                current != null && line.startsWith("zoom ") ->
                    zoom = line.removePrefix("zoom ").trim().toDoubleOrNull() ?: zoom
                current != null && raw.isNotBlank() && !raw.startsWith(" ") && !raw.startsWith("\t") ->
                    flush()
            }
        }
        flush()
    }

    private val RENPY_STATEMENT_KEYWORDS = setOf(
        "screen", "label", "menu", "jump", "call", "return", "scene", "show", "hide",
        "play", "stop", "queue", "pause", "with", "if", "elif", "else", "while", "for", "pass",
    )

    // ---------- 字符串工具 ----------

    /** 解析 say 语句：返回 (说话人, 文本, 属性)；旁白说话人为空；非 say 返回 null。 */
    private fun parseSay(c: String): Triple<String, String, String>? {
        val m = Regex("""^(?:([A-Za-z_][A-Za-z0-9_]*)((?:\s+[A-Za-z_][A-Za-z0-9_]*)*)\s+)?("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*')\s*$""")
            .matchEntire(c) ?: return null
        val speaker = m.groupValues[1]
        val attrs = m.groupValues[2].trim()
        val text = unquote(m.groupValues[3]) ?: return null
        // 形如 `menu:` 的关键字不会匹配；单个标识符+字符串且标识符是语句关键字时拒绝
        if (speaker in setOf("jump", "call", "scene", "show", "hide", "play", "queue", "stop", "voice")) return null
        return Triple(speaker, text, attrs)
    }

    /**
     * 去引号并还原 Python 字符串层反斜杠转义；非字符串字面量返回 null。
     * `[[`/`{{`/`%%` 属于 Ren'Py 文本层转义，保持原文不动，与 [RpyExporter.quote] 严格互逆。
     */
    fun unquote(s: String): String? {
        val t = s.trim()
        if (t.length < 2 || (t.first() != '"' && t.first() != '\'') || t.last() != t.first()) return null
        val body = t.substring(1, t.length - 1)
        val sb = StringBuilder()
        var i = 0
        while (i < body.length) {
            val ch = body[i]
            if (ch == '\\' && i + 1 < body.length) {
                when (body[i + 1]) {
                    'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                    '\\' -> sb.append('\\'); '"' -> sb.append('"'); '\'' -> sb.append('\'')
                    else -> { sb.append('\\'); sb.append(body[i + 1]) }
                }
                i += 2
            } else {
                sb.append(ch); i++
            }
        }
        return sb.toString()
    }

    /** 按顶层逗号拆参数（忽略括号/引号内逗号）。 */
    private fun splitArgs(s: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0; var quote: Char? = null; var start = 0
        for (i in s.indices) {
            val ch = s[i]
            if (quote != null) {
                if (ch == quote && s.getOrNull(i - 1) != '\\') quote = null
            } else when (ch) {
                '"', '\'' -> quote = ch
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) { out += s.substring(start, i); start = i + 1 }
            }
        }
        out += s.substring(start)
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }
}
