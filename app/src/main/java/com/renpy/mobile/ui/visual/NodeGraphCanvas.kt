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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
internal const val NODE_H = 88f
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
    onMoveNode: (nodeId: String, worldX: Double, worldY: Double) -> Unit,
    onConnect: (fromNodeId: String, port: String, toNodeId: String) -> Unit,
    onOpenInspector: (String) -> Unit,
    onViewportCenterChanged: (worldX: Double, worldY: Double) -> Unit,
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
            .coerceIn(MIN_SCALE, 1.0f)
        scale = fitScale
        pan = Offset(
            (canvasSize.width - (maxX - minX) * fitScale * pxPerDp) / 2f - minX * fitScale * pxPerDp,
            (canvasSize.height - (maxY - minY) * fitScale * pxPerDp) / 2f - minY * fitScale * pxPerDp,
        )
        reportCenter()
    }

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
                    detectTapGestures(onTap = { onSelectNode(null) })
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
            // 边：竖向贝塞尔，控制点沿 y 方向，分支/汇合走向一目了然
            for (edge in graph.edges) {
                val from = graph.nodeById(edge.fromNodeId) ?: continue
                val to = graph.nodeById(edge.toNodeId) ?: continue
                val start = worldToScreen(outputPortWorld(from, edge.port))
                val end = worldToScreen(inputPortWorld(to))
                val highlighted = edge.fromNodeId == selectedNodeId || edge.toNodeId == selectedNodeId
                val color = when {
                    highlighted -> edgeSelectedColor
                    edge.port.startsWith("choice:") || edge.port == VisualEdge.PORT_TRUE -> choiceColor
                    edge.port == VisualEdge.PORT_FALSE -> falseColor
                    else -> edgeColor
                }
                drawBezier(start, end, color, if (highlighted) 3.5f else 2f)
                drawCircle(color, radius = 4f, center = end)
            }
            // 连线拖拽中的临时线
            val fromId = linkingFrom
            if (fromId != null) {
                graph.nodeById(fromId)?.let { from ->
                    drawBezier(
                        worldToScreen(outputPortWorld(from, linkingPort)),
                        worldToScreen(linkingWorld),
                        edgeSelectedColor, 3f,
                    )
                    drawCircle(edgeSelectedColor, radius = 6f, center = worldToScreen(linkingWorld))
                }
            }
        }

        // 节点卡片层
        for (node in graph.nodes) {
            val screenPos = worldToScreen(Offset(node.x.toFloat(), node.y.toFloat()))
            NodeCard(
                node = node,
                characters = characters,
                selected = node.id == selectedNodeId,
                connectedPorts = graph.edges.filter { it.fromNodeId == node.id }.map { it.port }.toSet(),
                modifier = Modifier
                    .offset { IntOffset(screenPos.x.roundToInt(), screenPos.y.roundToInt()) }
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale
                        transformOrigin = TransformOrigin(0f, 0f)
                    },
                onTap = { onSelectNode(node.id) },
                onDoubleTap = { onSelectNode(node.id); onOpenInspector(node.id) },
                onDragBy = { dx, dy ->
                    // dragAmount 是卡片局部像素（已含 1/scale 局部变换），除以 pxPerDp 即得世界 dp
                    onSelectNode(node.id)
                    onMoveNode(node.id, node.x + dx / pxPerDp, node.y + dy / pxPerDp)
                },
                onPortDragStart = { port ->
                    linkingFrom = node.id
                    linkingPort = port
                    linkingWorld = outputPortWorld(node, port)
                },
                onPortDragBy = { dx, dy ->
                    linkingWorld += Offset(dx / pxPerDp, dy / pxPerDp)
                },
                onPortDragEnd = {
                    val target = graph.nodes.lastOrNull { candidate ->
                        candidate.id != node.id &&
                            candidate.type != VisualNodeType.START &&
                            linkingWorld.x in candidate.x.toFloat()..(candidate.x.toFloat() + NODE_W) &&
                            linkingWorld.y in candidate.y.toFloat()..(candidate.y.toFloat() + nodeHeight(candidate))
                    }
                    if (target != null) onConnect(node.id, linkingPort, target.id)
                    linkingFrom = null
                },
                onPortDragCancel = { linkingFrom = null },
            )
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
    val dy = maxOf(48f, kotlin.math.abs(end.y - start.y) / 2f)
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
    selected: Boolean,
    connectedPorts: Set<String>,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onDragBy: (dx: Float, dy: Float) -> Unit,
    onPortDragStart: (port: String) -> Unit,
    onPortDragBy: (dx: Float, dy: Float) -> Unit,
    onPortDragEnd: () -> Unit,
    onPortDragCancel: () -> Unit,
) {
    val (container, onContainer) = nodeColors(node.type)
    val borderColor = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.outlineVariant
    // 外层底部多留 24dp 给端口 48dp 命中框下半部分，避免超出父布局边界被裁掉触控
    Box(modifier = modifier.width(NODE_W.dp).height((nodeHeight(node) + 24f).dp)) {
        // 输入端口（顶部中心，纯指示；放在卡片 Column 之前，避免遮挡卡片点按/拖动）
        if (node.type != VisualNodeType.START) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = (-7).dp)
                    .size(14.dp)
                    .clip(roundedShape(7.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(2.dp, MaterialTheme.colorScheme.outline, roundedShape(7.dp)),
            )
        }
        // 输出端口：圆心固定在卡片底边 nodeHeight 处，与 outputPortWorld/连线起点严格对齐；
        // 放在 Column 下层，卡片区域内的触摸优先给卡片，卡片下方露出部分负责拖出连线。
        for (port in outputPorts(node)) {
            val connected = port.port in connectedPorts
            Box(
                modifier = Modifier
                    .offset(
                        x = (NODE_W * port.fraction - 24f).dp,
                        y = (nodeHeight(node) - 24f).dp,
                    )
                    .size(48.dp)
                    .pointerInput(node.id, port.port) {
                        detectDragGestures(
                            onDragStart = { onPortDragStart(port.port) },
                            onDragEnd = { onPortDragEnd() },
                            onDragCancel = { onPortDragCancel() },
                        ) { change, dragAmount ->
                            change.consume()
                            onPortDragBy(dragAmount.x, dragAmount.y)
                        }
                    },
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(14.dp)
                        .clip(roundedShape(7.dp))
                        .background(
                            if (connected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface,
                        )
                        .border(2.dp, MaterialTheme.colorScheme.primary, roundedShape(7.dp)),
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
                .pointerInput(node.id) {
                    detectTapGestures(onTap = { onTap() }, onDoubleTap = { onDoubleTap() })
                }
                .pointerInput(node.id) {
                    detectDragGestures(
                        onDragStart = { onTap() },
                    ) { change, dragAmount ->
                        change.consume()
                        onDragBy(dragAmount.x, dragAmount.y)
                    }
                }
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
                text = nodeSummary(node, characters),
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
        // 端口占位标记（移动位置，稍后统一放到卡片下层绘制）
    }
}

@Composable
private fun nodeColors(type: VisualNodeType): Pair<Color, Color> {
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
}
