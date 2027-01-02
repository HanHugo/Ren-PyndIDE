package com.renpy.mobile.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.core.github.GitHubVaultApi
import com.renpy.mobile.engine.VaultService
import com.renpy.mobile.i18n.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * GitHub 登录与加密密钥保险箱弹窗：默认一键 OAuth 设备流授权（自动复制授权码 + 直达授权页）。
 */
@Composable
fun GitHubVaultDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val service = remember { VaultService(context.applicationContext) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var login by remember { mutableStateOf(if (service.loggedIn) service.cachedLogin() else "") }
    var tokenInput by remember { mutableStateOf("") }
    var clientId by remember { mutableStateOf(service.savedClientId()) }
    var showAdvanced by remember { mutableStateOf(false) }
    var userCodeText by remember { mutableStateOf("") }
    var waitingBrowser by remember { mutableStateOf(false) }
    var openUrlTarget by remember { mutableStateOf("https://github.com/login/device") }
    var deviceJob by remember { mutableStateOf<Job?>(null) }

    var repoName by remember { mutableStateOf(GitHubVaultApi.DEFAULT_VAULT_REPO) }
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val effectiveClientId = VaultService.DEFAULT_OAUTH_CLIENT_ID.ifBlank { clientId.trim() }

    fun showStatus(msg: String, isError: Boolean = false) {
        status = msg
        statusIsError = isError
    }

    fun stopWaiting() {
        deviceJob?.cancel()
        deviceJob = null
        waitingBrowser = false
        busy = false
        userCodeText = ""
    }

    DisposableEffect(Unit) {
        onDispose { deviceJob?.cancel() }
    }

    Dialog(
        onDismissRequest = {
            stopWaiting()
            if (!busy) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp).heightIn(max = 760.dp),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(t("GitHub 与密钥保险箱"), style = MaterialTheme.typography.headlineSmall)
                    HorizontalDivider()

                    if (login.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.onPrimary)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("@$login", style = MaterialTheme.typography.titleMedium)
                                    Text(t("GitHub 已连接"), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(
                                    onClick = {
                                        stopWaiting()
                                        service.logout(); login = ""; showStatus("已退出当前 GitHub 账号")
                                    },
                                    enabled = !busy,
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) { Text(t("退出")) }
                            }
                        }
                    } else {
                        Button(
                            onClick = {
                                if (effectiveClientId.isBlank()) {
                                    showAdvanced = true
                                    showStatus("请先填入 OAuth Client ID，或告诉我内置的 Client ID", true)
                                    return@Button
                                }
                                scope.launch {
                                    busy = true
                                    showStatus("")
                                    try {
                                        val cid = effectiveClientId
                                        val dc = withContext(Dispatchers.IO) { service.startDeviceFlow(cid) }
                                        userCodeText = dc.userCode
                                        clipboard.setText(AnnotatedString(dc.userCode))
                                        openUrlTarget = dc.verificationUriComplete.ifBlank { dc.verificationUri }
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUrlTarget)))
                                        }
                                        waitingBrowser = true
                                        showStatus("授权码已复制，在打开的 GitHub 页面确认授权即可")
                                        val deadline = System.currentTimeMillis() + dc.expiresInSec * 1000L
                                        var intervalMs = dc.intervalSec.coerceAtLeast(1L) * 1000L
                                        while (coroutineContext.isActive && System.currentTimeMillis() < deadline) {
                                            delay(intervalMs)
                                            val tok = try {
                                                withContext(Dispatchers.IO) { service.pollDeviceToken(cid, dc.deviceCode) }
                                            } catch (se: SecurityException) {
                                                showStatus(se.message ?: "GitHub 授权失败", true)
                                                break
                                            }
                                            if (tok != null) {
                                                login = service.cachedLogin()
                                                userCodeText = ""
                                                waitingBrowser = false
                                                showStatus("登录成功：@$login")
                                                break
                                            }
                                        }
                                        if (waitingBrowser) showStatus("授权超时或未完成，请重新点击登录", true)
                                    } catch (e: Exception) {
                                        showStatus("GitHub 登录失败：" + (e.message ?: "请检查网络连接"), true)
                                    } finally {
                                        waitingBrowser = false
                                        busy = false
                                    }
                                }.let { deviceJob = it }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                        ) {
                            Icon(Icons.Filled.OpenInBrowser, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(t("使用 GitHub 登录"), style = MaterialTheme.typography.titleSmall)
                        }

                        if (waitingBrowser && userCodeText.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(t("浏览器授权码（已复制）"), style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        userCodeText,
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilledTonalButton(onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(openUrlTarget)))
                                            }
                                        }) { Text(t("重新打开网页")) }
                                        TextButton(onClick = { stopWaiting() }) { Text(t("取消")) }
                                    }
                                }
                            }
                        }

                        if (effectiveClientId.isBlank()) {
                            Text(
                                "当前尚未内置 Client ID，点下方「其他方式」填入",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    TextButton(
                        onClick = { showAdvanced = !showAdvanced },
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) { Text(if (showAdvanced) t("收起备用登录方式") else t("其他登录方式（Token / 自定义应用）")) }

                    if (showAdvanced) {
                        if (VaultService.DEFAULT_OAUTH_CLIENT_ID.isBlank()) {
                            OutlinedTextField(
                                value = clientId,
                                onValueChange = { clientId = it; service.saveClientId(it) },
                                label = { Text("OAuth Client ID") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text(t("GitHub Token")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            leadingIcon = { Icon(Icons.Filled.Key, null) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FilledTonalButton(
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        val who = withContext(Dispatchers.IO) { service.loginWithPat(tokenInput.trim()) }
                                        login = who
                                        tokenInput = ""
                                        showStatus("登录成功：@$who")
                                    } catch (e: Exception) {
                                        showStatus("Token 登录失败：" + (e.message ?: "请检查 Token"), true)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && tokenInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        ) { Text(t("用 Token 登录")) }
                    }

                    if (login.isNotBlank()) {
                        HorizontalDivider()

                        Text(t("签名私钥云保险箱"), style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = repoName,
                            onValueChange = { repoName = it },
                            label = { Text(t("私有备份仓库名")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pass1,
                            onValueChange = { pass1 = it },
                            label = { Text(t("保险箱口令（至少 8 位）")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = pass2,
                            onValueChange = { pass2 = it },
                            label = { Text(t("再次输入保险箱口令")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    if (pass1 != pass2) { showStatus("两次输入的保险箱口令不一致", true); return@FilledTonalButton }
                                    scope.launch {
                                        busy = true
                                        try {
                                            val (repoFull, count) = withContext(Dispatchers.IO) {
                                                service.backupLocalKeystores(pass1.toCharArray(), repoName)
                                            }
                                            pass1 = ""; pass2 = ""
                                            showStatus("已加密备份 $count 个密钥文件到私有仓 $repoFull")
                                        } catch (e: Exception) {
                                            showStatus("备份失败：" + (e.message ?: ""), true)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && login.isNotBlank() && pass1.length >= 8,
                                modifier = Modifier.heightIn(min = 46.dp),
                            ) { Text(t("加密备份")) }

                            if (!confirmRestore) {
                                TextButton(
                                    onClick = { confirmRestore = true },
                                    enabled = !busy && login.isNotBlank(),
                                    modifier = Modifier.heightIn(min = 46.dp),
                                ) { Text(t("从云端恢复")) }
                            } else {
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            try {
                                                val files = withContext(Dispatchers.IO) {
                                                    service.restoreKeystores(pass1.toCharArray(), repoName)
                                                }
                                                pass1 = ""; pass2 = ""
                                                confirmRestore = false
                                                showStatus(
                                                    if (files.isEmpty()) "云端文件与本地完全一致，无需新增密钥"
                                                    else "已恢复密钥：${files.joinToString("、")}"
                                                )
                                            } catch (e: Exception) {
                                                showStatus("恢复失败：" + (e.message ?: ""), true)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy && pass1.isNotEmpty(),
                                    modifier = Modifier.heightIn(min = 46.dp),
                                ) { Text(t("确认恢复")) }
                            }
                        }
                    }

                    if (busy && !waitingBrowser) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    if (!status.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = (if (statusIsError) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.secondaryContainer).copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!statusIsError) {
                                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    status.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (statusIsError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = {
                            stopWaiting()
                            onDismiss()
                        }) {
                            Text(t("关闭"))
                        }
                    }
                }
            }
        }
    }
}
