package com.renpy.mobile.core.github

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.renpy.mobile.core.extension.JsonLite
import com.renpy.mobile.core.vault.VaultCrypto
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * 用本机 JDK HttpServer 模拟 GitHub OAuth + Contents REST API，端到端验证：
 * 设备流登录轮询、公开仓拒绝上传硬红线、私有仓自动创建/更新（带 sha）/列表/下载与 VaultCrypto 解密闭环。
 */
class GitHubVaultApiTest {

    private var server: HttpServer? = null
    private var baseUrl = ""
    private val pollCount = AtomicInteger(0)
    private var putCount = 0
    private var updatePutHadSha = false
    private var createBodySawPrivateTrue = false
    private var repoCreated = false
    private val stored = mutableMapOf<String, Pair<String, Int>>() // path -> (base64, shaVer)

    @Before
    fun startServer() {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex -> handle(ex) }
        s.start()
        server = s
        baseUrl = "http://127.0.0.1:${s.address.port}"
    }

    @After
    fun stopServer() {
        server?.stop(0)
    }

    private fun send(ex: HttpExchange, code: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(code, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path ?: "/"
        val method = ex.requestMethod
        when {
            path == "/login/device/code" -> {
                check(ex.requestHeaders.getFirst("Accept")?.contains("application/json") == true) { "OAuth 端点必须请求 JSON" }
                send(ex, 200,
                    """{"device_code":"dc-1","user_code":"ABCD-1234","verification_uri":"$baseUrl/login/device","verification_uri_complete":"$baseUrl/login/device?user_code=ABCD-1234","expires_in":900,"interval":1}""")
            }

            path == "/login/oauth/access_token" -> {
                if (pollCount.incrementAndGet() == 1) send(ex, 200, """{"error":"authorization_pending"}""")
                else send(ex, 200, """{"access_token":"tok-xyz","token_type":"bearer"}""")
            }

            path == "/user" -> {
                val auth = ex.requestHeaders.getFirst("Authorization")
                if (auth == "Bearer tok-xyz") send(ex, 200, """{"login":"testuser"}""")
                else send(ex, 401, """{"message":"Bad credentials"}""")
            }

            path == "/user/repos" && method == "POST" -> {
                val body = JsonLite.parseObject(ex.requestBody.bufferedReader().readText())
                createBodySawPrivateTrue = body["private"] as? Boolean == true
                repoCreated = true
                send(ex, 201, """{"name":"vault-repo","private":true,"default_branch":"main"}""")
            }

            path == "/repos/testuser/public-vault" -> send(ex, 200, """{"private":false,"default_branch":"main"}""")

            path == "/repos/testuser/vault-repo" -> {
                if (repoCreated) send(ex, 200, """{"private":true,"default_branch":"main"}""")
                else send(ex, 404, """{"message":"Not Found"}""")
            }

            path.startsWith("/repos/testuser/vault-repo/contents/") -> {
                val relDecoded = java.net.URLDecoder.decode(
                    path.removePrefix("/repos/testuser/vault-repo/contents/"), StandardCharsets.UTF_8.name()
                )
                if (method == "GET") {
                    val exact = stored[relDecoded]
                    if (exact != null) {
                        val b64 = exact.first.chunked(60).joinToString("\n") // 模拟 GitHub 带换行的 base64
                        send(ex, 200, """{"path":"$relDecoded","sha":"sha-${exact.second}","type":"file","content":${JsonLite.stringify(b64)}}""")
                    } else {
                        val children = stored.keys.filter { it.startsWith("$relDecoded/") }
                        if (children.isNotEmpty()) {
                            val arr = children.map { mapOf("path" to it, "type" to "file") }
                            send(ex, 200, JsonLite.stringify(arr))
                        } else {
                            send(ex, 404, """{"message":"Not Found"}""")
                        }
                    }
                } else if (method == "PUT") {
                    val body = JsonLite.parseObject(ex.requestBody.bufferedReader().readText())
                    if (stored.containsKey(relDecoded) && body["sha"] != null) updatePutHadSha = true
                    val decodedBytes = Base64.getDecoder().decode(body["content"] as String)
                    val b64Canonical = Base64.getEncoder().encodeToString(decodedBytes)
                    val nextVer = (stored[relDecoded]?.second ?: 0) + 1
                    stored[relDecoded] = Pair(b64Canonical, nextVer)
                    putCount++
                    send(ex, 200, """{"content":{"path":"$relDecoded"}}""")
                } else {
                    send(ex, 405, "{}")
                }
            }

            else -> send(ex, 404, """{"message":"unhandled: $method $path"}""")
        }
    }

    @Test
    fun deviceFlowLoginAndPublicRepoRefusal() {
        val api = GitHubVaultApi(baseUrl, baseUrl)
        val dc = api.startDeviceFlow("client-123")
        assertEquals("$baseUrl/login/device?user_code=ABCD-1234", dc.verificationUriComplete)
        assertEquals("ABCD-1234", dc.userCode)
        assertNull("第一次轮询用户尚未授权应返回 null", api.pollDeviceToken("client-123", dc.deviceCode))
        val token = api.pollDeviceToken("client-123", dc.deviceCode)
        assertEquals("tok-xyz", token)
        assertEquals("testuser", api.getLogin(token!!))

        assertThrows(SecurityException::class.java) {
            api.ensurePrivateVaultRepo(token, "testuser", "public-vault")
        }
        assertEquals("公开仓被拒时绝不能有任何写文件请求", 0, putCount)
    }

    @Test
    fun encryptedVaultEndToEndOnPrivateRepo() {
        val api = GitHubVaultApi(baseUrl, baseUrl)
        val token = "tok-xyz"
        val repo = api.ensurePrivateVaultRepo(token, "testuser", "vault-repo")
        assertTrue(createBodySawPrivateTrue)

        val pass = "Vault-Pass-2026".toCharArray()
        val originalJks = ByteArray(2048) { (it % 251).toByte() }
        val env = VaultCrypto.encrypt(mapOf("renpy.jks" to originalJks), pass)

        val savedPath = api.uploadVaultEnvelope(token, repo, "vault/device1.vault.json", env)
        assertEquals("vault/device1.vault.json", savedPath)
        api.uploadVaultEnvelope(token, repo, "vault/device1.vault.json", env)
        assertEquals("第二次同路径上传应携带 sha 走更新", true, updatePutHadSha)

        val list = api.listVaultPaths(token, repo, "vault")
        assertEquals(listOf("vault/device1.vault.json"), list)
        val downloaded = api.downloadVaultEnvelope(token, repo, savedPath)
        val restored = VaultCrypto.decrypt(downloaded, pass)
        assertTrue(originalJks.contentEquals(restored["renpy.jks"]))
        assertEquals(2, putCount)
    }
}
