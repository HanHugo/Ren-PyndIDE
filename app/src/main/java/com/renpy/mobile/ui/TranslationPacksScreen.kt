package com.renpy.mobile.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.renpy.mobile.i18n.AppLanguage
import com.renpy.mobile.i18n.LanguageOption
import com.renpy.mobile.i18n.Strings
import com.renpy.mobile.i18n.TranslationPack
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 自定义语言包管理界面。
 * - 内置语言 + 用户导入的自定义包统一列出，显示译文覆盖率
 * - 点选任一语言/包即设为当前界面语言（即时生效）
 * - 导入 JSON 翻译包、导出当前字典模板、删除自定义包
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TranslationPacksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()

    var customPacks by remember { mutableStateOf(Strings.listUserPacks(context)) }
    var selectedCode by remember { mutableStateOf(Strings.effectiveCode) }
    var showConfirmDelete by remember { mutableStateOf<TranslationPack?>(null) }
    var showDetail by remember { mutableStateOf<TranslationPack?>(null) }

    fun refresh() { customPacks = Strings.listUserPacks(context) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = runCatching {
                context.contentResolver.openInputStream(uri).use { stream ->
                    requireNotNull(stream) { t("无法读取所选文件") }
                    TranslationPack.fromJson(stream.bufferedReader().use { it.readText() })
                }
            }
            result.onSuccess { pack ->
                Strings.saveUserPack(context, pack)
                refresh()
                messenger.show(t("翻译包已导入：{0}（{1} 条）", pack.name, pack.entries.size), MessageTone.SUCCESS)
            }.onFailure { e ->
                messenger.show(t("翻译包格式错误：{0}", e.message ?: t("无效的 JSON")), MessageTone.ERROR)
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val pack = TranslationPack(
                    code = Strings.effectiveCode,
                    name = t("翻译模板"),
                    entries = Strings.fullSourceTemplate(),
                )
                context.contentResolver.openOutputStream(uri).use { out ->
                    requireNotNull(out) { t("无法写入文件") }
                    out.write(TranslationPack.toJson(pack).toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                withContext(Dispatchers.Main) {
                    messenger.show(t("翻译包模板已导出"), MessageTone.SUCCESS)
                }
            }.onFailure { e ->
                withContext(Dispatchers.Main) {
                    messenger.show(t("导出失败：{0}", e.message ?: ""), MessageTone.ERROR)
                }
            }
        }
    }

    BackHandler { onBack() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(t("语言与翻译"), style = MaterialTheme.typography.headlineMediumEmphasized) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                actions = {
                    IconButton(onClick = { importLauncher.launch("*/*") }) {
                        Icon(Icons.Filled.Add, contentDescription = t("导入翻译包"))
                    }
                },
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
                    t("选择界面语言，或导入自定义翻译包。切换即时生效，无需重启。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
            }

            // 内置语言
            item { SectionTitle(t("内置语言")) }
            items(AppLanguage.translatable, key = { it.code }) { lang ->
                LanguageCard(
                    option = LanguageOption(code = lang.code, name = lang.nativeName),
                    selected = selectedCode == lang.code && Strings.language != AppLanguage.CUSTOM,
                    onClick = {
                        Strings.setLanguage(context, lang)
                        selectedCode = lang.code
                    },
                )
            }

            // 自定义包
            item {
                Spacer(Modifier.height(8.dp))
                SectionTitle(t("自定义翻译包"))
            }
            if (customPacks.isEmpty()) {
                item {
                    Text(
                        t("尚未导入自定义翻译包。点右上角 + 导入 JSON，或先导出模板再修改。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            items(customPacks, key = { "custom_" + it.code }) { pack ->
                LanguageCard(
                    option = LanguageOption(
                        code = pack.code,
                        name = pack.name,
                        isCustom = true,
                        coverage = Strings.coverageOf(pack),
                    ),
                    selected = selectedCode == pack.code && Strings.language == AppLanguage.CUSTOM,
                    onClick = {
                        Strings.setCustomLanguage(context, pack.code)
                        selectedCode = pack.code
                    },
                    onDetail = { showDetail = pack },
                    onDelete = { showConfirmDelete = pack },
                )
            }

            item {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { exportLauncher.launch("renpyndide-${Strings.effectiveCode}.json") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(t("导出当前翻译模板"))
                }
            }
        }
    }

    // 删除确认
    showConfirmDelete?.let { pack ->
        AlertDialog(
            onDismissRequest = { showConfirmDelete = null },
            title = { Text(t("删除翻译包")) },
            text = { Text(t("确定删除「{0}」？删除后该语言将恢复为内置译文。", pack.name)) },
            confirmButton = {
                TextButton(onClick = {
                    Strings.deleteUserPack(context, pack.code)
                    if (selectedCode == pack.code) {
                        Strings.setLanguage(context, AppLanguage.SIMPLIFIED)
                        selectedCode = AppLanguage.SIMPLIFIED.code
                    }
                    refresh()
                    showConfirmDelete = null
                    messenger.show(t("翻译包已删除"), MessageTone.SUCCESS)
                }) { Text(t("删除")) }
            },
            dismissButton = { TextButton(onClick = { showConfirmDelete = null }) { Text(t("取消")) } },
        )
    }

    // 条目详情
    showDetail?.let { pack ->
        AlertDialog(
            onDismissRequest = { showDetail = null },
            title = { Text(pack.name) },
            text = {
                Column {
                    Text(
                        t("语言代码：{0}　条目：{1}", pack.code, pack.entries.size.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        pack.entries.entries.take(12).joinToString("\n") { "${it.key} → ${it.value}" } +
                            if (pack.entries.size > 12) "\n…" else "",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 16,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showDetail = null }) { Text(t("关闭")) } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun LanguageCard(
    option: LanguageOption,
    selected: Boolean,
    onClick: () -> Unit,
    onDetail: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    Surface(
        color = container,
        shape = roundedShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Language,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(option.name, style = MaterialTheme.typography.bodyLarge)
                if (option.isCustom) {
                    Text(
                        t("覆盖率 {0}%", (option.coverage * 100).toInt().toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        progress = { option.coverage },
                        modifier = Modifier.fillMaxWidth().height(4.dp).padding(top = 4.dp),
                    )
                }
            }
            if (selected) {
                Icon(Icons.Filled.Check, contentDescription = t("已选中"), tint = MaterialTheme.colorScheme.primary)
            }
            if (onDetail != null) {
                IconButton(onClick = onDetail) {
                    Icon(Icons.Filled.Visibility, contentDescription = t("查看条目"))
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = t("删除"))
                }
            }
        }
    }
}
