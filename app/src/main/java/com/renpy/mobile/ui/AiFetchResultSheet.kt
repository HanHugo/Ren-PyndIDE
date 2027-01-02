package com.renpy.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class AiFetchSheetMode { MODELS, BALANCE }

/**
 * 获取模型 / 查询余额专用底部弹窗（与测试日志彻底分开）：
 * - 模型弹窗：圆角搜索框 + 数量副标题 + 卡片单选列表，点选即填入保存；失败用独立提示卡 + 重试按钮。
 * - 余额弹窗：大号余额主卡片 + 分项明细 + 成功状态胶囊，原始返回默认折叠；失败同样给重试按钮。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiFetchResultSheet(
    mode: AiFetchSheetMode,
    loading: Boolean,
    models: List<String>?,
    modelsError: String?,
    balanceOk: Boolean,
    balanceDisplay: String?,
    balanceRaw: String,
    currentModel: String,
    onPickModel: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var rawExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (mode == AiFetchSheetMode.MODELS) "选择模型" else "账户余额",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (mode == AiFetchSheetMode.MODELS) "从服务商拉取可用模型，点击即可填入"
                        else "实时查询当前 API Key 对应的账户额度",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭")
                }
            }
            Spacer(Modifier.height(14.dp))

            if (mode == AiFetchSheetMode.MODELS) {
                val loadFailed = !loading && (modelsError != null || models.isNullOrEmpty())
                when {
                    loading -> {
                        SheetLoadingBlock("正在获取模型列表…")
                    }
                    loadFailed -> {
                        SheetErrorCard(
                            title = "模型列表拉取失败",
                            message = modelsError ?: "服务商返回了空的模型列表，请检查 API 地址、模型权限或服务商是否支持模型列表接口。",
                            retryLabel = "重新获取",
                            onRetry = onRetry,
                        )
                    }
                    else -> {
                        val allModels = models.orEmpty()
                        val filtered = allModels.filter { query.isBlank() || it.contains(query, ignoreCase = true) }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("搜索模型名称") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = "清空")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(26.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (query.isBlank()) "共 ${allModels.size} 个可用模型"
                            else "找到 ${filtered.size} / ${allModels.size} 个匹配模型",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                        )
                        if (filtered.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "没有匹配「$query」的模型",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(filtered) { id ->
                                    val selected = id == currentModel
                                    Surface(
                                        onClick = { onPickModel(id) },
                                        shape = RoundedCornerShape(18.dp),
                                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = id,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (selected) {
                                                    Spacer(Modifier.height(2.dp))
                                                    Text(
                                                        "当前使用",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            RadioButton(selected = selected, onClick = null)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                when {
                    loading -> {
                        SheetLoadingBlock("正在查询账户余额…")
                    }
                    !balanceOk || balanceDisplay.isNullOrBlank() -> {
                        SheetErrorCard(
                            title = "余额查询失败",
                            message = balanceDisplay?.takeIf { it.isNotBlank() }
                                ?: "该服务商可能不支持标准余额接口，或 API Key 无查询权限。",
                            retryLabel = "重新查询",
                            onRetry = onRetry,
                        )
                    }
                    else -> {
                        BalanceHeroCard(balanceDisplay)
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(8.dp).clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "查询成功 · 数据来自服务商接口",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (balanceRaw.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            TextButton(onClick = { rawExpanded = !rawExpanded }) {
                                Text(if (rawExpanded) "收起原始返回" else "查看接口原始返回")
                            }
                            if (rawExpanded) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = balanceRaw.take(4000),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .heightIn(max = 200.dp)
                                                .verticalScroll(rememberScrollState())
                                                .padding(12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetLoadingBlock(text: String) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(18.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SheetErrorCard(
    title: String,
    message: String,
    retryLabel: String,
    onRetry: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onRetry,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(retryLabel)
            }
        }
    }
}

@Composable
private fun BalanceHeroCard(display: String) {
    val clean = display.replace("✓", "").trim()
    val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val first = lines.firstOrNull().orEmpty()
    val amountMatch = Regex("[¥$]\\s*\\d[\\d.,]*").find(first)
    val heroValue = when {
        amountMatch != null -> amountMatch.value
        else -> first.substringBefore('（').substringBefore('(').take(48)
    }
    val detailText = buildString {
        val paren = first.substringAfter('（', "").substringBeforeLast('）', "")
            .ifBlank { first.substringAfter('(', "").substringBeforeLast(')', "") }
        if (paren.isNotBlank()) append(paren)
        lines.drop(1).forEach { extra ->
            if (isNotEmpty()) append('\n')
            append(extra)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                ),
            )
            .padding(24.dp),
    ) {
        Column {
            Text(
                "当前可用额度",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                heroValue,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (detailText.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    detailText.replace("，", "  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
