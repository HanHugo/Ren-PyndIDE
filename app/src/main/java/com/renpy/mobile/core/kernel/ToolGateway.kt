package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.snapshot.LocalFileSnapshotter
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

enum class CallerKind { USER, AI, TERMINAL, MODULE }

/**
 * 动作类型与策略元数据：
 * - requiresApproval：执行前是否必须询问用户（人类点击的 BUILD_APK 除外）；
 * - rememberable：是否允许「本次会话不再询问」（仅低风险覆盖写，shell/删除永不记忆）；
 * - isMutation：是否修改磁盘文件（决定是否先打快照）。
 */
enum class ActionType(
    val requiresApproval: Boolean,
    val rememberable: Boolean,
    val isMutation: Boolean,
) {
    READ_FILE(false, false, false),
    WRITE_FILE(true, true, true),
    DELETE_FILE(true, false, true),
    RENAME_FILE(true, false, true),
    RUN_SHELL(true, false, true),
    CHANGE_SIGNING(true, false, true),
    CHANGE_BUILD_MODE(true, false, true),
    BUILD_APK(false, false, false),
    INSTALL_APK(true, false, false),
    NETWORK_FETCH(true, false, false),
}

data class ToolCaller(val kind: CallerKind, val id: String)

data class ToolAction(
    val type: ActionType,
    val targetPath: String? = null,
    val summary: String = "",
)

data class PendingApproval(
    val requestId: String,
    val caller: ToolCaller,
    val action: ToolAction,
    val timeoutMs: Long,
)

enum class ApprovalDecision { ALLOW, ALLOW_SESSION, DENY }

fun interface Approver {
    suspend fun onApprove(request: PendingApproval): ApprovalDecision
}

data class AuditRecord(
    val timestampMs: Long,
    val callerKind: CallerKind,
    val callerId: String,
    val actionType: ActionType,
    val target: String?,
    val decision: ApprovalDecision,
    val ok: Boolean,
    val durationMs: Long,
    val snapshotId: String?,
    val message: String,
)

data class ToolOutcome(
    val ok: Boolean,
    val message: String = "",
    val approved: ApprovalDecision = ApprovalDecision.ALLOW,
    val snapshotId: String? = null,
)

/**
 * 微内核唯一工具/权限网关。
 * 所有跨信任边界的高危操作（AI 改文件、终端 shell、删文件、改签名）都必须从这里过：
 *   1. 路径 canonical 边界检查（越界直接拒，不弹窗骚扰用户）；
 *   2. 审批确认（suspend Approver，接 UI 弹窗卡片；3 分钟无人响应自动拒绝）；
 *   3. 修改前快照备份；
 *   4. 硬超时执行 block；
 *   5. 结构化审计与脱敏诊断日志。
 */
class ToolGateway(
    private val allowedRoots: List<File>,
    private val approver: Approver,
    private val snapshotter: LocalFileSnapshotter? = null,
    private val diagnostics: DiagnosticBus? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val sessionApprovals = HashSet<String>()
    private val audit = ArrayDeque<AuditRecord>()

    fun clearSessionApprovals() = synchronized(sessionApprovals) { sessionApprovals.clear() }

    fun auditLog(): List<AuditRecord> = synchronized(audit) { audit.toList() }

    fun canAccessPath(path: String): Boolean = PathGuard.isInside(File(path), allowedRoots)

    private fun rememberKey(caller: ToolCaller, action: ToolAction): String =
        "${caller.kind}:${caller.id}:${action.type}"

    private fun record(
        caller: ToolCaller,
        action: ToolAction,
        decision: ApprovalDecision,
        ok: Boolean,
        durationMs: Long,
        snapshotId: String?,
        message: String,
    ) {
        val r = AuditRecord(
            timestampMs = clock(),
            callerKind = caller.kind,
            callerId = caller.id,
            actionType = action.type,
            target = action.targetPath?.take(300),
            decision = decision,
            ok = ok,
            durationMs = durationMs,
            snapshotId = snapshotId,
            message = Redactor.redact(message).take(240),
        )
        synchronized(audit) {
            if (audit.size >= 1000) audit.removeFirst()
            audit.addLast(r)
        }
        val logLine = "[${caller.kind}:${caller.id}] ${action.type} -> ${if (ok) "OK" else "FAIL"} (${durationMs}ms) ${r.message}"
        if (ok) diagnostics?.info("Gateway", logLine) else diagnostics?.warn("Gateway", logLine)
    }

    suspend fun execute(
        caller: ToolCaller,
        action: ToolAction,
        timeoutMs: Long = 30_000L,
        block: suspend () -> String,
    ): ToolOutcome {
        val start = clock()

        // 1) 路径边界硬检查：在询问用户之前就拦截越界请求
        if (action.targetPath != null && !canAccessPath(action.targetPath)) {
            record(caller, action, ApprovalDecision.DENY, false, clock() - start, null, "路径越界被网关硬拦截")
            return ToolOutcome(ok = false, message = "安全拦截：目标路径不在允许的项目目录内", approved = ApprovalDecision.DENY)
        }

        // 2) 审批判断
        val needApproval = action.type.requiresApproval ||
            (caller.kind == CallerKind.AI && action.type == ActionType.BUILD_APK)
        val rKey = rememberKey(caller, action)
        val alreadyAllowed = action.type.rememberable && synchronized(sessionApprovals) { rKey in sessionApprovals }

        var decision = ApprovalDecision.ALLOW
        if (needApproval && !alreadyAllowed) {
            decision = try {
                withTimeout(180_000L) {
                    approver.onApprove(
                        PendingApproval(UUID.randomUUID().toString(), caller, action, timeoutMs)
                    )
                }
            } catch (_: TimeoutCancellationException) {
                ApprovalDecision.DENY
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                diagnostics?.error("Gateway", "审批弹窗异常，按拒绝处理", e)
                ApprovalDecision.DENY
            }

            if (decision == ApprovalDecision.DENY) {
                record(caller, action, decision, false, clock() - start, null, "审批未通过")
                return ToolOutcome(ok = false, message = "已取消：未获得执行授权", approved = decision)
            }
            if (decision == ApprovalDecision.ALLOW_SESSION && action.type.rememberable) {
                synchronized(sessionApprovals) { sessionApprovals.add(rKey) }
            }
        }

        // 3) 写/删前快照备份
        val snapshotId: String? = if (action.type.isMutation && action.targetPath != null && snapshotter != null) {
            val sn = snapshotter
            runCatching { sn.snapshot(listOf(File(action.targetPath))) }.getOrElse {
                diagnostics?.warn("Gateway", "快照备份失败，中止本次修改以保护原文件：${it.message}")
                null
            }
        } else null

        // 变更类操作若快照机制开启但因目标不存在而无备份，属新建文件；若目标已存在而备份失败返回 null，
        // 上面的 snapshot() 仅对已存在 isFile 返回非空 ID。为避免原文件裸奔，目标已存在却无快照时拒绝覆盖。
        if (action.type.isMutation && action.targetPath != null && snapshotter != null) {
            val existing = File(action.targetPath)
            if (existing.isFile && snapshotId == null) {
                record(caller, action, decision, false, clock() - start, null, "快照备份失败，为保护原文件已拒绝写入")
                return ToolOutcome(ok = false, message = "备份原文件失败，已取消本次修改以保护数据", approved = decision)
            }
        }

        // 4) 硬超时执行（RUN_SHELL 等 timeoutMs 必须真实生效）
        val effectiveTimeout = timeoutMs.coerceIn(50L, 900_000L)
        return try {
            val result = withTimeout(effectiveTimeout) { block() }
            val dur = clock() - start
            record(caller, action, decision, true, dur, snapshotId, result)
            ToolOutcome(ok = true, message = result, approved = decision, snapshotId = snapshotId)
        } catch (_: TimeoutCancellationException) {
            val dur = clock() - start
            val msg = "执行超时（超过 ${effectiveTimeout}ms，已强制中止）"
            record(caller, action, decision, false, dur, snapshotId, msg)
            ToolOutcome(ok = false, message = msg, approved = decision, snapshotId = snapshotId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val dur = clock() - start
            val msg = "执行失败：${e.message ?: e.javaClass.simpleName}"
            record(caller, action, decision, false, dur, snapshotId, msg)
            diagnostics?.error("Gateway", msg, e)
            ToolOutcome(ok = false, message = msg, approved = decision, snapshotId = snapshotId)
        }
    }
}
