package com.renpy.mobile.ui.visual

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.visual.VisualCharacter
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualMenuChoice
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.i18n.t

/**
 * 节点检查器：底部抽屉编辑选中节点字段（平台 ModalBottomSheet，自带跟手与速度感知关闭）。
 * 字段逐字实时写回状态层；撤销快照在抽屉打开时由调用方压一次，整段编辑可一键撤销。
 * 触控目标 ≥48dp；长内容可滚动，抽屉高度封顶避免遮满画布。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeInspectorSheet(
    node: VisualNode,
    graph: VisualGraph,
    characters: List<VisualCharacter>,
    imageNames: List<String>,
    labelNames: List<String>,
    onUpdate: ((VisualNode) -> VisualNode) -> Unit,
    onRemoveMenuChoice: (Int) -> Unit,
    onOpenStage: () -> Unit,
    onDisconnectPort: (port: String) -> Unit,
    onDeleteNode: () -> Unit,
    onDismiss: () -> Unit,
    onPickFromGallery: (() -> Unit)? = null,
    screenNames: List<String> = emptyList(),
    onCreateScreen: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = nodeIcon(node.type),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = nodeTypeLabel(node.type),
                    style = MaterialTheme.typography.titleLargeEmphasized,
                )
                Spacer(Modifier.weight(1f))
                if (node.type != VisualNodeType.START) {
                    IconButton(onClick = onDeleteNode) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = t("删除节点"),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = t("关闭"))
                }
            }
            Spacer(Modifier.height(8.dp))

            if (node.type in setOf(
                    VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE,
                    VisualNodeType.DIALOGUE, VisualNodeType.NARRATION,
                )
            ) {
                Button(onClick = onOpenStage, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.TheaterComedy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("舞台预览 / 摆位"))
                }
                Spacer(Modifier.height(12.dp))
            }

            Field(
                label = t("标题（可选，仅画布显示）"),
                value = node.title,
                onChange = { v -> onUpdate { it.copy(title = v) } },
            )

            when (node.type) {
                VisualNodeType.START -> Hint(t("图入口，对应 label 的第一行。拖底部端口连到第一个剧情节点。"))
                VisualNodeType.DIALOGUE -> {
                    if (characters.isNotEmpty()) {
                        Text(t("角色"), style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            characters.forEach { ch ->
                                FilterChip(
                                    selected = node.characterId == ch.id,
                                    onClick = {
                                        onUpdate { it.copy(characterId = ch.id, speaker = ch.varName) }
                                    },
                                    label = { Text("${ch.name} (${ch.varName})") },
                                    modifier = Modifier.padding(end = 6.dp).heightIn(min = 48.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Field(
                        label = t("说话人变量名（如 e）"),
                        value = node.speaker,
                        onChange = { v -> onUpdate { it.copy(speaker = v, characterId = "") } },
                    )
                    Field(
                        label = t("对话文本"),
                        value = node.text,
                        onChange = { v -> onUpdate { it.copy(text = v) } },
                        minLines = 2,
                    )
                }
                VisualNodeType.NARRATION -> Field(
                    label = t("旁白文本"),
                    value = node.text,
                    onChange = { v -> onUpdate { it.copy(text = v) } },
                    minLines = 2,
                )
                VisualNodeType.MENU -> {
                    Field(
                        label = t("菜单提示（可选）"),
                        value = node.menuPrompt,
                        onChange = { v -> onUpdate { it.copy(menuPrompt = v) } },
                    )
                    Text(t("选项"), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    node.menuChoices.forEachIndexed { index, choice ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "${index + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(24.dp),
                            )
                            OutlinedTextField(
                                value = choice.text,
                                onValueChange = { v ->
                                    onUpdate { n ->
                                        n.copy(menuChoices = n.menuChoices.mapIndexed { i, c ->
                                            if (i == index) c.copy(text = v) else c
                                        })
                                    }
                                },
                                label = { Text(t("选项文本")) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onRemoveMenuChoice(index) },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = t("删除选项"))
                            }
                        }
                        OutlinedTextField(
                            value = choice.condition,
                            onValueChange = { v ->
                                onUpdate { n ->
                                    n.copy(menuChoices = n.menuChoices.mapIndexed { i, c ->
                                        if (i == index) c.copy(condition = v) else c
                                    })
                                }
                            },
                            label = { Text(t("显示条件 if（可选）")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(start = 24.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    TextButton(
                        onClick = {
                            onUpdate { n ->
                                n.copy(menuChoices = n.menuChoices + VisualMenuChoice(t("新选项")))
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(t("添加选项"))
                    }
                    Hint(t("每个选项底部有独立端口，可拖底部圆点连出、也可从别的卡片顶部圆点拖到这里；双击连线可断开，或用下方「断开」按钮。"))
                }
                VisualNodeType.JUMP, VisualNodeType.CALL -> {
                    Field(
                        label = t("目标 label"),
                        value = node.targetLabel,
                        onChange = { v -> onUpdate { it.copy(targetLabel = v.trim()) } },
                    )
                    ChipRow(
                        items = labelNames,
                        selected = node.targetLabel,
                        onPick = { v -> onUpdate { it.copy(targetLabel = v) } },
                    )
                }
                VisualNodeType.RETURN -> Hint(t("从当前 label 返回。"))
                VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE -> {
                    Field(
                        label = t("图片名（如 bg room / eileen happy）"),
                        value = node.imageName,
                        onChange = { v -> onUpdate { it.copy(imageName = v) } },
                    )
                    ChipRow(
                        items = imageNames,
                        selected = node.imageName,
                        onPick = { v -> onUpdate { it.copy(imageName = v) } },
                    )
                    if (onPickFromGallery != null) {
                        OutlinedButton(
                            onClick = onPickFromGallery,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        ) { Text("从相册选择图片并导入工程") }
                    }
                    if (node.type != VisualNodeType.HIDE) {
                        Field(
                            label = t("位置 at（left / center / right 或 transform 名）"),
                            value = node.atPosition,
                            onChange = { v -> onUpdate { it.copy(atPosition = v.trim()) } },
                        )
                        ChipRow(
                            items = listOf("left", "center", "right"),
                            selected = node.atPosition,
                            onPick = { v -> onUpdate { it.copy(atPosition = v) } },
                        )
                    }
                    Field(
                        label = t("图层 onlayer（可选）"),
                        value = node.layer,
                        onChange = { v -> onUpdate { it.copy(layer = v.trim()) } },
                    )
                    Field(
                        label = t("转场 with（dissolve / fade，可选）"),
                        value = node.transition,
                        onChange = { v -> onUpdate { it.copy(transition = v.trim()) } },
                    )
                    ChipRow(
                        items = listOf("dissolve", "fade", "moveinright", "moveinleft"),
                        selected = node.transition,
                        onPick = { v -> onUpdate { it.copy(transition = v) } },
                    )
                }
                VisualNodeType.ASSIGN -> {
                    Field(
                        label = t("变量名"),
                        value = node.expression,
                        onChange = { v -> onUpdate { it.copy(expression = v.trim()) } },
                    )
                    Field(
                        label = t("值表达式（如 affection + 1）"),
                        value = node.valueExpression,
                        onChange = { v -> onUpdate { it.copy(valueExpression = v) } },
                    )
                }
                VisualNodeType.CONDITION -> {
                    Field(
                        label = t("条件表达式（如 affection > 0）"),
                        value = node.expression,
                        onChange = { v -> onUpdate { it.copy(expression = v) } },
                    )
                    Hint(t("「真」「假」端口分别连两个分支，「汇合」连分支后的共同剧情。"))
                }
                VisualNodeType.PAUSE -> Field(
                    label = t("等待秒数（留空为点击继续）"),
                    value = node.expression,
                    onChange = { v -> onUpdate { it.copy(expression = v.trim()) } },
                )
                VisualNodeType.COMMENT -> Field(
                    label = t("注释"),
                    value = node.text,
                    onChange = { v -> onUpdate { it.copy(text = v) } },
                    minLines = 2,
                )
                VisualNodeType.PYTHON -> Field(
                    label = t("Ren'Py 语句原文（多行保留缩进，Python 用 $ 或 python: 块）"),
                    value = node.text,
                    onChange = { v -> onUpdate { it.copy(text = v) } },
                    minLines = 3,
                )
                VisualNodeType.SCREEN -> {
                    Text(t("调用方式"), style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(selected = node.screenMode == "call", onClick = { onUpdate { it.copy(screenMode = "call") } }, label = { Text("call 等操作完") })
                        FilterChip(selected = node.screenMode == "show", onClick = { onUpdate { it.copy(screenMode = "show") } }, label = { Text("show 显示") })
                        FilterChip(selected = node.screenMode == "hide", onClick = { onUpdate { it.copy(screenMode = "hide") } }, label = { Text("hide 关闭") })
                    }
                    Spacer(Modifier.height(8.dp))
                    Field(
                        label = "screen 界面名称（英文标识符，如 main_menu）",
                        value = node.screenName,
                        onChange = { v -> onUpdate { it.copy(screenName = v.trim()) } },
                    )
                    ChipRow(items = screenNames, selected = node.screenName, onPick = { v -> onUpdate { it.copy(screenName = v) } })
                    val args = node.extra["screenArgs"] as? String ?: ""
                    Field(
                        label = "参数（可选，如 flag=True）",
                        value = args,
                        onChange = { v -> onUpdate { it.copy(extra = it.extra + ("screenArgs" to v.trim())) } },
                    )
                    Hint("call screen 会打开界面并等玩家触发 Return 等动作后返回，继续执行后面的节点；show screen 只显示界面不阻塞剧情。界面本身的布局需在项目 .rpy 的 screen 名称: 块中定义（导入原脚本时会原样保留到 05_ve_raw_top_level.rpy）。")
                    if (onCreateScreen != null) {
                        val sName = node.screenName.trim()
                        if (sName.isNotBlank() && sName !in screenNames) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { onCreateScreen(sName) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("在工程中创建 $sName 界面骨架")
                            }
                            Hint("当前工程还没有这个 screen 的定义，运行时会跳过或报错。点此会在 game/ve_screens.rpy 生成带返回按钮的基础界面骨架。")
                        }
                    }
                }
            }

            // 出边管理：断开连线（端口拖拽只能替换，这里给显式断开）
            val outgoing = graph.edges.filter { it.fromNodeId == node.id }
            if (outgoing.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(t("连线"), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                outgoing.forEach { edge ->
                    val target = graph.nodeById(edge.toNodeId)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "${portDisplayName(edge.port)} → " +
                                (target?.let { nodeTypeLabel(it.type) } ?: "?") +
                                (target?.title?.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { onDisconnectPort(edge.port) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.error,
                            ),
                        ) {
                            Icon(Icons.Filled.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(t("断开"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    minLines: Int = 1,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = minLines == 1,
        minLines = minLines,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun ChipRow(items: List<String>, selected: String, onPick: (String) -> Unit) {
    if (items.isEmpty()) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.take(24).forEach { item ->
            FilterChip(
                selected = item == selected,
                onClick = { onPick(item) },
                label = { Text(item) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
}

private fun portDisplayName(port: String): String = when {
    port == "next" -> t("下一步/汇合")
    port == "true" -> t("真")
    port == "false" -> t("假")
    port.startsWith("choice:") -> t("选项") + " " + ((port.removePrefix("choice:").toIntOrNull() ?: 0) + 1)
    else -> port
}
