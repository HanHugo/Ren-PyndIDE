package com.renpy.mobile.ui

import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.i18n.t

/**
 * 应用内可交互浏览器面板。
 *
 * AI 通过 ide_webview 工具打开并加载指定网址；用户也能从 AI 面板顶部的浏览器按钮
 * 自己打开，输入任意网址、点击页面、前进/后退/刷新、在外部浏览器打开。
 * 返回键优先让 WebView 回退上一页，到头才关闭面板。
 */
@Composable
fun WebViewPanel(
    initialUrl: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf(initialUrl) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(100) }

    fun navigate(input: String) {
        val url = normalizeUrl(input) ?: return
        address = url
        webView?.loadUrl(url)
    }

    BackHandler {
        if (webView?.canGoBack() == true) webView?.goBack() else onDismiss()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                // ── 工具栏：关闭 / 后退 / 前进 / 刷新 / 地址栏 / 前往 / 外部打开 ──
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Filled.Close, t("关闭浏览器"))
                            }
                            IconButton(onClick = { webView?.goBack() }, enabled = canGoBack) {
                                Icon(Icons.Filled.ArrowBack, t("后退"))
                            }
                            IconButton(onClick = { webView?.goForward() }, enabled = canGoForward) {
                                Icon(Icons.Filled.ArrowForward, t("前进"))
                            }
                            IconButton(onClick = { webView?.reload() }) {
                                Icon(Icons.Filled.Refresh, t("刷新"))
                            }
                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it },
                                modifier = Modifier.weight(1f).height(54.dp),
                                singleLine = true,
                                placeholder = { Text(t("输入网址…")) },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { navigate(address) }),
                            )
                            IconButton(onClick = { navigate(address) }) {
                                Icon(Icons.Filled.Send, t("前往"))
                            }
                            IconButton(onClick = {
                                val url = webView?.url ?: address
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            }) {
                                Icon(Icons.Filled.OpenInNew, t("在外部浏览器打开"))
                            }
                        }
                        if (progress in 1..99) {
                            // 不确定进度条：不依赖 material3 某个小版本的 progress lambda 签名
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
                        }
                    }
                }

                // ── 网页主体 ──
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                loadWithOverviewMode = false
                                useWideViewPort = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                allowFileAccess = false
                                @Suppress("DEPRECATION")
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            }
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    progress = 0
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    progress = 100
                                    if (!url.isNullOrBlank()) address = url
                                    canGoBack = view?.canGoBack() ?: false
                                    canGoForward = view?.canGoForward() ?: false
                                }
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val u = request?.url?.toString() ?: return false
                                    if (com.renpy.mobile.core.project.WebUrlPolicy.isBlockedNavigation(u)) return true
                                    if (u.startsWith("http://", true) || u.startsWith("https://", true)) return false
                                    return runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                                        true
                                    }.getOrDefault(true)
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }
                            setDownloadListener { url, _, _, _, _ ->
                                if (!com.renpy.mobile.core.project.WebUrlPolicy.isBlockedNavigation(url)) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                }
                            }
                            val start = normalizeUrl(initialUrl) ?: "about:blank"
                            tag = start
                            loadUrl(start)
                        }.also { webView = it }
                    },
                    update = { view ->
                        // AI 连续多次调用 ide_webview 时，按新网址重载；同一网址不打断用户输入。
                        val wanted = normalizeUrl(initialUrl) ?: "about:blank"
                        if (view.tag != wanted) {
                            view.tag = wanted
                            view.loadUrl(wanted)
                        }
                    },
                )
            }
        }
    }
}

/** 网址补全与危险协议过滤（统一走纯 JVM WebUrlPolicy）。 */
private fun normalizeUrl(input: String): String? = com.renpy.mobile.core.project.WebUrlPolicy.normalize(input)
