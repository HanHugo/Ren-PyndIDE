package com.renpy.mobile.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.renpy.mobile.engine.EngineBridge
import com.renpy.mobile.model.CodeTab
import com.renpy.mobile.model.FileKind
import com.renpy.mobile.model.FileNode
import com.renpy.mobile.model.LogEntry
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.model.kindOf
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import com.renpy.mobile.ui.theme.expressiveEffectsSpec
import com.renpy.mobile.ui.theme.reduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.renpy.mobile.i18n.t
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.FilledTonalButton

/**
 * 编辑器主界面骨架（Expressive）+ 真实文件系统。
 * - 项目树来自 [ProjectManager.projectTree]，点文件真实读取内容；
 * - 标签页跟踪真实文件，编辑实时改内存，切换/保存/退出时写回磁盘；
 * - 布局：智能适配(AUTO) 宽屏双栏、窄屏抽屉；始终抽屉(DRAWER) 全尺寸抽屉。
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun EditorScreen(
    project: ProjectInfo,
    darkTheme: Boolean,
    editorLayout: EditorLayout = EditorLayout.AUTO,
    defaultFontSizeSp: Float = EDITOR_DEFAULT_FONT_SP,
    onBack: () -> Unit = {},
    onOpenManual: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onNavigateToBuild: () -> Unit = {},
    onOpenAiProviders: () -> Unit = {},
    onOpenAiPreferences: () -> Unit = {},
    // 侧栏当前 pane 由外层持有：从 AI 面板跳转到 AI 偏好/服务商再返回时，
    // EditorScreen 会被 AnimatedContent 销毁重建，若状态存在这里会退回文件树。
    sidePane: Int = 0,
    onSidePaneChange: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val reduced = reduceMotion(context)
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showQuickTools by remember { mutableStateOf(false) }
    var editorExternalCommand by remember { mutableStateOf<EditorExternalCommand?>(null) }
    var pendingErrorJump by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var showLayoutAssistant by remember { mutableStateOf(false) }
    var showCompileActions by remember { mutableStateOf(false) }
    var compiling by remember { mutableStateOf(false) }
    // 编译进度：(已编译数, 总数, 当前脚本, 阶段)
    var compileDone by remember { mutableIntStateOf(0) }
    var compileTotal by remember { mutableIntStateOf(0) }
    var compileFile by remember { mutableStateOf("") }
    var compilePhase by remember { mutableStateOf("") }
    // 字号由编辑器层持有，工具栏菜单与捏合手势共享；初始值来自外观页设置，重置回到该值
    var editorFontSize by remember(defaultFontSizeSp) { mutableFloatStateOf(defaultFontSizeSp) }

    // ── 真实文件系统状态 ──
    var treeVersion by remember { mutableIntStateOf(0) }
    val tree = remember(project.path, treeVersion) { ProjectManager.projectTree(project) }
    // 订阅微内核事件总线：扩展安装/启停/卸载后文件树自动刷新，无需重进编辑器
    DisposableEffect(project.path) {
        val sub = com.renpy.mobile.kernel.RenPyKernel.get().events.subscribe(
            com.renpy.mobile.core.kernel.ExtensionLifecycleEvent::class.java,
        ) { ev ->
            val e = ev as com.renpy.mobile.core.kernel.ExtensionLifecycleEvent
            val same = runCatching { File(e.projectPath).canonicalPath == File(project.path).canonicalPath }.getOrDefault(false)
            if (same) scope.launch(Dispatchers.Main) { treeVersion++ }
        }
        onDispose { sub.cancel() }
    }
    val tabs = remember { mutableStateListOf<CodeTab>() }
    val logs = remember { mutableStateListOf<LogEntry>() }
    // 分块加载：每个标签独立追踪"是否正在加载下一块"，按 path 记录
    val loadingChunks = remember { mutableStateListOf<String>() }

    fun nowTime() = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
    fun addLog(level: LogLevel, msg: String) {
        logs.add(LogEntry(level, nowTime(), msg))
    }

    // 内核原子文件存储与快照（项目根内 canonical 校验、乐观锁、原子替换）
    val fileStore = remember(project.path) { ProjectFileStore(File(project.path)) }
    val snapshots = remember(project.path) { LocalFileSnapshotter(File(project.path, ".renpyndide/snapshots")) }
    val openingPaths = remember { mutableStateListOf<String>() }
    var conflictTab by remember { mutableStateOf<CodeTab?>(null) }

    val MAX_EDITABLE_TEXT_BYTES = 16L * 1024 * 1024

    /**
     * 在 IO 线程读取完整文本字节并计算同源 SHA-256。
     * 修复审计 #18：不再只读首块制造 hasMoreLines 半截缓冲，杜绝「内存上半截 + 磁盘尾部」拼接覆盖并发修改。
     * 读取失败直接抛异常由调用方提示，绝不创建空白可编辑 CodeTab。
     */
    suspend fun loadTabFromDisk(node: FileNode): Pair<CodeTab, String> = withContext(Dispatchers.IO) {
        val kind = kindOf(node.name)
        if (kind != FileKind.TEXT && kind != FileKind.UNKNOWN) {
            return@withContext CodeTab(node.name, "", node.path, kind = kind) to "binary"
        }
        val f = File(node.path)
        if (f.length() > MAX_EDITABLE_TEXT_BYTES) {
            throw IllegalStateException("文件 ${f.length() / 1024 / 1024}MB 超过 16MB 安全编辑上限，请用终端工具处理")
        }
        val bytes = f.readBytes()
        val decoded = ProjectFileStore.decode(bytes)
        val hash = ProjectFileStore.sha256Hex(bytes)
        CodeTab(
            node.name, decoded.text, node.path, kind = kind,
            totalLines = -1, loadedLines = -1, baseHash = hash,
        ) to decoded.sourceEncoding
    }

    // 兼容保留回调：标签一律全量加载（hasMoreLines=false），不再分块拼接内存缓冲
    fun loadMore(tab: CodeTab) { /* no-op: 全文已在 IO 线程一次性载入 */ }

    // 打开文件（去重）：已在标签中则切换；新打开在 IO 协程异步读取，失败只提示日志、不建空白标签。
    fun openFile(node: FileNode) {
        if (node.path.isEmpty()) return
        val idx = tabs.indexOfFirst { it.path == node.path }
        if (idx >= 0) {
            selectedTab = idx
            return
        }
        if (node.path in openingPaths) return
        openingPaths.add(node.path)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { loadTabFromDisk(node) } }
            openingPaths.remove(node.path)
            val pair = result.getOrNull()
            if (pair != null) {
                val loaded = pair.first
                val enc = pair.second
                val exist = tabs.indexOfFirst { it.path == loaded.path }
                if (exist >= 0) {
                    selectedTab = exist
                } else {
                    tabs.add(loaded)
                    selectedTab = tabs.lastIndex
                }
                if (enc != "binary" && enc != "utf-8") {
                    addLog(LogLevel.INFO, t("已打开 {0}（原编码 {1}，保存后将转为标准 UTF-8）", node.name, enc))
                } else {
                    addLog(LogLevel.INFO, t("已打开 {0}", node.name))
                }
            } else {
                val msg = t("无法打开 {0}：{1}", node.name, result.exceptionOrNull()?.message ?: "")
                addLog(LogLevel.ERROR, msg)
                messenger.show(msg, MessageTone.ERROR)
            }
        }
    }

    // 外部改动自动同步：干净标签在 AI/终端改盘后自动刷新内存；脏标签仅提示一次，保存时走冲突弹窗
    val notifiedExternalHash = remember { mutableMapOf<String, String>() }
    LaunchedEffect(project.path) {
        while (true) {
            kotlinx.coroutines.delay(3500)
            val openTextTabs = tabs.toList().filter {
                it.path.isNotEmpty() && (it.kind == FileKind.TEXT || it.kind == FileKind.UNKNOWN)
            }
            for (openTab in openTextTabs) {
                val f = File(openTab.path)
                val diskHash = withContext(Dispatchers.IO) {
                    if (!f.isFile || f.length() > MAX_EDITABLE_TEXT_BYTES) null
                    else runCatching { ProjectFileStore.sha256Hex(f.readBytes()) }.getOrNull()
                }
                val action = com.renpy.mobile.core.project.FileSyncPolicy.decide(diskHash, openTab.baseHash, openTab.dirty)
                when (action) {
                    com.renpy.mobile.core.project.FileSyncPolicy.Action.UNCHANGED,
                    com.renpy.mobile.core.project.FileSyncPolicy.Action.DELETED_ON_DISK -> Unit
                    com.renpy.mobile.core.project.FileSyncPolicy.Action.NOTIFY_DIRTY_CONFLICT -> {
                        val key = diskHash ?: ""
                        if (notifiedExternalHash[openTab.path] != key) {
                            notifiedExternalHash[openTab.path] = key
                            addLog(LogLevel.WARNING, t("检测到外部修改：{0}（你有未保存修改，保存时可选择保留磁盘版或备份后覆盖）", openTab.fileName))
                        }
                    }
                    com.renpy.mobile.core.project.FileSyncPolicy.Action.RELOAD_CLEAN -> {
                        val node = FileNode(openTab.fileName, false, emptyList(), openTab.path)
                        val fresh = withContext(Dispatchers.IO) { runCatching { loadTabFromDisk(node) }.getOrNull()?.first }
                        if (fresh != null) {
                            val idx = tabs.indexOfFirst { it.path == openTab.path }
                            // 二次复核 dirty/baseHash，读取期间用户开始打字则放弃本次覆盖
                            if (idx >= 0 && !tabs[idx].dirty && tabs[idx].baseHash == openTab.baseHash) {
                                tabs[idx] = fresh
                                notifiedExternalHash.remove(openTab.path)
                            }
                        }
                    }
                }
            }
        }
    }

    // 首次进入：自动打开 game/script.rpy（若存在），异步 IO 打开
    LaunchedEffect(project.path) {
        val first = findFile(tree, "script.rpy")
            ?: flattenFiles(tree).firstOrNull { kindOf(it.name) == FileKind.TEXT }
        if (first != null) openFile(first)
    }

    /**
     * 同步在 IO 线程执行一次保存（不在主线程拼大文件/写盘）。
     * expectedHash 乐观锁：若打开后磁盘被 AI/终端改过，返回 CONFLICT 由 UI 弹窗让用户选择。
     */
    suspend fun doSaveNow(tab: CodeTab, force: Boolean): String {
        val file = File(tab.path)
        val outcome = withContext(Dispatchers.IO) {
            if (force) snapshots.snapshot(listOf(file))
            fileStore.writeUtf8(file, tab.content, expectedHash = if (force) null else tab.baseHash)
        }
        // 以下回写 Compose 状态与日志在主线程执行
        return when (val w = outcome) {
            is WriteOutcome.Written -> {
                val i = tabs.indexOfFirst { it.path == tab.path }
                if (i >= 0) {
                    val cur = tabs[i]
                    tabs[i] = cur.copy(baseHash = w.newHash, dirty = cur.content != tab.content)
                }
                addLog(LogLevel.SUCCESS, t("已保存 {0}", tab.fileName))
                "OK"
            }
            is WriteOutcome.Conflict -> "CONFLICT"
            is WriteOutcome.Rejected -> {
                addLog(LogLevel.ERROR, t("保存失败：{0}", w.reason))
                "REJECTED:" + w.reason
            }
        }
    }

    fun saveTabAsync(tab: CodeTab, onDone: (Boolean) -> Unit = {}) {
        if (tab.path.isEmpty() || !tab.dirty) {
            onDone(true)
            return
        }
        scope.launch {
            val r = runCatching { doSaveNow(tab, force = false) }.getOrDefault("REJECTED:exception")
            when {
                r == "OK" -> onDone(true)
                r == "CONFLICT" -> {
                    conflictTab = tab
                    onDone(false)
                }
                else -> {
                    messenger.show(t("保存 {0} 失败，请查看日志", tab.fileName), MessageTone.ERROR)
                    onDone(false)
                }
            }
        }
    }

    // 保存全部脏标签：全部在 IO 线程顺序完成后在主线程回调，编译/打包入口据此等待落盘结果。
    fun saveAll(onDone: (Boolean) -> Unit = {}) {
        val dirtyTabs = tabs.filter { it.dirty && it.path.isNotEmpty() }
        if (dirtyTabs.isEmpty()) {
            onDone(true)
            return
        }
        scope.launch {
            var allOk = true
            for (tab in dirtyTabs) {
                // 已不在标签列表或已变干净则跳过
                val latest = tabs.firstOrNull { it.path == tab.path } ?: continue
                if (!latest.dirty) continue
                val r = runCatching { doSaveNow(latest, force = false) }.getOrDefault("REJECTED:exception")
                if (r == "CONFLICT") {
                    allOk = false
                    conflictTab = latest
                    break
                } else if (r != "OK") {
                    allOk = false
                }
            }
            onDone(allOk)
        }
    }

    // ── 布局计算 ──
    val activity = LocalContext.current as Activity
    val windowSize = calculateWindowSizeClass(activity)
    val useDualPane = editorLayout == EditorLayout.AUTO &&
        windowSize.widthSizeClass != WindowWidthSizeClass.Compact
    // 侧栏宽度：文件树占 0.72，AI 助手占 0.94（对话/表格需要更大空间）。
    // 关键：宽度不做逐帧动画。宽度变化会让 AI 消息 LazyColumn 每一帧重新测量所有
    // Markdown span，这是切换卡顿的主因之一。改为离散切换，过渡感由 pane 的
    // alpha/位移 180ms 动画承担，视觉依旧顺滑但零重测量抖动。
    val drawerRatio = if (sidePane == 1) 0.94f else 0.72f
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val drawerWidth = (screenWidthDp * drawerRatio).dp
    // 不可见 pane 整体平移到屏幕外：这样它既保留在组合中（状态/测量不丢，
    // 切回不卡顿），又完全不参与命中测试——不会拦截可见 pane 的点击，
    // 也不会出现「点击穿透到下层 pane」的问题。graphicsLayer 的平移会连续
    // 跟随 aiProgress，切换动画平滑；同时该平移也反映到命中测试（移出即不拦截）。
    val offscreenPx = with(androidx.compose.ui.platform.LocalDensity.current) { screenWidthDp.dp.toPx() }
    // 双栏模式下侧栏也随 pane 变化：AI 助手给更宽的固定宽度。
    val dualPaneWidth = if (sidePane == 1) 420.dp else 280.dp

    val toggleDrawer: () -> Unit = {
        scope.launch {
            if (drawerState.isOpen) drawerState.close() else drawerState.open()
        }
    }

    BackHandler(enabled = true) {
        showExitDialog = !showExitDialog
    }

    if (showExitDialog) {
        ExitProjectDialog(
            onDismiss = { showExitDialog = false },
            onSaveExit = {
                saveAll { ok ->
                    if (ok) {
                        showExitDialog = false
                        onBack()
                    } else {
                        messenger.show(t("存在未保存成功的文件，请处理后再退出"), MessageTone.WARNING)
                    }
                }
            },
            projectName = project.name,
        )
    }

    // 外部修改冲突弹窗：不拿编辑器缓存盲盖磁盘
    val currentConflict = conflictTab
    if (currentConflict != null) {
        AlertDialog(
            onDismissRequest = { conflictTab = null },
            title = { Text(t("文件已被外部修改")) },
            text = { Text(t("「{0}」在你打开后被 AI 或终端改动过。直接保存会覆盖那些改动，你希望怎么处理？", currentConflict.fileName)) },
            confirmButton = {
                TextButton(onClick = {
                    conflictTab = null
                    scope.launch {
                        val r = runCatching { doSaveNow(currentConflict, force = true) }.getOrDefault("REJECTED")
                        if (r == "OK") messenger.show(t("已备份原盘版本并保存 {0}", currentConflict.fileName), MessageTone.SUCCESS)
                        else messenger.show(t("覆盖保存失败"), MessageTone.ERROR)
                    }
                }) { Text(t("备份后覆盖")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    conflictTab = null
                    scope.launch {
                        val node = FileNode(currentConflict.fileName, false, emptyList(), currentConflict.path)
                        val fresh = withContext(Dispatchers.IO) { runCatching { loadTabFromDisk(node) } }.getOrNull()?.first
                        val idx = tabs.indexOfFirst { it.path == currentConflict.path }
                        if (fresh != null && idx >= 0) {
                            tabs[idx] = fresh
                            messenger.show(t("已重新加载磁盘最新内容"), MessageTone.INFO)
                        }
                    }
                }) { Text(t("保留磁盘版")) }
            },
        )
    }

    // 编译成功后：预览 / 打包 二选一（M3 Expressive 选择卡）
    if (showCompileActions) {
        CompileActionsDialog(
            onDismiss = { showCompileActions = false },
            onPreview = {
                showCompileActions = false
                scope.launch {
                    // 默认带调试器，方便预览异常时抓取日志定位问题
                    val r = com.renpy.mobile.engine.PreviewLauncher.launch(context, project.path, debugEnabled = true)
                    withContext(Dispatchers.Main) {
                        messenger.show(r.message, if (r.ok) MessageTone.SUCCESS else MessageTone.ERROR,
                            duration = SnackbarDuration.Long)
                        if (r.detail.isNotBlank()) addLog(LogLevel.INFO, r.detail)
                    }
                }
            },
            onBuild = {
                showCompileActions = false
                saveAll { ok -> if (ok) onNavigateToBuild() }
            },
        )
    }

    val currentTab = tabs.getOrNull(selectedTab)
    LaunchedEffect(pendingErrorJump, currentTab?.path) {
        val pj = pendingErrorJump
        if (pj != null && currentTab?.path == pj.first) {
            pendingErrorJump = null
            editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.JUMP_TO_LINE, pj.second)
        }
    }

    // 左侧/侧栏抽屉：专注「项目文件」，AI 助手独立放到右侧 / 半屏抽屉
    val treeContent: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Text(
                text = t("项目文件"),
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            )
            HorizontalDivider()
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                ProjectTree(
                    project = project,
                    nodes = tree,
                    selectedPath = currentTab?.path ?: "",
                    onFileClick = { openFile(it) },
                    onTreeChanged = { treeVersion++ },
                )
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = {
                        onSidePaneChange(1)
                        if (!useDualPane && drawerState.isOpen) scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(t("打开 AI 助手"))
                }
            }
        }
    }

    // 编辑区
    val editorContent: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                AppToolbar(
                    drawerOpen = drawerState.isOpen,
                    onToggleDrawer = toggleDrawer,
                    showDrawerButton = !useDualPane,
                    onToggleAi = { onSidePaneChange(if (sidePane == 1) 0 else 1) },
                    aiActive = sidePane == 1,
                    quickToolsOpen = showQuickTools,
                    onToggleQuickTools = { showQuickTools = !showQuickTools },
                    onToggleLayoutAssistant = {
                        // 打开布局助手前先保存当前文件，确保解析器读到最新脚本
                        saveAll { ok ->
                            if (ok) {
                                showLayoutAssistant = true
                                addLog(LogLevel.INFO, t("布局助手已打开"))
                            } else {
                                messenger.show(t("有文件尚未保存成功，请先处理保存冲突"), MessageTone.WARNING)
                            }
                        }
                    },
                    onOpenManual = onOpenManual,
                    onOpenExtensions = onOpenExtensions,
                    onOpenFind = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_FIND) },
                    onOpenGoToLine = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_GOTO) },
                    onZoomIn = { editorFontSize = (editorFontSize + 1f).coerceAtMost(EDITOR_MAX_FONT_SP) },
                    onZoomOut = { editorFontSize = (editorFontSize - 1f).coerceAtLeast(EDITOR_MIN_FONT_SP) },
                    onResetFont = { editorFontSize = defaultFontSizeSp },
                    onSave = {
                        val tab = currentTab
                        when {
                            tab == null ->
                                messenger.show(t("没有打开的文件"), MessageTone.WARNING)
                            !tab.dirty ->
                                messenger.show(t("「{0}」没有未保存的更改", tab.fileName), MessageTone.INFO)
                            else -> {
                                saveTabAsync(tab) { ok ->
                                    if (ok) messenger.show(t("已保存 {0}", tab.fileName), MessageTone.SUCCESS)
                                }
                            }
                        }
                    },
                    compiling = compiling,
                    onCancelCompile = {
                        if (!compiling) return@AppToolbar
                        addLog(LogLevel.WARNING, t("正在取消编译…"))
                        com.renpy.mobile.engine.CompileService.cancel(context)
                        messenger.show(t("已请求取消编译"), MessageTone.INFO)
                    },
                    onBuild = {
                        // 进入打包界面前先保存，避免打包到旧脚本
                        saveAll { ok ->
                            if (ok) onNavigateToBuild()
                            else messenger.show(t("有文件尚未保存成功，请先处理保存冲突"), MessageTone.WARNING)
                        }
                    },
                    building = false,
                    onRun = {
                        if (compiling) return@AppToolbar
                        saveAll { savedOk ->
                            if (!savedOk) {
                                messenger.show(t("有文件尚未保存成功，请先处理保存冲突"), MessageTone.WARNING)
                            } else {
                                compiling = true
                                // 重置进度显示
                                compileDone = 0
                                compileTotal = 0
                                compileFile = ""
                                compilePhase = t("准备编译环境")
                                // 清空上次日志：否则上轮的错误会被计入本次，
                                // 导致编译成功后胶囊仍显示"构建失败"（或反之）。
                                logs.clear()
                                // 编译前先保存全部脏文件，保证编译器读到的是最新脚本
                                saveAll()
                                scope.launch {
                                    // 唯一编译路径：内置 librenpython.so 引擎（无 Termux / pkg / hook / root）
                                    val runCompile = suspend {
                                        EngineBridge.compile(
                                            context, project,
                                            onLog = { level, msg ->
                                                scope.launch(Dispatchers.Main) { addLog(level, msg) }
                                            },
                                            onProgress = { done, total, file, phase ->
                                                scope.launch(Dispatchers.Main) {
                                                    compileDone = done
                                                    compileTotal = total
                                                    compileFile = file
                                                    compilePhase = phase
                                                }
                                            },
                                        )
                                    }
                                    var result = runCompile()
                                    // 偶发 native SIGSEGV 重试一次（子进程崩溃后状态干净，重跑通常能过）。
                                    // 只重试一次，避免确定性崩溃掩盖真实错误、让等待翻倍。
                                    if (!result.success && result.message.contains("NATIVE_CRASH")) {
                                        addLog(LogLevel.WARNING, t("引擎 native 崩溃，自动重试一次…"))
                                        result = runCompile()
                                    }
                                    messenger.show(
                                        result.message,
                                        if (result.success) MessageTone.SUCCESS else MessageTone.ERROR,
                                    )
                                    compiling = false
                                    // 编译成功：弹出「预览 / 打包」选择卡
                                    if (result.success) showCompileActions = true
                                }
                            }
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
            ) {
                TabBar(
                    tabs = tabs,
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    onClose = { idx ->
                        if (idx in tabs.indices) {
                            val target = tabs[idx]
                            val closeNow = {
                                val i = tabs.indexOfFirst { it.path == target.path }
                                if (i >= 0) {
                                    tabs.removeAt(i)
                                    selectedTab = selectedTab.coerceAtMost((tabs.lastIndex).coerceAtLeast(0))
                                }
                            }
                            if (!target.dirty || target.path.isEmpty()) {
                                closeNow()
                            } else {
                                // 脏标签先落盘，只有保存成功才关闭标签（杜绝点关闭丢稿）
                                saveTabAsync(target) { ok ->
                                    if (ok) closeNow()
                                    else messenger.show(t("保存失败，标签未关闭"), MessageTone.WARNING)
                                }
                            }
                        }
                    },
                )
                HorizontalDivider()

                // 上下分区：编辑器占满剩余空间，构建状态栏在底部独立占位。
                // 旧的 Box 叠加方案里 CodeEditor 用 fillMaxSize() 铺满整个 Box，
                // 底部胶囊/展开抽屉必然压在代码最后几行上。改成 Column 后两者互不重叠。
                Column(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        if (currentTab != null) {
                            when (currentTab.kind) {
                                FileKind.IMAGE -> ImageViewer(
                                    path = currentTab.path,
                                    fileName = currentTab.fileName,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                FileKind.AUDIO -> AudioViewer(
                                    path = currentTab.path,
                                    fileName = currentTab.fileName,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                FileKind.KEYSTORE -> KeystoreViewer(
                                    path = currentTab.path,
                                    fileName = currentTab.fileName,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                else -> CodeEditor(
                                    code = currentTab.content,
                                    onCodeChange = { newText ->
                                        tabs[selectedTab] = currentTab.copy(content = newText, dirty = true)
                                    },
                                    darkTheme = darkTheme,
                                    fontSizeSp = editorFontSize,
                                    onFontSizeChange = { editorFontSize = it },
                                    modifier = Modifier.fillMaxSize(),
                                    totalLines = currentTab.totalLines,
                                    loadedLines = currentTab.loadedLines,
                                    loadingMore = currentTab.path in loadingChunks,
                                    onLoadMore = { loadMore(currentTab) },
                                    filePath = currentTab.path,
                                    externalCommand = editorExternalCommand,
                                    onExternalCommandConsumed = { editorExternalCommand = null },
                                )
                            }
                        } else {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(t("从左侧项目树打开一个文件"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    // 日志面板只在代码类文件显示，媒体查看器不叠加
                    if (currentTab == null || currentTab.kind == FileKind.TEXT || currentTab.kind == FileKind.UNKNOWN) {
                        LogPanel(
                            logs = if (logs.isEmpty()) defaultLogs() else logs,
                            compiling = compiling,
                            compileDone = compileDone,
                            compileTotal = compileTotal,
                            compileFile = compileFile,
                            compilePhase = compilePhase,
                            onClear = { logs.clear() },
                            onLocate = { entry ->
                                if (entry.file.isNotBlank()) {
                                    pendingErrorJump = entry.file to entry.line.coerceAtLeast(1)
                                    val node = FileNode(
                                        name = entry.file.substringAfterLast('/'),
                                        isDirectory = false,
                                        path = entry.file,
                                    )
                                    openFile(node)
                                    addLog(LogLevel.INFO, t("正在定位到 {0}:{1}", node.name, entry.line.coerceAtLeast(1)))
                                } else {
                                    messenger.show(t("该日志没有关联源文件位置"), MessageTone.INFO)
                                }
                            },
                        )
                    }
                }
            }

            // 布局助手：解析 rpy 布局并可视化编辑（ModalBottomSheet overlay）
            if (showLayoutAssistant && currentTab != null) {
                LayoutAssistantSheet(
                    project = project,
                    currentFilePath = currentTab.path,
                    onDismiss = { showLayoutAssistant = false },
                    onApplyCode = { newCode ->
                        // 布局助手回写了当前打开的文件：同步内存标签 + 标记脏，并刷新磁盘哈希防止误判外部冲突
                        val idx = tabs.indexOfFirst { it.path == currentTab.path }
                        if (idx >= 0) {
                            tabs[idx] = tabs[idx].copy(content = newCode, dirty = true)
                        }
                        scope.launch {
                            val h = withContext(Dispatchers.IO) { runCatching { fileStore.hashOf(currentTab.path.let { File(it) }) }.getOrNull() }
                            val i2 = tabs.indexOfFirst { it.path == currentTab.path }
                            if (i2 >= 0) tabs[i2] = tabs[i2].copy(baseHash = h)
                        }
                    },
                    onToast = { msg ->
                        addLog(LogLevel.INFO, msg)
                        messenger.show(msg, MessageTone.INFO)
                    },
                )
            }

        }
    }

    // 抽屉打开时把代码区模糊并压暗，形成"焦点转移到侧边面板"的层次感（双栏模式无需模糊）。
    // 模糊/压暗属于效果属性，走 effects spring（damping 1.0 不回弹）；Reduce Motion 时 snap。
    val drawerFocus by animateFloatAsState(
        targetValue = if (!useDualPane && drawerState.isOpen) 1f else 0f,
        animationSpec = expressiveEffectsSpec(reduced),
        label = "drawerFocus",
    )
    val codeBlur = drawerFocus * 9f

    // 系统返回键优先关闭 AI 抽屉，再退回上一页
    androidx.activity.compose.BackHandler(enabled = sidePane == 1) {
        onSidePaneChange(0)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val maxW = maxWidth
        val maxH = maxHeight

        if (useDualPane) {
            Row(modifier = Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier.width(dualPaneWidth).fillMaxSize(),
                    shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = 4.dp,
                ) {
                    treeContent()
                }
                Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                    editorContent()
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    Surface(
                        modifier = Modifier.width(drawerWidth).fillMaxSize(),
                        shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shadowElevation = 8.dp,
                    ) {
                        treeContent()
                    }
                },
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize().blur(codeBlur.dp)) {
                        editorContent()
                    }
                    if (drawerFocus > 0.001f) {
                        Box(
                            modifier = Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f * drawerFocus)),
                        )
                    }
                }
            }
        }

        // ── AI 抽屉（宽屏右侧停靠 / 手机半屏底部抽屉）──
        // 常驻组合不销毁 AiAssistantPanel：关闭时滑出屏幕并隐藏 alpha，避免反复重读历史与解析 Markdown
        val aiOpen = sidePane == 1
        val aiProgress by animateFloatAsState(
            targetValue = if (aiOpen) 1f else 0f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "aiDrawerProgress",
        )
        val scrimColor = MaterialTheme.colorScheme.scrim
        if (aiProgress > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(4f)
                    .background(scrimColor.copy(alpha = 0.28f * aiProgress))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSidePaneChange(0) },
            )
        }
        val aiPanelWidth = if (useDualPane) (maxW * 0.44f).coerceAtMost(460.dp) else maxW * 0.95f
        val aiPanelHeight = if (useDualPane) maxH else (maxH * 0.64f).coerceAtLeast(280.dp)
        val aiPanelShape = if (useDualPane) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
            else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        val translateOffscreen = with(androidx.compose.ui.platform.LocalDensity.current) {
            if (useDualPane) (aiPanelWidth + 32.dp).toPx() else (aiPanelHeight + 32.dp).toPx()
        }
        Surface(
            modifier = Modifier
                .then(
                    if (useDualPane) Modifier.align(Alignment.CenterEnd).width(aiPanelWidth).fillMaxHeight()
                    else Modifier.align(Alignment.BottomCenter).width(aiPanelWidth).height(aiPanelHeight)
                )
                .zIndex(if (aiOpen) 5f else 1f)
                .graphicsLayer {
                    alpha = aiProgress.coerceIn(0f, 1f)
                    if (useDualPane) translationX = (1f - aiProgress) * translateOffscreen
                    else translationY = (1f - aiProgress) * translateOffscreen
                }
                .imePadding(),
            shape = aiPanelShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(t("AI 助手"), style = MaterialTheme.typography.titleMediumEmphasized, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onSidePaneChange(0) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(t("收起"))
                    }
                }
                HorizontalDivider()
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AiAssistantPanel(
                        project = project,
                        modifier = Modifier.fillMaxSize(),
                        onOpenSettings = onOpenAiProviders,
                        onOpenPreferences = onOpenAiPreferences,
                    )
                }
            }
        }
    }
}

/** 在项目树中按文件名找第一个匹配文件。 */
private fun findFile(nodes: List<FileNode>, name: String): FileNode? {
    nodes.forEach { n ->
        if (!n.isDirectory && n.name.equals(name, ignoreCase = true)) return n
        if (n.isDirectory) findFile(n.children, name)?.let { return it }
    }
    return null
}

/** 拍平所有文件节点。 */
private fun flattenFiles(nodes: List<FileNode>): List<FileNode> = buildList {
    nodes.forEach { n ->
        if (!n.isDirectory) add(n)
        else addAll(flattenFiles(n.children))
    }
}

private fun defaultLogs() = listOf(
    LogEntry(LogLevel.INFO, t("现在"), t("项目已加载，可以开始编辑")),
)
