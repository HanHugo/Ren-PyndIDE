package com.renpy.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.core.extension.ExtSeverity
import com.renpy.mobile.core.extension.InstalledExtension
import com.renpy.mobile.core.extension.MarketEntry
import com.renpy.mobile.core.extension.MarketIndex
import com.renpy.mobile.extension.ExtensionService
import com.renpy.mobile.extension.PendingInstall
import com.renpy.mobile.extension.UninstallResult
import com.renpy.mobile.i18n.t
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Ren’Py 原生「扩展」页（替代已删除的 Android 代码插件）。
 * UI 规范见 docs/ui-extensions-m3e-brief.md（material-3-expressive skill，Foundational 强度）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExtensionsScreen(
    initialProject: ProjectInfo? = null,
    sharedZipUri: android.net.Uri? = null,
    onSharedZipConsumed: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()

    var projects by remember { mutableStateOf(ProjectManager.listProjects(context)) }
    var selectedProject by remember { mutableStateOf<ProjectInfo?>(initialProject ?: projects.firstOrNull()) }
    val service = remember(selectedProject?.path) {
        selectedProject?.let { ExtensionService(context, File(it.path)) }
    }

    var tab by rememberSaveable { mutableIntStateOf(0) } // 0=已安装 1=精选与导入
    val installedListState = rememberLazyListState()
    val marketListState = rememberLazyListState()
    val reselectTick = LocalReselectTick.current
    var lastTick by remember { mutableIntStateOf(reselectTick) }
    LaunchedEffect(reselectTick) {
        if (reselectTick != lastTick) {
            lastTick = reselectTick
            installedListState.scrollToItem(0)
            marketListState.scrollToItem(0)
        }
    }
    var installed by remember { mutableStateOf<List<InstalledExtension>>(emptyList()) }
    var loadingInstalled by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingInstall?>(null) }
    var pureOnly by remember { mutableStateOf(false) }
    var uninstallTarget by remember { mutableStateOf<InstalledExtension?>(null) }
    var modifiedBlock by remember { mutableStateOf<Pair<InstalledExtension, List<String>>?>(null) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlInput by remember { mutableStateOf("") }
    var showMarketUrlDialog by remember { mutableStateOf(false) }
    var marketUrlInput by remember { mutableStateOf("") }

    var marketIndex by remember { mutableStateOf<MarketIndex?>(null) }
    var marketLoading by remember { mutableStateOf(false) }

    // 外部「分享/打开」的 Ren'Py 扩展 zip 或 .rpy：自动解析并弹出安装预览，用户确认后才落盘
    LaunchedEffect(sharedZipUri, service) {
        val uri = sharedZipUri ?: return@LaunchedEffect
        val svc = service
        if (svc == null) {
            messenger.show(t("请先创建或选择一个项目，再导入扩展"), MessageTone.WARNING)
            onSharedZipConsumed()
            return@LaunchedEffect
        }
        busy = true
        try {
            val inspected = withContext(Dispatchers.IO) { svc.inspectUri(uri) }
            pureOnly = false
            pending = inspected
        } catch (e: Exception) {
            messenger.show(e.message ?: t("无法解析扩展包"), MessageTone.ERROR)
        } finally {
            busy = false
            onSharedZipConsumed()
        }
    }
    var marketError by remember { mutableStateOf<String?>(null) }
    var marketQuery by remember { mutableStateOf("") }
    var marketUrlSaved by remember { mutableStateOf(service?.getMarketIndexUrl().orEmpty()) }

    val openFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val svc = service ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            runCatching { svc.inspectUri(uri) }
                .onSuccess { p ->
                    pureOnly = false
                    pending = p
                }
                .onFailure { e ->
                    messenger.show(e.message ?: t("无法解析扩展包"), MessageTone.ERROR)
                }
            busy = false
        }
    }

    fun refreshInstalled() {
        val svc = service ?: return
        loadingInstalled = true
        scope.launch {
            runCatching { svc.listInstalled() }
                .onSuccess { installed = it }
                .onFailure { e -> messenger.show(e.message ?: t("读取扩展列表失败"), MessageTone.ERROR) }
            loadingInstalled = false
        }
    }

    fun loadMarket(rawUrl: String, save: Boolean) {
        val svc = service ?: return
        marketLoading = true
        marketError = null
        scope.launch {
            runCatching { svc.fetchMarketIndex(rawUrl) }
                .onSuccess { (normalized, idx) ->
                    marketIndex = idx
                    marketUrlSaved = normalized
                    marketUrlInput = normalized
                    if (save) svc.setMarketIndexUrl(normalized)
                }
                .onFailure { e ->
                    marketIndex = null
                    marketError = e.message ?: t("加载精选索引失败")
                }
            marketLoading = false
        }
    }

    LaunchedEffect(selectedProject?.path) {
        refreshInstalled()
        val saved = service?.getMarketIndexUrl().orEmpty()
        marketUrlSaved = saved
        marketUrlInput = saved
        if (saved.isNotBlank()) loadMarket(saved, save = false)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(t("Ren’Py 扩展"), style = MaterialTheme.typography.titleLargeEmphasized)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                actions = { GlobalPreviewNavAction() },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 目标项目选择：扩展必须落到具体项目的 game/ 目录
                Box {
                    var menuOpen by remember { mutableStateOf(false) }
                    OutlinedButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = selectedProject?.let { "${t("安装到")}：${it.name}" } ?: t("请先选择目标项目"),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (projects.isEmpty()) {
                            DropdownMenuItem(text = { Text(t("还没有项目，请先去新建项目")) }, onClick = {})
                        } else {
                            projects.forEach { p ->
                                DropdownMenuItem(
                                    text = { Text(p.name) },
                                    onClick = {
                                        menuOpen = false
                                        selectedProject = p
                                        installed = emptyList()
                                    },
                                )
                            }
                        }
                    }
                }

                // 视图切换：M3 Expressive ToggleButton 默认形状在选中态由圆角 morph 为方形
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ToggleButton(
                        checked = tab == 0,
                        onCheckedChange = { tab = 0 },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(t("已安装")) }
                    ToggleButton(
                        checked = tab == 1,
                        onCheckedChange = { tab = 1 },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(t("精选与导入")) }
                }

                if (service == null) {
                    Spacer(Modifier.height(24.dp))
                    Text(t("请先创建或打开一个 Ren’Py 项目后再安装扩展。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("返回")) }
                } else if (tab == 0) {
                    InstalledHeader(
                        count = installed.size,
                        busy = busy || loadingInstalled,
                        onImport = { openFileLauncher.launch(arrayOf("*/*")) },
                        onRefresh = { refreshInstalled() },
                    )
                }
            }

            if (service != null && tab == 0) {
                LazyColumn(
                    state = installedListState,
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (loadingInstalled && installed.isEmpty()) {
                        item {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                LoadingIndicator(modifier = Modifier.size(40.dp))
                            }
                        }
                    } else if (installed.isEmpty()) {
                        item {
                            EmptyInstalledState(
                                busy = busy,
                                onImport = { openFileLauncher.launch(arrayOf("*/*")) },
                                onGoMarket = { tab = 1 },
                            )
                        }
                    } else {
                        items(installed, key = { it.id }) { ext ->
                            InstalledExtRow(
                                ext = ext,
                                enabledToggle = { enable ->
                                    val svc = service ?: return@InstalledExtRow
                                    busy = true
                                    scope.launch {
                                        runCatching { withContext(Dispatchers.IO) { svc.setEnabled(ext.id, enable) } }
                                            .onSuccess {
                                                refreshInstalled()
                                                messenger.show(
                                                    if (enable) t("已启用 ${ext.name}") else t("已停用 ${ext.name}（脚本已移出 game/ 目录）"),
                                                    MessageTone.SUCCESS,
                                                )
                                            }
                                            .onFailure { e -> messenger.show(e.message ?: t("切换失败"), MessageTone.ERROR) }
                                        busy = false
                                    }
                                },
                                onUninstall = { uninstallTarget = ext },
                            )
                        }
                    }
                }
            } else if (service != null) {
                LazyColumn(
                    state = marketListState,
                    modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth().weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        // 本页唯一主按钮（Filled，primary）
                        Button(
                            onClick = { openFileLauncher.launch(arrayOf("*/*")) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(t("导入本地扩展包（.zip / .rpy）"), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    item {
                        OutlinedButton(
                            onClick = { showUrlDialog = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            shape = RoundedCornerShape(18.dp),
                        ) {
                            Icon(Icons.Filled.Link, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(t("从下载链接安装"))
                        }
                    }
                    item {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t("精选索引"), style = MaterialTheme.typography.titleMediumEmphasized)
                                Text(
                                    text = if (marketUrlSaved.isBlank()) t("未配置索引源 · 可填 owner/repo 或 index.json 链接")
                                    else marketUrlSaved,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = { showMarketUrlDialog = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(t("设置"))
                            }
                            if (marketUrlSaved.isNotBlank()) {
                                IconButton(
                                    onClick = { loadMarket(marketUrlSaved, save = true) },
                                    enabled = !marketLoading,
                                    modifier = Modifier.size(48.dp),
                                ) { Icon(Icons.Filled.Refresh, contentDescription = t("刷新精选")) }
                            }
                        }
                    }

                    if (marketLoading) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                horizontalArrangement = Arrangement.Center,
                            ) { LoadingIndicator(modifier = Modifier.size(36.dp)) }
                        }
                    } else if (marketError != null) {
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        marketError!!,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    TextButton(onClick = { loadMarket(marketUrlInput, save = false) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text(t("重试"), color = MaterialTheme.colorScheme.onErrorContainer)
                                    }
                                }
                            }
                        }
                    } else if (marketIndex != null) {
                        val filtered = marketIndex!!.entries.filter { e ->
                            marketQuery.isBlank() || e.name.contains(marketQuery, true) ||
                                e.description.contains(marketQuery, true) || e.id.contains(marketQuery, true)
                        }
                        if (marketIndex!!.entries.isNotEmpty()) {
                            item {
                                OutlinedTextField(
                                    value = marketQuery,
                                    onValueChange = { marketQuery = it },
                                    singleLine = true,
                                    label = { Text(t("筛选精选扩展")) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                )
                            }
                        }
                        if (filtered.isEmpty()) {
                            item {
                                Text(
                                    t("精选列表中暂无匹配的扩展"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                        items(filtered, key = { it.id }) { entry ->
                            MarketEntryRow(
                                entry = entry,
                                alreadyInstalled = installed.any { it.id == entry.id },
                                enabled = !busy,
                                onInstall = {
                                    busy = true
                                    scope.launch {
                                        runCatching { service!!.inspectMarketEntry(entry) }
                                            .onSuccess { p -> pureOnly = false; pending = p }
                                            .onFailure { e -> messenger.show(e.message ?: t("下载扩展失败"), MessageTone.ERROR) }
                                        busy = false
                                    }
                                },
                            )
                        }
                    } else {
                        item {
                            Text(
                                if (marketUrlSaved.isBlank()) t("当前为纯本地导入模式（已清空精选索引地址）。可直接导入本地 zip/文件夹/.rpy，或在上方「设置」恢复官方精选源。")
                                else t("官方精选源已连接，目前还没有审核上架的扩展（不放假数据）。你可以直接用上方「导入」安装本地扩展包。"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    // 安装前体检预览 BottomSheet
    pending?.let { p ->
        ModalBottomSheet(
            onDismissRequest = { if (!busy) pending = null },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            val canInstall = p.report.conflicts.isEmpty() &&
                p.report.runtimeMissing.isEmpty() &&
                (p.report.binaries.isEmpty() || pureOnly) && !busy
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(t("安装前检查"), style = MaterialTheme.typography.headlineSmallEmphasized)
                Text(p.pkg.manifest.name, style = MaterialTheme.typography.titleLargeEmphasized)
                Text(
                    "v${p.pkg.manifest.version} · ${p.pkg.manifest.id}\n${p.sourceLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    t("将写入 ${p.pkg.gameFiles.size} 个文件到当前项目的 game/ 目录") +
                        if (p.pkg.gameFiles.count { it.transcodedToUtf8 } > 0)
                            "（其中 ${p.pkg.gameFiles.count { it.transcodedToUtf8 }} 个非 UTF-8 脚本已自动转码）" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (p.report.conflicts.isNotEmpty()) {
                    ErrorBlock(
                        title = t("存在同名 label / screen 冲突（Ren’Py 编译会失败）"),
                        items = p.report.conflicts,
                    )
                }
                if (p.report.runtimeMissing.isNotEmpty()) {
                    ErrorBlock(
                        title = t("缺少扩展所需的原生运行时包，暂不能直接安装"),
                        items = p.report.runtimeMissing,
                    )
                }
                if (p.report.binaries.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                t("包含 ${p.report.binaries.size} 个原生二进制组件（手机端不可执行）"),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            p.report.binaries.take(5).forEach { path ->
                                Text(path, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(t("仅安装纯脚本/资源部分"), modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                                Switch(checked = pureOnly, onCheckedChange = { pureOnly = it })
                            }
                        }
                    }
                }
                if (p.report.overwriteExisting.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                t("将覆盖 ${p.report.overwriteExisting.size} 个已有文件（会自动备份，卸载时可恢复）"),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            p.report.overwriteExisting.take(8).forEach { f ->
                                Text("game/$f", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                            if (p.report.overwriteExisting.size > 8) {
                                Text(t("…等共 ${p.report.overwriteExisting.size} 个"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                        }
                    }
                }
                val warnings = p.report.findings.filter { it.severity == ExtSeverity.WARN }
                if (warnings.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(t("脚本静态扫描提示（未执行代码）"), style = MaterialTheme.typography.titleMedium)
                            warnings.take(6).forEach { w ->
                                Text("• ${w.message}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (warnings.size > 6) Text("…另有 ${warnings.size - 6} 条", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { pending = null },
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(t("取消")) }
                    Spacer(Modifier.width(12.dp))
                    Button(
                        onClick = {
                            val svc = service ?: return@Button
                            busy = true
                            scope.launch {
                                runCatching { svc.install(p, allowPureScriptsOnly = pureOnly) }
                                    .onSuccess { written ->
                                        pending = null
                                        refreshInstalled()
                                        tab = 0
                                        messenger.show(t("已安装到项目：写入 ${written.size} 个文件"), MessageTone.SUCCESS)
                                    }
                                    .onFailure { e -> messenger.show(e.message ?: t("安装失败，已自动回滚"), MessageTone.ERROR) }
                                busy = false
                            }
                        },
                        enabled = canInstall,
                        modifier = Modifier.heightIn(min = 52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(if (busy) t("处理中…") else t("确认安装"))
                    }
                }
            }
        }
    }

    // 普通卸载确认
    uninstallTarget?.let { ext ->
        AlertDialog(
            onDismissRequest = { uninstallTarget = null },
            title = { Text(t("卸载 ${ext.name}？")) },
            text = { Text(t("将删除该扩展的 ${ext.entries.size} 个已登记文件，并把安装时覆盖的原文件逐字节恢复备份。")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val svc = service ?: return@TextButton
                        val target = ext
                        uninstallTarget = null
                        busy = true
                        scope.launch {
                            when (val r = svc.uninstall(target.id, force = false)) {
                                is UninstallResult.Done -> {
                                    refreshInstalled()
                                    messenger.show(t("已卸载 ${target.name}"), MessageTone.SUCCESS)
                                }
                                is UninstallResult.ModifiedFiles -> {
                                    modifiedBlock = target to r.paths
                                }
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(t("卸载"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { uninstallTarget = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("取消")) }
            },
        )
    }

    // 外部修改保护：用户确认后才强删
    modifiedBlock?.let { (ext, paths) ->
        AlertDialog(
            onDismissRequest = { modifiedBlock = null },
            title = { Text(t("部分文件已被外部修改")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t("以下文件自安装后被编辑器或外部修改过，强制卸载会删除当前版本并恢复原始备份："))
                    paths.take(8).forEach { Text("• game/$it", style = MaterialTheme.typography.bodyMedium) }
                    if (paths.size > 8) Text("…共 ${paths.size} 个")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val svc = service ?: return@TextButton
                        modifiedBlock = null
                        busy = true
                        scope.launch {
                            val r = svc.uninstall(ext.id, force = true)
                            if (r is UninstallResult.Done) {
                                refreshInstalled()
                                messenger.show(t("已强制卸载 ${ext.name} 并恢复原文件"), MessageTone.SUCCESS)
                            }
                            busy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(t("仍要删除并恢复"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { modifiedBlock = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("保留文件")) }
            },
        )
    }

    // URL 安装对话框
    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { if (!busy) showUrlDialog = false },
            title = { Text(t("从下载链接安装")) },
            text = {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    singleLine = true,
                    label = { Text(t("扩展 .zip 或 .rpy 的 http(s) 链接")) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = urlInput.trim().isNotBlank() && !busy,
                    onClick = {
                        val svc = service ?: return@TextButton
                        val target = urlInput.trim()
                        busy = true
                        scope.launch {
                            runCatching { svc.inspectUrl(target) }
                                .onSuccess { p ->
                                    showUrlDialog = false
                                    pureOnly = false
                                    pending = p
                                }
                                .onFailure { e -> messenger.show(e.message ?: t("下载失败"), MessageTone.ERROR) }
                            busy = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(t("下载并检查")) }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("取消")) }
            },
        )
    }

    // 精选索引地址设置
    if (showMarketUrlDialog) {
        AlertDialog(
            onDismissRequest = { showMarketUrlDialog = false },
            title = { Text(t("精选索引源")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        t("填入 GitHub owner/repo、owner/repo@分支，或 index.json 的完整 https 链接。只拉取真实托管的扩展包。"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = marketUrlInput,
                        onValueChange = { marketUrlInput = it },
                        singleLine = true,
                        label = { Text("owner/repo 或 https://…/index.json") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val raw = marketUrlInput.trim()
                        showMarketUrlDialog = false
                        loadMarket(raw, save = true)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(t("保存并加载")) }
            },
            dismissButton = {
                TextButton(onClick = { showMarketUrlDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("取消")) }
            },
        )
    }
}

@Composable
private fun InstalledHeader(
    count: Int,
    busy: Boolean,
    onImport: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t("已安装的 Ren’Py 扩展"), style = MaterialTheme.typography.titleMediumEmphasized)
            Text(
                t("共 $count 项 · 只管理扩展自己的文件"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRefresh, enabled = !busy, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Refresh, contentDescription = t("刷新"))
        }
        FilledTonalButton(onClick = onImport, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(t("导入"))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyInstalledState(
    busy: Boolean,
    onImport: () -> Unit,
    onGoMarket: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Text(t("还没有安装任何 Ren’Py 扩展"), style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                t("扩展就是社区里的 Ren’Py 脚本、自定义控件（CDD）、新屏幕和演出系统。它们直接作为 .rpy/.py 脚本由 Ren’Py 引擎运行，不再需要 Android 代码插件。"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text(t("导入 .zip 或 .rpy"))
            }
            OutlinedButton(
                onClick = onGoMarket,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text(t("去「精选与导入」看看")) }
        }
    }
}

@Composable
private fun InstalledExtRow(
    ext: InstalledExtension,
    enabledToggle: (Boolean) -> Unit,
    onUninstall: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Extension, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(ext.name, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "v${ext.version} · ${ext.id}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ext.enabled) t("启用中 · ${ext.entries.size} 个文件") else t("已停用（不在游戏内加载）"),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (ext.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = ext.enabled,
                    onCheckedChange = enabledToggle,
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onUninstall,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(t("卸载"), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun MarketEntryRow(
    entry: MarketEntry,
    alreadyInstalled: Boolean,
    enabled: Boolean,
    onInstall: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        "v${entry.version}" + if (entry.author.isNotBlank()) " · ${entry.author}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (alreadyInstalled) {
                    AssistChip(onClick = onInstall, enabled = false, label = { Text(t("已安装")) })
                } else {
                    FilledTonalButton(onClick = onInstall, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(t("安装"))
                    }
                }
            }
            if (entry.description.isNotBlank()) {
                Text(entry.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ErrorBlock(title: String, items: List<String>) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.Bold)
            items.take(8).forEach { item ->
                Text("• $item", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (items.size > 8) Text(t("…共 ${items.size} 项"), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
