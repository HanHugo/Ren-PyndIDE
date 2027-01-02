package com.renpy.mobile.core.github

import com.renpy.mobile.core.extension.JsonLite
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * GitHub OAuth 设备流登录 + 私有保险箱仓库读写客户端（纯 JVM，可注入本地测试服务器做单测）。
 * 安全不变量：任何上传前必须确认目标仓 private == true，若同名仓为公开仓立即拒绝并抛 SecurityException。
 */
class GitHubVaultApi(
    private val apiBase: String = "https://api.github.com",
    private val webBase: String = "https://github.com",
) {

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val verificationUriComplete: String = "",
        val expiresInSec: Long,
        val intervalSec: Long,
    )

    data class VaultRepo(val owner: String, val name: String, val defaultBranch: String) {
        val fullName: String get() = "$owner/$name"
    }

    // ── 1. OAuth Device Flow ──
    fun startDeviceFlow(clientId: String, scope: String = "repo"): DeviceCode {
        val json = postForm(
            "${webBase.trimEnd('/')}/login/device/code",
            mapOf("client_id" to clientId, "scope" to scope),
            token = null,
        )
        return DeviceCode(
            deviceCode = str(json, "device_code"),
            userCode = str(json, "user_code"),
            verificationUri = (json["verification_uri"] as? String).takeIf { !it.isNullOrBlank() }
                ?: "${webBase.trimEnd('/')}/login/device",
            verificationUriComplete = (json["verification_uri_complete"] as? String)?.trim().orEmpty(),
            expiresInSec = (json["expires_in"] as? Number)?.toLong() ?: 900L,
            intervalSec = (json["interval"] as? Number)?.toLong() ?: 5L,
        )
    }

    /** 返回 access_token；仍在等待用户授权时返回 null；授权被拒/过期抛 SecurityException。 */
    fun pollDeviceToken(clientId: String, deviceCode: String): String? {
        val json = postForm(
            "${webBase.trimEnd('/')}/login/oauth/access_token",
            mapOf(
                "client_id" to clientId,
                "device_code" to deviceCode,
                "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
            ),
            token = null,
        )
        (json["access_token"] as? String)?.takeIf { it.isNotBlank() }?.let { return it }
        return when (val err = json["error"] as? String) {
            null, "authorization_pending", "slow_down" -> null
            "expired_token", "access_denied" -> throw SecurityException("GitHub 登录已取消或授权码过期：$err")
            else -> throw SecurityException("GitHub 登录失败：$err")
        }
    }

    // ── 2. 身份与私有仓库 ──
    fun getLogin(token: String): String = str(request("GET", "${apiBase.trimEnd('/')}/user", token, null), "login")

    fun ensurePrivateVaultRepo(token: String, owner: String, repoName: String): VaultRepo {
        val safeName = repoName.trim().ifBlank { DEFAULT_VAULT_REPO }
        val base = apiBase.trimEnd('/')
        val existing = rawRequest("GET", "$base/repos/${encSeg(owner)}/${encSeg(safeName)}", token, null)
        if (existing.code == 200) {
            val obj = parseObj(existing.body)
            val isPrivate = obj["private"] as? Boolean == true
            if (!isPrivate) {
                throw SecurityException("同名 GitHub 仓库 $owner/$safeName 是公开仓，拒绝向公开仓上传签名私钥！")
            }
            val branch = (obj["default_branch"] as? String)?.takeIf { it.isNotBlank() } ?: "main"
            return VaultRepo(owner, safeName, branch)
        }
        if (existing.code != 404) throw GitHubApiException(existing.code, "查询仓库失败：${existing.body.take(200)}")
        val created = request(
            "POST", "$base/user/repos", token,
            mapOf(
                "name" to safeName,
                "private" to true,
                "auto_init" to true,
                "description" to "Ren-PyndIDE encrypted signing-key vault (client-side AES-256-GCM encrypted)",
            ),
        )
        if (created["private"] as? Boolean != true) {
            throw SecurityException("GitHub 返回的新建仓库不是私有仓，已中止上传")
        }
        val branch = (created["default_branch"] as? String)?.takeIf { it.isNotBlank() } ?: "main"
        return VaultRepo(owner, safeName, branch)
    }

    // ── 3. 保险箱文件读写（外层已是 VaultCrypto 密文信封） ──
    fun uploadVaultEnvelope(token: String, repo: VaultRepo, relPath: String, envelopeJson: String): String {
        val cleanRel = sanitizeRelPath(relPath)
        val url = "${apiBase.trimEnd('/')}/repos/${encSeg(repo.owner)}/${encSeg(repo.name)}/contents/$cleanRel"
        val sha = existingFileSha(token, url)
        val body = linkedMapOf<String, Any?>(
            "message" to "Update encrypted signing vault entry via Ren-PyndIDE",
            "content" to Base64.getEncoder().encodeToString(envelopeJson.toByteArray(StandardCharsets.UTF_8)),
            "branch" to repo.defaultBranch,
        )
        if (sha != null) body["sha"] = sha
        val res = request("PUT", url, token, body)
        return ((res["content"] as? Map<*, *>)?.get("path") as? String) ?: cleanRel
    }

    fun listVaultPaths(token: String, repo: VaultRepo, dirRelPath: String = "vault"): List<String> {
        val cleanRel = sanitizeRelPath(dirRelPath)
        val url = "${apiBase.trimEnd('/')}/repos/${encSeg(repo.owner)}/${encSeg(repo.name)}/contents/$cleanRel"
        val raw = requestRaw(token, url)
        val parsed = JsonLite.parse(raw)
        val out = mutableListOf<String>()
        if (parsed is List<*>) {
            for (item in parsed) {
                val m = item as? Map<*, *> ?: continue
                val path = m["path"] as? String ?: continue
                val type = m["type"] as? String ?: ""
                if (type == "file" && (path.endsWith(".vault.json") || path.endsWith(".json"))) out.add(path)
            }
        }
        return out.sorted()
    }

    fun downloadVaultEnvelope(token: String, repo: VaultRepo, relPath: String): String {
        val cleanRel = sanitizeRelPath(relPath)
        val url = "${apiBase.trimEnd('/')}/repos/${encSeg(repo.owner)}/${encSeg(repo.name)}/contents/$cleanRel"
        val obj = request("GET", url, token, null)
        val encoded = (obj["content"] as? String)?.replace("\n", "")?.replace("\r", "")
            ?: throw GitHubApiException(200, "仓库文件缺少 content 字段（可能超过 1MB 或非文件）")
        return String(Base64.getMimeDecoder().decode(encoded), StandardCharsets.UTF_8)
    }

    private fun existingFileSha(token: String, contentsUrl: String): String? {
        val r = rawRequest("GET", contentsUrl, token, null)
        if (r.code == 404) return null
        if (r.code != 200) throw GitHubApiException(r.code, "读取远端文件信息失败：${r.body.take(160)}")
        return (parseObj(r.body)["sha"] as? String)?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeRelPath(rel: String): String {
        val clean = rel.trim().trimStart('/')
        require(clean.isNotEmpty() && ".." !in clean.split('/')) { "非法保险箱相对路径" }
        return clean.split('/').filter { it.isNotBlank() }.joinToString("/") { encSeg(it) }
    }

    private fun encSeg(s: String): String =
        URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun str(obj: Map<String, Any?>, key: String): String =
        (obj[key] as? String)?.takeIf { it.isNotBlank() } ?: throw GitHubApiException(200, "GitHub 响应缺少 $key 字段")

    @Suppress("UNCHECKED_CAST")
    private fun parseObj(text: String): Map<String, Any?> = JsonLite.parse(text) as Map<String, Any?>

    private data class RawResp(val code: Int, val body: String)

    private fun request(method: String, url: String, token: String?, body: Map<String, Any?>?): Map<String, Any?> {
        val r = rawRequest(method, url, token, body)
        if (r.code !in 200..299) throw GitHubApiException(r.code, "GitHub API $method 失败 (${r.code})：${r.body.take(200)}")
        return parseObj(r.body)
    }

    private fun requestRaw(token: String?, url: String): String {
        val r = rawRequest("GET", url, token, null)
        if (r.code !in 200..299) throw GitHubApiException(r.code, "GitHub API GET 失败 (${r.code})")
        return r.body
    }

    private fun postForm(url: String, params: Map<String, String>, token: String?): Map<String, Any?> {
        val form = params.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, StandardCharsets.UTF_8.name()) + "=" +
                URLEncoder.encode(v, StandardCharsets.UTF_8.name())
        }
        val conn = open(url, token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        // GitHub OAuth 端点只有收到 Accept: application/json 才返回 JSON，否则默认回 URL 编码文本导致 JSON 解析失败
        conn.setRequestProperty("Accept", "application/json")
        try {
            conn.outputStream.use { it.write(form.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val text = readBody(conn, code)
            if (code !in 200..299) throw GitHubApiException(code, "GitHub OAuth 请求失败 ($code)")
            return parseObj(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun rawRequest(method: String, url: String, token: String?, body: Map<String, Any?>?): RawResp {
        val conn = open(url, token)
        conn.requestMethod = method
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val payload = JsonLite.stringify(body).toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { os: OutputStream -> os.write(payload) }
        }
        try {
            val code = conn.responseCode
            return RawResp(code, readBody(conn, code))
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, token: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "RenPyndIDE-Android")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
        return conn
    }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        return stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    class GitHubApiException(val statusCode: Int, message: String) : Exception(message)

    companion object {
        const val DEFAULT_VAULT_REPO = "RenPyndIDE-key-vault"
    }
}
