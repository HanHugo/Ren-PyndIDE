package com.renpy.mobile.core.visual

/**
 * 可视化编辑器核心数据模型（纯 JVM，零 Android 依赖，可主机单测、为 Flutter 双版本复用留接口）。
 *
 * 字段设计对齐 Yuuteki/renpy_version（MIT）Schema v2 的思路：graphs/nodes/edges +
 * characters/images/variables，权威状态存 `<project>/.renpyndide/visual-editor/project.json`，
 * 导出到 `game/ve_generated/ 下 .rpy 文件`。仅借鉴模型字段与导出约定，未复制其桌面 UI 代码。
 * 未知字段经 [extra] 原样透传，保证与桌面版互通不丢数据。
 */

const val VISUAL_SCHEMA_VERSION = 2

enum class VisualNodeType(val wire: String) {
    START("start"),
    DIALOGUE("dialogue"),
    NARRATION("narration"),
    MENU("menu"),
    JUMP("jump"),
    CALL("call"),
    RETURN("return"),
    SCENE("scene"),
    SHOW("show"),
    HIDE("hide"),
    ASSIGN("assign"),
    CONDITION("condition"),
    PAUSE("pause"),
    COMMENT("comment"),
    PYTHON("python"),
    SCREEN("screen");

    companion object {
        fun fromWire(wire: String): VisualNodeType =
            entries.firstOrNull { it.wire == wire } ?: PYTHON
    }
}

/** menu 的一个选项。分支走向由边（port = "choice:<index>"）决定，[condition] 为可选显示条件。 */
data class VisualMenuChoice(
    val text: String,
    val condition: String = "",
    val extra: Map<String, Any?> = emptyMap(),
)

data class VisualNode(
    val id: String,
    val type: VisualNodeType,
    val title: String = "",
    val x: Double = 0.0,
    val y: Double = 0.0,
    /** dialogue/narration/comment 文本；python 原文。 */
    val text: String = "",
    /** dialogue 的角色 id（对应 [VisualCharacter.id]），为空则用 [speaker] 原始变量名。 */
    val characterId: String = "",
    val speaker: String = "",
    /** jump/call 的目标 label 名。 */
    val targetLabel: String = "",
    /** assign 的左值变量名 / condition 的条件表达式 / pause 的秒数文本。 */
    val expression: String = "",
    /** assign 的右值表达式。 */
    val valueExpression: String = "",
    /** scene/show/hide 的图片名（Ren'Py image 名，空格分隔标签）。 */
    val imageName: String = "",
    /** show/scene 的 at 位置（如 left/center/right 或 transform 名）。 */
    val atPosition: String = "",
    /** show/hide/scene 的 layer（master/screens/overlay 或自定义），为空不输出。 */
    val layer: String = "",
    /** 转场名（dissolve/fade/…），为空不输出 with 子句。 */
    val transition: String = "",
    val menuPrompt: String = "",
    val menuChoices: List<VisualMenuChoice> = emptyList(),
    /** screen 节点的界面名称（screen 名，不含参数括号）。 */
    val screenName: String = "",
    /** screen 节点的调用方式：call（默认，打开并等玩家操作完返回）/ show（只显示不阻塞）/ hide（关闭）。 */
    val screenMode: String = "call",
    /** 卡片单独备注：仅保存在可视化工程元数据里，不导出到 .rpy 脚本正文。 */
    val note: String = "",
    val extra: Map<String, Any?> = emptyMap(),
)

/**
 * 节点间连线。[port] 语义：
 * - "next"：顺序执行到下一节点（menu/condition 的 next 是分支汇合点）
 * - "choice:<index>"：menu 第 index 个选项的分支入口
 * - "true" / "false"：condition 的两个分支入口
 */
data class VisualEdge(
    val id: String,
    val fromNodeId: String,
    val toNodeId: String,
    val port: String = "next",
    val extra: Map<String, Any?> = emptyMap(),
) {
    companion object {
        const val PORT_NEXT = "next"
        const val PORT_TRUE = "true"
        const val PORT_FALSE = "false"
        fun choicePort(index: Int) = "choice:$index"
    }
}

/** 一张节点图对应一个 Ren'Py label。 */
data class VisualGraph(
    val id: String,
    val label: String,
    val nodes: List<VisualNode> = emptyList(),
    val edges: List<VisualEdge> = emptyList(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    fun nodeById(id: String): VisualNode? = nodes.firstOrNull { it.id == id }
    fun startNode(): VisualNode? = nodes.firstOrNull { it.type == VisualNodeType.START }
    fun outgoing(nodeId: String, port: String): VisualEdge? =
        edges.firstOrNull { it.fromNodeId == nodeId && it.port == port }
}

data class VisualCharacter(
    val id: String,
    /** Ren'Py 变量名，如 `e`。 */
    val varName: String,
    val name: String,
    val color: String = "",
    val extra: Map<String, Any?> = emptyMap(),
)

data class VisualImageDef(
    val id: String,
    /** Ren'Py image 名，如 `bg room`。 */
    val name: String,
    /** game/ 下相对路径，如 `images/bg_room.png`。 */
    val path: String,
    val extra: Map<String, Any?> = emptyMap(),
)

data class VisualVariable(
    val id: String,
    val name: String,
    /** 默认值表达式原文，如 `0`、`"未命名"`、`False`。 */
    val defaultExpression: String = "0",
    /** true 用 `default`（存档变量），false 用 `define`（常量）。 */
    val isDefault: Boolean = true,
    val extra: Map<String, Any?> = emptyMap(),
)

data class VisualProject(
    val schemaVersion: Int = VISUAL_SCHEMA_VERSION,
    val name: String = "",
    val graphs: List<VisualGraph> = emptyList(),
    val characters: List<VisualCharacter> = emptyList(),
    val images: List<VisualImageDef> = emptyList(),
    val variables: List<VisualVariable> = emptyList(),
    val activeGraphId: String = "",
    val extra: Map<String, Any?> = emptyMap(),
) {
    fun characterById(id: String): VisualCharacter? = characters.firstOrNull { it.id == id }
}

/** 校验问题（severity: error 阻断导出，warning 仅提示）。 */
data class VisualIssue(val severity: String, val message: String, val graphId: String = "", val nodeId: String = "")

object VisualValidator {
    private val labelRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*$")
    private val identRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    fun isValidLabel(label: String): Boolean = labelRegex.matches(label)
    fun isValidIdentifier(name: String): Boolean = identRegex.matches(name)

    /**
     * [externalLabels]：工程内未由可视化接管的脚本中已有 label（名 -> 位置说明），
     * 用于阻断会与外部脚本重复定义的 label。
     */
    fun validate(
        project: VisualProject,
        externalLabels: Map<String, String> = emptyMap(),
        knownScreens: Set<String>? = null,
    ): List<VisualIssue> {
        val issues = mutableListOf<VisualIssue>()
        val graphIds = mutableSetOf<String>()
        val labels = mutableSetOf<String>()
        for (graph in project.graphs) {
            if (!graphIds.add(graph.id)) {
                issues += VisualIssue("error", "图 id 重复：${graph.id}", graph.id)
            }
            if (!isValidLabel(graph.label)) {
                issues += VisualIssue("error", "label 名不合法：${graph.label}", graph.id)
            } else if (!labels.add(graph.label)) {
                issues += VisualIssue("error", "label 重复：${graph.label}", graph.id)
            } else if (graph.label in externalLabels) {
                issues += VisualIssue(
                    "error",
                    "label「${graph.label}」与未接管的脚本 ${externalLabels[graph.label]} 重名，导出会重复定义",
                    graph.id,
                )
            }
            val nodeIds = mutableSetOf<String>()
            for (node in graph.nodes) {
                if (!nodeIds.add(node.id)) {
                    issues += VisualIssue("error", "节点 id 重复：${node.id}", graph.id, node.id)
                }
                when (node.type) {
                    VisualNodeType.JUMP, VisualNodeType.CALL -> {
                        if (!isValidLabel(node.targetLabel)) {
                            issues += VisualIssue("error", "跳转目标 label 不合法：${node.targetLabel}", graph.id, node.id)
                        } else if (!node.targetLabel.startsWith(".") &&
                            project.graphs.none { it.label == node.targetLabel || node.targetLabel.startsWith("${it.label}.") }
                        ) {
                            issues += VisualIssue(
                                "warning",
                                "跳转目标 label「${node.targetLabel}」不在可视化段落中（若由外部未接管的 .rpy 定义可忽略）",
                                graph.id, node.id,
                            )
                        }
                    }
                    VisualNodeType.SCREEN ->
                        if (node.screenName.isBlank()) {
                            issues += VisualIssue("warning", "screen 界面节点还没填界面名称，运行时会自动跳过", graph.id, node.id)
                        } else if (knownScreens != null && node.screenName.trim() !in knownScreens) {
                            issues += VisualIssue(
                                "warning",
                                "界面「${node.screenName.trim()}」在工程脚本里还没有 screen 定义，运行时会自动跳过（可在 .rpy 中写 screen ${node.screenName.trim()}:，或在检查器改选已有界面名）",
                                graph.id,
                                node.id,
                            )
                        }
                    VisualNodeType.ASSIGN ->
                        if (!isValidIdentifier(node.expression)) {
                            issues += VisualIssue("error", "赋值变量名不合法：${node.expression}", graph.id, node.id)
                        }
                    VisualNodeType.MENU ->
                        if (node.menuChoices.isEmpty()) {
                            issues += VisualIssue("error", "选项分支至少需要一个选项", graph.id, node.id)
                        }
                    VisualNodeType.SCENE, VisualNodeType.SHOW ->
                        if (node.imageName.isBlank()) {
                            issues += VisualIssue("error", "背景/立绘还没选择图片", graph.id, node.id)
                        }
                    VisualNodeType.DIALOGUE -> {
                        if (node.characterId.isNotEmpty() && project.characterById(node.characterId) == null) {
                            issues += VisualIssue("warning", "对话引用了不存在的角色：${node.characterId}", graph.id, node.id)
                        }
                        if (node.characterId.isEmpty() && node.speaker.isNotEmpty() &&
                            !isValidIdentifier(node.speaker)
                        ) {
                            issues += VisualIssue("error", "说话人变量名不合法：${node.speaker}", graph.id, node.id)
                        }
                    }
                    else -> Unit
                }
            }
            if (graph.nodes.isNotEmpty() && graph.startNode() == null) {
                issues += VisualIssue("warning", "图 ${graph.label} 没有 start 节点，导出将从第一个节点开始", graph.id)
            }
            for (edge in graph.edges) {
                val from = graph.nodeById(edge.fromNodeId)
                if (from == null || graph.nodeById(edge.toNodeId) == null) {
                    issues += VisualIssue("error", "边 ${edge.id} 引用了不存在的节点", graph.id)
                    continue
                }
                when {
                    edge.port.startsWith("choice:") -> {
                        val idx = edge.port.removePrefix("choice:").toIntOrNull()
                        if (from.type != VisualNodeType.MENU || idx == null ||
                            idx < 0 || idx >= from.menuChoices.size
                        ) {
                            issues += VisualIssue("error", "选项连线端口无效：${edge.port}（请检查选项是否被删改）", graph.id, from.id)
                        }
                    }
                    edge.port == VisualEdge.PORT_TRUE || edge.port == VisualEdge.PORT_FALSE -> {
                        if (from.type != VisualNodeType.CONDITION) {
                            issues += VisualIssue("error", "分支端口只能用于条件节点：${edge.port}", graph.id, from.id)
                        }
                    }
                }
            }
        }
        for (ch in project.characters) {
            if (!isValidIdentifier(ch.varName)) {
                issues += VisualIssue("error", "角色变量名不合法：${ch.varName}")
            }
        }
        for (v in project.variables) {
            if (!isValidIdentifier(v.name)) {
                issues += VisualIssue("error", "变量名不合法：${v.name}")
            }
        }
        return issues
    }
}
