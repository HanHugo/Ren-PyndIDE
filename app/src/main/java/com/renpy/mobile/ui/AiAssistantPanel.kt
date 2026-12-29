package com.renpy.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.SnackbarDuration
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.ai.AgentLoop
import com.renpy.mobile.ai.ToolRowModel
import com.renpy.mobile.core.kernel.AiPermissionMode
import com.renpy.mobile.core.kernel.ToolGatewayHub
import com.renpy.mobile.ai.AiAttachment
import com.renpy.mobile.ai.ChatAttachment
import com.renpy.mobile.ai.AiConfig
import com.renpy.mobile.ai.AiPrefs
import com.renpy.mobile.ai.ChatHistory
import com.renpy.mobile.ai.LlmClient
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.ui.theme.reduceMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.widget.Toast
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 侧边栏底部的 AI 助手面板（MD3 Expressive）。
 *
 * 功能：多会话历史 / 搜索 / 引用 / 单条删除(确认) / 文字选择复制 /
 * Markdown 渲染(字号档位+可点击链接) / 思考过程 / 流式输出 / ask_user 提问。
 * 遵循 material-design-3-ui skill：语义色角色、motionScheme、触摸目标≥44dp。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiAssistantPanel(
    project: ProjectInfo,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    onOpenPreferences: () -> Unit = {},
    /** true = 作为独立整页 AI 界面使用（配合 onClose 返回编辑器，不再与文件树挤在同一侧栏）。 */
    standalone: Boolean = false,
    onClose: (() -> Unit)? = null,
    /** AI 代码块一键插入编辑器光标处（回调后由外层跳回编辑器并定位选中新插入代码）。 */
    onInsertCode: ((String) -> Unit)? = null,
    /** AI 批量回滚/文件外部改动后通知编辑器立即重读磁盘与刷新文件树。 */
    onFilesExternallyChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val clipboard = LocalClipboardManager.current

    var configured by remember { mutableStateOf(AiConfig.isConfigured(context)) }
    var working by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var pendingQuestion by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var customAnswer by remember { mutableStateOf("") }
    var pendingAnswer by remember { mutableStateOf<kotlinx.coroutines.CompletableDeferred<String>?>(null) }
    var agentRef by remember { mutableStateOf<AgentLoop?>(null) }
    var currentTurn by remember { mutableStateOf(-1) }
    val messages = remember { mutableStateListOf<ChatMessage>() }

    // ── 全权项目管理：权限胶囊、运行中排队队列、本轮改动一键回滚 ──
    var permissionMode by remember { mutableStateOf(AiPrefs.getPermissionMode(context)) }
    var showPermissionSheet by remember { mutableStateOf(false) }
    val queuedInputs = remember { mutableStateListOf<QueuedInput>() }
    var turnStartMs by remember { mutableStateOf(0L) }
    var lastTurnUndoWindow by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var undoConfirmWindow by remember { mutableStateOf<Pair<Long, Int>?>(null) }

    // ── 会话历史 ──
    val sessions = remember { mutableStateListOf<ChatHistory.Session>().apply { addAll(ChatHistory.load(context)) } }
    var activeSessionId by remember { mutableStateOf(ChatHistory.getActiveId(context)) }
    var showHistory by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ChatHistory.Session?>(null) }
    var renameText by remember { mutableStateOf("") }
    var sessionDeleteTarget by remember { mutableStateOf<ChatHistory.Session?>(null) }

    // ── 搜索 / 引用 / 字号 / 删除确认 / 链接 ──
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingQuote by remember { mutableStateOf<String?>(null) }
    // 字号 / 思考透明度为全局偏好，统一从 AiPrefs 读取；返回面板时重新读取以反映偏好页改动。
    var fontSizeScale by remember { mutableStateOf(AiPrefs.getFontScale(context)) }
    var thinkCardAlpha by remember { mutableStateOf(AiPrefs.getThinkAlpha(context)) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var clearAllConfirm by remember { mutableStateOf(false) }
    var linkTarget by remember { mutableStateOf<String?>(null) }

    // ── 多模态附件（图片/音频/文件）──
    val pendingAttachments = remember { mutableStateListOf<AiAttachment>() }
    var showAttachMenu by remember { mutableStateOf(false) }
    // 点击已发送附件后弹出的全屏预览目标（图片显示原图 / 音频播放）。
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    // 表格全屏查看：headers + rows；下载：导出内容 + 建议文件名
    var fullscreenTable by remember { mutableStateOf<Pair<List<String>, List<List<String>>>?>(null) }
    var tableDownload by remember { mutableStateOf<Pair<String, String>?>(null) } // content to fileName
    // 长文本全文查看：title + 完整正文（AI/用户消息截断后点「全文」打开）
    var fullscreenText by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 应用内浏览器：AI 通过 ide_webview 打开，用户也可从工具栏按钮自己打开
    var webViewTarget by remember { mutableStateOf<String?>(null) }
    val saveTableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/*")
    ) { uri ->
        if (uri != null) {
            tableDownload?.let { (content, _) ->
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                    Toast.makeText(context, t("表格已保存"), Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(context, t("保存失败：{0}", it.message ?: ""), Toast.LENGTH_SHORT).show() }
            }
        }
        tableDownload = null
    }

    fun addPickedUri(uri: android.net.Uri) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AiAttachment.fromUri(context, uri) }
            }
            result.onSuccess { pendingAttachments.add(it) }
                .onFailure { e ->
                    Toast.makeText(context, e.message ?: t("无法读取该文件"), Toast.LENGTH_SHORT).show()
                }
        }
    }

    // 系统选择器：图片 / 音频 / 任意文件（可多选）
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris?.forEach(::addPickedUri)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris?.forEach(::addPickedUri)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris?.forEach(::addPickedUri)
    }

    val listState = rememberLazyListState()
    // 自动跟随底部：只由「是否真的贴在底部」这一几何事实决定，不依赖手势类型。
    // 底部微调不打断、上翻才暂停、滑回底部自动恢复——全程无需任何按钮。
    var stickToBottom by remember { mutableStateOf(true) }
    // 程序化自动滚动期间置位，屏蔽滚动过程中「最后可见项暂时不是末尾」造成的误判。
    val autoScrolling = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastIndex = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastIndex >= info.totalItemsCount - 1
        }
    }

    fun persistCurrent() {
        val id = activeSessionId ?: return
        val session = sessions.firstOrNull { it.id == id } ?: return
        session.msgs.clear()
        messages.filter { it.kind.keepInHistory() }.forEach {
            session.msgs += ChatHistory.Msg(
                kind = it.kind.toHistory(), text = it.text, quote = it.quote,
                ts = it.ts, thinkMs = it.thinkMs, attachments = it.attachments,
            )
        }
        session.updatedAt = System.currentTimeMillis()
        if (session.msgs.isNotEmpty() && session.title == "新会话") {
            session.title = ChatHistory.titleFrom(
                session.msgs.firstOrNull { it.kind == ChatHistory.Kind.USER }?.text ?: ""
            )
        }
        ChatHistory.save(context, sessions)
    }

    /** 停止当前对话：真正打断流/工具，解除挂起，复位 UI。切会话前先调用以防串台。 */
    fun cancelActiveRun() {
        if (agentRef == null && !working) return
        agentRef?.cancel()
        agentRef = null
        // cancel 的 onCancelled 回调可能尚未执行到 UI 状态（或 agent 为 null），这里兜底复位。
        pendingAnswer?.complete("")
        pendingAnswer = null
        pendingQuestion = null
        customAnswer = ""
        working = false
    }

    // 离开项目/销毁面板时：若 AI 仍在输出，先把当前已生成的正文/思考落盘，避免中途退出丢失内容。
    // 注意面板切换（文件树<->AI）不销毁组合，不会触发这里；只有真正离开编辑器才触发。
    DisposableEffect(Unit) {
        onDispose {
            if (working) {
                agentRef?.cancel()
                agentRef = null
                persistCurrent()
            }
        }
    }

    fun loadSession(id: String?) {
        cancelActiveRun()
        persistCurrent()
        val target = sessions.firstOrNull { it.id == id }
        activeSessionId = target?.id
        ChatHistory.setActiveId(context, target?.id)
        messages.clear()
        currentTurn = -1
        stickToBottom = true
        if (target != null) {
            target.msgs.forEach {
                messages += ChatMessage(it.kind.fromHistory(), it.text, quote = it.quote,
                    ts = it.ts, thinkMs = it.thinkMs, attachments = it.attachments)
            }
        }
    }

    fun newSession() {
        val s = ChatHistory.newSession()
        sessions.add(0, s)
        ChatHistory.save(context, sessions)
        loadSession(s.id)
        showHistory = false
    }

    // 首次加载：激活上次会话或新建
    LaunchedEffect(Unit) {
        configured = AiConfig.isConfigured(context)
        if (sessions.isEmpty()) {
            val s = ChatHistory.newSession()
            sessions.add(s)
            ChatHistory.save(context, sessions)
            loadSession(s.id)
        } else {
            val target = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.first()
            activeSessionId = target.id
            target.msgs.forEach {
                messages += ChatMessage(it.kind.fromHistory(), it.text, quote = it.quote,
                    ts = it.ts, thinkMs = it.thinkMs, attachments = it.attachments)
            }
        }
    }

    // 每次回到面板时刷新配置状态
    LaunchedEffect(Unit) { configured = AiConfig.isConfigured(context) }

    // 用户手指正按在消息列表上：此时暂停自动滚动，避免滚动动画抢占手势——
    // 这是「AI 思考时思考卡点不动 / 有时整个列表滑不动」的根因：thinkMs 每 0.5s 变化
    // 触发 animateScrollToItem 动画，动画期间的用户点击/拖动会被滚动消费掉。
    var listInteracting by remember { mutableStateOf(false) }

    // 跟随状态完全由几何位置驱动：滑离底部→暂停，滑回底部→自动恢复。
    // 用 distinctUntilChanged 去重，避免滚动过程中的重复发射频繁重组。
    LaunchedEffect(Unit) {
        snapshotFlow { atBottom }
            .distinctUntilChanged()
            .collect { bottom ->
                if (!autoScrolling.get() && !listInteracting) stickToBottom = bottom
            }
    }
    // 内容指纹只算「正文」文本长度：思考卡折叠时高度不变，把 thinkMs 算进来会每 0.5 秒
    // 触发一次滚动动画，正好抢走用户的点击/滑动手势。正文增量才需要跟随到底部。
    val scrollFingerprint = messages.fold(0L) { acc, m ->
        acc + if (m.kind == ChatKind.ASSISTANT || m.kind == ChatKind.USER) m.text.length else 0
    }
    // 新正文增长时自动下滑到底部：用瞬时 scrollToItem 而非动画，且用户正在触摸时完全不抢手势。
    LaunchedEffect(messages.size, scrollFingerprint) {
        if (stickToBottom && !listInteracting && messages.isNotEmpty()) {
            autoScrolling.set(true)
            try {
                runCatching { listState.scrollToItem(messages.lastIndex) }
            } finally {
                autoScrolling.set(false)
            }
        }
    }
    // 结果卡片（APK）强制展示请求：卡片是"结果"，无论用户此前滑到哪里都必须滚到底部呈现。
    // 过去只靠 messages.size 触发滚动，但 force 卡片是 removeAt+add（size 不变），
    // 导致卡片加好了却滚不过去，用户以为「AI 没发卡片」。用独立计数器彻底解决。
    var revealCardRequest by remember { mutableStateOf(0) }
    LaunchedEffect(revealCardRequest) {
        if (revealCardRequest > 0 && messages.isNotEmpty()) {
            stickToBottom = true
            runCatching { listState.scrollToItem(messages.lastIndex) }
        }
    }

    fun ensureAgent(
        ownerSession: String?,
        initialHistory: List<LlmClient.Message> = emptyList(),
        turnOffset: Int = 0,
    ): AgentLoop {
        agentRef?.let { return it }
        // 捕获本 agent 所属会话 ID：事件回调据此过滤，切会话后旧 agent 的在途事件一律丢弃。
        val boundSession = ownerSession
        val a = AgentLoop(
            context = context,
            projectPath = project.path,
            initialHistory = initialHistory,
            turnOffset = turnOffset,
            onEvent = { ev ->
                // 串台防护：若当前会话已不是本 agent 所属会话，丢弃在途事件。
                if (boundSession != activeSessionId) return@AgentLoop
                when (ev) {
                    is AgentLoop.AgentEvent.TurnBegin -> {
                        // 新轮次：不在此处建消息，交由首个 Reasoning/TextDelta 按 turn 惰性创建。
                        // 仅记录当前轮，供需要时使用。
                        currentTurn = ev.turn
                    }
                    is AgentLoop.AgentEvent.Status -> {
                        val idx = messages.indexOfLast { it.kind == ChatKind.STATUS }
                        val item = ChatMessage(ChatKind.STATUS, ev.message)
                        if (idx >= 0) messages[idx] = item else messages.add(item)
                    }
                    is AgentLoop.AgentEvent.Reasoning -> {
                        // 按 turn 定位：每轮的思考是独立卡片，不再全部堆进同一条。
                        val idx = messages.indexOfLast {
                            it.kind == ChatKind.REASONING && it.turn == ev.turn
                        }
                        if (idx >= 0) {
                            val old = messages[idx]
                            messages[idx] = old.copy(
                                text = old.text + ev.text,
                                thinkMs = maxOf(old.thinkMs, ev.elapsedMs),
                            )
                        } else {
                            messages.add(ChatMessage(ChatKind.REASONING, ev.text, turn = ev.turn, thinkMs = ev.elapsedMs))
                        }
                    }
                    is AgentLoop.AgentEvent.TextDelta -> {
                        // 按 turn 定位：每轮正文是独立气泡；跨提问/跨轮不再 append 到一起。
                        val idx = messages.indexOfLast {
                            it.kind == ChatKind.ASSISTANT && it.turn == ev.turn
                        }
                        val duplicate = idx >= 0 && run {
                            val existing = messages[idx].text
                            existing.length >= 24 && ev.text.length >= 24 &&
                                (existing.startsWith(ev.text.take(24)) || ev.text.startsWith(existing.take(24)))
                        }
                        if (!duplicate) {
                            if (idx >= 0) messages[idx] = messages[idx].copy(text = messages[idx].text + ev.text)
                            else messages.add(ChatMessage(ChatKind.ASSISTANT, ev.text, turn = ev.turn))
                        }
                    }
                    is AgentLoop.AgentEvent.ToolStart -> {
                        if (ev.tool != AgentLoop.ASK_USER) {
                            val info = ToolRowModel.describe(ev.tool, ev.args)
                            messages.add(ChatMessage(ChatKind.TOOL, "${info.verb} · ${info.target}".trimEnd(' ', '·'),
                                toolName = ev.tool, toolArgs = ev.args, toolDone = false))
                        }
                    }
                    is AgentLoop.AgentEvent.ToolDone -> {
                        if (ev.tool != AgentLoop.ASK_USER) {
                            val openIdx = messages.indexOfLast { it.kind == ChatKind.TOOL && !it.toolDone }
                            val targetIdx = if (openIdx >= 0) openIdx else messages.indexOfLast { it.kind == ChatKind.TOOL }
                            if (openIdx >= 0) {
                                val old = messages[openIdx]
                                messages[openIdx] = old.copy(
                                    text = ev.summary, summaryText = ev.summary, toolDone = true, toolOk = ev.ok,
                                    added = ev.added, removed = ev.removed, diffText = ev.diffText,
                                )
                            } else {
                                val info = ToolRowModel.describe(ev.tool, "{}")
                                messages.add(ChatMessage(ChatKind.TOOL_DONE, ev.summary, toolName = ev.tool,
                                    toolDone = true, toolOk = ev.ok, added = ev.added, removed = ev.removed,
                                    diffText = ev.diffText, summaryText = ev.summary))
                            }
                        }
                    }
                    is AgentLoop.AgentEvent.Steered -> {
                        messages.add(ChatMessage(ChatKind.USER, ev.text))
                    }
                    is AgentLoop.AgentEvent.ApkBuilt -> {
                        // AI 打包成功 / 主动展示 → 生成可安装/分享的游戏卡片。
                        // 去重键统一用「名称+版本+包名」：同一游戏的打包卡与主动展示卡能匹配到同一张，
                        // 否则打包卡用 apkPath、展示卡用 name|version|pkg，永远匹配不上 → 刷出两张且展示卡无 APK。
                        val dedupKey = "${ev.appName}|${ev.version}|${ev.packageName}"
                        val sameKey: (ChatMessage) -> Boolean = { m ->
                            m.kind == ChatKind.APK && m.apkInfo?.let { i ->
                                "${i.appName}|${i.version}|${i.packageName}" == dedupKey
                            } == true
                        }
                        val existing = messages.indexOfLast(sameKey)
                        // 关键修复：主动要卡片时若本轮没解析到 APK（游戏卡片工具查不到 apk-out），
                        // 不能把已打包卡片的 apkPath 抹成空——否则明明打包成功却显示「尚未打包」。
                        // 合并策略：新事件缺的字段从旧卡片继承，只更新非空的字段。
                        val inherited = if (existing >= 0) messages[existing].apkInfo else null
                        val merged = ApkCardInfo(
                            apkPath = ev.apkPath.ifBlank { inherited?.apkPath ?: "" },
                            appName = ev.appName.ifBlank { inherited?.appName ?: "" },
                            version = ev.version.ifBlank { inherited?.version ?: "" },
                            packageName = ev.packageName.ifBlank { inherited?.packageName ?: "" },
                            iconPath = ev.iconPath.ifBlank { inherited?.iconPath ?: "" },
                            sizeBytes = if (ev.sizeBytes > 0) ev.sizeBytes else inherited?.sizeBytes ?: 0L,
                        )
                        val fresh = ChatMessage(ChatKind.APK, "${merged.appName} v${merged.version}", apkInfo = merged)
                        if (existing >= 0) {
                            // 用户主动要卡片（force）：刷新已有卡片并移到最新位置，确保这次一定看得到。
                            // 打包成功附带的重复（force=false）：直接跳过，避免同一次打包刷出多张。
                            if (ev.force) {
                                messages.removeAt(existing)
                                messages.add(fresh)
                                revealCardRequest++
                            }
                        } else {
                            messages.add(fresh)
                            // 首次生成的卡片也要强制滚到可见区（用户可能正上滑看旧消息）。
                            revealCardRequest++
                        }
                    }
                    is AgentLoop.AgentEvent.WebViewRequested -> {
                        webViewTarget = ev.url
                    }
                    is AgentLoop.AgentEvent.AskUser -> {
                        pendingQuestion = ev.question to ev.options
                        customAnswer = ""
                        pendingAnswer = kotlinx.coroutines.CompletableDeferred()
                    }
                    is AgentLoop.AgentEvent.Error -> {
                        // 「已停止生成」是主动取消，不作为错误气泡展示。
                        if (ev.message != "已停止生成")
                            messages.add(ChatMessage(ChatKind.ERROR, ev.message, errorKind = ev.kind))
                    }
                    is AgentLoop.AgentEvent.ContextCompressed -> {
                        // 用一个轻量状态条提示用户上下文已压缩（不入库）
                        val idx = messages.indexOfLast { it.kind == ChatKind.STATUS }
                        val item = ChatMessage(ChatKind.STATUS, "已压缩 ${ev.removedTurns} 轮历史以节省空间")
                        if (idx >= 0) messages[idx] = item else messages.add(item)
                    }
                    is AgentLoop.AgentEvent.Done -> {
                        val idx = messages.indexOfLast { it.kind == ChatKind.STATUS }
                        if (idx >= 0) messages.removeAt(idx)
                        dedupeDuplicateBodies(messages)
                        if (ev.changedFiles.isNotEmpty() && turnStartMs > 0L) {
                            lastTurnUndoWindow = turnStartMs to ev.changedFiles.size
                        }
                    }
                }
            },
            onAskUser = { _, options ->
                val deferred = pendingAnswer
                if (deferred != null) deferred.await() else options.firstOrNull() ?: ""
            },
            onCancelled = {
                // 停止时解除挂起的 ask_user，避免协程永久等待；复位提问区。
                pendingAnswer?.complete("")
                pendingAnswer = null
                pendingQuestion = null
                customAnswer = ""
                working = false
            },
        )
        agentRef = a
        return a
    }

    fun send(text: String, quote: String? = null, attachedOverride: List<AiAttachment>? = null) {
        // 快照本轮附件：发送后清空 UI 暂存，但本轮 agent 与消息展示继续持有。
        val thisAttachments = (attachedOverride ?: pendingAttachments.toList()).toMutableList()
        var goal = text.trim()
        if (attachedOverride == null && goal.length >= LONG_MESSAGE_TO_TXT) {
            val fileName = "长消息_${java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())}.txt"
            thisAttachments += AiAttachment.fromText(fileName, goal)
            goal = t("我把一段 {0} 字的内容存成了 TXT 文件（附件 {1}），请读取该文件的完整内容并按其中的要求处理。", goal.length, fileName)
        }
        if (goal.isEmpty() && thisAttachments.isNotEmpty()) goal = t("请分析我附加的文件内容")
        if (goal.isEmpty()) return
        if (working) {
            // 借鉴 dsh-Go queue：AI 运行中发出的消息进入队列，不再被 `if (working) return` 悄悄吞掉。
            queuedInputs.add(QueuedInput(goal, quote, thisAttachments))
            if (attachedOverride == null) {
                input = ""
                pendingQuote = null
                pendingAttachments.clear()
            }
            focus.clearFocus()
            return
        }
        if (!AiConfig.isConfigured(context)) {
            configured = false
            onOpenSettings()
            return
        }
        focus.clearFocus()

        // ── 修复失忆：在追加本轮 USER 之前，把当前会话此前的 USER/ASSISTANT 纯文本
        // 快照为 LLM 历史，交给新建的 AgentLoop。只保留对话正文，过滤思考/工具/状态/
        // 错误气泡，避免污染上下文；取最近 30 条，剩余由 AgentLoop 的压缩器兜底。
        val historySnapshot = messages
            .filter { it.kind == ChatKind.USER || it.kind == ChatKind.ASSISTANT }
            .takeLast(30)
            .map { m ->
                val content = if (m.kind == ChatKind.USER && !m.quote.isNullOrBlank())
                    "${t("引用：")}「${m.quote}」\n${m.text}" else m.text
                LlmClient.Message(
                    role = if (m.kind == ChatKind.USER) "user" else "assistant",
                    content = content,
                )
            }

        // 落盘附件为可持久化快照（filesDir），历史重载后仍能预览原图/播放音频。
        val chatAttachments = thisAttachments.map { ChatAttachment.from(it, context) }
        messages.add(ChatMessage(ChatKind.USER, goal, quote = quote, attachments = chatAttachments))
        // 若在历史里尚无会话，建一个
        if (activeSessionId == null) {
            val s = ChatHistory.newSession()
            sessions.add(0, s)
            activeSessionId = s.id
            ChatHistory.setActiveId(context, s.id)
        }
        if (attachedOverride == null) {
            input = ""
            pendingQuote = null
            pendingAttachments.clear()
        }
        turnStartMs = System.currentTimeMillis()
        working = true
        // 捕获本轮会话：事件守卫用它过滤旧 agent 的在途事件；新一轮强制重建 agent 以清空内部 messages。
        val thisRunSession = activeSessionId
        // 轮次号跨 agent 重建保持全局唯一：取当前会话已有消息的最大 turn + 1。
        // 否则新 agent 从 turn=1 重新计数，其 TextDelta 会按 turn=1 找到上一轮遗留的
        // ASSISTANT 气泡并把正文 append 上去，表现为「两次回答粘在一起」。
        val turnOffset = (messages.filter { it.turn >= 0 }.maxOfOrNull { it.turn } ?: -1) + 1
        agentRef = null
        scope.launch {
            val agent = ensureAgent(thisRunSession, historySnapshot, turnOffset)
            agent.run(goal, thisAttachments)
            // 仅当仍是本轮会话时才复位与落盘，避免切会话后旧协程误写。
            if (thisRunSession == activeSessionId) {
                // 兜底清理重复正文气泡（覆盖 error / 主动停止等非常规结束路径）。
                dedupeDuplicateBodies(messages)
                working = false
                persistCurrent()
            }
        }
        persistCurrent()
    }

    // AI 一轮结束且空闲时，自动按序消费运行期间排队的下一条消息（queue）
    LaunchedEffect(working, activeSessionId) {
        if (!working && queuedInputs.isNotEmpty()) {
            val next = queuedInputs.removeAt(0)
            send(next.text, next.quote, next.attachments)
        }
    }

    // 搜索过滤后的消息
    val shownMessages = if (searchQuery.isBlank()) messages.toList()
    else messages.filter {
        it.text.contains(searchQuery, ignoreCase = true) ||
            (it.quote?.contains(searchQuery, ignoreCase = true) == true)
    }
    val searchMatchCount = shownMessages.size
    // 搜索结果定位：点击上一条/下一条时滚动到对应消息
    fun jumpSearch(delta: Int) {
        if (shownMessages.isEmpty()) return
        // firstVisibleItemIndex 是「完整列表」索引；先据此拿到可见消息的 id，
        // 再到「过滤列表」里定位，避免两个列表的索引混用导致跳转错位。
        val firstVisible = runCatching { listState.firstVisibleItemIndex }.getOrDefault(0)
        val visibleId = messages.getOrNull(firstVisible)?.id
        var idxInShown = shownMessages.indexOfFirst { it.id == visibleId }
        if (idxInShown < 0) idxInShown = 0
        var next = idxInShown + delta
        next = ((next % searchMatchCount) + searchMatchCount) % searchMatchCount
        val target = shownMessages[next]
        val realIndex = messages.indexOfFirst { it.id == target.id }
        if (realIndex >= 0) scope.launch { listState.animateScrollToItem(realIndex) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ── 顶部标题栏（标题独占一行，操作收进溢出菜单，避免窄栏里文字被挤成竖排）──
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (standalone && onClose != null) {
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp).padding(end = 6.dp)) {
                        Icon(Icons.Filled.ArrowBack, t("返回编辑器"))
                    }
                }
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(t("AI 助手"), style = MaterialTheme.typography.titleMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                    Text(
                        when { working -> t("正在处理…"); configured -> runCatching { AiConfig.load(context).model }.getOrNull().orEmpty().ifBlank { t("已就绪") }; else -> t("未配置") },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (configured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { webViewTarget = "https://www.bing.com" }) {
                    Icon(Icons.Filled.Public, t("应用内浏览器"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { showSearch = !showSearch }) {
                    Icon(Icons.Filled.Search, t("搜索聊天记录"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { showHistory = true }) {
                    Icon(Icons.Filled.History, t("历史会话"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { showMoreMenu = true }) {
                        Icon(Icons.Filled.MoreVert, t("更多选项"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(t("AI 偏好（字号 / 思考）")) },
                            leadingIcon = { Icon(Icons.Filled.FormatSize, null) },
                            onClick = { showMoreMenu = false; onOpenPreferences() },
                        )
                        DropdownMenuItem(
                            text = { Text(t("AI 服务商设置")) },
                            leadingIcon = { Icon(Icons.Filled.Settings, null) },
                            onClick = { showMoreMenu = false; onOpenSettings() },
                        )
                        DropdownMenuItem(
                            text = { Text(t("清空当前会话")) },
                            leadingIcon = { Icon(Icons.Filled.DeleteSweep, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { showMoreMenu = false; clearAllConfirm = true },
                        )
                    }
                }
            }

            // ── 搜索栏（带结果计数与上下条定位）──
            AnimatedVisibility(visible = showSearch,
                enter = fadeIn() + slideInHorizontally { -it }, exit = fadeOut()) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(t("搜索聊天内容…")) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Filled.Close, t("清除搜索"))
                            }
                        },
                    )
                    if (searchQuery.isNotBlank()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End) {
                            Text(
                                if (searchMatchCount > 0) "找到 $searchMatchCount 条" else t("无匹配结果"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { jumpSearch(-1) }, enabled = searchMatchCount > 0,
                                modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowUp, t("上一条"))
                            }
                            IconButton(onClick = { jumpSearch(1) }, enabled = searchMatchCount > 0,
                                modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Filled.KeyboardArrowDown, t("下一条"))
                            }
                        }
                    }
                }
            }

            // ── 未配置引导 ──
            if (!configured) {
                Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    shape = roundedShape(16.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text(t("尚未配置 AI 助手"), style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.height(4.dp))
                        Text(t("请填写 API 地址、密钥和模型，支持 OpenAI / Claude / Gemini。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.height(10.dp))
                        AssistChip(onClick = onOpenSettings, label = { Text(t("去配置")) })
                    }
                }
            }

            // ── 消息列表 ──
            if (shownMessages.isEmpty() && configured) {
                Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Icon(Icons.Filled.Android, null, Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                        Spacer(Modifier.height(12.dp))
                        Text(if (searchQuery.isNotBlank()) t("没有匹配的消息") else t("让 AI 帮你写 Ren'Py"),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().weight(1f)
                        // 记录用户是否正触摸列表：按下期间暂停自动滚动跟随，松开后恢复。
                        // 这样滑动/点击卡片时不会被自动滚动动画打断，解决「滑不动 / 点不动」。
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                listInteracting = true
                                // 直到所有手指抬起/取消才恢复自动跟随
                                waitForUpOrCancellation()
                                listInteracting = false
                            }
                        },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shownMessages, key = { it.id }) { msg ->
                        val lastBodyId = messages.lastOrNull {
                            (it.kind == ChatKind.ASSISTANT || it.kind == ChatKind.REASONING) &&
                                (it.turn == currentTurn || currentTurn < 0)
                        }?.id
                        val isStreaming = working &&
                            (msg.kind == ChatKind.ASSISTANT || msg.kind == ChatKind.REASONING) &&
                            msg.id == lastBodyId
                        ChatBubble(
                            msg = msg,
                            isStreaming = isStreaming,
                            fontSizeScale = fontSizeScale,
                            thinkCardAlpha = thinkCardAlpha,
                            onQuote = { pendingQuote = quoteOf(it) },
                            onReply = { target ->
                                // 回复：带昵称前缀 + 完整引用内容（含图片/原引用），保证二次引用不丢来源。
                                val who = if (target.kind == ChatKind.USER) t("你") else t("AI")
                                pendingQuote = "${t("回复")} $who：${quoteOf(target)}"
                            },
                            onDelete = { deleteTarget = it },
                            onCopy = { clipboard.setText(AnnotatedString(it)); },
                            onLinkClick = { linkTarget = it },
                            onOpenSettings = onOpenSettings,
                            onOpenAttachment = { previewAttachment = it },
                            onTableFullscreen = { h, r -> fullscreenTable = h to r },
                            onTableDownload = { h, r ->
                                val csv = tableToCsv(h, r)
                                tableDownload = csv to "table_${System.currentTimeMillis()}.csv"
                                saveTableLauncher.launch("table_${System.currentTimeMillis()}.csv")
                            },
                            onOpenFullText = { m ->
                                val title = if (m.kind == ChatKind.USER) t("你发送的消息") else t("AI 的回复")
                                fullscreenText = title to m.text
                            },
                            onInsertCode = onInsertCode,
                        )
                    }
                }

                // ── 提问区：AI 请求用户在多个方案中选择 ──
                val question = pendingQuestion
                if (question != null) {
                    Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        shape = roundedShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        tonalElevation = 1.dp) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.onPrimary)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(t("需要你的选择"), style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(question.first, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.height(12.dp))
                            FlowRow(modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                question.second.forEachIndexed { idx, opt ->
                                    Surface(
                                        shape = roundedShape(12.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        shadowElevation = 1.dp,
                                        onClick = {
                                            pendingAnswer?.complete(opt)
                                            pendingAnswer = null
                                            pendingQuestion = null
                                        },
                                    ) {
                                        Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Surface(shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                modifier = Modifier.size(22.dp)) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text("${idx + 1}", style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer)
                                                }
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(opt, style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                            // 常驻自定义输入框：选项都不合适时，用户直接填写自己的答案提交。
                            Spacer(Modifier.height(10.dp))
                            Text(t("或直接输入你的回答："), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.Bottom) {
                                OutlinedTextField(
                                    value = customAnswer,
                                    onValueChange = { customAnswer = it },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 96.dp),
                                    placeholder = { Text(t("输入你的回答…")) },
                                    maxLines = 3,
                                    shape = roundedShape(14.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                FilledIconButton(
                                    onClick = {
                                        val ans = customAnswer.trim()
                                        if (ans.isNotEmpty()) {
                                            pendingAnswer?.complete(ans)
                                            pendingAnswer = null
                                            pendingQuestion = null
                                            customAnswer = ""
                                        }
                                    },
                                    enabled = customAnswer.isNotBlank(),
                                    shape = roundedShape(16.dp),
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(Icons.Filled.Send, t("发送回答"))
                                }
                            }
                        }
                    }
                }
            }

            // ── 输入区 ──
            Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    // 引用条
                    pendingQuote?.let { q ->
                        Surface(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            shape = roundedShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.FormatQuote, null, Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.width(6.dp))
                                Text(q, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                IconButton(onClick = { pendingQuote = null }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Filled.Close, t("取消引用"), Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    // 待发送附件 chips（可逐个移除）
                    if (pendingAttachments.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            pendingAttachments.forEach { a ->
                                PendingAttachmentChip(attachment = a, onRemove = { pendingAttachments.remove(a) })
                            }
                        }
                    }
                    // 权限胶囊 + 本轮改动撤销胶囊（借鉴 dsh-Go permission pill）
                    Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(50),
                            color = when (permissionMode) {
                                AiPermissionMode.FULL_PROJECT -> MaterialTheme.colorScheme.primaryContainer
                                AiPermissionMode.AUTO_EDITS -> MaterialTheme.colorScheme.secondaryContainer
                                AiPermissionMode.APPROVE_ALL -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            modifier = Modifier.height(34.dp).clip(RoundedCornerShape(50)).clickable { showPermissionSheet = true }) {
                            Row(modifier = Modifier.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    when (permissionMode) {
                                        AiPermissionMode.FULL_PROJECT -> t("🔓 项目全权")
                                        AiPermissionMode.AUTO_EDITS -> t("🛡 危险确认")
                                        AiPermissionMode.APPROVE_ALL -> t("✋ 每次确认")
                                    },
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(" ›", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        lastTurnUndoWindow?.let { window ->
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.height(34.dp).clip(RoundedCornerShape(50)).clickable { undoConfirmWindow = window }) {
                                Row(modifier = Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Undo, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(4.dp))
                                    Text(t("撤销上轮改动(${window.second})"), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        if (working && input.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.tertiaryContainer,
                                modifier = Modifier.height(34.dp).clip(RoundedCornerShape(50)).clickable {
                                    val steerText = input.trim()
                                    input = ""
                                    val ag = agentRef
                                    if (ag != null && working) ag.steer(steerText) else send(steerText)
                                }) {
                                Row(modifier = Modifier.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(t("⚡ 立即插话"), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer)
                                }
                            }
                        }
                    }

                    // 排队队列：AI 运行时发送的消息在此排队，可单条立即插话或撤回
                    if (queuedInputs.isNotEmpty()) {
                        Surface(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            shape = roundedShape(12.dp), color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f)) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(t("排队 ${queuedInputs.size} 条（本轮结束自动继续）"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        val all = queuedInputs.toList()
                                        queuedInputs.clear()
                                        val ag = agentRef
                                        if (ag != null && working) all.forEach { q -> ag.steer(q.text) }
                                        else queuedInputs.addAll(all)
                                    }) { Text(t("全部插话"), style = MaterialTheme.typography.labelSmall) }
                                }
                                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    queuedInputs.toList().forEach { q ->
                                        Surface(shape = roundedShape(10.dp), color = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.height(30.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(q.text.replace('\n', ' ').take(18),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.padding(start = 8.dp).clickable {
                                                        queuedInputs.remove(q)
                                                        val ag = agentRef
                                                        if (ag != null && working) ag.steer(q.text) else send(q.text, q.quote, q.attachments)
                                                    })
                                                IconButton(onClick = { queuedInputs.remove(q) }, modifier = Modifier.size(28.dp)) {
                                                    Icon(Icons.Filled.Close, t("移出队列"), Modifier.size(13.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        // 附件按钮：弹出类型选择（图片 / 音频 / 文件），可多选
                        Box {
                            IconButton(onClick = { showAttachMenu = true },
                                modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Filled.AttachFile, t("添加附件"))
                            }
                            DropdownMenu(expanded = showAttachMenu,
                                onDismissRequest = { showAttachMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(t("添加图片")) },
                                    leadingIcon = { Icon(Icons.Filled.Image, null) },
                                    onClick = { showAttachMenu = false; pickImage.launch("image/*") },
                                )
                                DropdownMenuItem(
                                    text = { Text(t("添加音频")) },
                                    leadingIcon = { Icon(Icons.Filled.AudioFile, null) },
                                    onClick = { showAttachMenu = false; pickAudio.launch("audio/*") },
                                )
                                DropdownMenuItem(
                                    text = { Text(t("添加文件")) },
                                    leadingIcon = { Icon(Icons.Filled.AttachFile, null) },
                                    onClick = { showAttachMenu = false; pickFile.launch("*/*") },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = input, onValueChange = { input = it },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 120.dp),
                            placeholder = { Text(t(if (working) "运行中可继续发：自动排队，也可立即插话…" else "让 AI 管理项目、写脚本、打包…")) }, maxLines = 4,
                            shape = roundedShape(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        if (working) {
                            IconButton(onClick = { cancelActiveRun() }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Filled.Stop, t("停止生成"), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                        FilledIconButton(onClick = { send(input, pendingQuote) },
                            enabled = input.isNotBlank() || pendingAttachments.isNotEmpty(),
                            shape = roundedShape(16.dp), modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Send, t(if (working) "加入队列" else "发送"))
                        }
                    }
                }
            }
        }

        } // 结束主内容 Column(696)，下方弹层挂在根 Box 上

        // ── 权限档位选择弹层 ──
        if (showPermissionSheet) {
            ModalBottomSheet(onDismissRequest = { showPermissionSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                    Text(t("AI 权限档位"), style = MaterialTheme.typography.titleLargeEmphasized)
                    Spacer(Modifier.height(4.dp))
                    Text(t("当前对话与新对话立即生效；项目目录之外的路径始终禁止写入。"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    listOf(
                        Triple(AiPermissionMode.FULL_PROJECT, t("🔓 项目全权（推荐）"),
                            t("直接读写、新建、移动、复制、删除项目内所有文件和目录、运行终端、编译与预览，全程不打断；仅安装 APK 和修改签名会确认。每轮改动自动快照，可一键撤销。")),
                        Triple(AiPermissionMode.AUTO_EDITS, t("🛡 修改自动，危险确认"),
                            t("写文件与读取直接执行；删除、移动、终端、改构建参数与打包前弹窗征求确认。")),
                        Triple(AiPermissionMode.APPROVE_ALL, t("✋ 每次确认"),
                            t("所有写入、删除、终端与打包操作都逐次弹窗确认。")),
                    ).forEach { (mode, title, desc) ->
                        val selected = permissionMode == mode
                        Surface(
                            shape = roundedShape(16.dp),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(roundedShape(16.dp)).clickable {
                                permissionMode = mode
                                AiPrefs.setPermissionMode(context, mode)
                                showPermissionSheet = false
                            },
                        ) {
                            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                                Text(if (selected) "●" else "○", style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.height(3.dp))
                                    Text(desc, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ── 撤销本轮 AI 改动确认框 ──
        undoConfirmWindow?.let { window ->
            AlertDialog(
                onDismissRequest = { undoConfirmWindow = null },
                title = { Text(t("撤销本轮 AI 改动？")) },
                text = { Text(t("将用操作前自动快照恢复上一轮 AI 修改的 ${window.second} 个文件，并把本轮新建的文件删除；手动之后改过的同名文件也会回到该轮快照状态。")) },
                confirmButton = {
                    TextButton(onClick = {
                        undoConfirmWindow = null
                        lastTurnUndoWindow = null
                        scope.launch {
                            val restored = withContext(Dispatchers.IO) {
                                runCatching { ToolGatewayHub.rollbackSince(java.io.File(project.path), window.first) }.getOrDefault(0)
                            }
                            onFilesExternallyChanged()
                            messages.add(ChatMessage(ChatKind.STATUS, if (restored > 0) t("已回滚恢复 ${restored} 项文件/目录改动") else t("没有可回滚的快照项")))
                        }
                    }) { Text(t("确认撤销"), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { undoConfirmWindow = null }) { Text(t("取消")) } },
            )
        }

        // ── 历史会话弹层 ──
        if (showHistory) {
            ModalBottomSheet(onDismissRequest = { showHistory = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t("历史会话"), style = MaterialTheme.typography.titleLargeEmphasized,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = { newSession() }) { Text(t("新建会话")) }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 按最近更新排序，活跃的排最前
                    val sortedSessions = sessions.sortedWith(
                        compareByDescending<ChatHistory.Session> { it.id == activeSessionId }
                            .thenByDescending { it.updatedAt }
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                        items(sortedSessions, key = { it.id }) { s ->
                            val isActive = s.id == activeSessionId
                            val preview = s.msgs.lastOrNull { it.kind == ChatHistory.Kind.USER || it.kind == ChatHistory.Kind.ASSISTANT }
                                ?.text?.replace(Regex("\\s+"), " ")?.take(40)
                            Surface(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                shape = roundedShape(14.dp),
                                color = if (isActive) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { loadSession(s.id); showHistory = false },
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = CircleShape,
                                        color = if (isActive) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.secondaryContainer,
                                        modifier = Modifier.size(36.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(18.dp),
                                                tint = if (isActive) MaterialTheme.colorScheme.onPrimary
                                                       else MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(s.title, style = MaterialTheme.typography.bodyLarge,
                                                color = if (isActive) MaterialTheme.colorScheme.onPrimaryContainer
                                                        else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f))
                                            if (isActive) {
                                                Surface(shape = roundedShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primary) {
                                                    Text(t("当前"), style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                                }
                                            }
                                        }
                                        if (!preview.isNullOrBlank()) {
                                            Text(preview, style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text("${s.msgs.size} 条消息 · ${relativeTime(s.updatedAt)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { renameTarget = s }) {
                                        Icon(Icons.Filled.Edit, t("重命名"), Modifier.size(19.dp))
                                    }
                                    IconButton(onClick = { sessionDeleteTarget = s }) {
                                        Icon(Icons.Filled.Delete, t("删除会话"), Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ── 重命名弹窗 ──
        renameTarget?.let { target ->
            var text by remember(target.id) { mutableStateOf(target.title) }
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text(t("重命名会话")) },
                text = {
                    OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true,
                        label = { Text(t("会话名称")) })
                },
                confirmButton = {
                    TextButton(onClick = {
                        target.title = text.ifBlank { t("新会话") }
                        ChatHistory.save(context, sessions)
                        renameTarget = null
                    }) { Text(t("保存")) }
                },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(t("取消")) } },
            )
        }

        // ── 删除会话确认 ──
        sessionDeleteTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { sessionDeleteTarget = null },
                icon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                title = { Text(t("删除会话？")) },
                text = { Text("「${target.title}」及其全部聊天记录将被永久删除，无法恢复。") },
                confirmButton = {
                    TextButton(onClick = {
                        sessions.remove(target)
                        if (target.id == activeSessionId) {
                            if (sessions.isNotEmpty()) loadSession(sessions.first().id)
                            else newSession()
                        } else ChatHistory.save(context, sessions)
                        sessionDeleteTarget = null
                    }) { Text(t("删除"), color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { sessionDeleteTarget = null }) { Text(t("取消")) } },
            )
        }

        // ── 删除单条消息确认 ──
        deleteTarget?.let { target ->
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text(t("删除这条消息？")) },
                text = { Text(t("删除后不可恢复。")) },
                confirmButton = {
                    TextButton(onClick = {
                        messages.remove(target)
                        persistCurrent()
                        deleteTarget = null
                    }) { Text(t("删除")) }
                },
                dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(t("取消")) } },
            )
        }

        // ── 清空当前会话确认 ──
        if (clearAllConfirm) {
            AlertDialog(
                onDismissRequest = { clearAllConfirm = false },
                title = { Text(t("清空当前会话？")) },
                text = { Text(t("将删除当前会话里的所有聊天记录，不可恢复。")) },
                confirmButton = {
                    TextButton(onClick = {
                        cancelActiveRun()
                        messages.clear()
                        persistCurrent()
                        clearAllConfirm = false
                    }) { Text(t("清空")) }
                },
                dismissButton = { TextButton(onClick = { clearAllConfirm = false }) { Text(t("取消")) } },
            )
        }

        // ── 链接点击确认 ──
        linkTarget?.let { url ->
            AlertDialog(
                onDismissRequest = { linkTarget = null },
                title = { Text(t("打开链接")) },
                text = { Text(url) },
                confirmButton = {
                    TextButton(onClick = {
                        webViewTarget = url
                        linkTarget = null
                    }) { Text(t("应用内打开")) }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            runCatching {
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(url))
                                context.startActivity(intent)
                            }
                            linkTarget = null
                        }) { Text(t("外部打开")) }
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(url))
                            linkTarget = null
                        }) { Text(t("复制")) }
                    }
                },
            )
        }

        // ── 附件全屏预览：图片显示原图（可缩放），音频显示播放器 ──
        previewAttachment?.let { att ->
            Dialog(
                onDismissRequest = { previewAttachment = null },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (att.kind) {
                            AiAttachment.Kind.IMAGE -> ImageViewer(att.path, att.name)
                            AiAttachment.Kind.AUDIO -> AudioViewer(att.path, att.name)
                            AiAttachment.Kind.FILE -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(24.dp)) {
                                    Icon(Icons.Filled.AttachFile, null, Modifier.size(56.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(12.dp))
                                    Text(att.name, style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface)
                                    Spacer(Modifier.height(6.dp))
                                    Text(t("文件类型无法在此预览"), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        // 关闭按钮
                        FilledIconButton(
                            onClick = { previewAttachment = null },
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp),
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Filled.Close, t("关闭预览"))
                        }
                    }
                }
            }
        }

        // ── 表格全屏查看 ──
        fullscreenTable?.let { (headers, rows) ->
            Dialog(
                onDismissRequest = { fullscreenTable = null },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(t("表格（{0} 行 × {1} 列）", rows.size.toString(), headers.size.toString()),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    val csv = tableToCsv(headers, rows)
                                    tableDownload = csv to "table_${System.currentTimeMillis()}.csv"
                                    saveTableLauncher.launch("table_${System.currentTimeMillis()}.csv")
                                }) { Icon(Icons.Filled.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(t("下载 CSV")) }
                            }
                            Spacer(Modifier.height(12.dp))
                            Column(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                                Row {
                                    headers.forEach { h ->
                                        Box(Modifier.widthIn(min = 140.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                            .background(MaterialTheme.colorScheme.secondaryContainer)
                                            .padding(8.dp)) {
                                            Text(h, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                    }
                                }
                                rows.forEachIndexed { ri, row ->
                                    Row {
                                        (0 until headers.size).forEach { ci ->
                                            Box(Modifier.widthIn(min = 140.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                                .background(if (ri % 2 == 0) MaterialTheme.colorScheme.surface
                                                else MaterialTheme.colorScheme.surfaceContainerLowest)
                                                .padding(8.dp)) {
                                                Text(row.getOrNull(ci) ?: "", color = MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        FilledIconButton(
                            onClick = { fullscreenTable = null },
                            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp),
                            shape = CircleShape,
                        ) { Icon(Icons.Filled.Close, t("关闭预览")) }
                    }
                }
            }
        }

        // 长消息全文查看弹层：AI/用户消息超长截断后，点「全文」图标打开这里完整阅读。
        fullscreenText?.let { (title, fullText) ->
            AlertDialog(
                onDismissRequest = { fullscreenText = null },
                title = { Text(title) },
                text = {
                    SelectionContainer {
                        Text(
                            fullText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(fullText))
                        fullscreenText = null
                    }) { Text(t("复制全文")) }
                },
                dismissButton = {
                    TextButton(onClick = { fullscreenText = null }) { Text(t("关闭")) }
                },
            )
        }

        // ── 应用内浏览器：AI ide_webview 打开 / 用户手动打开 ──
        webViewTarget?.let { url ->
            WebViewPanel(initialUrl = url, onDismiss = { webViewTarget = null })
        }
    }
}

/** 相对时间：刚刚 / N 分钟前 / N 小时前 / 昨天 / N 天前 / 日期。 */
/** 思考卡时间显示：HH:mm:ss。 */
private fun formatClock(ts: Long): String {
    if (ts <= 0) return ""
    return java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        .format(java.util.Date(ts))
}

/** 把毫秒格式化为简短时长：<1s 显示"0.x秒"，<60s 显示"x.x秒"，否则"x分x秒"。 */
private fun formatDuration(ms: Long): String {
    if (ms <= 0) return t("0秒")
    if (ms < 1000) return t("%.1f秒").format(ms / 1000f)
    if (ms < 60_000) return t("%.0f秒").format(ms / 1000f)
    val min = ms / 60_000
    val sec = (ms % 60_000) / 1000
    return "${min}分${sec}秒"
}

private fun relativeTime(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    val min = diff / 60_000
    val hour = diff / 3_600_000
    val day = diff / 86_400_000
    return when {
        min < 1 -> t("刚刚")
        min < 60 -> "$min 分钟前"
        hour < 24 -> "$hour 小时前"
        day == 1L -> t("昨天")
        day < 7 -> "$day 天前"
        else -> java.text.SimpleDateFormat(t("M月d日"), java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
}

/**
 * 清理内容完全相同的重复正文气泡（跨轮吐同一段总结时保留最早一条）。
 * 注意：思考卡（REASONING）一律保留 —— 它是推理过程，用户要看到，不再因「与正文
 * 内容相似」被删除。「正文与另一卡片完全重复」的真正来源是 DONE summary 卡片，
 * 已在 Done 事件处理里修掉（不再回显正文全文）。
 */
private fun dedupeDuplicateBodies(messages: MutableList<ChatMessage>) {
    val seenBodies = mutableSetOf<String>()
    val dupBodyIds = mutableSetOf<Long>()
    messages.filter { it.kind == ChatKind.ASSISTANT }.forEach { m ->
        val key = m.text.trim()
        if (key.length >= 8 && !seenBodies.add(key)) dupBodyIds += m.id
    }
    if (dupBodyIds.isNotEmpty()) messages.removeAll { it.id in dupBodyIds }
}

/** 判断两段中文文本是否高度重合：按行/句切分，统计短文本中出现在长文本里的比例。 */
private fun highOverlap(a: String, b: String): Boolean {
    val (short, long) = if (a.length <= b.length) a to b else b to a
    val norm = { s: String -> s.replace(Regex("\\s+"), "") }
    val s = norm(short)
    val l = norm(long)
    if (s.length < 24) return false
    // 整段包含
    if (l.contains(s)) return true
    // 按 12 字切片统计命中率
    val step = 12
    var total = 0
    var hit = 0
    var i = 0
    while (i + step <= s.length) {
        total++
        if (l.contains(s.substring(i, i + step))) hit++
        i += step
    }
    return total > 0 && hit.toFloat() / total >= 0.7f
}

// ── 消息模型与历史映射 ──
/** 超过此字数的消息在气泡里截断为摘要，点「全文」图标打开全屏阅读。 */
private const val LONG_TEXT_LIMIT = 1200
/** 用户单次输入达到此字数，自动转 TXT 附件发给 AI（避免超长文本灌爆气泡与请求体）。 */
private const val LONG_MESSAGE_TO_TXT = 500

private enum class ChatKind { USER, ASSISTANT, REASONING, TOOL, TOOL_DONE, STATUS, ERROR, DONE, APK }

private data class ChatMessage(
    val kind: ChatKind,
    val text: String,
    val quote: String? = null,
    val id: Long = System.nanoTime() + kotlin.random.Random.nextLong(0, 1000),
    val ts: Long = System.currentTimeMillis(),
    /** 所属 LLM 轮次；同一轮的思考/正文各自聚合为一条消息，不同轮拆开。历史加载的消息为 -1。 */
    val turn: Int = -1,
    /** 思考卡片累计耗时（毫秒），随思考片段实时更新，结束后固定。仅 REASONING 使用。 */
    val thinkMs: Long = 0L,
    /** 错误类别（仅 ERROR 使用）：认证/额度/UA 等可引导用户去配置。 */
    val errorKind: LlmClient.LlmFailureKind = LlmClient.LlmFailureKind.UNKNOWN,
    /** 本条 USER 消息随附的文件/图片/音频（本地路径快照，随历史持久化、可预览）。 */
    val attachments: List<ChatAttachment> = emptyList(),
    /** APK 卡片数据（仅 ChatKind.APK 使用，不持久化）：apkPath / appName / version / packageName / iconPath / sizeBytes。 */
    val apkInfo: ApkCardInfo? = null,
    // 紧凑工具行（借鉴 dsh-Go ToolRow）字段
    val toolName: String = "",
    val toolArgs: String = "",
    val toolDone: Boolean = true,
    val toolOk: Boolean = true,
    val added: Int = 0,
    val removed: Int = 0,
    val diffText: String = "",
    val summaryText: String = "",
)

private data class QueuedInput(
    val text: String,
    val quote: String?,
    val attachments: List<AiAttachment>,
)

/** 从 Markdown 文本中提取 ``` 围栏代码块正文。 */
private fun extractCodeBlocks(text: String): List<String> {
    val out = mutableListOf<String>()
    val re = Regex("```[^\\n`]*\\n([\\s\\S]*?)```")
    for (m in re.findAll(text)) {
        val body = m.groupValues[1].trimEnd('\n')
        if (body.isNotBlank()) out.add(body)
    }
    return out
}

/**
 * dsh-Go 风格紧凑工具行（约 36dp 单行）：状态符号 + 动作 + 目标 + +增 −删，点击展开 Diff 代码井。
 * 代替旧的「开始一行 JSON + 完成又一行」双行刷屏。
 */
@Composable
private fun CompactToolRow(msg: ChatMessage) {
    var expanded by remember(msg.id) { mutableStateOf(false) }
    val verb = remember(msg.toolName, msg.toolArgs, msg.text) {
        ToolRowModel.describe(msg.toolName, msg.toolArgs, msg.summaryText.ifBlank { msg.text }).verb
    }
    val target = remember(msg.toolName, msg.toolArgs, msg.text) {
        ToolRowModel.describe(msg.toolName, msg.toolArgs, msg.summaryText.ifBlank { msg.text }).target
    }
    val okGreen = Color(0xFF2E7D32)
    val delRed = MaterialTheme.colorScheme.error
    val diffGreenBg = Color(0xFF1B3A2B)
    val diffRedBg = Color(0xFF432228)

    Column(modifier = Modifier.fillMaxWidth().padding(start = 34.dp, end = 2.dp)) {
        Surface(
            shape = roundedShape(10.dp),
            color = if (expanded) MaterialTheme.colorScheme.surfaceContainerHigh
                    else MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp)
                .clip(roundedShape(10.dp))
                .clickable(enabled = msg.toolDone) { expanded = !expanded },
        ) {
            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        !msg.toolDone -> "▸"
                        msg.toolOk -> "✓"
                        else -> "!"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        !msg.toolDone -> MaterialTheme.colorScheme.primary
                        msg.toolOk -> okGreen
                        else -> delRed
                    },
                )
                Spacer(Modifier.width(7.dp))
                Text(verb, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface)
                if (target.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text("· $target", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
                Spacer(Modifier.weight(1f))
                if (msg.added > 0 || msg.removed > 0) {
                    if (msg.added > 0) Text("+" + msg.added,
                        style = MaterialTheme.typography.labelSmall, color = okGreen)
                    if (msg.removed > 0) {
                        Spacer(Modifier.width(5.dp))
                        Text("−${msg.removed}", style = MaterialTheme.typography.labelSmall, color = delRed)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                if (msg.toolDone) {
                    Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
                        Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (expanded && msg.toolDone) {
            Surface(modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
                shape = roundedShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                val diff = msg.diffText
                if (diff.isNotBlank()) {
                    SelectionContainer {
                        Column(modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                            .padding(vertical = 6.dp)) {
                            diff.lines().forEach { line ->
                                val bg = when {
                                    line.startsWith("+ ") -> diffGreenBg
                                    line.startsWith("- ") -> diffRedBg
                                    else -> Color.Transparent
                                }
                                val fg = when {
                                    line.startsWith("+ ") -> Color(0xFF7CE0A3)
                                    line.startsWith("- ") -> Color(0xFFFF9B9B)
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Text(line, style = MaterialTheme.typography.labelSmall,
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    color = if (bg != Color.Transparent) fg else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp, vertical = 1.dp))
                            }
                        }
                    }
                } else {
                    Text(
                        msg.summaryText.ifBlank { msg.text.ifBlank { msg.toolArgs.take(400) } },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

private data class ApkCardInfo(
    val apkPath: String,
    val appName: String,
    val version: String,
    val packageName: String,
    val iconPath: String,
    val sizeBytes: Long,
)

/**
 * 构造一条消息的可引用文本。修复两个问题：
 * - 图片/音频/文件消息：CLAUDE/Gemini 里纯附件消息的 text 可能是引导语，正文为空，
 *   引用时把附件名编进引用（"图片：xx.jpg"），二次引用才不会丢失图片上下文；
 * - 二次引用：消息自身带 quote 时，把原引用一并保留（"「原引用」\n正文"）。
 * 历史加载的消息（turn=-1）同样走这里，字段都已持久化，故历史消息引用也可用。
 */
private fun quoteOf(msg: ChatMessage): String {
    val parts = mutableListOf<String>()
    msg.quote?.takeIf { it.isNotBlank() }?.let { parts += it }
    val body = msg.text.trim().replace(Regex("\\s+"), " ")
    if (body.isNotEmpty()) parts += body
    val attNames = msg.attachments.joinToString("、") { a ->
        when (a.kind) {
            AiAttachment.Kind.IMAGE -> "${t("图片")}：${a.name}"
            AiAttachment.Kind.AUDIO -> "${t("音频")}：${a.name}"
            AiAttachment.Kind.FILE -> "${t("文件")}：${a.name}"
        }
    }
    if (attNames.isNotEmpty()) parts += "[${attNames}]"
    return parts.joinToString("\n").take(300)
}

/** 表格转 CSV（含表头；正确转义逗号、引号、换行）。 */
private fun tableToCsv(headers: List<String>, rows: List<List<String>>): String {
    fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
    val sb = StringBuilder()
    sb.appendLine(headers.joinToString(",") { esc(it) })
    rows.forEach { row ->
        sb.appendLine((0 until headers.size).joinToString(",") { i -> esc(row.getOrNull(i) ?: "") })
    }
    return sb.toString()
}

private fun ChatKind.keepInHistory() = when (this) {
    ChatKind.USER, ChatKind.ASSISTANT, ChatKind.REASONING, ChatKind.TOOL,
    ChatKind.TOOL_DONE, ChatKind.ERROR -> true
    else -> false
}

private fun ChatKind.toHistory() = when (this) {
    ChatKind.USER -> ChatHistory.Kind.USER
    ChatKind.ASSISTANT -> ChatHistory.Kind.ASSISTANT
    ChatKind.REASONING -> ChatHistory.Kind.REASONING
    ChatKind.TOOL -> ChatHistory.Kind.TOOL
    ChatKind.TOOL_DONE -> ChatHistory.Kind.TOOL_DONE
    else -> ChatHistory.Kind.ERROR
}

private fun ChatHistory.Kind.fromHistory() = when (this) {
    ChatHistory.Kind.USER -> ChatKind.USER
    ChatHistory.Kind.ASSISTANT -> ChatKind.ASSISTANT
    ChatHistory.Kind.REASONING -> ChatKind.REASONING
    ChatHistory.Kind.TOOL -> ChatKind.TOOL
    ChatHistory.Kind.TOOL_DONE -> ChatKind.TOOL_DONE
    ChatHistory.Kind.ERROR -> ChatKind.ERROR
}

/**
 * 输入框待发送附件的 chip：图片直接显示缩略图（base64 解码、采样），可多张；
 * 音频/文件显示图标 chip。点击整块即移除该附件。
 */
@Composable
private fun PendingAttachmentChip(attachment: AiAttachment, onRemove: () -> Unit) {
    if (attachment.kind == AiAttachment.Kind.IMAGE) {
        val thumb = remember(attachment.base64) {
            runCatching {
                val bytes = android.util.Base64.decode(attachment.base64, android.util.Base64.NO_WRAP)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
                    val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 160)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }
            }.getOrNull()
        }
        Box(modifier = Modifier.size(64.dp).clip(roundedShape(8.dp))) {
            if (thumb != null) {
                Image(thumb, contentDescription = attachment.name, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp))
            } else {
                Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    Alignment.Center) {
                    Icon(Icons.Filled.Image, null, Modifier.size(24.dp))
                }
            }
            // 右上角移除按钮
            Icon(Icons.Filled.Close, t("移除附件"),
                modifier = Modifier.align(Alignment.TopEnd).size(20.dp)
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f), CircleShape)
                    .clip(CircleShape).clickable(onClick = onRemove).padding(2.dp),
                tint = Color.White)
        }
    } else {
        FilterChip(
            selected = true,
            onClick = onRemove,
            leadingIcon = {
                Icon(
                    if (attachment.kind == AiAttachment.Kind.AUDIO) Icons.Filled.AudioFile
                    else Icons.Filled.AttachFile, null, Modifier.size(16.dp),
                )
            },
            label = { Text(attachment.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(Icons.Filled.Close, t("移除附件"), Modifier.size(14.dp)) },
        )
    }
}

/**
 * 已发送附件的可点击预览：图片显示缩略图，音频显示带播放图标的条，文件显示图标 chip。
 * 点击统一交给 [onClick] 打开全屏卡片。
 */
@Composable
private fun AttachmentPreviewChip(
    attachment: ChatAttachment,
    isUser: Boolean,
    onClick: () -> Unit,
) {
    val chipBg = if (isUser) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.15f)
    else MaterialTheme.colorScheme.surfaceContainerHighest
    val chipFg = if (isUser) MaterialTheme.colorScheme.onPrimary
    else MaterialTheme.colorScheme.onSurfaceVariant

    if (attachment.kind == AiAttachment.Kind.IMAGE) {
        // 缩略图：采样解码，限制最大边 240px 防 OOM；解码失败降级为图标 chip。
        val thumb = remember(attachment.path) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(attachment.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
                    val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 240)
                    BitmapFactory.decodeFile(
                        attachment.path,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )?.asImageBitmap()
                }
            }.getOrNull()
        }
        Surface(shape = roundedShape(8.dp), color = chipBg, onClick = onClick) {
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = attachment.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 96.dp, height = 72.dp).clip(roundedShape(8.dp)),
                )
            } else {
                Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Image, null, Modifier.size(15.dp), tint = chipFg)
                    Spacer(Modifier.width(4.dp))
                    Text(attachment.name, style = MaterialTheme.typography.labelSmall,
                        color = chipFg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    } else {
        Surface(shape = roundedShape(8.dp), color = chipBg, onClick = onClick) {
            Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (attachment.kind) {
                        AiAttachment.Kind.AUDIO -> Icons.Filled.AudioFile
                        else -> Icons.Filled.AttachFile
                    },
                    contentDescription = null, modifier = Modifier.size(15.dp), tint = chipFg,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    attachment.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = chipFg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 140.dp),
                )
                if (attachment.kind == AiAttachment.Kind.AUDIO) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Filled.PlayArrow, t("播放"), Modifier.size(14.dp), tint = chipFg)
                }
            }
        }
    }
}

/** 单条消息气泡。 */
@Composable
private fun ChatBubble(
    msg: ChatMessage,
    isStreaming: Boolean = false,
    fontSizeScale: Float = 1f,
    thinkCardAlpha: Float = 0.5f,
    onQuote: (ChatMessage) -> Unit = {},
    onDelete: (ChatMessage) -> Unit = {},
    onCopy: (String) -> Unit = {},
    onLinkClick: (String) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenAttachment: (ChatAttachment) -> Unit = {},
    onReply: (ChatMessage) -> Unit = {},
    onTableFullscreen: ((List<String>, List<List<String>>) -> Unit)? = null,
    onTableDownload: ((List<String>, List<List<String>>) -> Unit)? = null,
    onOpenFullText: (ChatMessage) -> Unit = {},
    onInsertCode: ((String) -> Unit)? = null,
) {
    when (msg.kind) {
        ChatKind.STATUS -> {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                ThinkingDots()
                Spacer(Modifier.width(8.dp))
                Text(msg.text, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ChatKind.REASONING -> {
            var expanded by remember { mutableStateOf(false) }
            val cardColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = thinkCardAlpha)
            val onCard = MaterialTheme.colorScheme.onTertiaryContainer
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp)
                    // 整卡都是点击热区（折叠/展开态都能点）：此前展开态只绑在标题行，
                    // 手指落在正文区或卡片留白上就没反应。正文区通过 pointerInput 只消费
                    // 「点击」用于选中文字/点链接，纵向滚动仍交给内层，不误触折叠。
                    .clickable(onClickLabel = if (expanded) t("折叠思考") else t("展开思考")) {
                        expanded = !expanded
                    },
                shape = roundedShape(12.dp),
                color = cardColor,
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    // 标题行也是整卡热区的一部分，无需单独 clickable（整卡已绑定，避免双触发）。
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp)) {
                        Icon(Icons.Filled.AutoAwesome, null, Modifier.size(15.dp), tint = onCard)
                        Spacer(Modifier.width(6.dp))
                        Text(t("思考过程"), style = MaterialTheme.typography.labelLarge, color = onCard)
                        Spacer(Modifier.width(6.dp))
                        Text(formatClock(msg.ts), style = MaterialTheme.typography.labelSmall,
                            color = onCard.copy(alpha = 0.7f))
                        // 累计思考时长：流式时实时跳动，结束后固定。
                        if (msg.thinkMs > 0) {
                            Spacer(Modifier.width(6.dp))
                            Text("· ${formatDuration(msg.thinkMs)}", style = MaterialTheme.typography.labelSmall,
                                color = onCard.copy(alpha = 0.85f))
                        }
                        Spacer(Modifier.weight(1f))
                        if (isStreaming) { StreamingCaret(); Spacer(Modifier.width(6.dp)) }
                        val rotation by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (expanded) 180f else 0f, label = "expandArrow")
                        Icon(Icons.Filled.KeyboardArrowDown, null,
                            Modifier.size(18.dp).graphicsLayer { rotationZ = rotation }, tint = onCard)
                    }
                    // 懒加载：折叠时完全不组合 MarkdownText，避免历史消息里海量思考
                    // 在打开面板/滚动时全部解析渲染（性能主因之一）。展开才解析。
                    if (expanded) {
                        AnimatedVisibility(visible = true) {
                            SelectionContainer {
                                val fadePx = 22.dp
                                Box(
                                    modifier = Modifier.padding(top = 8.dp)
                                        .heightIn(max = 320.dp)
                                        // 用绘制层叠加上下渐隐，不拦截子内容的纵向滚动与文字选择。
                                        .drawWithContent {
                                            drawContent()
                                            val fh = fadePx.toPx()
                                            val h = size.height
                                            if (h > fh * 2) {
                                                drawRect(
                                                    brush = Brush.verticalGradient(
                                                        listOf(cardColor, Color.Transparent),
                                                        startY = 0f, endY = fh,
                                                    ),
                                                    topLeft = Offset.Zero,
                                                    size = Size(size.width, fh),
                                                )
                                                drawRect(
                                                    brush = Brush.verticalGradient(
                                                        listOf(Color.Transparent, cardColor),
                                                        startY = h - fh, endY = h,
                                                    ),
                                                    topLeft = Offset(0f, h - fh),
                                                    size = Size(size.width, fh),
                                                )
                                            }
                                        }
                                ) {
                                    MarkdownText(msg.text, fontSizeScale = fontSizeScale * 0.85f,
                                        color = onCard, onLinkClick = onLinkClick,
                                        modifier = Modifier.verticalScroll(rememberScrollState())
                                            // 正文区消费点击：选文字/点链接时不冒泡到整卡的折叠切换。
                                            .pointerInput(Unit) { detectTapGestures {} })
                                }
                            }
                        }
                    }
                }
            }
        }
        ChatKind.TOOL, ChatKind.TOOL_DONE -> {
            CompactToolRow(msg)
        }
        ChatKind.APK -> {
            val info = msg.apkInfo
            if (info != null) {
                ApkResultCard(info = info)
            }
        }
        ChatKind.DONE -> {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.Center) {
                Surface(shape = roundedShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(msg.text, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
        ChatKind.ERROR -> {
            val actionable = msg.errorKind in setOf(
                LlmClient.LlmFailureKind.INVALID_CREDENTIAL,
                LlmClient.LlmFailureKind.QUOTA,
                LlmClient.LlmFailureKind.RESPONSE_REFUSAL,
            )
            Surface(modifier = Modifier.fillMaxWidth(), shape = roundedShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(msg.text, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer)
                    if (actionable) {
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = onOpenSettings) {
                            Text(t("去配置"), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        ChatKind.USER, ChatKind.ASSISTANT -> {
            val isUser = msg.kind == ChatKind.USER
            var showActions by remember { mutableStateOf(false) }
            Row(modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start) {
                Row(verticalAlignment = Alignment.Top) {
                    if (!isUser) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(28.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.AutoAwesome, null, Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Column(modifier = Modifier.widthIn(max = 620.dp)) {
                        Surface(
                            shape = RoundedCornerShape(
                                topStart = 16.dp, topEnd = 16.dp,
                                bottomStart = if (isUser) 16.dp else 4.dp,
                                bottomEnd = if (isUser) 4.dp else 16.dp,
                            ),
                            color = if (isUser) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.pointerInput(Unit) {
                                detectTapGestures(onLongPress = { showActions = !showActions })
                            },
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                                // 引用来源
                                msg.quote?.let { q ->
                                    Row(modifier = Modifier.padding(bottom = 6.dp)) {
                                        Surface(shape = roundedShape(6.dp),
                                            color = if (isUser) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.15f)
                                            else MaterialTheme.colorScheme.surfaceContainerHighest) {
                                            Text(q, style = MaterialTheme.typography.labelSmall,
                                                color = if (isUser) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                }
                                // 随附文件：图片显示可点击缩略图，音频显示可点击播放条，点击打开全屏预览。
                                if (msg.attachments.isNotEmpty()) {
                                    FlowRow(
                                        modifier = Modifier.padding(bottom = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        msg.attachments.forEach { a ->
                                            AttachmentPreviewChip(
                                                attachment = a,
                                                isUser = isUser,
                                                onClick = { onOpenAttachment(a) },
                                            )
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Box(modifier = Modifier.weight(1f, fill = false)) {
                                        SelectionContainer {
                                            // 流式时不截断（否则光标追不上）；生成完的超长消息在气泡里显示摘要，
                                            // 点操作条的「全文」图标打开全屏阅读完整内容。
                                            val displayText = if (!isStreaming && msg.text.length > LONG_TEXT_LIMIT)
                                                msg.text.take(LONG_TEXT_LIMIT) + "\n…（点「全文」查看完整内容）"
                                            else msg.text
                                            if (isUser) {
                                                Text(displayText, style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onPrimary)
                                            } else {
                                                MarkdownText(displayText, fontSizeScale = fontSizeScale,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    onLinkClick = onLinkClick,
                                                    onTableFullscreen = onTableFullscreen,
                                                    onTableDownload = onTableDownload)
                                            }
                                        }
                                    }
                                    if (isStreaming && !isUser) {
                                        Spacer(Modifier.width(3.dp))
                                        StreamingCaret()
                                    }
                                }
                            }
                        }
                        // AI 代码块一键插回编辑器光标处
                        if (!isUser && !isStreaming && onInsertCode != null) {
                            val blocks = remember(msg.text) { extractCodeBlocks(msg.text) }
                            if (blocks.isNotEmpty()) {
                                FlowRow(modifier = Modifier.padding(top = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    blocks.take(4).forEachIndexed { i, code ->
                                        Surface(shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            modifier = Modifier.height(32.dp).clip(RoundedCornerShape(50))
                                                .clickable { onInsertCode(code) }) {
                                            Row(modifier = Modifier.padding(horizontal = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.Edit, null, Modifier.size(13.dp),
                                                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                                Spacer(Modifier.width(4.dp))
                                                Text(if (blocks.size == 1) t("插入到编辑器光标处") else t("插入代码片段 ${i + 1}"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // 引用 / 回复常驻显示：不再依赖长按手势（气泡内的 SelectionContainer /
                        // MarkdownText 会吞掉长按，导致「无法引用/回复」）。复制/删除仍可长按展开。
                        Row(modifier = Modifier.padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onQuote(msg); showActions = false },
                                modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.FormatQuote, t("引用"), Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onReply(msg); showActions = false },
                                modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Filled.Reply, t("回复"), Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // 长文本：常驻「全文」入口，点开全屏阅读。
                            if (msg.text.length > LONG_TEXT_LIMIT) {
                                IconButton(onClick = { onOpenFullText(msg) },
                                    modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Filled.UnfoldMore, t("查看完整"), Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            AnimatedVisibility(visible = showActions) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(onClick = { onCopy(msg.text); showActions = false },
                                        modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.ContentCopy, t("复制"), Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { onDelete(msg); showActions = false },
                                        modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Delete, t("删除"), Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                    if (isUser) {
                        Spacer(Modifier.width(6.dp))
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.size(28.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Person, null, Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** M3 Expressive 思考占位：三个错峰脉冲圆点。 */
@Composable
private fun ThinkingDots() {
    val reduced = reduceMotion(LocalContext.current)
    val transition = rememberInfiniteTransition(label = "thinking")
    // Reduce Motion 时 target 固定为初值：三个点静态显示不同透明度，仍表达"思考中"但不循环
    val dots = listOf(
        transition.animateFloat(0.3f, if (reduced) 0.3f else 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "dot0"),
        transition.animateFloat(0.6f, if (reduced) 0.6f else 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "dot1"),
        transition.animateFloat(0.9f, if (reduced) 0.9f else 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), "dot2"),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        dots.forEach { alpha ->
            Box(modifier = Modifier.size(6.dp).graphicsLayer { this.alpha = alpha.value }
                .clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
    }
}

/** 流式输出光标。 */
@Composable
private fun StreamingCaret() {
    val reduced = reduceMotion(LocalContext.current)
    val transition = rememberInfiniteTransition(label = "caret")
    // Reduce Motion 时光标保持常亮（静态），仍标示流式位置但不闪烁
    val alpha by transition.animateFloat(1f, if (reduced) 1f else 0f, infiniteRepeatable(tween(500), RepeatMode.Reverse), "caretAlpha")
    Box(modifier = Modifier.size(width = 2.dp, height = 15.dp).graphicsLayer { this.alpha = alpha }
        .clip(roundedShape(1.dp)).background(MaterialTheme.colorScheme.primary))
}

/** AI 打包成功后的游戏卡片：显示图标/名称/版本/大小，提供安装与分享。 */
@Composable
private fun ApkResultCard(info: ApkCardInfo) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val onError: (String) -> Unit = { messenger.show(it, MessageTone.ERROR, duration = SnackbarDuration.Long) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = roundedShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp,
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // 游戏图标（有则显示，无则用默认 Android 图标）
            val iconBitmap = remember(info.iconPath) {
                if (info.iconPath.isNotBlank()) runCatching { BitmapFactory.decodeFile(info.iconPath) }.getOrNull()
                else null
            }
            Surface(shape = roundedShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(52.dp)) {
                if (iconBitmap != null) {
                    Image(bitmap = iconBitmap.asImageBitmap(), contentDescription = null,
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Android, null, Modifier.size(30.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(info.appName, style = MaterialTheme.typography.titleSmall, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text("v${info.version}" + if (info.sizeBytes > 0) " · ${info.sizeBytes / 1024 / 1024} MB" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                // 包名
                if (info.packageName.isNotBlank()) {
                    Text(info.packageName, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // 仅当确实有 APK 文件时才显示安装/分享按钮。
                if (info.apkPath.isNotBlank() && java.io.File(info.apkPath).exists()) {
                    Row(modifier = Modifier.padding(top = 6.dp)) {
                        Surface(shape = roundedShape(8.dp), color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { aiInstallApk(context, info.apkPath, onError) }) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.InstallMobile, null, Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text(t("安装"), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(shape = roundedShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clickable { aiShareApk(context, info.apkPath, onError) }) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Share, null, Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Spacer(Modifier.width(4.dp))
                                Text(t("分享"), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                } else {
                    Text(t("尚未打包 · 说「打包游戏」即可生成安装包"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

private fun aiApkUri(context: Context, path: String) =
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", java.io.File(path))

private fun aiInstallApk(context: Context, path: String, onError: (String) -> Unit) {
    com.renpy.mobile.installer.SilentInstaller.installApk(context, path, onError)
}

private fun aiShareApk(context: Context, path: String, onError: (String) -> Unit) {
    try {
        val uri = aiApkUri(context, path)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, t("分享 APK")))
    } catch (e: Exception) {
        onError("${t("分享失败")}：${e.message}")
    }
}
