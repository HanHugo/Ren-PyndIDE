package com.renpy.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.diagnostic.BuildErrorParser
import com.renpy.mobile.engine.ApkAssets
import com.renpy.mobile.engine.ApkBuilder
import com.renpy.mobile.engine.SigningKeys
import com.renpy.mobile.installer.BuildToolchainInstaller
import com.renpy.mobile.installer.Live2dManager
import com.renpy.mobile.kernel.RenPyKernel
import com.renpy.mobile.kernel.KernelEngineServices
import com.renpy.mobile.core.kernel.JobState
import kotlinx.coroutines.delay
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.termux.TermuxBootstrap
import androidx.compose.material3.SnackbarDuration
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.renpy.mobile.i18n.t
import java.io.File
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 独立打包界面（全屏，经导航栈跳转进入）。
 *
 * 相比旧的底部弹窗 BuildSheet，这里提供完整的 APK 定制能力：
 *  - 应用图标（点击选图 → 自动生成自适应图标各密度资源）
 *  - 启动图（点击选图 → presplash）
 *  - 应用名 / 包名 / 版本号 / 屏幕方向
 *  - 工具链安装引导、打包进度日志、完成后安装/分享
 *
 * 配置持久化到项目 android-build.json，下次进入自动回显。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildScreen(
    project: ProjectInfo,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { BuildToolchainInstaller.bind(context) }
    val toolState by BuildToolchainInstaller.state.collectAsState()

    // 从项目配置回显。所有 remember 以 project.path 为 key：切换项目时强制重新读取当前项目配置，
    // 否则会沿用上一个游戏的图标/启动图/签名等设置（未选图标时应回退到默认图标）。
    val saved = remember(project.path) { ApkAssets.load(project.path) }
    var appName by remember(project.path) { mutableStateOf(if (saved.appName.isNotBlank()) saved.appName else project.name) }
    var packageName by remember(project.path) { mutableStateOf(if (saved.packageName.isNotBlank()) saved.packageName else suggestPackage(project.name)) }
    var version by remember(project.path) { mutableStateOf(saved.version.ifEmpty { "1.0" }) }
    var orientation by remember(project.path) { mutableStateOf(saved.orientation.ifEmpty { "sensorLandscape" }) }
    var iconPath by remember(project.path) { mutableStateOf(saved.iconPath) }
    var splashPath by remember(project.path) { mutableStateOf(saved.splashPath) }

    // 签名配置（回显，密钥存公共文档目录，卸载不丢）
    var signingMode by remember(project.path) { mutableStateOf(if (saved.signingMode == "custom") "custom" else "auto") }
    var keystorePath by remember(project.path) { mutableStateOf(saved.keystorePath) }
    var keyAlias by remember(project.path) { mutableStateOf(saved.keyAlias.ifEmpty { "android" }) }
    var storePassword by remember(project.path) { mutableStateOf(saved.storePassword.ifEmpty { "android" }) }
    var keyPassword by remember(project.path) { mutableStateOf(saved.keyPassword.ifEmpty { "android" }) }
    // 构建模式：debug 会给游戏注入 DocumentsProvider，AI 可免重打包直接改私有 game 目录脚本。
    var buildMode by remember(project.path) { mutableStateOf(if (saved.buildMode == "debug") "debug" else "release") }
    var showGenKeyDialog by remember { mutableStateOf(false) }
    var showPickPublicKeyDialog by remember { mutableStateOf(false) }

    var bootstrapInstalled by remember { mutableStateOf(TermuxBootstrap.isInstalled(context)) }
    val toolReady = BuildToolchainInstaller.isInstalled()

    val pkgService = remember { RenPyKernel.services.require(KernelEngineServices.Package) }
    val initialJob = remember { pkgService.currentJob() }
    var building by rememberSaveable { mutableStateOf(initialJob?.isActive == true) }
    var stage by remember { mutableStateOf(initialJob?.stage.orEmpty()) }
    var progress by remember { mutableStateOf(initialJob?.progress ?: 0f) }
    val logs = remember { mutableStateListOf<String>().apply { initialJob?.id?.let { addAll(pkgService.logsFor(it)) } } }
    var apkPath by remember { mutableStateOf<String?>(initialJob?.takeIf { it.state == JobState.SUCCEEDED && it.payload.isNotBlank() }?.payload) }
    // 打包成功后是否展示完成庆祝弹窗
    var showCompleteDialog by remember { mutableStateOf(false) }
    var live2dInstalled by remember { mutableStateOf(Live2dManager.isInstalled(context)) }
    var live2dEnabled by remember(project.path) {
        mutableStateOf(saved.live2dEnabled && Live2dManager.isInstalled(context))
    }
    var lastObservedJobId by remember { mutableStateOf<String?>(initialJob?.id) }
    var handledTerminalJobId by rememberSaveable { mutableStateOf(initialJob?.takeIf { !it.isActive }?.id) }
    var lastFailureMsg by remember {
        mutableStateOf(
            initialJob?.takeIf { !it.isActive && (it.state == JobState.FAILED || it.state == JobState.TIMED_OUT) }
                ?.message.orEmpty()
        )
    }
    val clipboard = LocalClipboardManager.current

    val fullBuildLogText: () -> String = {
        val f = File(ApkBuilder.workDir(context), "build.log")
        val raw = runCatching { if (f.exists() && f.length() > 0) f.readText() else "" }.getOrDefault("")
        BuildErrorParser.selectBuildLogForCopy(logs.joinToString("\n"), raw)
    }
    val exportLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(fullBuildLogText().toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("无法写入所选位置")
                }.isSuccess
                withContext(Dispatchers.Main) {
                    messenger.show(
                        if (ok) t("完整构建日志已导出") else t("导出日志失败"),
                        if (ok) MessageTone.SUCCESS else MessageTone.ERROR,
                    )
                }
            }
        }
    }

    // 页面只订阅内核 JobCenter 快照与日志；切换页面/旋转重进不会丢打包进度与日志。
    LaunchedEffect(Unit) {
        var tick = 0
        while (true) {
            val job = pkgService.currentJob()
            if (job == null) {
                building = false
            } else {
                building = job.isActive
                if (job.id != lastObservedJobId) {
                    lastObservedJobId = job.id
                    logs.clear()
                    if (job.isActive) {
                        lastFailureMsg = ""
                        apkPath = null
                    }
                }
                if (job.stage.isNotBlank()) stage = job.stage
                progress = job.progress.coerceIn(0f, 1f)
                val jl = pkgService.logsFor(job.id)
                if (jl.size != logs.size || jl.lastOrNull() != logs.lastOrNull()) {
                    logs.clear()
                    logs.addAll(jl.takeLast(10000))
                }
                if (!job.isActive && handledTerminalJobId != job.id) {
                    handledTerminalJobId = job.id
                    when (job.state) {
                        JobState.SUCCEEDED -> {
                            lastFailureMsg = ""
                            if (job.payload.isNotBlank()) apkPath = job.payload
                            showCompleteDialog = true
                            messenger.show(job.message.ifEmpty { t("打包完成") }, MessageTone.SUCCESS, SnackbarDuration.Long)
                        }
                        JobState.CANCELLED -> {
                            lastFailureMsg = ""
                            messenger.show(t("打包已取消"), MessageTone.WARNING)
                        }
                        else -> {
                            lastFailureMsg = job.message.ifEmpty { t("打包失败") }
                            messenger.show(lastFailureMsg.lineSequence().first().take(120), MessageTone.ERROR, SnackbarDuration.Long)
                        }
                    }
                }
            }
            if (tick % 8 == 0) {
                val inst = Live2dManager.isInstalled(context)
                live2dInstalled = inst
                if (!inst) live2dEnabled = false
            }
            tick++
            delay(350L)
        }
    }

    fun addLog(s: String) {
        logs.add(s)
        while (logs.size > 10000) logs.removeAt(0)
    }

    fun currentBuildConfig(live2d: Boolean) = ApkBuilder.BuildConfig(
        packageName = packageName.trim(),
        appName = appName.trim(),
        version = version.trim().ifEmpty { "1.0" },
        orientation = orientation,
        iconName = appName.trim(),
        iconPath = iconPath,
        splashPath = splashPath,
        signingMode = signingMode,
        keystorePath = keystorePath,
        keyAlias = keyAlias,
        storePassword = storePassword,
        keyPassword = keyPassword,
        buildMode = buildMode,
        live2dEnabled = live2d,
    )

    fun doBuild() {
        if (!validPackage(packageName)) {
            messenger.show(t("包名格式不正确"), MessageTone.ERROR)
            return
        }
        if (signingMode == "custom" && keystorePath.isBlank()) {
            messenger.show(t("请先导入签名密钥文件"), MessageTone.ERROR)
            return
        }
        if (pkgService.activeJob() != null) {
            messenger.show(t("已有打包任务正在运行，请先取消或等待完成"), MessageTone.WARNING)
            return
        }
        val live2d = live2dEnabled && live2dInstalled
        ApkAssets.save(project.path, ApkAssets.Config(
            appName.trim(), packageName.trim(), version.trim().ifEmpty { "1.0" },
            orientation, iconPath, splashPath,
            signingMode, keystorePath, keyAlias, storePassword, keyPassword, buildMode,
            live2dEnabled = live2d,
        ))
        stage = t("准备中…")
        progress = 0f
        logs.clear()
        apkPath = null
        lastFailureMsg = ""
        try {
            pkgService.startBuild(project, currentBuildConfig(live2d))
            building = true
        } catch (e: Exception) {
            building = false
            val msg = e.message ?: t("启动打包失败")
            logs.add("启动打包失败：$msg")
            messenger.show(msg, MessageTone.ERROR)
        }
    }

    // 选图器：区分选图标 / 选启动图
    var pickingTarget by remember { mutableStateOf("") } // "icon" / "splash"
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || pickingTarget.isEmpty()) return@rememberLauncherForActivityResult
        val target = pickingTarget
        scope.launch {
            val path = ApkAssets.importImage(context, project.path, uri, target)
            if (target == "icon") iconPath = path else splashPath = path
            // 立即持久化，避免选了图还没保存就退出
            ApkAssets.save(project.path, ApkAssets.Config(
                appName, packageName, version, orientation, iconPath, splashPath,
                signingMode, keystorePath, keyAlias, storePassword, keyPassword, buildMode,
                live2dEnabled = live2dEnabled && live2dInstalled,
            ))
            withContext(Dispatchers.Main) {
                messenger.show(if (target == "icon") t("图标已设置") else t("启动图已设置"), MessageTone.SUCCESS)
            }
        }
    }

    // keystore 导入器：复制到公共文档目录 signing/（卸载 App 不丢失）
    val pickKeystore = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    SigningKeys.import(context, uri)
                }
                keystorePath = path
                signingMode = "custom"
                // 尝试从文件名猜别名提示，默认 android
                ApkAssets.save(project.path, ApkAssets.Config(
                    appName, packageName, version, orientation, iconPath, splashPath,
                    signingMode, keystorePath, keyAlias, storePassword, keyPassword, buildMode,
                    live2dEnabled = live2dEnabled && live2dInstalled,
                ))
                withContext(Dispatchers.Main) {
                    messenger.show(t("签名密钥已导入：{0}", File(path).name), MessageTone.SUCCESS)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    messenger.show(t("导入签名密钥失败：{0}", e.message ?: ""), MessageTone.ERROR)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(t("打包 APK")) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !building) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            // ── 外观：图标 + 启动图 ──
            SectionLabel(t("外观"), Modifier.padding(start = 20.dp, top = 12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 图标
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .clip(roundedShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { pickingTarget = "icon"; pickImage.launch("image/*") },
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = remember(iconPath) { if (iconPath.isNotBlank()) runCatching { BitmapFactory.decodeFile(iconPath) }.getOrNull() else null }
                        if (bmp != null) {
                            Image(bmp.asImageBitmap(), contentDescription = t("应用图标"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Icon(Icons.Filled.Image, contentDescription = t("选择图标"), modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(t("图标"), style = MaterialTheme.typography.labelMedium)
                }
                // 启动图
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .height(88.dp)
                            .fillMaxWidth()
                            .clip(roundedShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { pickingTarget = "splash"; pickImage.launch("image/*") },
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = remember(splashPath) { if (splashPath.isNotBlank()) runCatching { BitmapFactory.decodeFile(splashPath) }.getOrNull() else null }
                        if (bmp != null) {
                            Image(bmp.asImageBitmap(), contentDescription = t("启动图"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Icon(Icons.Filled.Image, contentDescription = t("选择启动图"), modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(t("启动图"), style = MaterialTheme.typography.labelMedium)
                }
            }

            // ── 应用信息 ──
            SectionLabel(t("应用信息"), Modifier.padding(start = 20.dp, top = 8.dp))
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                OutlinedTextField(
                    value = appName, onValueChange = { appName = it },
                    label = { Text(t("应用名称")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = packageName, onValueChange = { packageName = it },
                    label = { Text(t("包名")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    isError = !validPackage(packageName),
                    supportingText = if (!validPackage(packageName)) ({ Text(t("需含点，且每段以字母开头，仅字母/数字/下划线")) }) else null,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = version, onValueChange = { version = it },
                    label = { Text(t("版本号")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                )
                Spacer(Modifier.height(14.dp))
                Text(t("屏幕方向"), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                Row {
                    listOf("sensorLandscape" to t("横屏"), "portrait" to t("竖屏"), "sensor" to t("跟随系统")).forEach { (v, label) ->
                        FilterChip(
                            selected = orientation == v,
                            onClick = { orientation = v },
                            label = { Text(label) },
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }

            // ── 构建模式：debug 注入 DocumentsProvider 供 AI 免重打包热修 ──
            SectionLabel(t("构建模式"), Modifier.padding(start = 20.dp, top = 8.dp))
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = buildMode == "release",
                        onClick = { buildMode = "release" },
                        label = { Text(t("Release（正式发布）")) },
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = buildMode == "debug",
                        onClick = { buildMode = "debug" },
                        label = { Text(t("Debug（AI 热修）")) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (buildMode == "debug")
                        t("Debug 模式会给游戏内置调试目录：AI 可直接把脚本写进游戏的私有 game 文件夹，改 bug 无需重新打包，游戏下次启动即生效。适合开发调试。")
                    else
                        t("Release 为标准正式包，不含调试能力。发布给玩家请用此模式。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (buildMode == "debug") MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ── Live2D Core 注入：默认关闭，只有已导入 Core 库才允许开启 ──
            SectionLabel(t("Live2D"), Modifier.padding(start = 20.dp, top = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(t("注入 Live2D Cubism Core 支持"), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (live2dInstalled)
                            t("已导入 Core 库（{0}），开启后随游戏 APK 打包", Live2dManager.installedAbis(context).joinToString("、"))
                        else
                            t("未导入 Live2D Core 库。可在设置中导入 Cubism SDK 后开启，默认不注入。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = live2dEnabled && live2dInstalled,
                    onCheckedChange = { live2dEnabled = it },
                    enabled = live2dInstalled,
                )
            }

            // ── 签名：默认密钥在公共目录；可自制 / 导入 / 选择已有密钥 ──
            SectionLabel(t("签名"), Modifier.padding(start = 20.dp, top = 8.dp))
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                Text(
                    t("密钥保存在应用私有目录（本机加密保护），可在「设置 → GitHub 与密钥保险箱」加密备份到私有仓库。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                // 模式切换
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = signingMode == "auto",
                        onClick = { signingMode = "auto" },
                        label = { Text(t("自动签名")) },
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = signingMode == "custom",
                        onClick = { signingMode = "custom" },
                        label = { Text(t("自定义密钥")) },
                    )
                }
                Spacer(Modifier.height(14.dp))

                if (signingMode == "auto") {
                    Surface(
                        shape = roundedShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.VpnKey, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("自动签名"), style = MaterialTheme.typography.titleSmallEmphasized)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    t("默认密钥：{0}", File(SigningKeys.defaultKeystorePath(context)).name),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = {
                                exportKeystore(context, SigningKeys.defaultKeystorePath(context)) { msg ->
                                    messenger.show(msg, MessageTone.ERROR)
                                }
                            }) {
                                Icon(Icons.Filled.Share, contentDescription = t("导出签名密钥"))
                            }
                        }
                    }
                } else {
                    // 密钥来源：自制 / 导入 / 从公共目录选择
                    Text(t("密钥来源"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { showGenKeyDialog = true },
                            modifier = Modifier.weight(1f),
                        ) { Text(t("自制")) }
                        Button(
                            onClick = { pickKeystore.launch("*/*") },
                            modifier = Modifier.weight(1f),
                        ) { Text(t("导入")) }
                        OutlinedButton(
                            onClick = { showPickPublicKeyDialog = true },
                            modifier = Modifier.weight(1f),
                        ) { Text(t("已有")) }
                    }
                    Spacer(Modifier.height(12.dp))

                    if (keystorePath.isNotBlank()) {
                        Surface(
                            shape = roundedShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.VpnKey, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(File(keystorePath).name, style = MaterialTheme.typography.titleSmallEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(t("已就绪"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = {
                                    exportKeystore(context, keystorePath) { msg -> messenger.show(msg, MessageTone.ERROR) }
                                }) { Icon(Icons.Filled.Share, contentDescription = t("导出签名密钥")) }
                                IconButton(onClick = {
                                    if (SigningKeys.delete(keystorePath)) {
                                        keystorePath = ""
                                        messenger.show(t("密钥已删除"), MessageTone.SUCCESS)
                                    }
                                }) { Icon(Icons.Filled.Delete, contentDescription = t("删除密钥")) }
                            }
                        }
                    } else {
                        Text(t("尚未选择密钥，打包时会失败"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(14.dp))

                    Text(t("签名凭据"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = keyAlias, onValueChange = { keyAlias = it },
                        label = { Text(t("密钥别名")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = storePassword, onValueChange = { storePassword = it },
                        label = { Text(t("密钥库密码")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = keyPassword, onValueChange = { keyPassword = it },
                        label = { Text(t("别名密码")) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            when {
                building -> {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Text(stage, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(12.dp))
                        LogBox(logs, title = t("构建日志"), fullLines = logs, onExport = { exportLogLauncher.launch("RenPyndIDE-build.log") })
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = {
                                pkgService.cancelCurrent()
                                stage = t("正在取消打包…")
                                addLog(t("正在终止打包/编译子进程树…"))
                            },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) {
                            Text(t("取消打包（终止全部子进程）"))
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }

                lastFailureMsg.isNotBlank() -> {
                    val displayErrors = remember(logs.size, lastFailureMsg, logs.lastOrNull()) {
                        BuildErrorParser.fromLogLines(logs).ifEmpty { listOf(lastFailureMsg) }
                    }
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = roundedShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(t("打包失败原因"), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.height(8.dp))
                                SelectionContainer {
                                    Text(
                                        text = displayErrors.joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(fullBuildLogText()))
                                            messenger.show(t("完整构建日志已复制"), MessageTone.SUCCESS)
                                        },
                                        modifier = Modifier.weight(1f).height(48.dp),
                                    ) { Text(t("复制完整日志"), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    Button(
                                        onClick = { exportLogLauncher.launch("RenPyndIDE-build.log") },
                                        modifier = Modifier.weight(1f).height(48.dp),
                                    ) { Text(t("导出 build.log"), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        LogBox(
                            logs,
                            title = t("构建日志"),
                            fullLines = logs,
                            onExport = { exportLogLauncher.launch("RenPyndIDE-build.log") },
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { doBuild() },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                        ) { Text(t("重新打包")) }
                        Spacer(Modifier.height(24.dp))
                    }
                }

                apkPath != null -> {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        // ── 完成态卡片：图标 + 应用名 + 包名/版本 + 文件名 ──
                        Surface(
                            modifier = Modifier.fillMaxWidth().clickable { showCompleteDialog = true },
                            shape = roundedShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(roundedShape(16.dp))
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val bmp = remember(iconPath) {
                                        if (iconPath.isNotBlank()) runCatching { BitmapFactory.decodeFile(iconPath) }.getOrNull() else null
                                    }
                                    if (bmp != null) {
                                        Image(bmp.asImageBitmap(), contentDescription = t("应用图标"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    } else {
                                        Icon(Icons.Filled.Android, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(30.dp))
                                    }
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(appName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                                    Spacer(Modifier.height(2.dp))
                                    Text("$packageName  ·  v$version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    Spacer(Modifier.height(2.dp))
                                    Text(apkPath!!.substringAfterLast("/"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Button(onClick = { installApk(context, apkPath!!) { msg -> messenger.show(msg, MessageTone.ERROR, duration = SnackbarDuration.Long) } }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text(t("安装"))
                            }
                            Spacer(Modifier.width(10.dp))
                            Button(onClick = { shareApk(context, apkPath!!) { msg -> messenger.show(msg, MessageTone.ERROR, duration = SnackbarDuration.Long) } }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp)); Text(t("分享"))
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        LogBox(logs, title = t("构建日志"), fullLines = logs, onExport = { exportLogLauncher.launch("RenPyndIDE-build.log") })
                        Spacer(Modifier.height(24.dp))
                    }
                }

                !bootstrapInstalled || !toolReady -> {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        if (toolState.phase == BuildToolchainInstaller.Phase.INSTALLING) {
                            Text(toolState.stage, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(12.dp))
                            InstallSegments(toolState.steps)
                        } else if (toolState.phase == BuildToolchainInstaller.Phase.FAILED) {
                            Text(toolState.error ?: t("安装失败"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                scope.launch {
                                    if (!bootstrapInstalled) {
                                        addLog(t("安装 Termux 运行环境…"))
                                        val ok = TermuxBootstrap.install(context)
                                        bootstrapInstalled = TermuxBootstrap.isInstalled(context)
                                        if (!ok) { addLog(t("Termux 安装失败")); return@launch }
                                        addLog(t("Termux 环境就绪"))
                                    }
                                    addLog(t("安装打包工具链…"))
                                    BuildToolchainInstaller.install { ok ->
                                        scope.launch(Dispatchers.Main) { addLog(if (ok) t("工具链就绪") else t("工具链安装失败，请看日志")) }
                                    }
                                }
                            },
                            enabled = toolState.phase != BuildToolchainInstaller.Phase.INSTALLING,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (toolState.phase == BuildToolchainInstaller.Phase.INSTALLING) t("安装中…") else t("安装构建环境"))
                        }
                        if (toolState.logTail.isNotBlank()) {
                            Spacer(Modifier.height(12.dp))
                            LogBox(listOf(toolState.logTail), title = t("安装日志"))
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }

                else -> {
                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Button(
                            onClick = { doBuild() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Android, contentDescription = null)
                            Spacer(Modifier.width(8.dp)); Text(t("开始打包"))
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    // ── 打包完成庆祝弹窗（MD3 Expressive）──
    if (showCompleteDialog && apkPath != null) {
        BuildCompleteDialog(
            appName = appName,
            packageName = packageName,
            version = version,
            iconPath = iconPath,
            apkPath = apkPath!!,
            onInstall = { installApk(context, apkPath!!) { msg -> messenger.show(msg, MessageTone.ERROR, duration = SnackbarDuration.Long) } },
            onShare = { shareApk(context, apkPath!!) { msg -> messenger.show(msg, MessageTone.ERROR, duration = SnackbarDuration.Long) } },
            onDismiss = { showCompleteDialog = false },
        )
    }

    // ── 自制密钥弹窗 ──
    if (showGenKeyDialog) {
        GenerateKeyDialog(
            onDismiss = { showGenKeyDialog = false },
            onGenerate = { spec ->
                scope.launch {
                    try {
                        val path = withContext(Dispatchers.IO) { SigningKeys.generate(context, spec) }
                        keystorePath = path
                        signingMode = "custom"
                        keyAlias = spec.alias
                        storePassword = spec.storePassword
                        keyPassword = spec.keyPassword
                        ApkAssets.save(project.path, ApkAssets.Config(
                            appName, packageName, version, orientation, iconPath, splashPath,
                            signingMode, keystorePath, keyAlias, storePassword, keyPassword, buildMode,
                            live2dEnabled = live2dEnabled && live2dInstalled,
                        ))
                        showGenKeyDialog = false
                        messenger.show(t("密钥已生成：{0}", File(path).name), MessageTone.SUCCESS)
                    } catch (e: Exception) {
                        messenger.show(t("生成密钥失败：{0}", e.message ?: ""), MessageTone.ERROR, SnackbarDuration.Long)
                    }
                }
            },
        )
    }

    // ── 从公共目录选择已有密钥 ──
    if (showPickPublicKeyDialog) {
        PickPublicKeyDialog(
            onDismiss = { showPickPublicKeyDialog = false },
            onPick = { path ->
                keystorePath = path
                signingMode = "custom"
                showPickPublicKeyDialog = false
                messenger.show(t("已选择密钥：{0}", File(path).name), MessageTone.SUCCESS)
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

private fun apkUri(context: Context, path: String): android.net.Uri =
    androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", java.io.File(path))

private fun installApk(context: Context, path: String, onError: (String) -> Unit) {
    com.renpy.mobile.installer.SilentInstaller.installApk(context, path, onError)
}

private fun shareApk(context: Context, path: String, onError: (String) -> Unit) {
    try {
        val uri = apkUri(context, path)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, t("分享 APK")))
    } catch (e: Exception) {
        onError("分享失败：${e.message}")
    }
}

/** 导出签名密钥（二进制），供用户备份。密钥是敏感文件，务必提醒妥善保管。 */
private fun exportKeystore(context: Context, path: String, onError: (String) -> Unit) {
    try {
        val uri = apkUri(context, path)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, File(path).name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, t("导出签名密钥")))
    } catch (e: Exception) {
        onError("导出失败：${e.message}")
    }
}

/** 自制密钥：填写参数，用 keytool 在公共目录生成。 */
@Composable
private fun GenerateKeyDialog(
    onDismiss: () -> Unit,
    onGenerate: (SigningKeys.GenerateSpec) -> Unit,
) {
    var fileName by remember { mutableStateOf("my-release.jks") }
    var alias by remember { mutableStateOf("android") }
    var storePass by remember { mutableStateOf("") }
    var keyPass by remember { mutableStateOf("") }
    var org by remember { mutableStateOf("RenPyndIDE") }
    var years by remember { mutableStateOf("20") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("自制签名密钥")) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(t("生成的密钥存于公共文档目录，请务必备份并牢记密码。"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = fileName, onValueChange = { fileName = it }, label = { Text(t("文件名")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text(t("密钥别名")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = storePass, onValueChange = { storePass = it }, label = { Text(t("密钥库密码")) }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), isError = storePass.isNotEmpty() && storePass.length < 6)
                Text(t("密码至少 6 个字符"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = keyPass, onValueChange = { keyPass = it }, label = { Text(t("别名密码（留空同库密码）")) }, modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(), isError = keyPass.isNotEmpty() && keyPass.length < 6)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = org, onValueChange = { org = it }, label = { Text(t("组织名称")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = years, onValueChange = { years = it }, label = { Text(t("有效期（年）")) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onGenerate(SigningKeys.GenerateSpec(
                    fileName = fileName.trim().ifEmpty { "my-release.jks" },
                    alias = alias.trim().ifEmpty { "android" },
                    storePassword = storePass,
                    keyPassword = keyPass.ifEmpty { storePass },
                    organization = org.trim().ifEmpty { "RenPyndIDE" },
                    validityYears = years.toIntOrNull() ?: 20,
                ))
            }) { Text(t("生成")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("取消")) } },
    )
}

/** 从 App 私有目录选择已保存（含自动迁入历史密钥）的密钥。 */
@Composable
private fun PickPublicKeyDialog(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val context = LocalContext.current
    val keys = remember(context) { SigningKeys.list(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("已保存的签名密钥")) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(SigningKeys.dir(context).absolutePath, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                if (keys.isEmpty()) {
                    Text(t("暂无已导入的密钥文件（可导入或新建，将存于私有目录）"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    keys.forEach { f ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onPick(f.absolutePath) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.VpnKey, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text(f.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t("关闭")) } },
    )
}
