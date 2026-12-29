package com.renpy.mobile.core.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BytecodeCachePolicyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun makeSdk(): File {
        val sdk = tmp.newFolder("sdk")
        File(sdk, "renpy").mkdirs()
        File(sdk, "renpy/__init__.py").writeText("init")
        File(sdk, "renpy/minstore.py").writeText("minstore")
        return sdk
    }

    @Test
    fun firstRunCleansOnceThenSkipsUntilSdkChanges() {
        val sdk = makeSdk()
        val cacheDir = File(sdk, "renpy/__pycache__").apply { mkdirs() }
        val pyc = File(cacheDir, "minstore.cpython-312.pyc").apply { writeText("fake") }

        val r1 = BytecodeCachePolicy.cleanRenpyIfNeeded(sdk)
        assertTrue(r1.cleaned)
        assertEquals(1, r1.removedFiles)
        assertFalse(pyc.exists())

        // 第二次：正常生成的 pyc 不应被再删
        cacheDir.mkdirs()
        val warmPyc = File(cacheDir, "minstore.cpython-312.pyc").apply { writeText("warm") }
        val r2 = BytecodeCachePolicy.cleanRenpyIfNeeded(sdk)
        assertFalse(r2.cleaned)
        assertEquals(0, r2.removedFiles)
        assertTrue(warmPyc.exists())

        // SDK 源文件被更新（mtime/size 变化）→ 再清一次
        Thread.sleep(15)
        File(sdk, "renpy/minstore.py").writeText("minstore-changed")
        val r3 = BytecodeCachePolicy.cleanRenpyIfNeeded(sdk)
        assertTrue(r3.cleaned)
        assertFalse(warmPyc.exists())
    }

    @Test
    fun looseLegacyPycTriggersCleanEvenWithMatchingStamp() {
        val sdk = makeSdk()
        BytecodeCachePolicy.cleanRenpyIfNeeded(sdk)
        val loose = File(sdk, "renpy/legacy.pyc").apply { writeText("old") }
        assertTrue(BytecodeCachePolicy.hasLoosePyc(File(sdk, "renpy")))
        val r = BytecodeCachePolicy.cleanRenpyIfNeeded(sdk)
        assertTrue(r.cleaned)
        assertFalse(loose.exists())
        assertFalse(BytecodeCachePolicy.hasLoosePyc(File(sdk, "renpy")))
    }
}
