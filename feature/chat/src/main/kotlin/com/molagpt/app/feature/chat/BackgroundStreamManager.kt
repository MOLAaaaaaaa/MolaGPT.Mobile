package com.molagpt.app.feature.chat

import com.molagpt.app.core.common.chunkedTimeWindow
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.RetryAttempt
import com.molagpt.app.core.model.ToolStatus
import com.molagpt.app.core.network.StreamRunPolicy
import com.molagpt.app.core.storage.ChatRepository
import com.molagpt.app.core.storage.HistoryIdentity
import com.molagpt.app.core.storage.StreamTaskRecord
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BackgroundStreamState(
    val inFlight: ChatMessage? = null,
    val error: String? = null,
    val streamSessionId: String? = null,
    val active: Boolean = false,
    val official: Boolean = false,
) {
    val isStreaming: Boolean get() = active || inFlight?.isStreaming == true
}

/**
 * Application-scoped owner for active chat streams.
 *
 * ViewModel 订阅本管理器、而非自己持有网络 job——这样切换会话/退到后台时流仍继续生成，
 * 前台服务托管同一管理器即可保活；进程被杀后则靠 [start] 落库的 [StreamTaskRecord]
 * 在下次启动对账续传（见 [resume]）。
 */
class BackgroundStreamManager(
    private val chatRepository: ChatRepository,
    private val scope: CoroutineScope,
    /** providerId + modelId → 相对 apiUrl（来自 ModelRegistry）；落库进任务记录，供被杀后续传直接复用。 */
    private val apiUrlResolver: (providerId: String?, modelId: String) -> String,
    private val defaultThrottleMs: Long = 16L,
    /**
     * 首轮回答完成后的自动标题。挂在这里而非 ViewModel，是因为本管理器持有 application scope——
     * 用户答案一出来就退出会话时，绑 viewModelScope 的标题请求会被取消。
     */
    private val titleGenerator: suspend (String, HistoryIdentity) -> Unit = { _, _ -> },
    /**
     * BYOK 回答正常完成后的记忆整理。挂在这里的理由与 [titleGenerator] 相同：
     * 需要 application scope 才能在用户退出会话后继续跑完。
     * 这里只是「回合结束」信号——是否真的发请求由整理器按窗口阈值决定。
     */
    private val memoryConsolidator: suspend (sessionId: String) -> Unit = {},
    private val onOfficialSettled: (String) -> Unit = {},
    private val onPlaceholderPersisted: (sessionId: String, expected: HistoryIdentity) -> Unit = { _, _ -> },
    private val onOfficialSettledRun: (
        sessionId: String,
        runId: String,
        privacy: Boolean,
        dispatched: Boolean,
        settledByOtherClient: Boolean,
        expected: HistoryIdentity,
    ) -> Unit = { sessionId, _, _, _, _, _ -> onOfficialSettled(sessionId) },
) {
    /** 一次生成正常完成（COMPLETE）的事件，供完成通知消费。 */
    data class Completion(
        val sessionId: String,
        val conversationId: String,
        val modelDisplayName: String?,
        val officialSession: HistoryIdentity?,
    )

    private class Task(
        val record: StreamTaskRecord,
        val identity: HistoryIdentity,
        val generateTitle: Boolean,
        val privacyMode: Boolean = false,
    ) {
        lateinit var owner: Job
        var worker: Job? = null
        var stopRetryJob: Job? = null
        var leaseJob: Job? = null
        @Volatile var stopRequested = false
        @Volatile var dispatched = false
        @Volatile var confirmedCursor = 0L
        @Volatile var stopCursor: Long? = null
        @Volatile var runEndStatus: String? = null
        @Volatile var settledByOtherClient = false
        val official get() = record.providerKind == ProviderKind.MOLAGPT
    }

    private val states = ConcurrentHashMap<String, MutableStateFlow<BackgroundStreamState>>()
    private val settledAt = mutableMapOf<String, Long>()
    private val gate = Any()
    private val tasks = mutableMapOf<String, Task>()
    private var signingOut: HistoryIdentity? = null
    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    private val _completions = MutableSharedFlow<Completion>(extraBufferCapacity = 32)
    val completions: SharedFlow<Completion> = _completions.asSharedFlow()

    fun observe(sessionId: String): StateFlow<BackgroundStreamState> = synchronized(gate) {
        pruneIdleStatesLocked(excludeSessionId = sessionId)
        stateFor(sessionId)
    }

    fun isStreaming(sessionId: String): Boolean = synchronized(gate) { sessionId in tasks }

    fun sessionOfRun(runId: String): String? = synchronized(gate) {
        tasks.values.firstOrNull { it.record.streamSessionId == runId }?.record?.sessionId
    }

    fun currentMessage(sessionId: String): ChatMessage? = states[sessionId]?.value?.inFlight

    fun updateInFlight(sessionId: String, message: ChatMessage) {
        states[sessionId]?.update { state ->
            if (state.inFlight?.messageId == message.messageId) state.copy(inFlight = message) else state
        }
    }

    /**
     * 丢弃已完成的 in-flight 帧，之后完全以库为准。
     *
     * 编辑分支切换会整体换掉时间线并重建消息 id，而 UI 合并 in-flight 是按 messageId 去重的：
     * 残留的旧帧匹配不上任何一条历史，就会作为多余的一条挂在末尾。生成中不清（此时它是唯一数据源）。
     */
    fun clearCompletedInFlight(sessionId: String) = synchronized(gate) {
        if (sessionId in tasks) return@synchronized
        val flow = states[sessionId] ?: return@synchronized
        flow.update { it.copy(inFlight = null) }
        if (flow.subscriptionCount.value == 0 && flow.value.error == null) {
            states.remove(sessionId)
            settledAt.remove(sessionId)
        }
    }

    internal fun trackedStateCount(): Int = states.size

    fun start(
        request: ChatRequest,
        assistantMessageId: String,
        throttleMs: Long,
        priorAttempts: List<RetryAttempt> = emptyList(),
        generateTitleOnFinish: Boolean = false,
        expected: HistoryIdentity = chatRepository.identity.value,
        bodyVersion: Long? = null,
    ): Boolean {
        val record = StreamTaskRecord(
            sessionId = request.sessionId,
            streamSessionId = request.streamSessionId,
            conversationId = request.conversationId,
            assistantMessageId = assistantMessageId,
            modelId = request.modelId,
            modelDisplayName = request.modelDisplayName,
            providerId = request.providerId,
            providerKind = request.providerKind,
            apiUrl = apiUrlResolver(request.providerId, request.modelId),
            createdAt = System.currentTimeMillis(),
            kind = if (request.isRegen || priorAttempts.isNotEmpty()) "retry" else "turn",
        )
        return launchTask(record, expected, throttleMs, generateTitleOnFinish, privacyMode = request.privacyMode) { task ->
            if (request.providerKind == ProviderKind.MOLAGPT) {
                if (!chatRepository.persistStreamTask(record, expected, bodyVersion, priorAttempts)) {
                    error("当前对话已更新，请重试")
                }
                if (!request.privacyMode) {
                    onPlaceholderPersisted(request.sessionId, expected)
                }
            }
            chatRepository.streamAssistant(
                request = request,
                assistantMessageId = assistantMessageId,
                priorAttempts = priorAttempts,
                scope = expected,
                onDispatched = {
                    task.dispatched = true
                    startLeaseRenewer(task)
                },
                onCursor = { cursor ->
                    if (cursor > task.confirmedCursor) task.confirmedCursor = cursor
                },
                onRunEnded = { status, _ ->
                    task.runEndStatus = status
                    if (status == "completed") task.stopRequested = false
                },
                onSettledByOtherClient = {
                    task.settledByOtherClient = true
                },
                wasExplicitStop = { task.stopRequested },
            )
        }
    }

    fun resume(record: StreamTaskRecord, expected: HistoryIdentity, privacyMode: Boolean = false) {
        if (record.providerKind != ProviderKind.MOLAGPT) return
        launchTask(record, expected, defaultThrottleMs, false, privacyMode = privacyMode, initiallyDispatched = true) { task ->
            task.confirmedCursor = record.confirmedCursor
            task.stopRequested = record.stopRequested
            task.stopCursor = record.stopCursor
            startLeaseRenewer(task)
            if (record.stopRequested) {
                startStopRetryLoop(task, record.stopCursor ?: record.confirmedCursor)
            }
            chatRepository.resumeAssistant(
                assistantMessageId = record.assistantMessageId,
                sessionId = record.sessionId,
                apiUrl = record.apiUrl,
                streamSessionId = record.streamSessionId,
                model = record.modelId,
                modelDisplayName = record.modelDisplayName,
                scope = expected,
                kind = record.kind,
                continuePrefix = record.continuePrefix,
                onCursor = { cursor ->
                    if (cursor > task.confirmedCursor) task.confirmedCursor = cursor
                },
                onRunEnded = { status, _ ->
                    task.runEndStatus = status
                    if (status == "completed") task.stopRequested = false
                },
                onSettledByOtherClient = {
                    task.settledByOtherClient = true
                },
                wasExplicitStop = { task.stopRequested },
            )
        }
    }

    private fun startLeaseRenewer(task: Task) {
        if (!task.official || task.privacyMode) return
        synchronized(gate) {
            if (task.leaseJob != null || tasks[task.record.sessionId] !== task) return
            task.leaseJob = scope.launch {
                while (isActive && synchronized(gate) { tasks[task.record.sessionId] === task }) {
                    delay(StreamRunPolicy.LEASE_RENEW_MS)
                    if (!task.dispatched) continue
                    try {
                        chatRepository.claimStreamRun(task.record.streamSessionId, release = false, scope = task.identity)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        Logger.w("BackgroundStream", "续租失败 run=${task.record.streamSessionId}", e)
                    }
                }
            }
        }
    }

    private fun startStopRetryLoop(task: Task, stopCursor: Long) {
        if (!task.official) return
        val sessionId = task.record.sessionId
        val runId = task.record.streamSessionId
        synchronized(gate) {
            if (task.stopRetryJob != null || tasks[sessionId] !== task) return
            task.stopRetryJob = scope.launch {
                var attempt = 0
                while (isActive && synchronized(gate) { tasks[sessionId] === task && task.stopRequested }) {
                    val resp = try {
                        chatRepository.stopRun(sessionId, runId, stopCursor, task.identity)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Exception) {
                        Logger.w("BackgroundStream", "停止重试失败 run=$runId attempt=$attempt", e)
                        null
                    }
                    if (resp != null) {
                        if (resp.status == "completed") {
                            synchronized(gate) {
                                task.stopRequested = false
                                states[sessionId]?.update { st ->
                                    st.copy(inFlight = st.inFlight?.let { m ->
                                        if (m.metadata["pending"]?.startsWith("停止待确认") == true) {
                                            m.copy(metadata = m.metadata - setOf("pending", "pendingRecovery"))
                                        } else m
                                    })
                                }
                            }
                            return@launch
                        }
                        if (resp.accepted) {
                            synchronized(gate) {
                                states[sessionId]?.update { st ->
                                    st.copy(inFlight = st.inFlight?.let { m ->
                                        if (m.metadata["pending"]?.startsWith("停止待确认") == true) {
                                            m.copy(metadata = m.metadata - setOf("pending", "pendingRecovery"))
                                        } else m
                                    })
                                }
                            }
                            return@launch
                        }
                    }
                    delay(StreamRunPolicy.exponentialBackoffMs(attempt++))
                }
            }
        }
    }

    private fun launchTask(
        record: StreamTaskRecord,
        expected: HistoryIdentity,
        throttleMs: Long,
        generateTitle: Boolean,
        privacyMode: Boolean = false,
        initiallyDispatched: Boolean = false,
        openStream: suspend (Task) -> Flow<ChatMessage>,
    ): Boolean {
        val id = record.sessionId
        val task = Task(record, expected, generateTitle, privacyMode = privacyMode).apply {
            dispatched = initiallyDispatched
        }
        synchronized(gate) {
            if (id in tasks || task.official &&
                (!expected.canReadOfficial || expected != chatRepository.identity.value || signingOut == expected)
            ) return false
            val state = stateFor(id)
            task.owner = scope.launch(start = CoroutineStart.LAZY) {
                coroutineScope {
                    var receivedFrame = false
                    val worker = launch(start = CoroutineStart.LAZY) {
                        try {
                            openStream(task).chunkedTimeWindow(
                                windowMillis = { StreamRenderPacing.windowMillis(throttleMs) },
                                emitImmediately = {
                                    StreamRenderPacing.windowMillis(throttleMs) <= DIRECT_RENDER_WINDOW_MS ||
                                        it.hasRunningTool()
                                },
                            ).collect { batch ->
                                val message = batch.lastOrNull() ?: return@collect
                                receivedFrame = true
                                synchronized(gate) {
                                    if (tasks[id] === task &&
                                        (!task.official || expected == chatRepository.identity.value)
                                    ) {
                                        val displayMsg = if (task.official && task.stopRequested && task.runEndStatus == null) {
                                            message.copy(metadata = message.metadata + ("pending" to "停止待确认 · 等待网络恢复"))
                                        } else {
                                            message
                                        }
                                        state.update { it.copy(inFlight = displayMsg) }
                                    }
                                }
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            synchronized(gate) {
                                if (tasks[id] === task && !task.stopRequested) {
                                    state.update { it.copy(
                                        error = error.message ?: "出错了",
                                        inFlight = it.inFlight?.copy(status = MessageStatus.ERROR, metadata = it.inFlight.metadata - "pending"),
                                    ) }
                                }
                            }
                        }
                    }
                    synchronized(gate) {
                        task.worker = worker
                        if (task.stopRequested && !task.dispatched) worker.cancel() else worker.start()
                    }
                    try {
                        worker.join()
                    } finally {
                        withContext(NonCancellable) {
                            if (task.official && expected == chatRepository.identity.value) {
                                if (!receivedFrame && state.value.error == null) {
                                    try {
                                        chatRepository.removeStreamTask(id, record.streamSessionId, expected)
                                    } catch (error: Exception) {
                                        Logger.w("BackgroundStream", "清理未启动的流任务失败", error)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            tasks[id] = task
            settledAt.remove(id)
            state.value = BackgroundStreamState(streamSessionId = record.streamSessionId, active = true, official = task.official)
            _activeCount.value = tasks.size
            task.owner.invokeOnCompletion { cause -> finishTask(task, cause) }
        }
        task.owner.start()
        return true
    }

    fun stop(sessionId: String) {
        val officialToStop: Pair<Task, Long>? = synchronized(gate) {
            val task = tasks[sessionId] ?: return
            if (!task.official) {
                task.stopRequested = true
                task.worker?.cancel()
                return
            }
            if (!task.dispatched) {
                // Still in Auto routing before chat POST: cancel locally without server stop.
                task.stopRequested = true
                task.worker?.cancel()
                return
            }
            if (task.stopRequested) return
            task.stopRequested = true
            val cursor = task.stopCursor ?: task.confirmedCursor
            task.stopCursor = cursor
            states[sessionId]?.update { st ->
                st.copy(inFlight = st.inFlight?.let { m ->
                    m.copy(metadata = m.metadata + ("pending" to "停止待确认 · 等待网络恢复"))
                })
            }
            task to cursor
        }
        if (officialToStop != null) {
            val (task, cursor) = officialToStop
            scope.launch {
                runCatching {
                    chatRepository.markStreamTaskStopRequested(sessionId, task.record.streamSessionId, cursor)
                }
            }
            startStopRetryLoop(task, cursor)
        }
    }

    suspend fun stopAndDiscardSession(sessionId: String, expected: HistoryIdentity) {
        val activeTask = synchronized(gate) {
            tasks[sessionId]?.also {
                it.settledByOtherClient = true
                it.stopRequested = true
                it.stopRetryJob?.cancel()
                it.leaseJob?.cancel()
                it.worker?.cancel()
                it.owner.cancel()
            }
        }
        val storedTask = runCatching { chatRepository.getStreamTaskForSession(sessionId) }.getOrNull()
        val runId = activeTask?.record?.streamSessionId ?: storedTask?.streamSessionId
        val cursor = activeTask?.stopCursor ?: activeTask?.confirmedCursor ?: storedTask?.stopCursor ?: storedTask?.confirmedCursor
        runCatching { chatRepository.deleteStreamTasksForSession(sessionId) }
        if (runId != null) {
            runCatching { chatRepository.stopRun(sessionId, runId, cursor, expected) }
        }
    }

    fun cancelOfficialTasks(expected: HistoryIdentity): List<Job> {
        val owners = synchronized(gate) {
            signingOut = expected
            tasks.values.filter { it.official && it.identity == expected }.map { it.owner }
        }
        owners.forEach { it.cancel() }
        return owners
    }

    fun cancelStaleOfficialTasks(current: HistoryIdentity): List<Job> {
        val owners = synchronized(gate) {
            tasks.values.filter { it.official && it.identity != current }.map { it.owner }
        }
        owners.forEach { it.cancel() }
        return owners
    }

    fun forgetHistory(ids: List<String>) = synchronized(gate) {
        (ids + states.filterValues { it.value.official }.keys).forEach {
            settledAt.remove(it)
            states.remove(it)?.value = BackgroundStreamState()
        }
    }

    private fun finishTask(task: Task, cause: Throwable?) {
        val record = task.record
        val id = record.sessionId
        task.stopRetryJob?.cancel()
        task.leaseJob?.cancel()
        val completed = synchronized(gate) {
            if (tasks[id] !== task) return
            val state = stateFor(id)
            val current = !task.official || task.identity == chatRepository.identity.value
            val stopped = task.runEndStatus == "stopped" ||
                (task.runEndStatus != "completed" && (task.stopRequested || cause is CancellationException))
            state.update {
                if (!current) BackgroundStreamState()
                else it.copy(
                    active = false,
                    inFlight = it.inFlight?.let { message ->
                        if (stopped && message.status != MessageStatus.ERROR) {
                            message.copy(status = MessageStatus.STOPPED, metadata = message.metadata - setOf("pending", "pendingRecovery"))
                        } else message
                    },
                )
            }
            tasks.remove(id)
            _activeCount.value = tasks.size
            settledAt[id] = System.nanoTime()
            pruneIdleStatesLocked(excludeSessionId = id)
            current && !stopped && !task.settledByOtherClient && cause == null && state.value.inFlight?.status == MessageStatus.COMPLETE
        }
        val official = task.identity.takeIf { task.official }
        if (official != null && official == chatRepository.identity.value) {
            onOfficialSettledRun(id, record.streamSessionId, task.privacyMode, task.dispatched, task.settledByOtherClient, official)
        }
        if (!completed) return
        _completions.tryEmit(Completion(id, record.conversationId, record.modelDisplayName, official))
        if (task.generateTitle) scope.launch { runCatching { titleGenerator(id, task.identity) } }
        if (!task.official) scope.launch { runCatching { memoryConsolidator(id) } }
    }

    /**
     * 惰性回收已落库且无任何观察者的流状态，避免长会话浏览后 inFlight 无限驻留。
     * 仍在观察中的会话保留 inFlight 供 Room Flow 无闪烁交接；无观察者的空状态直接移除，
     * 有已完成内容的无观察者状态最多保留 [MAX_IDLE_SETTLED_STATES] 条最新记录。
     */
    private fun pruneIdleStatesLocked(excludeSessionId: String? = null) {
        val settledUnsubscribed = ArrayList<Pair<String, Long>>()
        val iterator = states.entries.iterator()
        while (iterator.hasNext()) {
            val (key, flow) = iterator.next()
            if (key == excludeSessionId || key in tasks || flow.subscriptionCount.value > 0) continue
            val value = flow.value
            if (value.inFlight == null && value.error == null) {
                iterator.remove()
                settledAt.remove(key)
            } else {
                settledUnsubscribed.add(key to (settledAt[key] ?: 0L))
            }
        }
        if (settledUnsubscribed.size > MAX_IDLE_SETTLED_STATES) {
            settledUnsubscribed.sortBy { it.second }
            val excess = settledUnsubscribed.size - MAX_IDLE_SETTLED_STATES
            for (i in 0 until excess) {
                val key = settledUnsubscribed[i].first
                states.remove(key)
                settledAt.remove(key)
            }
        }
    }

    private fun stateFor(sessionId: String): MutableStateFlow<BackgroundStreamState> =
        states.getOrPut(sessionId) { MutableStateFlow(BackgroundStreamState()) }
}

private const val MAX_IDLE_SETTLED_STATES = 4

private fun ChatMessage.hasRunningTool(): Boolean = fragments.any { fragment ->
    fragment is MessageFragment.ToolCall && fragment.status == ToolStatus.RUNNING
}

private const val DIRECT_RENDER_WINDOW_MS = 16L
