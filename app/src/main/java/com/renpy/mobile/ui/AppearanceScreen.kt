package com.renpy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 外观设置页：把原先散落在设置页里的「外观」「个性化」两个分区，以及「环境与组件」里的
 * 编辑器布局合并到一处，并新增圆润度 / 动效开关 / 动效速度 / 编辑器默认字号。
 *
 * 所有改动都通过回调写回 MainActivity 的 SharedPreferences， lux 全局主题层读取，
 * 无需页面自己持有状态。顶部预览卡直接用当前 MaterialTheme token，随任一选项实时变化。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    fontSize: FontSize,
    onFontSizeChange: (FontSize) -> Unit,
    palette: AppPalette,
    onPaletteChange: (AppPalette) -> Unit,
    editorLayout: EditorLayout,
    onEditorLayoutChange: (EditorLayout) -> Unit,
    cornerStyle: CornerStyle,
    onCornerStyleChange: (CornerStyle) -> Unit,
    motionLevel: MotionLevel,
    onMotionLevelChange: (MotionLevel) -> Unit,
    motionSpeed: MotionSpeed,
    onMotionSpeedChange: (MotionSpeed) -> Unit,
    editorFontSize: EditorFontSize,
    onEditorFontSizeChange: (EditorFontSize) -> Unit,
    onBack: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(t("外观"), style = MaterialTheme.typography.headlineMediumEmphasized) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        ) {
                // ── 实时预览卡：直接用当前主题 token，任一选项改变都会实时反映 ──
                AppearancePreview()

                Spacer(Modifier.height(20.dp))

                // ── 主题模式 ──
                AppearanceGroup(title = t("主题模式"), delayBase = 0) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            val icon = when (mode) {
                                ThemeMode.SYSTEM -> Icons.Filled.Smartphone
                                ThemeMode.LIGHT -> Icons.Filled.LightMode
                                ThemeMode.DARK -> Icons.Filled.Nightlight
                            }
                            ThemePill(
                                icon = icon,
                                label = mode.label(),
                                selected = themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 50,
                            )
                            if (index < ThemeMode.entries.size - 1) Spacer(Modifier.width(10.dp))
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── 字体大小 ──
                AppearanceGroup(title = t("字体大小"), delayBase = 40) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        FontSize.entries.forEachIndexed { index, size ->
                            ChoicePill(
                                label = size.label(),
                                selected = fontSize == size,
                                onClick = { onFontSizeChange(size) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < FontSize.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── 主题配色 ──
                AppearanceGroup(title = t("主题配色"), delayBase = 80) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        AppPalette.entries.forEachIndexed { index, item ->
                            PaletteChoice(
                                palette = item,
                                selected = palette == item,
                                onClick = { onPaletteChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < AppPalette.entries.size - 1) Spacer(Modifier.width(6.dp))
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── 界面圆润度 ──
                AppearanceGroup(title = t("界面圆润度"), delayBase = 120) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        CornerStyle.entries.forEachIndexed { index, item ->
                            ChoicePill(
                                label = item.label(),
                                selected = cornerStyle == item,
                                onClick = { onCornerStyleChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < CornerStyle.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── 动效开关 ──
                AppearanceGroup(title = t("动效"), delayBase = 160) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        MotionLevel.entries.forEachIndexed { index, item ->
                            ChoicePill(
                                label = item.label(),
                                selected = motionLevel == item,
                                onClick = { onMotionLevelChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < MotionLevel.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        motionLevel.desc(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ── 动效速度（减少动效时仍显示，但不生效）──
                AppearanceGroup(title = t("动效速度"), delayBase = 200) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        MotionSpeed.entries.forEachIndexed { index, item ->
                            ChoicePill(
                                label = item.label(),
                                selected = motionSpeed == item,
                                onClick = { onMotionSpeedChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < MotionSpeed.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                    if (motionLevel == MotionLevel.REDUCED) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t("减少动效已开启，速度设置暂不生效"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── 编辑器默认字号 ──
                AppearanceGroup(title = t("编辑器默认字号"), delayBase = 240) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        EditorFontSize.entries.forEachIndexed { index, item ->
                            ChoicePill(
                                label = item.label(),
                                selected = editorFontSize == item,
                                onClick = { onEditorFontSizeChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < EditorFontSize.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("新建编辑器时的初始字号，仍可用双指捏合临时调整"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ── 编辑器布局 ──
                AppearanceGroup(title = t("编辑器布局"), delayBase = 280) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        EditorLayout.entries.forEachIndexed { index, item ->
                            ChoicePill(
                                label = item.label(),
                                selected = editorLayout == item,
                                onClick = { onEditorLayoutChange(item) },
                                modifier = Modifier.weight(1f),
                                delayMs = index * 40,
                            )
                            if (index < EditorLayout.entries.size - 1) Spacer(Modifier.width(8.dp))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        editorLayout.desc(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
}

/** 外观页里的分组卡片。 */
@Composable
private fun AppearanceGroup(
    title: String,
    delayBase: Int,
    content: @Composable () -> Unit,
) {
    EnterBox(delayMs = delayBase) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = roundedShape(28.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}

/**
 * 实时预览卡：色块 + 不同字号文本，全部读当前 MaterialTheme token。
 * 配色变 → 色块/文字色变；字号变 → 文字大小变（Density.fontScale 全局缩放）；
 * 圆润度变 → 卡片圆角变。三者都真实可见。
 */
@Composable
private fun AppearancePreview() {
    EnterBox(delayMs = 0) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = roundedShape(28.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    t("外观预览"),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t("Ren'PyndIDE · 所见即所得"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.secondary,
                        MaterialTheme.colorScheme.tertiary,
                        MaterialTheme.colorScheme.error,
                    ).forEach { c ->
                        Spacer(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(c)
                                .border(2.dp, MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.15f), CircleShape),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
    }
}
