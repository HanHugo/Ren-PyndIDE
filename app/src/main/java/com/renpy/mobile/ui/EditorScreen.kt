package com.renpy.mobile.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import com.renpy.mobile.ui.EDITOR_CHUNK_LINES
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.renpy.mobile.kernel.RenPyKernel
import com.renpy.mobile.kernel.KernelEngineServices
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.renpy.mobile.core.project.TreeRefreshPolicy
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.draw.clip
import androidx.compose.material3.IconButton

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
    var exitSaving by remember { mutableStateOf(false) }
    var showQuickTools by remember { mutableStateOf(false) }
    var editorExternalCommand by remember { mutableStateOf<EditorExternalCommand?>(null) }
    var pendingErrorJump by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var showVisualEditor by rememberSaveable { mutableStateOf(false) }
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
    var tree by remember(project.path) { mutableStateOf<List<FileNode>>(emptyList()) }
    // 触发式刷新（AI/树内操作/保存/回前台/切回文件树 pane 时 treeVersion 自增）：IO 线程重建树
    LaunchedEffect(project.path, treeVersion) {
        val fresh = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { ProjectManager.projectTree(project) }.getOrDefault(emptyList())
        }
        tree = fresh
    }
    // 后台轻量指纹轮询（2 秒一次，IO 线程扫元数据，仅在有变化时才更新 Compose 状态）：
    // 覆盖 AI 写文件、终端改盘、外部编辑器保存等不会触发 treeVersion 的场景。
    LaunchedEffect(project.path) {
        var lastSig = Long.MIN_VALUE
        while (true) {
            val pair = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val nodes = ProjectManager.projectTree(project)
                    Pair(TreeRefreshPolicy.signature(nodes), nodes)
                }.getOrNull()
            }
            if (pair != null && (lastSig == Long.MIN_VALUE || pair.first != lastSig)) {
                lastSig = pair.first
                tree = pair.second
            }
            kotlinx.coroutines.delay(2000)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, project.path) {
        val obs = LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_RESUME) treeVersion++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(sidePane) {
        if (sidePane == 0) treeVersion++
    }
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
    // 打开工程即迁移旧 visual_editor/ 到隐藏目录，并把被旧版移出 game/ 的原脚本放回原位；完成后刷新文件树
    LaunchedEffect(project.path) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val rootDir = java.io.File(project.path)
                com.renpy.mobile.core.visual.VisualStorage.migrateLegacyStorage(rootDir)
                com.renpy.mobile.core.visual.VisualStorage.recoverMovedScripts(rootDir)
            }
        }
        // 必须在磁盘迁移/回迁完成后刷新，否则文件树缓存旧路径会导致点击 ENOENT
        treeVersion++
        val staleMarker = "/visual_editor/imported_backup/game/"
        for (i in tabs.indices) {
            val p = tabs[i].path
            val k = p.indexOf(staleMarker)
            if (k >= 0) {
                val restored = java.io.File(project.path, "game/" + p.substring(k + staleMarker.length))
                if (restored.isFile) tabs[i] = tabs[i].copy(path = restored.absolutePath, fileName = restored.name)
            }
        }
    }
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
        val text = decoded.text
        val totalLines = text.count { it == '\n' } + 1
        if (totalLines > EDITOR_CHUNK_LINES) {
            val (head, tail) = splitHeadLines(text, EDITOR_CHUNK_LINES)
            CodeTab(
                node.name, head, node.path, kind = kind,
                totalLines = totalLines, loadedLines = EDITOR_CHUNK_LINES, baseHash = hash,
                pendingTail = tail,
            ) to decoded.sourceEncoding
        } else {
            CodeTab(
                node.name, text, node.path, kind = kind,
                totalLines = -1, loadedLines = -1, baseHash = hash,
            ) to decoded.sourceEncoding
        }
    }

    /** 懒加载：只把内存中未加载尾部的下一屏行块拼进编辑区，不重读磁盘、不打乱光标。 */
    fun loadMore(tab: CodeTab) {
        val i = tabs.indexOfFirst { it.path == tab.path }
        if (i < 0) return
        val cur = tabs[i]
        if (!cur.hasMoreLines || cur.pendingTail.isEmpty()) return
        val (nextPart, restTail) = splitHeadLines(cur.pendingTail, EDITOR_CHUNK_LINES)
        val merged = cur.content + nextPart
        val newLoaded = if (restTail.isEmpty()) cur.totalLines else (cur.loadedLines + nextPart.count { it == '\n' }).coerceAtMost(cur.totalLines)
        tabs[i] = cur.copy(content = merged, pendingTail = restTail, loadedLines = newLoaded)
    }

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
            fileStore.writeUtf8(file, tab.content + tab.pendingTail, expectedHash = if (force) null else tab.baseHash)
        }
        // 以下回写 Compose 状态与日志在主线程执行
        return when (val w = outcome) {
            is WriteOutcome.Written -> {
                        treeVersion++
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

    // 退出项目：内容本来就会自动保存，直接后台落盘退出，不再弹「没有实质差别」的确认框；
    // 仅在编译进行中或保存失败需要用户决策时才弹兜底框。
    BackHandler(enabled = true) {
        if (exitSaving) return@BackHandler
        if (compiling || tabs.any { it.dirty && it.path.isBlank() }) {
            showExitDialog = true
        } else {
            exitSaving = true
            saveAll { ok ->
                exitSaving = false
                if (ok) onBack() else if (conflictTab == null) showExitDialog = true
            }
        }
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
                    val previewSvc = RenPyKernel.services.require(KernelEngineServices.Preview)
                    val r = previewSvc.launch(projectPath = project.path, debugEnabled = true)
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

    // 侧边面板：顶部内容随底部导航切换（文件树 / AI 助手），底部为 M3 NavigationBar。
    // 两个页面同属「项目工作台」上下文，是同级视图，符合 M3 对 NavigationBar 的定位。
    val treeContent: @Composable () -> Unit = {
        // 应用启用了 edge-to-edge，内容会绘制到状态栏下面；侧栏必须自己避开状态栏，
        // 否则顶部标题（含 AI 助手标题栏）会和状态栏时间/电量重叠。
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            // 文件树 / AI 助手切换：两个 pane 常驻组合，仅用 alpha + 位移动画切换显隐。
            // 关键：绝不能用 Crossfade/Events 销毁重建 AiAssistantPanel——那会让它所有
            // remember 状态丢失，每次切换都重新从磁盘加载历史 + 重新解析上千个 Markdown span，
            // 这正是「反复切 AI 助手卡顿」的根因。常驻后切换零重建、零重解析。
            // 面板切换进度：用的是 effects spring（damping 1.0，平滑无回弹），
            // 依据 m3-expressive 技能 motion.md——面板/导航切换属功能性动效，
            // 不应像 hero 交互那样 overshoot 分散注意力。
            val aiProgress by animateFloatAsState(
                targetValue = if (sidePane == 1) 1f else 0f,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "aiPaneProgress",
            )
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // ── 文件树 pane（progress=0 可见）──
                // 不可见时整体移出屏幕（offset），彻底退出命中测试。既保留组合状态
                // （切回不重建、LazyColumn 不重测量），又不会拦截/穿透可见 pane 的点击。
                Column(modifier = Modifier.fillMaxSize()
                    .zIndex(if (sidePane == 0) 1f else 0f)
                    .graphicsLayer {
                        alpha = 1f - aiProgress
                        translationX = -aiProgress * offscreenPx
                    }) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 2.dp,
                        tonalElevation = 0.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(8.dp).clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = t("项目文件"),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { treeVersion++ }, modifier = Modifier.size(30.dp)) {
                                Icon(
                                    Icons.Filled.Refresh, contentDescription = t("刷新文件树"),
                                    modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        EnterBox(modifier = Modifier.fillMaxSize()) {
                        ProjectTree(
                            project = project,
                            nodes = tree,
                            selectedPath = currentTab?.path ?: "",
                            onFileClick = { openFile(it) },
                            onTreeChanged = { treeVersion++ },
                        )
                        }
                    }
                }
                // ── AI 助手 pane（progress=1 可见）——常驻，状态不丢失 ──
                Box(modifier = Modifier.fillMaxSize()
                    .zIndex(if (sidePane == 1) 1f else 0f)
                    .graphicsLayer {
                        alpha = aiProgress
                        translationX = (1f - aiProgress) * offscreenPx
                    }) {
                    AiAssistantPanel(
                        project = project,
                        modifier = Modifier.fillMaxSize(),
                        onOpenSettings = onOpenAiProviders,
                        onOpenPreferences = onOpenAiPreferences,
                    )
                }
            }

            // 底部导航：构建条同款悬浮胶囊分段切换器
            Surface(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SidebarCapsuleTab(
                        label = t("文件树"), icon = Icons.Filled.Folder, selected = sidePane == 0,
                        onClick = { onSidePaneChange(0) }, modifier = Modifier.weight(1f),
                    )
                    SidebarCapsuleTab(
                        label = t("AI 助手"), icon = Icons.Filled.AutoAwesome, selected = sidePane == 1,
                        onClick = { onSidePaneChange(1) }, modifier = Modifier.weight(1f),
                    )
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
                    onToggleDrawer = if (useDualPane) { {} } else toggleDrawer,
                    quickToolsOpen = showQuickTools,
                    onToggleQuickTools = { showQuickTools = !showQuickTools },
                    onOpenVisualEditor = {
                        // 打开可视化编辑器前先保存，确保导入读到最新脚本
                        saveAll { ok ->
                            if (ok) showVisualEditor = true
                            else messenger.show(t("有文件尚未保存成功，请先处理保存冲突"), MessageTone.WARNING)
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
                        val cs = RenPyKernel.services.find(KernelEngineServices.Compile)
                        if (cs != null) cs.cancelActive() else com.renpy.mobile.engine.CompileService.cancel(context)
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
                                    // 统一走微内核 CompileEngineService（互斥域 engine.compile 防并发编译互杀子进程）
                                    val compileSvc = RenPyKernel.services.require(KernelEngineServices.Compile)
                                    try {
                                        val result = compileSvc.compile(
                                            project = project,
                                            onLog = { level, msg -> addLog(level, msg) },
                                            onProgress = { done, total, file, phase ->
                                                compileDone = done
                                                compileTotal = total
                                                compileFile = file
                                                compilePhase = phase
                                            },
                                        )
                                        messenger.show(
                                            result.message,
                                            if (result.success) MessageTone.SUCCESS else MessageTone.ERROR,
                                        )
                                        if (result.success) showCompileActions = true
                                    } finally {
                                        compiling = false
                                    }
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

                    // 日志面板只在代码类文件显示，媒体查看器不叠加（真悬浮叠加在代码区底部，不占布局高度）
                    if (currentTab == null || currentTab.kind == FileKind.TEXT || currentTab.kind == FileKind.UNKNOWN) {
                        LogPanel(
                            modifier = Modifier.align(Alignment.BottomCenter).zIndex(6f),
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
            }

            // 可视化编辑器：带打开/退出过渡动画的全屏覆盖层（Surface 保证不透明背景，退出动画期间内容保持组合）
            AnimatedVisibility(
                visible = showVisualEditor,
                modifier = Modifier.zIndex(10f),
                enter = fadeIn(animationSpec = tween(260)) +
                    slideInVertically(animationSpec = spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMediumLow)) { it / 7 } +
                    scaleIn(initialScale = 0.965f, animationSpec = tween(260)),
                exit = fadeOut(animationSpec = tween(180)) +
                    slideOutVertically(animationSpec = tween(200)) { it / 10 } +
                    scaleOut(targetScale = 0.975f, animationSpec = tween(180)),
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    com.renpy.mobile.ui.visual.VisualEditorScreen(
                        project = project,
                        onClose = {
                            showVisualEditor = false
                            treeVersion++
                        },
                        onToast = { msg ->
                            addLog(LogLevel.INFO, msg)
                            messenger.show(msg, MessageTone.INFO)
                        },
                    )
                }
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

    if (useDualPane) {
        Row(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.width(dualPaneWidth).fillMaxSize(),
                shape = RoundedCornerShape(22.dp),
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
                    shape = RoundedCornerShape(22.dp),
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
                // 半透明压暗层：让代码区退到后景，抽屉更有"浮起"感。alpha 与模糊同步。
                if (drawerFocus > 0.001f) {
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f * drawerFocus)),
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

/** 按行边界切出前 maxLines 行，保证 head + tail 与原字符串逐字节相等。 */
internal fun splitHeadLines(text: String, maxLines: Int): Pair<String, String> {
    require(maxLines > 0)
    var from = 0
    repeat(maxLines) {
        val idx = text.indexOf('\n', from)
        if (idx < 0) return text to ""
        from = idx + 1
    }
    return text.substring(0, from) to text.substring(from)
}


@Composable
private fun SidebarCapsuleTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
        animationSpec = tween(220), label = "sidePillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(220), label = "sidePillFg",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}
