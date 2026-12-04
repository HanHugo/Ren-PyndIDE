package com.renpy.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t
import com.renpy.mobile.plugin.PluginManager
import com.renpy.mobile.plugin.PluginRuntime
import com.renpy.mobile.plugin.dex.PluginHostImpl
import com.renpy.mobile.plugin.dex.UiPlugin
import com.renpy.mobile.ui.theme.roundedShape

/**
 * DEX 界面插件的独立面板页（MountPoint.STANDALONE）。
 *
 * 宿主只提供标准 Scaffold + 顶栏外壳，页面内容完全由插件的 @Composable Content(host) 渲染——
 * 插件写什么就是什么，宿主不限制布局、组件、状态与动画。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginPanelScreen(
    pluginId: String,
    onBack: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    var plugin by remember { mutableStateOf<UiPlugin?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(pluginId) {
        val m = PluginManager.get(context, pluginId)
        when {
            m == null -> error = "插件不存在：$pluginId"
            m.type != "dex" -> error = "插件不是 DEX 界面插件：$pluginId"
            else -> PluginRuntime.loadDex(context, m)
                .onSuccess { plugin = it }
                .onFailure { error = it.message ?: "加载失败" }
        }
        onDispose { }
    }

    val host = remember(pluginId) {
        PluginHostImpl(context.applicationContext, pluginId, onClosePanel = onBack)
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(plugin?.title ?: t("插件面板")) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t("返回"))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val p = plugin
            val e = error
            when {
                p != null -> p.Content(host = host)
                e != null -> PluginPanelError(e)
                else -> Box(Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun PluginPanelError(message: String) {
    androidx.compose.foundation.layout.Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Text(
            t("插件加载失败"),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
        )
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
