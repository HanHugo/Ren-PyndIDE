package com.renpy.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.engine.AiToolBridge
import com.renpy.mobile.i18n.t
import com.renpy.mobile.plugin.PluginManager
import com.renpy.mobile.plugin.PluginManifest
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 插件管理界面：全程设备端，不依赖服务器。
 * - 列出已装插件（AI 工具 / 代码片段 / 提示词 / 主题），支持启用/禁用
 * - 从本地 zip 导入插件、查看详情、删除
 * - snippet / prompt 类型可一键复制内容
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var plugins by remember { mutableStateOf(PluginManager.list(context)) }
    var showConfirmDelete by remember { mutableStateOf<PluginManifest?>(null) }
    var showDetail by remember { mutableStateOf<PluginManifest?>(null) }

    fun refresh() { plugins = PluginManager.list(context) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { PluginManager.installFromZip(context, uri) }
            }
            result.onSuccess { p ->
                AiToolBridge.invalidateSchemas()
                refresh()
                messenger.show(t("插件已导入：{0}", p.name), MessageTone.SUCCESS)
            }.onFailure { e ->
                messenger.show(t("插件导入失败：{0}", e.message ?: t("无效的插件包")), MessageTone.ERROR)
            }
        }
    }

    fun copyContent(p: PluginManifest) {
        val file = when (p.type) {
            "snippet" -> PluginManager.SNIPPET_TXT
            "prompt" -> PluginManager.PROMPT_TXT
            else -> null
        }
        val text = if (file != null) PluginManager.readText(context, p.id, file) else null
        if (text.isNullOrBlank()) {
            messenger.show(t("该插件没有可复制的内容"), MessageTone.INFO)
        } else {
            clipboard.setText(AnnotatedString(text))
            messenger.show(t("已复制到剪贴板"), MessageTone.SUCCESS)
        }
    }

    BackHandler { onBack() }

    Scaffold(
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
                        Icon(Icons.Filled.Add, contentDescription = t("导入插件"))
                    }
                },
                scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState()),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            item {
                Text(
                    t("插件在本地运行，无需服务器。AI 工具插件启用后即可被助手调用；代码片段与提示词可一键复制。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
            }

            if (plugins.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Extension, contentDescription = null,
                                modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.height(12.dp))
                            Text(t("还没有安装插件"), style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                t("点右上角 + 导入 .zip 插件包。插件是一个包含 manifest.json 的文件夹压缩后得到的 zip。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            items(plugins, key = { it.id }) { p ->
                PluginCard(
                    plugin = p,
                    onToggle = {
                        PluginManager.setEnabled(context, p.id, !p.enabled)
                        AiToolBridge.invalidateSchemas()
                        refresh()
                    },
                    onDetail = { showDetail = p },
                    onCopy = if (p.type == "snippet" || p.type == "prompt") { { copyContent(p) } } else null,
                    onDelete = { showConfirmDelete = p },
                )
            }
        }
    }

    showConfirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { showConfirmDelete = null },
            title = { Text(t("删除插件")) },
            text = { Text(t("确定删除「{0}」？此操作不可恢复。", p.name)) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching {
                        PluginManager.delete(context, p.id)
                        AiToolBridge.invalidateSchemas()
                        refresh()
                    }.onFailure { e ->
                        messenger.show(t("删除失败：{0}", e.message ?: ""), MessageTone.ERROR)
                    }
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
            title = { Text(p.name) },
            text = {
                Column {
                    Text(
                        t("类型：{0}　版本：{1}", typeLabel(p.type), p.version),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (p.author.isNotBlank()) {
                        Text(t("作者：{0}", p.author), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(p.description.ifBlank { t("（无描述）") }, style = MaterialTheme.typography.bodyMedium)
                    p.tool?.let { tool ->
                        Spacer(Modifier.height(10.dp))
                        Text(t("AI 工具名：{0}", tool.name), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDetail = null }) { Text(t("关闭")) } },
        )
    }
}

@Composable
private fun typeLabel(type: String): String = when (type) {
    "ai_tool" -> t("AI 工具")
    "snippet" -> t("代码片段")
    "prompt" -> t("提示词")
    "theme" -> t("主题")
    else -> type
}

@Composable
private fun PluginCard(
    plugin: PluginManifest,
    onToggle: () -> Unit,
    onDetail: () -> Unit,
    onCopy: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val container = if (plugin.enabled) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    Surface(
        color = container,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onDetail),
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Extension, contentDescription = null,
                    tint = if (plugin.enabled) MaterialTheme.colorScheme.primary
                           else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(plugin.name, style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${typeLabel(plugin.type)} · v${plugin.version}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (plugin.description.isNotBlank()) {
                    Text(plugin.description, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Switch(checked = plugin.enabled, onCheckedChange = { onToggle() })
            IconButton(onClick = onDetail) {
                Icon(Icons.Filled.Visibility, contentDescription = t("查看详情"))
            }
            if (onCopy != null) {
                IconButton(onClick = onCopy) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = t("复制内容"))
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = t("删除"))
            }
        }
    }
}
