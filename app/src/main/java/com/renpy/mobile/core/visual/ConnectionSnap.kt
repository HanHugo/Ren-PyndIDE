package com.renpy.mobile.core.visual

import kotlin.math.hypot

/**
 * 连线拖拽时的吸附目标计算（纯 JVM，可单测）：
 * - 不可连自己或 START；
 * - 指针落在目标卡片外扩 [padDp] 矩形内，或离目标顶部输入端口距离 ≤ [radiusDp] 时算候选；
 * - 多候选取离输入端口最近者。
 */
object ConnectionSnap {
    const val DEFAULT_RADIUS_DP = 72.0
    const val DEFAULT_PAD_DP = 26.0

    fun targetAt(
        graph: VisualGraph,
        fromNodeId: String,
        worldX: Double,
        worldY: Double,
        heightOf: (VisualNode) -> Double = { if (it.type == VisualNodeType.MENU) 128.0 else 76.0 },
        radiusDp: Double = DEFAULT_RADIUS_DP,
        padDp: Double = DEFAULT_PAD_DP,
    ): String? {
        val w = 240.0
        return graph.nodes
            .asSequence()
            .filter { it.id != fromNodeId && it.type != VisualNodeType.START }
            .map { node ->
                val ix = node.x + w / 2.0
                val iy = node.y
                val distInput = hypot(worldX - ix, worldY - iy)
                val inExpandedBox = worldX in (node.x - padDp)..(node.x + w + padDp) &&
                    worldY in (node.y - radiusDp * 0.6)..(node.y + heightOf(node) + padDp)
                Triple(node.id, distInput, inExpandedBox)
            }
            .filter { (_, dist, inBox) -> inBox || dist <= radiusDp }
            .minByOrNull { (_, dist, _) -> dist }
            ?.first
    }


    /**
     * 反向拖线（从目标卡片顶部输入点拉向源卡片底部输出点）松手时的目标解析：
     * 在源卡片底边附近或某输出端口 [radiusDp] 半径内，返回 Pair(源节点 id, 端口 key)。
     * 排除目标自身、START 节点及无输出端口的节点（JUMP/RETURN）。
     */
    fun sourcePortAt(
        graph: VisualGraph,
        targetId: String,
        worldX: Double,
        worldY: Double,
        heightOf: (VisualNode) -> Double = { if (it.type == VisualNodeType.MENU) 128.0 else 76.0 },
        portsOf: (VisualNode) -> List<Pair<String, Double>> = { node ->
            val ports = when (node.type) {
                VisualNodeType.JUMP, VisualNodeType.RETURN, VisualNodeType.START -> emptyList()
                VisualNodeType.MENU -> {
                    val n = node.menuChoices.size
                    (0 until n).map { VisualEdge.choicePort(it) to ((it + 1.0) / (n + 2.0)) } +
                        (VisualEdge.PORT_NEXT to ((n + 1.0) / (n + 2.0)))
                }
                VisualNodeType.CONDITION -> listOf(VisualEdge.PORT_TRUE to 0.25, VisualEdge.PORT_FALSE to 0.55, VisualEdge.PORT_NEXT to 0.85)
                else -> listOf(VisualEdge.PORT_NEXT to 0.5)
            }
            ports
        },
        radiusDp: Double = DEFAULT_RADIUS_DP,
        padDp: Double = DEFAULT_PAD_DP,
    ): Pair<String, String>? {
        val w = 240.0
        return graph.nodes
            .asSequence()
            .filter { it.id != targetId && it.type != VisualNodeType.START }
            .mapNotNull { node ->
                val ports = portsOf(node)
                if (ports.isEmpty()) return@mapNotNull null
                val h = heightOf(node)
                val bottomY = node.y + h
                val bestPort = ports.minByOrNull { (_, frac) ->
                    hypot(worldX - (node.x + w * frac), worldY - bottomY)
                } ?: return@mapNotNull null
                val px = node.x + w * bestPort.second
                val dist = hypot(worldX - px, worldY - bottomY)
                val inBottomBand = worldX in (node.x - padDp)..(node.x + w + padDp) &&
                    worldY in (bottomY - radiusDp * 0.9)..(bottomY + padDp)
                if (!inBottomBand && dist > radiusDp) return@mapNotNull null
                Triple(node.id, bestPort.first, dist)
            }
            .minByOrNull { (_, _, dist) -> dist }
            ?.let { Pair(it.first, it.second) }
    }
}
