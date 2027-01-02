package com.renpy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.renpy.mobile.core.project.EditorSearchEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.renpy.mobile.ui.theme.JetBrainsMono
import com.renpy.mobile.ui.theme.SyntaxDark
import com.renpy.mobile.ui.theme.SyntaxLight
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

const val EDITOR_MIN_FONT_SP = 6f
const val EDITOR_MAX_FONT_SP = 72f
const val EDITOR_DEFAULT_FONT_SP = 13f
/** 分块加载：每块行数。超过该文件行数的文件不会一次性读入内存。 */
const val EDITOR_CHUNK_LINES = 500

/**
 * 代码编辑区（真实可编辑 + 可缩放，性能版）：
 * - 行号合并为单个多行 Text，宽度按当前字号精确测量，永不换行 / 溢出；
 * - 语法高亮结果按 (code, darkTheme) 缓存，缩放不重新扫描全文；
 * - 单指拖动在 Initial 阶段接管，任意落点（含空白 / 行号区）都能滑动；
 * - 双指捏合缩放字号（6–72sp）。
 * - 文本选择菜单用 TextFieldValue + TextLayoutResult 自己算局部坐标，
 *   不依赖系统 TextToolbar 的全局 rect（新版 Compose 坐标系不一致会跑偏）。
 */
/** 编辑器外部命令：打开查找、打开跳行、直接跳到指定行（带唯一 id 保证同一动作可重复触发）。 */
data class EditorExternalCommand(val id: Long, val kind: Kind, val line: Int = 0) {
    enum class Kind { OPEN_FIND, OPEN_GOTO, JUMP_TO_LINE }
}

@Composable
fun CodeEditor(
    code: String,
    onCodeChange: (String) -> Unit,
    darkTheme: Boolean,
    fontSizeSp: Float,
    onFontSizeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** 文件总行数（分块模式）；<=0 表示全文已加载。 */
    totalLines: Int = -1,
    /** 当前已加载行数；<=0 表示全文已加载。 */
    loadedLines: Int = -1,
    /** 是否正在加载下一块（底部显示进度）。 */
    loadingMore: Boolean = false,
    /** 滚动接近底部时请求加载下一块。 */
    onLoadMore: () -> Unit = {},
    /** 待插入的外部代码片段；非空时插入到光标处，随后回调 onInsertConsumed。 */
    pendingInsert: String? = null,
    onInsertConsumed: () -> Unit = {},
    filePath: String = "",
    externalCommand: EditorExternalCommand? = null,
    onExternalCommandConsumed: () -> Unit = {},
) {
    val syntaxPalette = com.renpy.mobile.ui.theme.LocalSyntaxPalette.current
    val gutterColor = syntaxPalette?.gutter ?: if (darkTheme) SyntaxDark.gutter else SyntaxLight.gutter
    val plainColor = syntaxPalette?.plain ?: if (darkTheme) SyntaxDark.plain else SyntaxLight.plain
    val density = LocalDensity.current
    val clipboard = LocalClipboardManager.current

    // 用 TextFieldValue 掌握选区（String 重载拿不到 selection）
    var fieldValue by remember { mutableStateOf(TextFieldValue(code)) }
    // 外部 code 变化（切标签 / 保存回写 / 分块加载）时在「组合阶段」同步文本。
    // 关键一：判断用 fieldValue.text != code——打字时两者相等，不会重建 TextFieldValue，
    //         从而不打断中文输入法组合；只有外部文本真的不同（切文件等）才同步。
    // 关键二：必须在组合期间同步，不能再用 LaunchedEffect 异步同步。
    //         否则切换文件会出现一帧「code 已是新文件、fieldValue 还是旧文件」的中间态，
    //         高亮的 TransformedText 与 BasicTextField 的 value 长度不一致，
    //         Compose 用 OffsetMapping.Identity 定位光标时越界 → 打开其他文件直接闪退。
    if (fieldValue.text != code) {
        val safeStart = fieldValue.selection.start.coerceIn(0, code.length)
        val safeEnd = fieldValue.selection.end.coerceIn(0, code.length)
        fieldValue = TextFieldValue(code, TextRange(safeStart, safeEnd))
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    // 屏蔽系统原生选择菜单
    val emptyToolbar = remember { EmptyTextToolbar() }

    // 根 Box 与 BasicTextField 各自的窗口坐标，用于把选区局部矩形换算到根 Box
    var rootWindowOrigin by remember { mutableStateOf(Offset.Zero) }
    var fieldWindowOrigin by remember { mutableStateOf(Offset.Zero) }

    val lineHeightSp = fontSizeSp * 1.62f
    // 行号必须基于实际显示的文本，否则切文件中间态会因行数不一致而错位/越界
    val lineCount = remember(fieldValue.text) { fieldValue.text.count { it == '\n' } + 1 }
    val vertScroll = rememberScrollState()
    val horizScroll = rememberScrollState()
    // 捏合过程只做 GPU 图层缩放（零文字重排），松手时一次性提交字号
    var pinchScale by remember { mutableFloatStateOf(1f) }

    // 分块加载：滚动接近底部时请求下一块。用 rememberUpdatedState 避免捕获旧回调。
    val liveHasMore by rememberUpdatedState(totalLines > loadedLines && loadedLines > 0)
    val liveLoadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(Unit) {
        snapshotFlow { vertScroll.value }.collect { pos ->
            val max = vertScroll.maxValue
            if (liveHasMore && max > 0 && pos >= max - 400f) liveLoadMore()
        }
    }

    // pointerInput 的 lambda 捕获实时值，避免"回弹/卡住"
    val liveFont by rememberUpdatedState(fontSizeSp)
    val liveOnChange by rememberUpdatedState(onFontSizeChange)
    val liveSelecting by rememberUpdatedState(
        fieldValue.selection.start != fieldValue.selection.end,
    )

    // 高亮结果缓存：必须基于 fieldValue.text（实际喂给 BasicTextField 的文本），
    // 保证 TransformedText 与原文本永远等长，避免 OffsetMapping.Identity 在切文件时越界崩溃。
    // 只在文本或主题变化时重新扫描，缩放不触发。
    val isLargeBuffer = fieldValue.text.length > 60_000
    val highlighted by produceState<AnnotatedString>(
        initialValue = AnnotatedString(fieldValue.text),
        fieldValue.text, darkTheme, syntaxPalette, isLargeBuffer,
    ) {
        val snapshot = fieldValue.text
        if (isLargeBuffer) {
            // 大缓冲：防抖 120ms + 后台线程跑正则高亮，打字主线程零扫描；未高亮帧用等长纯文本保证光标映射安全
            delay(120)
            val computed = withContext(Dispatchers.Default) {
                SyntaxHighlight.highlight(snapshot, darkTheme, currentLine = 0, override = syntaxPalette)
            }
            if (snapshot == fieldValue.text) value = computed
        } else {
            value = SyntaxHighlight.highlight(snapshot, darkTheme, currentLine = 0, override = syntaxPalette)
        }
    }
    // 等长硬保证：异步高亮尚未追上新文本的那一帧，立即回退为当前文本等长纯高亮，
    // 杜绝 BasicTextField 的 value 与 TransformedText 长度不一致触发 OffsetMapping 越界。
    val safeHighlighted = if (highlighted.length == fieldValue.text.length) highlighted
        else AnnotatedString(fieldValue.text)
    val syntaxTransformation = remember(safeHighlighted) {
        VisualTransformation { TransformedText(safeHighlighted, OffsetMapping.Identity) }
    }

    val textStyle = remember(fontSizeSp, lineHeightSp, plainColor) {
        TextStyle(
            fontFamily = JetBrainsMono,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            color = plainColor,
        )
    }

    // 行号：单个多行 Text，右对齐，禁止换行；宽度按字号估算并留余量
    val lineNumbers = remember(lineCount) {
        (1..lineCount).joinToString("\n") { it.toString() }
    }
    val digits = lineCount.toString().length.coerceAtLeast(2)
    // 等宽字体单字符约 0.6em，乘 0.72 留余量；左右各 12dp padding
    val gutterWidth = (digits * 0.60f * fontSizeSp + 10f).dp.coerceAtLeast(26.dp)

    fun updateText(newValue: TextFieldValue) {
        fieldValue = newValue
        if (newValue.text != code) onCodeChange(newValue.text)
    }

    val scope = rememberCoroutineScope()

    // ── 查找 / 替换 / 跳行真实状态（按文件隔离） ──
    var searchVisible by remember(filePath) { mutableStateOf(false) }
    var query by remember(filePath) { mutableStateOf("") }
    var replacement by remember(filePath) { mutableStateOf("") }
    var caseSensitive by remember(filePath) { mutableStateOf(false) }
    var wholeWord by remember(filePath) { mutableStateOf(false) }
    var showReplaceRow by remember(filePath) { mutableStateOf(false) }
    var activeMatchIndex by remember { mutableStateOf(-1) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var goToVisible by remember { mutableStateOf(false) }
    var lineInput by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }

    val matches = remember(fieldValue.text, query, caseSensitive, wholeWord) {
        EditorSearchEngine.findAll(fieldValue.text, query, caseSensitive, wholeWord)
    }

    fun jumpToRange(start: Int, end: Int) {
        val text = fieldValue.text
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        updateText(TextFieldValue(text, TextRange(s, e)))
        val lineIdx = text.substring(0, s).count { it == '\n' }
        val targetY = (lineIdx * lineHeightSp * density.density - 90f).toInt().coerceAtLeast(0)
        scope.launch { vertScroll.scrollTo(targetY) }
    }

    fun goToLineNumber(n: Int) {
        val (s, e) = EditorSearchEngine.lineSelectionRange(fieldValue.text, n)
        jumpToRange(s, e)
    }

    fun nextMatch() {
        if (matches.isEmpty()) return
        val idx = EditorSearchEngine.nextMatchIndex(matches, fieldValue.selection.end)
        activeMatchIndex = idx
        jumpToRange(matches[idx].start, matches[idx].end)
    }

    fun prevMatch() {
        if (matches.isEmpty()) return
        val idx = EditorSearchEngine.prevMatchIndex(matches, fieldValue.selection.start)
        activeMatchIndex = idx
        jumpToRange(matches[idx].start, matches[idx].end)
    }

    fun replaceCurrentAction() {
        if (query.isEmpty() || matches.isEmpty()) return
        val sel = fieldValue.selection
        val currentIdx = matches.indexOfFirst { it.start == sel.start && it.end == sel.end }
        val target = if (currentIdx >= 0) matches[currentIdx] else {
            val nextIdx = EditorSearchEngine.nextMatchIndex(matches, sel.end)
            matches[nextIdx]
        }
        val out = EditorSearchEngine.replaceCurrentAndFindNext(
            fieldValue.text, target, replacement, query, caseSensitive, wholeWord,
        )
        updateText(TextFieldValue(out.newText, TextRange(out.nextStart, out.nextEnd)))
        feedback = t("已替换 1 处，剩余 {0} 处", (out.newText.let { EditorSearchEngine.findAll(it, query, caseSensitive, wholeWord).size } - 1).coerceAtLeast(0))
    }

    fun replaceAllAction() {
        if (query.isEmpty()) return
        val (newText, count) = EditorSearchEngine.replaceAll(fieldValue.text, query, replacement, caseSensitive, wholeWord)
        if (count > 0) updateText(TextFieldValue(newText, TextRange(0)))
        feedback = t("已全部替换 {0} 处", count)
    }

    // 输入查询实时跳到光标附近第一个匹配（只跟随查询参数变化，不在编辑代码时乱跳）
    LaunchedEffect(query, caseSensitive, wholeWord, filePath) {
        if (query.isNotEmpty() && matches.isNotEmpty()) {
            val idx = EditorSearchEngine.nextMatchIndex(matches, fieldValue.selection.start)
            activeMatchIndex = idx
            val m = matches[idx]
            jumpToRange(m.start, m.end)
        } else {
            activeMatchIndex = -1
        }
    }

    LaunchedEffect(searchVisible) {
        if (searchVisible) {
            delay(80L)
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(externalCommand?.id) {
        val cmd = externalCommand ?: return@LaunchedEffect
        when (cmd.kind) {
            EditorExternalCommand.Kind.OPEN_FIND -> { goToVisible = false; searchVisible = true }
            EditorExternalCommand.Kind.OPEN_GOTO -> { searchVisible = false; goToVisible = true }
            EditorExternalCommand.Kind.JUMP_TO_LINE -> goToLineNumber(cmd.line)
        }
        onExternalCommandConsumed()
    }

    // ── 选区矩形（相对根 Box 的局部坐标），用于定位自绘菜单 ──
    val selectionRect: Rect? = remember(
        fieldValue.selection, layoutResult, fieldWindowOrigin, rootWindowOrigin, fontSizeSp,
    ) {
        val sel = fieldValue.selection
        val lr = layoutResult
        if (sel.start == sel.end || lr == null) {
            null
        } else {
            runCatching {
                val s = min(sel.start, sel.end)
                val e = max(sel.start, sel.end) - 1
                val first = lr.getBoundingBox(s.coerceIn(0, lr.layoutInput.text.length - 1))
                val last = lr.getBoundingBox(e.coerceIn(0, lr.layoutInput.text.length - 1))
                val leftPx = min(first.left, last.left)
                val rightPx = max(first.right, last.right)
                val topPx = min(first.top, last.top)
                val bottomPx = max(first.bottom, last.bottom)
                // BasicTextField 相对根 Box 的偏移 + 其 12dp 内边距
                val offsetX = fieldWindowOrigin.x - rootWindowOrigin.x + with(density) { 12.dp.toPx() }
                val offsetY = fieldWindowOrigin.y - rootWindowOrigin.y + with(density) { 8.dp.toPx() }
                Rect(
                    left = leftPx + offsetX,
                    top = topPx + offsetY,
                    right = rightPx + offsetX,
                    bottom = bottomPx + offsetY,
                )
            }.getOrNull()
        }
    }

    fun copySelection() {
        val sel = fieldValue.selection
        if (sel.start != sel.end) {
            clipboard.setText(
                AnnotatedString(fieldValue.text.substring(min(sel.start, sel.end), max(sel.start, sel.end))),
            )
        }
    }

    fun cutSelection() {
        val sel = fieldValue.selection
        if (sel.start != sel.end) {
            val s = min(sel.start, sel.end)
            val e = max(sel.start, sel.end)
            clipboard.setText(AnnotatedString(fieldValue.text.substring(s, e)))
            updateText(TextFieldValue(fieldValue.text.removeRange(s, e), TextRange(s)))
        }
    }

    fun pasteClipboard() {
        val pasted = clipboard.getText()?.text ?: return
        val sel = fieldValue.selection
        val s = min(sel.start, sel.end)
        val e = max(sel.start, sel.end)
        val newText = fieldValue.text.substring(0, s) + pasted + fieldValue.text.substring(e)
        updateText(TextFieldValue(newText, TextRange(s + pasted.length)))
    }

    /** 把插件片段插入到当前光标（替换选区），光标停在插入内容末尾。 */
    fun insertSnippet(text: String) {
        val sel = fieldValue.selection
        val s = min(sel.start, sel.end)
        val e = max(sel.start, sel.end)
        val newText = fieldValue.text.substring(0, s) + text + fieldValue.text.substring(e)
        updateText(TextFieldValue(newText, TextRange(s + text.length)))
    }

    // 插件「插入片段」事件：非空即插入，插入后通知父层清空，避免重复插入
    LaunchedEffect(pendingInsert) {
        if (!pendingInsert.isNullOrEmpty()) {
            insertSnippet(pendingInsert)
            onInsertConsumed()
        }
    }

    fun selectAll() {
        fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
    }

    Column(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        if (searchVisible) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 3.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it; feedback = null },
                            modifier = Modifier.weight(1f).focusRequester(searchFocusRequester),
                            placeholder = { Text(t("查找脚本内容")) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { nextMatch() }),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when {
                                query.isEmpty() -> ""
                                matches.isEmpty() -> t("无结果")
                                activeMatchIndex in matches.indices -> "${activeMatchIndex + 1}/${matches.size}"
                                else -> "${matches.size}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        TextButton(onClick = { searchVisible = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(t("关闭"))
                        }
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(selected = caseSensitive, onClick = { caseSensitive = !caseSensitive }, label = { Text(t("区分大小写")) })
                        FilterChip(selected = wholeWord, onClick = { wholeWord = !wholeWord }, label = { Text(t("全词匹配")) })
                        FilterChip(selected = showReplaceRow, onClick = { showReplaceRow = !showReplaceRow }, label = { Text(t("替换")) })
                        TextButton(onClick = { prevMatch() }, enabled = matches.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(t("上一个"))
                        }
                        TextButton(onClick = { nextMatch() }, enabled = matches.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(t("下一个"))
                        }
                    }
                    if (showReplaceRow) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = replacement,
                                onValueChange = { replacement = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text(t("替换为")) },
                                singleLine = true,
                            )
                            TextButton(onClick = { replaceCurrentAction() }, enabled = matches.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(t("替换当前"))
                            }
                            TextButton(onClick = { replaceAllAction() }, enabled = matches.isNotEmpty(), modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(t("全部替换"))
                            }
                        }
                    }
                    if (feedback != null) {
                        Text(feedback!!, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        CompositionLocalProvider(
            // 旧路径：TextFieldValue 重载的 BasicTextField 仍走 LocalTextToolbar
            LocalTextToolbar provides emptyToolbar,
            // 新路径：Compose 1.10+/BOM 2026 的系统文本菜单走这两个新 Local
            LocalTextContextMenuToolbarProvider provides NoOpTextContextMenuProvider,
            LocalTextContextMenuDropdownProvider provides NoOpTextContextMenuProvider,
        ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .clipToBounds()
                .onGloballyPositioned { rootWindowOrigin = it.positionInRoot() }
                // ── 统一手势：单指拖动 → 手动驱动滚动；双指 → 捏合缩放 ──
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        var prevDist: Float? = null
                        var pinchStartDist = 0f
                        var pinchBaseFont = liveFont
                        var dragId: Long? = null
                        var downPos = Offset.Zero
                        var lastPos = Offset.Zero
                        var dragging = false
                        val touchSlop = 8f

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val active = event.changes.filter { it.pressed }

                            if (active.size >= 2) {
                                dragging = false
                                dragId = null
                                val a = active[0].position
                                val b = active[1].position
                                val dist = hypot(a.x - b.x, a.y - b.y)
                                if (prevDist == null) {
                                    pinchStartDist = dist
                                    pinchBaseFont = liveFont
                                }
                                if (pinchStartDist > 0f) {
                                    val minS = EDITOR_MIN_FONT_SP / pinchBaseFont
                                    val maxS = EDITOR_MAX_FONT_SP / pinchBaseFont
                                    val nextScale = (dist / pinchStartDist).coerceIn(minS, maxS)
                                    if (abs(nextScale - pinchScale) > 0.001f) pinchScale = nextScale
                                }
                                prevDist = dist
                                active.forEach { it.consume() }
                            } else if (active.size == 1) {
                                prevDist = null
                                val p = active[0]
                                // 选区激活时放行给 BasicTextField（拖选区手柄 / 光标）
                                if (liveSelecting) {
                                    dragId = null
                                    dragging = false
                                } else if (dragId == null) {
                                    dragId = p.id.value
                                    downPos = p.position
                                    lastPos = p.position
                                    dragging = false
                                } else if (dragId == p.id.value) {
                                    val moved = hypot(
                                        p.position.x - downPos.x,
                                        p.position.y - downPos.y,
                                    )
                                    if (!dragging && moved > touchSlop) dragging = true
                                    if (dragging) {
                                        val dx = p.position.x - lastPos.x
                                        val dy = p.position.y - lastPos.y
                                        vertScroll.dispatchRawDelta(-dy)
                                        horizScroll.dispatchRawDelta(-dx)
                                        p.consume()
                                    }
                                    lastPos = p.position
                                }
                            } else {
                                prevDist = null
                                dragId = null
                                dragging = false
                            }
                            // 手指松开（从捏合退出）：一次性提交对齐到 0.5sp 的字号，避免逐事件重排卡顿
                            if (active.size < 2 && pinchScale != 1f) {
                                val committed = (pinchBaseFont * pinchScale).coerceIn(
                                    EDITOR_MIN_FONT_SP, EDITOR_MAX_FONT_SP,
                                )
                                val snapped = (kotlin.math.round(committed * 2f) / 2f).coerceIn(
                                    EDITOR_MIN_FONT_SP, EDITOR_MAX_FONT_SP,
                                )
                                pinchScale = 1f
                                pinchStartDist = 0f
                                if (abs(snapped - liveFont) >= 0.1f) liveOnChange(snapped)
                            }
                        }
                    }
                },
        ) {
            // ── 滚动内容：行号文字与代码正文一起滚动，天然对齐 ──
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = pinchScale
                        scaleY = pinchScale
                    }
                    .verticalScroll(vertScroll),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    var codeBodyHeightPx by remember { mutableStateOf(0) }
                    // ── 可编辑代码正文：横向可滚入左侧行号栏下方 ──
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = { updateText(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(horizScroll)
                            .onGloballyPositioned { fieldWindowOrigin = it.positionInRoot() }
                            .onSizeChanged { codeBodyHeightPx = it.height }
                            .padding(start = gutterWidth + 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                        onTextLayout = { layoutResult = it },
                        textStyle = textStyle,
                        visualTransformation = syntaxTransformation,
                        maxLines = Int.MAX_VALUE,
                    )
                    val codeBg = MaterialTheme.colorScheme.surface
                    // 紧贴代码（未横向滚动）时行号栏与代码区同色融为一体；
                    // 横向滚动让行号栏与代码脱离紧贴时，变为半透明并带投影浮在代码上
                    val gutterFloat by animateFloatAsState(
                        targetValue = if (horizScroll.value > 0) 1f else 0f,
                        animationSpec = tween(150),
                        label = "gutterFloat",
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .zIndex(1f)
                            .width(gutterWidth)
                            .height(with(density) { if (codeBodyHeightPx > 0) codeBodyHeightPx.toDp() else 400.dp })
                            .shadow((8f * gutterFloat).dp, clip = false)
                            .background(codeBg.copy(alpha = 1f - 0.22f * gutterFloat)),
                    )
                    Text(
                        text = lineNumbers,
                        fontFamily = JetBrainsMono,
                        fontSize = fontSizeSp.sp,
                        lineHeight = lineHeightSp.sp,
                        color = gutterColor,
                        textAlign = TextAlign.End,
                        maxLines = lineCount,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .zIndex(2f)
                            .width(gutterWidth)
                            .padding(start = 3.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    )
                }

                // ── 分块加载状态：底部提示已加载进度 / 加载中 ──
                if (totalLines > 0 && (loadingMore || totalLines > loadedLines)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        if (loadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            if (loadingMore) t("正在加载更多行…")
                            else "已加载 $loadedLines / $totalLines 行 · 继续下滑加载",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ── 自绘文本选择菜单：浮在选中文本附近，替换系统原生菜单 ──
            // BoxWithConstraints 拿到与根 Box 相同的尺寸，供菜单做边界夹取，
            // 保证菜单既不压住选中文本，也不溢出屏幕左右/底部。
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                CustomSelectionMenu(
                    anchorRect = selectionRect,
                    containerSize = IntSize(constraints.maxWidth, constraints.maxHeight),
                    onCopy = { copySelection(); fieldValue = fieldValue.copy(selection = TextRange(fieldValue.selection.end)) },
                    onCut = { cutSelection() },
                    onPaste = { pasteClipboard() },
                    onSelectAll = { selectAll() },
                )
            }
        }
        }

        if (goToVisible) {
            AlertDialog(
                onDismissRequest = { goToVisible = false },
                title = { Text(t("跳转到行")) },
                text = {
                    OutlinedTextField(
                        value = lineInput,
                        onValueChange = { s -> lineInput = s.filter { it.isDigit() }.take(8) },
                        label = { Text(t("输入行号（共 {0} 行）", lineCount)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = { goToVisible = false; goToLineNumber(lineInput.toIntOrNull() ?: 1) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(t("跳转")) }
                },
                dismissButton = {
                    TextButton(onClick = { goToVisible = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("取消")) }
                },
            )
        }
    }
}

