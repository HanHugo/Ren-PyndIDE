package com.renpy.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape
import java.io.File
import java.io.FileOutputStream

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

                Spacer(Modifier.height(16.dp))

                // ── 调试器外观（悬浮球 + 面板）──
                DebuggerAppearanceGroup(delayBase = 320)
            }
        }
}

/**
 * 调试器外观分组：悬浮球图标 / 面板背景 / 不透明度 / 悬浮球大小 /
 * 闲置隐藏时间 / 面板字号 / 跟随应用配色。
 * 直接读写 DebuggerPrefs（共享 SP），:game 进程下次启动预览即生效。
 * 图标与背景支持从相册选图，复制到应用私有目录后按路径加载。
 */
@Composable
private fun DebuggerAppearanceGroup(delayBase: Int) {
    val ctx = LocalContext.current
    var icon by remember { mutableStateOf(DebuggerPrefs.fabIcon(ctx)) }
    var bg by remember { mutableStateOf(DebuggerPrefs.panelBg(ctx)) }
    var alpha by remember { mutableStateOf(DebuggerPrefs.bgAlpha(ctx)) }
    var size by remember { mutableStateOf(DebuggerPrefs.fabSize(ctx)) }
    var hide by remember { mutableStateOf(DebuggerPrefs.idleHide(ctx)) }
    var font by remember { mutableStateOf(DebuggerPrefs.fontScale(ctx)) }
    var panelSize by remember { mutableStateOf(DebuggerPrefs.panelSize(ctx)) }
    var follow by remember { mutableStateOf(DebuggerPrefs.followTheme(ctx)) }
    var iconPath by remember { mutableStateOf(DebuggerPrefs.iconPath(ctx)) }
    var bgPath by remember { mutableStateOf(DebuggerPrefs.bgPath(ctx)) }
    var collapseIconPath by remember { mutableStateOf(DebuggerPrefs.collapseIconPath(ctx)) }

    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = copyToPrivate(ctx, uri, "debugger_fab_icon.png")
            if (p != null) {
                iconPath = p
                DebuggerPrefs.setIconPath(ctx, p)
                icon = DbgFabIcon.CUSTOM
                DebuggerPrefs.setFabIcon(ctx, DbgFabIcon.CUSTOM)
            }
        }
    }
    val pickBg = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = copyToPrivate(ctx, uri, "debugger_panel_bg.png")
            if (p != null) {
                bgPath = p
                DebuggerPrefs.setBgPath(ctx, p)
                bg = DbgPanelBg.IMAGE
                DebuggerPrefs.setPanelBg(ctx, DbgPanelBg.IMAGE)
            }
        }
    }
    val pickCollapse = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = copyToPrivate(ctx, uri, "debugger_collapse_icon.png")
            if (p != null) {
                collapseIconPath = p
                DebuggerPrefs.setCollapseIconPath(ctx, p)
            }
        }
    }

    AppearanceGroup(title = t("调试器外观"), delayBase = delayBase) {
        Text(
            t("以下只影响「游戏预览」里的调试面板和悬浮球，不影响软件主界面。改完启动一次预览生效。"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 10.dp),
        )

        // 收起按钮图标（竖栏最上方，点它收起面板）
        DbgSetting(
            title = t("收起面板的图标"),
            desc = t("调试面板左上角那个图标，点一下就收起面板。默认是软件的图标。"),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedButton(
                    onClick = { pickCollapse.launch("image/*") },
                    modifier = Modifier.weight(1f),
                ) { Text(if (collapseIconPath.isNotEmpty()) t("更换图片") else t("选一张图片")) }
                if (collapseIconPath.isNotEmpty()) {
                    androidx.compose.material3.TextButton(onClick = {
                        collapseIconPath = ""
                        DebuggerPrefs.setCollapseIconPath(ctx, "")
                    }) { Text(t("恢复默认图标")) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        // 悬浮球图标
        DbgSetting(
            title = t("悬浮球的图案"),
            desc = t("游戏画面上那个能拖动的小圆球，上面显示什么图案。"),
        ) {
            DbgPills(DbgFabIcon.entries, icon, { it.label() }) { icon = it; DebuggerPrefs.setFabIcon(ctx, it) }
            Text(
                if (iconPath.isNotEmpty()) t("已设置自定义图案（点此更换）")
                else t("选「自定义」后点此从相册挑一张图"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { pickIcon.launch("image/*") }
                    .padding(vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(12.dp))

        // 面板背景
        DbgSetting(
            title = t("面板背景"),
            desc = t("调试面板用什么打底：纯色、磨砂玻璃、渐变，或你自己选一张图片。"),
        ) {
            DbgPills(DbgPanelBg.entries, bg, { it.label() }) { bg = it; DebuggerPrefs.setPanelBg(ctx, it) }
            if (bg == DbgPanelBg.IMAGE) {
                Text(
                    if (bgPath.isNotEmpty()) t("点此更换背景图片") else t("点此从相册选择背景图片"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { pickBg.launch("image/*") }
                        .padding(vertical = 6.dp),
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        // 背景不透明度
        DbgSetting(
            title = t("背景透明度"),
            desc = t("面板底色有多透。数字越小越透明，越能看见后面的游戏画面。当前 $alpha%"),
        ) {
            androidx.compose.material3.Slider(
                value = alpha.toFloat(),
                onValueChange = { alpha = it.toInt() },
                onValueChangeFinished = { DebuggerPrefs.setBgAlpha(ctx, alpha) },
                valueRange = 20f..100f,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(12.dp))

        // 悬浮球大小
        DbgSetting(
            title = t("悬浮球大小"),
            desc = t("游戏画面上那个小圆球的直径。"),
        ) {
            DbgPills(DbgFabSize.entries, size, { it.label() }) { size = it; DebuggerPrefs.setFabSize(ctx, it) }
        }
        Spacer(Modifier.height(12.dp))

        // 闲置自动隐藏
        DbgSetting(
            title = t("多久自动隐藏悬浮球"),
            desc = t("不碰它一段时间后，悬浮球会自动贴到屏幕边缘变淡，挡画面更少。"),
        ) {
            DbgPills(DbgIdleHide.entries, hide, { it.label() }) { hide = it; DebuggerPrefs.setIdleHide(ctx, it) }
        }
        Spacer(Modifier.height(12.dp))

        // 面板字号
        DbgSetting(
            title = t("面板里的字号"),
            desc = t("调试面板内文字的大小。"),
        ) {
            DbgPills(DbgFontScale.entries, font, { it.label() }) { font = it; DebuggerPrefs.setFontScale(ctx, it) }
        }
        Spacer(Modifier.height(12.dp))

        // 面板大小
        DbgSetting(
            title = t("面板大小"),
            desc = t("调试面板占屏幕多少。横屏时标准档会尽量铺开；太大可能挡住画面。"),
        ) {
            DbgPills(DbgPanelSize.entries, panelSize, { it.label() }) { panelSize = it; DebuggerPrefs.setPanelSize(ctx, it) }
        }
        Spacer(Modifier.height(12.dp))

        // 跟随应用配色
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(t("跟软件用同一套配色"), style = MaterialTheme.typography.bodyMedium)
                Text(
                    t("打开后调试面板跟着软件的深浅色主题走"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = follow,
                onCheckedChange = { follow = it; DebuggerPrefs.setFollowTheme(ctx, it) },
            )
        }
    }
}

/** 调试器外观的单项设置：标题 + 一句人话说明 + 控件。 */
@Composable
private fun DbgSetting(title: String, desc: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(
            desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        content()
    }
}

@Composable
private fun DbgRow(label: String, value: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun <T> DbgPills(entries: Iterable<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, item ->
            ChoicePill(
                label = labelOf(item),
                selected = selected == item,
                onClick = { onSelect(item) },
                modifier = Modifier.weight(1f),
                delayMs = index * 30,
            )
            if (index != entries.count() - 1) Spacer(Modifier.width(5.dp))
        }
    }
}

/** 把相册 Uri 复制到应用私有目录，返回绝对路径；失败返回 null。 */
private fun copyToPrivate(ctx: android.content.Context, uri: android.net.Uri, name: String): String? {
    return try {
        val dir = File(ctx.filesDir, "debugger_assets")
        if (!dir.exists()) dir.mkdirs()
        val out = File(dir, name)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { fos ->
                val buf = ByteArray(8192)
                var n = input.read(buf)
                while (n > 0) { fos.write(buf, 0, n); n = input.read(buf) }
                fos.flush()
            }
        } ?: return null
        out.absolutePath
    } catch (e: Exception) {
        null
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
