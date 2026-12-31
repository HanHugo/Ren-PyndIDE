package com.renpy.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/** 一条开源组件许可信息。 */
internal data class LicenseItem(
    val name: String,
    val license: String,
    val use: String,
    val note: String,
    val url: String,
    /** assets/ 下的许可全文路径（如 licenses/GPL-3.0.txt），为空则仅提供官方链接。 */
    val textAsset: String? = null,
)

/** 清单：Ren'Py（用得最多、最核心）放第一位。 */
internal val LICENSES = listOf(
    LicenseItem(
        t("Ren'Py 引擎 / SDK"),
        t("MIT + 部分 LGPL-2.1（模板 CC0）"),
        t("编译引擎、SDK、RAPT 打包工具链——本软件最核心的依赖"),
        t("Ren'Py 大部分代码遵循 MIT 许可证，部分组件源自 LGPL-2.1 代码；SDK 生成的模板文件（gui.rpy / script.rpy 等）为 CC0 1.0。本软件包含遵循多种许可证的开源软件，包括 GNU 宽松通用公共许可证。"),
        "https://www.renpy.org/doc/html/license.html",
    ),
    LicenseItem(
        "renpy-mcp",
        "AGPL-3.0",
        t("AI 助手工具逻辑的移植来源（读取/修改 .rpy 的工具集）"),
        t("AI 助手把 renpy-mcp 的工具逻辑移植到内置 Python 运行。作为独立进程调用，其 AGPL-3.0 许可在此如实标注；若用于闭源分发请自行评估合规。"),
        "https://github.com/fracturedring/renpy-mcp",
        textAsset = "licenses/AGPL-3.0.txt",
    ),
    LicenseItem(
        "CPython 3.12",
        "PSF License",
        t("内置 Python 运行时（librenpython.so 静态链接，用于编译与 AI 工具执行）"),
        t("Python Software Foundation License，允许自由使用与再分发，需保留版权与许可声明。"),
        "https://docs.python.org/3/license.html",
        textAsset = "licenses/PSF.txt",
    ),
    LicenseItem(
        "Termux bootstrap",
        "GPL-3.0",
        t("终端与打包环境的 Linux 用户态（bash / apt 等）"),
        t("Termux 官方 aarch64 bootstrap，遵循 GNU GPL v3。"),
        "https://github.com/termux/termux-packages",
        textAsset = "licenses/GPL-3.0.txt",
    ),
    LicenseItem(
        t("Termux 终端模拟器"),
        t("GPL-3.0（部分源自 Apache-2.0 的 Android-Terminal-Emulator）"),
        t("内置终端：PTY、终端视图与虚拟键盘（termux-libs/terminal-emulator、terminal-view）"),
        t("移植并修改自 termux-app（GPL-3.0 only，终端库部分代码源自 jackpal/Android-Terminal-Emulator，Apache-2.0）。来源、修改说明与许可见仓库 third-party/ 目录。"),
        "https://github.com/termux/termux-app",
        textAsset = "licenses/GPL-3.0.txt",
    ),
    LicenseItem(
        "Shizuku",
        "Apache-2.0",
        t("可选的 APK 静默安装（仅用户授权后生效）"),
        t("RikkaApps Shizuku 的 API 与 Provider 库，遵循 Apache License 2.0。"),
        "https://github.com/RikkaApps/Shizuku",
        textAsset = "licenses/Apache-2.0.txt",
    ),
    LicenseItem(
        "Jetpack Compose / AndroidX",
        "Apache-2.0",
        t("UI 框架与 Android 基础库"),
        t("Apache License 2.0，允许自由使用与再分发。"),
        "https://developer.android.com/jetpack",
        textAsset = "licenses/Apache-2.0.txt",
    ),
    LicenseItem(
        "JetBrains Mono",
        "OFL-1.1",
        t("代码编辑器字体"),
        t("SIL Open Font License 1.1，可自由使用与嵌入。"),
        "https://www.jetbrains.com/lp/mono/",
        textAsset = "licenses/OFL-1.1-JetBrainsMono.txt",
    ),
    LicenseItem(
        "Montserrat",
        "OFL-1.1",
        t("界面字体"),
        t("SIL Open Font License 1.1，可自由使用与嵌入。"),
        "https://fonts.google.com/specimen/Montserrat",
        textAsset = "licenses/OFL-1.1-Montserrat.txt",
    ),
    LicenseItem(
        "Noto Sans SC",
        "OFL-1.1",
        t("中文界面与生成项目的默认字体（assets/fonts/NotoSansSC.ttf）"),
        t("SIL Open Font License 1.1，可自由使用与嵌入；许可全文见 assets/licenses/OFL-1.1-NotoSansSC.txt。"),
        "https://fonts.google.com/noto/specimen/Noto+Sans+SC",
        textAsset = "licenses/OFL-1.1-NotoSansSC.txt",
    ),
    LicenseItem(
        "NeMoWister RenPy Visual Editor",
        "MIT",
        t("节点式可视化脚本内核（assets/nvcore），移植自 NeMoWister 的纯逻辑 core 层"),
        t("MIT 许可；原始许可证文件保留在 assets/nvcore/core/LICENSE.NeMoWister。"),
        "https://github.com/NeMoWister/RenPy-Visual-Editor",
        textAsset = "licenses/MIT-NeMoWister.txt",
    ),
    LicenseItem(
        t("Android SDK 构建工具"),
        t("Apache-2.0 / Android SDK 许可"),
        t("离线打包所需的 aapt2、d8、apksigner、zipalign 与 android.jar 等工具"),
        t("来自 Android SDK 与 build-tools；build-tools 包内自带 NOTICE 文件（assets/android-buildtools-35.tar）。"),
        "https://developer.android.com/studio",
        textAsset = "licenses/Apache-2.0.txt",
    ),
    LicenseItem(
        t("Live2D 模型「缘」"),
        t("作者声明免费可商业使用"),
        t("新建 Ren'Py 工程模板自带的 Live2D 示例立绘（assets/live2d/yuan）"),
        t("作者：可儿！（哔哩哔哩 UID 481169），模型「缘」。按作者发布说明可免费商用；如重新分发请保留作者署名。Live2D Cubism Core 原生库不随 App 分发，需用户另行从 Live2D 官方获取。"),
        "https://b23.tv/9msZ8Sl",
    ),
)

/** 读取 assets 下的许可全文（失败时返回空串）。 */
internal fun loadLicenseAsset(context: android.content.Context, path: String): String =
    runCatching {
        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("")

/**
 * 许可全文查看弹窗：滚动展示 assets/licenses 中的许可原文。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LicenseTextDialog(title: String, assetPath: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember(assetPath) { loadLicenseAsset(context, assetPath) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 40.dp)
                .heightIn(max = 720.dp),
            shape = roundedShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 3.dp,
        ) {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLargeEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = t("关闭"))
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    item {
                        Text(
                            text.ifBlank { t("许可全文缺失") },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 开源许可弹窗（MD3）：组件列表 + 点击展开许可证要点与官方链接。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenseDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 40.dp)
                .heightIn(max = 720.dp),
            shape = roundedShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 3.dp,
        ) {
            Column {
                TopAppBar(
                    title = { Text(t("开源许可"), style = MaterialTheme.typography.titleLargeEmphasized) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = t("关闭"))
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    item {
                        Text(
                            t("本软件包含以下开源组件，感谢它们的贡献。点击查看详情。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        )
                    }
                    items(LICENSES, key = { it.name }) { item ->
                        val isOpen = expanded == item.name
                        var showFullText by remember(item.name) { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(roundedShape(18.dp))
                                .clickable { expanded = if (isOpen) null else item.name },
                            shape = roundedShape(18.dp),
                            color = if (isOpen) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            item.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (isOpen) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.onSurface,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            item.license,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isOpen) MaterialTheme.colorScheme.onSecondaryContainer
                                            else MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    Icon(
                                        Icons.Filled.ExpandMore,
                                        contentDescription = if (isOpen) t("收起") else t("展开"),
                                        modifier = Modifier
                                            .size(22.dp)
                                            .graphicsLayer { rotationZ = if (isOpen) 180f else 0f },
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                AnimatedVisibility(
                                    visible = isOpen,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    Column(modifier = Modifier.padding(top = 10.dp)) {
                                        Text(
                                            t("用途：") + item.use,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            item.note,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        if (item.textAsset != null) {
                                            TextButton(onClick = { showFullText = true }) {
                                                Text(t("查看许可全文"))
                                            }
                                        }
                                        TextButton(onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url)))
                                            }
                                        }) {
                                            Text(t("查看官方许可页"))
                                            Spacer(Modifier.width(4.dp))
                                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (showFullText && item.textAsset != null) {
                            LicenseTextDialog(
                                title = item.name,
                                assetPath = item.textAsset,
                                onDismiss = { showFullText = false },
                            )
                        }
                    }
                }
            }
        }
    }
}
