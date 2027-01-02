package com.renpy.mobile.engine

import android.content.Context
import android.system.Os
import com.renpy.mobile.core.github.GitHubVaultApi
import com.renpy.mobile.core.vault.VaultCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 本地签名密钥云保险箱服务（Android 层，连接 GitHubVaultApi + VaultCrypto + SigningKeys）：
 * - GitHub Token 用 Android Keystore AES-GCM 加密后存 MODE_PRIVATE SharedPreferences，不落明文。
 * - 备份前自动加密所有本地私有 keystore（PBKDF2 + AES-256-GCM），且强制目标仓为私有仓（公开仓拒传）。
 * - 恢复默认非破坏性：同名同内容跳过；同名不同内容自动生成不冲突的新文件名，绝不覆盖现有密钥。
 */
class VaultService(private val context: Context, private val api: GitHubVaultApi = GitHubVaultApi()) {

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    val loggedIn: Boolean get() = !readToken().isNullOrBlank()

    fun savedClientId(): String = prefs.getString(K_CLIENT_ID, "").orEmpty()

    fun saveClientId(clientId: String) {
        prefs.edit().putString(K_CLIENT_ID, clientId.trim()).apply()
    }

    fun cachedLogin(): String = prefs.getString(K_LOGIN, "").orEmpty()

    fun logout() {
        prefs.edit().remove(K_TOKEN_ENC).remove(K_LOGIN).apply()
    }

    fun currentTokenOrNull(): String? = readToken()

    private fun readToken(): String? {
        val enc = prefs.getString(K_TOKEN_ENC, null) ?: return null
        return runCatching { KeyStorePasswordCipher.decrypt(enc) }.getOrNull()
    }

    private fun persistToken(token: String, login: String) {
        val enc = KeyStorePasswordCipher.encrypt(token)
        prefs.edit().putString(K_TOKEN_ENC, enc).putString(K_LOGIN, login).apply()
    }

    suspend fun loginWithPat(rawToken: String): String = withContext(Dispatchers.IO) {
        val token = rawToken.trim()
        require(token.isNotEmpty()) { "GitHub Token 不能为空" }
        val login = api.getLogin(token)
        persistToken(token, login)
        login
    }

    suspend fun startDeviceFlow(clientId: String): GitHubVaultApi.DeviceCode =
        withContext(Dispatchers.IO) { api.startDeviceFlow(clientId) }

    suspend fun pollDeviceToken(clientId: String, deviceCode: String): String? = withContext(Dispatchers.IO) {
        val token = api.pollDeviceToken(clientId, deviceCode) ?: return@withContext null
        val login = api.getLogin(token)
        persistToken(token, login)
        saveClientId(clientId)
        token
    }

    private fun tokenOrThrow(): String = readToken() ?: throw IllegalStateException("请先登录 GitHub（或粘贴 Token 登录）")

    suspend fun backupLocalKeystores(
        passphrase: CharArray,
        repoName: String = GitHubVaultApi.DEFAULT_VAULT_REPO,
    ): Pair<String, Int> = withContext(Dispatchers.IO) {
        require(passphrase.size >= 8) { "保险箱口令至少需要 8 位" }
        val token = tokenOrThrow()
        val files = SigningKeys.list(context)
        require(files.isNotEmpty()) { "私有签名目录里还没有可备份的密钥文件" }
        val entries = LinkedHashMap<String, ByteArray>()
        for (f in files) {
            require(f.length() <= MAX_SINGLE_KEY_BYTES) { "密钥文件过大：${f.name}" }
            entries[f.name] = f.readBytes()
        }
        val envelope = VaultCrypto.encrypt(entries, passphrase)
        val owner = api.getLogin(token)
        val repo = api.ensurePrivateVaultRepo(token, owner, repoName)
        val relPath = "$VAULT_DIR/$BUNDLE_NAME"
        api.uploadVaultEnvelope(token, repo, relPath, envelope)
        Pair(repo.fullName, entries.size)
    }

    suspend fun restoreKeystores(
        passphrase: CharArray,
        repoName: String = GitHubVaultApi.DEFAULT_VAULT_REPO,
    ): List<String> = withContext(Dispatchers.IO) {
        require(passphrase.isNotEmpty()) { "请输入保险箱口令" }
        val token = tokenOrThrow()
        val owner = api.getLogin(token)
        val repo = api.ensurePrivateVaultRepo(token, owner, repoName)
        val relPath = "$VAULT_DIR/$BUNDLE_NAME"
        val envelope = api.downloadVaultEnvelope(token, repo, relPath)
        val decrypted = try {
            VaultCrypto.decrypt(envelope, passphrase)
        } catch (se: SecurityException) {
            throw SecurityException("解密失败：保险箱口令错误或远端密文已损坏", se)
        }
        val destDir = File(context.filesDir, "signing").apply { mkdirs() }
        val restored = mutableListOf<String>()
        for ((name, bytes) in decrypted) {
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (!safe.endsWith(".jks") && !safe.endsWith(".keystore")) continue
            var dst = File(destDir, safe)
            if (dst.exists()) {
                if (dst.readBytes().contentEquals(bytes)) continue // 完全一致无需重写
                val dot = safe.lastIndexOf('.')
                val base = if (dot > 0) safe.substring(0, dot) else safe
                val ext = if (dot > 0) safe.substring(dot) else ".jks"
                var n = 1
                while (File(destDir, "${base}_restored$n$ext").exists()) n++
                dst = File(destDir, "${base}_restored$n$ext")
            }
            val tmp = File(destDir, dst.name + ".tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            runCatching { Os.chmod(tmp.absolutePath, 384) }
            if (!tmp.renameTo(dst)) {
                dst.writeBytes(bytes)
                runCatching { Os.chmod(dst.absolutePath, 384) }
                tmp.delete()
            }
            restored.add(dst.name)
        }
        restored
    }

    companion object {
        /** 内置 GitHub OAuth App 的公开 Client ID（开启 Device Flow），非机密，预置后所有用户一键登录。 */
        const val DEFAULT_OAUTH_CLIENT_ID: String = "Ov23liNF27NKfZncc0tM"

        private const val PREFS_NAME = "github_vault_prefs"
        private const val K_TOKEN_ENC = "gh_token_enc"
        private const val K_LOGIN = "gh_login"
        private const val K_CLIENT_ID = "gh_client_id"
        private const val VAULT_DIR = "vault"
        private const val BUNDLE_NAME = "renpy-signing-bundle.vault.json"
        private const val MAX_SINGLE_KEY_BYTES = 32L * 1024 * 1024
    }
}
