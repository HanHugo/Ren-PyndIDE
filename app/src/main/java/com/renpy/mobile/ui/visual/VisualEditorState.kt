package com.renpy.mobile.ui.visual

import com.renpy.mobile.core.extension.ExtLinter
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import com.renpy.mobile.core.visual.GraphAutoLayout
import com.renpy.mobile.core.visual.RpyExporter
import com.renpy.mobile.core.visual.RpyImporter
import com.renpy.mobile.core.visual.VisualCodec
import com.renpy.mobile.core.visual.VisualEdge
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualIssue
import com.renpy.mobile.core.visual.VisualMenuChoice
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.core.visual.VisualStorage
import com.renpy.mobile.core.visual.VisualProject
import com.renpy.mobile.core.visual.VisualValidator
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 可视化编辑器状态层：StateFlow 独立持有 [VisualProject] + 选中/脏标记/撤销栈。
 * 落盘走 [ProjectFileStore] 原子保存；首次保存时把被接管的原始 `.rpy` 移到
 * `visual_editor/imported_backup/`（`game/` 之外，Ren'Py 不加载），避免与导出 label 重复定义。
 */
class VisualEditorState(initial: VisualProject) {

    data class UiState(
        val project: VisualProject,
        val activeGraphId: String,
        val selectedNodeId: String? = null,
        val dirty: Boolean = false,
        val importWarnings: List<String> = emptyList(),
        val knownScreens: Set<String>? = null,
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
    ) {
        val activeGraph: VisualGraph?
            get() = project.graphs.firstOrNull { it.id == activeGraphId }
                ?: project.graphs.firstOrNull()
        val selectedNode: VisualNode?
            get() = activeGraph?.nodes?.firstOrNull { it.id == selectedNodeId }
        val issues: List<VisualIssue> get() = VisualValidator.validate(project, knownScreens = knownScreens)
    }

    private val _state = MutableStateFlow(
        UiState(
            project = initial,
            activeGraphId = initial.activeGraphId.ifEmpty { initial.graphs.firstOrNull()?.id ?: "" },
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<VisualProject>()
    private val redoStack = ArrayDeque<VisualProject>()
    private var idSeq = 0

    /** 由界面层按工程真实图片资源填充，避免默认生成工程里不存在的 bg room / eileen。 */
    var defaultSceneImage: String = ""
    var defaultScreenName: String = "main_menu"

    fun setKnownScreens(names: Set<String>) {
        _state.update { it.copy(knownScreens = names) }
    }
    var defaultShowImage: String = ""
    var defaultTargetLabel: String = "start"

    /** 本次会话从 game/ 导入、待首次保存成功后移出 game/ 的原脚本路径（相对 game/）。 */
    private val pendingImportedSources = mutableSetOf<String>()

    // ── 载入 ──────────────────────────────────────────────────────────────

    fun load(project: VisualProject, warnings: List<String> = emptyList()) {
        undoStack.clear(); redoStack.clear()
        pendingImportedSources.clear()
        pendingImportedSources += sourceListOf(project)
        _state.value = UiState(
            project = project,
            activeGraphId = project.activeGraphId.ifEmpty { project.graphs.firstOrNull()?.id ?: "" },
            importWarnings = warnings,
        )
    }

    fun selectGraph(graphId: String) {
        _state.update { it.copy(activeGraphId = graphId, selectedNodeId = null) }
    }

    fun selectNode(nodeId: String?) {
        _state.update { it.copy(selectedNodeId = nodeId) }
    }

    // ── 撤销 ──────────────────────────────────────────────────────────────

    fun pushUndo() {
        undoStack.addLast(_state.value.project)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        syncUndoFlags()
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_state.value.project)
        _state.update {
            it.copy(
                project = prev, dirty = true,
                activeGraphId = keepGraphId(prev, it.activeGraphId),
                selectedNodeId = it.selectedNodeId?.takeIf { id ->
                    prev.graphs.any { g -> g.nodes.any { n -> n.id == id } }
                },
            )
        }
        syncUndoFlags()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_state.value.project)
        _state.update {
            it.copy(
                project = next, dirty = true,
                activeGraphId = keepGraphId(next, it.activeGraphId),
                selectedNodeId = it.selectedNodeId?.takeIf { id ->
                    next.graphs.any { g -> g.nodes.any { n -> n.id == id } }
                },
            )
        }
        syncUndoFlags()
    }

    private fun keepGraphId(project: VisualProject, wanted: String): String =
        if (project.graphs.any { it.id == wanted }) wanted
        else project.graphs.firstOrNull()?.id ?: ""

    private fun syncUndoFlags() {
        _state.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    // ── 图操作 ────────────────────────────────────────────────────────────

    fun addGraph(label: String): String {
        pushUndo()
        val graphId = uniqueId("graph")
        val start = VisualNode(id = uniqueId("start"), type = VisualNodeType.START, x = 0.0, y = 0.0)
        val graph = VisualGraph(id = graphId, label = label, nodes = listOf(start))
        _state.update {
            it.copy(
                project = it.project.copy(graphs = it.project.graphs + graph),
                activeGraphId = graphId, selectedNodeId = start.id, dirty = true,
            )
        }
        return graphId
    }

    /** 登记从相册导入的图片（写入 project.images，导出显式 image 定义供 Ren'Py 与舞台识别）。 */
    fun registerImportedImage(imageName: String, relativeGamePath: String) {
        pushUndo()
        _state.update { s ->
            val imgs = s.project.images
            val next = if (imgs.any { it.name == imageName }) {
                imgs.map { if (it.name == imageName) it.copy(path = relativeGamePath) else it }
            } else {
                imgs + com.renpy.mobile.core.visual.VisualImageDef(
                    id = uniqueId("img"), name = imageName, path = relativeGamePath,
                )
            }
            s.copy(project = s.project.copy(images = next), dirty = true)
        }
    }

    fun renameGraphLabel(graphId: String, label: String) {
        pushUndo()
        mutateGraph(graphId) { it.copy(label = label) }
    }

    fun deleteGraph(graphId: String) {
        if (_state.value.project.graphs.size <= 1) return
        pushUndo()
        _state.update { s ->
            val graphs = s.project.graphs.filterNot { it.id == graphId }
            s.copy(
                project = s.project.copy(graphs = graphs),
                activeGraphId = keepGraphId(s.project.copy(graphs = graphs), s.activeGraphId),
                selectedNodeId = null, dirty = true,
            )
        }
    }

    // ── 简单模式高层操作（面向不写代码的用户） ─────────────────────────────

    fun displayNameOf(graph: VisualGraph): String =
        (graph.extra["displayName"] as? String)?.takeIf { it.isNotBlank() } ?: graph.label

    /** 新建简单模式剧情段落：英文 label 自动生成合法值，中文显示名单独存放，改名永不破坏跳转。 */
    fun addGraphWithDisplayName(displayName: String): String {
        pushUndo()
        val usedLabels = _state.value.project.graphs.map { it.label }.toSet()
        var label = if ("start" !in usedLabels) "start" else {
            var i = 1
            while ("chapter$i" in usedLabels) i++
            "chapter$i"
        }
        val graphId = uniqueId("graph")
        val start = VisualNode(id = uniqueId("start"), type = VisualNodeType.START, x = 0.0, y = 0.0)
        val end = VisualNode(id = uniqueId("end"), type = VisualNodeType.RETURN, x = 0.0, y = 180.0)
        val extra = if (displayName.isBlank()) emptyMap() else mapOf("displayName" to displayName.trim())
        val graph = VisualGraph(
            id = graphId, label = label, nodes = listOf(start, end),
            edges = listOf(VisualEdge(id = uniqueId("edge"), fromNodeId = start.id, toNodeId = end.id)),
            extra = extra,
        )
        _state.update {
            it.copy(
                project = it.project.copy(graphs = it.project.graphs + graph, activeGraphId = graphId),
                activeGraphId = graphId, selectedNodeId = null, dirty = true,
            )
        }
        return graphId
    }

    /** 修改剧情段落的显示名（不改动 label 标识符，已有跳转不会失效）。 */
    fun renameGraphDisplayName(graphId: String, displayName: String) {
        pushUndo()
        mutateGraph(graphId) { g ->
            val ex = g.extra.toMutableMap()
            if (displayName.isBlank()) ex.remove("displayName") else ex["displayName"] = displayName.trim()
            g.copy(extra = ex)
        }
    }

    /** 为不会写 define 的新手创建角色，自动分配合法且不冲突的变量名，返回角色 id。 */
    fun addCharacterForSimple(displayName: String): String {
        val clean = displayName.trim().ifEmpty { "新角色" }
        val varName = nextCharacterVarName()
        val ch = com.renpy.mobile.core.visual.VisualCharacter(
            id = uniqueId("char"), varName = varName, name = clean, color = "#6750A4",
        )
        pushUndo()
        _state.update { s ->
            s.copy(project = s.project.copy(characters = s.project.characters + ch), dirty = true)
        }
        return ch.id
    }

    private fun nextCharacterVarName(): String {
        val used = _state.value.project.characters.map { it.varName }.toSet()
        val letters = ('a'..'z').map { it.toString() }
        for (c in letters) if (c !in used) return c
        var i = 1
        while ("char$i" in used) i++
        return "char$i"
    }

    /** 主链上除 START / 末尾 RETURN 外的步骤（遇到 JUMP 或环结束）。 */
    fun simpleSteps(graph: VisualGraph): List<VisualNode> {
        val result = mutableListOf<VisualNode>()
        val seen = mutableSetOf<String>()
        var cur = graph.startNode()?.let { graph.outgoing(it.id, VisualEdge.PORT_NEXT)?.toNodeId }
        while (cur != null && cur !in seen) {
            seen += cur
            val node = graph.nodeById(cur) ?: break
            if (node.type == VisualNodeType.RETURN) break
            if (node.type != VisualNodeType.START) result += node
            if (node.type == VisualNodeType.JUMP) break
            cur = graph.outgoing(node.id, VisualEdge.PORT_NEXT)?.toNodeId
        }
        return result
    }

    /** 主链尾部 RETURN（沿 next 找遇到的第一个 RETURN，遇到 JUMP 则没有主链 RETURN）。 */
    private fun mainChainReturnId(graph: VisualGraph): String? {
        val seen = mutableSetOf<String>()
        var cur = graph.startNode()?.let { graph.outgoing(it.id, VisualEdge.PORT_NEXT)?.toNodeId }
        while (cur != null && cur !in seen) {
            seen += cur
            val n = graph.nodeById(cur) ?: return null
            if (n.type == VisualNodeType.RETURN) return n.id
            if (n.type == VisualNodeType.JUMP) return null
            cur = graph.outgoing(n.id, VisualEdge.PORT_NEXT)?.toNodeId
        }
        return null
    }

    /**
     * 用给定的主链顺序重建 `next` 边（选项分支等非 next 边一律保留），
     * 保证删除/插入/移动中间任意一步后前后自动接上、末尾接回 RETURN。
     */
    private fun rebuildMainChain(graph: VisualGraph, orderedIds: List<VisualNode>): VisualGraph {
        val startId = graph.startNode()?.id
        val returnId = mainChainReturnId(graph)
            ?: graph.nodes.firstOrNull { it.type == VisualNodeType.RETURN }?.id
        val mainIds = buildSet {
            if (startId != null) add(startId)
            if (returnId != null) add(returnId)
            orderedIds.forEach { add(it.id) }
        }
        val kept = graph.edges.filterNot { it.port == VisualEdge.PORT_NEXT && it.fromNodeId in mainIds }
        val newEdges = mutableListOf<VisualEdge>()
        var prevId = startId
        for (node in orderedIds) {
            val from = prevId ?: break
            val fn = graph.nodeById(from)
            if (fn == null || fn.type != VisualNodeType.JUMP && fn.type != VisualNodeType.RETURN) {
                newEdges += VisualEdge(id = uniqueId("edge"), fromNodeId = from, toNodeId = node.id)
            }
            prevId = node.id
        }
        val last = prevId?.let { id -> graph.nodeById(id) }
        if (returnId != null && last != null && last.type != VisualNodeType.JUMP && last.type != VisualNodeType.RETURN && last.id != returnId) {
            newEdges += VisualEdge(id = uniqueId("edge"), fromNodeId = last.id, toNodeId = returnId)
        } else if (last == null && returnId != null && startId != null) {
            newEdges += VisualEdge(id = uniqueId("edge"), fromNodeId = startId, toNodeId = returnId)
        }
        // 只更新坐标与 next 边，绝不增删任何已有节点（分支节点/START/RETURN 全部原样保留）
        val updated = graph.copy(nodes = graph.nodes, edges = kept + newEdges)
        return relaxMainChainPositions(updated)
    }

    /** 主链节点若重叠则往下顺移（不挪动本来间距正常的卡片）。 */
    private fun relaxMainChainPositions(graph: VisualGraph): VisualGraph {
        val order = mutableListOf<VisualNode>()
        val seen = mutableSetOf<String>()
        var cur = graph.startNode()?.id
        while (cur != null && cur !in seen) {
            seen += cur
            val n = graph.nodeById(cur) ?: break
            order += n
            if (n.type == VisualNodeType.JUMP || n.type == VisualNodeType.RETURN) break
            cur = graph.outgoing(n.id, VisualEdge.PORT_NEXT)?.toNodeId
        }
        if (order.size < 2) return graph
        val newY = mutableMapOf<String, Double>()
        var prevY: Double? = null
        for (n in order) {
            val y = if (prevY == null) n.y else maxOf(n.y, prevY + 150.0)
            newY[n.id] = y
            prevY = y
        }
        return graph.copy(nodes = graph.nodes.map { n -> newY[n.id]?.let { n.copy(y = it) } ?: n })
    }

    /** 简单模式在 [afterNodeId] 之后插入步骤（null 表示插在最开头 START 之后），自动接好前后连线。 */
    fun insertSimpleStep(type: VisualNodeType, afterNodeId: String?): String {
        val graph = _state.value.activeGraph ?: return ""
        pushUndo()
        val steps = simpleSteps(graph)
        val firstJumpIdx = steps.indexOfFirst { it.type == VisualNodeType.JUMP }.let { if (it < 0) steps.size else it }
        val anchorPos = when {
            afterNodeId == null || afterNodeId == graph.startNode()?.id -> -1
            else -> steps.indexOfFirst { it.id == afterNodeId }
        }
        val insertAt = when {
            type == VisualNodeType.JUMP -> firstJumpIdx
            anchorPos < 0 -> 0
            else -> (anchorPos + 1).coerceAtMost(firstJumpIdx)
        }.coerceIn(0, steps.size)
        val anchorNode = if (insertAt == 0) graph.startNode()
            else steps.getOrNull(insertAt - 1) ?: graph.startNode()
        val baseX = anchorNode?.x ?: 0.0
        val baseY = anchorNode?.let { it.y + 160.0 } ?: 0.0
        val node = defaultNode(type, baseX, baseY)
        val friendly = when (type) {
            VisualNodeType.DIALOGUE -> node.copy(
                text = "",
                characterId = _state.value.project.characters.firstOrNull()?.id ?: "",
            )
            VisualNodeType.NARRATION -> node.copy(text = "")
            VisualNodeType.MENU -> node.copy(
                menuPrompt = "", menuChoices = listOf(VisualMenuChoice("选项一"), VisualMenuChoice("选项二")),
            )
            VisualNodeType.JUMP -> node.copy(
                targetLabel = defaultTargetLabel.takeIf { it.isNotBlank() && it != graph.label }
                    ?: _state.value.project.graphs.firstOrNull { it.label != graph.label }?.label
                    ?: graph.label,
            )
            else -> node
        }
        val newChain = steps.take(insertAt) + friendly + steps.drop(insertAt)
        mutateGraph(graph.id) { g -> rebuildMainChain(g.copy(nodes = g.nodes + friendly), newChain) }
        _state.update { it.copy(selectedNodeId = friendly.id) }
        return friendly.id
    }

    /** 上移（direction=-1）或下移（direction=+1）主链步骤，并自动重排连线。 */
    fun moveSimpleStep(nodeId: String, direction: Int) {
        val graph = _state.value.activeGraph ?: return
        val steps = simpleSteps(graph).toMutableList()
        val idx = steps.indexOfFirst { it.id == nodeId }
        val target = idx + direction
        if (idx < 0 || target !in steps.indices) return
        val firstJumpIdx = steps.indexOfFirst { it.type == VisualNodeType.JUMP }.let { if (it < 0) steps.size else it }
        if ((idx < firstJumpIdx) != (target < firstJumpIdx)) return
        // 不在末尾 JUMP 之后交换顺序（保持语义顺序自然）
        val tmp = steps[idx]; steps[idx] = steps[target]; steps[target] = tmp
        pushUndo()
        mutateGraph(graph.id) { g -> rebuildMainChain(g, steps) }
    }

    /** 删除主链步骤并自动把前后接起来；顺带清掉该菜单遗留的孤立选项跳转辅助节点。 */
    fun deleteSimpleStep(nodeId: String) {
        val graph = _state.value.activeGraph ?: return
        val node = graph.nodeById(nodeId) ?: return
        if (node.type == VisualNodeType.START) return
        pushUndo()
        mutateGraph(graph.id) { g ->
            val remaining = simpleSteps(g).filterNot { it.id == nodeId }
            val base = g.copy(
                nodes = g.nodes.filterNot { it.id == nodeId },
                edges = g.edges.filterNot { it.fromNodeId == nodeId || it.toNodeId == nodeId },
            )
            val removed = rebuildMainChain(base, remaining)
            val referencedIds = removed.edges.map { it.toNodeId }.toSet()
            val orphanIds = removed.nodes.filter { n ->
                n.type == VisualNodeType.JUMP && n.extra["simpleMenuTarget"] == true && n.id !in referencedIds
            }.map { it.id }.toSet()
            removed.copy(
                nodes = removed.nodes.filterNot { it.id in orphanIds },
                edges = removed.edges.filterNot { it.fromNodeId in orphanIds || it.toNodeId in orphanIds },
            )
        }
        _state.update { if (it.selectedNodeId == nodeId) it.copy(selectedNodeId = null) else it }
    }

    /** 读取简单模式下菜单第 [choiceIndex] 个选项要跳转到的段落 label（null 表示继续本段后续剧情）。 */
    fun menuChoiceTargetLabel(graph: VisualGraph, menuId: String, choiceIndex: Int): String? {
        val edge = graph.outgoing(menuId, VisualEdge.choicePort(choiceIndex)) ?: return null
        val target = graph.nodeById(edge.toNodeId) ?: return null
        val mergeId = graph.outgoing(menuId, VisualEdge.PORT_NEXT)?.toNodeId
        if (target.type == VisualNodeType.JUMP && target.targetLabel.isNotBlank()) return target.targetLabel
        if (mergeId != null && target.id == mergeId) return null
        return "" // 高级模式自定义分支
    }

    /** 设置菜单第 [choiceIndex] 个选项跳转到的目标段落（[targetLabel] 为 null 表示继续往下走）。 */
    fun setMenuChoiceTarget(menuId: String, choiceIndex: Int, targetLabel: String?) {
        val graph = _state.value.activeGraph ?: return
        val menu = graph.nodeById(menuId) ?: return
        if (menu.type != VisualNodeType.MENU || choiceIndex !in menu.menuChoices.indices) return
        pushUndo()
        mutateGraph(graph.id) { g ->
            val port = VisualEdge.choicePort(choiceIndex)
            val oldEdge = g.outgoing(menuId, port)
            val oldNode = oldEdge?.toNodeId?.let { g.nodeById(it) }
            val mergeId = g.outgoing(menuId, VisualEdge.PORT_NEXT)?.toNodeId
            val baseEdges = g.edges.filterNot { it.fromNodeId == menuId && it.port == port }

            val oldIsSimpleJump = oldNode != null &&
                oldNode.type == VisualNodeType.JUMP && oldNode.extra["simpleMenuTarget"] == true

            if (targetLabel.isNullOrBlank()) {
                val cleanNodes = if (oldIsSimpleJump && oldNode.id != mergeId) {
                    g.nodes.filterNot { it.id == oldNode.id }
                } else g.nodes
                val cleanEdges = if (oldIsSimpleJump && oldNode.id != mergeId) {
                    baseEdges.filterNot { it.toNodeId == oldNode.id || it.fromNodeId == oldNode.id }
                } else baseEdges
                val linkEdge = mergeId?.let {
                    VisualEdge(id = uniqueId("edge"), fromNodeId = menuId, toNodeId = it, port = port)
                }
                g.copy(nodes = cleanNodes, edges = cleanEdges + listOfNotNull(linkEdge))
            } else {
                // 若已指向普通 JUMP 节点则直接复用；否则建简单跳转节点
                if (oldNode != null && oldNode.type == VisualNodeType.JUMP && !oldIsSimpleJump) {
                    val upd = g.nodes.map { if (it.id == oldNode.id) it.copy(targetLabel = targetLabel) else it }
                    g.copy(nodes = upd, edges = baseEdges + oldEdge!!.copy(toNodeId = oldNode.id))
                } else if (oldIsSimpleJump) {
                    val upd = g.nodes.map {
                        if (it.id == oldNode!!.id) it.copy(targetLabel = targetLabel) else it
                    }
                    g.copy(nodes = upd, edges = baseEdges + oldEdge!!.copy(toNodeId = oldNode.id))
                } else {
                    val jumpNode = VisualNode(
                        id = uniqueId("choice"), type = VisualNodeType.JUMP, targetLabel = targetLabel,
                        x = menu.x + 320.0, y = menu.y + choiceIndex * 160.0,
                        extra = mapOf("simpleMenuTarget" to true),
                    )
                    val edge = VisualEdge(id = uniqueId("edge"), fromNodeId = menuId, toNodeId = jumpNode.id, port = port)
                    g.copy(nodes = g.nodes + jumpNode, edges = baseEdges + edge)
                }
            }
        }
    }

    /** 简单模式给菜单加一个选项，默认「继续往下走」（自动连到汇合点）。 */
    fun addSimpleMenuChoice(menuId: String) {
        val graph = _state.value.activeGraph ?: return
        val menu = graph.nodeById(menuId) ?: return
        if (menu.type != VisualNodeType.MENU) return
        pushUndo()
        val newIndex = menu.menuChoices.size
        val mergeId = graph.outgoing(menuId, VisualEdge.PORT_NEXT)?.toNodeId
        mutateGraph(graph.id) { g ->
            g.copy(
                nodes = g.nodes.map { n ->
                    if (n.id == menuId) n.copy(
                        menuChoices = n.menuChoices + VisualMenuChoice("选项${newIndex + 1}"),
                    ) else n
                },
                edges = if (mergeId != null) {
                    g.edges + VisualEdge(
                        id = uniqueId("edge"), fromNodeId = menuId, toNodeId = mergeId,
                        port = VisualEdge.choicePort(newIndex),
                    )
                } else g.edges,
            )
        }
    }

    // ── 节点操作 ──────────────────────────────────────────────────────────

    fun addNode(type: VisualNodeType, worldX: Double, worldY: Double): String {
        val graph = _state.value.activeGraph ?: return ""
        pushUndo()
        val node = defaultNode(type, worldX, worldY)
        val fromId = _state.value.selectedNodeId
        val autoEdge = if (fromId != null && fromId != node.id &&
            graph.outgoing(fromId, VisualEdge.PORT_NEXT) == null &&
            graph.nodeById(fromId)?.type !in setOf(VisualNodeType.JUMP, VisualNodeType.RETURN)
        ) {
            VisualEdge(id = uniqueId("edge"), fromNodeId = fromId, toNodeId = node.id)
        } else null
        mutateGraph(graph.id) { g ->
            g.copy(
                nodes = g.nodes + node,
                edges = if (autoEdge != null) g.edges + autoEdge else g.edges,
            )
        }
        _state.update { it.copy(selectedNodeId = node.id) }
        return node.id
    }

    fun deleteNode(nodeId: String) {
        val graph = _state.value.activeGraph ?: return
        if (graph.nodeById(nodeId)?.type == VisualNodeType.START) return
        pushUndo()
        mutateGraph(graph.id) { g ->
            g.copy(
                nodes = g.nodes.filterNot { it.id == nodeId },
                edges = g.edges.filterNot { it.fromNodeId == nodeId || it.toNodeId == nodeId },
            )
        }
        _state.update { if (it.selectedNodeId == nodeId) it.copy(selectedNodeId = null) else it }
    }

    fun moveNode(nodeId: String, worldX: Double, worldY: Double) {
        val graph = _state.value.activeGraph ?: return
        mutateGraph(graph.id, markDirty = true) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == nodeId) it.copy(x = worldX, y = worldY) else it })
        }
    }

    fun updateNode(nodeId: String, transform: (VisualNode) -> VisualNode) {
        val graph = _state.value.activeGraph ?: return
        mutateGraph(graph.id) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == nodeId) transform(it) else it })
        }
    }

    /** 克隆指定节点（START 不可克隆，避免同 label 多个入口）：继承内容字段，不复制连线。 */
    fun cloneNode(nodeId: String): String {
        val graph = _state.value.activeGraph ?: return ""
        val source = graph.nodeById(nodeId) ?: return ""
        if (source.type == VisualNodeType.START) return ""
        pushUndo()
        val (nx, ny) = GraphAutoLayout.clonePosition(graph, source)
        val clone = source.copy(id = uniqueId("node"), x = nx, y = ny)
        mutateGraph(graph.id) { g -> g.copy(nodes = g.nodes + clone) }
        _state.update { it.copy(selectedNodeId = clone.id) }
        return clone.id
    }

    /** 从指定卡片端口拖到空白画布松手：在落点建卡并自动从该端口连线到新卡。 */
    fun addNodeConnectedFrom(
        type: VisualNodeType,
        worldX: Double,
        worldY: Double,
        fromNodeId: String,
        port: String,
    ): String {
        val graph = _state.value.activeGraph ?: return ""
        if (graph.nodeById(fromNodeId) == null) return ""
        pushUndo()
        val node = defaultNode(type, GraphAutoLayout.snap(worldX), GraphAutoLayout.snap(worldY))
        val newEdge = VisualEdge(id = uniqueId("edge"), fromNodeId = fromNodeId, port = port, toNodeId = node.id)
        mutateGraph(graph.id) { g ->
            val replaced = g.edges.filterNot { it.fromNodeId == fromNodeId && it.port == port }
            g.copy(nodes = g.nodes + node, edges = replaced + newEdge)
        }
        _state.update { it.copy(selectedNodeId = node.id) }
        return node.id
    }

    /** 自动分层整理当前图节点位置（压一次撤销快照，可一键撤销）。 */
    fun autoArrangeActiveGraph() {
        val graph = _state.value.activeGraph ?: return
        pushUndo()
        val positions = GraphAutoLayout.layout(graph)
        mutateGraph(graph.id) { g ->
            g.copy(nodes = g.nodes.map { n ->
                positions[n.id]?.let { (x, y) -> n.copy(x = x, y = y) } ?: n
            })
        }
    }

    /** 拖动结束后网格吸附（复用拖动开始时的撤销快照，不额外压撤销）。 */
    fun snapNodeToGrid(nodeId: String, grid: Int = GraphAutoLayout.GRID) {
        val graph = _state.value.activeGraph ?: return
        val node = graph.nodeById(nodeId) ?: return
        val sx = GraphAutoLayout.snap(node.x, grid)
        val sy = GraphAutoLayout.snap(node.y, grid)
        if (sx == node.x && sy == node.y) return
        mutateGraph(graph.id, markDirty = true) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == nodeId) it.copy(x = sx, y = sy) else it })
        }
    }

    /**
     * 删除 menu 的第 [choiceIndex] 个选项，并同步修正 `choice:N` 出边：
     * 删掉被删选项对应的连线（分支目标节点保留），后面选项的端口号前移 1。
     */
    fun removeMenuChoice(nodeId: String, choiceIndex: Int) {
        val graph = _state.value.activeGraph ?: return
        val node = graph.nodeById(nodeId) ?: return
        if (node.type != VisualNodeType.MENU || choiceIndex !in node.menuChoices.indices) return
        pushUndo()
        val removedPort = VisualEdge.choicePort(choiceIndex)
        val keptEdges = graph.edges.filterNot {
            it.fromNodeId == nodeId && it.port == removedPort
        }.map { e ->
            if (e.fromNodeId == nodeId && e.port.startsWith("choice:")) {
                val idx = e.port.removePrefix("choice:").toIntOrNull()
                if (idx != null && idx > choiceIndex) e.copy(port = VisualEdge.choicePort(idx - 1)) else e
            } else e
        }
        mutateGraph(graph.id) { g ->
            val updatedNodes = g.nodes.map { n ->
                if (n.id == nodeId) {
                    n.copy(menuChoices = n.menuChoices.filterIndexed { i, _ -> i != choiceIndex })
                } else n
            }
            val referenced = keptEdges.map { it.toNodeId }.toSet()
            val orphans = updatedNodes.filter { n ->
                n.type == VisualNodeType.JUMP && n.extra["simpleMenuTarget"] == true && n.id !in referenced
            }.map { it.id }.toSet()
            g.copy(
                nodes = updatedNodes.filterNot { it.id in orphans },
                edges = keptEdges.filterNot { it.fromNodeId in orphans || it.toNodeId in orphans },
            )
        }
    }

    // ── 连线操作 ──────────────────────────────────────────────────────────

    fun connect(fromNodeId: String, port: String, toNodeId: String): Boolean {
        val graph = _state.value.activeGraph ?: return false
        if (fromNodeId == toNodeId) return false
        val to = graph.nodeById(toNodeId) ?: return false
        if (to.type == VisualNodeType.START) return false
        if (graph.nodeById(fromNodeId) == null) return false
        pushUndo()
        mutateGraph(graph.id) { g ->
            g.copy(
                edges = g.edges.filterNot { it.fromNodeId == fromNodeId && it.port == port } +
                    VisualEdge(id = uniqueId("edge"), fromNodeId = fromNodeId, toNodeId = toNodeId, port = port),
            )
        }
        return true
    }

    fun disconnect(edgeId: String) {
        val graph = _state.value.activeGraph ?: return
        pushUndo()
        mutateGraph(graph.id) { g -> g.copy(edges = g.edges.filterNot { it.id == edgeId }) }
    }

    fun disconnectPort(fromNodeId: String, port: String) {
        val graph = _state.value.activeGraph ?: return
        val edge = graph.outgoing(fromNodeId, port) ?: return
        disconnect(edge.id)
    }

    // ── 落盘 ──────────────────────────────────────────────────────────────

    /**
     * 保存顺序：
     * 1. 原子写隐藏存档 `.renpyndide/visual-editor/project.json`（失败或冲突即返回，不动其它文件）；
     * 2. 校验（含与 `game/` 下未接管脚本 label 冲突检查），失败只留草稿 JSON，dirty 保持 true；
     * 3. 写回 `game/` 下的导出脚本：接管的原剧情脚本原地写回其原路径，未接管文件永不改动，绝不把原脚本移出 game/；
     * 4. 清理不再生成的旧 `10_ve_story_*.rpy`（仅删带生成器标记的文件）；
     * 5. 覆盖原脚本前先把首次纯净原稿备份到隐藏目录 original_backup/（不动原文件位置），
     *    全部成功后才清 dirty 并更新 project.json。
     */
    fun saveAndExport(projectRoot: File): SaveResult {
        val store = ProjectFileStore(projectRoot)
        runCatching { VisualStorage.recoverMovedScripts(projectRoot) }
        val baseProject = _state.value.project.copy(
            activeGraphId = _state.value.activeGraphId,
            extra = _state.value.project.extra - KEY_IMPORTED_SOURCES,
        )
        val storyTargets = baseProject.graphs.map { RpyExporter.storyTargetRelativePath(it) }.toSet()

        fun fail(message: String, savedJson: Boolean) = SaveResult(false, listOf(message), savedJson = savedJson)

        fun writeJson(proj: VisualProject): WriteOutcome {
            val jsonFile = store.fileOf(VisualStorage.PROJECT_JSON)
            jsonFile.parentFile?.mkdirs()
            return store.writeUtf8(jsonFile, VisualCodec.encode(proj))
        }

        when (val outcome = writeJson(baseProject)) {
            is WriteOutcome.Written -> Unit
            is WriteOutcome.Conflict -> return fail("project.json 已被外部修改，保存冲突", savedJson = false)
            is WriteOutcome.Rejected -> return fail("保存被拒绝：${outcome.reason}", savedJson = false)
        }

        val externalLabels = collectExternalLabels(projectRoot, storyTargets)
        val validatorErrors = VisualValidator.validate(baseProject, externalLabels)
            .filter { it.severity == "error" }
        if (validatorErrors.isNotEmpty()) {
            _state.update { it.copy(project = baseProject) }
            return SaveResult(false, validatorErrors.map { it.message }, savedJson = true)
        }

        val exported = try {
            RpyExporter.export(baseProject, externalLabels)
        } catch (e: IllegalArgumentException) {
            _state.update { it.copy(project = baseProject) }
            return SaveResult(false, listOf(e.message ?: "导出失败"), savedJson = true)
        }

        // 原地写回前先备份纯净原稿到隐藏目录（已存在的首次原稿备份不覆盖），备份失败则不改动任何脚本
        var backedUpCount = 0
        for (rel in exported.keys.sorted()) {
            if (rel.startsWith("ve_generated/")) continue
            val orig = store.fileOf("game/$rel")
            if (!orig.isFile) continue
            val origText = runCatching { orig.readText(Charsets.UTF_8) }.getOrDefault("")
            if (origText.contains(RpyExporter.GENERATOR_MARK)) continue
            val bak = File(projectRoot, "${VisualStorage.ORIGINAL_BACKUP_DIR}/$rel")
            try {
                if (!bak.isFile) {
                    bak.parentFile?.mkdirs()
                    orig.copyTo(bak, overwrite = false)
                    if (!bak.isFile || bak.length() != orig.length()) {
                        throw java.io.IOException("原稿备份校验失败：$rel")
                    }
                    backedUpCount++
                }
            } catch (e: Exception) {
                _state.update { it.copy(project = baseProject) }
                return fail("原稿备份失败（未改动 game/ 原文件）：${e.message ?: rel}", savedJson = true)
            }
        }

        for ((relative, content) in exported) {
            val file = store.fileOf("game/$relative")
            file.parentFile?.mkdirs()
            when (val outcome = store.writeUtf8(file, content)) {
                is WriteOutcome.Written -> Unit
                is WriteOutcome.Conflict -> {
                    _state.update { it.copy(project = baseProject) }
                    return fail("$relative 已被外部修改，导出冲突", savedJson = true)
                }
                is WriteOutcome.Rejected -> {
                    _state.update { it.copy(project = baseProject) }
                    return fail("导出被拒绝：${outcome.reason}", savedJson = true)
                }
            }
        }

        // 清理不再生成的旧剧情导出文件（只删带生成器标记的）
        val generatedDir = File(projectRoot, "game/ve_generated")
        generatedDir.listFiles()?.forEach { f ->
            val rel = "ve_generated/${f.name}"
            if (f.isFile && f.name.startsWith("10_ve_story_") && f.name.endsWith(".rpy") &&
                rel !in exported && f.readText(Charsets.UTF_8).contains(RpyExporter.GENERATOR_MARK)
            ) {
                runCatching { f.delete() }
            }
        }

        pendingImportedSources.clear()
        val cleanExtra = baseProject.extra.toMutableMap().apply { remove(KEY_IMPORTED_SOURCES) }
        val finalProject = baseProject.copy(extra = cleanExtra)
        writeJson(finalProject)
        _state.update { it.copy(project = finalProject, dirty = false) }
        return SaveResult(
            true, emptyList(), savedJson = true,
            exportedFiles = exported.keys.toList(), backedUpCount = backedUpCount,
        )
    }

    data class SaveResult(
        val success: Boolean,
        val errors: List<String>,
        val savedJson: Boolean = false,
        val exportedFiles: List<String> = emptyList(),
        val backedUpCount: Int = 0,
    )

    /** 收集 `game/` 下不由本次导出原地覆盖、也不在本次待移出清单里的外部脚本 label。 */
    private fun collectExternalLabels(
        projectRoot: File,
        storyTargets: Set<String> = emptySet(),
    ): Map<String, String> {
        val gameDir = File(projectRoot, "game")
        if (!gameDir.isDirectory) return emptyMap()
        val result = LinkedHashMap<String, String>()
        val files = gameDir.walkTopDown().filter { f ->
            f.isFile && f.extension.equals("rpy", ignoreCase = true) &&
                !f.path.replace('\\', '/').contains("/ve_generated/")
        }.sortedBy { it.path }.toList()
        for (f in files) {
            val relToGame = f.relativeTo(gameDir).path.replace('\\', '/')
            if (relToGame in pendingImportedSources || relToGame in storyTargets || relToGame.startsWith("ve_generated/")) continue
            val rel = "game/$relToGame"
            val text = runCatching { ProjectFileStore.decode(f.readBytes()).text }.getOrDefault("")
            for (sym in ExtLinter.extractSymbols(text, rel)) {
                if (sym.kind == "label" && !sym.name.startsWith('.')) {
                    result.putIfAbsent(sym.name, "$rel:${sym.line}")
                }
            }
        }
        return result
    }

    // ── 内部 ──────────────────────────────────────────────────────────────

    private fun mutateGraph(graphId: String, markDirty: Boolean = true, transform: (VisualGraph) -> VisualGraph) {
        _state.update { s ->
            s.copy(
                project = s.project.copy(
                    graphs = s.project.graphs.map { if (it.id == graphId) transform(it) else it },
                ),
                dirty = s.dirty || markDirty,
            )
        }
    }

    private fun uniqueId(prefix: String): String {
        val existing = buildSet {
            _state.value.project.graphs.forEach { g ->
                add(g.id); g.nodes.forEach { add(it.id) }; g.edges.forEach { add(it.id) }
            }
        }
        var candidate: String
        do {
            candidate = "${prefix}_${++idSeq}_${System.nanoTime().toString(36).takeLast(4)}"
        } while (candidate in existing)
        return candidate
    }

    private fun defaultNode(type: VisualNodeType, x: Double, y: Double): VisualNode {
        val base = VisualNode(id = uniqueId(type.wire), type = type, x = x, y = y)
        return when (type) {
            VisualNodeType.DIALOGUE -> base.copy(text = "对话文本")
            VisualNodeType.NARRATION -> base.copy(text = "旁白文本")
            VisualNodeType.MENU -> base.copy(
                menuPrompt = "选择：",
                menuChoices = listOf(VisualMenuChoice("选项一"), VisualMenuChoice("选项二")),
            )
            VisualNodeType.CONDITION -> base.copy(expression = "True")
            VisualNodeType.ASSIGN -> base.copy(expression = "variable", valueExpression = "0")
            VisualNodeType.SCENE -> base.copy(imageName = defaultSceneImage, transition = "dissolve")
            VisualNodeType.SHOW -> base.copy(imageName = defaultShowImage, atPosition = "center")
            VisualNodeType.HIDE -> base.copy(imageName = defaultShowImage.substringBefore(" ").ifEmpty { defaultSceneImage.substringBefore(" ") })
            VisualNodeType.JUMP, VisualNodeType.CALL -> base.copy(
                targetLabel = defaultTargetLabel.ifEmpty { "start" },
            )
            VisualNodeType.PAUSE -> base.copy(expression = "1.0")
            VisualNodeType.COMMENT -> base.copy(text = "注释")
            VisualNodeType.PYTHON -> base.copy(text = "\$ pass")
            VisualNodeType.SCREEN -> base.copy(screenName = defaultScreenName, screenMode = "call")
            else -> base
        }
    }

    companion object {
        private const val MAX_UNDO = 50
        const val KEY_IMPORTED_SOURCES = "importedSources"
        const val BACKUP_DIR = ".renpyndide/visual-editor/imported_backup/game"

        private fun sourceListOf(project: VisualProject): List<String> =
            (project.extra[KEY_IMPORTED_SOURCES] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()

        /** 新建空图时选一个不与现有脚本冲突的 label 名（start 已被占用则用 ve_main 等）。 */
        fun defaultNewLabel(existing: Set<String>): String {
            if ("start" !in existing) return "start"
            var i = 1
            while ("ve_label$i" in existing) i++
            return "ve_label$i"
        }

        /**
         * 打开项目：先把旧版 visual_editor/ 目录迁入隐藏 `.renpyndide/visual-editor/`，再读权威状态；
         * 不存在则导入 `game/ 下 .rpy`（排除 ve_generated 导出产物，按 UTF-8/UTF-16/GB18030 解码），
         * 原文件列表记入 project.extra[KEY_IMPORTED_SOURCES] 供首次保存时备份移出（打开本身不改磁盘）。
         */
        fun openProject(projectRoot: File, projectName: String): Pair<VisualProject, List<String>> {
            runCatching { VisualStorage.migrateLegacyStorage(projectRoot) }
            // 自愈：把旧版移出 game/ 的原脚本搬回 game/ 原位，并清掉旧存档里的 importedSources
            runCatching { VisualStorage.recoverMovedScripts(projectRoot) }
            val jsonFile = File(projectRoot, VisualStorage.PROJECT_JSON)
            if (jsonFile.isFile) {
                runCatching { VisualCodec.decode(jsonFile.readText(Charsets.UTF_8)) }
                    .getOrNull()
                    ?.takeIf { it.graphs.isNotEmpty() }
                    ?.let { saved ->
                        val cleaned = saved.copy(extra = saved.extra - KEY_IMPORTED_SOURCES)
                        val gDir = File(projectRoot, "game")
                        val labelToFiles = HashMap<String, MutableList<String>>()
                        if (gDir.isDirectory) {
                            gDir.walkTopDown()
                                .filter { f -> f.isFile && f.name.endsWith(".rpy", ignoreCase = true) }
                                .sortedBy { it.path }
                                .forEach { f ->
                                    val rel = f.relativeTo(gDir).path.replace('\\', '/')
                                    if (rel.startsWith("ve_generated/")) return@forEach
                                    val txt = runCatching { ProjectFileStore.decode(f.readBytes()).text }.getOrDefault("")
                                    for (m in Regex("(?m)^label\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*:").findAll(txt)) {
                                        labelToFiles.getOrPut(m.groupValues[1]) { mutableListOf() }.add(rel)
                                    }
                                }
                        }
                        val patched = cleaned.graphs.map { g ->
                            val existing = (g.extra["sourceFile"] as? String).orEmpty()
                            if (existing.isNotBlank() && File(gDir, existing).isFile) {
                                g
                            } else {
                                val matches = labelToFiles[g.label].orEmpty().distinct()
                                if (matches.size == 1) g.copy(extra = g.extra + ("sourceFile" to matches.first())) else g
                            }
                        }
                        return cleaned.copy(graphs = patched) to emptyList()
                    }
            }
            val gameDir = File(projectRoot, "game")
            val scripts = if (gameDir.isDirectory) {
                gameDir.walkTopDown()
                    .filter { it.isFile && it.extension.equals("rpy", ignoreCase = true) }
                    .filterNot { it.path.replace('\\', '/').contains("/ve_generated/") }
                    .filterNot { it.path.replace('\\', '/').contains("/cache/") }
                    .sortedBy { it.path }
                    .associate { f ->
                        val rel = f.relativeTo(gameDir).path.replace('\\', '/')
                        rel to ProjectFileStore.decode(f.readBytes()).text
                    }
            } else emptyMap()
            // 只接管含剧情 label 的脚本；options.rpy / gui.rpy / screens.rpy 等无 label 脚本原封不动留在 game/
            val storyScripts = scripts.filterValues { VisualStorage.hasStoryLabel(it) }
            if (storyScripts.isNotEmpty()) {
                val result = RpyImporter.importFiles(storyScripts, projectName, trackSourceFile = true)
                if (result.project.graphs.isNotEmpty() || result.project.extra.isNotEmpty()) {
                    val p = result.project.copy(extra = result.project.extra - KEY_IMPORTED_SOURCES)
                    return p to result.warnings
                }
            }
            val existingLabels = ExtLinter.scanProjectSymbols(projectRoot)
                .filter { it.kind == "label" }.map { it.name }.toSet()
            val label = defaultNewLabel(existingLabels)
            val start = VisualNode(id = "start_1", type = VisualNodeType.START, x = 0.0, y = 0.0)
            val graph = VisualGraph(id = "graph_$label", label = label, nodes = listOf(start))
            return VisualProject(
                name = projectName,
                graphs = listOf(graph),
                activeGraphId = graph.id,
            ) to emptyList()
        }

        /**
         * 一键还原备份：把 `visual_editor/imported_backup/game/` 里的原脚本移回 `game/`。
         * 为避免还原后与新导出脚本重复，还原前把 `game/ve_generated` 和画布存档
         * 一并挪到隐藏目录 `restore_backup_<时间戳>/` 下（保留不删）。若目标位置已存在同名文件则拒绝覆盖。
         */
        fun restoreImportedBackup(projectRoot: File): Pair<Boolean, String> {
            runCatching { VisualStorage.migrateLegacyStorage(projectRoot) }
            val candidates = LinkedHashMap<String, File>()
            val origBak = File(projectRoot, VisualStorage.ORIGINAL_BACKUP_DIR)
            if (origBak.isDirectory) {
                origBak.walkTopDown().filter { it.isFile && it.name.endsWith(".rpy", ignoreCase = true) }
                    .sortedBy { it.path }.forEach { f ->
                        candidates[f.relativeTo(origBak).path.replace('\\', '/')] = f
                    }
            }
            val legacyBak = File(projectRoot, BACKUP_DIR)
            if (legacyBak.isDirectory) {
                legacyBak.walkTopDown().filter { it.isFile && it.name.endsWith(".rpy", ignoreCase = true) }
                    .sortedBy { it.path }.forEach { f ->
                        val rel = f.relativeTo(legacyBak).path.replace('\\', '/')
                        if (rel !in candidates) candidates[rel] = f
                    }
            }
            if (candidates.isEmpty()) return false to "没有可还原的可视化备份"

            val stamp = System.currentTimeMillis()
            val stashRoot = File(projectRoot, "${VisualStorage.STORAGE_DIR}/restore_backup_$stamp").apply { mkdirs() }
            var restored = 0
            for ((rel, bakFile) in candidates) {
                val target = File(projectRoot, "game/$rel")
                try {
                    target.parentFile?.mkdirs()
                    if (target.isFile) {
                        // 还原前把当前可视化版本留底到隐藏目录，不丢任何版本
                        val keep = File(stashRoot, "replaced/$rel")
                        keep.parentFile?.mkdirs()
                        target.copyTo(keep, overwrite = true)
                    }
                    val tmp = File(target.parentFile, target.name + ".restore_tmp")
                    bakFile.copyTo(tmp, overwrite = true)
                    if (tmp.length() != bakFile.length()) {
                        tmp.delete()
                        return false to "还原校验失败：game/$rel"
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        bakFile.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    if (target.isFile && target.length() == bakFile.length()) {
                        bakFile.delete()
                        restored++
                    }
                } catch (e: Exception) {
                    return false to "还原中断（已恢复 $restored 个）：${e.message ?: rel}"
                }
            }

            // 清掉游戏编译路径下的可视化旧导出和旧画布存档，避免与还原后的原脚本冲突（全部移入隐藏留底目录）
            val veGen = File(projectRoot, "game/ve_generated")
            if (veGen.exists()) veGen.renameTo(File(stashRoot, "ve_generated"))
            val jsonFile = File(projectRoot, VisualStorage.PROJECT_JSON)
            if (jsonFile.isFile) jsonFile.renameTo(File(stashRoot, "project.json"))

            return true to "已把 $restored 个原始脚本还原回 game/（还原前的可视化版本已备份保留在隐藏目录）"
        }
    }
}
