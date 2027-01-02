package com.renpy.mobile.ui.visual

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Comment
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardReturn
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShortText
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.visual.ConnectionSnap
import com.renpy.mobile.core.visual.VisualCharacter
import com.renpy.mobile.core.visual.VisualEdge
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape
import kotlin.math.roundToInt

/**
 * 节点图画布：全屏世界坐标系，单指拖节点/平移、双指缩放、拖端口连线、点选高亮。
 *
 * 手势纪律（design-engineering）：拖动 1:1 跟手、无 easing 无弹簧；高频操作零动效；
 * 端口触控目标 48dp（视觉圆点 14dp，命中区放大）；选中只换描边不缩放，避免布局抖动。
 * 边与网格在单个 Canvas 绘制，节点卡片用 graphicsLayer 缩放，不逐帧重排版。
 */

// 世界单位 ≈ dp（scale=1 时）。导入器排布步距 x=320 / y=140，卡片 240 宽不重叠。
internal const val NODE_W = 240f
internal const val NODE_H = 76f
internal const val PORT_HANDLE_H = 44f
private const val TOP_PORT_ZONE_DP = 32f
private const val MENU_CHOICE_H = 26f
private const val MIN_SCALE = 0.3f
private const val MAX_SCALE = 2.0f

internal fun nodeHeight(node: VisualNode): Float =
    if (node.type == VisualNodeType.MENU) {
        NODE_H + node.menuChoices.size.coerceAtMost(6) * MENU_CHOICE_H
    } else NODE_H

/** 输出端口定义：port 语义见 VisualEdge；[fraction] 为底边横向位置 0..1。 */
internal data class OutputPort(val port: String, val label: String, val fraction: Float)

internal fun outputPorts(node: VisualNode): List<OutputPort> = when (node.type) {
    VisualNodeType.JUMP, VisualNodeType.RETURN -> emptyList()
    VisualNodeType.MENU -> {
        val choices = node.menuChoices.mapIndexed { i, _ ->
            OutputPort(VisualEdge.choicePort(i), "${i + 1}", (i + 1f) / (node.menuChoices.size + 2f))
        }
        choices + OutputPort(VisualEdge.PORT_NEXT, t("汇合"), (node.menuChoices.size + 1f) / (node.menuChoices.size + 2f))
    }
    VisualNodeType.CONDITION -> listOf(
        OutputPort(VisualEdge.PORT_TRUE, t("真"), 0.25f),
        OutputPort(VisualEdge.PORT_FALSE, t("假"), 0.55f),
        OutputPort(VisualEdge.PORT_NEXT, t("汇合"), 0.85f),
    )
    else -> listOf(OutputPort(VisualEdge.PORT_NEXT, "", 0.5f))
}

internal fun inputPortWorld(node: VisualNode): Offset =
    Offset(node.x.toFloat() + NODE_W / 2f, node.y.toFloat())

internal fun outputPortWorld(node: VisualNode, port: String): Offset {
    val def = outputPorts(node).firstOrNull { it.port == port }
    val fraction = def?.fraction ?: 0.5f
    return Offset(node.x.toFloat() + NODE_W * fraction, node.y.toFloat() + nodeHeight(node))
}

@Composable
fun NodeGraphCanvas(
    graph: VisualGraph,
    characters: List<VisualCharacter>,
    selectedNodeId: String?,
    fitRequest: Int,
    onSelectNode: (String?) -> Unit,
    onMoveNodeStart: (nodeId: String) -> Unit = {},
    onMoveNode: (nodeId: String, worldX: Double, worldY: Double) -> Unit,
    onConnect: (fromNodeId: String, port: String, toNodeId: String) -> Unit,
    onDeleteEdge: (edgeId: String) -> Unit = {},
    onDisconnectPort: (fromNodeId: String, port: String) -> Unit = { _, _ -> },
    onOpenInspector: (String) -> Unit,
    onViewportCenterChanged: (worldX: Double, worldY: Double) -> Unit,
    onMoveNodeEnd: (String) -> Unit = {},
    onConnectDroppedToBlank: ((fromNodeId: String, port: String, worldX: Float, worldY: Float) -> Unit)? = null,
    focusNodeId: String? = null,
    focusRequest: Int = 0,
    simpleSummaries: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var scale by remember(graph.id) { mutableFloatStateOf(0.85f) }
    var pan by remember(graph.id) { mutableStateOf(Offset(24f, 24f)) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // 连线拖拽中的临时状态：起点节点/端口 + 当前世界坐标
    var linkingFrom by remember { mutableStateOf<String?>(null) }
    var linkingPort by remember { mutableStateOf(VisualEdge.PORT_NEXT) }
    var linkingWorld by remember { mutableStateOf(Offset.Zero) }
    // 反向连线（从某卡片顶部输入点拉向另一卡片底部输出点）：目标卡片 id
    var linkingTo by remember { mutableStateOf<String?>(null) }
    var selectedEdgeId by remember(graph.id) { mutableStateOf<String?>(null) }

    // 世界坐标单位 = dp，pan 与 Canvas/offset 坐标单位 = px，必须乘 density 换算
    val pxPerDp = density.density
    fun worldToScreen(world: Offset): Offset = Offset(
        world.x * scale * pxPerDp + pan.x,
        world.y * scale * pxPerDp + pan.y,
    )
    fun screenToWorld(screen: Offset): Offset = Offset(
        (screen.x - pan.x) / (scale * pxPerDp),
        (screen.y - pan.y) / (scale * pxPerDp),
    )

    fun reportCenter() {
        if (canvasSize == IntSize.Zero) return
        val center = screenToWorld(Offset(canvasSize.width / 2f, canvasSize.height / 2f))
        // 新节点以卡片左上角对齐视口中心偏左上，整卡可见
        onViewportCenterChanged(
            (center.x - NODE_W / 2f).toDouble(),
            (center.y - NODE_H / 2f).toDouble(),
        )
    }

    // 适配全图：按节点包围盒算 scale/pan（瞬时定位，高频操作不动效）
    LaunchedEffect(fitRequest, graph.id, canvasSize != IntSize.Zero) {
        if (graph.nodes.isEmpty() || canvasSize == IntSize.Zero) return@LaunchedEffect
        val minX = graph.nodes.minOf { it.x }.toFloat()
        val minY = graph.nodes.minOf { it.y }.toFloat()
        val maxX = graph.nodes.maxOf { it.x }.toFloat() + NODE_W
        val maxY = graph.nodes.maxOf { it.y + nodeHeight(it) }.toFloat()
        val wPx = (maxX - minX + 64f) * pxPerDp
        val hPx = (maxY - minY + 64f) * pxPerDp
        val fitScale = minOf(canvasSize.width / wPx, canvasSize.height / hPx)
            .coerceIn(0.7f, 1.0f)
        scale = fitScale
        pan = Offset(
            (canvasSize.width - (maxX - minX) * fitScale * pxPerDp) / 2f - minX * fitScale * pxPerDp,
            (canvasSize.height - (maxY - minY) * fitScale * pxPerDp) / 2f - minY * fitScale * pxPerDp,
        )
        reportCenter()
    }

    LaunchedEffect(focusRequest, focusNodeId, canvasSize != IntSize.Zero) {
        if (focusRequest == 0 || canvasSize == IntSize.Zero) return@LaunchedEffect
        val target = focusNodeId?.let { graph.nodeById(it) } ?: return@LaunchedEffect
        val s = 1.0f
        scale = s
        pan = Offset(
            canvasSize.width / 2f - (target.x.toFloat() + NODE_W / 2f) * s * pxPerDp,
            canvasSize.height / 2f - (target.y.toFloat() + nodeHeight(target) / 2f) * s * pxPerDp,
        )
        reportCenter()
    }

    fun snapTargetFor(fromId: String, world: Offset): VisualNode? {
        val id = ConnectionSnap.targetAt(
            graph, fromId, world.x.toDouble(), world.y.toDouble(),
            heightOf = { nodeHeight(it).toDouble() },
        )
        return id?.let { graph.nodeById(it) }
    }

    fun sourcePortHitFor(targetId: String, world: Offset): Pair<String, String>? =
        ConnectionSnap.sourcePortAt(
            graph, targetId, world.x.toDouble(), world.y.toDouble(),
            heightOf = { nodeHeight(it).toDouble() },
            portsOf = { n -> outputPorts(n).map { it.port to it.fraction.toDouble() } },
        )

    fun bezierDy(start: Offset, end: Offset): Float =
        minOf(140f, maxOf(14f, kotlin.math.abs(end.y - start.y) * 0.4f))

    fun distanceToEdge(tap: Offset, start: Offset, end: Offset): Float {
        val dy = bezierDy(start, end)
        val c1 = Offset(start.x, start.y + dy)
        val c2 = Offset(end.x, end.y - dy)
        var prev = start
        var best = Float.MAX_VALUE
        for (i in 1..24) {
            val t = i / 24f
            val u = 1f - t
            val x = u * u * u * start.x + 3 * u * u * t * c1.x + 3 * u * t * t * c2.x + t * t * t * end.x
            val y = u * u * u * start.y + 3 * u * u * t * c1.y + 3 * u * t * t * c2.y + t * t * t * end.y
            val cur = Offset(x, y)
            // 点到线段最短距离
            val vx = cur.x - prev.x; val vy = cur.y - prev.y
            val len2 = vx * vx + vy * vy
            val proj = if (len2 <= 0f) 0f else (((tap.x - prev.x) * vx + (tap.y - prev.y) * vy) / len2).coerceIn(0f, 1f)
            val hx = prev.x + proj * vx; val hy = prev.y + proj * vy
            best = minOf(best, kotlin.math.hypot(tap.x - hx, tap.y - hy))
            prev = cur
        }
        return best
    }

    val onTapBg = rememberUpdatedState<(Offset) -> Unit>({ pos ->
        val hit = graph.edges
            .mapNotNull { e ->
                val f = graph.nodeById(e.fromNodeId) ?: return@mapNotNull null
                val t = graph.nodeById(e.toNodeId) ?: return@mapNotNull null
                val st = worldToScreen(outputPortWorld(f, e.port))
                val en = worldToScreen(inputPortWorld(t))
                Triple(e.id, distanceToEdge(pos, st, en), st)
            }
            .minByOrNull { it.second }
        val thresholdPx = 28f * pxPerDp
        if (hit != null && hit.second <= thresholdPx) {
            selectedEdgeId = hit.first
            onSelectNode(null)
        } else if (selectedEdgeId != null) {
            selectedEdgeId = null
        } else {
            onSelectNode(null)
        }
    })

    val onDoubleTapBg = rememberUpdatedState<(Offset) -> Unit>({ pos ->
        // 双击连线直接断开（不弹底部确认条，支持右上角撤销恢复）
        val hit = graph.edges
            .mapNotNull { e ->
                val f = graph.nodeById(e.fromNodeId) ?: return@mapNotNull null
                val t = graph.nodeById(e.toNodeId) ?: return@mapNotNull null
                val st = worldToScreen(outputPortWorld(f, e.port))
                val en = worldToScreen(inputPortWorld(t))
                Pair(e.id, distanceToEdge(pos, st, en))
            }
            .minByOrNull { it.second }
        if (hit != null && hit.second <= 34f * pxPerDp) {
            selectedEdgeId = null
            onDeleteEdge(hit.first)
        }
    })

    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val edgeColor = MaterialTheme.colorScheme.outline
    val edgeSelectedColor = MaterialTheme.colorScheme.primary
    val choiceColor = MaterialTheme.colorScheme.tertiary
    val falseColor = MaterialTheme.colorScheme.error

    Box(
        modifier = modifier
            .clipToBounds() // 防止平移/缩放时卡片画到画布外、盖住标题栏与状态栏
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .onSizeChanged { canvasSize = it; reportCenter() },
    ) {
        // 背景交互层（独立兄弟节点，不拦截卡片触摸）：单指拖空白平移、双指捏合缩放、点空白取消选中
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(graph.id) {
                    detectTransformGestures { centroid, panChange, zoom, _ ->
                        val newScale = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                        val effectiveZoom = newScale / scale
                        pan = centroid - (centroid - pan) * effectiveZoom + panChange
                        scale = newScale
                        reportCenter()
                    }
                }
                .pointerInput(graph.id) {
                    detectTapGestures(
                        onTap = { pos -> onTapBg.value(pos) },
                        onDoubleTap = { pos -> onDoubleTapBg.value(pos) },
                    )
                },
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 网格（世界步距 40，随缩放）
            val step = 40f * scale
            if (step > 12f) {
                var gx = pan.x % step
                while (gx < size.width) {
                    drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                    gx += step
                }
                var gy = pan.y % step
                while (gy < size.height) {
                    drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                    gy += step
                }
            }
            // 边：竖向贝塞尔，控制点沿 y 方向
            for (edge in graph.edges) {
                val from = graph.nodeById(edge.fromNodeId) ?: continue
                val to = graph.nodeById(edge.toNodeId) ?: continue
                val start = worldToScreen(outputPortWorld(from, edge.port))
                val end = worldToScreen(inputPortWorld(to))
                val isEdgeSelected = edge.id == selectedEdgeId
                val highlighted = isEdgeSelected || edge.fromNodeId == selectedNodeId || edge.toNodeId == selectedNodeId
                val color = when {
                    isEdgeSelected -> edgeSelectedColor
                    highlighted -> edgeSelectedColor
                    edge.port.startsWith("choice:") || edge.port == VisualEdge.PORT_TRUE -> choiceColor
                    edge.port == VisualEdge.PORT_FALSE -> falseColor
                    else -> edgeColor
                }
                if (isEdgeSelected) {
                    drawBezier(start, end, edgeSelectedColor.copy(alpha = 0.25f), 14f)
                }
                drawBezier(start, end, color, if (isEdgeSelected) 6f else if (highlighted) 3.5f else 2f)
                drawCircle(color, radius = if (isEdgeSelected) 7f else 4f, center = end)
            }
            // 连线拖拽中：给所有可连接目标画输入端口光圈，磁吸到最近目标并高亮终点
            val fromId = linkingFrom
            if (fromId != null) {
                graph.nodes.filter { it.id != fromId && it.type != VisualNodeType.START }.forEach { cand ->
                    drawCircle(
                        edgeSelectedColor.copy(alpha = 0.22f),
                        radius = 26f * scale,
                        center = worldToScreen(inputPortWorld(cand)),
                    )
                }
                graph.nodeById(fromId)?.let { from ->
                    val snap = snapTargetFor(fromId, linkingWorld)
                    val endScreen = if (snap != null) worldToScreen(inputPortWorld(snap))
                        else worldToScreen(linkingWorld)
                    drawBezier(
                        worldToScreen(outputPortWorld(from, linkingPort)),
                        endScreen,
                        edgeSelectedColor, 4f,
                    )
                    drawCircle(
                        edgeSelectedColor,
                        radius = if (snap != null) 11f else 7f,
                        center = endScreen,
                    )
                }
            }
            // 反向连线（从顶部输入点拖到源卡片底部输出点）：亮出所有候选源底部端口并吸附
            val toId = linkingTo
            if (toId != null) {
                graph.nodes.filter { it.id != toId && it.type != VisualNodeType.START }.forEach { cand ->
                    outputPorts(cand).forEach { port ->
                        drawCircle(
                            edgeSelectedColor.copy(alpha = 0.28f),
                            radius = 22f * scale,
                            center = worldToScreen(outputPortWorld(cand, port.port)),
                        )
                    }
                }
                graph.nodeById(toId)?.let { targetNode ->
                    val hit = sourcePortHitFor(toId, linkingWorld)
                    val startW = if (hit != null) {
                        val srcNode = graph.nodeById(hit.first)
                        if (srcNode != null) {
                            outputPortWorld(srcNode, hit.second)
                        } else {
                            linkingWorld
                        }
                    } else {
                        linkingWorld
                    }
                    drawBezier(
                        worldToScreen(startW),
                        worldToScreen(inputPortWorld(targetNode)),
                        edgeSelectedColor, 4f,
                    )
                    drawCircle(
                        edgeSelectedColor,
                        radius = if (hit != null) 11f else 7f,
                        center = worldToScreen(startW),
                    )
                }
            }
        }

        // 节点卡片层：onMoveNodeStart 仅在手势开始时触发一次，避免选中态变化打断拖拽
        val activeDropTargetId = linkingFrom?.let { snapTargetFor(it, linkingWorld)?.id }
        val activeDropSourceId = linkingTo?.let { tid -> sourcePortHitFor(tid, linkingWorld)?.first }
        for (node in graph.nodes) {
            val screenPos = worldToScreen(Offset(node.x.toFloat(), node.y.toFloat()))
            val nodeId = node.id
            val topExtraDp = if (node.type != VisualNodeType.START) TOP_PORT_ZONE_DP else 0f
            NodeCard(
                node = node,
                characters = characters,
                simpleSummary = simpleSummaries,
                selected = node.id == selectedNodeId || node.id == activeDropTargetId || node.id == activeDropSourceId,
                connectedPorts = graph.edges.filter { it.fromNodeId == node.id }.map { it.port }.toSet(),
                modifier = Modifier
                    .offset {
                        IntOffset(
                            screenPos.x.roundToInt(),
                            (screenPos.y - topExtraDp * scale * pxPerDp).roundToInt(),
                        )
                    }
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                    },
                onTap = { selectedEdgeId = null; onSelectNode(nodeId) },
                onDoubleTap = { selectedEdgeId = null; onSelectNode(nodeId); onOpenInspector(nodeId) },
                onDragStart = {
                    selectedEdgeId = null
                    onSelectNode(nodeId)
                    onMoveNodeStart(nodeId)
                },
                onDragTo = { worldX, worldY ->
                    onMoveNode(nodeId, worldX, worldY)
                },
                onDragEnd = { onMoveNodeEnd(nodeId) },
                onPortDragStart = { port ->
                    selectedEdgeId = null
                    linkingFrom = nodeId
                    linkingPort = port
                    linkingWorld = outputPortWorld(node, port)
                },
                onPortDragBy = { dx, dy ->
                    // dx/dy 为 graphicsLayer 内局部像素（已含 1/scale 逆变换），除以 pxPerDp 转世界 dp
                    linkingWorld += Offset(dx / pxPerDp, dy / pxPerDp)
                },
                onPortDragEnd = {
                    val snap = snapTargetFor(nodeId, linkingWorld)
                    if (snap != null) {
                        onConnect(nodeId, linkingPort, snap.id)
                    } else if (onConnectDroppedToBlank != null) {
                        val origin = outputPortWorld(node, linkingPort)
                        val dist = kotlin.math.hypot(
                            (linkingWorld.x - origin.x).toDouble(),
                            (linkingWorld.y - origin.y).toDouble(),
                        )
                        // 拖出超过 80dp 且未落在其它卡片上：在落点快速建卡并连线
                        if (dist > 80.0) onConnectDroppedToBlank(nodeId, linkingPort, linkingWorld.x, linkingWorld.y)
                    }
                    linkingFrom = null
                },
                onPortDragCancel = { linkingFrom = null },
                onPortLongPress = { port ->
                    selectedEdgeId = null
                    onDisconnectPort(nodeId, port)
                },
                onTopDragStart = {
                    selectedEdgeId = null
                    linkingFrom = null
                    linkingTo = nodeId
                    linkingWorld = inputPortWorld(node)
                },
                onTopDragBy = { dx, dy ->
                    linkingWorld += Offset(dx / pxPerDp, dy / pxPerDp)
                },
                onTopDragEnd = {
                    val tid = linkingTo
                    if (tid != null) {
                        val hit = sourcePortHitFor(tid, linkingWorld)
                        if (hit != null) onConnect(hit.first, hit.second, tid)
                    }
                    linkingTo = null
                },
                onTopDragCancel = { linkingTo = null },
            )
        }

        // 正在连线提示 + 一键取消（正向或反向连线共用）
        if (linkingFrom != null || linkingTo != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .clip(roundedShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.primary, roundedShape(20.dp))
                    .padding(start = 14.dp, end = 4.dp),
            ) {
                Text(
                    if (linkingFrom != null) "拖到高亮卡片松手连接，双击连线断开" else "拖到某卡片底部亮起的圆点松手连接",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(onClick = { linkingFrom = null; linkingTo = null }) {
                    Text("取消连线", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // 缩放比例指示（tabular 数字防抖动）
        Text(
            text = "${(scale * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f),
                    roundedShape(8.dp),
                )
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        @Suppress("UNUSED_VARIABLE") val unusedDensity = density
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBezier(
    start: Offset,
    end: Offset,
    color: Color,
    strokeWidth: Float,
) {
    // 控制柄长度随纵向距离自适应且不超过半程，曲线严格单调不回绕成 U 形钩
    val dy = minOf(140f, maxOf(14f, kotlin.math.abs(end.y - start.y) * 0.4f))
    val path = Path().apply {
        moveTo(start.x, start.y)
        cubicTo(start.x, start.y + dy, end.x, end.y - dy, end.x, end.y)
    }
    drawPath(path, color, style = Stroke(width = strokeWidth))
}

@Composable
private fun NodeCard(
    node: VisualNode,
    characters: List<VisualCharacter>,
    simpleSummary: Boolean,
    selected: Boolean,
    connectedPorts: Set<String>,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onDragStart: () -> Unit,
    onDragTo: (worldX: Double, worldY: Double) -> Unit,
    onDragEnd: () -> Unit,
    onPortDragStart: (port: String) -> Unit,
    onPortDragBy: (dx: Float, dy: Float) -> Unit,
    onPortDragEnd: () -> Unit,
    onPortDragCancel: () -> Unit,
    onPortLongPress: (port: String) -> Unit,
    onTopDragStart: () -> Unit,
    onTopDragBy: (dx: Float, dy: Float) -> Unit,
    onTopDragEnd: () -> Unit,
    onTopDragCancel: () -> Unit,
) {
    val (container, onContainer) = nodeColors(node.type)
    val borderColor = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.outlineVariant
    // 卡片触控区与端口触控区完全物理隔离：
    // y ∈ [0, nodeHeight) 100% 属于卡片（点选/拖动），端口手柄 44dp 高度全部在卡片底边下方。
    val tapState = rememberUpdatedState(onTap)
    val doubleTapState = rememberUpdatedState(onDoubleTap)
    val dragStartState = rememberUpdatedState(onDragStart)
    val dragToState = rememberUpdatedState(onDragTo)
    val dragEndState = rememberUpdatedState(onDragEnd)
    val nodeState = rememberUpdatedState(node)
    val pxPerDpState = rememberUpdatedState(LocalDensity.current.density)
    val cardGestures = remember(node.id) {
        Modifier
            .pointerInput(node.id) {
                detectTapGestures(
                    onTap = { tapState.value() },
                    onDoubleTap = { doubleTapState.value() },
                )
            }
            .pointerInput(node.id) {
                var accX = 0.0
                var accY = 0.0
                detectDragGestures(
                    onDragStart = {
                        accX = nodeState.value.x.toDouble()
                        accY = nodeState.value.y.toDouble()
                        dragStartState.value()
                    },
                    onDragEnd = { dragEndState.value() },
                    onDragCancel = { dragEndState.value() },
                ) { change, dragAmount ->
                    change.consume()
                    // dragAmount 是已除以 graphicsLayer scale 的局部像素，再除以 pxPerDp 转世界 dp
                    val densityScale = pxPerDpState.value
                    accX += (dragAmount.x / densityScale).toDouble()
                    accY += (dragAmount.y / densityScale).toDouble()
                    dragToState.value(accX, accY)
                }
            }
    }
    val topStartS = rememberUpdatedState(onTopDragStart)
    val topByS = rememberUpdatedState(onTopDragBy)
    val topEndS = rememberUpdatedState(onTopDragEnd)
    val topCancelS = rememberUpdatedState(onTopDragCancel)
    val topExtra = if (node.type != VisualNodeType.START) TOP_PORT_ZONE_DP else 0f
    val topHandleModifier = if (node.type != VisualNodeType.START) {
        Modifier.pointerInput(node.id) {
            detectDragGestures(
                onDragStart = { topStartS.value() },
                onDragEnd = { topEndS.value() },
                onDragCancel = { topCancelS.value() },
            ) { change, dragAmount ->
                change.consume()
                topByS.value(dragAmount.x, dragAmount.y)
            }
        }
    } else Modifier
    Box(modifier = modifier.width(NODE_W.dp).height((nodeHeight(node) + PORT_HANDLE_H + topExtra).dp)) {
        if (node.type != VisualNodeType.START) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(64.dp, TOP_PORT_ZONE_DP.dp)
                    .then(topHandleModifier),
            )
        }
        Box(modifier = Modifier.padding(top = topExtra.dp)) {
        // 输入端口（顶部中心，纯指示；放在卡片 Column 之前，避免遮挡卡片点按/拖动）
        if (node.type != VisualNodeType.START) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-8).dp)
                    .size(16.dp)
                    .clip(roundedShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(2.dp, MaterialTheme.colorScheme.primary, roundedShape(8.dp)),
            )
        }
        // 输出端口：44dp 手柄整体位于卡片下方（top = nodeHeight），圆心画在卡片底边上，
        // 连线锚点 outputPortWorld 也是 y = nodeHeight，两者严格重合且绝不遮挡卡片。
        for (port in outputPorts(node)) {
            val connected = port.port in connectedPorts
            val portNodeId = node.id
            val portKey = port.port
            val portStartS = rememberUpdatedState(onPortDragStart)
            val portByS = rememberUpdatedState(onPortDragBy)
            val portEndS = rememberUpdatedState(onPortDragEnd)
            val portCancelS = rememberUpdatedState(onPortDragCancel)
            val portLongS = rememberUpdatedState(onPortLongPress)
            val portGesture = remember(portNodeId, portKey) {
                Modifier
                    .pointerInput(portNodeId, portKey) {
                        detectDragGestures(
                            onDragStart = { portStartS.value(portKey) },
                            onDragEnd = { portEndS.value() },
                            onDragCancel = { portCancelS.value() },
                        ) { change, dragAmount ->
                            change.consume()
                            portByS.value(dragAmount.x, dragAmount.y)
                        }
                    }
                    .pointerInput(portNodeId, portKey) {
                        detectTapGestures(onLongPress = { portLongS.value(portKey) })
                    }
            }
            Box(
                modifier = Modifier
                    .offset(
                        x = (NODE_W * port.fraction - 24f).dp,
                        y = nodeHeight(node).dp,
                    )
                    .size(48.dp, PORT_HANDLE_H.dp)
                    .then(portGesture),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-8).dp)
                        .size(16.dp)
                        .clip(roundedShape(8.dp))
                        .background(
                            if (connected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface,
                        )
                        .border(2.dp, MaterialTheme.colorScheme.primary, roundedShape(8.dp)),
                )
                if (port.label.isNotEmpty()) {
                    Text(
                        text = port.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .width(NODE_W.dp)
                .height(nodeHeight(node).dp)
                .clip(roundedShape(14.dp))
                .background(container)
                .border(if (selected) 2.5.dp else 1.dp, borderColor, roundedShape(14.dp))
                .then(cardGestures)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = nodeIcon(node.type),
                    contentDescription = null,
                    tint = onContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = nodeTypeLabel(node.type),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = onContainer,
                )
                if (node.title.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = node.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = onContainer.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (simpleSummary) friendlyNodeSummary(node, characters) else nodeSummary(node, characters),
                style = MaterialTheme.typography.bodySmall,
                color = onContainer.copy(alpha = 0.9f),
                maxLines = if (node.type == VisualNodeType.MENU) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (node.type == VisualNodeType.MENU) {
                node.menuChoices.take(6).forEachIndexed { index, choice ->
                    Text(
                        text = "${index + 1}. ${choice.text}" +
                            if (choice.condition.isNotEmpty()) "  [if ${choice.condition}]" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = onContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.height(MENU_CHOICE_H.dp).padding(top = 3.dp),
                    )
                }
            }
        }
    }
        }
}

@Composable
internal fun nodeColors(type: VisualNodeType): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    return when (type) {
        VisualNodeType.START -> scheme.primaryContainer to scheme.onPrimaryContainer
        VisualNodeType.DIALOGUE -> scheme.secondaryContainer to scheme.onSecondaryContainer
        VisualNodeType.NARRATION -> scheme.surfaceContainerHighest to scheme.onSurface
        VisualNodeType.MENU, VisualNodeType.CONDITION -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE ->
            scheme.primaryContainer.copy(alpha = 0.55f) to scheme.onPrimaryContainer
        VisualNodeType.JUMP, VisualNodeType.CALL, VisualNodeType.RETURN ->
            scheme.errorContainer.copy(alpha = 0.6f) to scheme.onErrorContainer
        VisualNodeType.PYTHON, VisualNodeType.COMMENT ->
            scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        VisualNodeType.SCREEN -> scheme.primaryContainer to scheme.onPrimaryContainer
        else -> scheme.surfaceContainerHighest to scheme.onSurface
    }
}

internal fun nodeIcon(type: VisualNodeType): ImageVector = when (type) {
    VisualNodeType.START -> Icons.Filled.PlayArrow
    VisualNodeType.DIALOGUE -> Icons.Filled.ChatBubble
    VisualNodeType.NARRATION -> Icons.Filled.ShortText
    VisualNodeType.MENU -> Icons.Filled.List
    VisualNodeType.JUMP -> Icons.Filled.SubdirectoryArrowRight
    VisualNodeType.CALL -> Icons.Filled.SubdirectoryArrowRight
    VisualNodeType.RETURN -> Icons.Filled.KeyboardReturn
    VisualNodeType.SCENE -> Icons.Filled.Image
    VisualNodeType.SHOW -> Icons.Filled.Visibility
    VisualNodeType.HIDE -> Icons.Filled.VisibilityOff
    VisualNodeType.ASSIGN -> Icons.Filled.Functions
    VisualNodeType.CONDITION -> Icons.Filled.CallSplit
    VisualNodeType.PAUSE -> Icons.Filled.Pause
    VisualNodeType.COMMENT -> Icons.Filled.Comment
    VisualNodeType.PYTHON -> Icons.Filled.Code
    VisualNodeType.SCREEN -> Icons.Filled.Web
}

internal fun nodeTypeLabel(type: VisualNodeType): String = when (type) {
    VisualNodeType.START -> t("开始")
    VisualNodeType.DIALOGUE -> t("对话")
    VisualNodeType.NARRATION -> t("旁白")
    VisualNodeType.MENU -> t("选项")
    VisualNodeType.JUMP -> t("跳转")
    VisualNodeType.CALL -> t("调用")
    VisualNodeType.RETURN -> t("返回")
    VisualNodeType.SCENE -> t("场景")
    VisualNodeType.SHOW -> t("显示")
    VisualNodeType.HIDE -> t("隐藏")
    VisualNodeType.ASSIGN -> t("变量")
    VisualNodeType.CONDITION -> t("条件")
    VisualNodeType.PAUSE -> t("等待")
    VisualNodeType.COMMENT -> t("注释")
    VisualNodeType.PYTHON -> t("代码")
    VisualNodeType.SCREEN -> t("界面 Screen")
}

internal fun nodeSummary(node: VisualNode, characters: List<VisualCharacter>): String = when (node.type) {
    VisualNodeType.START -> t("label 入口")
    VisualNodeType.DIALOGUE -> {
        val speaker = characters.firstOrNull { it.id == node.characterId }?.name
            ?: node.speaker.ifEmpty { t("旁白") }
        "$speaker：${node.text}"
    }
    VisualNodeType.NARRATION, VisualNodeType.COMMENT -> node.text
    VisualNodeType.MENU -> node.menuPrompt.ifEmpty { t("（无提示）") }
    VisualNodeType.JUMP -> "jump ${node.targetLabel}"
    VisualNodeType.CALL -> "call ${node.targetLabel}" +
        ((node.extra["callArgs"] as? String)?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: "")
    VisualNodeType.RETURN -> "return" +
        ((node.extra["returnValue"] as? String)?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: "")
    VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE -> buildString {
        append(node.type.wire).append(' ').append(node.imageName)
        if (node.atPosition.isNotEmpty()) append(" at ").append(node.atPosition)
        if (node.transition.isNotEmpty()) append(" with ").append(node.transition)
    }
    VisualNodeType.ASSIGN -> "\$ ${node.expression} = ${node.valueExpression}"
    VisualNodeType.CONDITION -> "if ${node.expression}"
    VisualNodeType.PAUSE -> "pause ${node.expression}"
    VisualNodeType.PYTHON -> node.text.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
    VisualNodeType.SCREEN -> "${node.screenMode} screen ${node.screenName}"
}



internal fun friendlyNodeSummary(node: VisualNode, characters: List<VisualCharacter>): String = when (node.type) {
    VisualNodeType.START -> "从这里开始"
    VisualNodeType.DIALOGUE -> {
        val speaker = characters.firstOrNull { it.id == node.characterId }?.name
            ?: node.speaker.ifEmpty { "旁白" }
        "$speaker：${node.text}"
    }
    VisualNodeType.NARRATION, VisualNodeType.COMMENT -> node.text
    VisualNodeType.MENU -> (node.menuPrompt.ifBlank { "选择一项" }) + "（${node.menuChoices.size} 项）"
    VisualNodeType.JUMP -> "跳到 ${node.targetLabel}"
    VisualNodeType.RETURN -> "本段结束"
    VisualNodeType.SCENE -> "背景：" + node.imageName + when (node.transition) {
        "dissolve" -> "（淡入淡出）"
        "fade" -> "（渐黑）"
        else -> ""
    }
    VisualNodeType.SHOW -> "立绘：${node.imageName} · " + when (node.atPosition) {
        "left" -> "左边"
        "right" -> "右边"
        else -> "中间"
    }
    VisualNodeType.HIDE -> "隐藏立绘：" + node.imageName
    VisualNodeType.PAUSE -> "等待 ${node.expression} 秒"
    VisualNodeType.SCREEN -> when (node.screenMode) {
        "show" -> "显示界面：${node.screenName}"
        "hide" -> "关闭界面：${node.screenName}"
        else -> "打开界面：${node.screenName}"
    }
    else -> nodeSummary(node, characters)
}
