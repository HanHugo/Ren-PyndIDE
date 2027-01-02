package com.renpy.mobile.core.visual

import com.renpy.mobile.engine.RemoteBundles
import com.renpy.mobile.engine.sha256HexOf
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteBundlesSpecTest {
    @Test
    fun sha256MatchesKnownVectorAndSpecsArePinned() {
        val tmp = File.createTempFile("sha", ".bin")
        try {
            tmp.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256HexOf(tmp))
        } finally {
            tmp.delete()
        }
        val specs = listOf(
            RemoteBundles.TERMUX_BOOTSTRAP,
            RemoteBundles.ANDROID_JAR,
            RemoteBundles.BUILD_TOOLS_TAR,
            RemoteBundles.PLATFORM_META_TAR,
        )
        assertEquals(4, specs.map { it.fileName }.distinct().size)
        for (s in specs) {
            assertEquals(64, s.sha256.length)
            assertTrue(s.sizeBytes > 1_000_000L)
            assertTrue(s.urls.first().startsWith("https://github.com/HanHugo/Ren-PyndIDE/releases/download/bundled-runtime-v1/"))
        }
    }
}
