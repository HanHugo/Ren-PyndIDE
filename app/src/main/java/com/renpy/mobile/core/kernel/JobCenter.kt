package com.renpy.mobile.core.kernel

import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 内核后台任务状态（纯 JVM）。 */
enum class JobState { RUNNING, SUCCEEDED, FAILED, CANCELLED, TIMED_OUT }

/** 对外只读的任务快照：UI 订阅/轮询它即可还原进度、阶段、日志和结果，跨页面切换不丢状态。 */
data class JobSnapshot(
    val id: String,
    val kind: String,
    val domain: String,
    val label: String,
    val state: JobState,
    val progress: Float,
    val stage: String,
    val percent: Int,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val message: String,
    val payload: String,
    val totalLogCount: Long,
) {
    val isActive: Boolean get() = state == JobState.RUNNING
}

/** 任务状态/进度变化事件（通过内核 EventBus 广播）。 */
data class KernelJobChangedEvent(val snapshot: JobSnapshot) : KernelEvent

class JobDomainBusyException(val domain: String, val runningJobLabel: String) :
    IllegalStateException("互斥域 '$domain' 已有任务正在运行：$runningJobLabel")

class JobCancelledException(message: String = "任务已取消") : RuntimeException(message)

/**
 * 微内核统一后台任务中心（纯 JVM）：
 * - 互斥域（domain）：同一 domain 同时只允许一个 RUNNING 任务，杜绝编译/打包/更新并发互踩；
 * - 取消与超时：统一走 ProcessCancelToken + 自定义取消钩子（异步守护线程执行，不卡 UI）+ 协程取消；
 * - 进程托管：JobContext.runProcess 直接驱动 SupervisedProcessRunner，取消/超时杀整棵进程树；
 * - 可观测性：任务活在 JobCenter.scope（进程级），UI 页面销毁只会断开 await，不会丢任务状态；
 *   环形日志最多保留 300 行、单行截断 2000 字符防内存膨胀。
 */
class JobCenter(
    private val events: EventBus? = null,
    private val diagnostics: DiagnosticBus? = null,
    internal val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    companion object {
        const val MAX_LOG_LINES = 300
        const val MAX_LINE_CHARS = 2000
        const val MAX_HISTORY_RECORDS = 64
        const val PROGRESS_EVENT_MIN_INTERVAL_MS = 200L
    }

    class StartedJob internal constructor(val jobId: String, internal val completion: Deferred<JobSnapshot>)

    internal class JobRecord(
        val id: String,
        val kind: String,
        val domain: String,
        val label: String,
        val startedAtMs: Long,
        val cancelToken: ProcessCancelToken = ProcessCancelToken(),
        val completion: CompletableDeferred<JobSnapshot>,
        val cancelActions: MutableList<() -> Unit> = ArrayList(),
        val logs: ArrayDeque<String> = ArrayDeque(),
        val lock: Any = Any(),
        var state: JobState = JobState.RUNNING,
        var progress: Float = 0f,
        var stage: String = "",
        var percent: Int = 0,
        var endedAtMs: Long? = null,
        var message: String = "",
        var payload: String = "",
        var totalLogCount: Long = 0L,
        var resultObj: Any? = null,
        @Volatile var timeoutReached: Boolean = false,
        @Volatile var coroutineJob: Job? = null,
        @Volatile var timeoutJob: Job? = null,
        var cleanupFired: AtomicBoolean = AtomicBoolean(false),
        var lastProgressEventMs: Long = 0L,
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, JobRecord>()
    private val activeByDomain = HashMap<String, String>()
    private val seq = AtomicLong(0L)
    @Volatile private var closed = false
    val isClosed: Boolean get() = closed

    inner class JobContext internal constructor(private val record: JobRecord) {
        val jobId: String get() = record.id
        val kind: String get() = record.kind
        val cancelToken: ProcessCancelToken get() = record.cancelToken

        val isCancelled: Boolean
            get() = record.cancelToken.isCancelled || record.coroutineJob?.isCancelled == true

        fun checkCancelled() {
            if (isCancelled) throw JobCancelledException()
        }

        fun updateProgress(progress: Float, stage: String? = null, percent: Int? = null) {
            val snapshot: JobSnapshot
            synchronized(record.lock) {
                val p = progress.coerceIn(0f, 1f)
                record.progress = p
                record.percent = percent ?: (p * 100f).toInt().coerceIn(0, 100)
                if (stage != null) record.stage = stage
                val now = System.currentTimeMillis()
                if (now - record.lastProgressEventMs < PROGRESS_EVENT_MIN_INTERVAL_MS) return
                record.lastProgressEventMs = now
                snapshot = record.snapshotLocked()
            }
            events?.post(KernelJobChangedEvent(snapshot))
        }

        fun log(line: String) {
            val clean = line.take(MAX_LINE_CHARS)
            synchronized(record.lock) {
                record.logs.addLast(clean)
                record.totalLogCount++
                while (record.logs.size > MAX_LOG_LINES) record.logs.removeFirst()
            }
        }

        fun onCancel(action: () -> Unit) {
            val runNow: Boolean
            synchronized(record.lock) {
                if (record.state == JobState.RUNNING && !record.cancelToken.isCancelled) {
                    record.cancelActions.add(action)
                    runNow = false
                } else {
                    runNow = true
                }
            }
            if (runNow) runAsync { runCatching { action() } }
        }

        fun setMessage(message: String) = synchronized(record.lock) { record.message = message }
        fun setPayload(payload: String) = synchronized(record.lock) { record.payload = payload }
        fun storeResult(obj: Any?) = synchronized(record.lock) { record.resultObj = obj }

        /** 在内核托管下运行外部进程（共享 Job 取消令牌，取消/超时直接杀整棵子进程树）。 */
        fun runProcess(
            argv: List<String>,
            workingDir: File,
            env: Map<String, String>?,
            logFile: File,
            pidFile: File,
            timeoutMs: Long,
            pollMs: Long = 150L,
        ): SupervisedProcessRunner.Result {
            checkCancelled()
            return SupervisedProcessRunner.run(
                argv = argv,
                workingDir = workingDir,
                env = env,
                logFile = logFile,
                pidFile = pidFile,
                timeoutMs = timeoutMs,
                cancelToken = record.cancelToken,
                pollMs = pollMs,
            )
        }

    }

    fun tryStart(
        kind: String,
        domain: String,
        label: String,
        timeoutMs: Long = 0L,
        initialStage: String = "",
        block: suspend (JobContext) -> Unit,
    ): StartedJob? = synchronized(lock) {
        check(!closed) { "JobCenter 已关闭，无法启动新任务" }
        val runningId = activeByDomain[domain]
        if (runningId != null) {
            val running = records[runningId]
            if (running != null && running.state == JobState.RUNNING) return null
        }
        val id = "$kind-${System.currentTimeMillis()}-${seq.incrementAndGet()}"
        val rec = JobRecord(id, kind, domain, label, System.currentTimeMillis(), completion = CompletableDeferred(), stage = initialStage)
        synchronized(rec.lock) { rec.lastProgressEventMs = System.currentTimeMillis() }
        records[id] = rec
        activeByDomain[domain] = id
        evictLocked()

        val ctx = JobContext(rec)
        rec.coroutineJob = scope.launch {
            if (timeoutMs > 0L) {
                rec.timeoutJob = scope.launch {
                    delay(timeoutMs)
                    rec.timeoutReached = true
                    cancelRecord(rec, killProcessesOnly = false)
                }
            }
            var finalState: JobState = JobState.FAILED
            var caught: Throwable? = null
            try {
                block(ctx)
                finalState = when {
                    rec.timeoutReached -> JobState.TIMED_OUT
                    rec.cancelToken.isCancelled || rec.coroutineJob?.isCancelled == true -> JobState.CANCELLED
                    else -> JobState.SUCCEEDED
                }
            } catch (t: Throwable) {
                caught = t
                finalState = when {
                    rec.timeoutReached -> JobState.TIMED_OUT
                    t is JobCancelledException || t is kotlinx.coroutines.CancellationException || rec.cancelToken.isCancelled -> JobState.CANCELLED
                    else -> JobState.FAILED
                }
            } finally {
                withContext(NonCancellable) {
                    try { rec.timeoutJob?.cancel() } catch (_: Throwable) {}
                    val doneSnap = finalizeRecord(rec, finalState, caught)
                    rec.completion.complete(doneSnap)
                }
            }
        }
        StartedJob(id, rec.completion)
    }

    fun start(
        kind: String,
        domain: String,
        label: String,
        timeoutMs: Long = 0L,
        initialStage: String = "",
        block: suspend (JobContext) -> Unit,
    ): StartedJob = tryStart(kind, domain, label, timeoutMs, initialStage, block)
        ?: throw JobDomainBusyException(domain, activeForDomain(domain)?.label ?: domain)

    /** 启动并挂起等待结束；若调用方协程被取消，会把取消传播给内核任务（杀子进程树）。 */
    suspend fun runExclusive(
        kind: String,
        domain: String,
        label: String,
        timeoutMs: Long = 0L,
        initialStage: String = "",
        block: suspend (JobContext) -> Unit,
    ): JobSnapshot {
        val started = try {
            start(kind, domain, label, timeoutMs, initialStage, block)
        } catch (busy: JobDomainBusyException) {
            throw busy
        }
        return await(started.jobId)
    }

    suspend fun await(jobId: String): JobSnapshot {
        val completion = synchronized(lock) { records[jobId]?.completion }
            ?: throw IllegalArgumentException("未知任务 id：$jobId")
        try {
            return completion.await()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            cancel(jobId)
            throw ce
        }
    }

    fun cancel(jobId: String): Boolean {
        val rec = synchronized(lock) { records[jobId] } ?: return false
        return cancelRecord(rec, killProcessesOnly = false)
    }

    fun cancelDomain(domain: String): Int {
        val ids = synchronized(lock) {
            records.values.filter { it.domain == domain && it.state == JobState.RUNNING }.map { it.id }
        }
        var n = 0
        for (id in ids) if (cancel(id)) n++
        return n
    }

    private fun cancelRecord(rec: JobRecord, killProcessesOnly: Boolean): Boolean {
        val actions: List<() -> Unit>
        synchronized(rec.lock) {
            if (rec.state != JobState.RUNNING) return false
            if (!killProcessesOnly) rec.message = if (rec.timeoutReached) "任务超时" else "已取消"
        }
        rec.cancelToken.cancel()
        synchronized(rec.lock) {
            if (!rec.cleanupFired.compareAndSet(false, true)) return true
            actions = rec.cancelActions.toList()
        }
        for (action in actions) {
            runAsync { runCatching { action() } }
        }
        rec.coroutineJob?.cancel()
        return true
    }

    private suspend fun finalizeRecord(rec: JobRecord, targetState: JobState, error: Throwable?): JobSnapshot {
        val snap: JobSnapshot
        synchronized(rec.lock) {
            val terminal = if (rec.state != JobState.RUNNING) rec.state else targetState
            rec.state = terminal
            if (rec.endedAtMs == null) rec.endedAtMs = System.currentTimeMillis()
            if (rec.message.isEmpty() || error != null) {
                rec.message = when (terminal) {
                    JobState.SUCCEEDED -> rec.message.ifEmpty { "完成" }
                    JobState.CANCELLED -> if (rec.timeoutReached) "任务超时已取消" else "已取消"
                    JobState.TIMED_OUT -> "任务超时"
                    JobState.FAILED -> (error?.message ?: rec.message).ifEmpty { "失败" }
                    JobState.RUNNING -> rec.message
                }
            }
            if (rec.cleanupFired.compareAndSet(false, true) && terminal != JobState.SUCCEEDED) {
                val toRun = rec.cancelActions.toList()
                for (action in toRun) runAsync { runCatching { action() } }
            }
            snap = rec.snapshotLocked()
        }
        synchronized(lock) {
            if (activeByDomain[rec.domain] == rec.id) activeByDomain.remove(rec.domain)
        }
        when (snap.state) {
            JobState.SUCCEEDED -> diagnostics?.info("JobCenter", "${snap.kind} 完成：${snap.label}", snap.message)
            JobState.FAILED -> diagnostics?.warn("JobCenter", "${snap.kind} 失败：${snap.label}", snap.message)
            else -> diagnostics?.info("JobCenter", "${snap.kind} 结束（${snap.state}）：${snap.label}")
        }
        events?.post(KernelJobChangedEvent(snap))
        return snap
    }

    fun get(jobId: String): JobSnapshot? {
        val rec = synchronized(lock) { records[jobId] } ?: return null
        return synchronized(rec.lock) { rec.snapshotLocked() }
    }

    fun resultOf(jobId: String): Any? {
        val rec = synchronized(lock) { records[jobId] } ?: return null
        return synchronized(rec.lock) { rec.resultObj }
    }

    fun logs(jobId: String): List<String> {
        val rec = synchronized(lock) { records[jobId] } ?: return emptyList()
        return synchronized(rec.lock) { rec.logs.toList() }
    }

    fun activeForDomain(domain: String): JobSnapshot? {
        val rec = synchronized(lock) {
            val id = activeByDomain[domain] ?: return null
            records[id]
        } ?: return null
        return synchronized(rec.lock) { rec.snapshotLocked() }
    }

    fun latestForKind(kind: String): JobSnapshot? {
        val rec = synchronized(lock) { records.values.lastOrNull { it.kind == kind } } ?: return null
        return synchronized(rec.lock) { rec.snapshotLocked() }
    }

    fun listJobs(): List<JobSnapshot> {
        val list = synchronized(lock) { records.values.toList() }
        return list.map { r -> synchronized(r.lock) { r.snapshotLocked() } }
    }

    fun close() {
        synchronized(lock) { closed = true }
        val active = synchronized(lock) { records.values.filter { it.state == JobState.RUNNING } }
        for (r in active) cancelRecord(r, killProcessesOnly = false)
        scope.cancel()
    }

    private fun JobRecord.snapshotLocked(): JobSnapshot = JobSnapshot(
        id = id, kind = kind, domain = domain, label = label, state = state,
        progress = progress, stage = stage, percent = percent,
        startedAtMs = startedAtMs, endedAtMs = endedAtMs,
        message = message, payload = payload, totalLogCount = totalLogCount,
    )

    private fun evictLocked() {
        while (records.size > MAX_HISTORY_RECORDS) {
            val oldestDone = records.entries.firstOrNull { it.value.state != JobState.RUNNING } ?: break
            records.remove(oldestDone.key)
        }
    }

    private fun runAsync(block: () -> Unit) {
        Thread({ runCatching { block() } }, "job-center-cleanup").apply { isDaemon = true; start() }
    }

}
