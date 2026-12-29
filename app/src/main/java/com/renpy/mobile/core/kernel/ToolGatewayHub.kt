package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * 按项目根目录共享的 ToolGateway 注册表（纯 JVM）。
 * 背景：AgentLoop 每发送一条用户消息都会重建实例，若每条消息新建 ToolGateway，
 * 「本次会话不再询问写文件」授权会被立刻清零。Hub 让同一项目的网关和会话授权跨轮存活，
 * 同时通过可替换的 approver 引用绑定当前活跃的 UI 审批回调（切会话后回调自动更新）。
 */
object ToolGatewayHub {
    private val rootLock = Any()

    private class Holder(
        val diagnostics: DiagnosticBus,
        val approverRef: AtomicReference<suspend (PendingApproval) -> ApprovalDecision>,
        val modeRef: AtomicReference<() -> AiPermissionMode>,
        val gateway: ToolGateway,
    )

    private val holders = ConcurrentHashMap<String, Holder>()

    private fun canonicalKey(root: File): String =
        runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)

    fun get(
        projectRoot: File,
        snapshotDir: File? = null,
        modeProvider: () -> AiPermissionMode = { AiPermissionMode.APPROVE_ALL },
        approver: suspend (PendingApproval) -> ApprovalDecision,
    ): ToolGateway {
        val key = canonicalKey(projectRoot)
        val effectiveSnapDir = snapshotDir ?: File(projectRoot.canonicalFile, ".renpyndide/snapshots")
        val existing = holders[key]
        if (existing != null) {
            existing.approverRef.set(approver)
            existing.modeRef.set(modeProvider)
            return existing.gateway
        }
        return synchronized(rootLock) {
            holders[key]?.let {
                it.approverRef.set(approver)
                it.modeRef.set(modeProvider)
                return it.gateway
            }
            val ref = AtomicReference(approver)
            val mRef = AtomicReference(modeProvider)
            val diag = DiagnosticBus(capacity = 1000)
            val gw = ToolGateway(
                allowedRoots = listOf(projectRoot.canonicalFile),
                approver = Approver { req -> ref.get().invoke(req) },
                snapshotter = LocalFileSnapshotter(effectiveSnapDir),
                diagnostics = diag,
                modeProvider = { mRef.get().invoke() },
            )
            holders[key] = Holder(diag, ref, mRef, gw)
            gw
        }
    }

    fun rollbackSince(projectRoot: File, sinceMs: Long): Int {
        val key = canonicalKey(projectRoot)
        return holders[key]?.gateway?.rollbackSince(sinceMs) ?: 0
    }

    fun rollbackSnapshots(projectRoot: File, ids: Collection<String>): Int {
        if (ids.isEmpty()) return 0
        // 借助网关内记录的审计顺序回滚，保证逆序还原
        val key = canonicalKey(projectRoot)
        val gw = holders[key]?.gateway ?: return 0
        return gw.rollbackSnapshots(ids)
    }

    fun diagnostics(projectRoot: File): DiagnosticBus? = holders[canonicalKey(projectRoot)]?.diagnostics

    fun clearSession(projectRoot: File) {
        holders[canonicalKey(projectRoot)]?.gateway?.clearSessionApprovals()
    }
}
