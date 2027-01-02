package com.renpy.mobile.core.visual

import kotlin.math.abs

/**
 * 舞台摆位核心逻辑（纯 JVM）：立绘位置模型 + 沿剧情链重建舞台画面。
 *
 * 位置存节点 extra（与桌面版互通不丢）：`stageXalign`/`stageYalign`/`stageZoom`
 * （Double，0~1 对齐比例与缩放倍数）。恰好落在 left/center/right 预设
 * （xalign 0/0.5/1、yalign 1、zoom 1）时只写 atPosition 预设名、清掉 extra，
 * 导出 `show x at center`；否则 atPosition 置空，导出器生成
 * `transform ve_pos_<graph>_<node>:` 并 `show x at ve_pos_...`，标准 Ren'Py 可运行。
 */
data class StagePlacement(
    val xalign: Double = 0.5,
    val yalign: Double = 1.0,
    val zoom: Double = 1.0,
) {
    /** 命中的预设名（left/center/right），自定义位置为 null。 */
    val preset: String?
        get() {
            if (abs(yalign - 1.0) > EPS || abs(zoom - 1.0) > EPS) return null
            return PRESETS.entries.firstOrNull { abs(xalign - it.value) <= EPS }?.key
        }

    val isCustom: Boolean get() = preset == null

    fun clamped(): StagePlacement = copy(
        xalign = xalign.coerceIn(0.0, 1.0),
        yalign = yalign.coerceIn(0.0, 1.0),
        zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM),
    )

    /** 拖拽吸附：x 靠近 0/0.5/1、y 靠近 1 时吸住（阈值 [SNAP]），手感上是磁吸不是跳变。 */
    fun snapped(): StagePlacement {
        var x = xalign
        for (target in PRESETS.values) if (abs(x - target) <= SNAP) x = target
        val y = if (abs(yalign - 1.0) <= SNAP) 1.0 else yalign
        return copy(xalign = x, yalign = y).clamped()
    }

    companion object {
        const val EPS = 0.001
        const val SNAP = 0.04
        const val MIN_ZOOM = 0.3
        const val MAX_ZOOM = 2.5
        val PRESETS: Map<String, Double> = linkedMapOf(
            "left" to 0.0, "center" to 0.5, "right" to 1.0,
        )

        /** 从节点读位置：extra 自定义优先，其次 atPosition 预设名，默认 center。 */
        fun of(node: VisualNode): StagePlacement {
            val x = (node.extra[KEY_X] as? Number)?.toDouble()
            val y = (node.extra[KEY_Y] as? Number)?.toDouble()
            val z = (node.extra[KEY_ZOOM] as? Number)?.toDouble()
            if (x != null || y != null || z != null) {
                return StagePlacement(x ?: 0.5, y ?: 1.0, z ?: 1.0).clamped()
            }
            return StagePlacement(xalign = PRESETS[node.atPosition] ?: 0.5)
        }

        fun hasCustom(node: VisualNode): Boolean =
            node.extra.containsKey(KEY_X) || node.extra.containsKey(KEY_Y) ||
                node.extra.containsKey(KEY_ZOOM)

        /** 把位置写回节点：预设只留 atPosition，自定义写 extra 并清 atPosition。 */
        fun applyTo(node: VisualNode, placement: StagePlacement): VisualNode {
            val p = placement.clamped()
            val preset = p.preset
            val extra = node.extra.toMutableMap()
            if (preset != null) {
                extra.remove(KEY_X); extra.remove(KEY_Y); extra.remove(KEY_ZOOM)
                return node.copy(atPosition = preset, extra = extra)
            }
            extra[KEY_X] = round3(p.xalign)
            extra[KEY_Y] = round3(p.yalign)
            extra[KEY_ZOOM] = round3(p.zoom)
            return node.copy(atPosition = "", extra = extra)
        }

        /** 导出 transform 名（图+节点唯一，防多图同名覆盖）。 */
        fun transformName(graphId: String, nodeId: String): String =
            "ve_pos_" + "${graphId}_$nodeId".replace(Regex("[^A-Za-z0-9_]"), "_")

        fun isStageTransform(name: String): Boolean = name.startsWith("ve_pos_")

        private fun round3(v: Double): Double = Math.round(v * 1000.0) / 1000.0

        const val KEY_X = "stageXalign"
        const val KEY_Y = "stageYalign"
        const val KEY_ZOOM = "stageZoom"
    }
}

/** 舞台上的一名立绘：来源 show 节点 + 图片名 + 位置。 */
data class StageSprite(
    val nodeId: String,
    val imageName: String,
    val placement: StagePlacement,
    /** 焦点是 hide 节点时，该立绘即将被隐藏（舞台上半透明+标记展示）。 */
    val willHide: Boolean = false,
) {
    val tag: String get() = imageName.substringBefore(' ')
}

/** 某一节点处的舞台画面快照。 */
data class StageScene(
    val backgroundNodeId: String? = null,
    val backgroundImage: String = "",
    val sprites: List<StageSprite> = emptyList(),
    /** 最近一句对话/旁白节点（舞台底部对话框预览）。 */
    val dialogueNodeId: String? = null,
)

/**
 * 沿剧情链重建舞台：从 start 找一条到焦点节点的路径，顺序应用
 * scene（换背景+清立绘）/ show（同 tag 替换）/ hide（移除）/ dialogue（记最近一句）。
 * 焦点 hide 不真移除，标记 willHide 让用户看见要藏的是谁。
 */
object StageSceneBuilder {

    fun build(graph: VisualGraph, focusNodeId: String): StageScene {
        val path = findPath(graph, focusNodeId) ?: listOfNotNull(graph.nodeById(focusNodeId))
        var bgNodeId: String? = null
        var bgImage = ""
        var dialogueNodeId: String? = null
        val sprites = linkedMapOf<String, StageSprite>()
        for (node in path) {
            when (node.type) {
                VisualNodeType.SCENE -> {
                    bgNodeId = node.id
                    bgImage = node.imageName
                    sprites.clear()
                }
                VisualNodeType.SHOW -> {
                    val sprite = StageSprite(node.id, node.imageName, StagePlacement.of(node))
                    sprites[sprite.tag] = sprite
                }
                VisualNodeType.HIDE -> {
                    val tag = node.imageName.substringBefore(' ')
                    if (node.id == focusNodeId) {
                        sprites[tag]?.let { sprites[tag] = it.copy(willHide = true) }
                    } else {
                        sprites.remove(tag)
                    }
                }
                VisualNodeType.DIALOGUE, VisualNodeType.NARRATION -> dialogueNodeId = node.id
                else -> Unit
            }
        }
        // 焦点 show 所在路径外（如刚添加未连线）也要能摆：补进舞台
        val focus = graph.nodeById(focusNodeId)
        if (focus?.type == VisualNodeType.SHOW && sprites.values.none { it.nodeId == focus.id }) {
            val sprite = StageSprite(focus.id, focus.imageName, StagePlacement.of(focus))
            sprites[sprite.tag] = sprite
        }
        if (focus?.type == VisualNodeType.SCENE) {
            bgNodeId = focus.id
            bgImage = focus.imageName
        }
        if (focus?.type == VisualNodeType.DIALOGUE || focus?.type == VisualNodeType.NARRATION) {
            dialogueNodeId = focus.id
        }
        return StageScene(bgNodeId, bgImage, sprites.values.toList(), dialogueNodeId)
    }

    /** DFS 找 start -> focus 的一条路径（边序：next 优先，其次分支端口）。 */
    private fun findPath(graph: VisualGraph, focusNodeId: String): List<VisualNode>? {
        val start = graph.startNode() ?: graph.nodes.firstOrNull() ?: return null
        val visited = mutableSetOf<String>()
        fun dfs(node: VisualNode, trail: List<VisualNode>): List<VisualNode>? {
            if (node.id == focusNodeId) return trail + node
            if (!visited.add(node.id)) return null
            val outs = graph.edges.filter { it.fromNodeId == node.id }
                .sortedBy { if (it.port == VisualEdge.PORT_NEXT) 0 else 1 }
            for (edge in outs) {
                val next = graph.nodeById(edge.toNodeId) ?: continue
                dfs(next, trail + node)?.let { return it }
            }
            return null
        }
        return dfs(start, emptyList())
    }
}

/** 图片名 -> 资产相对路径解析（Ren'Py 自动图片约定 + image 定义）。纯函数可单测。 */
object StageImageResolver {

    /**
     * [imageName] 如 `bg room`/`eileen happy`；[assets] 为 game/ 下相对路径清单；
     * [defs] 为 image 定义（名 -> 路径）。返回 game/ 下相对路径或 null（占位框）。
     */
    fun resolve(
        imageName: String,
        assets: List<String>,
        defs: List<VisualImageDef> = emptyList(),
    ): String? {
        val name = imageName.trim()
        if (name.isEmpty()) return null
        defs.firstOrNull { it.name == name }?.path?.takeIf { it.isNotEmpty() }?.let { return it }
        val wanted = normalize(name)
        // 精确：文件名（去扩展名）与图片名等价，如 images/bg_room.png <-> bg room
        assets.firstOrNull { normalize(baseName(it)) == wanted }?.let { return it }
        // 目录式：images/eileen/happy.png <-> eileen happy
        assets.firstOrNull { asset ->
            val noExt = asset.substringBeforeLast('.')
            normalize(noExt.substringAfter("images/", noExt)) == wanted
        }?.let { return it }
        // 退而求其次：同 tag 第一张（eileen happy 没找到时先显示 eileen 任意一张）
        val tag = normalize(name.substringBefore(' '))
        return assets.firstOrNull { normalize(baseName(it)).startsWith("$tag ") }
            ?: assets.firstOrNull { normalize(it).contains("/$tag/") }
    }

    /** 资产路径反推图片名（遵循 Ren'Py 自动图片约定：images/ 下的子目录也构成图片名）。 */
    fun imageNameOf(assetPath: String): String {
        val normalized = assetPath.replace('\\', '/')
        val rel = normalized.substringAfter("images/", normalized)
        val noExt = rel.substringBeforeLast('.')
        return noExt.replace('/', ' ').replace('_', ' ').replace(Regex("\\s+"), " ").trim()
    }

    private fun baseName(path: String): String =
        path.substringAfterLast('/').substringBeforeLast('.')

    private fun normalize(s: String): String =
        s.lowercase().replace('_', ' ').replace(Regex("\\s+"), " ").trim()
}
