package com.renpy.mobile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.renpy.mobile.installer.Live2dManager
import com.renpy.mobile.model.FileNode
import com.renpy.mobile.ui.AiPreferencesScreen
import com.renpy.mobile.ui.AiProvidersScreen
import com.renpy.mobile.ui.AboutScreen
import com.renpy.mobile.ui.ChannelScreen
import com.renpy.mobile.ui.ContributionScreen
import com.renpy.mobile.ui.LicenseScreen
import com.renpy.mobile.ui.AppearanceScreen
import com.renpy.mobile.ui.DebuggerAppearanceScreen
import com.renpy.mobile.ui.AppPalette
import com.renpy.mobile.ui.BuildScreen
import com.renpy.mobile.ui.CornerStyle
import com.renpy.mobile.ui.EditorFontSize
import com.renpy.mobile.ui.EditorLayout
import com.renpy.mobile.ui.EditorScreen
import com.renpy.mobile.ui.FontSize
import com.renpy.mobile.ui.ManualScreen
import com.renpy.mobile.ui.MotionLevel
import com.renpy.mobile.ui.MotionSpeed
import com.renpy.mobile.ui.NewProjectScreen
import com.renpy.mobile.ui.SetupWizard
import com.renpy.mobile.ui.isSetupComplete
import com.renpy.mobile.ui.SettingsScreen
import com.renpy.mobile.ui.TerminalScreen
import com.renpy.mobile.ui.ThemeMode
import com.renpy.mobile.ui.TranslationPacksScreen
import com.renpy.mobile.ui.WelcomeScreen
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.ui.theme.IdeSnackbarHost
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.RenPyMobileTheme
import com.renpy.mobile.ui.theme.Speed
import com.renpy.mobile.ui.theme.expressiveEffectsSpec
import com.renpy.mobile.ui.theme.expressiveSpatialSpec
import com.renpy.mobile.ui.theme.rememberSnackbarMessenger
import com.renpy.mobile.ui.theme.reduceMotion
import com.renpy.mobile.i18n.t
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.renpy.mobile.ui.IdeGlobalNavBar
import com.renpy.mobile.ui.LocalGlobalPreview
import com.renpy.mobile.ui.LocalReselectTick
import com.renpy.mobile.ui.theme.MessageTone
import androidx.compose.foundation.layout.size

private enum class Stage { SETUP, WELCOME, EXTENSIONS, NEW_PROJECT, EDITOR, SETTINGS, APPEARANCE, DEBUGGER_APPEARANCE, AI_PROVIDERS, AI_PREFERENCES, TERMINAL, MANUAL, BUILD, TRANSLATION_PACKS, ABOUT, ABOUT_LICENSES, ABOUT_CHANNELS, ABOUT_CONTRIBUTION }

private const val PREFS = "renpyndide_prefs"
private const val KEY_THEME = "theme_mode"
private const val KEY_FONT = "font_size"
private const val KEY_PALETTE = "palette"
private const val KEY_LAYOUT = "editor_layout"
private const val KEY_CORNER = "corner_style"
private const val KEY_MOTION_LEVEL = "motion_level"
private const val KEY_MOTION_SPEED = "motion_speed"
private const val KEY_EDITOR_FONT = "editor_font_size"

class MainActivity : ComponentActivity() {
    private val sharedExtImportUri = androidx.compose.runtime.mutableStateOf<android.net.Uri?>(null)
    /**
     * 终极拦截：屏蔽系统为文本选择弹出的浮动 ActionMode（复制/粘贴/全选黑条）。
     * 代码编辑器自绘了选择菜单，系统的这条浮动菜单必须彻底禁用。
     * 只拦截 TYPE_FLOATING，不影响其他类型的 ActionMode（如无障碍/搜索）。
     */
    override fun startActionMode(callback: android.view.ActionMode.Callback?): android.view.ActionMode? {
        return null
    }

    override fun startActionMode(
        callback: android.view.ActionMode.Callback?,
        type: Int,
    ): android.view.ActionMode? {
        if (type == android.view.ActionMode.TYPE_FLOATING) return null
        return super.startActionMode(callback, type)
    }

    /**
     * 分享进来时（singleTop）：若 Activity 已在前台，系统回调 onNewIntent 而非重建。
     * 必须主动 setIntent，否则后续再取 intent 仍是旧的。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    /**
     * 处理其他应用「分享/打开」到 Ren'PyndIDE 的包：Cubism SDK zip 走 Live2D 导入；
     * 其余 zip（Ren'Py 扩展包）或 .rpy 脚本转交「扩展」页做冲突扫描与安装预览，不再提示死路。
     */
    private fun handleShareIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) return
        @Suppress("DEPRECATION")
        val uri = incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
        incoming.removeExtra(Intent.EXTRA_STREAM)
        lifecycleScope.launch {
            val kind = withContext(Dispatchers.IO) {
                runCatching { classifySharedZip(uri) }.getOrDefault(SharedZipKind.UNKNOWN)
            }
            if (kind == SharedZipKind.LIVE2D) {
                val message = withContext(Dispatchers.IO) {
                    try {
                        Live2dManager.importFromUri(this@MainActivity, uri).message
                    } catch (e: Exception) {
                        com.renpy.mobile.i18n.t("导入失败：{0}", e.message ?: "unknown")
                    }
                }
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
            } else {
                sharedExtImportUri.value = uri
            }
        }
    }

    /** 分享 zip 的分类结果。 */
    private enum class SharedZipKind { LIVE2D, UNKNOWN }

    /** 读取 zip 条目名做启发式判断：含 Cubism 特征路径则识别为 Cubism SDK。 */
    private fun classifySharedZip(uri: Uri): SharedZipKind {
        var live2d = false
        try {
            contentResolver.openInputStream(uri)?.use { raw ->
                java.util.zip.ZipInputStream(raw).use { zis ->
                    var entry: java.util.zip.ZipEntry?
                    var count = 0
                    while (zis.nextEntry.also { entry = it } != null && count < 400) {
                        count++
                        val name = (entry?.name ?: "").lowercase()
                        if (name.contains("cubism") || name.contains("live2d") ||
                            name.contains("/core/") || name.endsWith(".so") && name.contains("csm")) {
                            live2d = true
                            break
                        }
                    }
                }
            }
        } catch (_: Exception) { /* 读取失败交给后续导入步骤给出具体错误 */ }
        return if (live2d) SharedZipKind.LIVE2D else SharedZipKind.UNKNOWN
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // ★ 必须先于一切初始化：主进程全局异常/日志捕捉，闪退也能留下栈与 logcat ★
        org.renpy.android.AppLogger.get(this).install()
        super.onCreate(savedInstanceState)
        com.renpy.mobile.kernel.RenPyKernel.init(applicationContext)

        // 旧代码插件数据不迁移：首次运行新版时清理历史插件目录（含 ai_tool / DEX / 片段等）
        runCatching {
            val sp = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (!sp.getBoolean("legacy_code_plugins_purged_v1", false)) {
                java.io.File(filesDir, "plugins").deleteRecursively()
                sp.edit().putBoolean("legacy_code_plugins_purged_v1", true).apply()
            }
        }
        enableEdgeToEdge()
        // 冷启动时若由分享拉起，intent 里就带着 SDK zip，直接处理
        handleShareIntent(intent)
        // 初始化各安装器（读取持久化安装状态，供引导页/主界面 SDK 管理器/设置页/打包面板使用）
        com.renpy.mobile.installer.SdkInstaller.bind(this)
        com.renpy.mobile.installer.BuildToolchainInstaller.bind(this)
        com.renpy.mobile.termux.TermuxBootstrap.bind(this)
        // i18n：在 setContent 之前初始化语言与字典，确保首帧即为目标语言
        com.renpy.mobile.i18n.Strings.init(this)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        setContent {
            // i18n：AUTO 模式下，从后台切回前台时若系统语言已变，自动刷新字典。
            // （真机在系统设置里改语言后，本 App 进程可能未被销毁，需主动检测。）
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        com.renpy.mobile.i18n.Strings.refreshIfSystemLanguageChanged()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            // 个性化设置状态（从 SharedPreferences 恢复，重启后保留）
            var themeMode by remember {
                mutableStateOf(
                    ThemeMode.entries.getOrElse(prefs.getInt(KEY_THEME, 0)) { ThemeMode.LIGHT }
                )
            }
            var fontSize by remember {
                mutableStateOf(
                    FontSize.entries.getOrElse(prefs.getInt(KEY_FONT, 1)) { FontSize.NORMAL }
                )
            }
            var palette by remember {
                mutableStateOf(
                    AppPalette.entries.getOrElse(prefs.getInt(KEY_PALETTE, 0)) { AppPalette.INDIGO }
                )
            }
            var editorLayout by remember {
                mutableStateOf(
                    EditorLayout.entries.getOrElse(prefs.getInt(KEY_LAYOUT, 0)) { EditorLayout.AUTO }
                )
            }
            var cornerStyle by remember {
                mutableStateOf(
                    CornerStyle.entries.getOrElse(prefs.getInt(KEY_CORNER, 1)) { CornerStyle.STANDARD }
                )
            }
            var motionLevel by remember {
                mutableStateOf(
                    MotionLevel.entries.getOrElse(prefs.getInt(KEY_MOTION_LEVEL, 0)) { MotionLevel.FOLLOW_SYSTEM }
                )
            }
            var motionSpeed by remember {
                mutableStateOf(
                    MotionSpeed.entries.getOrElse(prefs.getInt(KEY_MOTION_SPEED, 1)) { MotionSpeed.DEFAULT }
                )
            }
            var editorFontSize by remember {
                mutableStateOf(
                    EditorFontSize.entries.getOrElse(prefs.getInt(KEY_EDITOR_FONT, 1)) { EditorFontSize.NORMAL }
                )
            }
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            RenPyMobileTheme(
                darkTheme = darkTheme,
                fontSize = fontSize,
                palette = palette,
                cornerStyle = cornerStyle,
                motionLevel = motionLevel,
                motionSpeed = motionSpeed,
            ) {
                // 全局 Snackbar 宿主 + 消息通道：放 AnimatedContent 之外，
                // 页面转场时 snackbar 不跟随滑动；各屏幕通过 LocalMessenger 取用。
                val snackbarHostState = remember { SnackbarHostState() }
                val messenger = rememberSnackbarMessenger(snackbarHostState)
                CompositionLocalProvider(
                    LocalMessenger provides messenger,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        AppNav(
                            sharedExtImportUri = sharedExtImportUri.value,
                            onSharedExtImportConsumed = { sharedExtImportUri.value = null },
                            themeMode = themeMode,
                            onThemeModeChange = {
                                themeMode = it
                                prefs.edit().putInt(KEY_THEME, it.ordinal).apply()
                            },
                            fontSize = fontSize,
                            onFontSizeChange = {
                                fontSize = it
                                prefs.edit().putInt(KEY_FONT, it.ordinal).apply()
                            },
                            palette = palette,
                            onPaletteChange = {
                                palette = it
                                prefs.edit().putInt(KEY_PALETTE, it.ordinal).apply()
                            },
                            editorLayout = editorLayout,
                            onEditorLayoutChange = {
                                editorLayout = it
                                prefs.edit().putInt(KEY_LAYOUT, it.ordinal).apply()
                            },
                            cornerStyle = cornerStyle,
                            onCornerStyleChange = {
                                cornerStyle = it
                                prefs.edit().putInt(KEY_CORNER, it.ordinal).apply()
                            },
                            motionLevel = motionLevel,
                            onMotionLevelChange = {
                                motionLevel = it
                                prefs.edit().putInt(KEY_MOTION_LEVEL, it.ordinal).apply()
                            },
                            motionSpeed = motionSpeed,
                            onMotionSpeedChange = {
                                motionSpeed = it
                                prefs.edit().putInt(KEY_MOTION_SPEED, it.ordinal).apply()
                            },
                            editorFontSize = editorFontSize,
                            onEditorFontSizeChange = {
                                editorFontSize = it
                                prefs.edit().putInt(KEY_EDITOR_FONT, it.ordinal).apply()
                            },
                            darkTheme = darkTheme,
                        )
                        IdeSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 导航中枢：用返回栈管理界面层级。
 * - 进入新界面 → 压栈；返回 → 弹栈回到上一级
 * - 系统返回键由 BackHandler 接管：非根界面回退，根界面（主界面）双击退出
 * - 前进 / 后退动画方向相反，符合 Expressive 的 slow spatial 规范
 */
@Composable
private fun AppNav(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    fontSize: FontSize,
    onFontSizeChange: (FontSize) -> Unit,
    palette: AppPalette,
    onPaletteChange: (AppPalette) -> Unit,
    editorLayout: EditorLayout,
    onEditorLayoutChange: (EditorLayout) -> Unit,
    cornerStyle: CornerStyle,
    onCornerStyleChange: (CornerStyle) -> Unit,
    motionLevel: MotionLevel,
    onMotionLevelChange: (MotionLevel) -> Unit,
    motionSpeed: MotionSpeed,
    onMotionSpeedChange: (MotionSpeed) -> Unit,
    editorFontSize: EditorFontSize,
    onEditorFontSizeChange: (EditorFontSize) -> Unit,
    darkTheme: Boolean,
    sharedExtImportUri: android.net.Uri? = null,
    onSharedExtImportConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current


    // 返回栈：已完成初始化（权限 + 环境就绪）时直接进入主页，否则显示引导页。
    // 当前界面 = 栈顶。
    val startStage = remember { if (isSetupComplete(context)) Stage.WELCOME else Stage.SETUP }
    val stack = remember { mutableStateListOf(startStage) }
    val stage = stack.last()

    // 当前打开的项目（由欢迎页选择/新建时设置，供编辑器读取真实文件）
    var currentProject by remember { mutableStateOf<ProjectInfo?>(null) }

    // 打开项目时的进度弹窗状态：projectName 非空表示正在打开
    var openingProjectName by remember { mutableStateOf<String?>(null) }
    var openProgress by remember { mutableFloatStateOf(0f) }
    var openPhase by remember { mutableStateOf("") }
    val openScope = rememberCoroutineScope()

    // 标记本次切换是前进还是后退，用于决定动画方向
    var forward by remember { mutableStateOf(true) }

    val topTabStages = remember { listOf(Stage.WELCOME, Stage.EDITOR, Stage.EXTENSIONS, Stage.BUILD, Stage.SETTINGS) }
    var reselectTick by remember { mutableIntStateOf(0) }
    val saveableStateHolder = rememberSaveableStateHolder()
    var globalPreviewRunning by remember { mutableStateOf(false) }
    var globalPreviewPhase by remember { mutableStateOf("") }

    // 编辑器侧栏当前 pane（0 文件树 / 1 AI 助手）提升到导航层持有：
    // 从 AI 面板跳到 AI 偏好/服务商再返回时，EditorScreen 会被 AnimatedContent
    // 销毁重建；状态保存在这里，返回后仍能回到原来的对话界面。
    var editorSidePane by remember { mutableIntStateOf(0) }


    fun navigate(to: Stage) {
        if (to != stage) {
            forward = true
            stack.add(to)
        }
    }

    fun goBack() {
        if (stack.size > 1) {
            forward = false
            stack.removeAt(stack.lastIndex)
        }
    }

    // 底部主导航切换：同级目的地不累积返回栈，非首页目的地按系统返回回到「项目」
    fun switchTab(target: Stage) {
        if (target == stage) {
            reselectTick++
            return
        }
        forward = true
        stack.clear()
        if (target != Stage.WELCOME) stack.add(Stage.WELCOME)
        stack.add(target)
    }

    LaunchedEffect(sharedExtImportUri) {
        if (sharedExtImportUri != null) switchTab(Stage.EXTENSIONS)
    }

    // 打开项目：先在 IO 线程真实扫描项目树、统计源文件，分阶段推进度，
    // 完成后再切到编辑器。这样用户能看到明确的加载反馈，而不会点了没反应。
    fun openProject(project: ProjectInfo, targetStage: Stage = Stage.EDITOR) {
        if (openingProjectName != null) return // 防止连点重复打开
        openingProjectName = project.name
        openProgress = 0f
        openPhase = t("正在扫描项目文件…")
        openScope.launch {
            // 阶段 1（0 → 0.45）：扫描目录树
            val tree = withContext(Dispatchers.IO) {
                runCatching { ProjectManager.projectTree(project) }.getOrElse { emptyList() }
            }
            openProgress = 0.45f

            // 阶段 2（0.45 → 0.9）：统计脚本文件并读取行数，预热即将打开的首个文件
            openPhase = t("正在加载脚本…")
            withContext(Dispatchers.IO) {
                fun flatten(nodes: List<FileNode>): List<FileNode> = buildList {
                    nodes.forEach { if (it.isDirectory) addAll(flatten(it.children)) else add(it) }
                }
                val files = flatten(tree)
                val scripts = files.filter { it.name.endsWith(".rpy", true) }
                scripts.forEach { runCatching { ProjectManager.countLines(it.path) } }
            }
            openProgress = 0.9f

            // 阶段 3（0.9 → 1）：准备界面
            openPhase = t("即将进入编辑器…")
            delay(120)
            openProgress = 1f

            // 记录打开时间，供首页「最近的项目」按最近打开排序
            withContext(Dispatchers.IO) {
                ProjectManager.markOpened(context, project.name)
            }
            currentProject = project.copy(lastOpenedAt = System.currentTimeMillis())
            openingProjectName = null
            switchTab(targetStage)
        }
    }

    // 双击退出：记录上次点击返回的时间戳
    var lastBackPress by remember { mutableStateOf(0L) }

    BackHandler(enabled = true) {
        when (stage) {
            Stage.SETUP -> {
                // 引导流程中不响应返回，避免中途退出
            }
            Stage.WELCOME -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPress < 2000L) {
                    (context as? ComponentActivity)?.finish()
                } else {
                    lastBackPress = now
                    messenger.show(t("再按一次退出 Ren'PyndIDE"))
                }
            }
            else -> goBack()
        }
    }

    // 全屏页面切换用 slowSpatialSpec（Expressive 速度分级：全屏 = slow）；
    // 位移走 spatial、淡入淡出走 effects；系统「移除动画」时降级为 snap。
    val reduced = reduceMotion(context)
    val spec: FiniteAnimationSpec<IntOffset> =
        expressiveSpatialSpec(reduced, Speed.SLOW)
    val effectsSpec: FiniteAnimationSpec<Float> =
        expressiveEffectsSpec(reduced, Speed.DEFAULT)

    val previewRunner: () -> Unit = previewRunner@{
        if (globalPreviewRunning) return@previewRunner
        val proj = currentProject
        if (proj == null) {
            messenger.show(t("请先选择或打开一个项目再预览"), MessageTone.INFO)
            return@previewRunner
        }
        globalPreviewRunning = true
        globalPreviewPhase = t("正在编译最新脚本…")
        openScope.launch {
            val runCompile = suspend {
                com.renpy.mobile.engine.EngineBridge.compile(
                    context, proj,
                    onLog = { _, _ -> },
                    onProgress = { done, total, _f, phase ->
                        openScope.launch(Dispatchers.Main) {
                            globalPreviewPhase = if (total > 0) "$phase ($done/$total)" else phase
                        }
                    },
                )
            }
            var result = runCompile()
            if (!result.success && result.message.contains("NATIVE_CRASH")) {
                globalPreviewPhase = t("引擎异常退出，正在自动重试一次…")
                result = runCompile()
            }
            if (!result.success) {
                messenger.show(result.message, MessageTone.ERROR)
            } else {
                globalPreviewPhase = t("正在启动游戏预览…")
                val pr = com.renpy.mobile.engine.PreviewLauncher.launch(context, proj.path, debugEnabled = true)
                messenger.show(pr.message, if (pr.ok) MessageTone.SUCCESS else MessageTone.ERROR)
            }
            globalPreviewRunning = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        bottomBar = {
            if (stage in topTabStages) {
                IdeGlobalNavBar(
                    selectedIndex = topTabStages.indexOf(stage),
                    onSelect = { idx -> switchTab(topTabStages[idx]) },
                )
            }
        },
    ) { scaffoldPadding ->
    Box(modifier = Modifier.fillMaxSize().padding(bottom = scaffoldPadding.calculateBottomPadding())) {
    CompositionLocalProvider(
        LocalGlobalPreview provides previewRunner,
        LocalReselectTick provides reselectTick,
    ) {
    AnimatedContent(
        targetState = stage,
        transitionSpec = {
            if (forward) {
                // 前进：新页面从右入，旧页面向左出
                (slideInHorizontally(spec) { it / 6 } + fadeIn(effectsSpec)) togetherWith
                    (slideOutHorizontally(spec) { -it / 10 } + fadeOut(effectsSpec))
            } else {
                // 后退：新页面从左入，旧页面向右出
                (slideInHorizontally(spec) { -it / 6 } + fadeIn(effectsSpec)) togetherWith
                    (slideOutHorizontally(spec) { it / 10 } + fadeOut(effectsSpec))
            }
        },
        label = "stageNav",
    ) { target ->
      saveableStateHolder.SaveableStateProvider(key = target.name) {
        when (target) {
            Stage.SETUP -> SetupWizard(onEnter = { navigate(Stage.WELCOME) })
            Stage.WELCOME -> WelcomeScreen(
                onOpenProject = { project -> openProject(project) },
                onNewProject = { navigate(Stage.NEW_PROJECT) },
                onOpenSettings = { navigate(Stage.SETTINGS) },
                onOpenTerminal = { navigate(Stage.TERMINAL) },
                onOpenManual = { navigate(Stage.MANUAL) },
                onOpenExtensions = { navigate(Stage.EXTENSIONS) },
            )
            Stage.NEW_PROJECT -> NewProjectScreen(
                onBack = { goBack() },
                onCreated = { info ->
                    // 创建成功后把创建页出栈（避免返回又回到创建页），再打开编辑器
                    if (stack.size > 1 && stack.last() == Stage.NEW_PROJECT) {
                        forward = false
                        stack.removeAt(stack.lastIndex)
                    }
                    openProject(info)
                },
                onOpenSdkManager = {
                    // 退出创建页，回欢迎页后打开 SDK 管理器（设置页承载）
                    if (stack.size > 1 && stack.last() == Stage.NEW_PROJECT) {
                        stack.removeAt(stack.lastIndex)
                    }
                    navigate(Stage.SETTINGS)
                },
            )
            Stage.EDITOR -> {
                val project = currentProject
                if (project != null) {
                    EditorScreen(
                        project = project,
                        darkTheme = darkTheme,
                        editorLayout = editorLayout,
                        defaultFontSizeSp = editorFontSize.sp,
                        onBack = { goBack() },
                        onOpenManual = { navigate(Stage.MANUAL) },
                        onOpenExtensions = { switchTab(Stage.EXTENSIONS) },
                        onNavigateToBuild = { switchTab(Stage.BUILD) },
                        onOpenAiProviders = { navigate(Stage.AI_PROVIDERS) },
                        onOpenAiPreferences = { navigate(Stage.AI_PREFERENCES) },
                        sidePane = editorSidePane,
                        onSidePaneChange = { editorSidePane = it },
                    )
                } else {
                    ProjectPickFallback(
                        title = t("选择要编辑的项目"),
                        onPick = { p -> openProject(p, Stage.EDITOR) },
                    )
                }
            }
            Stage.EXTENSIONS -> com.renpy.mobile.ui.ExtensionsScreen(
                initialProject = currentProject,
                sharedZipUri = sharedExtImportUri,
                onSharedZipConsumed = onSharedExtImportConsumed,
                onBack = { if (stack.size > 1) goBack() else switchTab(Stage.WELCOME) },
            )
            Stage.SETTINGS -> SettingsScreen(
                onBack = { goBack() },
                onOpenAppearance = { navigate(Stage.APPEARANCE) },
                onOpenDebuggerAppearance = { navigate(Stage.DEBUGGER_APPEARANCE) },
                onOpenAiProviders = { navigate(Stage.AI_PROVIDERS) },
                onOpenAiPreferences = { navigate(Stage.AI_PREFERENCES) },
                onOpenTranslationPacks = { navigate(Stage.TRANSLATION_PACKS) },
                onOpenAbout = { navigate(Stage.ABOUT) },
            )
            Stage.ABOUT -> AboutScreen(
                onBack = { goBack() },
                onOpenLicenses = { navigate(Stage.ABOUT_LICENSES) },
                onOpenChannels = { navigate(Stage.ABOUT_CHANNELS) },
                onOpenContribution = { navigate(Stage.ABOUT_CONTRIBUTION) },
            )
            Stage.ABOUT_LICENSES -> LicenseScreen(onBack = { goBack() })
            Stage.ABOUT_CHANNELS -> ChannelScreen(onBack = { goBack() })
            Stage.ABOUT_CONTRIBUTION -> ContributionScreen(onBack = { goBack() })
            Stage.APPEARANCE -> AppearanceScreen(
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                fontSize = fontSize,
                onFontSizeChange = onFontSizeChange,
                palette = palette,
                onPaletteChange = onPaletteChange,
                editorLayout = editorLayout,
                onEditorLayoutChange = onEditorLayoutChange,
                cornerStyle = cornerStyle,
                onCornerStyleChange = onCornerStyleChange,
                motionLevel = motionLevel,
                onMotionLevelChange = onMotionLevelChange,
                motionSpeed = motionSpeed,
                onMotionSpeedChange = onMotionSpeedChange,
                editorFontSize = editorFontSize,
                onEditorFontSizeChange = onEditorFontSizeChange,
                onBack = { goBack() },
            )
            Stage.DEBUGGER_APPEARANCE -> DebuggerAppearanceScreen(onBack = { goBack() })
            Stage.TRANSLATION_PACKS -> TranslationPacksScreen(onBack = { goBack() })
            Stage.AI_PROVIDERS -> AiProvidersScreen(onBack = { goBack() })
            Stage.AI_PREFERENCES -> AiPreferencesScreen(onBack = { goBack() })
            Stage.TERMINAL -> TerminalScreen(
                onBack = { goBack() },
            )
            Stage.MANUAL -> ManualScreen(
                darkTheme = darkTheme,
                onBack = { goBack() },
            )
            Stage.BUILD -> {
                val project = currentProject
                if (project != null) {
                    BuildScreen(
                        project = project,
                        onBack = { if (stack.size > 1) goBack() else switchTab(Stage.WELCOME) },
                        onEnsureCompiled = { onLog, onProgress ->
                            // 打包前把脚本编译到最新 rpyc（全局引擎调用，不依赖编辑器局部状态）
                            // 关键：把编译日志与进度回传到打包界面，否则用户只能看到
                            // "检查并编译最新脚本…"一行，编译完成/崩溃都没有反馈。
                            val runCompile = suspend {
                                com.renpy.mobile.engine.EngineBridge.compile(
                                    context, project,
                                    onLog = { level, msg -> onLog("[${level.name}] $msg") },
                                    onProgress = { done, total, _file, phase -> onProgress(done, total, phase) },
                                )
                            }
                            var r = runCompile()
                            // librenpython.so 在 arm64 上偶发 native SIGSEGV（崩溃后 :compiler 子进程
                            // 已死，状态是干净的）。这类偶发崩溃重跑一次通常就能过。只重试一次，
                            // 避免确定性崩溃（如某脚本必崩）把用户等待时间翻倍且掩盖真实错误。
                            if (!r.success && r.message.contains("NATIVE_CRASH")) {
                                onLog(t("[WARNING] 引擎 native 崩溃，自动重试一次…"))
                                r = runCompile()
                            }
                            r.success
                        },
                    )
                } else {
                    ProjectPickFallback(
                        title = t("选择要打包的项目"),
                        onPick = { p -> openProject(p, Stage.BUILD) },
                    )
                }
            }
        }
      }
    }
    }
    }
    }

    if (globalPreviewRunning) {
        Dialog(onDismissRequest = {}) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(t("正在准备全局预览"), style = MaterialTheme.typography.titleLargeEmphasized)
                    Spacer(Modifier.height(8.dp))
                    Text(globalPreviewPhase, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(20.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }

    // 打开项目进度弹窗：不可点外部取消（加载完成后自动关闭并进入编辑器）
    openingProjectName?.let { name ->
        Dialog(onDismissRequest = {}) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = t("正在打开项目"),
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(24.dp))
                    LinearProgressIndicator(
                        progress = { openProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(50)),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = openPhase,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}


@Composable
private fun ProjectPickFallback(
    title: String,
    onPick: (ProjectInfo) -> Unit,
) {
    val context = LocalContext.current
    val projects = remember { ProjectManager.listProjects(context) }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.headlineSmallEmphasized)
        Spacer(Modifier.height(16.dp))
        if (projects.isEmpty()) {
            Text(t("还没有项目，请回「项目」标签页新建一个项目。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            projects.forEach { p ->
                Surface(
                    onClick = { onPick(p) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
