package com.renpy.mobile.ui.visual

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.renpy.mobile.core.visual.ProjectIndex
import com.renpy.mobile.core.visual.VisualNodeType
import com.renpy.mobile.i18n.t
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.ui.theme.roundedShape
import java.io.File
import com.renpy.mobile.core.visual.RpyExporter
import com.renpy.mobile.core.visual.ScreenSkeleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 可视化编辑器全屏页（剧本流节点图；舞台摆位随后）。
 *
 * 打开：优先 `visual_editor/project.json`，否则导入 `game/ 下 .rpy`。
 * 保存：project.json + 导出 `game/ve_generated/ 下 .rpy`，走 ProjectFileStore 原子写。
 * 动效纪律：画布/拖拽/缩放零动效跟手；抽屉与菜单用平台组件；校验提示就地出现不弹窗打断。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualEditorScreen(
    project: ProjectInfo,
    onClose: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { findVisualActivity(context) }
    // 竖屏显示：进入时切到竖屏，退出可视化编辑器时恢复用户原本方向
    DisposableEffect(activity) {
        if (activity == null) {
            onDispose {}
        } else {
            val previous = activity.requestedOrientation
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            onDispose { activity.requestedOrientation = previous }
        }
    }
    var showSimpleAddSheet by remember { mutableStateOf(false) }
    var showSimpleNewGraph by remember { mutableStateOf(false) }
    var showSimpleRenameGraph by remember { mutableStateOf(false) }
    val modePrefs = remember(context) { context.getSharedPreferences("visual_editor_ui", Context.MODE_PRIVATE) }
    var showOnboarding by remember { mutableStateOf(!modePrefs.getBoolean("ve_onboard_done_v1", false)) }
    var simpleMode by remember { mutableStateOf(modePrefs.getString("mode", "simple") != "advanced") }

    val scope = rememberCoroutineScope()
    val editorState = remember(project.path) {
        VisualEditorState(
            com.renpy.mobile.core.visual.VisualProject(name = project.name),
        )
    }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(project.path) {
        // 导入 .rpy 可能读很多文件，放 IO 线程，画布先显示加载态
        val (visualProject, warnings) = withContext(Dispatchers.IO) {
            VisualEditorState.openProject(File(project.path), project.name)
        }
        editorState.load(visualProject, warnings)
        loading = false
    }
    val ui by editorState.state.collectAsState()
    val graph = ui.activeGraph

    var inspectorNodeId by remember { mutableStateOf<String?>(null) }
    var stageNodeId by remember { mutableStateOf<String?>(null) }
    var addMenuOpen by remember { mutableStateOf(false) }
    var fitRequest by remember { mutableIntStateOf(0) }
    var focusNodeId by remember { mutableStateOf<String?>(null) }
    var focusRequest by remember { mutableIntStateOf(0) }
    var snapGrid by remember { mutableStateOf(modePrefs.getBoolean("snap_grid", true)) }
    var pendingQuickLink by remember { mutableStateOf<Triple<String, String, Pair<Float, Float>>?>(null) }
    var showNodeSearch by remember { mutableStateOf(false) }
    var showScriptPreview by remember { mutableStateOf(false) }
    var previewFiles by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var previewSelectedFile by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var screenIndexRefresh by remember { mutableIntStateOf(0) }
    var showIssues by remember { mutableStateOf(false) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var newGraphLabel by remember { mutableStateOf<String?>(null) }
    var renameLabel by remember { mutableStateOf<String?>(null) }
    var centerWorldX by remember { mutableDoubleStateOf(0.0) }
    var centerWorldY by remember { mutableDoubleStateOf(0.0) }
    var saving by remember { mutableStateOf(false) }

    // 项目索引（图片名/label 补全），IO 线程构建一次
    var imageNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var imageAssets by remember { mutableStateOf<List<String>>(emptyList()) }
    var indexedLabels by remember { mutableStateOf<List<String>>(emptyList()) }
    var screenNames by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(project.path, ui.dirty, screenIndexRefresh) {
        val index = withContext(Dispatchers.IO) {
            runCatching { ProjectIndex.build(File(project.path)) }.getOrNull()
        }
        if (index != null) {
            imageNames = (
                index.images.map { it.name } +
                    index.imageAssets.map { asset ->
                        asset.substringAfterLast('/').substringBeforeLast('.').replace('_', ' ')
                    } +
                    ui.project.images.map { it.name }
                ).distinct().sorted()
            indexedLabels = index.labelNames()
            screenNames = index.screens.map { it.name }.distinct().sorted()
            editorState.setKnownScreens(index.screens.map { it.name }.toSet())
            index.screens.map { it.name }.sorted().firstOrNull()?.let { editorState.defaultScreenName = it }
            imageAssets = index.imageAssets
        }
    }
    val labelNames = (indexedLabels + ui.project.graphs.map { it.label }).distinct().sorted()
    var audioPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(project.path) {
        audioPaths = withContext(Dispatchers.IO) {
            runCatching {
                val gameDir = File(project.path, "game")
                val exts = setOf("ogg", "mp3", "wav", "opus")
                gameDir.walkTopDown().maxDepth(5).filter { f ->
                    f.isFile && f.extension.lowercase() in exts
                }.take(150).map { f ->
                    f.relativeTo(gameDir).path.replace(File.separatorChar, '/')
                }.sorted().toList()
            }.getOrDefault(emptyList())
        }
    }
    LaunchedEffect(imageNames, ui.project.graphs.map { it.label }, graph?.label) {
        editorState.defaultSceneImage = imageNames.firstOrNull { it.startsWith("bg ") }
            ?: imageNames.firstOrNull() ?: ""
        editorState.defaultShowImage = imageNames.firstOrNull { !it.startsWith("bg ") }
            ?: imageNames.firstOrNull() ?: ""
        editorState.defaultTargetLabel = ui.project.graphs.firstOrNull { it.label != graph?.label }?.label
            ?: ui.project.graphs.firstOrNull()?.label ?: "start"
    }

    val launchGalleryImport = rememberGalleryImageLauncher(
        projectRoot = File(project.path),
        editorState = editorState,
        onImportedForNode = { nodeId, imported ->
            if (nodeId != null) {
                editorState.updateNode(nodeId) { it.copy(imageName = imported.imageName) }
            }
            imageNames = (imageNames + imported.imageName).distinct().sorted()
            imageAssets = (imageAssets + imported.relativeGamePath).distinct()
        },
        onToast = onToast,
    )

    fun save(after: (() -> Unit)? = null) {
        if (saving) return
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { editorState.saveAndExport(File(project.path)) }
                    .getOrElse {
                        VisualEditorState.SaveResult(false, listOf(it.message ?: t("保存失败")))
                    }
            }
            saving = false
            when {
                result.success -> { /* 保存成功不弹底部提示 */ }
                result.savedJson -> onToast(t("已保存 project.json，但导出未完成：{0}", result.errors.firstOrNull() ?: ""))
                else -> onToast(result.errors.firstOrNull() ?: t("保存失败"))
            }
            // 只有真正保存并导出成功才退出，避免失败时销毁内存里的未保存修改
            if (result.success) after?.invoke()
        }
    }

    fun requestClose() {
        if (ui.dirty) showExitConfirm = true else onClose()
    }
    BackHandler(enabled = stageNodeId == null && !showOnboarding) { requestClose() }

    val errors = ui.issues.filter { it.severity == "error" }
    val warnings = ui.issues.filter { it.severity != "error" }

    Box(modifier = Modifier.fillMaxSize()) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = t("可视化编辑器"),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        Text(
                            text = buildString {
                                append(project.name)
                                if (graph != null) append(" · ").append(editorState.displayNameOf(graph))
                                if (ui.dirty) append(" · ").append(t("未保存"))
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { requestClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                actions = {
                    IconButton(onClick = { editorState.undo() }, enabled = ui.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = t("撤销"))
                    }
                    IconButton(onClick = { editorState.redo() }, enabled = ui.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = t("重做"))
                    }
                    IconButton(onClick = { fitRequest++ }) {
                        Icon(Icons.Filled.FitScreen, contentDescription = t("适配全图"))
                    }
                    IconButton(onClick = { save() }, enabled = !saving) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = t("保存并导出 .rpy"),
                            tint = if (ui.dirty) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )

            // 第二行：模式切换 + 段落（label）切换条（简单和高级模式共用画布与标签条）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                FilterChip(
                    selected = simpleMode,
                    onClick = {
                        simpleMode = true
                        modePrefs.edit().putString("mode", "simple").apply()
                        inspectorNodeId = null
                    },
                    label = { Text("简单") },
                    modifier = Modifier.padding(end = 4.dp).heightIn(min = 38.dp),
                )
                FilterChip(
                    selected = !simpleMode,
                    onClick = {
                        simpleMode = false
                        modePrefs.edit().putString("mode", "advanced").apply()
                        inspectorNodeId = null
                    },
                    label = { Text("高级") },
                    modifier = Modifier.padding(end = 8.dp).heightIn(min = 38.dp),
                )
                ui.project.graphs.forEach { g ->
                    FilterChip(
                        selected = g.id == ui.activeGraphId,
                        onClick = { editorState.selectGraph(g.id) },
                        label = { Text(if (simpleMode) editorState.displayNameOf(g) else g.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.padding(end = 6.dp).heightIn(min = 38.dp),
                    )
                }
                TextButton(
                    onClick = { if (simpleMode) showSimpleNewGraph = true else newGraphLabel = "" },
                    modifier = Modifier.heightIn(min = 38.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(if (simpleMode) "新建段落" else t("新 label"), style = MaterialTheme.typography.labelMedium)
                }
                if (graph != null) {
                    TextButton(
                        onClick = {
                            if (simpleMode) showSimpleRenameGraph = true else renameLabel = graph.label
                        },
                        modifier = Modifier.heightIn(min = 38.dp),
                    ) { Text(if (simpleMode) "改段落名" else t("改名"), style = MaterialTheme.typography.labelMedium) }
                }
                TextButton(
                    onClick = {
                        inspectorNodeId = null
                        addMenuOpen = false
                        showOnboarding = true
                    },
                    modifier = Modifier.heightIn(min = 38.dp),
                ) {
                    Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("引导", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = { showNodeSearch = true },
                    modifier = Modifier.heightIn(min = 38.dp),
                ) { Text("查找卡片", style = MaterialTheme.typography.labelMedium) }
                TextButton(
                    onClick = {
                        editorState.autoArrangeActiveGraph()
                        fitRequest++
                    },
                    modifier = Modifier.heightIn(min = 38.dp),
                ) { Text("整理布局", style = MaterialTheme.typography.labelMedium) }
                FilterChip(
                    selected = snapGrid,
                    onClick = {
                        snapGrid = !snapGrid
                        modePrefs.edit().putBoolean("snap_grid", snapGrid).apply()
                    },
                    label = { Text("网格吸附") },
                    modifier = Modifier.padding(end = 6.dp).heightIn(min = 38.dp),
                )
                TextButton(
                    onClick = {
                        val exported = runCatching { RpyExporter.export(ui.project.copy(activeGraphId = ui.activeGraphId)) }
                        exported.onSuccess { files ->
                            previewFiles = files
                            previewSelectedFile = files.keys.firstOrNull { it.startsWith("10_ve_story") } ?: files.keys.firstOrNull()
                            previewError = null
                        }.onFailure { e ->
                            previewFiles = emptyMap()
                            previewError = e.message ?: "导出预览生成失败"
                        }
                        showScriptPreview = true
                    },
                    modifier = Modifier.heightIn(min = 38.dp),
                ) { Text("预览脚本", style = MaterialTheme.typography.labelMedium) }
            }

            // 校验/导入提示条（就地提示，点击看详情）
            val bannerText = when {
                errors.isNotEmpty() -> t("校验错误 {0} 项，导出将被阻断", errors.size)
                warnings.isNotEmpty() -> t("校验警告 {0} 项", warnings.size)
                ui.importWarnings.isNotEmpty() -> t("导入说明 {0} 条（原界面/初始化代码将完整写回）", ui.importWarnings.size)
                else -> null
            }
            if (bannerText != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(roundedShape(10.dp))
                        .background(
                            when {
                                errors.isNotEmpty() -> MaterialTheme.colorScheme.errorContainer
                                warnings.isNotEmpty() -> MaterialTheme.colorScheme.tertiaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = when {
                            errors.isNotEmpty() -> Icons.Filled.Error
                            warnings.isNotEmpty() -> Icons.Filled.Warning
                            else -> Icons.Filled.Info
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = when {
                            errors.isNotEmpty() -> MaterialTheme.colorScheme.onErrorContainer
                            warnings.isNotEmpty() -> MaterialTheme.colorScheme.onTertiaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (errors.isNotEmpty()) MaterialTheme.colorScheme.onErrorContainer
                        else if (warnings.isNotEmpty()) MaterialTheme.colorScheme.onTertiaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showIssues = true }, modifier = Modifier.heightIn(min = 36.dp)) {
                        Text(t("详情"))
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (graph != null) {
                    NodeGraphCanvas(
                        graph = graph,
                        characters = ui.project.characters,
                        selectedNodeId = ui.selectedNodeId,
                        fitRequest = fitRequest,
                        onSelectNode = { editorState.selectNode(it) },
                        onMoveNodeStart = { editorState.pushUndo() },
                        onMoveNode = { id, x, y -> editorState.moveNode(id, x, y) },
                        onConnect = { from, port, to ->
                            editorState.connect(from, port, to)
                        },
                        onDeleteEdge = { edgeId ->
                            editorState.disconnect(edgeId)
                        },
                        onDisconnectPort = { fromId, port ->
                            editorState.disconnectPort(fromId, port)
                        },
                        onOpenInspector = { id ->
                            editorState.pushUndo()
                            inspectorNodeId = id
                        },
                        onViewportCenterChanged = { x, y -> centerWorldX = x; centerWorldY = y },
                        onMoveNodeEnd = { id -> if (snapGrid) editorState.snapNodeToGrid(id) },
                        onConnectDroppedToBlank = { fromId, port, wx, wy ->
                            pendingQuickLink = Triple(fromId, port, wx to wy)
                            showSimpleAddSheet = true
                        },
                        focusNodeId = focusNodeId,
                        focusRequest = focusRequest,
                        simpleSummaries = simpleMode,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            if (loading) t("正在导入脚本…")
                            else t("还没有剧情段落，点上方「新建」创建"),
                        )
                    }
                }

                // 底部选中卡片操作条：编辑 / 舞台 / 删除（两种模式一致）
                val selected = ui.selectedNode
                if (selected != null && inspectorNodeId == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(12.dp)
                            .clip(roundedShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f))
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            imageVector = nodeIcon(selected.type),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (simpleMode) simpleBarLabel(selected.type) else nodeTypeLabel(selected.type),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.width(4.dp))
                        TextButton(
                            onClick = {
                                editorState.pushUndo()
                                inspectorNodeId = selected.id
                            },
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) { Text("编辑") }
                        if (selected.type in setOf(
                                VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE,
                                VisualNodeType.DIALOGUE, VisualNodeType.NARRATION,
                            )
                        ) {
                            TextButton(
                                onClick = {
                                    editorState.pushUndo()
                                    stageNodeId = selected.id
                                },
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) { Text("舞台") }
                        }
                        if (selected.type != VisualNodeType.START) {
                            TextButton(
                                onClick = { editorState.cloneNode(selected.id) },
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) { Text("克隆") }
                        }
                        if (selected.type != VisualNodeType.START) {
                            TextButton(
                                onClick = { editorState.deleteNode(selected.id) },
                                modifier = Modifier.heightIn(min = 40.dp),
                            ) { Text("删除", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }

                // 添加卡片入口：简单与高级共用瀑布流面板（仅条目文案与类型范围不同）
                FloatingActionButton(
                    onClick = { pendingQuickLink = null; showSimpleAddSheet = true },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = t("添加节点"))
                }
            }
        }
    }

    if (showOnboarding) {
        VisualEditorOnboardingOverlay(
            onFinish = {
                modePrefs.edit().putBoolean("ve_onboard_done_v1", true).apply()
                showOnboarding = false
            },
        )
    }
    }

    // 节点检查器抽屉：简单模式与高级模式用同一个 ModalBottomSheet，只是字段文案简化
    val inspectorNode = graph?.nodes?.firstOrNull { it.id == inspectorNodeId }
    if (inspectorNode != null && graph != null) {
        if (simpleMode) {
            SimpleNodeSheet(
                node = inspectorNode,
                graph = graph,
                ui = ui,
                editorState = editorState,
                imageNames = imageNames,
                audioPaths = audioPaths,
                onOpenStage = {
                    stageNodeId = inspectorNode.id
                    inspectorNodeId = null
                },
                onDeleteNode = {
                    editorState.deleteNode(inspectorNode.id)
                    inspectorNodeId = null
                },
                onDismiss = { inspectorNodeId = null },
                onPickFromGallery = { typeHint ->
                    launchGalleryImport(inspectorNode.id, typeHint)
                },
                screenNames = screenNames,
            )
        } else NodeInspectorSheet(
            node = inspectorNode,
            graph = graph,
            characters = ui.project.characters,
            imageNames = imageNames,
            labelNames = labelNames,
            onUpdate = { transform -> editorState.updateNode(inspectorNode.id, transform) },
            onRemoveMenuChoice = { index -> editorState.removeMenuChoice(inspectorNode.id, index) },
            onOpenStage = {
                // 撤销快照打开检查器时已压过，舞台编辑共用同一步撤销
                stageNodeId = inspectorNode.id
                inspectorNodeId = null
            },
            onDisconnectPort = { port -> editorState.disconnectPort(inspectorNode.id, port) },
            onDeleteNode = {
                editorState.deleteNode(inspectorNode.id)
                inspectorNodeId = null
            },
            onDismiss = { inspectorNodeId = null },
            onPickFromGallery = if (inspectorNode.type in setOf(VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE)) {
                { launchGalleryImport(inspectorNode.id, inspectorNode.type) }
            } else null,
            screenNames = screenNames,
            onCreateScreen = { sName ->
                scope.launch(Dispatchers.IO) {
                    val (ok, msg) = ScreenSkeleton.createInProject(java.io.File(project.path), sName)
                    withContext(Dispatchers.Main) {
                        if (ok) screenIndexRefresh++ else onToast(msg)
                    }
                }
            },
        )
    }

    // 舞台摆位全屏覆盖
    val stageNode = graph?.nodes?.firstOrNull { it.id == stageNodeId }
    if (stageNode != null && graph != null) {
        StageEditorScreen(
            projectRoot = File(project.path),
            graph = graph,
            focusNode = stageNode,
            characters = ui.project.characters,
            imageDefs = ui.project.images,
            imageAssets = imageAssets,
            onUpdateNode = { nodeId, transform -> editorState.updateNode(nodeId, transform) },
            onClose = { stageNodeId = null },
        )
    }

    if (showIssues) {
        AlertDialog(
            onDismissRequest = { showIssues = false },
            icon = {
                Icon(
                    if (errors.isEmpty()) Icons.Filled.CheckCircle else Icons.Filled.Error,
                    contentDescription = null,
                )
            },
            title = { Text(t("校验与导入提示")) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (ui.issues.isEmpty() && ui.importWarnings.isEmpty()) {
                        Text(t("没有问题。"))
                    }
                    ui.issues.forEach { issue ->
                        Text(
                            text = (if (issue.severity == "error") "✕ " else "! ") + issue.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (issue.severity == "error") MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    ui.importWarnings.forEach { warning ->
                        Text("· $warning", style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showIssues = false }) { Text(t("知道了")) }
            },
        )
    }

    newGraphLabel?.let { value ->
        LabelNameDialog(
            title = "新建剧情段落",
            initial = value,
            onDismiss = { newGraphLabel = null },
            onConfirm = { label ->
                newGraphLabel = null
                editorState.addGraph(label)
            },
        )
    }
    renameLabel?.let { value ->
        LabelNameDialog(
            title = t("重命名 label"),
            initial = value,
            onDismiss = { renameLabel = null },
            onConfirm = { label ->
                renameLabel = null
                graph?.let { editorState.renameGraphLabel(it.id, label) }
            },
        )
    }

    if (showSimpleAddSheet) {
        AddNodeWaterfallSheet(
            simpleMode = simpleMode,
            onPick = { type, music ->
                val link = pendingQuickLink
                if (link != null) {
                    val (fromId, port, pt) = link
                    val id = editorState.addNodeConnectedFrom(type, pt.first.toDouble(), pt.second.toDouble(), fromId, port)
                    if (music) editorState.updateNode(id) { it.copy(text = "play music \"\"") }
                    pendingQuickLink = null
                    showSimpleAddSheet = false
                } else {
                    val offset = (graph?.nodes?.size ?: 0) % 4 * 32.0
                    val id = editorState.addNode(type, centerWorldX + offset, centerWorldY + offset)
                    if (music) editorState.updateNode(id) { it.copy(text = "play music \"\"") }
                }
            },
            onDismiss = {
                pendingQuickLink = null
                showSimpleAddSheet = false
            },
        )
    }

    if (showNodeSearch) {
        val searchSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var searchQuery by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showNodeSearch = false },
            sheetState = searchSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("查找卡片", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("按台词、标题或界面名搜索当前段落") },
                    singleLine = true,
                )
                Spacer(Modifier.height(10.dp))
                val matches = graph?.nodes.orEmpty().filter { n ->
                    searchQuery.isBlank() || n.title.contains(searchQuery, ignoreCase = true) ||
                        n.text.contains(searchQuery, ignoreCase = true) ||
                        n.screenName.contains(searchQuery, ignoreCase = true)
                }
                if (matches.isEmpty()) {
                    Text("没有找到匹配的卡片", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(matches) { n ->
                            Column(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(roundedShape(12.dp))
                                    .padding(vertical = 2.dp),
                            ) {
                                Surface(
                                    onClick = {
                                        editorState.selectNode(n.id)
                                        focusNodeId = n.id
                                        focusRequest++
                                        showNodeSearch = false
                                    },
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    shape = roundedShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            nodeTypeLabel(n.type) + (n.title.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        if (n.text.isNotBlank()) {
                                            Text(n.text.take(60), style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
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

    if (showScriptPreview) {
        val previewSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showScriptPreview = false },
            sheetState = previewSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("导出脚本预览", style = MaterialTheme.typography.titleLarge)
                Text("只读预览，尚未写入 game/；点保存并导出后生效", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                val err = previewError
                if (err != null) {
                    Surface(shape = roundedShape(16.dp), color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(err, modifier = Modifier.padding(14.dp), color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        previewFiles.keys.forEach { fname ->
                            FilterChip(
                                selected = fname == previewSelectedFile,
                                onClick = { previewSelectedFile = fname },
                                label = { Text(fname, maxLines = 1) },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = roundedShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()) {
                        SelectionContainer {
                            Column(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                                Text(
                                    text = previewFiles[previewSelectedFile].orEmpty(),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSimpleNewGraph) {
        SimpleChineseNameDialog(
            title = "新建剧情段落",
            hint = "起个中文名字就行（例如：第一章 相遇），不用想英文代号。",
            initial = "",
            onDismiss = { showSimpleNewGraph = false },
            onConfirm = { name ->
                editorState.addGraphWithDisplayName(name)
                showSimpleNewGraph = false
                fitRequest++
            },
        )
    }

    if (showSimpleRenameGraph && graph != null) {
        SimpleChineseNameDialog(
            title = "修改段落名字",
            hint = "只改这里显示的名字，已经连好的跳转不会失效。",
            initial = editorState.displayNameOf(graph),
            onDismiss = { showSimpleRenameGraph = false },
            onConfirm = { name ->
                editorState.renameGraphDisplayName(graph.id, name)
                showSimpleRenameGraph = false
            },
        )
    }

    if (showExitConfirm) {
        AlertDialog(
            onDismissRequest = { showExitConfirm = false },
            title = { Text(t("有未保存的更改")) },
            text = { Text(t("节点图还没保存。保存会同时导出 .rpy 到 game/ve_generated。")) },
            confirmButton = {
                Button(onClick = {
                    showExitConfirm = false
                    save(after = onClose)
                }) { Text(t("保存并退出")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showExitConfirm = false
                        onClose()
                    }) { Text(t("不保存退出")) }
                    TextButton(onClick = { showExitConfirm = false }) { Text(t("取消")) }
                }
            },
        )
    }
}

@Composable
private fun LabelNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    val valid = value.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*$"))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.trim() },
                    label = { Text("段落英文名（label）") },
                    singleLine = true,
                    isError = value.isNotEmpty() && !valid,
                    supportingText = {
                        if (value.isNotEmpty() && !valid) {
                            Text(t("只能用字母、数字、下划线，且不能以数字开头"))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = valid) { Text(t("确定")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("取消")) }
        },
    )
}

private val ADDABLE_TYPES = listOf(
    VisualNodeType.DIALOGUE,
    VisualNodeType.NARRATION,
    VisualNodeType.MENU,
    VisualNodeType.CONDITION,
    VisualNodeType.SCENE,
    VisualNodeType.SHOW,
    VisualNodeType.HIDE,
    VisualNodeType.ASSIGN,
    VisualNodeType.JUMP,
    VisualNodeType.CALL,
    VisualNodeType.RETURN,
    VisualNodeType.PAUSE,
    VisualNodeType.COMMENT,
    VisualNodeType.PYTHON,
    VisualNodeType.SCREEN,
)


private tailrec fun findVisualActivity(context: Context): Activity? = when (context) {
    is Activity -> context
    is ContextWrapper -> findVisualActivity(context.baseContext)
    else -> null
}



private fun simpleBarLabel(type: VisualNodeType): String = when (type) {
    VisualNodeType.DIALOGUE -> "角色说话"
    VisualNodeType.NARRATION -> "旁白"
    VisualNodeType.SCENE -> "换背景"
    VisualNodeType.SHOW -> "显示立绘"
    VisualNodeType.HIDE -> "隐藏立绘"
    VisualNodeType.MENU -> "选项分支"
    VisualNodeType.JUMP -> "跳转剧情"
    VisualNodeType.PAUSE -> "等待"
    VisualNodeType.COMMENT -> "备注"
    VisualNodeType.START -> "开始"
    VisualNodeType.RETURN -> "结束"
    else -> nodeTypeLabel(type)
}

@Composable
private fun SimpleChineseNameDialog(
    title: String,
    hint: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("中文名字") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.trim()) }, enabled = value.isNotBlank()) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
