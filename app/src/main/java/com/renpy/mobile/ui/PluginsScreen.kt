package com.renpy.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.InstallDesktop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.engine.AiToolBridge
import com.renpy.mobile.i18n.t
import com.renpy.mobile.plugin.InstallResult
import com.renpy.mobile.plugin.PluginManager
import com.renpy.mobile.plugin.PluginManifest
import com.renpy.mobile.plugin.PluginRuntime
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import com.renpy.mobile.ui.theme.roundedShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 插件管理界面：全程设备端。
 * - 搜索 + 类型筛选；卡片显示类型色标 / 版本 / 作者；启用/禁用
 * - 导入 zip / 导出 zip 备份 / 查看详情（含文件列表与源码）/ 新建 / 编辑 / 删除
 * - snippet 类型可插入编辑器光标处；空态一键安装内置示例
 *
 * 视觉严格遵循 M3 Expressive：
 * - 全部颜色走 colorScheme 角色（primary/secondary/tertiary container），
 *   不硬编码色值，从而自动适配深色 / 动态取色主题。
 * - 筛选使用官方 FilterChip（自带 state layer / shape），横向可滚动。
 * - 卡片用 surfaceContainerLow + 12dp 圆角，主操作为 FilledTonalButton，
 *   次要操作收进 overflow 菜单（M3 卡片规范：overflow 放右下角）。
 * - 列表项用 EnterBox 错峰入场（spatial 位移 / effects 透明分离，见 Animation.kt）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(
    onBack: () -> Unit,
    onNewPlugin: () -> Unit = {},
    onEditPlugin: (String) -> Unit = {},
    onInsertSnippet: (String) -> Unit = {},
    onSyntaxChanged: () -> Unit = {},
    /** 打开 DEX 界面插件的独立面板页。 */
    onOpenPanel: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var plugins by remember { mutableStateOf(PluginManager.list(context)) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var showConfirmDelete by remember { mutableStateOf<PluginManifest?>(null) }
    var showDetail by remember { mutableStateOf<PluginManifest?>(null) }
    var detailText by remember { mutableStateOf<String?>(null) }
    // 手动运行 ai_tool 的结果弹窗
    var runResult by remember { mutableStateOf<Pair<String, String>?>(null) } // (标题, 结果文本)
    var running by remember { mutableStateOf(false) }

    fun refresh() { plugins = PluginManager.list(context) }

    /** 手动运行一个 ai_tool 插件：用最近打开的项目作为上下文，弹出结果。 */
    fun runAiTool(p: PluginManifest) {
        val toolName = p.tool?.name
        if (toolName.isNullOrBlank()) {
            messenger.show(t("该插件没有定义 AI 工具名"), MessageTone.ERROR)
            return
        }
        val project = com.renpy.mobile.project.ProjectManager.listProjects(context)
            .firstOrNull()?.path ?: ""
        running = true
        scope.launch {
            val result = com.renpy.mobile.engine.AiToolBridge.call(
                context, project, toolName, org.json.JSONObject(),
            )
            running = false
            val text = when {
                result.error != null -> t("执行失败：{0}", result.error)
                result.rawResult != null -> result.rawResult
                result.result != null -> result.result.toString(2)
                else -> t("（无返回内容）")
            }
            runResult = p.name to text
        }
    }

    /** 运行 Java 脚本插件：启动/重载引擎，展示脚本内 log() 累积的输出。 */
    fun runJava(p: PluginManifest) {
        running = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { PluginRuntime.reloadJava(context, p.id) }
            running = false
            val text = r.fold(
                onSuccess = {
                    val logFile = java.io.File(PluginManager.pluginsDir(context), "${p.id}/log.txt")
                    val logs = if (logFile.exists()) logFile.readText(Charsets.UTF_8).takeLast(2000) else ""
                    t("脚本已运行") + if (logs.isNotBlank()) "\n\n" + logs else ""
                },
                onFailure = { e -> t("执行失败：{0}", e.message ?: "未知错误") },
            )
            runResult = p.name to text
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { PluginManager.installFromZip(context, uri) }
            when (result) {
                is InstallResult.Success -> {
                    AiToolBridge.invalidateSchemas()
                    refresh()
                    onSyntaxChanged()
                    messenger.show(t("插件已导入：{0}", result.plugin.name), MessageTone.SUCCESS)
                }
                is InstallResult.Failure ->
                    messenger.show(t("插件导入失败：{0}", result.message), MessageTone.ERROR)
            }
        }
    }

    var pendingExportId by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val id = pendingExportId ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) { PluginManager.exportZip(context, id, uri) }
            messenger.show(
                if (ok) t("插件已导出") else t("导出失败"),
                if (ok) MessageTone.SUCCESS else MessageTone.ERROR,
            )
        }
    }

    fun copyContent(p: PluginManifest) {
        val file = PluginManager.contentFile(p.type)
        val text = if (file != null) PluginManager.readText(context, p.id, file) else null
        if (text.isNullOrBlank()) {
            messenger.show(t("该插件没有可复制的内容"), MessageTone.INFO)
        } else {
            clipboard.setText(AnnotatedString(text))
            messenger.show(t("已复制到剪贴板"), MessageTone.SUCCESS)
        }
    }

    fun insertSnippet(p: PluginManifest) {
        val text = PluginManager.readText(context, p.id, PluginManager.SNIPPET_TXT)
        if (text.isNullOrBlank()) {
            messenger.show(t("该片段为空"), MessageTone.INFO)
        } else {
            onInsertSnippet(text)
            messenger.show(t("已插入编辑器：{0}", p.name), MessageTone.SUCCESS)
        }
    }

    fun openDetail(p: PluginManifest) {
        showDetail = p
        detailText = null
    }

    BackHandler { onBack() }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(t("插件"), style = MaterialTheme.typography.headlineMediumEmphasized) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                actions = {
                    IconButton(onClick = { importLauncher.launch("application/zip") }) {
                        Icon(Icons.Filled.FileUpload, contentDescription = t("导入插件"))
                    }
                    IconButton(onClick = onNewPlugin) {
                        Icon(Icons.Filled.Add, contentDescription = t("新建插件"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            item {
                Text(
                    t("插件在本地运行，无需服务器。AI 工具启用后即可被助手调用；片段可插入编辑器，提示词可复制。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(t("搜索插件")) },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    singleLine = true,
                    shape = roundedShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                // 筛选控件放在集合外部（M3 卡片规范），横向可滚动避免溢出
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val chips = listOf("all") + PluginManager.TYPES
                    chips.forEach { c ->
                        FilterChip(
                            selected = filter == c,
                            onClick = { filter = c },
                            label = {
                                Text(if (c == "all") t("全部") else typeLabel(c))
                            },
                        )
                    }
                }
            }

            val filtered = plugins.filter { p ->
                (filter == "all" || p.type == filter) &&
                (query.isBlank() || p.name.contains(query, true) || p.description.contains(query, true))
            }

            if (filtered.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = roundedShape(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.size(64.dp).clip(roundedShape(20.dp))
                                    .background(MaterialTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.Extension, contentDescription = null,
                                    modifier = Modifier.size(32.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                if (plugins.isEmpty()) t("还没有安装插件") else t("没有匹配的插件"),
                                style = MaterialTheme.typography.titleMediumEmphasized,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                t("右上角 + 导入 .zip，或安装下面的内置示例。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(18.dp))
                            BuiltinExamples { id ->
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        PluginManager.installBuiltinExample(context, id)
                                    }
                                    if (ok) {
                                        AiToolBridge.invalidateSchemas()
                                        refresh()
                                        onSyntaxChanged()
                                        messenger.show(t("示例插件已安装"), MessageTone.SUCCESS)
                                    } else {
                                        messenger.show(t("安装失败或已存在"), MessageTone.INFO)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            itemsIndexed(filtered, key = { _, p -> p.id }) { index, p ->
                // 错峰入场：最多叠 8 档，避免长列表末尾等待过久（delay 是本 App 的设计决定）
                EnterBox(delayMs = (index.coerceAtMost(8) * 40)) {
                    PluginCard(
                        plugin = p,
                        onToggle = {
                            PluginManager.setEnabled(context, p.id, !p.enabled)
                            AiToolBridge.invalidateSchemas()
                            refresh()
                            onSyntaxChanged()
                        },
                        onDetail = { openDetail(p) },
                        onEdit = { onEditPlugin(p.id) },
                        onInsert = if (p.type == "snippet") { { insertSnippet(p) } } else null,
                        onCopy = if (p.type == "prompt") { { copyContent(p) } } else null,
                        onRun = if (p.type == "ai_tool" && p.enabled) { { runAiTool(p) } } else null,
                        onPrimary = when {
                            p.type == "java" && p.enabled -> t("运行") to { runJava(p) }
                            p.type == "dex" && p.enabled -> t("打开界面") to { onOpenPanel(p.id) }
                            else -> null
                        },
                        onReload = if (p.type == "java" && p.enabled) { { runJava(p) } } else null,
                        onExport = {
                            pendingExportId = p.id
                            exportLauncher.launch("${p.id}.zip")
                        },
                        onDelete = { showConfirmDelete = p },
                    )
                }
            }
        }
    }

    showConfirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { showConfirmDelete = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null) },
            title = { Text(t("删除插件")) },
            text = { Text(t("确定删除「{0}」？此操作不可恢复。", p.name)) },
            confirmButton = {
                TextButton(onClick = {
                    PluginManager.delete(context, p.id)
                    AiToolBridge.invalidateSchemas()
                    refresh()
                    onSyntaxChanged()
                    showConfirmDelete = null
                    messenger.show(t("插件已删除"), MessageTone.SUCCESS)
                }) { Text(t("删除")) }
            },
            dismissButton = { TextButton(onClick = { showConfirmDelete = null }) { Text(t("取消")) } },
        )
    }

    showDetail?.let { p ->
        AlertDialog(
            onDismissRequest = { showDetail = null },
            title = { Text(p.name, style = MaterialTheme.typography.titleLargeEmphasized) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        t("类型：{0}　版本：{1}", typeLabel(p.type), p.version),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (p.author.isNotBlank()) {
                        Text(
                            t("作者：{0}", p.author), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (p.minAppVersion.isNotBlank()) {
                        Text(
                            t("最低版本：{0}", p.minAppVersion), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(p.description.ifBlank { t("（无描述）") }, style = MaterialTheme.typography.bodyMedium)
                    p.tool?.let { tool ->
                        Spacer(Modifier.height(12.dp))
                        Text(
                            t("AI 工具名：{0}", tool.name), style = MaterialTheme.typography.bodyMediumEmphasized,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (p.permissions.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(t("Host 权限："), style = MaterialTheme.typography.titleSmallEmphasized)
                        Text(
                            p.permissions.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(t("文件："), style = MaterialTheme.typography.titleSmallEmphasized)
                    Spacer(Modifier.height(4.dp))
                    val files = PluginManager.listFiles(context, p.id)
                    files.forEach { f ->
                        Text(
                            "· $f", style = MaterialTheme.typography.bodySmall,
                            color = if (detailText == f) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable {
                                detailText = PluginManager.readText(context, p.id, f)
                            }.padding(vertical = 4.dp),
                        )
                    }
                    detailText?.let { txt ->
                        Spacer(Modifier.height(12.dp))
                        Text(t("内容预览："), style = MaterialTheme.typography.titleSmallEmphasized)
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = roundedShape(12.dp),
                        ) {
                            Text(
                                txt.take(1500),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.padding(12.dp).heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDetail = null }) { Text(t("关闭")) } },
        )
    }

    // 手动运行结果
    runResult?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { runResult = null },
            title = { Text(t("运行结果：{0}", title), style = MaterialTheme.typography.titleLargeEmphasized) },
            text = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = roundedShape(12.dp),
                ) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(12.dp).heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = { TextButton(onClick = {
                clipboard.setText(AnnotatedString(text))
                messenger.show(t("已复制到剪贴板"), MessageTone.SUCCESS)
            }) { Text(t("复制结果")) } },
            dismissButton = { TextButton(onClick = { runResult = null }) { Text(t("关闭")) } },
        )
    }

    if (running) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {},
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(t("插件运行中…"), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {},
        )
    }
}

@Composable
private fun BuiltinExamples(onInstall: (String) -> Unit) {
    val context = LocalContext.current
    val ids = remember { PluginManager.builtinExampleIds(context) }
    if (ids.isEmpty()) return
    Text(t("内置示例："), style = MaterialTheme.typography.titleSmallEmphasized)
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ids.forEach { id ->
            val m = remember(id) {
                runCatching {
                    PluginManager.readText(context, id, PluginManager.MANIFEST)
                        ?.let { org.json.JSONObject(it).optString("name", id) } ?: id
                }.getOrDefault(id)
            }
            Row(
                modifier = Modifier.fillMaxWidth().clip(roundedShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onInstall(id) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.InstallDesktop, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    m, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    Icons.Filled.Add, contentDescription = t("安装"),
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun typeLabel(type: String): String = when (type) {
    "ai_tool" -> t("AI 工具")
    "snippet" -> t("代码片段")
    "prompt" -> t("提示词")
    "theme" -> t("主题")
    "java" -> t("Java 脚本")
    "dex" -> t("DEX 界面插件")
    else -> type
}

/** 类型 → 图标（形状本身即secondary cue，不单靠颜色区分） */
private fun typeIcon(type: String) = when (type) {
    "ai_tool" -> Icons.Filled.Extension
    "snippet" -> Icons.AutoMirrored.Filled.Input
    "prompt" -> Icons.Filled.ContentCopy
    "theme" -> Icons.Filled.Palette
    "java" -> Icons.Filled.Code
    "dex" -> Icons.Filled.Dashboard
    else -> Icons.Filled.Extension
}

/**
 * 类型 → M3 color role 对（容器色, 前景色）。
 * 用 role 而非硬编码 hex：自动适配深色 / 动态取色，且 role 保证 3:1 对比。
 */
@Composable
private fun typeRoles(type: String): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> {
    val c = MaterialTheme.colorScheme
    return when (type) {
        "ai_tool" -> c.primaryContainer to c.onPrimaryContainer
        "snippet" -> c.secondaryContainer to c.onSecondaryContainer
        "prompt" -> c.tertiaryContainer to c.onTertiaryContainer
        "java" -> c.primaryContainer to c.onPrimaryContainer
        "dex" -> c.tertiaryContainer to c.onTertiaryContainer
        else -> c.surfaceContainerHighest to c.onSurfaceVariant
    }
}

@Composable
private fun PluginCard(
    plugin: PluginManifest,
    onToggle: () -> Unit,
    onDetail: () -> Unit,
    onEdit: () -> Unit,
    onInsert: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onRun: (() -> Unit)?,
    /** 自定义主操作（按钮文字 + 动作），用于 java 运行 / dex 打开面板。优先于其他操作。 */
    onPrimary: Pair<String, () -> Unit>? = null,
    onReload: (() -> Unit)? = null,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val (iconContainer, iconTint) = typeRoles(plugin.type)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = roundedShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // 关键修复：Surface 是 BoxScope，必须用 Column 包住各行，否则子 Row 会相互重叠
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(roundedShape(14.dp)).background(iconContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(typeIcon(plugin.type), contentDescription = null,
                        tint = iconTint, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        plugin.name, style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        listOfNotNull(
                            typeLabel(plugin.type),
                            "v${plugin.version}",
                            plugin.author.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(checked = plugin.enabled, onCheckedChange = { onToggle() })
            }

            if (plugin.description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    plugin.description, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(6.dp))

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onDetail) { Text(t("查看详情")) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        onPrimary != null -> FilledTonalButton(onClick = onPrimary.second) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null, Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(onPrimary.first)
                        }
                        onRun != null -> FilledTonalButton(onClick = onRun) {
                            Icon(
                                Icons.Filled.PlayArrow,
                                contentDescription = null, Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(t("运行"))
                        }
                        onInsert != null -> FilledTonalButton(onClick = onInsert) {
                            Icon(Icons.AutoMirrored.Filled.Input, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(t("插入编辑器"))
                        }
                        onCopy != null -> FilledTonalButton(onClick = onCopy) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(t("复制内容"))
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = t("更多"))
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (onReload != null) {
                                DropdownMenuItem(
                                    text = { Text(t("重新加载")) },
                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                                    onClick = { menuExpanded = false; onReload() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(t("编辑")) },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = { menuExpanded = false; onEdit() },
                            )
                            DropdownMenuItem(
                                text = { Text(t("导出")) },
                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                onClick = { menuExpanded = false; onExport() },
                            )
                            DropdownMenuItem(
                                text = { Text(t("删除")) },
                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                onClick = { menuExpanded = false; onDelete() },
                            )
                        }
                    }
                }
            }
        }
    }
}
