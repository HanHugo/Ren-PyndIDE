package com.renpy.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.renpy.mobile.model.LogEntry
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.IdeSemanticColors
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 底部构建日志悬浮条：
 * - 宽度、圆角共用同一个无过冲（NoBouncy）0..1 形变进度插值，宽度始终夹在 [minW, fullW]，绝不产生负约束崩溃；
 * - 展开区内部只有一个 Column 根节点，进度/操作按钮行/日志列表垂直排布，绝不重叠；
 * - 编译期间列表本身不做逐帧尺寸动画，仅用户点击/滑动触发展开收起过渡。
 */
@Composable
fun LogPanel(
    logs: List<LogEntry>,
    modifier: Modifier = Modifier,
    compiling: Boolean = false,
    compileDone: Int = 0,
    compileTotal: Int = 0,
    compileFile: String = "",
    compilePhase: String = "",
    onClear: () -> Unit = {},
    onLocate: (LogEntry) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    val spatial: FiniteAnimationSpec<IntSize> = MaterialTheme.motionScheme.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultEffectsSpec()
    // 形变进度统一驱动宽度与圆角：NoBouncy 弹簧保证数值平滑无回弹越界
    val morph by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "logMorph",
    )
    val safeMorph = morph.coerceIn(0f, 1f)
    val arrowRot by animateFloatAsState(
        targetValue = if (expanded) 0f else 180f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "logArrowRot",
    )

    val errors = logs.count { it.level == LogLevel.ERROR }
    val warnings = logs.count { it.level == LogLevel.WARNING }
    val buildOk = !compiling && errors == 0
    val buildLabel = if (compiling) t("构建中…") else if (buildOk) t("构建成功") else t("构建失败")
    val statusColor = when {
        compiling -> MaterialTheme.colorScheme.primary
        buildOk -> IdeSemanticColors.success
        else -> MaterialTheme.colorScheme.error
    }

    val pillBg = Color(0xFFFFFFFF)
    val pillText = Color(0xFF181A1F)
    val pillSub = Color(0xFF5B6270)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 14.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val fullW = maxWidth
        val minW = 208.dp.coerceAtMost(fullW)
        val barWidth = (minW + (fullW - minW) * safeMorph).coerceIn(minW, fullW)
        val corner = 100.dp + (22.dp - 100.dp) * safeMorph

        Surface(
            modifier = Modifier.width(barWidth),
            shape = RoundedCornerShape(corner),
            color = pillBg,
            shadowElevation = 12.dp,
            tonalElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ── 胶囊标题行：点击切换展开/收起，支持上下滑手势 ──
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount < -8f) expanded = true
                                else if (dragAmount > 8f) expanded = false
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                    Spacer(Modifier.width(9.dp))
                    Text(
                        buildLabel,
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        color = pillText,
                        maxLines = 1,
                    )
                    if (errors > 0 || warnings > 0) {
                        Spacer(Modifier.width(8.dp))
                        if (errors > 0) {
                            Text("$errors 错", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1)
                        }
                        if (errors > 0 && warnings > 0) Spacer(Modifier.width(4.dp))
                        if (warnings > 0) {
                            Text("$warnings 警", style = MaterialTheme.typography.labelSmall, color = IdeSemanticColors.warning, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(6.dp))
                    if (compiling && !expanded) {
                        LinearProgressIndicator(
                            progress = { if (compileTotal > 0) (compileDone.toFloat() / compileTotal).coerceIn(0f, 1f) else 0.3f },
                            modifier = Modifier.width(36.dp).height(3.dp).clip(RoundedCornerShape(50)),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color(0xFFE6E8EC),
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Text("${logs.size} 条", style = MaterialTheme.typography.labelSmall, color = pillSub, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                    }
                    Icon(
                        Icons.Filled.ExpandLess,
                        contentDescription = if (expanded) t("收起日志") else t("展开日志"),
                        tint = pillSub,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = arrowRot },
                    )
                }

                // ── 展开内容：严格一个 Column 子节点 ──
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(animationSpec = spatial) + fadeIn(animationSpec = effects),
                    exit = shrinkVertically(animationSpec = spatial) + fadeOut(animationSpec = effects),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (compiling) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = compilePhase.ifBlank { t("编译中…") },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = pillSub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (compileTotal > 0) "${compileDone}/${compileTotal} · ${compileDone * 100 / compileTotal}%" else t("准备中…"),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                                if (compileFile.isNotBlank()) {
                                    Text(
                                        text = compileFile,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = pillSub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp),
                                    )
                                }
                                val progress = if (compileTotal > 0) (compileDone.toFloat() / compileTotal).coerceIn(0f, 1f) else 0f
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = Color(0xFFE6E8EC),
                                )
                            }
                        }

                        // 操作行：左复制/清空按钮，右收起提示；与下方日志列表严格分行
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = {
                                    val text = logs.joinToString("\n") { "[${it.time}] ${it.message}" }
                                    clipboard.setText(AnnotatedString(text))
                                },
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    Icons.Filled.ContentCopy, contentDescription = t("复制全部日志"),
                                    modifier = Modifier.size(17.dp), tint = pillSub,
                                )
                            }
                            IconButton(onClick = onClear, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    Icons.Filled.DeleteSweep, contentDescription = t("清空日志"),
                                    modifier = Modifier.size(17.dp), tint = pillSub,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                t("下滑收起"),
                                style = MaterialTheme.typography.labelSmall,
                                color = pillSub,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                        ) {
                            items(count = logs.size) { idx -> LogRow(logs[idx], onLocate) }
                            item { Spacer(Modifier.height(6.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** 单条日志：ERROR 用等宽块 + 浅红底 + 图标，可点击跳转；其他级别用紧凑行。 */
@Composable
private fun LogRow(log: LogEntry, onLocate: (LogEntry) -> Unit) {
    if (log.level == LogLevel.ERROR) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .clip(roundedShape(8.dp))
                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.08f))
                .then(if (log.hasLocation) Modifier.clickable { onLocate(log) } else Modifier)
                .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Error, contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    log.time,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (log.hasLocation) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${log.file.substringAfterLast('/')}:${log.line}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                log.message,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.error,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                logIcon(log.level), contentDescription = null,
                tint = logColor(log.level),
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                log.time,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                log.message,
                fontSize = 12.sp,
                color = if (log.level == LogLevel.INFO) MaterialTheme.colorScheme.onSurface else logColor(log.level),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CountBadge(count: Int, label: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$count", style = MaterialTheme.typography.labelSmall, color = color)
        Spacer(Modifier.width(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun logIcon(level: LogLevel): ImageVector = when (level) {
    LogLevel.INFO -> Icons.Filled.Info
    LogLevel.WARNING -> Icons.Filled.Warning
    LogLevel.ERROR -> Icons.Filled.Error
    LogLevel.SUCCESS -> Icons.Filled.TaskAlt
}

@Composable
private fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    LogLevel.WARNING -> IdeSemanticColors.warning
    LogLevel.ERROR -> MaterialTheme.colorScheme.error
    LogLevel.SUCCESS -> IdeSemanticColors.success
}
