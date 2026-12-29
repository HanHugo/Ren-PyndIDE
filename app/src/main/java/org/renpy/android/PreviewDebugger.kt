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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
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
import com.renpy.mobile.ui.AppPalette
import com.renpy.mobile.ui.DebuggerPrefs
import com.renpy.mobile.ui.theme.paletteColorScheme
import org.libsdl.app.SDLActivity
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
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
    val collapseIconPath: String = DebuggerPrefs.getCollapseIconPath(activity)
    val panelSizeOrdinal: Int = DebuggerPrefs.getPanelSizeOrdinal(activity)

    // ── 跟随主 App 的 M3E 配色 / 深浅色 / 动效设置 ──
    val appThemeMode: Int = DebuggerPrefs.getThemeModeOrdinal(activity)     // 0 跟随系统 1 浅 2 深
    val appPalette: Int = DebuggerPrefs.getPaletteOrdinal(activity)         // AppPalette.ordinal
    val appMotionLevel: Int = DebuggerPrefs.getMotionLevelOrdinal(activity)
    val appMotionSpeed: Int = DebuggerPrefs.getMotionSpeedOrdinal(activity)

    // ── 界面刷新率 / 掉帧诊断（主线程 vsync，诚实标注，非游戏渲染帧率）──
    var refresh by mutableFloatStateOf(0f)
        private set
    var jank by mutableIntStateOf(0)
        private set
    var worstFrameMs by mutableFloatStateOf(0f)
        private set

    // ── UI 状态（Compose 观察）──
    var logTick by mutableLongStateOf(0L)
        private set

    private var vsyncLastNs = 0L
    private var vsyncFrames = 0
    private var vsyncWindowStartNs = 0L
    private var jankAccum = 0
    private var worstFrameNs = 0L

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
        // 主线程 vsync 回调统计：界面刷新率 + 掉帧 + 最差帧间隔。
        // 注意：这是 :game 进程主线程的刷新率，不是 Ren'Py 游戏渲染帧率，
        // 仅用于诊断界面卡顿（游戏阻塞主线程时这里会明显掉），不冒充游戏 FPS。
        val choreographer = android.view.Choreographer.getInstance()
        choreographer.postFrameCallback(object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (vsyncWindowStartNs == 0L) {
                    vsyncWindowStartNs = frameTimeNanos
                    vsyncLastNs = frameTimeNanos
                } else {
                    val gap = frameTimeNanos - vsyncLastNs
                    if (gap > worstFrameNs) worstFrameNs = gap
                    // 超过 20ms 视为一次掉帧（60Hz 下正常应约 16.7ms）
                    if (gap > 20_000_000L) jankAccum++
                    vsyncLastNs = frameTimeNanos
                }
                vsyncFrames++
                val window = frameTimeNanos - vsyncWindowStartNs
                if (window >= 1_000_000_000L) {
                    refresh = vsyncFrames * 1_000_000_000f / window
                    jank = jankAccum
                    worstFrameMs = worstFrameNs / 1_000_000f
                    vsyncFrames = 0
                    jankAccum = 0
                    worstFrameNs = 0L
                    vsyncWindowStartNs = frameTimeNanos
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
                MaterialTheme(colorScheme = debuggerColorScheme(this@PreviewDebugger)) {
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
        // 用 AlarmManager 由 system_server 代管重启请求：即便本进程立刻自杀，重启意图也不会丢。
        // 非精确 set() 延迟 350ms 投递无需 SCHEDULE_EXACT_ALARM 权限；若投递失败回退同步 startActivity。
        val scheduled = runCatching {
            val am = activity.getSystemService(android.content.Context.ALARM_SERVICE) as android.app.AlarmManager
            val pi = android.app.PendingIntent.getActivity(
                activity, 4101, next,
                android.app.PendingIntent.FLAG_CANCEL_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            am.set(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 350L, pi)
            true
        }.getOrDefault(false)
        if (!scheduled) runCatching { activity.startActivity(next) }
        try { activity.finish() } catch (_: Throwable) {}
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
        val out = File(project, "game/debug_out.txt")
        return try {
            // 先删上一次结果，防止「读取结果」读到陈旧输出
            if (out.exists()) out.delete()
            val tmp = File(project, "game/debug_cmd.txt.tmp")
            FileWriter(tmp, false).use { it.write(expr) }
            tmp.renameTo(cmd)
            logger.log("I", "RenPyPreview", "控制台命令已写入: $expr")
            "已提交: $expr\n结果写入 game/debug_out.txt，点「读取结果」查看。"
        } catch (e: Throwable) { "写入命令失败: ${e.message}" }
    }

    suspend fun runConsoleAwait(expr: String, timeoutMs: Long = 6000L): String {
        if (expr.isBlank()) return "请输入要执行的表达式"
        val startMsg = runConsole(expr)
        if (startMsg.startsWith("写入命令失败")) return startMsg
        val project = intent?.getStringExtra("project_path") ?: return "未找到项目路径"
        val out = File(project, "game/debug_out.txt")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(200)
            if (out.isFile && out.length() > 0L) {
                kotlinx.coroutines.delay(60)
                return try { out.readText(Charsets.UTF_8) } catch (e: Throwable) { "读取失败: ${e.message}" }
            }
        }
        return "（${timeoutMs / 1000} 秒内未收到返回。请确认预览已开启调试器控制台，且调试钩子 debug_console.rpy 已编译生效；也可稍后手动点「读取结果」。）"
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

// 调试器独立配色（当「跟软件用同一套配色」关闭时使用）：与主 App 品牌靛蓝紫一致。
// 关键：所有组件颜色一律走 MaterialTheme.colorScheme.*，不再写死 DbgXxx 常量，
// 这样切换配色/深浅色时整个面板才会真的跟着变。
private val StandaloneLight = com.renpy.mobile.ui.theme.LightColors
private val StandaloneDark = com.renpy.mobile.ui.theme.DarkColors

/**
 * 真正的配色方案：从 :game 进程共享 SP 读主 App 的配色/深浅色/动态取色设置，
 * 重建与主界面同一套 M3E ColorScheme。followTheme 关闭时退回独立固定品牌配色。
 */
@Composable
private fun debuggerColorScheme(dbg: PreviewDebugger): androidx.compose.material3.ColorScheme {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (!dbg.followTheme) {
        return if (isDark(dbg, context)) StandaloneDark else StandaloneLight
    }
    val dark = isDark(dbg, context)
    val palette = AppPalette.entries.getOrElse(dbg.appPalette) { AppPalette.INDIGO }
    return when {
        palette == AppPalette.DYNAMIC && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> paletteColorScheme(palette, dark)
    }
}

/** themeMode：0 跟随系统 / 1 浅色 / 2 深色。 */
private fun isDark(dbg: PreviewDebugger, context: android.content.Context): Boolean = when (dbg.appThemeMode) {
    2 -> true
    1 -> false
    else -> {
        val uiMode = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        uiMode == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
}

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
    val marginPx = with(density) { 10.dp.toPx().roundToInt() }
    val maxFabX = with(density) { (screenW - fabSize).toPx().roundToInt() }
    val maxFabY = with(density) { (screenH - fabSize).toPx().roundToInt() }
    val screenMidPx = maxFabX / 2
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // ── 动效档位：跟随主 App 的动效设置（0 跟随系统 1 完整 2 减少；速度 0 快 1 标准 2 慢）──
    val reduceMotion = when (dbg.appMotionLevel) {
        2 -> true
        1 -> false
        else -> try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
            ) == 0f
        } catch (_: Throwable) { false }
    }
    // 弹簧刚度按速度档：快=高刚度、标准=中、慢=低；减少动效时用 snap（无动画）
    val snapSpec = spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh)
    val bounceSpec = if (reduceMotion) snapSpec else when (dbg.appMotionSpeed) {
        0 -> spring<Float>(Spring.DampingRatioMediumBouncy, Spring.StiffnessHigh)
        2 -> spring<Float>(Spring.DampingRatioLowBouncy, Spring.StiffnessVeryLow)
        else -> spring<Float>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)
    }

    // 悬浮球位置：Animatable 承载 X/Y，拖动 snapTo、松手 animateTo 弹簧贴边（单位 px）
    val startX = maxFabX - marginPx
    val startY = with(density) { 56.dp.toPx().roundToInt() }
    val fabX = remember { Animatable(startX.toFloat()) }
    val fabY = remember { Animatable(startY.toFloat()) }
    var panelShown by remember { mutableStateOf(false) }
    var dimmed by remember { mutableStateOf(false) }
    var interacting by remember { mutableLongStateOf(0L) }

    // 贴边目标 X：靠近左半屏贴左、右半屏贴右；Y 约束在可视范围
    fun snapTargetX(x: Float): Float = if (x < screenMidPx) marginPx.toFloat() else (maxFabX - marginPx).toFloat()

    // 悬浮球透明度：闲置半透明动画，触摸恢复
    val dimAnim = remember { Animatable(1f) }
    LaunchedEffect(dimmed) {
        dimAnim.animateTo(if (dimmed) 0.35f else 1f, snapSpec)
    }

    // 闲置自动贴边 + 半透明（面板打开时不隐藏）——用弹簧滑动而非瞬移
    LaunchedEffect(interacting, panelShown) {
        if (dbg.idleHideMs > 0 && !panelShown) {
            kotlinx.coroutines.delay(dbg.idleHideMs)
            fabX.animateTo(snapTargetX(fabX.value), bounceSpec)
            dimmed = true
        }
    }


    // 根 Box 不设置任何 clickable/pointerInput → 空白区域事件穿透到游戏
    Box(Modifier.fillMaxSize()) {
        // ── 悬浮球：无呼吸、无光环；自定义图标时图片铺满球本身，不套娃 ──
        val customBmp = remember(dbg.iconPath) {
            if (dbg.iconPath.isNotEmpty()) try {
                android.graphics.BitmapFactory.decodeFile(dbg.iconPath)?.asImageBitmap()
            } catch (_: Throwable) { null } else null
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(fabX.value.roundToInt(), fabY.value.roundToInt()) }
                .size(fabSize)
                .alpha(dimAnim.value)
                .clip(CircleShape)
                .background(if (customBmp != null) Color.Transparent else MaterialTheme.colorScheme.primary)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { dimmed = false; interacting = System.currentTimeMillis() },
                        onDrag = { change, amount ->
                            change.consume()
                            // 拖动即时跟手：snapTo，不做动画
                            coroutineScope.launch {
                                fabX.snapTo((fabX.value + amount.x).coerceIn(0f, maxFabX.toFloat()))
                                fabY.snapTo((fabY.value + amount.y).coerceIn(0f, maxFabY.toFloat()))
                            }
                            interacting = System.currentTimeMillis()
                        },
                        onDragEnd = {
                            // 松手弹簧滑到边缘，不再瞬移；Y 也夹回可视区
                            coroutineScope.launch {
                                fabX.animateTo(snapTargetX(fabX.value), bounceSpec)
                                fabY.animateTo(fabY.value.coerceIn(0f, maxFabY.toFloat()), bounceSpec)
                            }
                            interacting = System.currentTimeMillis()
                        },
                    )
                }
                .clickable {
                    // 点悬浮球切换：开→关、关→开
                    dimmed = false
                    interacting = System.currentTimeMillis()
                    panelShown = !panelShown
                },
            contentAlignment = Alignment.Center,
        ) {
            if (customBmp != null) {
                // 图片已是自动裁好的正方形，铺满球本身；不额外套圆/方框
                Image(
                    bitmap = customBmp,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = when (dbg.fabIconOrdinal) { 1 -> ">_"; 2 -> "★"; 3 -> "●"; else -> "✦" },
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = (20 * dbg.fontFactor).sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // ── 面板：屏幕居中 + 稳定尺寸；进出动效跟随 App 动效设置 ──
        val panelSpring = if (reduceMotion) spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh)
                          else spring<Float>(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)
        AnimatedVisibility(
            visible = panelShown,
            enter = fadeIn(panelSpring) + scaleIn(panelSpring, initialScale = 0.88f),
            exit = fadeOut(panelSpring) + scaleOut(panelSpring, targetScale = 0.92f),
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
    // 面板尺寸按「面板大小」档位：偏小 / 标准 / 超大；不再强制正方形。
    // 横屏下屏幕高度是短边，标准档让高度尽量占满，宽度取一个舒适上限；绝不超屏。
    val availW = (screenW - 24.dp).coerceAtLeast(240.dp)
    val availH = (screenH - 24.dp).coerceAtLeast(220.dp)
    val (capW, capH) = when (dbg.panelSizeOrdinal) {
        0 -> 460.dp to 380.dp      // 偏小
        2 -> 900.dp to 720.dp      // 超大
        else -> 680.dp to 560.dp   // 标准
    }
    val panelW = minOf(capW, availW)
    val panelH = minOf(capH, availH)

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

    // 背景 alpha 现在真正生效：把用户设的百分比作用到面板底色。
    val bgAlphaFrac = (dbg.bgAlpha / 100f).coerceIn(0.2f, 1f)
    val panelBg = when (dbg.panelBgOrdinal) {
        0 -> MaterialTheme.colorScheme.surface.copy(alpha = bgAlphaFrac)
        2 -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = (bgAlphaFrac * 0.6f).coerceIn(0.2f, 1f))
        else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = bgAlphaFrac)
    }

    Surface(
        modifier = Modifier
            .size(panelW, panelH)
            .clickable(interactionSource = null, indication = null) { /* 拦截，避免点到游戏 */ },
        shape = RoundedCornerShape(18.dp),
        color = panelBg,
        tonalElevation = 2.dp,
        shadowElevation = 12.dp,
    ) {
        // 自定义背景图真正生效：解码 bgPath 铺在面板最底层，上面再叠内容。
        Box(Modifier.fillMaxSize()) {
        val customBg = remember(dbg.bgPath) {
            if (dbg.bgPath.isNotEmpty()) try {
                android.graphics.BitmapFactory.decodeFile(dbg.bgPath)?.asImageBitmap()
            } catch (_: Throwable) { null } else null
        }
        if (customBg != null) {
            Image(
                bitmap = customBg,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().alpha(bgAlphaFrac),
            )
        }

        // 无顶栏：左可滚动分类栏 + 右内容区
        Row(Modifier.fillMaxSize()) {
            // 左：可滚动分类栏（Navigation Rail 风格，尺寸压缩）
            Column(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top,
            ) {
                Spacer(Modifier.height(5.dp))
                // 顶部：收起面板按钮（默认软件图标，可自定义）；图片直接铺满按钮，不套娃
                val custom = dbg.collapseIconPath
                val collapseBmp = remember(custom) {
                    if (custom.isNotEmpty()) try {
                        android.graphics.BitmapFactory.decodeFile(custom)?.asImageBitmap()
                    } catch (_: Throwable) { null } else null
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onClose() },
                    contentAlignment = Alignment.Center,
                ) {
                    if (collapseBmp != null) {
                        Image(bitmap = collapseBmp, contentDescription = "收起面板",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize())
                    } else {
                        Image(
                            painter = painterResource(com.renpy.mobile.R.mipmap.ic_launcher),
                            contentDescription = "收起面板",
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(5.dp))
                TABS.forEachIndexed { idx, item ->
                    val selected = tab == idx
                    val indicator = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(indicator)
                            .clickable { tab = idx }
                            .padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(item.glyph, fontSize = (16 * dbg.fontFactor).sp, color = fg, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(1.dp))
                        Text(item.label, fontSize = (9 * dbg.fontFactor).sp, color = fg)
                    }
                }
                Spacer(Modifier.height(5.dp))
            }

            // 右：内容区（固定权重，随 tab 切换，带淡入淡出）
            Box(Modifier.fillMaxSize().weight(1f)) {
                androidx.compose.animation.Crossfade(targetState = tab, label = "dbg-tab") { t ->
                    when (t) {
                        0 -> LogPane(dbg, logVersion, logFilter) { logFilter = it; logVersion++ }
                        1 -> DiagPane(dbg)
                        2 -> PerfPane(dbg)
                        3 -> ControlPane(dbg)
                        4 -> ConsolePane(dbg)
                    }
                }
            }
        }
        } // ← 自定义背景 Box 结束
    }
}

@Composable
private fun PaneHeader(title: String, subtitle: String? = null) {
    Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    if (subtitle != null) {
        Spacer(Modifier.height(1.dp))
        Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(6.dp))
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
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        PaneHeader("实时日志")
        Row {
            listOf("全部", "信息", "警告", "错误").forEachIndexed { idx, name ->
                val on = filter == idx
                Text(
                    name,
                    fontSize = (11 * dbg.fontFactor).sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable { onFilter(idx) }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
                Spacer(Modifier.width(5.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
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
                        fontSize = (11 * dbg.fontFactor).sp,
                        color = MaterialTheme.colorScheme.onSurface,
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
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        PaneHeader("环境诊断", "实时读取预览进程真实配置")
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp)) {
                Text(text, fontFamily = FontFamily.Monospace, fontSize = (11 * dbg.fontFactor).sp, color = MaterialTheme.colorScheme.onSurface)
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        PaneHeader("性能监视", "刷新率为主线程 vsync，非游戏渲染帧率")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primaryContainer)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                String.format(Locale.US, "%.0f", dbg.refresh),
                fontSize = (30 * dbg.fontFactor).sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Text("界面刷新/秒", fontSize = (12 * dbg.fontFactor).sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
                Text("主线程 vsync，仅供参考", fontSize = (9 * dbg.fontFactor).sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricCard("掉帧/秒", dbg.jank.toString(), MaterialTheme.colorScheme.errorContainer,
                MaterialTheme.colorScheme.onErrorContainer, dbg, Modifier.weight(1f))
            MetricCard("最差帧", String.format(Locale.US, "%.0f ms", dbg.worstFrameMs),
                MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, dbg, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Text(perf, fontFamily = FontFamily.Monospace, fontSize = (11 * dbg.fontFactor).sp,
            color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun MetricCard(label: String, value: String, bg: Color, fg: Color, dbg: PreviewDebugger, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(value, fontSize = (16 * dbg.fontFactor).sp, fontWeight = FontWeight.Bold, color = fg)
        Text(label, fontSize = (10 * dbg.fontFactor).sp, color = fg)
    }
}

@Composable
private fun ControlPane(dbg: PreviewDebugger) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        PaneHeader("运行控制")
        if (dbg.onScreenshot) {
            OutlinedButton(onClick = { dbg.screenshot() }, modifier = Modifier.fillMaxWidth()) {
                Text("截图（保存到日志目录）")
            }
        }
        if (dbg.onControl) {
            Button(onClick = { dbg.restart(false) }, modifier = Modifier.fillMaxWidth()) { Text("重启预览") }
            var confirmClearSaves by remember { mutableStateOf(false) }
            Button(
                onClick = { confirmClearSaves = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("清档并重启") }
            if (confirmClearSaves) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmClearSaves = false },
                    title = { Text("清空所有本地存档并重启？") },
                    text = { Text("此操作会直接物理删除本项目 saves 目录下的全部存档，无法恢复。确定继续吗？") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                confirmClearSaves = false
                                dbg.restart(true)
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) { Text("永久删除并重启") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmClearSaves = false }) { Text("取消") }
                    },
                )
            }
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
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        PaneHeader("Ren'Py 控制台")
        androidx.compose.material3.OutlinedTextField(
            value = expr,
            onValueChange = { expr = it },
            placeholder = { Text("表达式，如 renpy.get_screen('say')", fontSize = (11 * dbg.fontFactor).sp) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = (11 * dbg.fontFactor).sp),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cs = androidx.compose.runtime.rememberCoroutineScope()
            Button(onClick = {
                cs.launch { result = "执行中…" ; result = dbg.runConsoleAwait(expr) }
            }) { Text("执行") }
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
            Text(result, fontFamily = FontFamily.Monospace, fontSize = (11 * dbg.fontFactor).sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
