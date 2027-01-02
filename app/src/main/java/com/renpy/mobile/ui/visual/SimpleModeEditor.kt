package com.renpy.mobile.ui.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.renpy.mobile.core.visual.VisualEdge
import com.renpy.mobile.core.visual.VisualGraph
import com.renpy.mobile.core.visual.VisualMenuChoice
import com.renpy.mobile.core.visual.VisualNode
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 简单模式：面向不会写 Ren'Py 代码的用户。
 * 左栏 = 按从上往下顺序排列的剧情步骤（大白话中文卡片）；右栏 = 当前选中步骤的傻瓜表单。
 * 底层仍读写同一套 VisualProject/VisualEditorState，与高级模式随时切换不丢数据。
 */
@Composable
fun SimpleModeEditor(
    ui: VisualEditorState.UiState,
    editorState: VisualEditorState,
    imageNames: List<String>,
    audioPaths: List<String>,
) {
    val graph = ui.activeGraph
    if (graph == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = { editorState.addGraphWithDisplayName("第一章") }) {
                Text("新建第一段剧情")
            }
        }
        return
    }

    val steps = remember(graph) { editorState.simpleSteps(graph) }
    var selectedId by remember(graph.id) {
        mutableStateOf(steps.firstOrNull()?.id)
    }
    // 当前选中步骤若已被删除或切图，自动选第一个步骤
    LaunchedEffect(graph.id, steps.map { it.id }.joinToString(",")) {
        val cur = selectedId
        if (cur == null || steps.none { it.id == cur }) {
            selectedId = steps.firstOrNull()?.id
        }
    }

    var segmentMenuOpen by remember { mutableStateOf(false) }
    var showNewSegmentDialog by remember { mutableStateOf(false) }
    var showRenameSegmentDialog by remember { mutableStateOf(false) }

    fun selectStep(id: String) {
        editorState.pushUndo()
        selectedId = id
        editorState.selectNode(id)
    }

    fun addSimpleType(type: VisualNodeType) {
        val anchor = selectedId?.takeIf { steps.any { s -> s.id == it } } ?: steps.lastOrNull()?.id
        val newId = editorState.insertSimpleStep(type, anchor)
        selectedId = newId
        editorState.selectNode(newId)
    }

    fun addMusic() {
        val anchor = selectedId?.takeIf { steps.any { s -> s.id == it } } ?: steps.lastOrNull()?.id
        val newId = editorState.insertSimpleStep(VisualNodeType.PYTHON, anchor)
        editorState.updateNode(newId) { it.copy(text = "play music \"\"") }
        selectedId = newId
        editorState.selectNode(newId)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val threeColumns = maxWidth >= 880.dp

        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp)) {
            // ── 左栏：段落切换 + 步骤列表 + 添加步骤 ──
            Column(
                Modifier
                    .then(
                        if (threeColumns) Modifier.width(200.dp)
                        else Modifier.weight(0.45f),
                    )
                    .fillMaxHeight(),
            ) {
                // 段落选择条
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(
                            onClick = { segmentMenuOpen = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                        ) {
                            Text(
                                text = editorState.displayNameOf(graph),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Icon(
                                Icons.Filled.ArrowDropDown, contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = segmentMenuOpen,
                            onDismissRequest = { segmentMenuOpen = false },
                        ) {
                            ui.project.graphs.forEach { g ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(editorState.displayNameOf(g), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (editorState.displayNameOf(g) != g.label) {
                                                Text(
                                                    g.label,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        segmentMenuOpen = false
                                        editorState.selectGraph(g.id)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("+ 新建剧情段落", color = MaterialTheme.colorScheme.primary) },
                                leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                                onClick = {
                                    segmentMenuOpen = false
                                    showNewSegmentDialog = true
                                },
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = { showRenameSegmentDialog = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = "给这段剧情改个名字", modifier = Modifier.size(20.dp))
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    "剧情顺序（从上往下播放）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                )

                // 步骤卡片列表
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(steps, key = { _, s -> s.id }) { index, step ->
                        SimpleStepRow(
                            step = step,
                            index = index,
                            total = steps.size,
                            selected = step.id == selectedId,
                            speakerName = speakerDisplay(ui, step),
                            targetDisplay = { label ->
                                ui.project.graphs.firstOrNull { it.label == label }
                                    ?.let { editorState.displayNameOf(it) } ?: label
                            },
                            canMoveUp = canMoveStep(steps, index, -1),
                            canMoveDown = canMoveStep(steps, index, 1),
                            onClick = { selectStep(step.id) },
                            onMoveUp = { editorState.moveSimpleStep(step.id, -1) },
                            onMoveDown = { editorState.moveSimpleStep(step.id, 1) },
                            onDelete = {
                                editorState.deleteSimpleStep(step.id)
                                if (selectedId == step.id) selectedId = null
                            },
                        )
                    }
                    item(key = "end_marker") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.ArrowDownward, contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (steps.lastOrNull()?.type == VisualNodeType.JUMP)
                                    "之后跳到上面的目标剧情，本段结束"
                                else "播完以上步骤后结束本段",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 添加步骤按钮区（纯中文短标签，不用下拉术语菜单）
                Spacer(Modifier.height(4.dp))
                Surface(
                    tonalElevation = 1.dp,
                    shape = roundedShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AddStepBtn("说话", Modifier.weight(1f)) { addSimpleType(VisualNodeType.DIALOGUE) }
                            AddStepBtn("旁白", Modifier.weight(1f)) { addSimpleType(VisualNodeType.NARRATION) }
                            AddStepBtn("背景", Modifier.weight(1f)) { addSimpleType(VisualNodeType.SCENE) }
                            AddStepBtn("立绘", Modifier.weight(1f)) { addSimpleType(VisualNodeType.SHOW) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AddStepBtn("选项", Modifier.weight(1f)) { addSimpleType(VisualNodeType.MENU) }
                            AddStepBtn("跳转", Modifier.weight(1f)) { addSimpleType(VisualNodeType.JUMP) }
                            AddStepBtn("音乐", Modifier.weight(1f)) { addMusic() }
                            AddStepBtn("隐藏", Modifier.weight(1f)) { addSimpleType(VisualNodeType.HIDE) }
                        }
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            // ── 右侧：选中步骤表单（宽屏时多一列段落总览放最左？保持简洁：步骤+表单两栏清晰直观） ──
            val selectedStep = steps.firstOrNull { it.id == selectedId }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(end = 2.dp),
            ) {
                if (selectedStep == null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = roundedShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("还没有选中的步骤", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "点左边任意一步即可修改内容；点下面「说话 / 背景 / 选项」等按钮就能加一步，完全不用写代码。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (steps.isEmpty()) {
                                Spacer(Modifier.height(14.dp))
                                Button(onClick = { addSimpleType(VisualNodeType.DIALOGUE) }) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("先加一句角色说话")
                                }
                            }
                        }
                    }
                } else {
                    SimpleStepForm(
                        node = selectedStep,
                        ui = ui,
                        editorState = editorState,
                        graph = graph,
                        imageNames = imageNames,
                        audioPaths = audioPaths,
                        onDelete = {
                            editorState.deleteSimpleStep(selectedStep.id)
                            selectedId = null
                        },
                    )
                }
            }
        }
    }

    // 新建剧情段落：只需填中文名字，英文标识符自动生成
    if (showNewSegmentDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewSegmentDialog = false },
            title = { Text("新建一段剧情") },
            text = {
                Column {
                    Text(
                        "起个一眼能看懂的名字就行（可以写中文），比如「第一章 相遇」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("剧情名字") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        editorState.addGraphWithDisplayName(name)
                        selectedId = null
                        showNewSegmentDialog = false
                    },
                ) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { showNewSegmentDialog = false }) { Text("取消") } },
        )
    }

    // 重命名剧情显示名（不改英文标识符，跳转永不失效）
    if (showRenameSegmentDialog) {
        var name by remember(graph.id) { mutableStateOf(editorState.displayNameOf(graph)) }
        AlertDialog(
            onDismissRequest = { showRenameSegmentDialog = false },
            title = { Text("修改剧情名字") },
            text = {
                Column {
                    Text(
                        "只改这里显示的名字，已经设置好的剧情跳转不会受影响。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = name, onValueChange = { name = it },
                        label = { Text("剧情名字") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        editorState.renameGraphDisplayName(graph.id, name)
                        showRenameSegmentDialog = false
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showRenameSegmentDialog = false }) { Text("取消") } },
        )
    }
}

private fun canMoveStep(steps: List<VisualNode>, index: Int, direction: Int): Boolean {
    val target = index + direction
    if (target !in steps.indices) return false
    val firstJump = steps.indexOfFirst { it.type == VisualNodeType.JUMP }.let { if (it < 0) steps.size else it }
    return (index < firstJump) == (target < firstJump)
}

private fun speakerDisplay(ui: VisualEditorState.UiState, node: VisualNode): String =
    ui.project.characterById(node.characterId)?.name
        ?: node.speaker.takeIf { it.isNotEmpty() }
        ?: ui.project.characterById(node.characterId)?.varName ?: ""

private fun isSimpleMusic(node: VisualNode): Boolean {
    if (node.type != VisualNodeType.PYTHON) return false
    val t = node.text.trim()
    return t.startsWith("play music") || t.startsWith("play sound") || t.startsWith("stop music")
}

private fun simpleTypeName(node: VisualNode): String = when {
    isSimpleMusic(node) -> "音乐音效"
    node.type == VisualNodeType.DIALOGUE -> "角色说话"
    node.type == VisualNodeType.NARRATION -> "旁白"
    node.type == VisualNodeType.SCENE -> "换背景"
    node.type == VisualNodeType.SHOW -> "显示立绘"
    node.type == VisualNodeType.HIDE -> "隐藏立绘"
    node.type == VisualNodeType.MENU -> "选项分支"
    node.type == VisualNodeType.JUMP -> "跳转剧情"
    node.type == VisualNodeType.COMMENT -> "备注说明"
    else -> "原脚本片段"
}

private fun transitionLabel(value: String): String = when (value) {
    "" -> "无特效"
    "dissolve" -> "淡入淡出"
    "fade" -> "渐黑切换"
    "moveinright" -> "从右滑入"
    else -> value
}

@Composable
private fun AddStepBtn(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 38.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 0.dp),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

@Composable
private fun SimpleStepRow(
    step: VisualNode,
    index: Int,
    total: Int,
    selected: Boolean,
    speakerName: String,
    targetDisplay: (String) -> String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow
    val borderColor = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    Surface(
        color = bg,
        shape = roundedShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(roundedShape(12.dp))
            .border(if (selected) 2.dp else 1.dp, borderColor, roundedShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${index + 1}. ${simpleTypeName(step)}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                val preview = when {
                    isSimpleMusic(step) -> musicPreview(step.text)
                    step.type == VisualNodeType.DIALOGUE ->
                        (if (speakerName.isNotEmpty()) "$speakerName：" else "") + step.text.ifBlank { "（还没写台词）" }
                    step.type == VisualNodeType.NARRATION -> step.text.ifBlank { "（还没写旁白）" }
                    step.type == VisualNodeType.SCENE ->
                        (if (step.imageName.isBlank()) "未选背景图" else "背景：${step.imageName}") +
                            if (step.transition.isNotEmpty()) " · ${transitionLabel(step.transition)}" else ""
                    step.type == VisualNodeType.SHOW ->
                        "立绘：${step.imageName.ifBlank { "未选" }} · 位置：${positionLabel(step.atPosition)}"
                    step.type == VisualNodeType.HIDE -> "隐藏：${step.imageName.ifBlank { "未填名称" }}"
                    step.type == VisualNodeType.MENU -> "共 ${step.menuChoices.size} 个选项：" +
                        step.menuChoices.joinToString(" / ") { it.text }.take(22)
                    step.type == VisualNodeType.JUMP -> "跳到：${targetDisplay(step.targetLabel)}"
                    step.type == VisualNodeType.COMMENT -> step.text
                    else -> step.text.lineSequence().firstOrNull()?.take(28) ?: ""
                }
                Text(
                    preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.ArrowUpward, contentDescription = "上移这一步", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.ArrowDownward, contentDescription = "下移这一步", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.DeleteOutline, contentDescription = "删除这一步", modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun positionLabel(at: String): String = when (at) {
    "left" -> "左边"
    "center" -> "中间"
    "right" -> "右边"
    "" -> "默认位置"
    else -> at
}

private fun musicPreview(text: String): String {
    val t = text.trim()
    return when {
        t.startsWith("stop music") -> "停止背景音乐"
        t.startsWith("play sound") -> "音效：${t.substringAfter("\"").substringBeforeLast("\"")}"
        else -> "背景音乐：${t.substringAfter("\"").substringBeforeLast("\"")}"
    }
}

@Composable
private fun SimpleDropdown(
    label: String,
    currentText: String,
    options: List<Pair<String, String>>, // label -> display text
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Box {
            OutlinedButton(
                onClick = { open = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            ) {
                Text(currentText, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (value, text) ->
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = { open = false; onSelect(value) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SimpleStepForm(
    node: VisualNode,
    ui: VisualEditorState.UiState,
    editorState: VisualEditorState,
    graph: VisualGraph,
    imageNames: List<String>,
    audioPaths: List<String>,
    onDelete: () -> Unit,
) {
    val chars = ui.project.characters
    val graphOptions = ui.project.graphs.map { it.label to editorState.displayNameOf(it) }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                simpleTypeName(node),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDelete) {
                Text("删除这一步", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(8.dp))

        when {
            isSimpleMusic(node) -> {
                val text = node.text.trim()
                val mode = when {
                    text.startsWith("stop music") -> "stop"
                    text.startsWith("play sound") -> "sound"
                    else -> "music"
                }
                val currentFile = text.substringAfter("\"", "").substringBeforeLast("\"", "")
                val applyMusic: (String, String) -> Unit = { m, file ->
                    val cmd = when (m) {
                        "stop" -> "stop music"
                        "sound" -> "play sound \"${file.replace("\"", "")}\""
                        else -> "play music \"${file.replace("\"", "")}\""
                    }
                    editorState.updateNode(node.id) { it.copy(text = cmd) }
                }
                Text("类型", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == "music", onClick = { applyMusic("music", currentFile) }, label = { Text("背景音乐") })
                    FilterChip(selected = mode == "sound", onClick = { applyMusic("sound", currentFile) }, label = { Text("音效") })
                    FilterChip(selected = mode == "stop", onClick = { applyMusic("stop", currentFile) }, label = { Text("停止音乐") })
                }
                if (mode != "stop") {
                    Spacer(Modifier.height(10.dp))
                    SimpleDropdown(
                        label = "从工程音频文件里选（也可在下面手填）",
                        currentText = currentFile.ifBlank { "点击选择音频文件" },
                        options = (audioPaths + listOf(currentFile).filter { it.isNotBlank() }).distinct().map { it to it },
                        onSelect = { applyMusic(mode, it) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = currentFile,
                        onValueChange = { applyMusic(mode, it) },
                        label = { Text("音频路径（如 bgm/day.ogg 或 music/xxx.ogg）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            node.type == VisualNodeType.DIALOGUE -> {
                val speakerOptions = chars.map { it.id to "${it.name.ifEmpty { it.varName }}（${it.varName}）" } +
                    listOf("__narration" to "不用角色名，改成旁白")
                SimpleDropdown(
                    label = "谁在说",
                    currentText = when {
                        node.characterId.isNotEmpty() ->
                            chars.firstOrNull { it.id == node.characterId }
                                ?.let { "${it.name.ifEmpty { it.varName }}（${it.varName}）" } ?: "当前角色"
                        node.speaker.isNotEmpty() -> node.speaker
                        else -> "请选择角色"
                    },
                    options = speakerOptions,
                    onSelect = { v ->
                        when (v) {
                            "__new" -> Unit // 由下方按钮处理弹窗
                            "__narration" -> editorState.updateNode(node.id) {
                                it.copy(type = VisualNodeType.NARRATION, characterId = "", speaker = "")
                            }
                            else -> editorState.updateNode(node.id) { it.copy(characterId = v, speaker = "") }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                NewCharacterHelper(editorState) { newCharId ->
                    editorState.updateNode(node.id) { it.copy(characterId = newCharId, speaker = "") }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = node.text,
                    onValueChange = { text -> editorState.updateNode(node.id) { it.copy(text = text) } },
                    label = { Text("角色说的台词") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            node.type == VisualNodeType.NARRATION -> {
                OutlinedTextField(
                    value = node.text,
                    onValueChange = { text -> editorState.updateNode(node.id) { it.copy(text = text) } },
                    label = { Text("旁白文字（画面上直接显示的一段话）") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            node.type == VisualNodeType.SCENE -> {
                SimpleDropdown(
                    label = "选一张背景图片（来自工程图片）",
                    currentText = node.imageName.ifBlank { "点击选择图片" },
                    options = (imageNames + listOf(node.imageName).filter { it.isNotBlank() }).distinct().map { it to it },
                    onSelect = { v -> editorState.updateNode(node.id) { it.copy(imageName = v) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = node.imageName,
                    onValueChange = { v -> editorState.updateNode(node.id) { it.copy(imageName = v) } },
                    label = { Text("背景图片名（也可手动输入）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (imageNames.isEmpty() && node.imageName.isBlank()) {
                    Text(
                        "工程里还没扫描到图片，请先把图片放进 game/images 后再来选。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("画面切换效果", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to "直接切换", "dissolve" to "淡入淡出", "fade" to "渐黑").forEach { (v, name) ->
                        FilterChip(
                            selected = node.transition == v,
                            onClick = { editorState.updateNode(node.id) { it.copy(transition = v) } },
                            label = { Text(name) },
                        )
                    }
                }
            }

            node.type == VisualNodeType.SHOW -> {
                SimpleDropdown(
                    label = "选一张立绘图片",
                    currentText = node.imageName.ifBlank { "点击选择立绘" },
                    options = (imageNames + listOf(node.imageName).filter { it.isNotBlank() }).distinct().map { it to it },
                    onSelect = { v -> editorState.updateNode(node.id) { it.copy(imageName = v) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = node.imageName,
                    onValueChange = { v -> editorState.updateNode(node.id) { it.copy(imageName = v) } },
                    label = { Text("立绘图片名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Text("站在屏幕哪个位置", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("left" to "左边", "center" to "中间", "right" to "右边").forEach { (v, name) ->
                        FilterChip(
                            selected = node.atPosition == v || (v == "center" && node.atPosition.isEmpty()),
                            onClick = { editorState.updateNode(node.id) { it.copy(atPosition = v) } },
                            label = { Text(name) },
                        )
                    }
                }
            }

            node.type == VisualNodeType.HIDE -> {
                SimpleDropdown(
                    label = "选一张立绘（填它的名字）",
                    currentText = node.imageName.ifBlank { "点击选择" },
                    options = imageNames.map { it to it },
                    onSelect = { v ->
                        editorState.updateNode(node.id) { it.copy(imageName = v.substringBefore(" ")) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = node.imageName,
                    onValueChange = { v -> editorState.updateNode(node.id) { it.copy(imageName = v) } },
                    label = { Text("要隐藏的立绘名（如 eileen）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            node.type == VisualNodeType.MENU -> {
                OutlinedTextField(
                    value = node.menuPrompt,
                    onValueChange = { v -> editorState.updateNode(node.id) { it.copy(menuPrompt = v) } },
                    label = { Text("给玩家的提示问题（可留空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Text("选项列表", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                node.menuChoices.forEachIndexed { index, choice ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = roundedShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = choice.text,
                                    onValueChange = { v ->
                                        editorState.updateNode(node.id) { n ->
                                            n.copy(menuChoices = n.menuChoices.mapIndexed { i, c ->
                                                if (i == index) c.copy(text = v) else c
                                            })
                                        }
                                    },
                                    label = { Text("选项 ${index + 1} 显示的文字") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                if (node.menuChoices.size > 1) {
                                    IconButton(onClick = { editorState.removeMenuChoice(node.id, index) }) {
                                        Icon(
                                            Icons.Filled.DeleteOutline, contentDescription = "删掉这个选项",
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            val currentTarget = editorState.menuChoiceTargetLabel(graph, node.id, index)
                            val options = listOf("" to "继续这段后面的剧情") + graphOptions.filter { it.first != graph.label }
                            val display = when (currentTarget) {
                                null -> "继续这段后面的剧情"
                                "" -> "自定义分支（选下面任意项即可改为跳转）"
                                else -> graphOptions.firstOrNull { it.first == currentTarget }?.second ?: currentTarget
                            }
                            SimpleDropdown(
                                label = "玩家选完这一项后去哪",
                                currentText = display,
                                options = options,
                                onSelect = { value ->
                                    editorState.setMenuChoiceTarget(node.id, index, value.ifEmpty { null })
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { editorState.addSimpleMenuChoice(node.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("再加一个选项")
                }
            }

            node.type == VisualNodeType.JUMP -> {
                SimpleDropdown(
                    label = "跳到另一段剧情",
                    currentText = graphOptions.firstOrNull { it.first == node.targetLabel }?.second
                        ?: node.targetLabel.ifBlank { "点击选择目标剧情" },
                    options = graphOptions,
                    onSelect = { v -> editorState.updateNode(node.id) { it.copy(targetLabel = v) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "玩家走到这一步后，会直接开始播放你选的那一段剧情。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            else -> {
                Text(
                    "这一步是从工程原脚本导入的代码（类型：${simpleTypeName(node)}）。简单模式会原样保留执行，不会改坏它。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (node.text.isNotBlank() || node.imageName.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = roundedShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            node.text.ifBlank { node.imageName }.take(240),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NewCharacterHelper(
    editorState: VisualEditorState,
    onCreated: (String) -> Unit,
) {
    var showDialog by remember { mutableStateOf(false) }
    TextButton(onClick = { showDialog = true }, modifier = Modifier.padding(top = 2.dp)) {
        Text("＋ 新建角色（自动配好代码，不用写 define）", style = MaterialTheme.typography.labelMedium)
    }
    if (showDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("新建角色") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("角色名字（写中文名即可）") }, singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val id = editorState.addCharacterForSimple(name)
                        onCreated(id)
                        showDialog = false
                    },
                ) { Text("创建并选用") }
            },
            dismissButton = { TextButton(onClick = { showDialog = false }) { Text("取消") } },
        )
    }
}
