package com.renpy.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import com.renpy.mobile.UpdateChecker
import com.renpy.mobile.VerifiedUpdateInstaller
import com.renpy.mobile.core.kernel.JobDomainBusyException
import com.renpy.mobile.core.kernel.JobSnapshot
import com.renpy.mobile.core.kernel.JobState
import com.renpy.mobile.core.update.UpdateDownloader
import com.renpy.mobile.i18n.t
import com.renpy.mobile.kernel.RenPyKernel
import kotlinx.coroutines.delay
import java.io.File

/**
 * 更新对话框（Material 3 Foundational）：
 * - 打开发布页：交给浏览器查看/手动下载；
 * - 下载并校验安装（仅存在直链 APK 时显示）：内核 JobCenter 托管下载（可取消、进度真实），
 *   完成后强制校验 SHA-256（若有 digest）+ 包名一致 + 签名证书与当前安装应用一致，再调安装器。
 */
@Composable
fun UpdateDialog(
    info: UpdateChecker.UpdateInfo,
    currentVersion: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val jc = remember { RenPyKernel.jobs }
    var downloadJobId by remember { mutableStateOf<String?>(null) }
    var jobSnap by remember { mutableStateOf<JobSnapshot?>(null) }
    var statusText by remember { mutableStateOf("") }
    var installDispatchedFor by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(downloadJobId) {
        val id = downloadJobId ?: return@LaunchedEffect
        while (true) {
            val s = jc.get(id)
            jobSnap = s
            if (s == null) break
            if (!s.isActive) {
                if (installDispatchedFor != id) {
                    installDispatchedFor = id
                    val dl = jc.resultOf(id) as? UpdateDownloader.Outcome
                    if (dl != null && dl.ok && s.state == JobState.SUCCEEDED) {
                        val apkFile = File(s.payload)
                        statusText = t("正在校验 APK 签名与完整性…")
                        VerifiedUpdateInstaller.verifyAndInstallAsync(context, apkFile, info.expectedSha256) { ok, msg ->
                            statusText = msg
                            if (!ok) android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                        }
                    } else {
                        statusText = s.message.ifEmpty { t("下载未完成") }
                    }
                }
                break
            }
            delay(350L)
        }
    }

    fun openReleasePage() {
        val url = info.htmlUrl.ifBlank { info.link }
        if (url.startsWith("http")) {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }
    }

    fun startVerifiedDownload() {
        if (!info.link.startsWith("https://") || info.assetName.isBlank()) {
            openReleasePage()
            return
        }
        val safeName = info.assetName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "update.apk" }
        val dest = File(File(context.applicationContext.cacheDir, "updates"), safeName)
        statusText = t("正在下载更新包…")
        try {
            val started = jc.start(
                kind = "app_update",
                domain = "app_update",
                label = "下载更新 ${info.assetName}",
                timeoutMs = 20L * 60_000L,
                initialStage = "连接更新服务器",
            ) { jobCtx ->
                val out = UpdateDownloader.download(
                    url = info.link,
                    destFile = dest,
                    onProgress = { downloaded, total ->
                        val pct = if (total > 0) (downloaded * 100L / total).toInt().coerceIn(0, 100) else 0
                        jobCtx.updateProgress(
                            if (total > 0) downloaded.toFloat() / total.toFloat() else 0f,
                            if (total > 0) t("下载中 {0}%", pct) else t("下载中 {0} KB", downloaded / 1024),
                        )
                    },
                    isCancelled = { jobCtx.isCancelled },
                )
                jobCtx.storeResult(out)
                jobCtx.setPayload(dest.absolutePath)
                jobCtx.setMessage(out.message)
                if (!out.ok) throw IllegalStateException(out.message)
            }
            downloadJobId = started.jobId
        } catch (busy: JobDomainBusyException) {
            statusText = t("已有更新包正在下载中，请稍候")
        }
    }

    val downloading = jobSnap?.isActive == true

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        icon = {
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(48.dp),
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.SystemUpdate, null, tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(26.dp))
                }
            }
        },
        title = { Text(t("发现新版本")) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("当前版本"), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(currentVersion, style = MaterialTheme.typography.labelLarge)
                    Text("  →  ", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(info.edition.ifBlank { t("未知") }, style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                if (info.assetName.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t("将下载安装包：{0}（共 {1} 个 APK 附件，已按设备 ABI 优选）", info.assetName, info.apkAssetCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(t("更新公告"), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp)
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        MarkdownText(
                            text = info.content.ifBlank { t("暂无更新公告") },
                            fontSizeScale = 0.95f,
                            onLinkClick = { url ->
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            },
                        )
                    }
                }
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { (jobSnap?.progress ?: 0f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (statusText.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (downloading) {
                    OutlinedButton(
                        onClick = { downloadJobId?.let { jc.cancel(it) } },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(t("取消下载")) }
                } else {
                    if (info.assetName.isNotBlank() && info.link.startsWith("https://")) {
                        FilledTonalButton(
                            onClick = { startVerifiedDownload() },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(t("下载并校验安装"))
                        }
                    }
                    TextButton(onClick = { openReleasePage() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(t("打开发布页"))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (downloading) t("后台继续") else t("稍后"))
            }
        },
    )
}
