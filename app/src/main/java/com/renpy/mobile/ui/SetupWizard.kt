package com.renpy.mobile.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.renpy.mobile.installer.SdkDownloadService
import com.renpy.mobile.installer.SdkInstaller
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.roundedShape

// ─────────────────────────────────────────────────────────────────────────────
// Ren'PyndIDE 首次启动向导 —— Material 3 Expressive（重做版）
// 3 步：欢迎 Bento → 项目文件权限 → 仅核心运行环境
// 首启只安装 Ren'Py SDK 核心（RAPT 与原生符号库留给「设置 → SDK 管理」按需安装），
// 核心就绪立即解锁「进入 IDE」，主操作固定在底部操作区。
// ─────────────────────────────────────────────────────────────────────────────

private enum class WizardStep(val label: String) {
    WELCOME(t("欢迎")),
    PERMISSION(t("权限")),
    TOOLCHAIN(t("环境")),
}

private const val WIZARD_PREFS = "renpyndide_wizard"
private const val KEY_SETUP_DONE = "setup_done"

private val SuccessBg = Color(0xFFD7F4E4)
private val SuccessFg = Color(0xFF145A38)
private val SuccessBadgeFg = Color(0xFF1C7C4E)
private val WarnBg = Color(0xFFFFF0D1)
private val WarnFg = Color(0xFF8A5300)
private val NeutralBadgeBg = Color(0xFFEEF0F6)
private val NeutralBadgeFg = Color(0xFF555668)

fun isSetupComplete(context: Context): Boolean {
    val done = context.getSharedPreferences(WIZARD_PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_SETUP_DONE, false)
    if (done) return true
    // 兼容：权限已给且核心 SDK 已装（可能来自旧版），直接视为完成并补写标记
    val envReady = SdkInstaller.isCoreToolchainInstalled()
    if (hasFileAccess(context) && envReady) {
        markSetupComplete(context)
        return true
    }
    return false
}

fun markSetupComplete(context: Context) {
    context.getSharedPreferences(WIZARD_PREFS, Context.MODE_PRIVATE)
        .edit().putBoolean(KEY_SETUP_DONE, true).apply()
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatSpeed(bps: Long): String = when {
    bps <= 0 -> ""
    bps >= 1024 * 1024 -> "%.1f MB/s".format(bps / (1024f * 1024f))
    else -> "%.0f KB/s".format(bps / 1024f)
}

private fun hasFileAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

private fun reduceMotion(context: Context): Boolean =
    try {
        Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    } catch (e: Exception) {
        false
    }

@Composable
private fun <T> mSpatial(reduced: Boolean, slow: Boolean = false): FiniteAnimationSpec<T> {
    val scheme = MaterialTheme.motionScheme
    if (reduced) return snap<T>()
    return if (slow) scheme.slowSpatialSpec() else scheme.defaultSpatialSpec()
}

@Composable
private fun <T> mEffects(reduced: Boolean): FiniteAnimationSpec<T> {
    val scheme = MaterialTheme.motionScheme
    if (reduced) return snap<T>()
    return scheme.defaultEffectsSpec()
}

@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun SetupWizard(onEnter: () -> Unit) {
    val context = LocalContext.current
    val reduced = remember { reduceMotion(context) }

    val sizeClass = (context as? Activity)?.let { calculateWindowSizeClass(it) }
    val wide = sizeClass?.widthSizeClass in setOf(
        WindowWidthSizeClass.Medium, WindowWidthSizeClass.Expanded
    )

    var step by remember { mutableStateOf(0) }
    var fileGranted by remember { mutableStateOf(hasFileAccess(context)) }

    // SDK 安装真实状态（由前台服务/协程驱动）
    val installerStates by SdkInstaller.states.collectAsState()
    val coreState = installerStates.firstOrNull { it.id == "sdk" }
    val corePhase = coreState?.phase ?: SdkInstaller.Phase.IDLE
    val sdkCoreReady = corePhase == SdkInstaller.Phase.INSTALLED

    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> fileGranted = granted || hasFileAccess(context) }

    fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            runCatching { context.startActivity(intent) }
        } else {
            requestPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) fileGranted = hasFileAccess(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val slideSpec: FiniteAnimationSpec<IntOffset> = mSpatial(reduced, slow = true)
    val fadeSpec: FiniteAnimationSpec<Float> = mEffects(reduced)

    val glowPrimary = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // 极淡顶部氛围色（不压正文）
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        glowPrimary.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.2f, size.height * 0.04f),
                    radius = size.minDimension * 0.95f,
                ),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsSafe(),
        ) {
            // ── 顶部：品牌小标 + 步骤计数胶囊 ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrandMark(modifier = Modifier.size(22.dp), animate = false)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = t("初始设置"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "${step + 1} / ${WizardStep.entries.size}",
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            // ── 轻量步骤胶囊（已完成可点回） ──
            StepPills(
                currentIndex = step,
                labels = WizardStep.entries.map { it.label },
                onSelect = { index -> if (index < step) step = index },
            )

            AnimatedContent(
                targetState = step,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                transitionSpec = {
                    (slideInHorizontally(slideSpec) { it / 10 } + fadeIn(fadeSpec)) togetherWith
                        (slideOutHorizontally(slideSpec) { -it / 10 } + fadeOut(fadeSpec))
                },
                label = "wizardStep",
            ) { index ->
                val contentModifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .then(if (wide) Modifier.widthIn(max = 620.dp) else Modifier)

                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    when (WizardStep.entries[index]) {
                        WizardStep.WELCOME -> WelcomeStep(contentModifier)
                        WizardStep.PERMISSION -> PermissionStep(
                            modifier = contentModifier,
                            granted = fileGranted,
                            onRequest = { requestFileAccess() },
                        )
                        WizardStep.TOOLCHAIN -> ToolchainStep(
                            modifier = contentModifier,
                            state = coreState,
                        )
                    }
                }
            }

            // ── 固定底部主操作区 ──
            WizardBottomBar(
                step = step,
                fileGranted = fileGranted,
                corePhase = corePhase,
                coreDownloaded = coreState?.downloaded ?: 0L,
                coreTotal = coreState?.total ?: 0L,
                onBack = { if (step > 0) step-- },
                onNext = { if (step < WizardStep.entries.lastIndex) step++ },
                onEnter = {
                    markSetupComplete(context)
                    onEnter()
                },
            )
        }
    }
}

/** 轻量步骤胶囊：当前步骤实心圆序号 + 淡主色胶囊，已完成显示对勾，未来步骤素色。 */
@Composable
private fun StepPills(
    currentIndex: Int,
    labels: List<String>,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEachIndexed { index, label ->
            val current = index == currentIndex
            val done = index < currentIndex
            val bg = when {
                current -> MaterialTheme.colorScheme.primaryContainer
                done -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)
                else -> Color.Transparent
            }
            val fg = when {
                current -> MaterialTheme.colorScheme.onPrimaryContainer
                done -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable(enabled = done) { onSelect(index) }
                    .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(19.dp)
                        .clip(CircleShape)
                        .background(
                            if (current || done) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp),
                        )
                    } else {
                        Text(
                            text = "${index + 1}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (current) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StepHeading(eyebrow: String, title: String, desc: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
    ) {
        Text(
            text = eyebrow,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Spacer(Modifier.height(12.dp))
    Text(
        text = title,
        fontSize = 30.sp,
        lineHeight = 38.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.5).sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = desc,
        fontSize = 14.5.sp,
        lineHeight = 22.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 步骤 1：欢迎页 —— 品牌小徽章 + 非对称 Bento 能力宫格。 */
@Composable
private fun WelcomeStep(modifier: Modifier) {
    Column(modifier = modifier) {
        Spacer(Modifier.height(12.dp))
        EnterBox {
            Surface(
                modifier = Modifier.size(68.dp),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    BrandMark(modifier = Modifier.size(36.dp), animate = true)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        EnterBox(delayMs = 40) {
            StepHeading(
                eyebrow = "Ren'PyndIDE",
                title = t("把视觉小说创作\n装进口袋"),
                desc = t("在手机上编写脚本、运行游戏、调用 AI 助手并打包 APK，不需要电脑。"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BentoCell(
                    modifier = Modifier.weight(1f),
                    title = t("专业脚本编辑"),
                    desc = t("语法高亮、补全与快速跳转"),
                    icon = Icons.Outlined.Code,
                    iconBg = Color(0xFFE3E2FF),
                    iconFg = Color(0xFF4A4AC9),
                )
                BentoCell(
                    modifier = Modifier.weight(1f),
                    title = t("设备端直接运行"),
                    desc = t("改完剧本立刻预览效果"),
                    icon = Icons.Outlined.PlayArrow,
                    iconBg = SuccessBg,
                    iconFg = SuccessBadgeFg,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BentoCell(
                    modifier = Modifier.weight(1f),
                    title = t("AI 项目助手"),
                    desc = t("读懂并修改整个项目"),
                    icon = Icons.Outlined.AutoAwesome,
                    iconBg = Color(0xFFFBE4D2),
                    iconFg = Color(0xFFB45309),
                )
                BentoCell(
                    modifier = Modifier.weight(1f),
                    title = t("打包成 APK"),
                    desc = t("直接生成安卓安装包"),
                    icon = Icons.Outlined.Android,
                    iconBg = Color(0xFFE3E2FF),
                    iconFg = Color(0xFF4A4AC9),
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun BentoCell(
    modifier: Modifier,
    title: String,
    desc: String,
    icon: ImageVector,
    iconBg: Color,
    iconFg: Color,
) {
    Surface(
        modifier = modifier.height(132.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconFg, modifier = Modifier.size(22.dp))
            }
            Column {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = desc,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 步骤 2：权限页 —— 状态徽章 + 三项用途说明 + 面板内置授权按钮。 */
@Composable
private fun PermissionStep(
    modifier: Modifier,
    granted: Boolean,
    onRequest: () -> Unit,
) {
    Column(modifier = modifier) {
        Spacer(Modifier.height(12.dp))
        StepHeading(
            eyebrow = t("第 2 步 · 项目目录权限"),
            title = t("允许访问项目文件"),
            desc = t("用于在设备上创建、读取和编译你的 Ren'Py 项目。"),
        )
        Spacer(Modifier.height(22.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (granted) SuccessBg else MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = if (granted) SuccessBadgeFg else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(25.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t("全部文件访问权限"),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (granted) t("已授予，可读写项目目录") else t("尚未授权，需前往系统设置开启"),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(shape = CircleShape, color = if (granted) SuccessBg else WarnBg) {
                        Text(
                            text = if (granted) t("已授权") else t("未授权"),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (granted) SuccessBadgeFg else WarnFg,
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                )
                Spacer(Modifier.height(14.dp))

                val tips = listOf(
                    t("创建与管理本地游戏工程"),
                    t("读取图片、音频与脚本资源"),
                    t("编译生成游戏预览与缓存"),
                )
                tips.forEach { tip ->
                    Row(
                        modifier = Modifier.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(text = tip, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                if (!granted) {
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = onRequest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = t("去开启文件访问权限"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

/** 步骤 3：核心环境 —— 只呈现并只安装核心 SDK 这一个组件。 */
@Composable
private fun ToolchainStep(
    modifier: Modifier,
    state: SdkInstaller.ComponentState?,
) {
    val coreComp = SdkInstaller.COMPONENTS.first { it.id == "sdk" }
    val phase = state?.phase ?: SdkInstaller.Phase.IDLE
    val done = phase == SdkInstaller.Phase.INSTALLED
    val running = phase == SdkInstaller.Phase.DOWNLOADING ||
        phase == SdkInstaller.Phase.VERIFYING ||
        phase == SdkInstaller.Phase.EXTRACTING

    val fraction = if (done) 1f else if (state != null && state.total > 0) {
        (state.downloaded.toFloat() / state.total).coerceIn(0f, 1f)
    } else 0f
    val pct = (fraction * 100).toInt()

    val stateTitle = when (phase) {
        SdkInstaller.Phase.DOWNLOADING -> t("正在下载核心环境")
        SdkInstaller.Phase.VERIFYING -> t("正在校验文件…")
        SdkInstaller.Phase.EXTRACTING -> t("正在解压安装…")
        SdkInstaller.Phase.INSTALLED -> t("核心环境已就绪")
        SdkInstaller.Phase.PAUSED -> t("已暂停下载")
        SdkInstaller.Phase.FAILED -> t("下载失败")
        SdkInstaller.Phase.IDLE -> t("准备就绪，等待安装")
    }
    val footLeft: String
    var footError = false
    when (phase) {
        SdkInstaller.Phase.DOWNLOADING -> {
            val totalB = if ((state?.total ?: 0L) > 0) state!!.total else coreComp.sizeBytes
            footLeft = "${formatBytes(state?.downloaded ?: 0L)} / ${formatBytes(totalB)}"
        }
        SdkInstaller.Phase.PAUSED -> footLeft = t("已下载") + " ${formatBytes(state?.downloaded ?: 0L)} · " + t("可断点续传")
        SdkInstaller.Phase.FAILED -> {
            footLeft = state?.error ?: t("网络连接中断，请检查网络后重试")
            footError = true
        }
        SdkInstaller.Phase.INSTALLED -> footLeft = t("安装完成 · 核心环境可用")
        else -> footLeft = t("安装包大小约") + " ${formatBytes(coreComp.sizeBytes)}"
    }

    Column(modifier = modifier) {
        Spacer(Modifier.height(12.dp))
        StepHeading(
            eyebrow = t("最后一步 · 核心运行环境"),
            title = t("安装核心环境"),
            desc = t("装好核心运行库即可开始编写与预览项目，通常只需一两分钟。"),
        )
        Spacer(Modifier.height(22.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(30.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            shadowElevation = 2.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (done) SuccessBg else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Memory,
                            contentDescription = null,
                            tint = if (done) SuccessBadgeFg else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(25.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t("Ren'Py SDK 核心"),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = t("版本") + " ${SdkInstaller.SDK_VERSION} · " + t("引擎与运行库"),
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = CircleShape,
                        color = if (done) SuccessBg else NeutralBadgeBg,
                    ) {
                        Text(
                            text = if (done) t("已安装") else t("必需"),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (done) SuccessBadgeFg else NeutralBadgeFg,
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                )
                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stateTitle,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "$pct%",
                        fontSize = 30.sp,
                        lineHeight = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-1).sp,
                        color = if (done) SuccessBadgeFg else MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(12.dp))

                // 自绘轨道 + 填充：避免默认进度条在 0% 时绘制孤立末端圆点
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (done) SuccessBadgeFg else MaterialTheme.colorScheme.primary),
                    )
                }
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = footLeft,
                        modifier = Modifier.weight(1f),
                        fontSize = 12.5.sp,
                        color = if (footError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (phase == SdkInstaller.Phase.DOWNLOADING && (state?.speedBps ?: 0L) > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = formatSpeed(state!!.speedBps),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                if (done) {
                    Spacer(Modifier.height(18.dp))
                    Surface(shape = RoundedCornerShape(18.dp), color = SuccessBg) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = SuccessFg,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = t("核心环境已装好，现在就可以进入 IDE 开始项目。"),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 19.sp,
                                color = SuccessFg,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = t("包来源：Ren'Py 官方发行包 · 下载后自动校验解压"),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 固定底部操作栏：任何状态下主按钮都在首屏底部，不被滚屏挤掉。 */
@Composable
private fun WizardBottomBar(
    step: Int,
    fileGranted: Boolean,
    corePhase: SdkInstaller.Phase,
    coreDownloaded: Long,
    coreTotal: Long,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onEnter: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        when (step) {
            0 -> {
                Button(
                    onClick = onNext,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Text(text = t("开始设置"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(19.dp))
                }
            }
            1 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onBack,
                        modifier = Modifier.height(54.dp),
                        shape = RoundedCornerShape(15.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(text = t("上一步"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick = onNext,
                        enabled = fileGranted,
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Text(text = t("下一步"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(19.dp))
                    }
                }
            }
            else -> {
                val done = corePhase == SdkInstaller.Phase.INSTALLED
                val running = corePhase == SdkInstaller.Phase.DOWNLOADING ||
                    corePhase == SdkInstaller.Phase.VERIFYING ||
                    corePhase == SdkInstaller.Phase.EXTRACTING
                val pct = if (done) 100 else if (coreTotal > 0) {
                    ((coreDownloaded.toFloat() / coreTotal) * 100).toInt().coerceIn(0, 100)
                } else 0

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running) {
                        Button(
                            onClick = { SdkInstaller.cancelAll() },
                            modifier = Modifier.height(54.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                        ) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(text = t("暂停"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Text(
                                text = when (corePhase) {
                                    SdkInstaller.Phase.VERIFYING -> t("正在校验文件…")
                                    SdkInstaller.Phase.EXTRACTING -> t("正在解压安装…")
                                    else -> t("正在安装") + " $pct%"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    } else if (done) {
                        Button(
                            onClick = onBack,
                            modifier = Modifier.height(54.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                        ) {
                            Text(text = t("上一步"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        Button(
                            onClick = onEnter,
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(text = t("进入 IDE"), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onBack,
                            modifier = Modifier.height(54.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(text = t("上一步"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                        Button(
                            onClick = {
                                // 只重试并启动核心 SDK，RAPT 与原生符号库不被触发
                                SdkInstaller.retryFailed(setOf("sdk"))
                                SdkDownloadService.start(context, coreOnly = true)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            if (corePhase == SdkInstaller.Phase.FAILED) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(19.dp))
                            } else {
                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when (corePhase) {
                                    SdkInstaller.Phase.PAUSED -> t("继续安装")
                                    SdkInstaller.Phase.FAILED -> t("重新安装")
                                    else -> t("安装核心 SDK")
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 让内容避开系统栏（edge-to-edge 安全区）。 */
@Composable
private fun Modifier.systemBarsSafe(): Modifier =
    this.windowInsetsPadding(WindowInsets.systemBars)
