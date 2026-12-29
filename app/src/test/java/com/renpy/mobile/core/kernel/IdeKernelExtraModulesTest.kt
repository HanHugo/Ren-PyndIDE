package com.renpy.mobile.core.kernel

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IdeKernelExtraModulesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun extraModulesLoadAfterStorageAndAccessJobCenterViaServiceHub() {
        val loaded = mutableListOf<String>()

        val fakeEngineModule = object : IdeModule {
            override val descriptor = ModuleDescriptor(
                id = "engine.compile",
                dependencies = setOf("core.storage"),
                capabilities = setOf("compile"),
            )
            private var ctxRef: ModuleContext? = null
            private val markerKey = ServiceKey<String>("test.compile.marker")
            override fun onLoad(ctx: ModuleContext) {
                ctxRef = ctx
                loaded.add("engine.compile")
                // 从 ServiceHub 获取 JobCenter 与上游存储服务，不依赖外部单例
                assertNotNull(ctx.services.require(CoreServices.JobCenterService))
                ctx.services.register(
                    markerKey,
                    "compile-ready",
                )
            }
            override fun onUnload() {
                loaded.add("engine.compile:unload")
                ctxRef?.services?.unregister(markerKey)
                ctxRef = null
            }
        }
        val fakePackageModule = object : IdeModule {
            override val descriptor = ModuleDescriptor(
                id = "build.package",
                dependencies = setOf("engine.compile"),
                capabilities = setOf("package"),
            )
            override fun onLoad(ctx: ModuleContext) {
                assertEquals("compile-ready", ctx.services.require(ServiceKey<String>("test.compile.marker")))
                loaded.add("build.package")
            }
            override fun onUnload() {
                loaded.add("build.package:unload")
            }
        }

        val k = IdeKernel(
            kernelRoot = tmp.newFolder("k"),
            extraModules = listOf(fakePackageModule, fakeEngineModule),
        )
        k.start()
        // 拓扑顺序：core.storage -> extension.catalog / engine.compile -> build.package
        val ids = k.modules.loadedIds()
        assertTrue(ids.containsAll(listOf("core.storage", "extension.catalog", "engine.compile", "build.package")))
        assertTrue(ids.indexOf("engine.compile") < ids.indexOf("build.package"))
        assertTrue(ids.indexOf("core.storage") < ids.indexOf("engine.compile"))
        assertEquals("compile-ready", k.services.require(ServiceKey<String>("test.compile.marker")))
        assertNotNull(k.services.find(CoreServices.JobCenterService))
        assertEquals(k.jobs, k.services.require(CoreServices.JobCenterService))

        k.stop()
        assertTrue(loaded.contains("build.package:unload"))
        assertTrue(loaded.indexOf("build.package:unload") < loaded.indexOf("engine.compile:unload"))
        assertNull(k.services.find(CoreServices.JobCenterService))
        assertTrue(k.jobs.isClosed)

        // stop 后可重新 start：JobCenter 会重建并重新注册进 ServiceHub
        k.start()
        assertTrue(k.modules.started)
        assertNotNull(k.services.find(CoreServices.JobCenterService))
        k.stop()
    }
}
