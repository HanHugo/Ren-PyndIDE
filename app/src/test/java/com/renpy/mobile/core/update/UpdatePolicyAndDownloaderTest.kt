package com.renpy.mobile.core.update

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatePolicyAndDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun releaseParserPicksArm64NonDebugAndRejectsHttp() {
        val digest = "a".repeat(64)
        val json = """
        {
          "tag_name": "v2.0.0",
          "html_url": "https://github.com/HanHugo/Ren-PyndIDE/releases/tag/v2.0.0",
          "name": "v2.0.0",
          "body": "更新说明",
          "assets": [
            {"name": "app-debug.apk", "browser_download_url": "https://github.com/x/app-debug.apk", "size": 100},
            {"name": "armeabi-v7a-release.apk", "browser_download_url": "https://github.com/x/v7a.apk"},
            {"name": "evil-http.apk", "browser_download_url": "http://evil.test/a.apk"},
            {"name": "not-an-apk.txt", "browser_download_url": "https://github.com/x/a.txt"},
            {"name": "app-arm64-v8a-release.apk", "browser_download_url": "https://github.com/x/arm64.apk",
             "digest": "sha256:$digest", "size": 12345},
            {"name": "universal-release.apk", "browser_download_url": "https://github.com/x/uni.apk"}
          ]
        }
        """.trimIndent()
        val rel = UpdatePolicy.parseRelease(json)
        assertEquals("v2.0.0", rel.tag)
        assertTrue(rel.hasDirectApk)
        assertEquals(4, rel.assets.size)
        val p = rel.preferred!!
        assertEquals("app-arm64-v8a-release.apk", p.name)
        assertEquals(digest, p.sha256)
        assertEquals(12345L, p.sizeBytes)

        val onlyHttp = UpdatePolicy.parseRelease(
            """{"tag_name":"v2","html_url":"https://github.com/r","assets":[{"name":"a.apk","browser_download_url":"http://x/a.apk"}]}"""
        )
        assertNull(onlyHttp.preferred)
        assertFalse(onlyHttp.hasDirectApk)
        assertTrue(UpdatePolicy.isNewer("v2.1", "2.0.9"))
        assertFalse(UpdatePolicy.isNewer("v2.0.0", "2.0"))
    }

    @Test
    fun downloadCompleteShaVerifyAndRedirectGuard() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val payload = ByteArray(256 * 1024) { (it % 251).toByte() }
        val expectedSha = sha256Hex(payload)
        server.createContext("/ok.apk") { ex ->
            ex.sendResponseHeaders(200, payload.size.toLong())
            ex.responseBody.use { it.write(payload) }
        }
        server.createContext("/downgrade") { ex ->
            ex.responseHeaders.add("Location", "http://evil-external.test/a.apk")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}"
        try {
            val dest = File(tmp.newFolder("dl"), "update.apk")
            val out = UpdateDownloader.download(
                url = "$base/ok.apk", destFile = dest, allowLoopbackHttpForTest = true,
            )
            assertTrue(out.message, out.ok)
            assertEquals(payload.size.toLong(), out.bytesWritten)
            assertTrue(UpdatePolicy.verifySha256(dest, expectedSha))
            assertFalse(UpdatePolicy.verifySha256(dest, "b".repeat(64)))
            assertFalse(UpdatePolicy.verifySha256(dest, "not-hex"))

            assertFalse(UpdateDownloader.download("http://evil.test/a.apk", dest, allowLoopbackHttpForTest = true).ok)

            val red = UpdateDownloader.download("$base/downgrade", dest, allowLoopbackHttpForTest = true)
            assertFalse(red.ok)
            assertTrue(red.message.isNotBlank())
            assertTrue(red.message.contains("http") || red.message.contains("重定向"))
            assertFalse(File(dest.parentFile, dest.name + ".part").exists())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun midDownloadCancelDeletesPartFile() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stream") { ex ->
            ex.sendResponseHeaders(200, 10_000_000L)
            try {
                for (i in 0 until 400) {
                    ex.responseBody.write(ByteArray(16 * 1024))
                    ex.responseBody.flush()
                    Thread.sleep(10)
                }
            } catch (_: Throwable) {
            } finally {
                try { ex.close() } catch (_: Throwable) {}
            }
        }
        server.start()
        try {
            val dir = tmp.newFolder("cancel-part")
            val dest = File(dir, "stream.apk")
            val bytesSeen = AtomicLong(0L)
            val cancelRequested = AtomicBoolean(false)
            var outcome: UpdateDownloader.Outcome? = null
            val th = Thread {
                outcome = UpdateDownloader.download(
                    url = "http://127.0.0.1:${server.address.port}/stream",
                    destFile = dest,
                    allowLoopbackHttpForTest = true,
                    onProgress = { downloaded, _ -> bytesSeen.set(downloaded) },
                    isCancelled = { cancelRequested.get() },
                )
            }
            th.start()
            val deadline = System.currentTimeMillis() + 3000L
            while (bytesSeen.get() < 64 * 1024L && System.currentTimeMillis() < deadline) Thread.sleep(20)
            cancelRequested.set(true)
            th.join(10_000L)
            assertFalse("下载线程应已结束", th.isAlive)
            assertTrue(outcome!!.cancelled)
            assertFalse(outcome!!.ok)
            assertFalse(dest.exists())
            assertFalse(File(dir, "stream.apk.part").exists())
        } finally {
            server.stop(0)
        }
    }
}
