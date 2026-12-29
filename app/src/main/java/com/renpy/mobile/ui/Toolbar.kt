package com.renpy.mobile.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t

/**
 * 编辑器 v2 圆角顶舱：全部核心动作带明确文字标签、可横向滑动，不再藏一排含义模糊的裸图标。
 * 包含：返回、文件抽屉（窄屏）、AI 独立页入口（带文字胶囊）、保存、运行/停止、查找、跳行、布局助手、手册/扩展。
 */
@Composable
fun AppToolbar(
    projectName: String,
    dirtyCount: Int = 0,
    compiling: Boolean = false,
    showDrawerButton: Boolean = true,
    onToggleDrawer: () -> Unit = {},
    onBack: () -> Unit = {},
    onToggleAi: () -> Unit = {},
    onSave: () -> Unit = {},
    onRun: () -> Unit = {},
    onCancelCompile: () -> Unit = {},
    onFind: () -> Unit = {},
    onGoTo: () -> Unit = {},
    onLayoutAssistant: () -> Unit = {},
    onOpenManual: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onBuild: () -> Unit = {},
) {
    Surface(
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.ArrowBack, t("退出编辑器"), Modifier.size(20.dp))
            }
            if (showDrawerButton) {
                IconButton(onClick = onToggleDrawer, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Menu, t("项目文件树"), Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(2.dp))

            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // AI 独立界面入口：高亮主色胶囊，明确文字标签
                Button(
                    onClick = onToggleAi,
                    shape = CircleShape,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Icon(Icons.Filled.AutoAwesome, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(t("AI 助手"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }

                FilledTonalButton(
                    onClick = onSave,
                    shape = CircleShape,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Icon(Icons.Filled.Save, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (dirtyCount > 0) t("保存 ($dirtyCount)") else t("保存"), style = MaterialTheme.typography.labelLarge)
                }

                if (compiling) {
                    Button(
                        onClick = onCancelCompile,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer),
                        shape = CircleShape,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(40.dp),
                    ) {
                        Icon(Icons.Filled.Stop, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(t("停止编译"), style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Button(
                        onClick = onRun,
                        shape = CircleShape,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(40.dp),
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(t("运行"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }

                CockpitTextChip(t("查找"), onFind, leading = {
                    Icon(Icons.Filled.Search, null, Modifier.size(14.dp))
                })
                CockpitTextChip(t("跳行"), onGoTo)
                CockpitTextChip(t("布局"), onLayoutAssistant)
                CockpitTextChip(t("打包"), onBuild)
                CockpitTextChip(t("扩展"), onOpenExtensions)
                CockpitTextChip(t("手册"), onOpenManual)
            }
        }
    }
}

@Composable
private fun CockpitTextChip(label: String, onClick: () -> Unit, leading: (@Composable () -> Unit)? = null) {
    TextButton(
        onClick = onClick,
        shape = CircleShape,
        modifier = Modifier.height(40.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(4.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
