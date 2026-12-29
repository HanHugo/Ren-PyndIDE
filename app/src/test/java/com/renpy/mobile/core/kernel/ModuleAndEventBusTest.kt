package com.renpy.mobile.core.kernel

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ModuleAndEventBusTest {

    private fun fakeModule(
        id: String,
        deps: Set<String> = emptySet(),
        onLoad: () -> Unit = {},
        onUnload: () -> Unit = {},
    ) = object : IdeModule {
        override val descriptor = ModuleDescriptor(id, dependencies = deps)
        override fun onLoad(ctx: ModuleContext) = onLoad.invoke()
        override fun onUnload() = onUnload.invoke()
    }

    private fun newRegistry(
        diag: DiagnosticBus = DiagnosticBus(),
    ): Pair<ModuleRegistry, () -> ModuleContext> {
        lateinit var ctx: ModuleContext
        val services = ServiceHub()
        val events = EventBus()
        val gw = ToolGateway(emptyList(), Approver { ApprovalDecision.ALLOW })
        ctx = ModuleContext(services, events, gw, diag)
        return ModuleRegistry(ctx) to { ctx }
    }

    @Test
    fun moduleTopoOrderAndReverseUnload() {
        val trace = mutableListOf<String>()
        val (reg, _) = newRegistry()
        reg.register(fakeModule("c", setOf("b"), { trace.add("load:c") }, { trace.add("unload:c") }))
        reg.register(fakeModule("a", emptySet(), { trace.add("load:a") }, { trace.add("unload:a") }))
        reg.register(fakeModule("b", setOf("a"), { trace.add("load:b") }, { trace.add("unload:b") }))
        reg.start()
        assertTrue(reg.started)
        assertTrue(trace.indexOf("load:a") < trace.indexOf("load:b"))
        assertTrue(trace.indexOf("load:b") < trace.indexOf("load:c"))
        reg.stop()
        assertFalse(reg.started)
        assertTrue(trace.indexOf("unload:c") < trace.indexOf("unload:b"))
        assertTrue(trace.indexOf("unload:b") < trace.indexOf("unload:a"))
    }

    @Test
    fun failingModuleRollsBackLoadedOnes() {
        val events = mutableListOf<String>()
        val (reg, _) = newRegistry()
        reg.register(fakeModule("base", onLoad = { events.add("load:base") }, onUnload = { events.add("unload:base") }))
        reg.register(fakeModule("bad", setOf("base"), onLoad = { throw RuntimeException("boom") }))
        try {
            reg.start()
            fail("预期启动失败抛异常")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("回滚"))
        }
        assertFalse(reg.started)
        assertEquals(listOf("load:base", "unload:base"), events)
    }

    @Test
    fun missingDepAndCycleRejected() {
        val (r1, _) = newRegistry()
        r1.register(fakeModule("x", setOf("ghost")))
        assertThrows(IllegalStateException::class.java) { r1.start() }

        val (r2, _) = newRegistry()
        r2.register(fakeModule("x", setOf("y")))
        r2.register(fakeModule("y", setOf("x")))
        assertThrows(IllegalStateException::class.java) { r2.start() }
    }

    @Test
    fun serviceHubTypeSafetyAndDuplicateGuard() {
        val hub = ServiceHub()
        val k1 = ServiceKey<String>("test.str")
        hub.register(k1, "hello")
        assertEquals("hello", hub.require(k1))
        assertThrows(IllegalStateException::class.java) { hub.register(k1, "second") }
        val missing = ServiceKey<Int>("test.missing")
        assertNull(hub.find(missing))
        assertThrows(ServiceNotAvailableException::class.java) { hub.require(missing) }
    }

    @Test
    fun eventBusIsolationAndCancel() {
        val diag = DiagnosticBus()
        val bus = EventBus(onSubscriberError = { e -> diag.error("bus", "listener error", e) })
        val received = mutableListOf<String>()
        val subBad = bus.subscribe<ProjectFileChangedEvent> { throw RuntimeException("bad listener") }
        val subGood = bus.subscribe<ProjectFileChangedEvent> { received.add(it.relativePath) }
        val subOther = bus.subscribe<IndexUpdatedEvent> { received.add("should-not-happen") }

        bus.post(ProjectFileChangedEvent("/p", "game/a.rpy", "AI"))
        assertEquals(listOf("game/a.rpy"), received)
        assertEquals(1, diag.entries().size)

        subBad.cancel()
        subGood.cancel()
        subOther.cancel()
        bus.post(ProjectFileChangedEvent("/p", "game/b.rpy", "AI"))
        assertEquals(listOf("game/a.rpy"), received)
    }
}
