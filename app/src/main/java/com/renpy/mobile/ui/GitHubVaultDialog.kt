package com.renpy.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.renpy.mobile.core.github.GitHubVaultApi
import com.renpy.mobile.engine.VaultService
import com.renpy.mobile.i18n.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * GitHub 登录与加密密钥保险箱设置弹窗（M3E Foundational：清晰层级、文字标签齐全、触控目标 ≥48dp）。
 * 私钥在本机用用户口令端到端加密（AES-256-GCM）后才上传；强制目标仓库为私有仓，公开仓拒传。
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
    var showOAuth by remember { mutableStateOf(false) }
    var userCodeText by remember { mutableStateOf("") }

    var repoName by remember { mutableStateOf(GitHubVaultApi.DEFAULT_VAULT_REPO) }
    var pass1 by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    fun showStatus(msg: String, isError: Boolean = false) {
        status = msg
        statusIsError = isError
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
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
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(max = 760.dp),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(t("GitHub 与密钥保险箱"), style = MaterialTheme.typography.headlineSmall)
                    Text(
                        t("私钥在本机加密后再上传（AES-256-GCM），GitHub 只存密文。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider()

                    // 1) GitHub 登录
                    Text(t("1. GitHub 账号"), style = MaterialTheme.typography.titleMedium)
                    if (login.isNotBlank()) {
                        Text(t("已登录：@{0}", login), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        TextButton(
                            onClick = { service.logout(); login = ""; userCodeText = ""; showStatus("已退出当前 GitHub 账号") },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(t("退出登录")) }
                    } else {
                        Text(t("第 1 步：生成 Token（权限已预先填好）"), style = MaterialTheme.typography.labelLarge)
                        FilledTonalButton(
                            onClick = {
                                try {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse("https://github.com/settings/tokens/new?scopes=repo&description=RenPyndIDE"),
                                        )
                                    )
                                } catch (e: Exception) {
                                    showStatus("无法打开浏览器，请检查系统默认浏览器", true)
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(t("去 GitHub 生成 Token")) }
                        Text(
                            t("第 2 步：在网页拉到最底部点绿色「Generate token」，复制生成的 Token 粘贴到下面。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text(t("粘贴 GitHub Token")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = {
                                    val clip = clipboard.getText()?.text.orEmpty().trim()
                                    if (clip.isNotEmpty()) tokenInput = clip
                                }) { Text(t("粘贴")) }
                            },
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
                                        showStatus("Token 登录失败：" + (e.message ?: "请检查 Token 是否正确或网络是否可用"), true)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy && tokenInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(t("登录 GitHub")) }

                        TextButton(
                            onClick = { showOAuth = !showOAuth },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (showOAuth) t("收起其他登录方式") else t("其他登录方式（OAuth 设备流）")) }

                        if (showOAuth) {
                            Text(
                                t("在 GitHub Settings → Developer settings → OAuth Apps 新建应用并勾选 Enable Device Flow，将 Client ID 填入下方："),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = clientId,
                                onValueChange = { clientId = it; service.saveClientId(it) },
                                label = { Text("OAuth App Client ID") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (userCodeText.isNotBlank()) {
                                Text(
                                    t("授权码：{0}（已在浏览器页面输入即可）", userCodeText),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                TextButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(userCodeText))
                                        showStatus("授权码 $userCodeText 已复制，粘贴到浏览器页面即可")
                                    },
                                ) { Text(t("复制授权码")) }
                            }
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        busy = true
                                        userCodeText = ""
                                        try {
                                            val cid = clientId.trim()
                                            val dc = withContext(Dispatchers.IO) { service.startDeviceFlow(cid) }
                                            userCodeText = dc.userCode
                                            runCatching {
                                                context.startActivity(
                                                    android.content.Intent(
                                                        android.content.Intent.ACTION_VIEW,
                                                        android.net.Uri.parse(dc.verificationUri)
                                                    )
                                                )
                                            }
                                            showStatus("浏览器已打开，请输入授权码 $userCodeText 并授权…")
                                            val deadline = System.currentTimeMillis() + dc.expiresInSec * 1000L
                                            val interval = dc.intervalSec.coerceAtLeast(1L) * 1000L
                                            while (coroutineContext.isActive && System.currentTimeMillis() < deadline) {
                                                delay(interval)
                                                val tok = try {
                                                    withContext(Dispatchers.IO) { service.pollDeviceToken(cid, dc.deviceCode) }
                                                } catch (se: SecurityException) {
                                                    showStatus(se.message ?: "GitHub 授权失败", true)
                                                    break
                                                }
                                                if (tok != null) {
                                                    login = service.cachedLogin()
                                                    userCodeText = ""
                                                    showStatus("OAuth 登录成功：@$login")
                                                    break
                                                }
                                            }
                                        } catch (e: Exception) {
                                            showStatus("OAuth 登录失败：" + (e.message ?: ""), true)
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                enabled = !busy && clientId.isNotBlank(),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(t("开始 OAuth 授权登录")) }
                        }
                    }

                    if (login.isNotBlank()) {
                        HorizontalDivider()

                        // 2) 云保险箱备份/恢复
                        Text(t("2. 签名私钥云保险箱"), style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = repoName,
                            onValueChange = { repoName = it },
                            label = { Text(t("私有备份仓库名（自动创建私有仓）")) },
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
                        Text(
                            t("口令仅在你的设备上使用，绝不发给 GitHub；口令一旦忘记无法找回。换机恢复时请输入同一个口令。"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(t("加密备份到 GitHub")) }

                            if (!confirmRestore) {
                                TextButton(
                                    onClick = { confirmRestore = true },
                                    enabled = !busy && login.isNotBlank(),
                                    modifier = Modifier.heightIn(min = 48.dp),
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
                                                    else "已恢复密钥：${files.joinToString("、")}（同名不同内容已自动改名，未覆盖原文件）"
                                                )
                                            } catch (e: Exception) {
                                                showStatus("恢复失败：" + (e.message ?: ""), true)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                    enabled = !busy && pass1.isNotEmpty(),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(t("确认恢复（不覆盖原文件）")) }
                            }
                        }
                    }

                    if (busy) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(t("正在处理…"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (status != null) {
                        Text(
                            status!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().background(
                                (if (statusIsError) MaterialTheme.colorScheme.errorContainer
                                 else MaterialTheme.colorScheme.secondaryContainer).copy(alpha = 0.35f),
                                RoundedCornerShape(12.dp)
                            ).padding(10.dp),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(t("关闭"))
                        }
                    }
                }
            }
        }
    }
}
