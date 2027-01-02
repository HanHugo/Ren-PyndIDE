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
}
