package com.renpy.mobile.kernel

import android.content.Context
import com.renpy.mobile.core.kernel.ExtensionLifecycleEvent
import com.renpy.mobile.core.kernel.IdeKernel
import java.io.File

/**
 * App 进程级微内核持有者：在 Application/MainActivity 启动时初始化一次并启动内置模块。
 * 官方内部模块由微内核 ModuleRegistry 统一管理生命周期；第三方业务仍走 Ren’Py 原生扩展。
 */
object RenPyKernel {
    @Volatile private var instance: IdeKernel? = null

    fun get(): IdeKernel = instance ?: throw IllegalStateException("微内核尚未初始化")

    @Synchronized
    fun init(context: Context): IdeKernel {
        val existing = instance
        if (existing != null) {
            existing.start()
            return existing
        }
        val appCtx = context.applicationContext
        val created = IdeKernel(
            kernelRoot = File(appCtx.filesDir, ".renpyndide-kernel"),
            extraModules = androidEngineModules(appCtx),
        )
        created.start()
        instance = created
        return created
    }

    val services get() = get().services
    val jobs get() = get().jobs

    fun publishExtensionChange(projectPath: String, extId: String, kind: String) {
        runCatching {
            val k = instance ?: return
            k.events.post(ExtensionLifecycleEvent(projectPath, extId, kind))
        }
    }
}
