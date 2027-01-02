package com.renpy.mobile.ui.visual

import com.renpy.mobile.core.extension.ExtLinter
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
            g.copy(
                nodes = g.nodes.map { n ->
                    if (n.id == nodeId) {
                        n.copy(menuChoices = n.menuChoices.filterIndexed { i, _ -> i != choiceIndex })
                    } else n
                },
                edges = keptEdges,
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
     * 1. 原子写 `visual_editor/project.json`（失败或冲突即返回，不动其它文件）；
     * 2. 校验（含与 `game/` 下未接管脚本 label 冲突检查），失败只留草稿 JSON，dirty 保持 true；
     * 3. 写 `game/ve_generated/` 下全部导出脚本，任一失败保持 dirty=true 且不移动原文件；
     * 4. 清理不再生成的旧 `10_ve_story_*.rpy`（仅删带生成器标记的文件）；
     * 5. 把本次接管的原始 `.rpy` 移到 `visual_editor/imported_backup/game/` 下（任一步失败回滚已移动文件），
     *    全部成功后才清 dirty 并更新 project.json。
     */
    fun saveAndExport(projectRoot: File): SaveResult {
        val store = ProjectFileStore(projectRoot)
        val baseProject = _state.value.project.copy(
            activeGraphId = _state.value.activeGraphId,
            extra = _state.value.project.extra + (KEY_IMPORTED_SOURCES to pendingImportedSources.sorted()),
        )

        fun fail(message: String, savedJson: Boolean) = SaveResult(false, listOf(message), savedJson = savedJson)

        fun writeJson(proj: VisualProject): WriteOutcome {
            val jsonFile = store.fileOf("visual_editor/project.json")
            jsonFile.parentFile?.mkdirs()
            return store.writeUtf8(jsonFile, VisualCodec.encode(proj))
        }

        when (val outcome = writeJson(baseProject)) {
            is WriteOutcome.Written -> Unit
            is WriteOutcome.Conflict -> return fail("project.json 已被外部修改，保存冲突", savedJson = false)
            is WriteOutcome.Rejected -> return fail("保存被拒绝：${outcome.reason}", savedJson = false)
        }

        val externalLabels = collectExternalLabels(projectRoot)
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

        // 移动已接管的原始脚本到 game/ 外的备份目录，杜绝 label/define 重复
        val moved = mutableListOf<Pair<File, File>>() // source -> backup
        fun rollbackMoves() {
            for ((src, bak) in moved.asReversed()) {
                runCatching {
                    bak.parentFile?.let { src.parentFile?.mkdirs() }
                    bak.copyTo(src, overwrite = true)
                    bak.delete()
                }
            }
        }
        for (rel in pendingImportedSources.sorted()) {
            val src = store.fileOf("game/$rel")
            if (!src.isFile) continue
            var bak = store.fileOf("visual_editor/imported_backup/game/$rel")
            var n = 2
            while (bak.exists()) {
                bak = store.fileOf("visual_editor/imported_backup/game/$rel.bak$n")
                n++
            }
            try {
                bak.parentFile?.mkdirs()
                src.copyTo(bak, overwrite = false)
                if (!bak.isFile || bak.length() != src.length()) {
                    bak.delete()
                    throw java.io.IOException("备份写入校验失败：$rel")
                }
                if (!src.delete()) {
                    throw java.io.IOException("原文件移出失败：game/$rel")
                }
                moved += src to bak
            } catch (e: Exception) {
                rollbackMoves()
                _state.update { it.copy(project = baseProject) }
                return fail("备份原脚本失败（已回滚）：${e.message ?: rel}", savedJson = true)
            }
        }

        pendingImportedSources.clear()
        val cleanExtra = baseProject.extra.toMutableMap().apply { remove(KEY_IMPORTED_SOURCES) }
        val finalProject = baseProject.copy(extra = cleanExtra)
        writeJson(finalProject)
        _state.update { it.copy(project = finalProject, dirty = false) }
        return SaveResult(
            true, emptyList(), savedJson = true,
            exportedFiles = exported.keys.toList(), backedUpCount = moved.size,
        )
    }

    data class SaveResult(
        val success: Boolean,
        val errors: List<String>,
        val savedJson: Boolean = false,
        val exportedFiles: List<String> = emptyList(),
        val backedUpCount: Int = 0,
    )

    /** 收集 `game/` 下不由本次导出覆盖、也不在本次待移出清单里的外部脚本 label。 */
    private fun collectExternalLabels(projectRoot: File): Map<String, String> {
        val gameDir = File(projectRoot, "game")
        if (!gameDir.isDirectory) return emptyMap()
        val result = LinkedHashMap<String, String>()
        val files = gameDir.walkTopDown().filter { f ->
            f.isFile && f.extension.equals("rpy", ignoreCase = true) &&
                !f.path.replace('\\', '/').contains("/ve_generated/")
        }.sortedBy { it.path }.toList()
        for (f in files) {
            val relToGame = f.relativeTo(gameDir).path.replace('\\', '/')
            if (relToGame in pendingImportedSources) continue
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
        const val KEY_IMPORTED_SOURCES = "importedSources"
        const val BACKUP_DIR = "visual_editor/imported_backup/game"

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
         * 打开项目：优先读 `visual_editor/project.json` 权威状态；
         * 不存在则导入 `game/ 下 .rpy`（排除 ve_generated 导出产物，按 UTF-8/UTF-16/GB18030 解码），
         * 原文件列表记入 project.extra[KEY_IMPORTED_SOURCES] 供首次保存时备份移出（打开本身不改磁盘）。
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
                    .associate { f ->
                        val rel = f.relativeTo(gameDir).path.replace('\\', '/')
                        rel to ProjectFileStore.decode(f.readBytes()).text
                    }
            } else emptyMap()
            if (scripts.isNotEmpty()) {
                val result = RpyImporter.importFiles(scripts, projectName)
                if (result.project.graphs.isNotEmpty() ||
                    result.project.characters.isNotEmpty() || result.project.extra.isNotEmpty()
                ) {
                    val p = result.project.copy(
                        extra = result.project.extra + (KEY_IMPORTED_SOURCES to scripts.keys.sorted()),
                    )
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
         * 为避免还原后与新导出脚本重复，还原前把 `game/ve_generated` 和 `visual_editor/project.json`
         * 一并挪到 `visual_editor/restore_backup_<时间戳>/` 下（保留不删）。若目标位置已存在同名文件则拒绝覆盖。
         */
        fun restoreImportedBackup(projectRoot: File): Pair<Boolean, String> {
            val backupRoot = File(projectRoot, BACKUP_DIR)
            if (!backupRoot.isDirectory) return false to "没有可还原的可视化导入备份"
            val files = backupRoot.walkTopDown().filter { it.isFile }.toList()
            if (files.isEmpty()) return false to "备份目录为空"

            val conflicts = files.filter { File(projectRoot, "game/" + it.relativeTo(backupRoot).path) .isFile }
            if (conflicts.isNotEmpty()) {
                return false to "以下目标位置已存在文件，拒绝覆盖：" +
                    conflicts.take(3).joinToString { it.relativeTo(backupRoot).path }
            }
            val stamp = System.currentTimeMillis()
            val stashRoot = File(projectRoot, "visual_editor/restore_backup_$stamp").apply { mkdirs() }
            val veGen = File(projectRoot, "game/ve_generated")
            if (veGen.exists()) veGen.renameTo(File(stashRoot, "ve_generated"))
            val jsonFile = File(projectRoot, "visual_editor/project.json")
            if (jsonFile.isFile) jsonFile.renameTo(File(stashRoot, "project.json"))

            var restored = 0
            for (f in files) {
                val target = File(projectRoot, "game/" + f.relativeTo(backupRoot).path)
                target.parentFile?.mkdirs()
                f.copyTo(target, overwrite = false)
                if (target.isFile && target.length() == f.length()) {
                    f.delete()
                    restored++
                }
            }
            backupRoot.deleteRecursively()
            return true to "已还原 $restored 个原始脚本（原可视化导出与 project.json 已移至 ${stashRoot.name}）"
        }
    }
}
