package com.renpy.mobile.ui.visual

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 简单模式的编辑抽屉与添加抽屉：与高级模式同样使用 ModalBottomSheet（画布 UI 完全不变），
 * 只把字段文案和可添加项换成不懂代码的人也能看懂的中文。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleNodeSheet(
    node: VisualNode,
    graph: com.renpy.mobile.core.visual.VisualGraph,
    ui: VisualEditorState.UiState,
    editorState: VisualEditorState,
    imageNames: List<String>,
    audioPaths: List<String>,
    onOpenStage: () -> Unit,
    onDeleteNode: () -> Unit,
    onDismiss: () -> Unit,
    onPickFromGallery: ((VisualNodeType) -> Unit)? = null,
    screenNames: List<String> = emptyList(),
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
                    imageVector = if (simpleIsMusic(node)) Icons.Filled.PlayArrow else nodeIcon(node.type),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(simpleNodeTitle(node), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                if (node.type != VisualNodeType.START) {
                    IconButton(onClick = onDeleteNode) {
                        Icon(
                            Icons.Filled.Delete, contentDescription = "删除这张卡片",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭")
                }
            }
            if (node.type in setOf(
                    VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE,
                    VisualNodeType.DIALOGUE, VisualNodeType.NARRATION,
                )
            ) {
                TextButton(onClick = onOpenStage, contentPadding = PaddingValues(0.dp)) {
                    Icon(Icons.Filled.TheaterComedy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("舞台预览 / 摆位置")
                }
            }
            Spacer(Modifier.height(8.dp))

            SimpleFields(
                node = node, graph = graph, ui = ui, editorState = editorState,
                imageNames = imageNames, audioPaths = audioPaths,
                onPickFromGallery = onPickFromGallery,
                screenNames = screenNames,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleAddNodeSheet(
    onPick: (type: VisualNodeType, music: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    data class Entry(val name: String, val desc: String, val type: VisualNodeType, val music: Boolean = false)
    val items = listOf(
        Entry("角色说话", "某个人说一句台词", VisualNodeType.DIALOGUE),
        Entry("旁白", "画面上出现一段文字", VisualNodeType.NARRATION),
        Entry("选项分支", "让玩家做选择，各走不同剧情", VisualNodeType.MENU),
        Entry("换背景", "切换背景图片", VisualNodeType.SCENE),
        Entry("显示立绘", "在左边/中间/右边放出人物图", VisualNodeType.SHOW),
        Entry("隐藏立绘", "把立绘撤下去", VisualNodeType.HIDE),
        Entry("跳转剧情", "直接跳到另一个段落", VisualNodeType.JUMP),
        Entry("放音乐", "播放背景音乐或音效", VisualNodeType.PYTHON, music = true),
        Entry("等待几秒", "停一下再继续", VisualNodeType.PAUSE),
        Entry("文字备注", "只给自己看的说明，不影响游戏", VisualNodeType.COMMENT),
    )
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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("添加一张卡片", style = MaterialTheme.typography.titleMedium)
            Text(
                "点下面任意一项即可加到画布上（选中了别的卡片时会自动连在它后面），卡片可以按住随便拖动。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            items.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    pair.forEach { entry ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = roundedShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clip(roundedShape(12.dp))
                                .clickable {
                                    onDismiss()
                                    onPick(entry.type, entry.music)
                                },
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    entry.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    entry.desc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SimpleFields(
    node: VisualNode,
    graph: com.renpy.mobile.core.visual.VisualGraph,
    ui: VisualEditorState.UiState,
    editorState: VisualEditorState,
    imageNames: List<String>,
    audioPaths: List<String>,
    onPickFromGallery: ((VisualNodeType) -> Unit)? = null,
    screenNames: List<String> = emptyList(),
) {
    val chars = ui.project.characters
    val graphOptions = ui.project.graphs.map { it.label to editorState.displayNameOf(it) }
    val fieldUpdate: ((VisualNode) -> VisualNode) -> Unit = { editorState.updateNode(node.id, it) }

    when {
        simpleIsMusic(node) -> {
            val t = node.text.trim()
            val mode = when {
                t.startsWith("stop music") -> "stop"
                t.startsWith("play sound") -> "sound"
                else -> "music"
            }
            val currentFile = t.substringAfter("\"", "").substringBeforeLast("\"", "")
            val apply: (String, String) -> Unit = { m, file ->
                val cmd = when (m) {
                    "stop" -> "stop music"
                    "sound" -> "play sound \"${file.replace("\"", "")}\""
                    else -> "play music \"${file.replace("\"", "")}\""
                }
                fieldUpdate { it.copy(text = cmd) }
            }
            Text("音乐类型", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == "music", onClick = { apply("music", currentFile) }, label = { Text("背景音乐") })
                FilterChip(selected = mode == "sound", onClick = { apply("sound", currentFile) }, label = { Text("音效") })
                FilterChip(selected = mode == "stop", onClick = { apply("stop", currentFile) }, label = { Text("停止音乐") })
            }
            if (mode != "stop") {
                Spacer(Modifier.height(8.dp))
                SheetDropdown(
                    label = "选工程里的音频文件",
                    current = currentFile.ifBlank { "点击选择音频" },
                    options = (audioPaths + listOf(currentFile).filter { it.isNotBlank() }).distinct().map { it to it },
                    onSelect = { apply(mode, it) },
                )
                OutlinedTextField(
                    value = currentFile,
                    onValueChange = { apply(mode, it) },
                    label = { Text("音频路径（如 bgm/day.ogg）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }

        node.type == VisualNodeType.DIALOGUE -> {
            val options = chars.map { it.id to "${it.name.ifEmpty { it.varName }}（${it.varName}）" } +
                listOf("__none" to "不指定角色（改成旁白）")
            SheetDropdown(
                label = "谁在说",
                current = when {
                    node.characterId.isNotEmpty() -> chars.firstOrNull { it.id == node.characterId }
                        ?.let { "${it.name.ifEmpty { it.varName }}（${it.varName}）" } ?: "当前角色"
                    node.speaker.isNotEmpty() -> node.speaker
                    else -> "点这里选择角色"
                },
                options = options,
                onSelect = { v ->
                    if (v == "__none") fieldUpdate { it.copy(type = VisualNodeType.NARRATION, characterId = "", speaker = "") }
                    else fieldUpdate { it.copy(characterId = v, speaker = "") }
                },
            )
            NewRoleInlineButton(editorState) { id -> fieldUpdate { it.copy(characterId = id, speaker = "") } }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = node.text,
                onValueChange = { v -> fieldUpdate { it.copy(text = v) } },
                label = { Text("角色说的台词") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        node.type == VisualNodeType.NARRATION -> {
            OutlinedTextField(
                value = node.text,
                onValueChange = { v -> fieldUpdate { it.copy(text = v) } },
                label = { Text("旁白文字") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        node.type == VisualNodeType.SCENE -> {
            SheetDropdown(
                label = "背景图片",
                current = node.imageName.ifBlank { "点击选择背景图片" },
                options = (imageNames + listOf(node.imageName).filter { it.isNotBlank() }).distinct().map { it to it },
                onSelect = { v -> fieldUpdate { it.copy(imageName = v) } },
            )
            if (onPickFromGallery != null) {
                OutlinedButton(
                    onClick = { onPickFromGallery(VisualNodeType.SCENE) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) { Text("从相册选一张并导入工程") }
            }
            OutlinedTextField(
                value = node.imageName,
                onValueChange = { v -> fieldUpdate { it.copy(imageName = v) } },
                label = { Text("背景图片名（可手动输入）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text("切换效果", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("" to "直接切换", "dissolve" to "淡入淡出", "fade" to "渐黑").forEach { (v, name) ->
                    FilterChip(selected = node.transition == v, onClick = { fieldUpdate { it.copy(transition = v) } }, label = { Text(name) })
                }
            }
        }

        node.type == VisualNodeType.SHOW -> {
            SheetDropdown(
                label = "立绘图片",
                current = node.imageName.ifBlank { "点击选择立绘图片" },
                options = (imageNames + listOf(node.imageName).filter { it.isNotBlank() }).distinct().map { it to it },
                onSelect = { v -> fieldUpdate { it.copy(imageName = v) } },
            )
            if (onPickFromGallery != null) {
                OutlinedButton(
                    onClick = { onPickFromGallery(VisualNodeType.SHOW) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) { Text("从相册选一张并导入工程") }
            }
            OutlinedTextField(
                value = node.imageName,
                onValueChange = { v -> fieldUpdate { it.copy(imageName = v) } },
                label = { Text("立绘图片名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text("位置", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("left" to "左边", "center" to "中间", "right" to "右边").forEach { (v, name) ->
                    FilterChip(selected = node.atPosition == v, onClick = { fieldUpdate { it.copy(atPosition = v) } }, label = { Text(name) })
                }
            }
        }

        node.type == VisualNodeType.HIDE -> {
            OutlinedTextField(
                value = node.imageName,
                onValueChange = { v -> fieldUpdate { it.copy(imageName = v) } },
                label = { Text("要隐藏的立绘名字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        node.type == VisualNodeType.MENU -> {
            OutlinedTextField(
                value = node.menuPrompt,
                onValueChange = { v -> fieldUpdate { it.copy(menuPrompt = v) } },
                label = { Text("给玩家的提示问题（可留空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            node.menuChoices.forEachIndexed { index, choice ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = roundedShape(10.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = choice.text,
                                onValueChange = { v ->
                                    fieldUpdate { n ->
                                        n.copy(menuChoices = n.menuChoices.mapIndexed { i, c ->
                                            if (i == index) c.copy(text = v) else c
                                        })
                                    }
                                },
                                label = { Text("选项 ${index + 1} 的文字") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            if (node.menuChoices.size > 1) {
                                IconButton(onClick = { editorState.removeMenuChoice(node.id, index) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "删除选项", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        val cur = editorState.menuChoiceTargetLabel(graph, node.id, index)
                        val opts = listOf("" to "继续这段后面的剧情") + graphOptions.filter { it.first != graph.label }
                        val curLabel = when (cur) {
                            null -> "继续这段后面的剧情"
                            "" -> "自定义分支（选下面项可改为跳转）"
                            else -> graphOptions.firstOrNull { it.first == cur }?.second ?: cur
                        }
                        SheetDropdown(
                            label = "选完这一项去哪",
                            current = curLabel,
                            options = opts,
                            onSelect = { v -> editorState.setMenuChoiceTarget(node.id, index, v.ifEmpty { null }) },
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = { editorState.addSimpleMenuChoice(node.id) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("再加一个选项")
            }
        }

        node.type == VisualNodeType.JUMP -> {
            SheetDropdown(
                label = "跳到哪个剧情段落",
                current = graphOptions.firstOrNull { it.first == node.targetLabel }?.second
                    ?: node.targetLabel.ifBlank { "点击选择" },
                options = graphOptions,
                onSelect = { v -> fieldUpdate { it.copy(targetLabel = v) } },
            )
        }

        node.type == VisualNodeType.PAUSE -> {
            OutlinedTextField(
                value = node.expression,
                onValueChange = { v -> fieldUpdate { it.copy(expression = v.filter { ch -> ch.isDigit() || ch == '.' }) } },
                label = { Text("等待几秒（如 1.5）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        node.type == VisualNodeType.COMMENT -> {
            OutlinedTextField(
                value = node.text,
                onValueChange = { v -> fieldUpdate { it.copy(text = v) } },
                label = { Text("备注内容（不会出现在游戏里）") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        node.type == VisualNodeType.SCREEN -> {
            Text("打开一个界面（Screen）", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(selected = node.screenMode == "call", onClick = { fieldUpdate { it.copy(screenMode = "call") } }, label = { Text("打开并等玩家操作完") })
                FilterChip(selected = node.screenMode == "show", onClick = { fieldUpdate { it.copy(screenMode = "show") } }, label = { Text("只显示不暂停") })
                FilterChip(selected = node.screenMode == "hide", onClick = { fieldUpdate { it.copy(screenMode = "hide") } }, label = { Text("关闭这个界面") })
            }
            if (screenNames.isNotEmpty()) {
                SheetDropdown(
                    label = "从工程已有界面中选",
                    current = node.screenName.ifBlank { "点击选择界面" },
                    options = screenNames.map { it to it },
                    onSelect = { v -> fieldUpdate { it.copy(screenName = v) } },
                )
            }
            OutlinedTextField(
                value = node.screenName,
                onValueChange = { v -> fieldUpdate { it.copy(screenName = v.trim()) } },
                label = { Text("界面英文名称（screen 名，如 main_menu）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val sArgs = node.extra["screenArgs"] as? String ?: ""
            OutlinedTextField(
                value = sArgs,
                onValueChange = { v -> fieldUpdate { it.copy(extra = it.extra + ("screenArgs" to v.trim())) } },
                label = { Text("传给界面的参数（可留空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "提示：界面里有哪些按钮和画面，是由项目 .rpy 里对应的 screen ${node.screenName.ifBlank { "名字" }}: 代码块决定的。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        node.type == VisualNodeType.RETURN -> {
            Text("这张卡片表示「本段剧情到此结束返回」，不需要填东西。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        else -> {
            Text(
                "这张卡片来自原工程脚本或高级模式，简单模式下保持原样执行。需要精细修改可切右上角「高级」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (node.text.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = roundedShape(8.dp)) {
                    Text(node.text.take(240), modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, maxLines = 5)
                }
            }
        }
    }
}

@Composable
private fun SheetDropdown(
    label: String,
    current: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                Text(current, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (v, text) ->
                    DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onSelect(v) })
                }
            }
        }
    }
}

@Composable
private fun NewRoleInlineButton(editorState: VisualEditorState, onCreated: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("＋ 新建角色（填中文名即可）") }
    if (open) {
        var name by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("新建角色") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("角色名字") }, singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val id = editorState.addCharacterForSimple(name)
                    onCreated(id)
                    open = false
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
        )
    }
}

private fun simpleIsMusic(node: VisualNode): Boolean {
    if (node.type != VisualNodeType.PYTHON) return false
    val t = node.text.trim()
    return t.startsWith("play music") || t.startsWith("play sound") || t.startsWith("stop music")
}

private fun simpleNodeTitle(node: VisualNode): String = when {
    simpleIsMusic(node) -> "音乐音效"
    node.type == VisualNodeType.DIALOGUE -> "角色说话"
    node.type == VisualNodeType.NARRATION -> "旁白"
    node.type == VisualNodeType.SCENE -> "换背景"
    node.type == VisualNodeType.SHOW -> "显示立绘"
    node.type == VisualNodeType.HIDE -> "隐藏立绘"
    node.type == VisualNodeType.MENU -> "选项分支"
    node.type == VisualNodeType.JUMP -> "跳转剧情"
    node.type == VisualNodeType.PAUSE -> "等待几秒"
    node.type == VisualNodeType.COMMENT -> "文字备注"
    node.type == VisualNodeType.RETURN -> "本段结束"
    node.type == VisualNodeType.SCREEN -> "打开界面"
    else -> nodeTypeLabel(node.type)
}
