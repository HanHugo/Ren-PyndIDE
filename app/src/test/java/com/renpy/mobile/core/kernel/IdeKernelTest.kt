package com.renpy.mobile.core.kernel

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IdeKernelTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun kernelStartsModulesInTopologicalOrderAndExposesServices() {
        val k = IdeKernel(tmp.newFolder("kernel-root"))
        k.start()
        assertTrue(k.modules.started)
        assertEquals(listOf("core.storage", "extension.catalog"), k.modules.loadedIds())

        val fsFactory = k.services.require(CoreServices.FileStoreFactory)
        val projDir = tmp.newFolder("proj1")
        val store = fsFactory.forProject(projDir)
        val outcome = store.writeUtf8(File(projDir, "a.txt"), "hello", expectedHash = null)
        assertTrue(outcome.toString(), outcome is com.renpy.mobile.core.project.WriteOutcome.Written)
        assertNotNull(k.services.require(CoreServices.ExtStoreFactory))

        val received = mutableListOf<ExtensionLifecycleEvent>()
        k.events.subscribe<ExtensionLifecycleEvent> { throw RuntimeException("boom") }
        k.events.subscribe<ExtensionLifecycleEvent> { ev -> received.add(ev) }
        k.events.post(ExtensionLifecycleEvent("/tmp/p", "com.ext.x", "installed"))
        assertEquals(1, received.size)
        assertEquals("com.ext.x", received[0].extId)

        k.stop()
        assertTrue(!k.modules.started)
        assertNull(k.services.find(CoreServices.FileStoreFactory))
        assertNull(k.services.find(CoreServices.ExtStoreFactory))
    }
}
