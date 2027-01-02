package com.renpy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.renpy.mobile.ui.theme.IdeShapes
import com.renpy.mobile.i18n.t
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue

/**
 * 顶部工具栏（Expressive）：
 * - 左：项目树开关
 * - 右：手册 / 可视化编辑器 / 扳手（弹出快捷菜单：查找替换/跳行/手册/字号）/ 保存 / 运行（无背景 CTA）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppToolbar(
    drawerOpen: Boolean,
    onToggleDrawer: () -> Unit,
    quickToolsOpen: Boolean = false,
    onToggleQuickTools: () -> Unit = {},
        onOpenVisualEditor: () -> Unit = {},
    onOpenManual: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onOpenFind: () -> Unit = {},
    onOpenGoToLine: () -> Unit = {},
    onZoomIn: () -> Unit = {},
    onZoomOut: () -> Unit = {},
    onResetFont: () -> Unit = {},
    onRun: () -> Unit = {},
    onCancelCompile: () -> Unit = {},
    compiling: Boolean = false,
    onBuild: () -> Unit = {},
    building: Boolean = false,
    onSave: () -> Unit = {},
) {
    val wrenchBg by animateColorAsState(
        targetValue = if (quickToolsOpen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        animationSpec = tween(200), label = "wrenchBg",
    )
    val runBg by animateColorAsState(
        targetValue = if (compiling) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primary,
        animationSpec = tween(200), label = "runCapsuleBg",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 左侧独立胶囊：侧栏开关
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shadowElevation = 2.dp,
                tonalElevation = 0.dp,
            ) {
                IconButton(onClick = onToggleDrawer, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (drawerOpen) Icons.AutoMirrored.Filled.MenuOpen else Icons.Filled.Menu,
                        contentDescription = t("项目树"),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            // 右侧工具胶囊组：内嵌「运行/停止」主色胶囊按钮
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shadowElevation = 2.dp,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconButton(onClick = onOpenManual, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.MenuBook, contentDescription = t("手册"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = onOpenVisualEditor, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.AccountTree, contentDescription = t("可视化编辑器"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                    Box {
                        IconButton(onClick = onToggleQuickTools, modifier = Modifier.size(34.dp)) {
                            Box(
                                modifier = Modifier.size(30.dp).clip(CircleShape).background(wrenchBg),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Build,
                                    contentDescription = if (quickToolsOpen) t("收起快捷栏") else t("展开快捷栏"),
                                    tint = if (quickToolsOpen) MaterialTheme.colorScheme.onSecondaryContainer
                                           else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        QuickToolsMenu(
                            expanded = quickToolsOpen,
                            onDismiss = onToggleQuickTools,
                            onZoomIn = onZoomIn,
                            onZoomOut = onZoomOut,
                            onResetFont = onResetFont,
                            onOpenExtensions = onOpenExtensions,
                            onOpenFind = onOpenFind,
                            onOpenGoToLine = onOpenGoToLine,
                        )
                    }
                    IconButton(onClick = onBuild, enabled = !building && !compiling, modifier = Modifier.size(34.dp)) {
                        if (building) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp), strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(Icons.Filled.Android, contentDescription = t("打包 APK"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                        }
                    }
                    IconButton(onClick = onSave, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Filled.Save, contentDescription = t("保存"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = runBg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { if (compiling) onCancelCompile() else onRun() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Crossfade(targetState = compiling, label = "runIcon") { isComp ->
                                if (isComp) {
                                    Icon(Icons.Filled.Stop, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(14.dp))
                                } else {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(15.dp))
                                }
                            }
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = if (compiling) t("停止") else t("运行"),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (compiling) MaterialTheme.colorScheme.onErrorContainer
                                        else MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
    }
}

/** 扳手锚定的竖向快捷菜单：手册、扩展、真实查找替换 / 跳行 / 字号缩放。 */
@Composable
private fun QuickToolsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onResetFont: () -> Unit,
    onOpenExtensions: () -> Unit = {},
    onOpenFind: () -> Unit = {},
    onOpenGoToLine: () -> Unit = {},
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        // 命令面板圆角对齐 M3 CornerMedium token（shape 为 DropdownMenu 稳定参数）
        shape = IdeShapes.Medium,
    ) {
        DropdownMenuItem(
            text = { Text(t("Ren’Py 扩展")) },
            leadingIcon = { Icon(Icons.Filled.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onOpenExtensions(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
        DropdownMenuItem(
            text = { Text(t("查找 / 替换")) },
            leadingIcon = { Icon(Icons.Filled.FindInPage, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onOpenFind(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
        DropdownMenuItem(
            text = { Text(t("跳转到行")) },
            leadingIcon = { Icon(Icons.Filled.Numbers, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onOpenGoToLine(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Spacer(Modifier.height(6.dp))
        DropdownMenuItem(
            text = { Text(t("放大字号")) },
            leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onZoomIn(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
        DropdownMenuItem(
            text = { Text(t("缩小字号")) },
            leadingIcon = { Icon(Icons.Filled.Remove, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onZoomOut(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
        DropdownMenuItem(
            text = { Text(t("重置字号")) },
            leadingIcon = { Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = { onResetFont(); onDismiss() },
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}
