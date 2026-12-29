package com.renpy.mobile

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.renpy.mobile.core.update.UpdatePolicy
import com.renpy.mobile.installer.SilentInstaller
import java.io.File
import java.security.MessageDigest

/**
 * 更新包签名校验与安装（Android 侧）。
 *
 * 铁律：绝不安装「包名不一致」「签名证书与当前安装包不一致」「SHA-256 不匹配」的 APK。
 * 校验在后台线程执行；通过后回到主线程调 SilentInstaller（优先用户已授权的 Shizuku，失败回退系统安装器）。
 */
object VerifiedUpdateInstaller {

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun sha256OfSig(sig: Signature): String {
        val d = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    @Suppress("DEPRECATION")
    private fun currentPackageInfo(context: Context): PackageInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                context.packageManager.getPackageInfo(
                    context.packageName, PackageManager.GET_SIGNING_CERTIFICATES,
                )
            } else {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            }
        } catch (_: Throwable) { null }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(context: Context, file: File): PackageInfo? {
        return try {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            }
            info?.applicationInfo?.let {
                it.sourceDir = file.absolutePath
                it.publicSourceDir = file.absolutePath
            }
            info
        } catch (_: Throwable) { null }
    }

    @Suppress("DEPRECATION")
    private fun signersOf(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = ArrayList<Signature>()
        if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo
            if (si != null) {
                val arr = si.apkContentsSigners
                arr?.forEach { sigs.add(it) }
            }
        } else {
            info.signatures?.forEach { sigs.add(it) }
        }
        return sigs.mapTo(HashSet()) { sha256OfSig(it) }
    }

    fun currentSignerSha256(context: Context): Set<String> = signersOf(currentPackageInfo(context))

    fun archiveSignerSha256(context: Context, apkFile: File): Set<String> =
        signersOf(archiveInfo(context, apkFile))

    /**
     * 同步校验（必须在 IO/后台线程调用）：通过返回 Pair(true, 提示语)，拒绝时删除危险包并返回原因。
     */
    fun verifySync(context: Context, apkFile: File, expectedSha256: String): Pair<Boolean, String> {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return false to "更新包不存在或为空，已拒绝安装"
        }
        if (expectedSha256.isNotBlank() && !UpdatePolicy.verifySha256(apkFile, expectedSha256)) {
            runCatching { apkFile.delete() }
            return false to "SHA-256 校验不匹配，文件可能被篡改或损坏，已拒绝并删除"
        }
        val info = archiveInfo(context, apkFile)
        val pkg = info?.packageName.orEmpty()
        if (pkg.isBlank()) {
            runCatching { apkFile.delete() }
            return false to "无法解析该文件为合法 APK，已拒绝"
        }
        if (pkg != context.packageName) {
            runCatching { apkFile.delete() }
            return false to "更新包包名（$pkg）与当前应用（${context.packageName}）不一致，已拒绝并删除"
        }
        val currentSigners = currentSignerSha256(context)
        val apkSigners = archiveSignerSha256(context, apkFile)
        if (currentSigners.isEmpty() || apkSigners.isEmpty() || apkSigners.intersect(currentSigners).isEmpty()) {
            runCatching { apkFile.delete() }
            return false to "更新包签名证书与当前安装应用不一致，已拒绝并删除"
        }
        val digestNote = if (expectedSha256.isNotBlank()) "SHA-256 与签名证书均已通过" else "签名证书校验已通过"
        return true to digestNote
    }

    /** 后台校验 + 主线程调起安装（回调也保证在主线程）。 */
    fun verifyAndInstallAsync(
        context: Context,
        apkFile: File,
        expectedSha256: String,
        onResult: (ok: Boolean, message: String) -> Unit,
    ) {
        val appCtx = context.applicationContext
        Thread {
            val (ok, msg) = verifySync(appCtx, apkFile, expectedSha256)
            mainHandler.post {
                if (!ok) {
                    onResult(false, msg)
                } else {
                    SilentInstaller.installApk(appCtx, apkFile.absolutePath) { err ->
                        mainHandler.post { onResult(false, err) }
                    }
                    onResult(true, "$msg，已调起安装器")
                }
            }
        }.apply { isDaemon = true; start() }
    }
}
