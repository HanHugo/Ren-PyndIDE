package com.renpy.mobile.ui.visual

import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import com.renpy.mobile.core.visual.RpyExporter
import com.renpy.mobile.core.visual.RpyImporter
import com.renpy.mobile.core.visual.VisualCodec
import com.renpy.mobile.core.visual.VisualEdge
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualIssue
import com.renpy.mobile.core.visual.VisualMenuChoice
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.core.visual.VisualProject
import com.renpy.mobile.core.visual.VisualValidator
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 可视化编辑器状态层：StateFlow 独立持有 [VisualProject] + 选中/脏标记/撤销栈，
 * 不散落在 Compose remember 里（报告 §4.2 建议）。本类零 Compose 依赖，
 * 结构操作（增删节点、连线、移动、改字段）都是纯数据变换，可主机单测；
 * 落盘走 [ProjectFileStore] 原子保存。
 *
 * 撤销用 project 快照栈（仿布局助手源码快照）：结构操作与检查器打开时压栈，
 * 拖动节点/逐字输入不压栈，避免栈被高频操作刷爆。
 */
class VisualEditorState(initial: VisualProject) {

    data class UiState(
        val project: VisualProject,
        val activeGraphId: String,
        val selectedNodeId: String? = null,
        val dirty: Boolean = false,
        val importWarnings: List<String> = emptyList(),
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
    ) {
        val activeGraph: VisualGraph?
            get() = project.graphs.firstOrNull { it.id == activeGraphId }
                ?: project.graphs.firstOrNull()
        val selectedNode: VisualNode?
            get() = activeGraph?.nodes?.firstOrNull { it.id == selectedNodeId }
        val issues: List<VisualIssue> get() = VisualValidator.validate(project)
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

    // ── 载入 ──────────────────────────────────────────────────────────────

    fun load(project: VisualProject, warnings: List<String> = emptyList()) {
        undoStack.clear(); redoStack.clear()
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

    /** 压入撤销快照。结构操作内部自动调用；检查器打开时由 UI 调用一次。 */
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

    // ── 节点操作 ──────────────────────────────────────────────────────────

    /**
     * 在世界坐标 ([worldX], [worldY]) 新增节点并选中。
     * 若当前选中节点存在且其 next 端口未连线，自动连到新节点（顺序编剧的常见路径）；
     * menu/condition 的 next 是汇合点，同样适用。
     */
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

    /** 拖动跟手更新坐标：高频操作，不压撤销栈、不触发校验重算之外的副作用。 */
    fun moveNode(nodeId: String, worldX: Double, worldY: Double) {
        val graph = _state.value.activeGraph ?: return
        mutateGraph(graph.id, markDirty = true) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == nodeId) it.copy(x = worldX, y = worldY) else it })
        }
    }

    /** 检查器字段编辑：逐字更新，不压栈（打开检查器时已压过一次）。 */
    fun updateNode(nodeId: String, transform: (VisualNode) -> VisualNode) {
        val graph = _state.value.activeGraph ?: return
        mutateGraph(graph.id) { g ->
            g.copy(nodes = g.nodes.map { if (it.id == nodeId) transform(it) else it })
        }
    }

    // ── 连线操作 ──────────────────────────────────────────────────────────

    /**
     * 从 [fromNodeId] 的 [port] 连到 [toNodeId]。同端口已有边则替换；
     * 自连与连到 start 节点拒绝。返回是否成功。
     */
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
     * 保存权威状态到 `<project>/visual_editor/project.json`（与桌面版互通路径），
     * 并导出 `game/ve_generated/ 下 .rpy`。全部经 [ProjectFileStore] 原子写。
     * 校验有 error 时只存 project.json、不导出，返回错误信息列表。
     */
    fun saveAndExport(projectRoot: File): SaveResult {
        val store = ProjectFileStore(projectRoot)
        val project = _state.value.project.copy(activeGraphId = _state.value.activeGraphId)
        val jsonFile = store.fileOf("visual_editor/project.json")
        jsonFile.parentFile?.mkdirs()
        when (val outcome = store.writeUtf8(jsonFile, VisualCodec.encode(project))) {
            is WriteOutcome.Written -> Unit
            is WriteOutcome.Conflict -> return SaveResult(false, listOf("project.json 已被外部修改，保存冲突"))
            is WriteOutcome.Rejected -> return SaveResult(false, listOf("保存被拒绝：${outcome.reason}"))
        }
        val errors = VisualValidator.validate(project).filter { it.severity == "error" }
        if (errors.isNotEmpty()) {
            _state.update { it.copy(dirty = false) }
            return SaveResult(false, errors.map { it.message }, savedJson = true)
        }
        val exported = try {
            RpyExporter.export(project)
        } catch (e: IllegalArgumentException) {
            return SaveResult(false, listOf(e.message ?: "导出失败"), savedJson = true)
        }
        for ((relative, content) in exported) {
            val file = store.fileOf("game/$relative")
            file.parentFile?.mkdirs()
            when (val outcome = store.writeUtf8(file, content)) {
                is WriteOutcome.Written -> Unit
                is WriteOutcome.Conflict ->
                    return SaveResult(false, listOf("$relative 已被外部修改，导出冲突"), savedJson = true)
                is WriteOutcome.Rejected ->
                    return SaveResult(false, listOf("导出被拒绝：${outcome.reason}"), savedJson = true)
            }
        }
        _state.update { it.copy(dirty = false) }
        return SaveResult(true, emptyList(), savedJson = true, exportedFiles = exported.keys.toList())
    }

    data class SaveResult(
        val success: Boolean,
        val errors: List<String>,
        val savedJson: Boolean = false,
        val exportedFiles: List<String> = emptyList(),
    )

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
            VisualNodeType.SCENE -> base.copy(imageName = "bg room", transition = "dissolve")
            VisualNodeType.SHOW -> base.copy(imageName = "eileen happy", atPosition = "center")
            VisualNodeType.HIDE -> base.copy(imageName = "eileen")
            VisualNodeType.JUMP, VisualNodeType.CALL -> base.copy(targetLabel = "start")
            VisualNodeType.PAUSE -> base.copy(expression = "1.0")
            VisualNodeType.COMMENT -> base.copy(text = "注释")
            VisualNodeType.PYTHON -> base.copy(text = "\$ pass")
            else -> base
        }
    }

    companion object {
        private const val MAX_UNDO = 50

        /**
         * 打开项目：优先读 `visual_editor/project.json` 权威状态；
         * 不存在则导入 `game/ 下 .rpy`（排除 ve_generated 导出产物，避免重复）；
         * 都没有则新建一张 start 图。
         */
        fun openProject(projectRoot: File, projectName: String): Pair<VisualProject, List<String>> {
            val jsonFile = File(projectRoot, "visual_editor/project.json")
            if (jsonFile.isFile) {
                runCatching { VisualCodec.decode(jsonFile.readText(Charsets.UTF_8)) }
                    .getOrNull()
                    ?.takeIf { it.graphs.isNotEmpty() }
                    ?.let { return it to emptyList() }
            }
            val gameDir = File(projectRoot, "game")
            val scripts = if (gameDir.isDirectory) {
                gameDir.walkTopDown()
                    .filter { it.isFile && it.extension.equals("rpy", ignoreCase = true) }
                    .filterNot { it.path.replace('\\', '/').contains("/ve_generated/") }
                    .sortedBy { it.path }
                    .associate { it.relativeTo(gameDir).path.replace('\\', '/') to it.readText(Charsets.UTF_8) }
            } else emptyMap()
            if (scripts.isNotEmpty()) {
                val result = RpyImporter.importFiles(scripts, projectName)
                if (result.project.graphs.isNotEmpty()) return result.project to result.warnings
            }
            val start = VisualNode(id = "start_1", type = VisualNodeType.START, x = 0.0, y = 0.0)
            val graph = VisualGraph(id = "graph_start", label = "start", nodes = listOf(start))
            return VisualProject(
                name = projectName,
                graphs = listOf(graph),
                activeGraphId = graph.id,
            ) to emptyList()
        }
    }
}
