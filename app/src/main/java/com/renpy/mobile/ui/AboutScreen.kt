package com.renpy.mobile.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.R
import com.renpy.mobile.UpdateChecker
import com.renpy.mobile.i18n.t
import com.renpy.mobile.ui.theme.LocalMessenger
import com.renpy.mobile.ui.theme.MessageTone
import com.renpy.mobile.ui.theme.roundedShape
import kotlinx.coroutines.launch

private const val TG_CHANNEL_URL = "https://t.me/RenPyndIDE"
private const val QQ_GROUP_URL =
    "https://qun.qq.com/universal-share/share?ac=1&authKey=9ENG0BwcCOjYu8ldJVNJhojtPc3pNVeGhi3os8HZaJPuOS7649GBJtTLl9V7i3fP&busi_data=eyJncm91cENvZGUiOiI4NjA3OTg0NzYiLCJ0b2tlbiI6Inh6REhuQVFGcGVKVXNCNTZzWUlDaWpBczNKOUhOelpnSVVNTWd2cnpqSzYzTDBGY1ppeVJ4M1dPcjZrU2xQTlgiLCJ1aW4iOiIzMTk2ODczMTA2In0%3D&data=S9zpQ0lPInfDwogbiAm6CElxEdvwkxRe1yEqwjIo4Mxvro3ZprfP7CBkqGe-Ord_1KAfS6QknHUoS-WsvrWD4A&svctype=4&tempid=h5_group_info"
private const val QQ_GROUP_NUMBER = "860798476"
private const val GITHUB_USER = "HanHugo"
private const val GITHUB_URL = "https://github.com/HanHugo"
private const val AFDIAN_URL = "https://afdian.com/a/hanyi"

/** 打开外部链接。 */
private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** 读取当前版本号。 */
@Composable
private fun rememberVersionName(): String {
    val context = LocalContext.current
    return remember {
        try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "—"
        } catch (e: Exception) {
            "—"
        }
    }
}

/** 三个独立界面共用的页面骨架：大标题栏 + 返回 + 折叠滚动。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AboutDetailScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(title, style = MaterialTheme.typography.headlineMediumEmphasized) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding -> content(padding) }
}

/**
 * 关于页（入口页）：应用信息 + 检查更新 + 三个独立界面入口。
 * 所有元素单层平铺，不嵌套卡片；点击入口进入对应独立界面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenChannels: () -> Unit,
    onOpenContribution: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()
    val versionName = rememberVersionName()

    var checkingUpdate by remember { mutableStateOf(false) }
    var updateLabel by remember { mutableStateOf("") }
    fun checkUpdate() {
        if (checkingUpdate) return
        checkingUpdate = true
        updateLabel = t("正在检查…")
        scope.launch {
            val result = runCatching { UpdateChecker.check() }
            checkingUpdate = false
            result.onSuccess { info ->
                if (UpdateChecker.isNewer(info.edition, versionName)) {
                    updateLabel = t("发现新版本 {0}", info.edition)
                    messenger.show(t("发现新版本 {0}", info.edition), MessageTone.SUCCESS)
                } else {
                    updateLabel = t("已是最新版本（{0}）", info.edition)
                    messenger.show(updateLabel, MessageTone.SUCCESS)
                }
            }.onFailure { e ->
                updateLabel = t("检查失败")
                messenger.show(t("检查失败：{0}", e.message ?: t("网络错误")), MessageTone.ERROR)
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            LargeTopAppBar(
                title = { Text(t("关于"), style = MaterialTheme.typography.headlineMediumEmphasized) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(8.dp))

            // ── 应用信息 Hero（单层卡片，内部 chip 用 background 而非嵌套 Surface）──
            EnterBox(delayMs = 0) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = roundedShape(28.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BrandMark(modifier = Modifier.size(72.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Ren'PyndIDE",
                            style = MaterialTheme.typography.headlineSmallEmphasized,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(roundedShape(50.dp))
                                .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.12f)),
                        ) {
                            Text(
                                "v$versionName",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            t("移动端 Ren'Py 开发环境"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── 检查更新（单层卡片）──
            EnterBox(delayMs = 40) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(roundedShape(20.dp))
                        .clickable(enabled = !checkingUpdate) { checkUpdate() },
                    shape = roundedShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(roundedShape(12.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.SystemUpdate, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t("检查更新"), style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (checkingUpdate) t("正在检查…") else updateLabel.ifBlank { t("检查是否有新版本") },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            Text(
                t("更多信息"),
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(10.dp))

            // ── 三个独立界面入口，均为单层卡片 ──
            EnterBox(delayMs = 80) {
                EntryCard(
                    icon = Icons.Filled.Info,
                    title = t("开源许可"),
                    subtitle = t("查看本软件使用的开源组件与许可"),
                    containerTint = MaterialTheme.colorScheme.primaryContainer,
                    contentTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = onOpenLicenses,
                )
            }
            Spacer(Modifier.height(10.dp))
            EnterBox(delayMs = 110) {
                EntryCard(
                    icon = Icons.Filled.Send,
                    title = t("频道"),
                    subtitle = t("Telegram 频道与 QQ 交流群"),
                    containerTint = MaterialTheme.colorScheme.secondaryContainer,
                    contentTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = onOpenChannels,
                )
            }
            Spacer(Modifier.height(10.dp))
            EnterBox(delayMs = 140) {
                EntryCard(
                    icon = Icons.Filled.Favorite,
                    title = t("贡献"),
                    subtitle = t("开发者、赞助者与赞助方式"),
                    containerTint = MaterialTheme.colorScheme.tertiaryContainer,
                    contentTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    onClick = onOpenContribution,
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }
}

/** 入口页的单层卡片。 */
@Composable
private fun EntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    containerTint: Color,
    contentTint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(roundedShape(20.dp))
            .clickable(onClick = onClick),
        shape = roundedShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(roundedShape(14.dp)).background(containerTint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = contentTint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(3.dp))
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = 180f },
            )
        }
    }
}

/** 开源许可独立界面：许可列表单层平铺，点击就地展开详情。 */
@Composable
fun LicenseScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    AboutDetailScaffold(title = t("开源许可"), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    t("本软件包含以下开源组件，感谢它们的贡献。点击查看详情。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            items(LICENSES, key = { it.name }) { item ->
                LicenseRow(item = item, onOpenUrl = { openUrl(context, it) })
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }
}

/** 频道独立界面：Telegram 频道与 QQ 群单层平铺。 */
@Composable
fun ChannelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    AboutDetailScaffold(title = t("频道"), onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                t("加入官方频道，获取更新动态与交流支持"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(16.dp))
            EnterBox(delayMs = 0) {
                ChannelCard(
                    icon = Icons.Filled.Send,
                    title = t("Telegram 频道"),
                    subtitle = "@RenPyndIDE · https://t.me/RenPyndIDE",
                    tint = MaterialTheme.colorScheme.primaryContainer,
                    onTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = { openUrl(context, TG_CHANNEL_URL) },
                )
            }
            Spacer(Modifier.height(10.dp))
            EnterBox(delayMs = 40) {
                ChannelCard(
                    icon = Icons.Filled.Group,
                    title = t("QQ 交流群"),
                    subtitle = t("群号 {0} · RenPyForge", QQ_GROUP_NUMBER),
                    tint = MaterialTheme.colorScheme.secondaryContainer,
                    onTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    onClick = { openUrl(context, QQ_GROUP_URL) },
                )
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** 贡献独立界面：开发者/赞助者两栏 + 赞助方式，全部单层平铺。 */
@Composable
fun ContributionScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    AboutDetailScaffold(title = t("贡献"), onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Text(
                t("感谢所有让 Ren'PyndIDE 变得更好的人"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(16.dp))

            // 开发者：单独的横向卡片（头像在左、信息居中、GitHub 按钮在右）
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = roundedShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.dev_hanhugo_avatar),
                        contentDescription = null,
                        modifier = Modifier.size(64.dp).clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            t("开发者"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            GITHUB_USER,
                            style = MaterialTheme.typography.titleMediumEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            t("作者 · 维护者"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(roundedShape(50.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable { openUrl(context, GITHUB_URL) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Link, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "GitHub",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(16.dp))
            Text(
                t("赞助支持"),
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                t("如果 Ren'PyndIDE 帮到了你，欢迎通过以下方式支持开发"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(14.dp))

            // 微信赞助码：单层卡片
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = roundedShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(R.drawable.wechat_sponsor_qr),
                        contentDescription = t("微信赞助码"),
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(roundedShape(16.dp)),
                        contentScale = ContentScale.Fit,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        t("微信赞赏码 · 扫码支持"),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // 爱发电入口：单层卡片
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(roundedShape(20.dp))
                    .clickable { openUrl(context, AFDIAN_URL) },
                shape = roundedShape(20.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(40.dp).clip(roundedShape(12.dp))
                            .background(MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Favorite, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            t("爱发电"),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            "afdian.com/a/hanyi",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** 频道卡片（单层）。 */
@Composable
private fun ChannelCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    onTint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(roundedShape(18.dp))
            .clickable(onClick = onClick),
        shape = roundedShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(44.dp).clip(roundedShape(14.dp)).background(tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = onTint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(3.dp))
                Text(
                    subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 许可条目（单层卡片，就地展开详情）。 */
@Composable
private fun LicenseRow(item: LicenseItem, onOpenUrl: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var showFullText by remember(item.name) { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(roundedShape(18.dp))
            .clickable { expanded = !expanded },
        shape = roundedShape(18.dp),
        color = if (expanded) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (expanded) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.license,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (expanded) MaterialTheme.colorScheme.onSecondaryContainer
                        else MaterialTheme.colorScheme.primary,
                    )
                }
                Icon(
                    Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) t("收起") else t("展开"),
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Text(
                        t("用途：") + item.use,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        item.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (item.textAsset != null) {
                        TextButton(onClick = { showFullText = true }) {
                            Text(t("查看许可全文"))
                        }
                    }
                    TextButton(onClick = { onOpenUrl(item.url) }) {
                        Text(t("查看官方许可页"))
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
    if (showFullText && item.textAsset != null) {
        LicenseTextDialog(
            title = item.name,
            assetPath = item.textAsset,
            onDismiss = { showFullText = false },
        )
    }
}
