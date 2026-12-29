package com.renpy.mobile.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t

/** 全局顶栏/工具行「预览」回调：由 AppNav 注入，编译当前项目并启动 :game 预览进程。 */
val LocalGlobalPreview = staticCompositionLocalOf<(() -> Unit)?> { null }

/** 重选当前已激活的底部导航目的地时递增；页面监听后滚回顶部。 */
val LocalReselectTick = staticCompositionLocalOf { 0 }

private data class GlobalDest(
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
)

/**
 * 全局底部导航（M3 Expressive / material-3-expressive skill）：
 * - 5 个平级固定目的地：项目 / 编辑 / 扩展 / 打包 / 设置（1–2 词标签全部显示）
 * - 激活用实心图标、未激活用描边图标；pill 指示器由 M3 1.5 NavigationBar 默认单轴展开
 * - 不做横滑切主页；切换保留页面可保存状态；重选当前项滚回顶部；FAB 放在其上方
 */
@Composable
fun IdeGlobalNavBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dests = listOf(
        GlobalDest(t("项目"), Icons.Filled.Folder, Icons.Outlined.Folder),
        GlobalDest(t("编辑"), Icons.Filled.Edit, Icons.Outlined.Edit),
        GlobalDest(t("扩展"), Icons.Filled.Extension, Icons.Outlined.Extension),
        GlobalDest(t("打包"), Icons.Filled.Build, Icons.Outlined.Build),
        GlobalDest(t("设置"), Icons.Filled.Settings, Icons.Outlined.Settings),
    )
    NavigationBar(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 0.dp,
    ) {
        dests.forEachIndexed { index, d ->
            val selected = index == selectedIndex
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(index) },
                icon = {
                    Icon(
                        imageVector = if (selected) d.activeIcon else d.inactiveIcon,
                        contentDescription = d.label,
                    )
                },
                label = { Text(d.label, maxLines = 1) },
                alwaysShowLabel = true,
            )
        }
    }
}

/** 首页顶部工具行的紧凑「预览」按钮（Tonal 次主操作，不与页面唯一 Filled 主按钮冲突）。 */
@Composable
fun GlobalPreviewButton(modifier: Modifier = Modifier) {
    val onPreview = LocalGlobalPreview.current ?: return
    FilledTonalButton(
        onClick = onPreview,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(4.dp))
        Text(t("预览"), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** TopAppBar actions 里的「全局预览」入口。 */
@Composable
fun GlobalPreviewNavAction() {
    val onPreview = LocalGlobalPreview.current ?: return
    IconButton(onClick = onPreview, modifier = Modifier.size(48.dp)) {
        Icon(
            Icons.Filled.PlayArrow,
            contentDescription = t("全局预览"),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}
