package com.renpy.mobile.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 调试器外观独立设置页（从「外观」里拆出来单独一页）。
 * 只影响游戏预览里的调试面板和悬浮球，写共享 SP，:game 进程下次启动预览生效。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebuggerAppearanceScreen(onBack: () -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(t("调试器外观"), style = MaterialTheme.typography.headlineMediumEmphasized) },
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
            Text(
                t("这里的设置只影响「游戏预览」里的调试面板和悬浮球，不影响软件主界面。改完启动一次预览生效。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            DbgGroup(title = t("悬浮球"), delayBase = 0) {
                FabIconSetting()
                Spacer(Modifier.height(14.dp))
                SizeSetting()
                Spacer(Modifier.height(14.dp))
                IdleSetting()
            }
            Spacer(Modifier.height(16.dp))

            DbgGroup(title = t("调试面板"), delayBase = 60) {
                CollapseIconSetting()
                Spacer(Modifier.height(14.dp))
                BgSetting()
                Spacer(Modifier.height(14.dp))
                AlphaSetting()
                Spacer(Modifier.height(14.dp))
                FontSetting()
                Spacer(Modifier.height(14.dp))
                PanelSizeSetting()
            }
            Spacer(Modifier.height(16.dp))

            DbgGroup(title = t("配色"), delayBase = 120) {
                FollowThemeSetting()
            }
        }
    }
}

/** 悬浮球图案：显示当前已选缩略图，点缩略图/按钮都能换图；选后自动裁成正方形。 */
@Composable
private fun FabIconSetting() {
    val ctx = LocalContext.current
    var icon by remember { mutableStateOf(DebuggerPrefs.fabIcon(ctx)) }
    var path by remember { mutableStateOf(DebuggerPrefs.iconPath(ctx)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = ImageCropUtil.savePicked(ctx, uri, "debugger_fab_icon.png", square = true)
            if (p != null) {
                path = p
                DebuggerPrefs.setIconPath(ctx, p)
                icon = DbgFabIcon.CUSTOM
                DebuggerPrefs.setFabIcon(ctx, DbgFabIcon.CUSTOM)
            }
        }
    }
    DbgSetting(
        title = t("悬浮球的图案"),
        desc = t("游戏画面上那个能拖动的小圆球显示什么。选图后会自动裁成正方形，点下面的图片就能换。"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ImageThumb(path = path, fallbackText = when (icon) {
                DbgFabIcon.TERMINAL -> ">_"
                DbgFabIcon.STAR -> "★"
                DbgFabIcon.CIRCLE -> "●"
                DbgFabIcon.BUG, DbgFabIcon.CUSTOM -> "✦"
            }, circle = true) { pick.launch("image/*") }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                DbgPills(DbgFabIcon.entries, icon, { it.label() }) { icon = it; DebuggerPrefs.setFabIcon(ctx, it) }
                Text(
                    if (path.isNotEmpty()) t("已用自定义图片（点左侧图片可更换）") else t("可点左侧图片从相册选一张"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { pick.launch("image/*") }.padding(vertical = 4.dp),
                )
            }
        }
    }
}

/** 收起图标：显示已选缩略图，点击更换；选后自动裁成正方形。 */
@Composable
private fun CollapseIconSetting() {
    val ctx = LocalContext.current
    var path by remember { mutableStateOf(DebuggerPrefs.collapseIconPath(ctx)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = ImageCropUtil.savePicked(ctx, uri, "debugger_collapse_icon.png", square = true)
            if (p != null) { path = p; DebuggerPrefs.setCollapseIconPath(ctx, p) }
        }
    }
    DbgSetting(
        title = t("收起面板的图标"),
        desc = t("调试面板上点一下就收起的那个图标，默认是软件图标。选图后自动裁成正方形，点图片可更换。"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ImageThumb(path = path, fallbackRes = com.renpy.mobile.R.mipmap.ic_launcher, circle = false) {
                pick.launch("image/*")
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                OutlinedButton(onClick = { pick.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (path.isNotEmpty()) t("更换图片") else t("选一张图片"))
                }
                if (path.isNotEmpty()) {
                    TextButton(onClick = { path = ""; DebuggerPrefs.setCollapseIconPath(ctx, "") }) {
                        Text(t("恢复默认图标"))
                    }
                }
            }
        }
    }
}

/** 面板背景：显示已选缩略图，点击更换；这里不做自动裁剪，用户自己裁好构图。 */
@Composable
private fun BgSetting() {
    val ctx = LocalContext.current
    var bg by remember { mutableStateOf(DebuggerPrefs.panelBg(ctx)) }
    var path by remember { mutableStateOf(DebuggerPrefs.bgPath(ctx)) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val p = ImageCropUtil.savePicked(ctx, uri, "debugger_panel_bg.png", square = false)
            if (p != null) { path = p; DebuggerPrefs.setBgPath(ctx, p); bg = DbgPanelBg.IMAGE; DebuggerPrefs.setPanelBg(ctx, DbgPanelBg.IMAGE) }
        }
    }
    DbgSetting(
        title = t("面板背景"),
        desc = t("调试面板用什么打底：纯色、毛玻璃、渐变，或自己的图片。选图片请先在相册里裁好想要的构图，点图片可更换。"),
    ) {
        DbgPills(DbgPanelBg.entries, bg, { it.label() }) { bg = it; DebuggerPrefs.setPanelBg(ctx, it) }
        if (bg == DbgPanelBg.IMAGE) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImageThumb(path = path, fallbackText = "▧", circle = false, wide = true) { pick.launch("image/*") }
                Spacer(Modifier.width(12.dp))
                Text(
                    if (path.isNotEmpty()) t("当前背景 · 点图片更换") else t("点图片从相册选背景"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable { pick.launch("image/*") },
                )
            }
        }
    }
}

@Composable
private fun AlphaSetting() {
    val ctx = LocalContext.current
    var alpha by remember { mutableStateOf(DebuggerPrefs.bgAlpha(ctx)) }
    DbgSetting(title = t("背景透明度"), desc = t("面板底色有多透。数字越小越透明，越能看见游戏画面。当前 $alpha%")) {
        androidx.compose.material3.Slider(
            value = alpha.toFloat(),
            onValueChange = { alpha = it.toInt() },
            onValueChangeFinished = { DebuggerPrefs.setBgAlpha(ctx, alpha) },
            valueRange = 20f..100f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SizeSetting() {
    val ctx = LocalContext.current
    var size by remember { mutableStateOf(DebuggerPrefs.fabSize(ctx)) }
    DbgSetting(title = t("悬浮球大小"), desc = t("游戏画面上那个小圆球的直径。")) {
        DbgPills(DbgFabSize.entries, size, { it.label() }) { size = it; DebuggerPrefs.setFabSize(ctx, it) }
    }
}

@Composable
private fun IdleSetting() {
    val ctx = LocalContext.current
    var hide by remember { mutableStateOf(DebuggerPrefs.idleHide(ctx)) }
    DbgSetting(title = t("多久自动隐藏悬浮球"), desc = t("不碰它一段时间后，悬浮球会自动贴到屏幕边缘变淡，挡画面更少。")) {
        DbgPills(DbgIdleHide.entries, hide, { it.label() }) { hide = it; DebuggerPrefs.setIdleHide(ctx, it) }
    }
}

@Composable
private fun FontSetting() {
    val ctx = LocalContext.current
    var font by remember { mutableStateOf(DebuggerPrefs.fontScale(ctx)) }
    DbgSetting(title = t("面板里的字号"), desc = t("调试面板内文字的大小。")) {
        DbgPills(DbgFontScale.entries, font, { it.label() }) { font = it; DebuggerPrefs.setFontScale(ctx, it) }
    }
}

@Composable
private fun PanelSizeSetting() {
    val ctx = LocalContext.current
    var size by remember { mutableStateOf(DebuggerPrefs.panelSize(ctx)) }
    DbgSetting(title = t("面板大小"), desc = t("调试面板占屏幕多少。横屏时标准档会尽量铺开；太大可能挡住画面。")) {
        DbgPills(DbgPanelSize.entries, size, { it.label() }) { size = it; DebuggerPrefs.setPanelSize(ctx, it) }
    }
}

@Composable
private fun FollowThemeSetting() {
    val ctx = LocalContext.current
    var follow by remember { mutableStateOf(DebuggerPrefs.followTheme(ctx)) }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t("跟软件用同一套配色"), style = MaterialTheme.typography.bodyMedium)
            Text(t("打开后调试面板跟着软件的主题配色、深浅色走"), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = follow, onCheckedChange = { follow = it; DebuggerPrefs.setFollowTheme(ctx, it) })
    }
}

/** 已选图片缩略图：有图显示图，无图显示内置图标/文字；点击即更换。 */
@Composable
private fun ImageThumb(
    path: String,
    fallbackText: String? = null,
    fallbackRes: Int? = null,
    circle: Boolean = false,
    wide: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = if (circle) CircleShape else RoundedCornerShape(10.dp)
    val bmp = remember(path) {
        if (path.isNotEmpty()) try { BitmapFactory.decodeFile(path)?.asImageBitmap() } catch (_: Throwable) { null } else null
    }
    Box(
        modifier = Modifier
            .size(width = if (wide) 84.dp else 52.dp, height = 52.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        when {
            bmp != null -> Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            fallbackRes != null -> Image(painter = androidx.compose.ui.res.painterResource(fallbackRes), contentDescription = null,
                modifier = Modifier.size(30.dp))
            fallbackText != null -> Text(fallbackText, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DbgSetting(title: String, desc: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
        content()
    }
}

@Composable
private fun <T> DbgPills(entries: Iterable<T>, selected: T, labelOf: (T) -> String, onSelect: (T) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth()) {
        entries.forEachIndexed { index, item ->
            ChoicePill(label = labelOf(item), selected = selected == item, onClick = { onSelect(item) },
                modifier = Modifier.weight(1f), delayMs = index * 30)
            if (index != entries.count() - 1) Spacer(Modifier.width(5.dp))
        }
    }
}

@Composable
private fun DbgGroup(title: String, delayBase: Int, content: @Composable () -> Unit) {
    EnterBox(delayMs = delayBase) {
        Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = roundedShape(28.dp)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}
