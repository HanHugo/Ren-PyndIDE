package com.renpy.mobile.ui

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.renpy.mobile.i18n.t
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * 密钥库（.keystore/.jks/.bks）专用查看器。
 * 二进制文件绝不交给文本编辑器（会乱码）。这里展示：文件格式、大小、SHA-256 指纹，
 * 并尝试用常见密码打开以列出别名与证书信息；打不开时清楚提示"需要密码"，而非乱码。
 */
@Composable
fun KeystoreViewer(
    path: String,
    fileName: String,
    modifier: Modifier = Modifier,
) {
    val info = remember(path) { inspectKeystore(path) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Icon(Icons.Filled.VpnKey, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(fileName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(t("密钥库文件 · 以专用方式查看，避免二进制乱码"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))

        InfoRow(t("文件格式"), info.format)
        InfoRow(t("文件大小"), "${info.sizeBytes / 1024} KB (${info.sizeBytes} 字节)")
        InfoRow(t("SHA-256"), info.sha256)

        Spacer(Modifier.height(16.dp))
        Text(t("密钥库内容"), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        if (info.entries.isNotEmpty()) {
            info.entries.forEach { entry ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text("${t("别名")}：${entry.alias}", style = MaterialTheme.typography.bodyMedium)
                    Text("${t("类型")}：${entry.type}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    entry.cert?.let { cert ->
                        Text("${t("主体")}：${cert.subject}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${t("有效期")}：${cert.validFrom} ~ ${cert.validTo}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${t("SHA-256 指纹")}：${cert.sha256}",
                            style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            Text(info.hint, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}

private data class CertInfo(val subject: String, val validFrom: String, val validTo: String, val sha256: String)
private data class EntryInfo(val alias: String, val type: String, val cert: CertInfo?)
private data class KeystoreInfo(
    val format: String,
    val sizeBytes: Long,
    val sha256: String,
    val entries: List<EntryInfo>,
    val hint: String,
)

/** 读取文件头判断 JKS/PCKS12，并尝试一组常见密码打开密钥库。 */
private fun inspectKeystore(path: String): KeystoreInfo {
    val file = File(path)
    if (!file.exists()) {
        return KeystoreInfo("文件不存在", 0, "-", emptyList(), t("文件不存在或不可读"))
    }
    val bytes = try { file.readBytes() } catch (e: Exception) {
        return KeystoreInfo("读取失败", 0, "-", emptyList(), e.message ?: t("读取失败"))
    }
    val format = when {
        bytes.size >= 4 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xED.toByte() &&
            bytes[2] == 0xFE.toByte() && bytes[3] == 0xED.toByte() -> "JKS (Java KeyStore)"
        bytes.size >= 4 && bytes[0] == 0x30.toByte() && bytes[1] == 0x82.toByte() -> "PKCS12"
        else -> t("未知/自定义二进制格式")
    }
    val sha = try {
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) { "-" }

    // 常见密码尝试（App 生成的默认口令为 android；也兼容常见口令）
    val candidates = listOf("android", "androiddebugkey", "changeit", "123456", "password", "")
    val passwords = LinkedHashSet<String>()
    for (p in candidates) {
        passwords += p
        passwords += p.uppercase()
    }
    var ks: KeyStore? = null
    var matched = ""
    for (pwd in passwords) {
        try {
            val candidate = KeyStore.getInstance(KeyStore.getDefaultType())
            candidate.load(java.io.ByteArrayInputStream(bytes), pwd.toCharArray())
            ks = candidate
            matched = pwd
            break
        } catch (_: Exception) { /* 继续尝试 */ }
    }
    if (ks == null) {
        return KeystoreInfo(
            format, bytes.size.toLong(), sha, emptyList(),
            t("无法用常见密码打开（密码可能已自定义）。已安全显示文件信息，未以文本方式打开。")
        )
    }
    val entries = mutableListOf<EntryInfo>()
    try {
        val aliases = ks.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val certInfo = try {
                (ks.getCertificate(alias) as? X509Certificate)?.let { c ->
                    val digest = try {
                        MessageDigest.getInstance("SHA-256").digest(c.encoded)
                            .joinToString("") { "%02x".format(it) }
                    } catch (_: Exception) { "-" }
                    CertInfo(
                        subject = c.subjectX500Principal.name,
                        validFrom = c.notBefore.toString(),
                        validTo = c.notAfter.toString(),
                        sha256 = digest,
                    )
                }
            } catch (_: Exception) { null }
            entries += EntryInfo(
                alias = alias,
                type = if (ks.isKeyEntry(alias)) t("私钥条目") else t("证书条目"),
                cert = certInfo,
            )
        }
    } catch (_: Exception) { /* 忽略枚举异常 */ }
    return KeystoreInfo(format, bytes.size.toLong(), sha, entries, t("密码：$matched"))
}
