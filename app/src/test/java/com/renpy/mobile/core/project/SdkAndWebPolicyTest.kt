package com.renpy.mobile.core.project

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SdkAndWebPolicyTest {

    @Test
    fun sdkLocatorSkipsDecoyStdlibDirAndRequiresRealEngineRoot() {
        val root = Files.createTempDirectory("sdk-loc-").toFile()
        try {
            // 干扰目录：半截标准库但缺 renpy.py / renpy 包，位于先扫描到的路径
            val decoy = File(root, "8.6.1/sdk/renpy-broken/sdk/renpy-8.6.1-sdk/lib/python3.12/encodings")
            decoy.mkdirs()
            val decoyBase = decoy.parentFile?.parentFile?.parentFile
            assertFalse(SdkLocator.isValidSdkBase(decoyBase))

            // 真 SDK 目录（名字排序更靠后，若只看 firstOrNull 必抓错）
            val goodBase = File(root, "8.6.1/sdk/renpy-8.6.1-sdk")
            File(goodBase, "lib/python3.12/encodings").mkdirs()
            File(goodBase, "renpy").mkdirs()
            File(goodBase, "renpy.py").writeText("# entry")

            val found = SdkLocator.findSdkRoot(root)
            assertNotNull(found)
            assertEquals(goodBase.canonicalFile, found!!.canonicalFile)

            // 模拟 SDK 被删除后 isValidSdkBase 立即失效（缓存不会返回死路径）
            File(goodBase, "renpy.py").delete()
            assertFalse(SdkLocator.isValidSdkBase(goodBase))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun webUrlPolicyBlocksFileJsDataAndOnlyAllowsHttpHttps() {
        assertNull(WebUrlPolicy.normalize("file:///data/user/0/com.renpy.mobile/shared_prefs/x.xml"))
        assertNull(WebUrlPolicy.normalize("javascript:alert(1)"))
        assertNull(WebUrlPolicy.normalize("  DATA:text/html,<script>alert(1)</script>"))
        assertNull(WebUrlPolicy.normalize("intent://scan#Intent;scheme=zxing;end"))
        assertNull(WebUrlPolicy.normalize("customapp://open/page"))

        assertEquals("https://renpy.org/doc/", WebUrlPolicy.normalize("renpy.org/doc/"))
        assertEquals("http://example.com/a:8080", WebUrlPolicy.normalize("http://example.com/a:8080"))
        assertEquals("https://example.com:8080/x", WebUrlPolicy.normalize("example.com:8080/x"))
        assertTrue(WebUrlPolicy.isBlockedNavigation("file:///etc/passwd"))
        assertFalse(WebUrlPolicy.isBlockedNavigation("https://example.com/file:abc"))
    }
}
