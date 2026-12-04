package com.renpy.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Hardware
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.installer.BuildToolchainInstaller
import com.renpy.mobile.installer.BuildToolchainInstaller.StepProgress
import com.renpy.mobile.installer.BuildToolchainInstaller.StepStatus
import com.renpy.mobile.installer.Live2dManager
import com.renpy.mobile.installer.SdkDownloadService
import com.renpy.mobile.installer.SdkInstaller
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/** Live2D 官方 Cubism SDK 下载页（跳转用，应用不内置、不静默下载）。 */
private const val LIVE2D_DOWNLOAD_URL = "https://www.live2d.com/zh-CHS/sdk/download/"

/**
 * 统一 SDK 管理器。
 *
 * 信息架构优先：用「引擎组件 / 打包工具」两个分组、状态徽章、操作按钮和组件清单
 * 让页面自解释，不依赖标语、提示文字或次要描述。
 *
 *  1. 引擎组件（SdkInstaller）：SDK 核心 / RAPT / 原生符号库
 *  2. 打包工具（TermuxBootstrap + BuildToolchainInstaller）：
 *     Termux 运行环境、JDK 21、aapt2、apksigner、Python、Gradle、Android API 桩
 *
 * 所有状态来自真实 StateFlow / 文件检测，安装 / 卸载都是真功能。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SdkManagerSheet(visible: Boolean, onDismiss: () -> Unit) {
    if (!visible) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messenger = LocalMessenger.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // ── Live2D SDK ──
    var live2dInstalled by remember { mutableStateOf(Live2dManager.isInstalled(context)) }
    var live2dBusy by remember { mutableStateOf(false) }
    val pickCubism = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        live2dBusy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { Live2dManager.importFromUri(context, uri) }
            live2dBusy = false
            live2dInstalled = Live2dManager.isInstalled(context)
            messenger.show(
                result.message,
                if (result.success) MessageTone.SUCCESS else MessageTone.ERROR,
            )
        }
    }

    LaunchedEffect(Unit) {
        SdkInstaller.bind(context)
        BuildToolchainInstaller.bind(context)
        TermuxBootstrap.bind(context)
    }

    val sdkStates by SdkInstaller.states.collectAsState()
    val toolState by BuildToolchainInstaller.state.collectAsState()
    val bootInstalled by TermuxBootstrap.installed.collectAsState()
    val bootState by TermuxBootstrap.state.collectAsState()

    var pendingRemove by remember { mutableStateOf<RemoveTarget?>(null) }

    // ── 引擎组件 ──
    val engineEntries = SdkInstaller.COMPONENTS.map { c ->
        val s = sdkStates.firstOrNull { it.id == c.id }
        val phase = s?.phase ?: SdkInstaller.Phase.IDLE
        val installed = phase == SdkInstaller.Phase.INSTALLED
        val busy = phase == SdkInstaller.Phase.DOWNLOADING ||
            phase == SdkInstaller.Phase.VERIFYING ||
            phase == SdkInstaller.Phase.EXTRACTING
        val status = when (phase) {
            SdkInstaller.Phase.INSTALLED -> t("已安装")
            SdkInstaller.Phase.DOWNLOADING ->
                "下载 ${if (s != null && s.total > 0) ((s.downloaded * 100) / s.total).toInt() else 0}%"
            SdkInstaller.Phase.VERIFYING -> t("校验中")
            SdkInstaller.Phase.EXTRACTING -> t("解压中")
            SdkInstaller.Phase.FAILED -> t("失败")
            SdkInstaller.Phase.PAUSED -> t("已暂停")
            else -> t("未安装")
        }
        val progress = when (phase) {
            SdkInstaller.Phase.DOWNLOADING ->
                if (s != null && s.total > 0) s.downloaded.toFloat() / s.total else -1f
            SdkInstaller.Phase.VERIFYING, SdkInstaller.Phase.EXTRACTING -> -1f
            else -> null
        }
        Entry(
            key = c.id,
            name = c.name,
            icon = when (c.id) {
                "sdk" -> Icons.Filled.Memory
                "rapt" -> Icons.Filled.Build
                else -> Icons.Filled.Hardware
            },
            status = status,
            accent = when (phase) {
                SdkInstaller.Phase.INSTALLED -> Accent.DONE
                SdkInstaller.Phase.FAILED -> Accent.ERROR
                SdkInstaller.Phase.DOWNLOADING, SdkInstaller.Phase.VERIFYING,
                SdkInstaller.Phase.EXTRACTING -> Accent.RUN
                else -> Accent.IDLE
            },
            progress = progress,
            installed = installed,
            busy = busy,
            canAct = !busy,
            retry = phase == SdkInstaller.Phase.PAUSED || phase == SdkInstaller.Phase.FAILED,
            onAction = {
                SdkInstaller.retryFailed()
                SdkDownloadService.start(context)
            },
            onRemove = if (installed) ({ pendingRemove = RemoveTarget.Sdk(c) }) else null,
        )
    }

    // ── Termux 运行环境 ──
    val bp = bootState.phase
    val bootBusy = bp is TermuxBootstrap.Phase.Downloading ||
        bp is TermuxBootstrap.Phase.Verifying ||
        bp is TermuxBootstrap.Phase.Extracting
    val bootStatus = when (bp) {
        is TermuxBootstrap.Phase.Downloading ->
            "下载 ${if (bp.total > 0) ((bp.downloaded * 100) / bp.total).toInt() else 0}%"
        TermuxBootstrap.Phase.Verifying -> t("校验中")
        is TermuxBootstrap.Phase.Extracting -> t("解压中")
        TermuxBootstrap.Phase.Installed, TermuxBootstrap.Phase.Idle -> if (bootInstalled) t("已安装") else t("未安装")
        is TermuxBootstrap.Phase.Failed -> t("失败")
    }
    val bootProgress: Float? = when (bp) {
        is TermuxBootstrap.Phase.Downloading -> if (bp.total > 0) bp.downloaded.toFloat() / bp.total else -1f
        is TermuxBootstrap.Phase.Extracting -> if (bp.total > 0) bp.entries.toFloat() / bp.total else -1f
        TermuxBootstrap.Phase.Verifying -> -1f
        else -> null
    }
    val bootEntry = Entry(
        key = "bootstrap",
        name = t("Termux 运行环境"),
        icon = Icons.Filled.Terminal,
        status = bootStatus,
        accent = when (bp) {
            is TermuxBootstrap.Phase.Failed -> Accent.ERROR
            is TermuxBootstrap.Phase.Downloading, TermuxBootstrap.Phase.Verifying,
            is TermuxBootstrap.Phase.Extracting -> Accent.RUN
            else -> if (bootInstalled) Accent.DONE else Accent.IDLE
        },
        progress = bootProgress,
        installed = bootInstalled,
        busy = bootBusy,
        canAct = !bootBusy,
        retry = bp is TermuxBootstrap.Phase.Failed,
        onAction = { scope.launch { TermuxBootstrap.install(context) } },
        onRemove = if (bootInstalled) ({ pendingRemove = RemoveTarget.Bootstrap }) else null,
    )

    // ── 打包工具链：组件名靠布局（清单）可见，而非散文描述 ──
    val toolInstalled = toolState.phase == BuildToolchainInstaller.Phase.DONE ||
        BuildToolchainInstaller.isInstalled()
    val toolBusy = toolState.phase == BuildToolchainInstaller.Phase.INSTALLING
    val toolStatus = when (toolState.phase) {
        BuildToolchainInstaller.Phase.DONE -> t("已就绪")
        BuildToolchainInstaller.Phase.INSTALLING -> toolState.stage.ifBlank { t("安装中") }
        BuildToolchainInstaller.Phase.FAILED -> t("失败")
        BuildToolchainInstaller.Phase.NEED_BOOTSTRAP -> t("需 Termux")
        else -> if (toolInstalled) t("已就绪") else if (bootInstalled) t("未安装") else t("需 Termux")
    }
    val toolParts = listOf("JDK 21", "aapt2", "apksigner", "Python", "Gradle", "Android API")
    val toolEntry = Entry(
        key = "buildtools",
        name = t("Android 打包工具链"),
        icon = Icons.Filled.Apps,
        status = toolStatus,
        accent = when (toolState.phase) {
            BuildToolchainInstaller.Phase.DONE -> Accent.DONE
            BuildToolchainInstaller.Phase.FAILED, BuildToolchainInstaller.Phase.NEED_BOOTSTRAP -> Accent.ERROR
            BuildToolchainInstaller.Phase.INSTALLING -> Accent.RUN
            else -> if (toolInstalled) Accent.DONE else Accent.IDLE
        },
        progress = null,
        steps = toolState.steps,
        installed = toolInstalled,
        busy = toolBusy,
        canAct = bootInstalled && !toolBusy,
        retry = toolState.phase == BuildToolchainInstaller.Phase.FAILED,
        parts = toolParts.map { it to toolInstalled },
        onAction = {
            scope.launch {
                if (!TermuxBootstrap.isInstalled(context)) {
                    if (!TermuxBootstrap.install(context)) return@launch
                }
                BuildToolchainInstaller.install()
            }
        },
        onRemove = if (toolInstalled) ({ pendingRemove = RemoveTarget.Toolchain }) else null,
    )

    // ── Live2D Cubism Core：用户自行导入 SDK zip，引擎软件层已内置，只差原生库 ──
    val live2dAbis = Live2dManager.installedAbis(context)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            // ── 标题 ──
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t("SDK 管理器"), style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(
                        t("编译环境与可选组件，一看便知"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = t("关闭")) }
            }
            Spacer(Modifier.height(18.dp))

            // ── 状态总览 Hero：整体就绪度 + 三段概览 ──
            val required = engineEntries + listOf(bootEntry, toolEntry)
            val readyCount = required.count { it.installed }
            OverviewHero(
                ready = readyCount,
                total = required.size,
                live2dReady = live2dInstalled,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(24.dp))

            // ── 引擎组件 ──
            SectionTitle(t("引擎组件"), Icons.Filled.Memory)
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 24.dp)) {
                engineEntries.forEach { EntryCard(it) }
            }
            Spacer(Modifier.height(24.dp))

            // ── 打包工具 ──
            SectionTitle(t("打包工具"), Icons.Filled.Build)
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 24.dp)) {
                EntryCard(bootEntry)
                EntryCard(toolEntry)
            }
            Spacer(Modifier.height(24.dp))

            // ── 可选组件：Live2D 特色大卡片 ──
            SectionTitle(t("可选组件"), Icons.Filled.Apps)
            Spacer(Modifier.height(10.dp))
            Live2dCard(
                installed = live2dInstalled,
                abis = live2dAbis,
                busy = live2dBusy,
                onImport = { pickCubism.launch("application/zip") },
                onReplace = { pickCubism.launch("application/zip") },
                onUninstall = { pendingRemove = RemoveTarget.Live2d },
                onOpenOfficial = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LIVE2D_DOWNLOAD_URL)))
                    }
                },
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(28.dp))
        }
    }

    pendingRemove?.let { target ->
        DestructiveConfirmDialog(
            title = t("卸载该组件？"),
            message = when (target) {
                is RemoveTarget.Sdk -> "将删除「${target.c.name}」已下载的文件，重新使用需要再次下载。"
                RemoveTarget.Toolchain -> t("将删除 JDK、aapt2、Gradle 等打包工具文件，重新使用需要再次下载。")
                RemoveTarget.Bootstrap -> t("将删除 Termux 运行环境，打包工具链也会失效。")
                RemoveTarget.Live2d -> t("将删除已导入的 Cubism Core 库，之后打的包将不含 Live2D 支持。")
            },
            confirmLabel = t("卸载"),
            onDismiss = { pendingRemove = null },
            onConfirm = {
                when (target) {
                    is RemoveTarget.Sdk -> SdkInstaller.uninstall(target.c)
                    RemoveTarget.Toolchain -> BuildToolchainInstaller.uninstall()
                    RemoveTarget.Bootstrap -> scope.launch { TermuxBootstrap.uninstall(context) }
                    RemoveTarget.Live2d -> {
                        Live2dManager.uninstall(context)
                        live2dInstalled = false
                    }
                }
                pendingRemove = null
            },
        )
    }
}

private sealed class RemoveTarget {
    data class Sdk(val c: SdkInstaller.Component) : RemoveTarget()
    object Toolchain : RemoveTarget()
    object Bootstrap : RemoveTarget()
    object Live2d : RemoveTarget()
}

private enum class Accent { DONE, RUN, ERROR, IDLE }

private data class Entry(
    val key: String,
    val name: String,
    val icon: ImageVector,
    val status: String,
    val accent: Accent,
    val progress: Float?,
    val installed: Boolean,
    val busy: Boolean,
    val canAct: Boolean,
    val retry: Boolean,
    val parts: List<Pair<String, Boolean>> = emptyList(),
    val steps: List<StepProgress> = emptyList(),
    val onAction: () -> Unit,
    val onRemove: (() -> Unit)?,
)

/** 分组标题：图标 + 标题，左右留白与卡片对齐。 */
@Composable
private fun SectionTitle(title: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(roundedShape(8.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
    }
}

/** 状态总览 Hero：一眼看清整个环境就绪度。 */
@Composable
private fun OverviewHero(ready: Int, total: Int, live2dReady: Boolean, modifier: Modifier = Modifier) {
    val fraction = if (total > 0) ready.toFloat() / total else 0f
    val allReady = ready >= total
    val container = if (allReady) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.tertiaryContainer
    val content = if (allReady) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onTertiaryContainer
    Surface(shape = roundedShape(28.dp), color = container, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 环形进度
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(64.dp)) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.size(64.dp),
                        color = content,
                        trackColor = content.copy(alpha = 0.18f),
                        strokeWidth = 6.dp,
                    )
                    Text(
                        "$ready/$total",
                        style = MaterialTheme.typography.labelMediumEmphasized,
                        color = content,
                    )
                }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (allReady) t("环境已就绪") else t("还差 {0} 项就绪", total - ready),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = content,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t("SDK · 工具链 · 可选组件"),
                        style = MaterialTheme.typography.bodySmall,
                        color = content.copy(alpha = 0.8f),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            // Live2D 小标签
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(content.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (live2dReady) content else content.copy(alpha = 0.4f)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    t("Live2D {0}", if (live2dReady) t("已就绪") else t("未安装")),
                    style = MaterialTheme.typography.labelMedium,
                    color = content,
                )
            }
        }
    }
}

/** 单个组件卡片：状态色条 + 图标 + 名称/状态 + 操作 + 进度/清单。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(e: Entry) {
    val (container, content) = when (e.accent) {
        Accent.DONE -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        Accent.RUN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        Accent.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        Accent.IDLE -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = roundedShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(14.dp)) {
            // 左侧状态色条
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(container),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(roundedShape(14.dp))
                            .background(container),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (e.installed && e.accent == Accent.DONE) Icons.Filled.Check else e.icon,
                            contentDescription = null,
                            tint = content,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            e.name,
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Surface(shape = RoundedCornerShape(50), color = container) {
                            Text(
                                e.status,
                                style = MaterialTheme.typography.labelSmall,
                                color = content,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        e.busy -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        e.installed && e.onRemove != null -> IconButton(onClick = e.onRemove) {
                            Icon(Icons.Filled.Delete, contentDescription = t("卸载 {0}", e.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        else -> FilledTonalButton(onClick = e.onAction, enabled = e.canAct) {
                            Icon(
                                if (e.retry) Icons.Filled.Refresh else Icons.Filled.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (e.retry) t("重试") else t("安装"))
                        }
                    }
                }
                e.progress?.let { p ->
                    Spacer(Modifier.height(8.dp))
                    if (p < 0f) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)))
                    } else {
                        LinearProgressIndicator(
                            progress = { p.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                        )
                    }
                }
                if (e.steps.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    SegmentProgress(e.steps)
                }
                if (e.parts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        e.parts.forEach { (name, ready) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (ready) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outline
                                        ),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Live2D 特色卡片：突出的可选组件，含导入 / 官网 / 分享引导。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Live2dCard(
    installed: Boolean,
    abis: List<String>,
    busy: Boolean,
    onImport: () -> Unit,
    onReplace: () -> Unit,
    onUninstall: () -> Unit,
    onOpenOfficial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    Surface(
        shape = roundedShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(roundedShape(16.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Apps,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("Live2D（Cubism Core）"), style = MaterialTheme.typography.titleMediumEmphasized)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (installed) t("已安装：{0}", abis.joinToString("、")) else t("未安装"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (installed) {
                    IconButton(onClick = onUninstall) {
                        Icon(Icons.Filled.Delete, contentDescription = t("卸载 Live2D"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                t("引擎已内置 Live2D，只需导入 Cubism Core 原生库即可在游戏中使用 Live2D 立绘。SDK 需自行从 Live2D 官网下载（CubismSdkForNative-5），受授权约束，应用不内置分发。"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(12.dp))
            // ABI 状态芯片
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Live2dManager.ABIS.forEach { abi ->
                    val ready = abi in abis
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(abi, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            // 操作按钮组
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = if (installed) onReplace else onImport, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Icon(
                        if (installed) Icons.Filled.Refresh else Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (installed) t("替换 SDK") else t("导入 SDK"))
                }
                OutlinedButton(onClick = onOpenOfficial, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(t("打开官网"))
                }
            }

            Spacer(Modifier.height(12.dp))
            // 分享提示：可直接把 zip 分享到本应用
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(roundedShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Icon(
                    Icons.Filled.Share,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    t("也可在文件管理器里把 SDK 压缩包「分享」到 Ren'PyndIDE，会自动导入安装。x86_64 模拟器不支持 Live2D。"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

/** 分段进度条：每个组件一段，颜色随状态变化（待装灰 / 进行中蓝 / 完成绿 / 失败红）。 */
@Composable
private fun SegmentProgress(steps: List<StepProgress>) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        steps.forEach { step ->
            val color = when (step.status) {
                StepStatus.PENDING -> MaterialTheme.colorScheme.surfaceContainerHighest
                StepStatus.RUNNING -> MaterialTheme.colorScheme.primary
                StepStatus.DONE -> MaterialTheme.colorScheme.tertiary
                StepStatus.FAILED -> MaterialTheme.colorScheme.error
            }
            Column(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(color),
                )
                Spacer(Modifier.height(4.dp))
                val tick = when (step.status) {
                    StepStatus.DONE -> "✓ "
                    StepStatus.FAILED -> "✕ "
                    StepStatus.RUNNING -> "› "
                    else -> ""
                }
                Text(
                    "$tick${step.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (step.status == StepStatus.PENDING)
                        MaterialTheme.colorScheme.onSurfaceVariant
                    else color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
