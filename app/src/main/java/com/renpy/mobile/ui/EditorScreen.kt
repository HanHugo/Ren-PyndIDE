package com.renpy.mobile.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.renpy.mobile.core.project.FileSyncPolicy
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import com.renpy.mobile.i18n.t
import com.renpy.mobile.kernel.KernelEngineServices
import com.renpy.mobile.kernel.RenPyKernel
import com.renpy.mobile.model.CodeTab
import com.renpy.mobile.model.FileKind
import com.renpy.mobile.model.FileNode
import com.renpy.mobile.model.LogEntry
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.model.kindOf
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 编辑器 v2（完全重做界面与交互骨架）：
 * - 顶舱：圆角驾驶舱 + 全部文字标签动作；AI 为独立整页界面（覆盖层保留底层编辑器光标/撤销/滚动现场），不再与文件树挤一起。
 * - 文件树：专注文件，含「文件 / 当前大纲」切换、默认隐藏 `.rpyc`/saves/cache（可开关显示）、绝不放 AI 入口；宽屏左栏、窄屏抽屉。
 * - 代码区：圆角代码画布 + 胶囊标签流 + 底部真实代码片段码头 + 真实构建状态 LogPanel（未编译不再亮绿）。
 * - 运行：一键 保存 → 编译 → 直接启动预览，不再弹「预览/打包二选一」对话框。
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
    sidePane: Int = 0,
    onSidePaneChange: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = remember { mutableStateListOf<CodeTab>() }
    val logs = remember { mutableStateListOf<LogEntry>() }
    var editorExternalCommand by remember { mutableStateOf<EditorExternalCommand?>(null) }
    var pendingInsert by remember { mutableStateOf<String?>(null) }
    var pendingErrorJump by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var editorFontSize by remember(defaultFontSizeSp) { mutableFloatStateOf(defaultFontSizeSp) }

    var compiling by remember { mutableStateOf(false) }
    var hasCompiled by remember(project.path) { mutableStateOf(false) }
    var compileDone by remember { mutableIntStateOf(0) }
    var compileTotal by remember { mutableIntStateOf(0) }
    var compileFile by remember { mutableStateOf("") }
    var compilePhase by remember { mutableStateOf("") }

    var showLayoutAssistant by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    var exitSaving by remember { mutableStateOf(false) }
    var closeConfirmTab by remember { mutableStateOf<CodeTab?>(null) }
    var conflictTab by remember { mutableStateOf<CodeTab?>(null) }

    var aiPageOpen by remember(project.path) { mutableStateOf(sidePane == 1) }
    LaunchedEffect(sidePane) { if (sidePane == 1) aiPageOpen = true }
    var treeVersion by remember { mutableIntStateOf(0) }
    var rawTree by remember(project.path) { mutableStateOf<List<FileNode>>(emptyList()) }
    var treeLoaded by remember(project.path) { mutableStateOf(false) }
    var showArtifacts by remember { mutableStateOf(false) }
    var treeTab by remember { mutableStateOf(0) } // 0=文件 1=当前大纲
    val tree = remember(rawTree, showArtifacts) { EditorTreePolicy.filterTree(rawTree, showArtifacts) }

    fun nowTime() = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
    fun addLog(level: LogLevel, msg: String) {
        logs.add(LogEntry(level, nowTime(), msg))
    }

    // 文件树后台 IO 加载：不在主线程组合期同步递归扫盘
    LaunchedEffect(project.path, treeVersion) {
        rawTree = withContext(Dispatchers.IO) { runCatching { ProjectManager.projectTree(project) }.getOrDefault(emptyList()) }
        treeLoaded = true
    }

    // 订阅微内核扩展生命周期：安装/启停扩展后自动刷新文件树
    DisposableEffect(project.path) {
        val sub = RenPyKernel.get().events.subscribe(com.renpy.mobile.core.kernel.ExtensionLifecycleEvent::class.java) { ev ->
            val e = ev as com.renpy.mobile.core.kernel.ExtensionLifecycleEvent
            val same = runCatching { File(e.projectPath).canonicalPath == File(project.path).canonicalPath }.getOrDefault(false)
            if (same) scope.launch(Dispatchers.Main) { treeVersion++ }
        }
        onDispose { sub.cancel() }
    }

    val fileStore = remember(project.path) { ProjectFileStore(File(project.path)) }
    val snapshots = remember(project.path) { LocalFileSnapshotter(File(project.path, ".renpyndide/snapshots")) }
    val openingPaths = remember { mutableStateListOf<String>() }
    val MAX_EDITABLE_TEXT_BYTES = 16L * 1024 * 1024

    suspend fun loadTabFromDisk(node: FileNode): Pair<CodeTab, String> = withContext(Dispatchers.IO) {
        val kind = kindOf(node.name)
        if (kind != FileKind.TEXT && kind != FileKind.UNKNOWN) {
            return@withContext CodeTab(node.name, "", node.path, kind = kind) to "binary"
        }
        val f = File(node.path)
        if (f.length() > MAX_EDITABLE_TEXT_BYTES) {
            throw IllegalStateException("文件 ${f.length() / 1024 / 1024}MB 超过 16MB 安全编辑上限")
        }
        val bytes = f.readBytes()
        val decoded = ProjectFileStore.decode(bytes)
        val hash = ProjectFileStore.sha256Hex(bytes)
        CodeTab(node.name, decoded.text, node.path, kind = kind, baseHash = hash) to decoded.sourceEncoding
    }

    fun openFile(node: FileNode, onOpened: (() -> Unit)? = null) {
        if (node.path.isEmpty()) return
        val idx = tabs.indexOfFirst { it.path == node.path }
        if (idx >= 0) {
            selectedTab = idx
            onOpened?.invoke()
            return
        }
        if (node.path in openingPaths) return
        openingPaths.add(node.path)
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { loadTabFromDisk(node) } }
            openingPaths.remove(node.path)
            val pair = result.getOrNull()
            if (pair != null) {
                val exist = tabs.indexOfFirst { it.path == pair.first.path }
                if (exist >= 0) selectedTab = exist
                else {
                    tabs.add(pair.first)
                    selectedTab = tabs.lastIndex
                }
                if (pair.second != "binary" && pair.second != "utf-8") {
                    addLog(LogLevel.INFO, t("已打开 {0}（原编码 {1}，保存后转为 UTF-8）", node.name, pair.second))
                }
                onOpened?.invoke()
            } else {
                val msg = t("无法打开 {0}：{1}", node.name, result.exceptionOrNull()?.message ?: "")
                addLog(LogLevel.ERROR, msg)
                messenger.show(msg, MessageTone.ERROR)
            }
        }
    }

    // 默认自动打开 game/script.rpy
    var autoOpened by remember(project.path) { mutableStateOf(false) }
    LaunchedEffect(treeLoaded, tree) {
        if (treeLoaded && !autoOpened) {
            autoOpened = true
            val first = findFile(tree, "script.rpy") ?: flattenFiles(tree).firstOrNull { kindOf(it.name) == FileKind.TEXT }
            if (first != null) openFile(first)
        }
    }

    // 磁盘 SHA-256 外部改动自动同步（AI 改盘后干净标签自动刷新）
    suspend fun reloadCleanTabs(forceAll: Boolean = false) {
        val openTextTabs = tabs.toList().filter { it.path.isNotEmpty() && (it.kind == FileKind.TEXT || it.kind == FileKind.UNKNOWN) }
        for (openTab in openTextTabs) {
            val f = File(openTab.path)
            val diskHash = withContext(Dispatchers.IO) {
                if (!f.isFile || f.length() > MAX_EDITABLE_TEXT_BYTES) null
                else runCatching { ProjectFileStore.sha256Hex(f.readBytes()) }.getOrNull()
            }
            if (diskHash == null) continue
            if (forceAll) {
                if (!openTab.dirty) {
                    val fresh = withContext(Dispatchers.IO) {
                        runCatching { loadTabFromDisk(FileNode(openTab.fileName, false, emptyList(), openTab.path)) }.getOrNull()?.first
                    }
                    val idx = tabs.indexOfFirst { it.path == openTab.path }
                    if (fresh != null && idx >= 0 && !tabs[idx].dirty) tabs[idx] = fresh
                }
            } else {
                when (FileSyncPolicy.decide(diskHash, openTab.baseHash, openTab.dirty)) {
                    FileSyncPolicy.Action.RELOAD_CLEAN -> {
                        val fresh = withContext(Dispatchers.IO) {
                            runCatching { loadTabFromDisk(FileNode(openTab.fileName, false, emptyList(), openTab.path)) }.getOrNull()?.first
                        }
                        val idx = tabs.indexOfFirst { it.path == openTab.path }
                        if (fresh != null && idx >= 0 && !tabs[idx].dirty && tabs[idx].baseHash == openTab.baseHash) tabs[idx] = fresh
                    }
                    FileSyncPolicy.Action.NOTIFY_DIRTY_CONFLICT -> {
                        addLog(LogLevel.WARNING, t("检测到外部修改：{0}（保存时可选择备份覆盖或保留磁盘版）", openTab.fileName))
                    }
                    else -> Unit
                }
            }
        }
    }
    val notifiedExternalHash = remember { mutableMapOf<String, String>() }
    LaunchedEffect(project.path) {
        while (true) {
            delay(3500)
            val openTextTabs = tabs.toList().filter { it.path.isNotEmpty() && (it.kind == FileKind.TEXT || it.kind == FileKind.UNKNOWN) }
            for (openTab in openTextTabs) {
                val f = File(openTab.path)
                val diskHash = withContext(Dispatchers.IO) {
                    if (!f.isFile || f.length() > MAX_EDITABLE_TEXT_BYTES) null
                    else runCatching { ProjectFileStore.sha256Hex(f.readBytes()) }.getOrNull()
                }
                when (FileSyncPolicy.decide(diskHash, openTab.baseHash, openTab.dirty)) {
                    FileSyncPolicy.Action.NOTIFY_DIRTY_CONFLICT -> {
                        val key = diskHash ?: ""
                        if (notifiedExternalHash[openTab.path] != key) {
                            notifiedExternalHash[openTab.path] = key
                            addLog(LogLevel.WARNING, t("检测到外部修改：{0}（你有未保存修改，保存时可选择保留磁盘版或备份后覆盖）", openTab.fileName))
                        }
                    }
                    FileSyncPolicy.Action.RELOAD_CLEAN -> {
                        val fresh = withContext(Dispatchers.IO) {
                            runCatching { loadTabFromDisk(FileNode(openTab.fileName, false, emptyList(), openTab.path)) }.getOrNull()?.first
                        }
                        val idx = tabs.indexOfFirst { it.path == openTab.path }
                        if (fresh != null && idx >= 0 && !tabs[idx].dirty && tabs[idx].baseHash == openTab.baseHash) {
                            tabs[idx] = fresh
                            notifiedExternalHash.remove(openTab.path)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    suspend fun doSaveNow(tab: CodeTab, force: Boolean): String {
        val file = File(tab.path)
        val outcome = withContext(Dispatchers.IO) {
            if (force) snapshots.snapshot(listOf(file))
            fileStore.writeUtf8(file, tab.content, expectedHash = if (force) null else tab.baseHash)
        }
        return when (val w = outcome) {
            is WriteOutcome.Written -> {
                val i = tabs.indexOfFirst { it.path == tab.path }
                if (i >= 0) {
                    val cur = tabs[i]
                    tabs[i] = cur.copy(baseHash = w.newHash, dirty = cur.content != tab.content)
                }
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
        if (tab.path.isEmpty() || !tab.dirty) { onDone(true); return }
        scope.launch {
            val r = runCatching { doSaveNow(tab, force = false) }.getOrDefault("REJECTED:exception")
            when (r) {
                "OK" -> onDone(true)
                "CONFLICT" -> { conflictTab = tab; onDone(false) }
                else -> { messenger.show(t("保存 {0} 失败", tab.fileName), MessageTone.ERROR); onDone(false) }
            }
        }
    }

    fun saveAll(onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            var allOk = true
            for (tab in tabs.filter { it.dirty && it.path.isNotEmpty() }) {
                val latest = tabs.firstOrNull { it.path == tab.path } ?: continue
                if (!latest.dirty) continue
                val r = runCatching { doSaveNow(latest, force = false) }.getOrDefault("REJECTED:exception")
                if (r == "CONFLICT") { allOk = false; conflictTab = latest; break }
                else if (r != "OK") allOk = false
            }
            onDone(allOk)
        }
    }

    fun closeTabAt(idx: Int) {
        if (idx !in tabs.indices) return
        tabs.removeAt(idx)
        selectedTab = selectedTab.coerceIn(0, (tabs.lastIndex).coerceAtLeast(0))
    }

    /** 运行：保存 → 编译 → 直接预览（不弹二选一）。 */
    fun runPreviewFlow() {
        if (compiling) return
        saveAll { savedOk ->
            if (!savedOk) {
                messenger.show(t("有文件尚未保存成功，请先处理保存冲突"), MessageTone.WARNING)
            } else {
                compiling = true
                compileDone = 0
                compileTotal = 0
                compileFile = ""
                compilePhase = t("准备编译环境")
                logs.clear()
                scope.launch {
                    val compileSvc = RenPyKernel.services.require(KernelEngineServices.Compile)
                    try {
                        val result = compileSvc.compile(
                            project = project,
                            onLog = { level, msg -> addLog(level, msg) },
                            onProgress = { done, total, file, phase ->
                                compileDone = done; compileTotal = total; compileFile = file; compilePhase = phase
                            },
                        )
                        hasCompiled = true
                        messenger.show(result.message, if (result.success) MessageTone.SUCCESS else MessageTone.ERROR)
                        if (result.success) {
                            addLog(LogLevel.SUCCESS, t("编译通过，正在启动游戏预览…"))
                            val previewSvc = RenPyKernel.services.require(KernelEngineServices.Preview)
                            val r = previewSvc.launch(projectPath = project.path, debugEnabled = true)
                            withContext(Dispatchers.Main) {
                                messenger.show(r.message, if (r.ok) MessageTone.SUCCESS else MessageTone.ERROR)
                                if (r.detail.isNotBlank()) addLog(LogLevel.INFO, r.detail)
                            }
                        }
                    } catch (t: Throwable) {
                        hasCompiled = true
                        addLog(LogLevel.ERROR, t("编译异常：{0}", t.message ?: ""))
                    } finally {
                        compiling = false
                    }
                }
            }
        }
    }

    /** AI 代码插回当前编辑器光标：切回编辑器页并插入，光标移到插入内容末尾。 */
    fun insertCodeFromAi(code: String) {
        val textToInsert = if (code.endsWith("\n")) code else code + "\n"
        aiPageOpen = false
        onSidePaneChange(0)
        val cur = tabs.getOrNull(selectedTab)
        if (cur != null && (cur.kind == FileKind.TEXT || cur.kind == FileKind.UNKNOWN)) {
            pendingInsert = textToInsert
            messenger.show(t("已插入到 {0} 光标处", cur.fileName), MessageTone.SUCCESS)
        } else {
            // 当前未开文本标签（或在看图片）：打开第一个 .rpy 后插入
            val target = flattenFiles(tree).firstOrNull { it.name == "script.rpy" }
                ?: flattenFiles(tree).firstOrNull { kindOf(it.name) == FileKind.TEXT }
            if (target != null) {
                openFile(target) { pendingInsert = textToInsert }
            } else {
                pendingInsert = null
                messenger.show(t("项目里还没有 .rpy 文件，请先在文件树新建脚本"), MessageTone.WARNING)
            }
        }
    }

    val activity = LocalContext.current as Activity
    val windowSize = calculateWindowSizeClass(activity)
    val useDualPane = editorLayout == EditorLayout.AUTO && windowSize.widthSizeClass != WindowWidthSizeClass.Compact
    val currentTab = tabs.getOrNull(selectedTab)
    val dirtyCount = tabs.count { it.dirty }
    val isTextTab = currentTab == null || currentTab.kind == FileKind.TEXT || currentTab.kind == FileKind.UNKNOWN

    LaunchedEffect(pendingErrorJump, currentTab?.path) {
        val pj = pendingErrorJump
        if (pj != null && currentTab?.path == pj.first) {
            pendingErrorJump = null
            editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.JUMP_TO_LINE, pj.second)
        }
    }

    BackHandler(enabled = aiPageOpen) {
        aiPageOpen = false
        onSidePaneChange(0)
    }
    BackHandler(enabled = !aiPageOpen) {
        when {
            !useDualPane && drawerState.isOpen -> scope.launch { drawerState.close() }
            dirtyCount > 0 -> showExitDialog = true
            else -> onBack()
        }
    }

    // ── 弹窗：退出 / 外部冲突 / 脏标签关闭确认 ──
    if (showExitDialog) {
        ExitProjectDialog(
            onDismiss = { if (!exitSaving) showExitDialog = false },
            onSaveExit = {
                exitSaving = true
                saveAll { ok ->
                    exitSaving = false
                    if (ok) { showExitDialog = false; onBack() }
                    else messenger.show(t("存在未保存成功的文件，请处理后再退出"), MessageTone.WARNING)
                }
            },
            onDiscardExit = { showExitDialog = false; onBack() },
            projectName = project.name,
            dirtyCount = dirtyCount,
            saving = exitSaving,
        )
    }

    closeConfirmTab?.let { target ->
        AlertDialog(
            onDismissRequest = { closeConfirmTab = null },
            title = { Text(t("关闭「{0}」？", target.fileName)) },
            text = { Text(t("这个文件有尚未保存的更改。")) },
            confirmButton = {
                TextButton(onClick = {
                    val tRef = target
                    closeConfirmTab = null
                    saveTabAsync(tRef) { ok -> if (ok) { val i = tabs.indexOfFirst { it.path == tRef.path }; if (i >= 0) closeTabAt(i) } }
                }) { Text(t("保存并关闭")) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        val p = target.path
                        closeConfirmTab = null
                        val i = tabs.indexOfFirst { it.path == p }
                        if (i >= 0) closeTabAt(i)
                    }) { Text(t("不保存"), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { closeConfirmTab = null }) { Text(t("取消")) }
                }
            },
        )
    }

    conflictTab?.let { currentConflict ->
        AlertDialog(
            onDismissRequest = { conflictTab = null },
            title = { Text(t("文件已被外部修改")) },
            text = { Text(t("「{0}」在你编辑期间被 AI 或终端改过。直接保存会覆盖那些改动。", currentConflict.fileName)) },
            confirmButton = {
                TextButton(onClick = {
                    conflictTab = null
                    scope.launch {
                        val r = runCatching { doSaveNow(currentConflict, force = true) }.getOrDefault("REJECTED")
                        if (r == "OK") messenger.show(t("已备份原盘版本并保存"), MessageTone.SUCCESS)
                        else messenger.show(t("覆盖保存失败"), MessageTone.ERROR)
                    }
                }) { Text(t("备份后覆盖")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    conflictTab = null
                    scope.launch {
                        val fresh = withContext(Dispatchers.IO) {
                            runCatching { loadTabFromDisk(FileNode(currentConflict.fileName, false, emptyList(), currentConflict.path)) }.getOrNull()?.first
                        }
                        val idx = tabs.indexOfFirst { it.path == currentConflict.path }
                        if (fresh != null && idx >= 0) tabs[idx] = fresh
                    }
                }) { Text(t("保留磁盘版")) }
            },
        )
    }

    // ── 文件树面板（专注文件 + 当前大纲，绝不含 AI 入口）──
    val treePaneContent: @Composable (Boolean) -> Unit = { inModalDrawer ->
        Column(modifier = Modifier.fillMaxSize().then(if (inModalDrawer) Modifier.statusBarsPadding() else Modifier)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t("项目文件"), style = MaterialTheme.typography.titleMediumEmphasized,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { showArtifacts = !showArtifacts }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.FilterList,
                        contentDescription = t(if (showArtifacts) "隐藏 .rpyc 编译产物" else "显示 .rpyc 编译产物"),
                        tint = if (showArtifacts) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (inModalDrawer) {
                    IconButton(onClick = { scope.launch { drawerState.close() } }, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.Close, t("收起文件树"))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(selected = treeTab == 0, onClick = { treeTab = 0 },
                    label = { Text(t("文件")) }, modifier = Modifier.weight(1f))
                FilterChip(selected = treeTab == 1, onClick = { treeTab = 1 },
                    label = { Text(t("当前大纲")) }, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (treeTab == 0) {
                    ProjectTree(
                        project = project,
                        nodes = tree,
                        selectedPath = currentTab?.path ?: "",
                        onFileClick = { node ->
                            openFile(node)
                            if (inModalDrawer) scope.launch { drawerState.close() }
                        },
                        onTreeChanged = { treeVersion++ },
                    )
                } else {
                    val outline = remember(currentTab?.content, treeTab) {
                        currentTab?.takeIf { it.kind == FileKind.TEXT || it.kind == FileKind.UNKNOWN }
                            ?.let { EditorTreePolicy.outline(it.content) } ?: emptyList()
                    }
                    if (outline.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(t("当前文件暂无 label / screen / menu 大纲"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)) {
                            items(outline, key = { "${it.kind}_${it.line}_${it.name}" }) { item ->
                                Surface(
                                    onClick = {
                                        editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.JUMP_TO_LINE, item.line)
                                        if (inModalDrawer) scope.launch { drawerState.close() }
                                    },
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                            Text(item.kind, style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(item.name, style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Text("L${item.line}", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val toggleDrawer: () -> Unit = { scope.launch { if (drawerState.isOpen) drawerState.close() else drawerState.open() } }

    // ── 编辑器主骨架（AI 独立整页覆盖在下层，销毁与否不影响编辑器现场）──
    Box(modifier = Modifier.fillMaxSize()) {
        if (useDualPane) {
            Row(modifier = Modifier.fillMaxSize()) {
                Surface(
                    modifier = Modifier.width(288.dp).fillMaxHeight(),
                    shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 1.dp,
                ) { treePaneContent(false) }
                EditorMainColumn(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    project = project,
                    currentTab = currentTab,
                    selectedTab = selectedTab,
                    tabs = tabs,
                    dirtyCount = dirtyCount,
                    compiling = compiling,
                    hasCompiled = hasCompiled,
                    logs = logs,
                    darkTheme = darkTheme,
                    editorFontSize = editorFontSize,
                    editorExternalCommand = editorExternalCommand,
                    pendingInsert = pendingInsert,
                    showDrawerButton = false,
                    drawerOpen = false,
                    compileDone = compileDone,
                    compileTotal = compileTotal,
                    compileFile = compileFile,
                    compilePhase = compilePhase,
                    onSelectTab = { selectedTab = it },
                    onCloseTab = { idx ->
                        val target = tabs.getOrNull(idx) ?: return@EditorMainColumn
                        if (target.dirty) closeConfirmTab = target else closeTabAt(idx)
                    },
                    onBack = { if (dirtyCount > 0) showExitDialog = true else onBack() },
                    onToggleDrawer = toggleDrawer,
                    onToggleAi = { aiPageOpen = true; onSidePaneChange(1) },
                    onSaveCurrent = {
                        val tab = currentTab
                        if (tab == null) messenger.show(t("没有打开的文件"), MessageTone.INFO)
                        else saveTabAsync(tab) { ok -> if (ok) messenger.show(t("已保存 {0}", tab.fileName), MessageTone.SUCCESS) }
                    },
                    onRun = { runPreviewFlow() },
                    onCancelCompile = {
                        if (compiling) {
                            val cs = RenPyKernel.services.find(KernelEngineServices.Compile)
                            if (cs != null) cs.cancelActive() else com.renpy.mobile.engine.CompileService.cancel(context)
                            addLog(LogLevel.WARNING, t("正在取消编译…"))
                        }
                    },
                    onFind = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_FIND) },
                    onGoTo = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_GOTO) },
                    onLayoutAssistant = {
                        saveAll { ok ->
                            if (ok) showLayoutAssistant = true
                            else messenger.show(t("请先处理保存冲突"), MessageTone.WARNING)
                        }
                    },
                    onOpenManual = onOpenManual,
                    onOpenExtensions = onOpenExtensions,
                    onBuild = { saveAll { ok -> if (ok) onNavigateToBuild() else messenger.show(t("请先处理保存冲突"), MessageTone.WARNING) } },
                    onCodeChange = { newText ->
                        val idx = selectedTab
                        if (idx in tabs.indices) tabs[idx] = tabs[idx].copy(content = newText, dirty = true)
                    },
                    onFontSizeChange = { editorFontSize = it.coerceIn(EDITOR_MIN_FONT_SP, EDITOR_MAX_FONT_SP) },
                    onExternalCommandConsumed = { editorExternalCommand = null },
                    onInsertConsumed = { pendingInsert = null },
                    onSnippetInsert = { text -> pendingInsert = text },
                    onLocateLog = { entry ->
                        if (entry.file.isNotBlank()) {
                            pendingErrorJump = entry.file to entry.line.coerceAtLeast(1)
                            openFile(FileNode(entry.file.substringAfterLast('/'), false, emptyList(), entry.file))
                        } else messenger.show(t("该日志没有关联源文件位置"), MessageTone.INFO)
                    },
                )
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    Surface(
                        modifier = Modifier.width(320.dp).fillMaxHeight(),
                        shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) { treePaneContent(true) }
                },
            ) {
                EditorMainColumn(
                    modifier = Modifier.fillMaxSize(),
                    project = project,
                    currentTab = currentTab,
                    selectedTab = selectedTab,
                    tabs = tabs,
                    dirtyCount = dirtyCount,
                    compiling = compiling,
                    hasCompiled = hasCompiled,
                    logs = logs,
                    darkTheme = darkTheme,
                    editorFontSize = editorFontSize,
                    editorExternalCommand = editorExternalCommand,
                    pendingInsert = pendingInsert,
                    showDrawerButton = true,
                    drawerOpen = drawerState.isOpen,
                    compileDone = compileDone,
                    compileTotal = compileTotal,
                    compileFile = compileFile,
                    compilePhase = compilePhase,
                    onSelectTab = { selectedTab = it },
                    onCloseTab = { idx ->
                        val target = tabs.getOrNull(idx) ?: return@EditorMainColumn
                        if (target.dirty) closeConfirmTab = target else closeTabAt(idx)
                    },
                    onBack = { if (dirtyCount > 0) showExitDialog = true else onBack() },
                    onToggleDrawer = toggleDrawer,
                    onToggleAi = { aiPageOpen = true; onSidePaneChange(1) },
                    onSaveCurrent = {
                        val tab = currentTab
                        if (tab == null) messenger.show(t("没有打开的文件"), MessageTone.INFO)
                        else saveTabAsync(tab) { ok -> if (ok) messenger.show(t("已保存 {0}", tab.fileName), MessageTone.SUCCESS) }
                    },
                    onRun = { runPreviewFlow() },
                    onCancelCompile = {
                        if (compiling) {
                            val cs = RenPyKernel.services.find(KernelEngineServices.Compile)
                            if (cs != null) cs.cancelActive() else com.renpy.mobile.engine.CompileService.cancel(context)
                            addLog(LogLevel.WARNING, t("正在取消编译…"))
                        }
                    },
                    onFind = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_FIND) },
                    onGoTo = { editorExternalCommand = EditorExternalCommand(System.nanoTime(), EditorExternalCommand.Kind.OPEN_GOTO) },
                    onLayoutAssistant = {
                        saveAll { ok ->
                            if (ok) showLayoutAssistant = true
                            else messenger.show(t("请先处理保存冲突"), MessageTone.WARNING)
                        }
                    },
                    onOpenManual = onOpenManual,
                    onOpenExtensions = onOpenExtensions,
                    onBuild = { saveAll { ok -> if (ok) onNavigateToBuild() else messenger.show(t("请先处理保存冲突"), MessageTone.WARNING) } },
                    onCodeChange = { newText ->
                        val idx = selectedTab
                        if (idx in tabs.indices) tabs[idx] = tabs[idx].copy(content = newText, dirty = true)
                    },
                    onFontSizeChange = { editorFontSize = it.coerceIn(EDITOR_MIN_FONT_SP, EDITOR_MAX_FONT_SP) },
                    onExternalCommandConsumed = { editorExternalCommand = null },
                    onInsertConsumed = { pendingInsert = null },
                    onSnippetInsert = { text -> pendingInsert = text },
                    onLocateLog = { entry ->
                        if (entry.file.isNotBlank()) {
                            pendingErrorJump = entry.file to entry.line.coerceAtLeast(1)
                            openFile(FileNode(entry.file.substringAfterLast('/'), false, emptyList(), entry.file))
                        } else messenger.show(t("该日志没有关联源文件位置"), MessageTone.INFO)
                    },
                )
            }
        }

        // 布局助手：编辑/预览真实解析器回写（与 AI 独立页互斥显示）
        if (showLayoutAssistant && currentTab != null && !aiPageOpen) {
            LayoutAssistantSheet(
                project = project,
                currentFilePath = currentTab.path,
                onDismiss = { showLayoutAssistant = false },
                onApplyCode = { newCode ->
                    val idx = tabs.indexOfFirst { it.path == currentTab.path }
                    if (idx >= 0) tabs[idx] = tabs[idx].copy(content = newCode, dirty = true)
                    scope.launch {
                        val h = withContext(Dispatchers.IO) { runCatching { fileStore.hashOf(File(currentTab.path)) }.getOrNull() }
                        val i2 = tabs.indexOfFirst { it.path == currentTab.path }
                        if (i2 >= 0) tabs[i2] = tabs[i2].copy(baseHash = h)
                    }
                },
                onToast = { msg -> addLog(LogLevel.INFO, msg); messenger.show(msg, MessageTone.INFO) },
            )
        }

        // AI 独立整页界面：盖在编辑器上方（不透明背景），底层 CodeEditor 不被销毁，光标/撤销栈/滚动完整保留
        if (aiPageOpen) {
            Surface(
                modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding().zIndex(20f),
                color = MaterialTheme.colorScheme.background,
            ) {
                AiAssistantPanel(
                    project = project,
                    modifier = Modifier.fillMaxSize(),
                    onOpenSettings = onOpenAiProviders,
                    onOpenPreferences = onOpenAiPreferences,
                    standalone = true,
                    onClose = { aiPageOpen = false; onSidePaneChange(0) },
                    onInsertCode = { code -> insertCodeFromAi(code) },
                    onFilesExternallyChanged = {
                        treeVersion++
                        scope.launch { reloadCleanTabs(forceAll = true) }
                    },
                )
            }
        }
    }
}

@Composable
private fun EditorMainColumn(
    modifier: Modifier,
    project: ProjectInfo,
    currentTab: CodeTab?,
    selectedTab: Int,
    tabs: List<CodeTab>,
    dirtyCount: Int,
    compiling: Boolean,
    hasCompiled: Boolean,
    logs: MutableList<LogEntry>,
    darkTheme: Boolean,
    editorFontSize: Float,
    editorExternalCommand: EditorExternalCommand?,
    pendingInsert: String?,
    showDrawerButton: Boolean,
    drawerOpen: Boolean,
    compileDone: Int,
    compileTotal: Int,
    compileFile: String,
    compilePhase: String,
    onSelectTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    onBack: () -> Unit,
    onToggleDrawer: () -> Unit,
    onToggleAi: () -> Unit,
    onSaveCurrent: () -> Unit,
    onRun: () -> Unit,
    onCancelCompile: () -> Unit,
    onFind: () -> Unit,
    onGoTo: () -> Unit,
    onLayoutAssistant: () -> Unit,
    onOpenManual: () -> Unit,
    onOpenExtensions: () -> Unit,
    onBuild: () -> Unit,
    onCodeChange: (String) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onExternalCommandConsumed: () -> Unit,
    onInsertConsumed: () -> Unit,
    onSnippetInsert: (String) -> Unit,
    onLocateLog: (LogEntry) -> Unit,
) {
    Column(modifier = modifier.statusBarsPadding().imePadding().background(MaterialTheme.colorScheme.background)) {
        AppToolbar(
            projectName = project.name,
            dirtyCount = dirtyCount,
            compiling = compiling,
            showDrawerButton = showDrawerButton,
            onToggleDrawer = onToggleDrawer,
            onBack = onBack,
            onToggleAi = onToggleAi,
            onSave = onSaveCurrent,
            onRun = onRun,
            onCancelCompile = onCancelCompile,
            onFind = onFind,
            onGoTo = onGoTo,
            onLayoutAssistant = onLayoutAssistant,
            onOpenManual = onOpenManual,
            onOpenExtensions = onOpenExtensions,
            onBuild = onBuild,
        )
        TabBar(
            tabs = tabs,
            selectedIndex = selectedTab,
            onSelect = onSelectTab,
            onClose = onCloseTab,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        // 圆角代码画布
        Surface(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (currentTab != null) {
                    when (currentTab.kind) {
                        FileKind.IMAGE -> ImageViewer(path = currentTab.path, fileName = currentTab.fileName, modifier = Modifier.fillMaxSize())
                        FileKind.AUDIO -> AudioViewer(path = currentTab.path, fileName = currentTab.fileName, modifier = Modifier.fillMaxSize())
                        FileKind.KEYSTORE -> KeystoreViewer(path = currentTab.path, fileName = currentTab.fileName, modifier = Modifier.fillMaxSize())
                        else -> CodeEditor(
                            code = currentTab.content,
                            onCodeChange = onCodeChange,
                            darkTheme = darkTheme,
                            fontSizeSp = editorFontSize,
                            onFontSizeChange = onFontSizeChange,
                            modifier = Modifier.fillMaxSize(),
                            filePath = currentTab.path,
                            pendingInsert = pendingInsert,
                            onInsertConsumed = onInsertConsumed,
                            externalCommand = editorExternalCommand,
                            onExternalCommandConsumed = onExternalCommandConsumed,
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.FolderOpen, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(10.dp))
                            Text(t("从项目文件树选择一个 .rpy 脚本开始编辑"),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (showDrawerButton) {
                                Spacer(Modifier.height(12.dp))
                                FilledTonalButton(onClick = onToggleDrawer) { Text(t("打开文件树")) }
                            }
                        }
                    }
                }
            }
        }

        // 代码码头：真实 Ren'Py 片段一键插入光标（媒体文件不显示）
        if (currentTab != null && (currentTab.kind == FileKind.TEXT || currentTab.kind == FileKind.UNKNOWN)) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorTreePolicy.SNIPPETS.forEach { (label, insert) ->
                        Surface(
                            onClick = { onSnippetInsert(insert) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.height(32.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 11.dp)) {
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        // 底部日志状态胶囊（静态高度切换展开列表，遵循 Mali GPU 不加高度动画约束；未编译不亮绿）
        LogPanel(
            logs = logs,
            modifier = Modifier,
            compiling = compiling,
            compileDone = compileDone,
            compileTotal = compileTotal,
            compileFile = compileFile,
            compilePhase = compilePhase,
            onClear = { logs.clear() },
            onLocate = onLocateLog,
            hasCompiled = hasCompiled,
        )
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

private fun flattenFiles(nodes: List<FileNode>): List<FileNode> = buildList {
    nodes.forEach { n ->
        if (!n.isDirectory) add(n)
        else addAll(flattenFiles(n.children))
    }
}
