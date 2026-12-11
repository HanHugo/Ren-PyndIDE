package org.renpy.android

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Debug
import android.view.PixelCopy
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.renpy.mobile.ui.DebuggerPrefs
import org.libsdl.app.SDLActivity
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 预览进程调试器宿主（数据 + 动作层）。UI 由同文件的 Compose 函数绘制。
 *
 * 尺寸稳定性：面板尺寸完全由 Composable 依据 LocalConfiguration 的 dp 值计算，
 * 并做 min(上限, 屏幕-边距) 双重约束 + 屏幕居中；不依赖 View 测量时机，也不随
 * sensorLandscape 旋转失效——旋转后配置变化触发重组，尺寸自动重算，永不超屏/截断。
 *
 * 以透明 ComposeView 叠加在 SDL Surface 之上；根 Box 与空白区不消费触摸，事件穿透到游戏。
 */
class PreviewDebugger(private val activity: Activity, private val logger: PreviewLogger) {

    // ── 子开关（Intent extra）──
    private val intent = activity.intent
    val onLogcat: Boolean = intent == null || intent.getBooleanExtra("dbg_logcat", true)
    val onDiag: Boolean = intent == null || intent.getBooleanExtra("dbg_diag", true)
    val onPerf: Boolean = intent == null || intent.getBooleanExtra("dbg_perf", true)
    val onConsole: Boolean = intent == null || intent.getBooleanExtra("dbg_console", true)
    val onControl: Boolean = intent == null || intent.getBooleanExtra("dbg_control", true)
    val onScreenshot: Boolean = intent == null || intent.getBooleanExtra("dbg_screenshot", true)

    // ── 外观偏好（:game 进程从共享 SP 读取）──
    val fabSizeDp: Int = DebuggerPrefs.getFabSizeDp(activity)
    val idleHideMs: Long = DebuggerPrefs.getIdleHideMs(activity)
    val fontFactor: Float = DebuggerPrefs.getFontFactor(activity)
    val panelBgOrdinal: Int = DebuggerPrefs.getPanelBgOrdinal(activity)
    val bgAlpha: Int = DebuggerPrefs.getBgAlpha(activity)
    val followTheme: Boolean = DebuggerPrefs.isFollowTheme(activity)
    val iconPath: String = DebuggerPrefs.getIconPath(activity)
    val bgPath: String = DebuggerPrefs.getBgPath(activity)
    val fabIconOrdinal: Int = DebuggerPrefs.getFabIconOrdinal(activity)

    // ── UI 状态（Compose 观察）──
    var fps by mutableFloatStateOf(0f)
        private set
    var logTick by mutableLongStateOf(0L)
        private set

    private var fpsLast = 0L
    private var fpsFrames = 0

    // ── Compose 生命周期宿主 ──
    // SDLActivity 不是 ComponentActivity，view tree 里没有 LifecycleOwner，
    // ComposeView.onAttachedToWindow 会因找不到 ViewTreeLifecycleOwner 直接抛异常闪退。
    // 这里手动提供三个 Owner，并在挂载后把生命周期推进到 RESUMED。
    private val lifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun handle(event: Lifecycle.Event) = registry.handleLifecycleEvent(event)
    }

    private val savedStateOwner = object : SavedStateRegistryOwner {
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = lifecycleOwner.lifecycle
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
        fun restore() = controller.performRestore(null)
    }

    private val viewModelStoreOwner = object : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }

    init {
        val choreographer = android.view.Choreographer.getInstance()
        choreographer.postFrameCallback(object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                fpsFrames++
                if (fpsLast == 0L) fpsLast = frameTimeNanos
                if (frameTimeNanos - fpsLast >= 1_000_000_000L) {
                    fps = fpsFrames * 1_000_000_000f / (frameTimeNanos - fpsLast)
                    fpsFrames = 0
                    fpsLast = frameTimeNanos
                }
                choreographer.postFrameCallback(this)
            }
        })
    }

    /** 叠加到 Activity 根视图。空白区域不消费触摸，事件穿透到游戏 Surface。 */
    fun attach() {
        // 先把生命周期推进到 CREATED 之前完成 savedState 恢复，再设到 view tree，
        // 最后推进到 RESUMED —— Compose 的 LaunchedEffect/动画依赖生命周期处于 STARTED 以上。
        savedStateOwner.restore()
        lifecycleOwner.handle(Lifecycle.Event.ON_CREATE)

        val cv = ComposeView(activity).apply {
            // 关键：非 ComponentActivity 必须手动提供这三个 Owner，否则 onAttachedToWindow 崩溃
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(savedStateOwner)
            setViewTreeViewModelStoreOwner(viewModelStoreOwner)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            setContent {
                MaterialTheme(colorScheme = debuggerColorScheme()) {
                    DebuggerRoot(this@PreviewDebugger)
                }
            }
        }
        activity.addContentView(cv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // 挂载完成后推进到 STARTED/RESUMED，激活 Compose 协程与动画
        lifecycleOwner.handle(Lifecycle.Event.ON_START)
        lifecycleOwner.handle(Lifecycle.Event.ON_RESUME)
    }

    // ── 数据 / 动作（供 Composable 调用）──
    fun snapshotLog(): List<String> = logger.snapshot()

    fun diagText(): String = buildString {
        try {
            val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "?"
            appendLine("ABI: $abi")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            val so = File(activity.applicationInfo.nativeLibraryDir, "librenpython.so")
            appendLine("引擎 so: ${if (so.exists()) "存在" else "缺失"}")
            try {
                appendLine("SDL 版本(native): ${SDLActivity.nativeGetVersion()}")
            } catch (e: Throwable) {
                appendLine("SDL 版本: 读取失败 ${e.message}")
            }
            val project = intent?.getStringExtra("project_path")
            val sdk = intent?.getStringExtra("sdk_path")
            appendLine("项目目录: ${if (exists(project)) "存在" else "缺失"}  $project")
            appendLine("  game/: ${if (exists(project + "/game")) "存在" else "缺失"}")
            appendLine("SDK 目录: ${if (exists(sdk)) "存在" else "缺失"}")
            appendLine("  renpy.py: ${if (exists(sdk + "/renpy.py")) "存在" else "缺失"}")
            appendLine("  main.py: ${if (exists(sdk + "/main.py")) "存在" else "缺失"}")
            appendLine("── 环境变量（native setenv 真实值）──")
            for (k in arrayOf("ANDROID_PRIVATE", "ANDROID_PUBLIC", "ANDROID_ARGUMENT",
                "PYTHONHOME", "PYTHONPATH", "RENPY_PLATFORM")) {
                val v = PythonSDLActivity.env(k)
                appendLine("$k = ${v ?: "(尚未设置)"}")
            }
            appendLine("── 日志 ──")
            appendLine("结构化日志: ${if (exists(logger.logFile.absolutePath)) "已生成" else "未生成"}")
            appendLine("  外部: ${logger.logFile.absolutePath}")
            appendLine("  内部保底: ${logger.internalLogFile.absolutePath}")
            appendLine("logcat 原始流: ${if (exists(logger.logcatFile.absolutePath)) "已生成" else "未生成"}")
        } catch (e: Throwable) {
            appendLine("诊断异常: ${e.message}")
        }
    }

    fun perfText(): String {
        val heap = Debug.getNativeHeapAllocatedSize() / 1024
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / 1024
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager?
        val mi = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        return "Java 堆: $used KB\nNative 堆: $heap KB\n系统可用: ${mi.availMem / (1024 * 1024)} MB\n低内存: ${mi.lowMemory}"
    }

    fun copyLog() {
        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager?
            cm?.setPrimaryClip(ClipData.newPlainText("preview-log", logger.snapshotText()))
            toast("日志已复制；文件: ${logger.logFile.absolutePath}")
        } catch (e: Throwable) { toast("复制失败: ${e.message}") }
    }

    fun shareLogs() {
        try {
            val send = PreviewLogger.shareIntent(activity)
            if (send == null) { toast("暂无日志文件"); return }
            activity.startActivity(send)
        } catch (e: Throwable) { toast("分享失败: ${e.message}") }
    }

    fun clearLog() { logger.clear(); logTick = System.currentTimeMillis() }

    fun screenshot() {
        val surface = findSurfaceView(activity.findViewById(android.R.id.content))
        if (surface == null || surface.width <= 0) { toast("Surface 尚未就绪"); return }
        val bmp = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                PixelCopy.request(surface, bmp, { result ->
                    if (result == PixelCopy.SUCCESS) saveBitmap(bmp) else toast("截图失败 result=$result")
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            } else toast("截图需 Android 8.0+")
        } catch (e: Throwable) { toast("截图异常: ${e.message}") }
    }

    private fun findSurfaceView(v: android.view.View?): android.view.SurfaceView? {
        if (v is android.view.SurfaceView) return v
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findSurfaceView(v.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun saveBitmap(bmp: Bitmap) {
        try {
            val dir = File(activity.getExternalFilesDir(null), "preview-shots")
            if (!dir.exists()) dir.mkdirs()
            val f = File(dir, "shot-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png")
            val os = java.io.FileOutputStream(f)
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
            os.close()
            logger.log("I", "RenPyPreview", "截图已保存: ${f.absolutePath}")
            toast("截图已保存: ${f.name}")
        } catch (e: Throwable) { toast("保存截图失败: ${e.message}") }
    }

    fun restart(clearSaves: Boolean) {
        if (clearSaves) {
            val project = intent?.getStringExtra("project_path")
            if (project != null) {
                deleteRecursively(File(project, "saves"))
                logger.log("W", "RenPyPreview", "已清空存档目录: $project/saves")
            }
        }
        val next = Intent(activity, activity.javaClass)
        intent?.let { next.putExtras(it) }
        next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        activity.startActivity(next)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun deleteRecursively(f: File) {
        if (!f.exists()) return
        f.listFiles()?.forEach { deleteRecursively(it) }
        f.delete()
    }

    fun exitPreview() {
        try { logger.log("I", "RenPyPreview", "用户从调试器退出预览") } catch (_: Throwable) {}
        activity.finish()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try { android.os.Process.killProcess(android.os.Process.myPid()) } catch (_: Throwable) {}
        }, 250)
    }

    fun runConsole(expr: String): String {
        val project = intent?.getStringExtra("project_path") ?: return "未找到项目路径"
        val cmd = File(project, "game/debug_cmd.txt")
        return try {
            FileWriter(cmd, false).use { it.write(expr) }
            logger.log("I", "RenPyPreview", "控制台命令已写入: $expr")
            "已提交: $expr\n结果写入 game/debug_out.txt，点「读取结果」查看。"
        } catch (e: Throwable) { "写入命令失败: ${e.message}" }
    }

    fun readConsoleOut(): String {
        val project = intent?.getStringExtra("project_path") ?: return "未找到项目路径"
        val out = File(project, "game/debug_out.txt")
        if (!out.exists()) return "（尚无结果，确认 debug_console.rpy 钩子已启用并已重新编译）"
        return try {
            BufferedReader(FileReader(out)).useLines { it.joinToString("\n") }
        } catch (e: Throwable) { "读取失败: ${e.message}" }
    }

    private fun exists(p: String?): Boolean = p != null && File(p).exists()
    private fun toast(s: String) { Toast.makeText(activity, s, Toast.LENGTH_SHORT).show() }
}

// ═══════════════════════════════════════════════════════════════════════════
//  Compose UI —— Material 3 Expressive 亮色
// ═══════════════════════════════════════════════════════════════════════════

private val DbgPrimary = Color(0xFF6750A4)
private val DbgOnPrimary = Color(0xFFFFFFFF)
private val DbgPrimaryContainer = Color(0xFFEADDFF)
private val DbgOnPrimaryContainer = Color(0xFF21005D)
private val DbgSecondary = Color(0xFF625B71)
private val DbgTertiary = Color(0xFF7D5260)
private val DbgError = Color(0xFFB3261E)
private val DbgOnSurface = Color(0xFF1D1B20)
private val DbgOnSurfaceVariant = Color(0xFF49454F)
private val DbgOutlineVariant = Color(0xFFE7E0EC)

@Composable
private fun debuggerColorScheme() = lightColorScheme(
    primary = DbgPrimary,
    onPrimary = DbgOnPrimary,
    primaryContainer = DbgPrimaryContainer,
    onPrimaryContainer = DbgOnPrimaryContainer,
    secondary = DbgSecondary,
    tertiary = DbgTertiary,
    error = DbgError,
    onSurface = DbgOnSurface,
    onSurfaceVariant = DbgOnSurfaceVariant,
)

private data class TabItem(val label: String, val glyph: String)

private val TABS = listOf(
    TabItem("日志", "☰"),
    TabItem("诊断", "ⓘ"),
    TabItem("性能", "↗"),
    TabItem("控制", "⚙"),
    TabItem("控制台", ">_"),
)

@Composable
private fun DebuggerRoot(dbg: PreviewDebugger) {
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    val screenW = cfg.screenWidthDp.dp
    val screenH = cfg.screenHeightDp.dp
    val fabSize = dbg.fabSizeDp.dp
    // 悬浮球 offset 用 px，统一在此转换，避免 dp/px 混用导致位置偏移
    val fabPx = with(density) { fabSize.toPx().roundToInt() }
    val marginPx = with(density) { 8.dp.toPx().roundToInt() }
    val maxFabX = with(density) { (screenW - fabSize).toPx().roundToInt() }
    val maxFabY = with(density) { (screenH - fabSize).toPx().roundToInt() }
    val screenMidPx = maxFabX / 2

    // 悬浮球位置：初始右上角，拖动更新，松手贴边（单位 px）
    var fabX by remember { mutableIntStateOf(maxFabX - marginPx) }
    var fabY by remember { mutableIntStateOf(with(density) { 56.dp.toPx().roundToInt() }) }
    var panelShown by remember { mutableStateOf(false) }
    var dimmed by remember { mutableStateOf(false) }
    var interacting by remember { mutableLongStateOf(0L) }

    // 呼吸动效：循环 spring 缩放（作用在图标，位置不受影响）
    val infinite = rememberInfiniteTransition()
    val breath by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
    )

    // 闲置自动贴边 + 半透明（面板打开时不隐藏）
    LaunchedEffect(interacting, panelShown) {
        if (dbg.idleHideMs > 0 && !panelShown) {
            kotlinx.coroutines.delay(dbg.idleHideMs)
            fabX = if (fabX < screenMidPx) marginPx else maxFabX - marginPx
            dimmed = true
        }
    }

    // 根 Box 不设置任何 clickable/pointerInput → 空白区域事件穿透到游戏
    Box(Modifier.fillMaxSize()) {
        // ── 悬浮球 ──
        Box(
            modifier = Modifier
                .offset { IntOffset(fabX, fabY) }
                .size(fabSize)
                .drawBehind { drawCircle(DbgPrimary.copy(alpha = 0.22f), radius = size.minDimension * 0.72f) }
                .clip(CircleShape)
                .background(DbgPrimary)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { dimmed = false; interacting = System.currentTimeMillis() },
                        onDrag = { change, amount ->
                            change.consume()
                            fabX = (fabX + amount.x.roundToInt()).coerceIn(0, maxFabX)
                            fabY = (fabY + amount.y.roundToInt()).coerceIn(0, maxFabY)
                            interacting = System.currentTimeMillis()
                        },
                        onDragEnd = {
                            fabX = if (fabX < screenMidPx) marginPx else maxFabX - marginPx
                            interacting = System.currentTimeMillis()
                        },
                    )
                }
                .clickable {
                    if (!panelShown) {
                        dimmed = false
                        interacting = System.currentTimeMillis()
                        panelShown = true
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = when (dbg.fabIconOrdinal) { 1 -> ">_"; 2 -> "★"; 3 -> "●"; else -> "✦" },
                color = DbgOnPrimary,
                fontSize = (20 * dbg.fontFactor).sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.size((fabSize.value * breath).dp),
            )
        }

        // ── 面板：屏幕居中 + 稳定尺寸 ──
        AnimatedVisibility(
            visible = panelShown,
            enter = fadeIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)) +
                    scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), initialScale = 0.85f),
            exit = fadeOut(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) +
                   scaleOut(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), targetScale = 0.9f),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                DebuggerPanel(
                    dbg = dbg,
                    screenW = screenW,
                    screenH = screenH,
                    onClose = { panelShown = false; interacting = System.currentTimeMillis() },
                )
            }
        }
    }
}

@Composable
private fun DebuggerPanel(
    dbg: PreviewDebugger,
    screenW: androidx.compose.ui.unit.Dp,
    screenH: androidx.compose.ui.unit.Dp,
    onClose: () -> Unit,
) {
    // 尺寸：始终 = min(上限, 屏幕-边距)，绝不超屏、不随内容变形；
    // 旋转后 LocalConfiguration 变化触发重组，尺寸自动重算。下限只在空间足够时才生效。
    val availW = (screenW - 32.dp).coerceAtLeast(200.dp)
    val availH = (screenH - 32.dp).coerceAtLeast(200.dp)
    val panelW = minOf(760.dp, availW)
    val panelH = minOf(560.dp, availH)

    var tab by remember { mutableIntStateOf(0) }
    var logVersion by remember { mutableIntStateOf(0) }
    var logFilter by remember { mutableIntStateOf(0) }

    // 实时日志刷新
    LaunchedEffect(tab, logVersion) {
        while (true) {
            kotlinx.coroutines.delay(500)
            if (tab == 0) logVersion++
        }
    }

    val panelBg = when (dbg.panelBgOrdinal) {
        0 -> MaterialTheme.colorScheme.surface
        2 -> DbgPrimaryContainer.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
    }

    Surface(
        modifier = Modifier
            .size(panelW, panelH)
            .clickable(interactionSource = null, indication = null) { /* 拦截，避免点到游戏 */ },
        shape = RoundedCornerShape(28.dp),
        color = panelBg,
        tonalElevation = 3.dp,
        shadowElevation = 16.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(DbgPrimary))
                Spacer(Modifier.width(10.dp))
                Text(
                    "调试面板",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = DbgOnSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "运行中",
                    fontSize = (11 * dbg.fontFactor).sp,
                    fontWeight = FontWeight.Bold,
                    color = DbgOnPrimaryContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(DbgSecondary)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "退出预览",
                    fontSize = (12 * dbg.fontFactor).sp,
                    fontWeight = FontWeight.Bold,
                    color = DbgError,
                    modifier = Modifier.clickable { dbg.exitPreview() }.padding(6.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "✕",
                    fontSize = (18 * dbg.fontFactor).sp,
                    color = DbgOnSurfaceVariant,
                    modifier = Modifier.clickable { onClose() }.padding(4.dp),
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(DbgOutlineVariant))

            // 主体：左菜单 + 右内容
            Row(Modifier.fillMaxSize()) {
                // 左：分类菜单（Navigation Rail）
                Column(
                    modifier = Modifier
                        .width(92.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top,
                ) {
                    Spacer(Modifier.height(12.dp))
                    TABS.forEachIndexed { idx, item ->
                        val selected = tab == idx
                        val indicator = if (selected) DbgPrimaryContainer else Color.Transparent
                        val fg = if (selected) DbgPrimary else DbgOnSurfaceVariant
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(indicator)
                                .clickable { tab = idx }
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(item.glyph, fontSize = (20 * dbg.fontFactor).sp, color = fg, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(3.dp))
                            Text(item.label, fontSize = (11 * dbg.fontFactor).sp, color = fg)
                        }
                    }
                }

                // 右：内容区（固定权重，随 tab 切换）
                Box(Modifier.fillMaxSize().weight(1f)) {
                    when (tab) {
                        0 -> LogPane(dbg, logVersion, logFilter) { logFilter = it; logVersion++ }
                        1 -> DiagPane(dbg)
                        2 -> PerfPane(dbg)
                        3 -> ControlPane(dbg)
                        4 -> ConsolePane(dbg)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(title: String, subtitle: String? = null) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = DbgOnSurface,
    )
    if (subtitle != null) {
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 12.sp, color = DbgOnSurfaceVariant)
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun LogPane(dbg: PreviewDebugger, version: Int, filter: Int, onFilter: (Int) -> Unit) {
    val lines = remember(version) { dbg.snapshotLog() }
    val filtered = remember(lines, filter) {
        when (filter) {
            1 -> lines.filter { " I " in it || " D " in it || it.contains("信息") }
            2 -> lines.filter { " W " in it || it.contains("警告") }
            3 -> lines.filter { " E " in it || it.contains("错误") }
            else -> lines
        }.takeLast(160)
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        PaneHeader("实时日志")
        Row {
            listOf("全部", "信息", "警告", "错误").forEachIndexed { idx, name ->
                val on = filter == idx
                Text(
                    name,
                    fontSize = (12 * dbg.fontFactor).sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = if (on) DbgOnPrimaryContainer else DbgOnSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (on) DbgPrimaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable { onFilter(idx) }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
                Spacer(Modifier.width(6.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            LazyColumn(
                Modifier.fillMaxSize().padding(10.dp),
                reverseLayout = true,
            ) {
                itemsIndexed(filtered.reversed()) { _, line ->
                    Text(
                        line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = (12 * dbg.fontFactor).sp,
                        color = DbgOnSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { dbg.copyLog() }, modifier = Modifier.weight(1f)) { Text("复制") }
            OutlinedButton(onClick = { dbg.clearLog() }, modifier = Modifier.weight(1f)) { Text("清空") }
            Button(onClick = { dbg.shareLogs() }, modifier = Modifier.weight(1f)) { Text("分享日志") }
        }
    }
}

@Composable
private fun DiagPane(dbg: PreviewDebugger) {
    var text by remember { mutableStateOf(dbg.diagText()) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        PaneHeader("环境诊断", "实时读取预览进程真实配置")
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                Text(text, fontFamily = FontFamily.Monospace, fontSize = (12 * dbg.fontFactor).sp, color = DbgOnSurface)
            }
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton(onClick = { text = dbg.diagText() }) { Text("重新检测") }
    }
}

@Composable
private fun PerfPane(dbg: PreviewDebugger) {
    var perf by remember { mutableStateOf(dbg.perfText()) }
    LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(1000); perf = dbg.perfText() }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        PaneHeader("性能监视")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(DbgPrimaryContainer)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                String.format(Locale.US, "%.0f", dbg.fps),
                fontSize = (44 * dbg.fontFactor).sp,
                fontWeight = FontWeight.Bold,
                color = DbgOnPrimaryContainer,
            )
            Spacer(Modifier.width(10.dp))
            Text("FPS（UI）", fontSize = (13 * dbg.fontFactor).sp, color = DbgOnPrimaryContainer)
        }
        Spacer(Modifier.height(14.dp))
        Text(perf, fontFamily = FontFamily.Monospace, fontSize = (13 * dbg.fontFactor).sp, color = DbgOnSurface)
    }
}

@Composable
private fun ControlPane(dbg: PreviewDebugger) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PaneHeader("运行控制")
        if (dbg.onScreenshot) {
            OutlinedButton(onClick = { dbg.screenshot() }, modifier = Modifier.fillMaxWidth()) {
                Text("截图（保存到日志目录）")
            }
        }
        if (dbg.onControl) {
            Button(onClick = { dbg.restart(false) }, modifier = Modifier.fillMaxWidth()) { Text("重启预览") }
            Button(
                onClick = { dbg.restart(true) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = DbgError),
            ) { Text("清档并重启") }
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(onClick = { dbg.exitPreview() }, modifier = Modifier.fillMaxWidth()) {
                Text("退出预览 · 返回 IDE", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ConsolePane(dbg: PreviewDebugger) {
    var expr by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("（写入 game/debug_cmd.txt，由 debug_console.rpy 钩子读取）") }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        PaneHeader("Ren'Py 控制台")
        androidx.compose.material3.OutlinedTextField(
            value = expr,
            onValueChange = { expr = it },
            placeholder = { Text("表达式，如 renpy.get_screen('say')") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = (13 * dbg.fontFactor).sp),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { result = dbg.runConsole(expr) }) { Text("执行") }
            FilledTonalButton(onClick = { result = dbg.readConsoleOut() }) { Text("读取结果") }
        }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .padding(12.dp),
        ) {
            Text(result, fontFamily = FontFamily.Monospace, fontSize = (12 * dbg.fontFactor).sp, color = DbgOnSurface)
        }
    }
}
