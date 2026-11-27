package com.renpy.mobile.engine

import android.content.Context
import android.net.Uri
import com.renpy.mobile.i18n.t
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.termux.TermuxSessionManager
import java.io.File
import java.io.FileOutputStream

/**
 * 签名密钥公共存储。
 *
 * 密钥一律存放在**公共文档目录** `Documents/RenPyndIDE/signing/`（与项目根同级的公有空间），
 * 绝不放应用私有目录——否则卸载 App 会连同密钥一起丢失，导致以后无法用同一签名更新
 * 已发布的应用（Android 以签名判定是否为同一应用的升级）。
 *
 * - 默认密钥：signing/android.keystore（自动生成，alias=android / 密码=android）
 * - 自定义密钥：用户从文件选择器导入，复制成 signing/<名字>.jks
 *
 * 需要 MANAGE_EXTERNAL_STORAGE 或分区存储下的 Documents 写权限；目录不可写时通过
 * [ensureWritable] 抛出明确异常，由 UI 提示用户授权，绝不静默回退到 filesDir。
 */
object SigningKeys {

    private const val DIR_NAME = "signing"
    private const val DEFAULT_KEYSTORE = "android.keystore"

    /** 公共签名目录：Documents/RenPyndIDE/signing/。 */
    fun dir(): File {
        val docs = android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOCUMENTS
        )
        return File(File(docs, "RenPyndIDE"), DIR_NAME)
    }

    /** 默认自动生成密钥的绝对路径。 */
    fun defaultKeystorePath(): String = File(dir(), DEFAULT_KEYSTORE).absolutePath

    /**
     * 确保公共签名目录存在且可写。不可写时抛异常（由调用方转成用户提示）。
     * 这里绝不回退到私有目录：密钥必须能在卸载后存活。
     */
    fun ensureWritable() {
        val d = dir()
        if (!d.exists() && !d.mkdirs()) {
            throw IllegalStateException("无法创建签名密钥目录：${d.absolutePath}（请授予文件访问权限）")
        }
        if (!d.canWrite()) {
            throw IllegalStateException("签名密钥目录不可写：${d.absolutePath}（请授予文件访问权限）")
        }
    }

    /** 列出公共目录里的所有 keystore（.jks / .keystore），按名称排序。 */
    fun list(): List<File> = dir().listFiles { f ->
        f.isFile && (f.name.endsWith(".jks", true) || f.name.endsWith(".keystore", true))
    }?.sortedBy { it.name } ?: emptyList()

    /**
     * 从 Uri 导入一个 keystore 到公共签名目录。
     * 同名文件追加序号避免覆盖；返回落地后的绝对路径。
     */
    fun import(context: Context, uri: Uri, displayName: String? = null): String {
        ensureWritable()
        val baseName = sanitize(displayName ?: guessName(context, uri) ?: "imported.jks")
        var dest = File(dir(), baseName)
        var n = 1
        while (dest.exists()) {
            val dot = baseName.lastIndexOf('.')
            val name = if (dot > 0) "${baseName.substring(0, dot)}_$n${baseName.substring(dot)}" else "${baseName}_$n"
            dest = File(dir(), name)
            n++
        }
        context.contentResolver.openInputStream(uri).use { input ->
            FileOutputStream(dest).use { out -> input?.copyTo(out) ?: throw IllegalArgumentException("无法读取所选文件") }
        }
        return dest.absolutePath
    }

    /** 删除自定义 keystore（默认密钥不允许删除）。 */
    fun delete(path: String): Boolean {
        val f = File(path)
        if (!f.isFile) return false
        if (f.absolutePath == defaultKeystorePath()) return false
        return f.delete()
    }

    /** 自制密钥参数。 */
    data class GenerateSpec(
        val fileName: String,
        val alias: String,
        val storePassword: String,
        val keyPassword: String,
        val organization: String = "RenPyndIDE",
        val country: String = "CN",
        val validityYears: Int = 20,
    )

    /**
     * 在公共目录用 Termux 的 keytool 生成一枚 keystore。
     * 返回绝对路径；失败抛异常（含 keytool 日志尾部）。
     * 所有参数用单引号包裹并转义单引号，避免 shell 注入。
     */
    fun generate(context: Context, spec: GenerateSpec): String {
        // keytool 强制要求 storepass / keypass 至少 6 个字符；提前拦截给出友好提示，
        // 而不是让 keytool 抛出晦涩的 "Key password must be at least 6 characters"。
        if (spec.storePassword.length < 6 || spec.keyPassword.length < 6) {
            throw IllegalStateException(t("密钥库密码和别名密码都至少需要 6 个字符"))
        }
        if (spec.alias.isBlank()) {
            throw IllegalStateException(t("密钥别名不能为空"))
        }
        ensureWritable()
        val name = sanitize(spec.fileName)
        var dest = File(dir(), name)
        var n = 1
        while (dest.exists()) {
            val dot = name.lastIndexOf('.')
            val renamed = if (dot > 0) "${name.substring(0, dot)}_$n${name.substring(dot)}" else "${name}_$n"
            dest = File(dir(), renamed)
            n++
        }
        fun shq(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val dname = "CN=${spec.algorithmSafeName()}, OU=${spec.organization}, O=${spec.organization}, C=${spec.country}"
        val validity = (spec.validityYears.coerceIn(1, 100) * 365).toString()
        // keytool 必须在真实 JDK 里找绝对路径；$prefix/bin 下的软链在手动解压时常常缺失。
        val keytool = keytoolPath(context)
        if (!File(keytool).canExecute()) {
            throw IllegalStateException("找不到 keytool，请先在设置中安装工具链（JDK 21）")
        }
        val logFile = File(context.cacheDir, "keytool-gen.log").apply { writeText("") }
        val mgr = TermuxSessionManager(context)
        val prefix = TermuxBootstrap.prefixDir(context).absolutePath
        val script = buildString {
            append("export PATH='$prefix/bin':\$PATH\n")
            append(shq(keytool)).append(" -genkeypair -keystore ").append(shq(dest.absolutePath))
            append(" -alias ").append(shq(spec.alias.ifBlank { "android" }))
            append(" -keyalg RSA -keysize 2048")
            append(" -keypass ").append(shq(spec.keyPassword))
            append(" -storepass ").append(shq(spec.storePassword))
            append(" -dname ").append(shq(dname))
            append(" -validity ").append(validity)
            append("\n")
        }
        val code = mgr.execBackground(script, logFile)
        if (code != 0 || !dest.isFile) {
            val tail = runCatching { logFile.readText().takeLast(400) }.getOrDefault("")
            throw IllegalStateException("keytool 生成失败（退出码 $code）：$tail")
        }
        return dest.absolutePath
    }

    /**
     * 动态解析 keytool 绝对路径。
     * 不能依赖 $prefix/bin/keytool 软链——手动解压 Termux 引导包时不会执行 postinst，
     * bin/ 下往往没有这些软链（表现为 "keytool: command not found"）。
     * 打包流程同样用真实 JDK 的 bin/keytool，这里保持一致。
     */
    private fun keytoolPath(context: Context): String {
        val prefix = TermuxBootstrap.prefixDir(context)
        // 1) 通过 bin/java 反解真实 JAVA_HOME（目录名因版本而异）
        val javaBin = File(prefix, "bin/java")
        if (javaBin.exists()) {
            runCatching { javaBin.toPath().toRealPath().toFile() }.getOrNull()?.let { real ->
                val home = real.parentFile?.parentFile
                if (home != null) {
                    val kt = File(home, "bin/keytool")
                    if (kt.canExecute()) return kt.absolutePath
                }
            }
        }
        // 2) 遍历 lib/jvm/*/bin/keytool
        File(prefix, "lib/jvm").listFiles()?.sortedBy { it.name }?.forEach { home ->
            val kt = File(home, "bin/keytool")
            if (kt.canExecute()) return kt.absolutePath
        }
        // 3) 标准路径兜底
        val std = File(prefix, "lib/jvm/java-21-openjdk/bin/keytool")
        if (std.canExecute()) return std.absolutePath
        // 4) 最后才退回 bin/keytool（供诊断，通常已失败）
        return File(prefix, "bin/keytool").absolutePath
    }

    private fun GenerateSpec.algorithmSafeName(): String =
        alias.replace(Regex("[,=]"), "_").ifBlank { "RenPyndIDE" }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._\\-]"), "_").take(80)
        return if (cleaned.endsWith(".jks", true) || cleaned.endsWith(".keystore", true)) cleaned else "$cleaned.jks"
    }

    private fun guessName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        } catch (e: Exception) { null }
    }
}
