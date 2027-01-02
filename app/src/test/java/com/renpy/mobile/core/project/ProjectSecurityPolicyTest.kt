package com.renpy.mobile.core.project

import com.renpy.mobile.engine.ApkAssets
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ProjectSecurityPolicyTest {

    @Test
    fun distributionFilterKeepsRealGameAndStripsDebugBackdoorAndCache() {
        assertTrue(BuildArtifactFilter.shouldSkip("debug_console.rpy"))
        assertTrue(BuildArtifactFilter.shouldSkip("sub/debug_console.rpyc"))
        assertTrue(BuildArtifactFilter.shouldSkip("debug_cmd.txt"))
        assertTrue(BuildArtifactFilter.shouldSkip("game/debug_out.txt"))
        assertTrue(BuildArtifactFilter.shouldSkip("renpy/__pycache__/common.cpython-312.pyc", skipDebugArtifacts = false))

        assertFalse(BuildArtifactFilter.shouldSkip("script.rpy"))
        assertFalse(BuildArtifactFilter.shouldSkip("script.rpyc"))
        assertFalse(BuildArtifactFilter.shouldSkip("images/bg.png"))
    }

    @Test
    fun aiPathPolicyBlocksSecretAndConfigBypassButAllowsScripts() {
        assertTrue(AiPathPolicy.isSecretFile("android-build.json"))
        assertTrue(AiPathPolicy.isSecretFile(".apk-assets/signing.keystore"))
        assertTrue(AiPathPolicy.isSecretFile("keys/MyKey.JKS"))
        assertTrue(AiPathPolicy.isSecretFile("keystore.properties"))

        // 关键：不能通过 ide_write_file 直写 android-build.json 绕过切 debug 审批
        assertTrue(AiPathPolicy.isBlockedForWrite("android-build.json"))
        assertTrue(AiPathPolicy.isBlockedForWrite(".apk-assets/icon.png"))
        assertTrue(AiPathPolicy.isBlockedForWrite(".renpyndide/extensions/x/state.json"))
        assertTrue(AiPathPolicy.isBlockedForWrite("sub\\my.keystore"))

        assertFalse(AiPathPolicy.isBlockedForWrite("game/script.rpy"))
        assertFalse(AiPathPolicy.isSecretFile("game/script.rpy"))
        assertFalse(AiPathPolicy.isSecretFile("images/a.png"))
    }

    @Test
    fun readBoundedBytesNeverReadsWholeHugeFile() {
        val dir = Files.createTempDirectory("bound-read-").toFile()
        try {
            val f = File(dir, "big.bin")
            val block = ByteArray(1024) { 0x41 }
            f.outputStream().use { out -> repeat(2048) { out.write(block) } } // 2MB
            val (small, truncated) = AiPathPolicy.readBoundedBytes(f, 4096)
            assertEquals(4096, small.size)
            assertTrue(truncated)

            val exact = File(dir, "exact.bin").apply { writeBytes(ByteArray(512) { 7 }) }
            val (eb, et) = AiPathPolicy.readBoundedBytes(exact, 512)
            assertEquals(512, eb.size)
            assertFalse(et)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun apkAssetsRoundTripsEscapesAndPasswordsWithoutRegexCorruption() {
        val dir = Files.createTempDirectory("apk-cfg-").toFile()
        try {
            val storePass = "S\\\"key\\\\pass\nline2\t\"quote\"\\u0041\u4e2d\u6587 $100 %s"
            val keyPass = "kp\\\\\"end\\"
            val cfg = ApkAssets.Config(
                appName = "测试\"游戏\"\\名称",
                packageName = "com.example.test",
                version = "1.2.3",
                iconPath = "game/images/icon.png",
                splashPath = "game/images/splash.png",
                signingMode = "custom",
                keystorePath = dir.absolutePath + "/a b/key.jks",
                keyAlias = "release-key",
                storePassword = storePass,
                keyPassword = keyPass,
                buildMode = "debug",
            )
            ApkAssets.save(dir.absolutePath, cfg)
            val loaded = ApkAssets.load(dir.absolutePath)
            assertEquals(cfg.appName, loaded.appName)
            assertEquals(storePass, loaded.storePassword)
            assertEquals(keyPass, loaded.keyPassword)
            assertEquals(cfg.keystorePath, loaded.keystorePath)
            // debug 热更新已下线：旧配置里的 debug 读取时统一归一化为 release
            assertEquals("release", loaded.buildMode)
        } finally {
            dir.deleteRecursively()
        }
    }
}
