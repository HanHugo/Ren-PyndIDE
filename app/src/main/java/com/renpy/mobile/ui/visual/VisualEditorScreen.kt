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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Comment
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
import kotlin.math.roundToInt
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
    var topMenuOpen by remember { mutableStateOf(false) }
    var graphMenuOpen by remember { mutableStateOf(false) }
    var showGraphSheet by remember { mutableStateOf(false) }
    var graphFilter by remember { mutableStateOf("") }
    var canvasScale by remember { mutableStateOf(0.85f) }
    var scaleBadgeVisible by remember { mutableStateOf(false) }
    var noteDialogOpen by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    LaunchedEffect(canvasScale) {
        scaleBadgeVisible = true
        kotlinx.coroutines.delay(850)
        scaleBadgeVisible = false
    }
    var deleteGraphConfirm by remember { mutableStateOf(false) }
    var dismissedErrorKey by remember { mutableStateOf<String?>(null) }

    var showIssues by remember { mutableStateOf(false) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var newGraphLabel by remember { mutableStateOf<String?>(null) }
    var renameLabel by remember { mutableStateOf<String?>(null) }
    val centerWorldRef = remember { DoubleArray(2) }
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

    val issuesSnapshot = remember(ui.project, ui.knownScreens) {
        com.renpy.mobile.core.visual.VisualValidator.validate(ui.project, knownScreens = ui.knownScreens)
    }
    val errors = remember(issuesSnapshot) { issuesSnapshot.filter { it.severity == "error" } }
    val warnings = remember(issuesSnapshot) { issuesSnapshot.filter { it.severity != "error" } }

    fun openScriptPreview() {
        val exported = runCatching { RpyExporter.export(ui.project.copy(activeGraphId = ui.activeGraphId)) }
        exported.onSuccess { files ->
            previewFiles = files
            val activeG = ui.project.graphs.firstOrNull { it.id == ui.activeGraphId }
            val preferred = activeG?.let { RpyExporter.storyTargetRelativePath(it) }
            previewSelectedFile = (preferred?.takeIf { files.containsKey(it) }) ?: files.keys.firstOrNull()
            previewError = null
        }.onFailure { e ->
            previewFiles = emptyMap()
            previewError = e.message ?: "导出预览生成失败"
        }
        showScriptPreview = true
    }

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
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "撤销")
                    }
                    IconButton(onClick = { editorState.redo() }, enabled = ui.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = "重做")
                    }
                    Box {
                        IconButton(onClick = { topMenuOpen = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = topMenuOpen, onDismissRequest = { topMenuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("适配全图") },
                                onClick = { topMenuOpen = false; fitRequest++ },
                            )
                            DropdownMenuItem(
                                text = { Text("预览脚本") },
                                onClick = { topMenuOpen = false; openScriptPreview() },
                            )
                            DropdownMenuItem(
                                text = { Text("网格吸附") },
                                trailingIcon = { Checkbox(checked = snapGrid, onCheckedChange = null) },
                                onClick = {
                                    snapGrid = !snapGrid
                                    modePrefs.edit().putBoolean("snap_grid", snapGrid).apply()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("使用引导") },
                                onClick = { topMenuOpen = false; showOnboarding = true },
                            )
                        }
                    }
                    IconButton(onClick = { save() }, enabled = !saving) {
                        Icon(
                            Icons.Filled.Save,
                            contentDescription = "保存并导出",
                            tint = if (ui.dirty) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                // 简单/高级：紧凑分段控件（两种模式同一骨架，只切换显示文案）
                Row(
                    modifier = Modifier
                        .clip(roundedShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(true to "简单", false to "高级").forEach { (isSimple, label) ->
                        val active = simpleMode == isSimple
                        Surface(
                            onClick = {
                                simpleMode = isSimple
                                modePrefs.edit().putString("mode", if (isSimple) "simple" else "advanced").apply()
                                inspectorNodeId = null
                            },
                            shape = roundedShape(9.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                // 当前段落选择器：点开弹窗选段落、重命名、删除
                Surface(
                    onClick = { showGraphSheet = true },
                    shape = roundedShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = graph?.let { if (simpleMode) editorState.displayNameOf(it) else it.label } ?: "选择段落",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // 仅显示阻断导出的真实错误，可关闭
            val errorKey = errors.joinToString("|") { it.message }
            if (errors.isNotEmpty() && dismissedErrorKey != errorKey) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(roundedShape(10.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(start = 12.dp, end = 4.dp),
                ) {
                    Text(
                        text = "校验错误 ${errors.size} 项，无法导出",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { showIssues = true }, modifier = Modifier.heightIn(min = 34.dp)) {
                        Text(t("详情"))
                    }
                    IconButton(onClick = { dismissedErrorKey = errorKey }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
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
                        onScaleChanged = { canvasScale = it },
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
                        onViewportCenterChanged = { x, y -> centerWorldRef[0] = x; centerWorldRef[1] = y },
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

                Surface(
                    shape = roundedShape(24.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 2.dp,
                    shadowElevation = 2.dp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                        IconButton(onClick = { showNodeSearch = true }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.Search, contentDescription = "查找", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { editorState.autoArrangeActiveGraph(); fitRequest++ }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.AutoFixHigh, contentDescription = "整理布局", modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { fitRequest++ }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.FitScreen, contentDescription = "适配全图", modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // 左下角缩放比例：只在缩放发生变化时渐显，停止变化约 0.85s 后渐隐
                val selected = ui.selectedNode
                val scaleBadgeAlpha by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (scaleBadgeVisible) 1f else 0f,
                    animationSpec = tween(durationMillis = if (scaleBadgeVisible) 180 else 480),
                    label = "scaleBadgeAlpha",
                )
                if (scaleBadgeAlpha > 0.01f) {
                    Surface(
                        shape = roundedShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 14.dp, bottom = if (selected != null && inspectorNodeId == null) 88.dp else 16.dp)
                            .graphicsLayer { alpha = scaleBadgeAlpha }
                            .zIndex(7f),
                    ) {
                        Text(
                            text = "${(canvasScale * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }

                // 底部选中卡片操作条：居中悬浮胶囊，纯动作图标+短文案，不显示类型提示文字，两模式一致
                if (selected != null && inspectorNodeId == null) {
                    Surface(
                        shape = roundedShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 8.dp,
                        tonalElevation = 0.dp,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            .zIndex(5f),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                        ) {
                            ToolbarAction(icon = Icons.Filled.Edit, label = "编辑") {
                                editorState.pushUndo()
                                inspectorNodeId = selected.id
                            }
                            ToolbarAction(
                                icon = Icons.Filled.Comment,
                                label = "备注",
                                active = selected.note.isNotBlank(),
                            ) { noteDraft = selected.note; noteDialogOpen = true }
                            if (selected.type in setOf(
                                    VisualNodeType.SCENE, VisualNodeType.SHOW, VisualNodeType.HIDE,
                                    VisualNodeType.DIALOGUE, VisualNodeType.NARRATION,
                                )
                            ) {
                                ToolbarAction(icon = Icons.Filled.Image, label = "舞台") {
                                    editorState.pushUndo()
                                    stageNodeId = selected.id
                                }
                            }
                            if (selected.type != VisualNodeType.START) {
                                ToolbarAction(icon = Icons.Filled.ContentCopy, label = "克隆") {
                                    editorState.cloneNode(selected.id)
                                }
                                ToolbarAction(
                                    icon = Icons.Filled.Delete,
                                    label = "删除",
                                    tint = MaterialTheme.colorScheme.error,
                                ) { editorState.deleteNode(selected.id) }
                            }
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
            title = { Text("错误详情") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    errors.forEach { issue ->
                        Text("✕ " + issue.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(6.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showIssues = false }) { Text(t("关闭")) } },
        )
    }

    if (deleteGraphConfirm && graph != null) {
        val curGraph = graph
        AlertDialog(
            onDismissRequest = { deleteGraphConfirm = false },
            title = { Text("删除「${if (simpleMode) editorState.displayNameOf(curGraph) else curGraph.label}」？") },
            confirmButton = {
                TextButton(onClick = {
                    editorState.deleteGraph(curGraph.id)
                    deleteGraphConfirm = false
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteGraphConfirm = false }) { Text(t("取消")) } },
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
            title = "重命名段落",
            initial = value,
            onDismiss = { renameLabel = null },
            onConfirm = { label ->
                renameLabel = null
                graph?.let { editorState.renameGraphLabel(it.id, label) }
            },
        )
    }

    val noteTarget = ui.selectedNode
    if (noteDialogOpen && noteTarget != null) {
        AlertDialog(
            onDismissRequest = { noteDialogOpen = false },
            title = { Text("卡片备注") },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it.take(200) },
                    placeholder = { Text("给这张卡片写点备注（只显示在画布上）") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    editorState.pushUndo()
                    editorState.updateNode(noteTarget.id) { it.copy(note = noteDraft.trim()) }
                    noteDialogOpen = false
                }) { Text("保存") }
            },
            dismissButton = {
                Row {
                    if (noteTarget.note.isNotBlank()) {
                        TextButton(onClick = {
                            editorState.pushUndo()
                            editorState.updateNode(noteTarget.id) { it.copy(note = "") }
                            noteDialogOpen = false
                        }) { Text("清除") }
                    }
                    TextButton(onClick = { noteDialogOpen = false }) { Text("取消") }
                }
            },
        )
    }

    if (showGraphSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showGraphSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("剧情段落", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        showGraphSheet = false
                        if (simpleMode) showSimpleNewGraph = true else newGraphLabel = ""
                    }) { Text("新建段落") }
                }
                Spacer(Modifier.height(8.dp))
                if (ui.project.graphs.size > 6) {
                    OutlinedTextField(
                        value = graphFilter,
                        onValueChange = { graphFilter = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("搜索段落名") },
                    )
                    Spacer(Modifier.height(8.dp))
                }
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(ui.project.graphs.filter { g ->
                        graphFilter.isBlank() || g.label.contains(graphFilter, ignoreCase = true) ||
                            editorState.displayNameOf(g).contains(graphFilter, ignoreCase = true)
                    }) { g ->
                        val isActive = g.id == ui.activeGraphId
                        Surface(
                            onClick = { editorState.selectGraph(g.id); showGraphSheet = false },
                            shape = roundedShape(14.dp),
                            color = if (isActive) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        if (simpleMode) editorState.displayNameOf(g) else g.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${g.nodes.size} 个节点", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (isActive) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = null,
                                        modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                                IconButton(onClick = {
                                    editorState.selectGraph(g.id)
                                    showGraphSheet = false
                                    if (simpleMode) showSimpleRenameGraph = true else renameLabel = g.label
                                }) {
                                    Icon(Icons.Filled.Edit, contentDescription = "重命名", modifier = Modifier.size(18.dp))
                                }
                                if (ui.project.graphs.size > 1) {
                                    IconButton(onClick = {
                                        editorState.selectGraph(g.id)
                                        showGraphSheet = false
                                        deleteGraphConfirm = true
                                    }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "删除",
                                            modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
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
                    val id = editorState.addNode(type, centerWorldRef[0] + offset, centerWorldRef[1] + offset)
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
            title = "新建段落",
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
            title = "重命名段落",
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
                    label = { Text("label 名称") },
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
    initial: String,
    confirmLabel: String = t("确定"),
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("取消")) }
        },
    )
}


@Composable
private fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    tint: androidx.compose.ui.graphics.Color? = null,
    onClick: () -> Unit,
) {
    val fg = tint ?: if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = onClick,
        shape = roundedShape(16.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(19.dp))
            Spacer(Modifier.height(2.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
        }
    }
}
