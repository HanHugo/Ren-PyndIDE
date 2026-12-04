package com.renpy.mobile.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.renpy.mobile.model.ProjectTemplate
import com.renpy.mobile.model.ProjectTemplates
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.i18n.t
import java.io.File
import com.renpy.mobile.ui.theme.roundedShape

/**
 * 新建项目 —— 独立全屏页面（不是弹窗）。
 * 4 步向导：1) 选示例 → 2) 填信息（图标/背景图/包名/名称）→ 3) 选目录 → 4) 完成。
 * 创建成功后由 [onCreated] 交给导航层打开编辑器。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProjectScreen(
    onBack: () -> Unit,
    onCreated: (ProjectInfo) -> Unit,
    onOpenSdkManager: () -> Unit = {},
) {
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    var step by remember { mutableIntStateOf(0) }
    var forward by remember { mutableStateOf(true) }

    var template by remember { mutableStateOf(ProjectTemplates.ALL.first()) }
    var projectName by remember { mutableStateOf("MyFirstGame") }
    var appName by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf(suggestPackage("MyFirstGame")) }
    // 包名默认跟随项目名自动生成；用户手动改过之后不再覆盖。
    var packageEdited by remember { mutableStateOf(false) }
    var iconPath by remember { mutableStateOf("") }
    var splashPath by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val stepTitles = listOf(t("选示例"), t("填信息"), t("选目录"), t("完成"))

    var pickingTarget by remember { mutableStateOf("") }
    val cacheDir = remember { File(context.cacheDir, "new-project-assets").also { it.mkdirs() } }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null || pickingTarget.isEmpty()) return@rememberLauncherForActivityResult
        val target = pickingTarget
        try {
            val dest = File(cacheDir, "$target.png")
            context.contentResolver.openInputStream(uri).use { input ->
                dest.outputStream().use { out -> input?.copyTo(out) }
            }
            if (target == "icon") iconPath = dest.absolutePath else splashPath = dest.absolutePath
        } catch (e: Exception) {
            error = t("读取图片失败：{0}", e.message ?: "")
        }
    }

    /** 把名称/包名顺延到未占用的值并写回状态（自动填充）。 */
    fun applyAutoFill() {
        val finalName = ProjectManager.suggestAvailableName(context, projectName.trim())
        val basePkg = if (!packageEdited) suggestPackage(finalName) else packageName.trim()
        val finalPkg = ProjectManager.suggestAvailablePackage(context, basePkg)
        projectName = finalName
        packageName = finalPkg
    }

    fun doCreate() {
        error = null
        try {
            // 创建前做最后一道自动填充，确保名称/包名均未占用。
            applyAutoFill()
            val info = ProjectManager.createProject(
                context = context,
                name = projectName.trim(),
                templateId = template.id,
                appName = appName.trim(),
                packageName = packageName.trim(),
                iconPath = iconPath,
                splashPath = splashPath,
            )
            onCreated(info)
        } catch (e: Exception) {
            error = e.message ?: t("创建失败")
        }
    }

    val spatial: FiniteAnimationSpec<IntOffset> = MaterialTheme.motionScheme.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = MaterialTheme.motionScheme.defaultEffectsSpec()

    val nameTrimmed = projectName.trim()
    // 格式合法即可继续；重名/重包名不阻断，改为自动顺延填充（见 applyAutoFill）。
    val nameOk = ProjectManager.isValidName(nameTrimmed)
    val packageOk = validPackage(packageName)
    // 冲突时预告将自动改成的值，让用户有预期。
    val nameAutoFill = if (nameOk && ProjectManager.exists(context, nameTrimmed))
        ProjectManager.suggestAvailableName(context, nameTrimmed) else null
    val packageAutoFill = if (packageOk && ProjectManager.packageOwner(context, packageName) != null)
        ProjectManager.suggestAvailablePackage(context, packageName) else null
    val canNext = when (step) { 0 -> true; 1 -> nameOk && packageOk; else -> true }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(t("新建项目"), style = MaterialTheme.typography.titleLarge)
                        Text(stepTitles.getOrElse(step) { "" }, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            StepIndicator(current = step, total = stepTitles.size)
            Spacer(Modifier.height(20.dp))

            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    if (forward) {
                        (slideInHorizontally(spatial) { it / 6 } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { -it / 6 } + fadeOut(effects))
                    } else {
                        (slideInHorizontally(spatial) { -it / 6 } + fadeIn(effects)) togetherWith
                            (slideOutHorizontally(spatial) { it / 6 } + fadeOut(effects))
                    }
                },
                label = "newProjectStep",
                modifier = Modifier.weight(1f),
            ) { currentStep ->
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    when (currentStep) {
                        0 -> TemplateStep(template, { template = it }, onOpenSdkManager)
                        1 -> InfoStep(
                            projectName, { newName ->
                                projectName = newName
                                // 包名随项目名自动生成，除非用户已手动改过包名。
                                if (!packageEdited) packageName = suggestPackage(newName.trim())
                            },
                            appName, { appName = it },
                            packageName, { packageName = it; packageEdited = true },
                            iconPath, splashPath,
                            onPickIcon = { pickingTarget = "icon"; pickImage.launch("image/*") },
                            onPickSplash = { pickingTarget = "splash"; pickImage.launch("image/*") },
                            nameOk, packageOk, nameAutoFill, packageAutoFill,
                        )
                        2 -> DirectoryStep(projectName)
                        3 -> FinishStep(projectName, template, error)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                if (step > 0) {
                    TextButton(onClick = { forward = false; step-- }) { Text(t("上一步")) }
                } else {
                    TextButton(onClick = onBack) { Text(t("取消")) }
                }
                Spacer(Modifier.weight(1f))
                if (step < stepTitles.lastIndex) {
                    Button(onClick = {
                        // 离开「填信息」时把冲突的名称/包名自动顺延填充。
                        if (step == 1) applyAutoFill()
                        forward = true; step++
                    }, enabled = canNext) { Text(t("下一步")) }
                } else {
                    Button(onClick = { doCreate() }) { Text(t("创建并打开")) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StepIndicator(current: Int, total: Int) {
    Row(modifier = Modifier.fillMaxWidth()) {
        for (i in 0 until total) {
            val active = i == current
            val done = i < current
            val barColor = when {
                active || done -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
            Box(modifier = Modifier.weight(if (active) 2f else 1f).height(5.dp).clip(CircleShape).background(barColor))
            if (i < total - 1) Spacer(Modifier.width(6.dp))
        }
    }
}

@Composable
private fun TemplateStep(selected: ProjectTemplate, onSelect: (ProjectTemplate) -> Unit, onOpenSdkManager: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t("选择一个起点，之后仍可调整。"), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        ProjectTemplates.ALL.forEach { tpl ->
            val chosen = tpl.id == selected.id
            val container = if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
            val content = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onSelect(tpl) },
                shape = roundedShape(18.dp), color = container) {
                Row(modifier = Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(42.dp).clip(roundedShape(13.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                        Icon(tpl.icon, contentDescription = null, tint = content)
                    }
                    Spacer(Modifier.width(13.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tpl.name, style = MaterialTheme.typography.titleSmall, color = content)
                            tpl.tags.take(1).forEach { tag ->
                                Spacer(Modifier.width(6.dp))
                                Text(tag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Text(tpl.desc, style = MaterialTheme.typography.bodySmall, color = content)
                    }
                    if (chosen) Icon(Icons.Filled.Check, contentDescription = t("已选择"), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (selected.requiresLive2d) {
            Spacer(Modifier.height(12.dp))
            Surface(modifier = Modifier.fillMaxWidth(), shape = roundedShape(16.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(t("需先在 SDK 管理器导入 Cubism Core，打包时会自动注入。"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onOpenSdkManager) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t("打开 SDK 管理器"))
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoStep(
    projectName: String, onProjectName: (String) -> Unit,
    appName: String, onAppName: (String) -> Unit,
    packageName: String, onPackageName: (String) -> Unit,
    iconPath: String, splashPath: String,
    onPickIcon: () -> Unit, onPickSplash: () -> Unit,
    nameOk: Boolean, packageOk: Boolean,
    nameAutoFill: String? = null, packageAutoFill: String? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t("设置应用信息与图标，之后可在打包页修改。"), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Row {
            ImagePickerTile(t("应用图标"), iconPath, onPickIcon, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            ImagePickerTile(t("启动背景图"), splashPath, onPickSplash, Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(value = projectName, onValueChange = onProjectName,
            label = { Text(t("项目名称（目录名）")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            isError = !nameOk, supportingText = {
                when {
                    !nameOk -> Text(t("名称非法（字母/数字/下划线/连字符，1-40 位）"))
                    nameAutoFill != null -> Text(t("重名，将自动使用：{0}", nameAutoFill))
                    else -> Text(t("包名将自动生成：{0}", suggestPackage(projectName.trim())))
                }
            })
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = appName, onValueChange = onAppName,
            label = { Text(t("应用名称")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(value = packageName, onValueChange = onPackageName,
            label = { Text(t("包名")) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            isError = !packageOk, supportingText = {
                when {
                    !packageOk -> Text(t("需含点，且每段以字母开头，仅字母/数字/下划线"))
                    packageAutoFill != null -> Text(t("重名，将自动使用：{0}", packageAutoFill))
                }
            })
    }
}

@Composable
private fun ImagePickerTile(label: String, path: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val bitmap = remember(path) { if (path.isNotBlank() && File(path).exists()) BitmapFactory.decodeFile(path) else null }
    Column(modifier = modifier.clip(roundedShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .clickable(onClick = onClick).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.size(56.dp).clip(roundedShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), contentDescription = null,
                modifier = Modifier.size(56.dp), contentScale = ContentScale.Crop)
            else Icon(Icons.Filled.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(if (path.isNotBlank()) t("已选择") else t("点击选择"), style = MaterialTheme.typography.labelSmall,
            color = if (path.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DirectoryStep(name: String) {
    val context = LocalContext.current
    val path = "${ProjectManager.projectsRoot(context).absolutePath}/${name.trim()}"
    val rootLabel = when (ProjectManager.rootKind(context)) {
        ProjectManager.RootKind.PRIVATE -> t("App 私有目录")
        ProjectManager.RootKind.PUBLIC -> t("公共文档目录")
        ProjectManager.RootKind.CUSTOM -> t("自选文件夹")
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(t("选择项目保存位置，也可在「设置 → 项目存储」中更改。"), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Surface(modifier = Modifier.fillMaxWidth(), shape = roundedShape(18.dp),
            color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(rootLabel, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(t("当前使用上方显示的位置。要更换请先在设置里修改「项目存储」。"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FinishStep(name: String, template: ProjectTemplate, error: String? = null) {
    val context = LocalContext.current
    val path = "${ProjectManager.projectsRoot(context).absolutePath}/${name.trim()}"
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t("准备就绪"), style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(16.dp))
        SummaryRow(t("名称"), name)
        SummaryRow(t("示例"), template.name)
        SummaryRow(t("位置"), path)
        if (error != null) {
            Spacer(Modifier.height(12.dp))
            Text("创建失败：$error", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(56.dp))
        Text(value, style = MaterialTheme.typography.bodyMediumEmphasized, color = MaterialTheme.colorScheme.onSurface)
    }
}
