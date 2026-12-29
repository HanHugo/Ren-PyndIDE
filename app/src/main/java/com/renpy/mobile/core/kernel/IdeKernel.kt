package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.extension.ExtStore
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** 内核官方内部服务契约键（只注册接口/工厂，模块通过 ServiceHub 互相获取能力）。 */
object CoreServices {
    val FileStoreFactory = ServiceKey<ProjectFileStoreFactory>("project.file_store_factory")
    val ExtStoreFactory = ServiceKey<ExtensionStoreFactory>("extension.store_factory")
    val JobCenterService = ServiceKey<JobCenter>("kernel.job_center")
}

fun interface ProjectFileStoreFactory {
    fun forProject(projectRoot: File): ProjectFileStore
}

fun interface ExtensionStoreFactory {
    fun storeFor(projectRoot: File): ExtStore
}

/** 扩展生命周期事件（安装、卸载、启停后通过 EventBus 广播，编辑器/文件树订阅后自动刷新）。 */
data class ExtensionLifecycleEvent(
    val projectPath: String,
    val extId: String,
    val kind: String, // installed | uninstalled | enabled | disabled
)

/**
 * 微内核运行时实例：把 ServiceHub、EventBus、DiagnosticBus、ToolGateway 与 ModuleRegistry
 * 组装为真实可启动/可卸载的生命周期对象，而不是散落的单文件工具类。
 *
 * 纯 JVM（零 android.* 依赖），可直接跑 JVM 单元测试。
 */
class IdeKernel(
    private val kernelRoot: File,
    initialApprover: suspend (PendingApproval) -> ApprovalDecision = { ApprovalDecision.DENY },
    extraModules: List<IdeModule> = emptyList(),
) {
    val services = ServiceHub()
    val diagnostics = DiagnosticBus(capacity = 2000)
    val events = EventBus(
        onSubscriberError = { e ->
            diagnostics.warn("EventBus", "订阅者异常已隔离：${Redactor.redact(e.message ?: e.javaClass.simpleName)}")
        }
    )

    private val approverRef = AtomicReference(initialApprover)
    fun setApprover(approver: suspend (PendingApproval) -> ApprovalDecision) {
        approverRef.set(approver)
    }

    val gateway: ToolGateway = ToolGateway(
        allowedRoots = listOf(kernelRoot.canonicalFile),
        approver = Approver { req -> approverRef.get().invoke(req) },
        snapshotter = LocalFileSnapshotter(File(kernelRoot.canonicalFile, ".renpyndide/kernel-snapshots")),
        diagnostics = diagnostics,
    )

    val modules: ModuleRegistry = ModuleRegistry(
        ModuleContext(
            services = services,
            events = events,
            gateway = gateway,
            diagnostics = diagnostics,
        )
    ).apply {
        register(
            object : IdeModule {
                override val descriptor = ModuleDescriptor(id = "core.storage", capabilities = setOf("file_store"))
                override fun onLoad(ctx: ModuleContext) {
                    ctx.services.register(
                        CoreServices.FileStoreFactory,
                        ProjectFileStoreFactory { root -> ProjectFileStore(root) },
                    )
                }
                override fun onUnload() {
                    services.unregister(CoreServices.FileStoreFactory)
                }
            }
        )
        extraModules.forEach { register(it) }
        register(
            object : IdeModule {
                override val descriptor = ModuleDescriptor(id = "extension.catalog", dependencies = setOf("core.storage"))
                override fun onLoad(ctx: ModuleContext) {
                    ctx.services.register(
                        CoreServices.ExtStoreFactory,
                        ExtensionStoreFactory { root -> ExtStore(root) },
                    )
                }
                override fun onUnload() {
                    services.unregister(CoreServices.ExtStoreFactory)
                }
            }
        )
    }

    @Volatile var jobs: JobCenter = JobCenter(events = events, diagnostics = diagnostics)
        private set

    init {
        services.register(CoreServices.JobCenterService, jobs)
    }

    fun start() {
        if (jobs.isClosed) {
            jobs = JobCenter(events = events, diagnostics = diagnostics)
            services.register(CoreServices.JobCenterService, jobs, replace = true)
        }
        if (!modules.started) modules.start()
    }

    fun stop() {
        if (modules.started) modules.stop()
        runCatching { jobs.close() }
        services.unregister(CoreServices.JobCenterService)
    }
}
