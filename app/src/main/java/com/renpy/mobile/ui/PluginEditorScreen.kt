package com.renpy.mobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.renpy.mobile.engine.AiToolBridge
import com.renpy.mobile.i18n.t
import com.renpy.mobile.plugin.InstallResult
import com.renpy.mobile.plugin.PluginManager
import com.renpy.mobile.plugin.PluginManifest
import com.renpy.mobile.plugin.PluginToolSpec
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import com.renpy.mobile.ui.theme.roundedShape
import org.json.JSONObject

/**
 * 插件编辑器：在设备上新建或编辑插件。
 * - 新建：填元数据 + 主文件模板；ai_tool 另填工具名/描述
 * - 编辑：改元数据 + 主文件内容；保存写回磁盘
 *
 * 视觉：元数据与主文件分卡片分组；类型用可换行的 FilterChip（窄屏不溢出）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginEditorScreen(
    pluginId: String?,
    onBack: () -> Unit,
    onChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val isNew = pluginId == null
    val existing = if (!isNew) PluginManager.get(context, pluginId!!) else null

    var id by remember { mutableStateOf(existing?.id ?: "") }
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var type by remember { mutableStateOf(existing?.type ?: "snippet") }
    var version by remember { mutableStateOf(existing?.version ?: "1.0") }
    var author by remember { mutableStateOf(existing?.author ?: "") }
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var toolName by remember { mutableStateOf(existing?.tool?.name ?: "") }
    var toolDesc by remember { mutableStateOf(existing?.tool?.description ?: "") }
    // host 能力权限（ai_tool 类型可勾选）
    var permissions by remember {
        mutableStateOf(existing?.permissions?.toSet() ?: emptySet())
    }

    val contentFile = PluginManager.contentFile(type)
    var fileText by remember(type, pluginId) {
        mutableStateOf(
            if (existing != null) {
                val f = PluginManager.contentFile(existing.type)
                if (f != null) PluginManager.readText(context, existing.id, f) ?: "" else ""
            } else {
                defaultTemplate(type)
            }
        )
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    fun save() {
        when {
            id.isBlank() && isNew -> {
                messenger.show(t("请填写插件 id"), MessageTone.ERROR); return
            }
            name.isBlank() -> {
                messenger.show(t("请填写插件名称"), MessageTone.ERROR); return
            }
            !isNew && existing == null -> {
                messenger.show(t("插件不存在"), MessageTone.ERROR); return
            }
        }
        val tool = if (type == "ai_tool" && toolName.isNotBlank()) {
            PluginToolSpec(
                name = toolName.trim(),
                description = toolDesc.trim(),
                inputSchema = existing?.tool?.inputSchema
                    ?: JSONObject().put("type", "object").put("properties", JSONObject()),
            )
        } else null
        val manifest = PluginManifest(
            id = id.trim(),
            name = name.trim(),
            type = type,
            version = version.trim().ifBlank { "1.0" },
            author = author.trim(),
            description = description.trim(),
            enabled = existing?.enabled ?: true,
            tool = tool,
            permissions = permissions.toList(),
        )
        val file = PluginManager.contentFile(type)
        val ok = if (isNew) {
            val files = if (file != null) mapOf(file to fileText) else emptyMap()
            when (val r = PluginManager.create(context, manifest, files)) {
                is InstallResult.Success -> true
                is InstallResult.Failure -> {
                    messenger.show(t("创建失败：{0}", r.message), MessageTone.ERROR)
                    false
                }
            }
        } else {
            val wroteFile = if (file != null) PluginManager.writeText(context, manifest.id, file, fileText) else true
            PluginManager.updateMeta(context, manifest)
            wroteFile
        }
        if (ok) {
            AiToolBridge.invalidateSchemas()
            onChanged()
            messenger.show(t("插件已保存"), MessageTone.SUCCESS)
            onBack()
        } else if (!isNew) {
            messenger.show(t("保存失败"), MessageTone.ERROR)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        if (isNew) t("新建插件") else t("编辑插件"),
                        style = MaterialTheme.typography.headlineMediumEmphasized,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                actions = {
                    IconButton(onClick = { save() }) {
                        Icon(Icons.Filled.Save, contentDescription = t("保存"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            // 卡片一：基本信息
            FormCard(title = t("基本信息")) {
                OutlinedTextField(
                    value = id, onValueChange = { id = it },
                    label = { Text(t("插件 id（唯一标识）")) },
                    enabled = isNew, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = roundedShape(12.dp),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text(t("名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = roundedShape(12.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(t("类型"), style = MaterialTheme.typography.titleSmallEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                // FlowRow 让类型芯片在窄屏自动折行，避免溢出
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    PluginManager.TYPES.forEach { tp ->
                        FilterChip(
                            selected = type == tp,
                            onClick = { type = tp; fileText = defaultTemplate(tp) },
                            enabled = isNew,
                            label = {
                                Text(when (tp) {
                                    "ai_tool" -> t("AI 工具")
                                    "snippet" -> t("代码片段")
                                    "prompt" -> t("提示词")
                                    "theme" -> t("主题")
                                    "java" -> t("Java 脚本")
                                    "dex" -> t("DEX 界面插件")
                                    else -> tp
                                })
                            },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = version, onValueChange = { version = it },
                        label = { Text(t("版本")) }, singleLine = true,
                        modifier = Modifier.weight(1f), shape = roundedShape(12.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    OutlinedTextField(
                        value = author, onValueChange = { author = it },
                        label = { Text(t("作者")) }, singleLine = true,
                        modifier = Modifier.weight(1f), shape = roundedShape(12.dp),
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = description, onValueChange = { description = it },
                    label = { Text(t("描述")) }, modifier = Modifier.fillMaxWidth(),
                    shape = roundedShape(12.dp),
                )
            }

            // AI 工具专属字段
            if (type == "ai_tool") {
                Spacer(Modifier.height(16.dp))
                FormCard(title = t("AI 工具设置")) {
                    OutlinedTextField(
                        value = toolName, onValueChange = { toolName = it },
                        label = { Text(t("AI 工具名（供助手调用）")) },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        shape = roundedShape(12.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = toolDesc, onValueChange = { toolDesc = it },
                        label = { Text(t("工具描述")) }, modifier = Modifier.fillMaxWidth(),
                        shape = roundedShape(12.dp),
                    )
                }
            }

            // host 能力权限（仅 ai_tool 有意义）
            if (type == "ai_tool") {
                Spacer(Modifier.height(16.dp))
                FormCard(title = t("Host 能力权限")) {
                    Text(
                        t("勾选后，插件脚本可通过 context[\"host\"].call(能力名) 调用对应的 App 底层功能。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        com.renpy.mobile.plugin.HostBridge.ALL_PERMISSIONS.forEach { perm ->
                            FilterChip(
                                selected = perm in permissions || "*" in permissions,
                                onClick = {
                                    permissions = if (perm == "*") {
                                        if ("*" in permissions) emptySet() else setOf("*")
                                    } else if (perm in permissions) permissions - perm
                                    else permissions + perm
                                },
                                label = {
                                    Text(if (perm == "*") t("全部（*）") else perm)
                                },
                            )
                        }
                    }
                }
            }

            // 卡片：主文件
            Spacer(Modifier.height(16.dp))
            FormCard(title = if (contentFile != null) t("主文件：{0}", contentFile) else t("该类型没有主文件")) {
                if (contentFile != null) {
                    OutlinedTextField(
                        value = fileText, onValueChange = { fileText = it },
                        label = { Text(contentFile) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        shape = roundedShape(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            TextButton(onClick = onBack, modifier = Modifier.align(Alignment.End)) {
                Text(t("取消"))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 表单分组卡片：标题 + 内容，统一 surfaceContainerLow 容器。 */
@Composable
private fun FormCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = roundedShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

private fun defaultTemplate(type: String): String = when (type) {
    "ai_tool" -> """
        |# AI 工具插件：实现 run(arguments, context) -> dict
        |# 调用 App 底层能力（需在编辑器勾选对应权限）：
        |#   host = context["host"]
        |#   info = host.call("app_info")
        |#   sdk  = host.call("sdk_status")
        |#   host.call("show_message", text="你好！")
        |def run(arguments, context):
        |    info = context["host"].call("app_info")
        |    return {"ok": True, "result": info.get("result", info)}
    """.trimMargin()
    "snippet" -> "# 在此填写可插入编辑器的代码片段\n"
    "prompt" -> "在此填写可复用的提示词\n"
    "java" -> """
        |// Java 脚本插件：用 Java 语法编写，手机上直接解释运行。
        |// 宿主已注入全局方法：sdkStatus() / appInfo() / listProjects() / log() / toast() 等。
        |// 需要权限的能力请在编辑器勾选 permissions（如 file.read / build_apk 对应的 project.build）。
        |
        |void onStart() {
        |    log("Java 插件已启动");
        |    String status = sdkStatus();
        |    log("SDK 状态: " + status);
        |    addItem("检测环境", "onCheck");   // 注册到插件菜单
        |}
        |
        |void onCheck() {
        |    String status = sdkStatus();
        |    log("检测结果: " + status);
        |    toast("环境检测完成");
        |}
        |
        |void onStop() {
        |    log("Java 插件已停止");
        |}
    """.trimMargin()
    "theme" -> """
        |{
        |  "keyword": "#C792EA",
        |  "string": "#C3E88D",
        |  "comment": "#6B8096",
        |  "number": "#F78C6C",
        |  "function": "#82AAFF",
        |  "variable": "#FFCB6B",
        |  "plain": "#E6E1EB"
        |}
    """.trimMargin()
    else -> ""
}
