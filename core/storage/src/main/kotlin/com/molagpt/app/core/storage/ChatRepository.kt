package com.molagpt.app.core.storage

import androidx.room.withTransaction
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ServerSubagents
import com.molagpt.app.core.model.ChatMessageMetadataKeys
import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.ContextOverflow
import com.molagpt.app.core.model.DeltaCommand
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.Ids
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ResponseTextProcessor
import com.molagpt.app.core.model.RetryAttempt
import com.molagpt.app.core.model.Role
import com.molagpt.app.core.model.TitleRequest
import com.molagpt.app.core.model.Usage
import com.molagpt.app.core.network.ChatService
import com.molagpt.app.core.network.ChatStreamController
import com.molagpt.app.core.network.HistoryRequest
import com.molagpt.app.core.network.ServerStreamRun
import com.molagpt.app.core.network.StreamClaimResult
import com.molagpt.app.core.network.StreamLogResult
import com.molagpt.app.core.network.StreamRunPolicy
import com.molagpt.app.core.network.StreamStopResult
import com.molagpt.app.core.network.webTypingPaced
import com.molagpt.app.core.storage.entity.ConversationEntity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.withContext

/**
 * 唯一读写消息缓存的地方：协调 [ChatService]（网络）与 Room（本地）。
 *
 * 关键设计：流式期间助手消息在内存里累积（[streamAssistant] 逐步 emit 更新后的 ChatMessage），
 * **不逐 token 落库**；仅在结束/出错/停止时落库一次（见 finally）。UI 历史来自 [observeMessages]，
 * 在流期间由 ViewModel 把内存中的 in-flight 消息叠加显示，结束后历史流自然接管。
 */
class ChatRepository(
    private val chatService: ChatService,
    private val database: MolaDatabase,
    val identity: StateFlow<HistoryIdentity>,
    private val dispatchers: DispatcherProvider,
    private val pricingResolver: suspend (String, String) -> com.molagpt.app.core.model.ModelPricing? = { _, _ -> null },
    /** 回答后处理（设置 → 后处理）。默认原样返回，测试与预览可以不接。 */
    private val postProcessor: ResponseTextProcessor = ResponseTextProcessor { it },
    /** BYOK 上下文压缩。为 null 时请求原样发出。 */
    private val contextCompactor: ContextCompactor? = null,
    private val wireHistoryStore: WireHistoryStore? = null,
) {
    private val controller = ChatStreamController()
    /** 本地流的思考计时（片段 id → 开始时间）。只在本进程内有效，恢复回答时接不上的那段不显示耗时。 */
    private val thinkingStartedAt = ConcurrentHashMap<String, Long>()
    private val messageDao = database.messageDao()
    private val conversationDao = database.conversationDao()
    private val streamTaskDao = database.streamTaskDao()
    private val includeOfficial get() = identity.value.canReadOfficial

    private suspend fun <T> withSession(
        sessionId: String,
        expected: HistoryIdentity? = null,
        requireCurrentBody: Boolean = false,
        bodyVersion: Long? = null,
        block: suspend () -> T,
    ): T? =
        database.withTransaction {
            val scope = identity.value
            val row = conversationDao.getById(sessionId, scope.canReadOfficial) ?: return@withTransaction null
            val official = row.providerKind == ProviderKind.MOLAGPT.name
            if (official && expected != null && expected != scope) return@withTransaction null
            if (official && requireCurrentBody &&
                (row.needsCloudBody || row.bodyVersion != bodyVersion || streamTaskDao.hasOfficialTask(sessionId))
            ) return@withTransaction null
            block().also {
                if (official && identity.value != scope) throw CancellationException("History session changed")
            }
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeMessages(sessionId: String): Flow<List<ChatMessage>> =
        identity.flatMapLatest { messageDao.observeBySession(sessionId, it.canReadOfficial) }.map { rows -> rows.map { it.toDomain() } }

    suspend fun persistUserMessage(
        message: ChatMessage,
        replacingMessageId: String? = null,
        expected: HistoryIdentity = identity.value,
        bodyVersion: Long? = null,
    ) = withSession(message.sessionId, expected, requireCurrentBody = true, bodyVersion = bodyVersion) {
        val replacingFrom = replacingMessageId?.let {
            messageDao.createdAtOf(message.sessionId, it) ?: return@withSession null
        }
        val entity = message.toEntity(wireHistoryStore)
        if (replacingFrom == null) {
            messageDao.upsert(entity)
        } else {
            messageDao.replaceFrom(replacingFrom, entity)
        }
        conversationDao.touch(message.sessionId, System.currentTimeMillis(), message.rawText?.take(60))
    }

    suspend fun stop(sessionId: String, streamSessionId: String, scope: HistoryIdentity) {
        if (scope != identity.value || conversationDao.getById(sessionId, scope.canReadOfficial)?.providerKind != ProviderKind.MOLAGPT.name) return
        withContext(HistoryRequest { scope == identity.value }) { chatService.stopGeneration(streamSessionId) }
    }

    suspend fun stopRun(
        sessionId: String,
        runId: String,
        stopCursor: Long?,
        scope: HistoryIdentity,
    ): StreamStopResult? {
        if (scope != identity.value) return null
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.stopRun(runId, stopCursor)
        }
    }

    suspend fun listStreamRuns(scope: HistoryIdentity = identity.value): List<ServerStreamRun>? {
        if (scope != identity.value || !scope.canReadOfficial) return null
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.listStreamRuns()
        }
    }

    suspend fun claimStreamRun(
        runId: String,
        release: Boolean = false,
        scope: HistoryIdentity = identity.value,
    ): StreamClaimResult? {
        if (scope != identity.value || !scope.canReadOfficial) return null
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.claimStreamRun(runId, release)
        }
    }

    suspend fun ackStreamRun(runId: String, scope: HistoryIdentity = identity.value): Boolean {
        if (scope != identity.value || !scope.canReadOfficial) return false
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.ackStreamRun(runId)
        }
    }

    suspend fun fetchFullStreamLog(
        runId: String,
        includeSeed: Boolean = false,
        scope: HistoryIdentity = identity.value,
    ): Pair<String, StreamLogResult>? {
        if (scope != identity.value || !scope.canReadOfficial) return null
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.fetchFullStreamLog(runId, includeSeed)
        }
    }

    suspend fun fetchStreamSeed(runId: String, scope: HistoryIdentity = identity.value): JsonObject? {
        if (scope != identity.value || !scope.canReadOfficial) return null
        return withContext(HistoryRequest { scope == identity.value }) {
            chatService.fetchStreamSeed(runId)
        }
    }

    suspend fun findMessageByRunId(sessionId: String, runId: String): ChatMessage? = withContext(dispatchers.io) {
        messageDao.getAllBySession(sessionId, includeOfficial)
            .lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == runId }
            ?.toDomain()
    }

    suspend fun hasUnsettledOfficialRun(sessionId: String): Boolean = withContext(dispatchers.io) {
        if (streamTaskDao.hasOfficialTask(sessionId)) return@withContext true
        messageDao.getAllBySession(sessionId, includeOfficial).any { entity ->
            entity.role == Role.ASSISTANT.name &&
                (entity.status == MessageStatus.STREAMING.name ||
                    SyncMapper.parseStreamRunStatus(entity.metadataJson) == "streaming")
        }
    }

    suspend fun markStreamTaskStopRequested(sessionId: String, streamSessionId: String, stopCursor: Long?) =
        withContext(dispatchers.io) {
            streamTaskDao.markStopRequested(sessionId, streamSessionId, stopCursor)
        }

    suspend fun getStreamTaskForSession(sessionId: String): StreamTaskRecord? =
        withContext(dispatchers.io) { streamTaskDao.getBySession(sessionId)?.toRecord() }

    suspend fun deleteStreamTasksForSession(sessionId: String) =
        withContext(dispatchers.io) { streamTaskDao.deleteBySession(sessionId) }

    suspend fun messageCount(sessionId: String): Int =
        withContext(dispatchers.io) { messageDao.count(sessionId, includeOfficial) }

    /** 用户说过几句。角色会话开场就有一条助手开场白，「是不是第一轮」不能再看总条数。 */
    suspend fun userMessageCount(sessionId: String): Int =
        withContext(dispatchers.io) { messageDao.countUserMessages(sessionId, includeOfficial) }

    /**
     * 写入角色开场白。会话里已经有任何消息就不写——开场白只在空白会话上出现一次，
     * 重复调用（切角色、重新进入页面）必须是幂等的。
     */
    suspend fun persistGreeting(message: ChatMessage): Boolean = withSession(message.sessionId) {
        if (messageDao.count(message.sessionId, includeOfficial) > 0) return@withSession false
        messageDao.upsert(message.toEntity(wireHistoryStore))
        conversationDao.refreshListVisibility(message.sessionId)
        true
    } ?: false

    suspend fun generateTitle(request: TitleRequest, scope: HistoryIdentity): String {
        if (conversationDao.getById(request.sessionId, scope.canReadOfficial)?.providerKind != request.providerKind.name) return ""
        return if (request.providerKind == ProviderKind.BYOK) chatService.generateTitle(request)
        else withContext(HistoryRequest { scope == identity.value }) { chatService.generateTitle(request) }
    }

    /** 一次性取整会话消息（标题生成取尾窗口用）。 */
    suspend fun allMessages(sessionId: String): List<ChatMessage> =
        withContext(dispatchers.io) { messageDao.getAllBySession(sessionId, includeOfficial).map { it.toDomain() } }

    /** 上传附件，结果用于待发送附件条与消息附件。 */
    suspend fun uploadFile(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String,
        scope: HistoryIdentity,
    ): FileInfo = withContext(HistoryRequest { scope == identity.value }) {
        chatService.uploadFile(bytes, fileName, mimeType, conversationId)
    }

    /**
     * 当前仍被消息引用的本地附件相对路径。供启动时回收孤儿文件——
     * 会话删除、编辑截断都会留下没人引用的托管副本，不清理会一直占着磁盘。
     */
    suspend fun referencedAttachmentPaths(): Set<String> = withContext(dispatchers.io) {
        messageDao.allMetadataWithAttachments()
            .asSequence()
            .flatMap { metadataJson ->
                MessageJson.decodeAttachments(MessageJson.decodeMeta(metadataJson)["attachments"]).asSequence()
            }
            .mapNotNull { it.localPath?.takeIf(String::isNotBlank) }
            .toSet()
    }

    suspend fun sweepWireHistoryFiles() = withContext(dispatchers.io) {
        wireHistoryStore?.sweep(messageDao.allMetadataWithWireFiles())
    }

    /** regenerate / edit 的本地裁剪：删掉指定时间点及之后的消息，随后由 ViewModel 重新发起。 */
    suspend fun deleteMessagesFrom(sessionId: String, messageId: String, expected: HistoryIdentity, bodyVersion: Long?): Boolean =
        withSession(sessionId, expected, requireCurrentBody = true, bodyVersion = bodyVersion) {
            val fromCreatedAt = messageDao.createdAtOf(sessionId, messageId) ?: return@withSession false
            messageDao.deleteFrom(sessionId, fromCreatedAt)
            conversationDao.touch(sessionId, System.currentTimeMillis(), null)
            true
        } ?: false

    /**
     * 编辑重发前：把当前整条时间线打包成一个历史分支。
     *
     * 返回应挂到**新**用户消息上的 editSnapshots 串——被编辑的那条随后会被
     * [persistUserMessage] 一并替换，所以分支元数据不能写在它身上。
     * 返回 null 表示该消息后面没有内容，无需建分支（对齐 Web 的 hasFollowingMessages 判定）。
     */
    suspend fun snapshotBeforeEdit(sessionId: String, messageId: String): String? =
        withContext(dispatchers.io) {
            val all = messageDao.getAllBySession(sessionId, includeOfficial)
            val target = all.firstOrNull { it.messageId == messageId } ?: return@withContext null
            if (all.none { it.createdAt > target.createdAt }) return@withContext null
            val prior = MessageJson.decodeMeta(target.metadataJson)[EditSnapshots.KEY]
            val byok = conversationDao.getById(sessionId)?.providerKind == ProviderKind.BYOK.name
            EditSnapshots.append(prior, EditSnapshots.timelineOf(all, includeLocalStats = byok), target.createdAt)
        }

    /**
     * 切换 [messageId] 的编辑分支（delta = -1/+1）：整体换回该分支的时间线。
     * 返回 false 表示越界或该消息没有分支。
     */
    suspend fun navigateEditSnapshot(
        sessionId: String,
        messageId: String,
        delta: Int,
        persistBack: Boolean = false,
        expected: HistoryIdentity = identity.value,
        bodyVersion: Long? = null,
    ): Boolean =
        withSession(sessionId, expected, requireCurrentBody = true, bodyVersion = bodyVersion) {
            val all = messageDao.getAllBySession(sessionId, includeOfficial)
            val timelineNow = all.filterNot { it.role.equals(Role.SYSTEM.name, ignoreCase = true) }
            // 锚点按「非 system 时间线中的下标」定位：各版本共享前缀，故该下标跨版本稳定；
            // createdAt 则会随每次编辑重发而变，不能用来匹配。
            val anchorAt = timelineNow.indexOfFirst { it.messageId == messageId }
            if (anchorAt < 0) return@withSession false
            val target = timelineNow[anchorAt]
            val nav = EditSnapshots.navigate(
                raw = MessageJson.decodeMeta(target.metadataJson)[EditSnapshots.KEY],
                delta = delta,
                liveTimeline = EditSnapshots.timelineOf(all, includeLocalStats = persistBack),
                persistBack = persistBack,
            ) ?: return@withSession false

            val restored = EditSnapshots.messagesOf(sessionId, nav.timeline)
            if (restored.isEmpty() || anchorAt > restored.lastIndex) return@withSession false
            // 快照内部不带分支元数据（避免嵌套膨胀），切换后要挂回锚点那条用户消息。
            val rebound = restored.mapIndexed { i, m ->
                if (i != anchorAt) {
                    m
                } else {
                    val meta = MessageJson.decodeMeta(m.metadataJson).toMutableMap()
                        .apply { put(EditSnapshots.KEY, nav.metadata) }
                    m.copy(metadataJson = MessageJson.encodeMeta(meta))
                }
            }
            messageDao.replaceAll(sessionId, rebound)
            conversationDao.touch(sessionId, System.currentTimeMillis(), rebound.lastOrNull()?.rawText?.take(60))
            true
        } ?: false

    /**
     * 发起助手回复流。逐步 emit 已应用 [DeltaCommand] 的助手消息；调用方负责节流后刷新 UI。
     * 无论正常结束、出错还是被取消（用户停止），finally 都会把最终（或部分）消息落库。
     */
    fun streamAssistant(
        request: ChatRequest,
        assistantMessageId: String,
        priorAttempts: List<RetryAttempt> = emptyList(),
        scope: HistoryIdentity = identity.value,
        onDispatched: () -> Unit = {},
        onCursor: (Long) -> Unit = {},
        onRunEnded: (String, Long?) -> Unit = { _, _ -> },
        onSettledByOtherClient: () -> Unit = {},
        wasExplicitStop: () -> Boolean = { false },
    ): Flow<ChatMessage> = flow {
        val official = request.providerKind == ProviderKind.MOLAGPT
        if (conversationDao.getById(request.sessionId, scope.canReadOfficial)?.providerKind != request.providerKind.name ||
            (official && (scope != identity.value || !streamTaskDao.owns(request.sessionId, request.streamSessionId)))
        ) return@flow
        val start = System.currentTimeMillis()
        val initialMeta = buildMap {
            put("modelDisplayName", request.modelDisplayName ?: request.modelId)
            put("providerId", request.providerId)
            if (official) {
                put(
                    SyncMapper.META_STREAM_RUN,
                    SyncMapper.streamRunJson(
                        runId = request.streamSessionId,
                        status = "streaming",
                        startedAt = start,
                        regen = request.isRegen || priorAttempts.isNotEmpty(),
                        modelId = request.modelId,
                        modelLabel = request.modelDisplayName ?: request.modelId,
                    ),
                )
            }
        }
        var msg = ChatMessage(
            messageId = assistantMessageId,
            sessionId = request.sessionId,
            role = Role.ASSISTANT,
            status = MessageStatus.STREAMING,
            createdAt = start,
            updatedAt = start,
            model = request.modelId,
            metadata = initialMeta,
        )
        var firstTokenAt: Long? = null
        var pricing: com.molagpt.app.core.model.ModelPricing? = null
        val usage = AtomicReference<Usage?>(null)
        var processed = false
        var checkpointId: String? = null
        var slimTurns = 0
        var dispatched = false
        var confirmedCursor = 0L
        var lastCursorPersistAt = 0L
        var runEndStatus: String? = null
        var runEndStopCursor: Long? = null
        var settledByOtherClient = false
        try {
            emit(msg)
            if (request.providerKind == ProviderKind.BYOK) pricing = pricingResolver(request.providerId, request.modelId)
            val compactor = contextCompactor.takeIf { request.providerKind == ProviderKind.BYOK }
            var outgoing = request
            if (compactor != null) {
                val prepared = try {
                    compactor.prepare(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ContextCompactor.Prepared(request, null)
                }
                outgoing = prepared.request
                checkpointId = prepared.checkpointId
                slimTurns = prepared.slimTurns
            }
            var overflowRetried = false
            while (true) {
                var overflow: com.molagpt.app.core.model.StreamEvent.Failed? = null
                val events = chatService.sendMessage(outgoing)
                (if (request.providerKind == ProviderKind.BYOK) events else events.flowOn(HistoryRequest { scope == identity.value })).onEach { event ->
                    when (event) {
                        is com.molagpt.app.core.model.StreamEvent.UsageUpdate -> usage.set(event.usage)
                        is com.molagpt.app.core.model.StreamEvent.Finish -> event.usage?.let { usage.set(it) }
                        is com.molagpt.app.core.model.StreamEvent.Dispatched -> {
                            dispatched = true
                            onDispatched()
                        }
                        is com.molagpt.app.core.model.StreamEvent.Cursor -> {
                            if (event.cursor > confirmedCursor) confirmedCursor = event.cursor
                            onCursor(confirmedCursor)
                            val now = System.currentTimeMillis()
                            if (official && now - lastCursorPersistAt >= 1_000L) {
                                lastCursorPersistAt = now
                                runCatching { streamTaskDao.updateCursor(request.sessionId, request.streamSessionId, confirmedCursor) }
                            }
                        }
                        is com.molagpt.app.core.model.StreamEvent.RunEnded -> {
                            runEndStatus = event.status
                            runEndStopCursor = event.stopCursor
                            onRunEnded(event.status, event.stopCursor)
                        }
                        else -> Unit
                    }
                }.webTypingPaced().collect { event ->
                    if (
                        event is com.molagpt.app.core.model.StreamEvent.Failed &&
                        compactor != null &&
                        msg.fragments.isEmpty() &&
                        (ContextOverflow.matches(event.message) || event.rawDetails?.let(ContextOverflow::matches) == true)
                    ) {
                        if (!overflowRetried) {
                            overflow = event
                            return@collect
                        }
                        controller.toCommands(
                            event.copy(message = OVERFLOW_NOTICE + "\n\n" + event.message),
                        ).forEach { cmd -> msg = applyCommand(msg, cmd) }
                        emit(msg.copy(updatedAt = System.currentTimeMillis()))
                        return@collect
                    }
                    controller.toCommands(event).forEach { cmd -> msg = applyCommand(msg, cmd) }
                    if (firstTokenAt == null && msg.fragments.isNotEmpty()) {
                        firstTokenAt = System.currentTimeMillis()
                    }
                    emit(msg.copy(updatedAt = System.currentTimeMillis()))
                }
                val error = overflow ?: break
                overflowRetried = true
                val recovered = try {
                    compactor?.recoverFromOverflow(request, error.rawDetails ?: error.message)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (recovered == null) {
                    controller.toCommands(
                        error.copy(message = OVERFLOW_NOTICE + "\n\n" + error.message),
                    ).forEach { cmd -> msg = applyCommand(msg, cmd) }
                    emit(msg.copy(updatedAt = System.currentTimeMillis()))
                    break
                }
                emit(msg.copy(updatedAt = System.currentTimeMillis()))
                outgoing = recovered.request
                checkpointId = recovered.checkpointId
                slimTurns = recovered.slimTurns
                usage.set(null)
            }
            if (official && runEndStatus == "stopped" && runEndStopCursor != null &&
                (confirmedCursor > runEndStopCursor!! || wasExplicitStop())
            ) {
                val full = runCatching {
                    withContext(HistoryRequest { scope == identity.value }) {
                        chatService.fetchFullStreamLog(request.streamSessionId, includeSeed = false)
                    }
                }.getOrNull()
                if (full != null && !full.second.notFound) {
                    msg = rebuildMessageFromRawSse(msg, full.first, stopped = true, runStatus = "stopped")
                }
            }
            if (msg.status == MessageStatus.STREAMING) {
                msg = applyCommand(msg, DeltaCommand.Fail(com.molagpt.app.core.model.StreamEvent.Failed("连接已结束，回答未完成。")))
            }
            msg = withContext(NonCancellable) { applyPostProcessing(msg) }
            processed = true
            msg = msg.withRequestStats(request.providerKind, usage.get(), start, firstTokenAt, pricing, checkpointId, slimTurns)
            if (priorAttempts.isNotEmpty()) msg = msg.withAttempts(priorAttempts)
            emit(msg)
        } catch (error: CancellationException) {
            if (msg.status != MessageStatus.ERROR) msg = msg.copy(status = MessageStatus.STOPPED)
            throw error
        } catch (error: Exception) {
            msg = msg.copy(status = MessageStatus.ERROR)
            throw error
        } finally {
            if (!processed) msg = withContext(NonCancellable) { applyPostProcessing(msg) }
            val resolvedStatus = when {
                runEndStatus == "completed" -> MessageStatus.COMPLETE
                runEndStatus == "stopped" -> MessageStatus.STOPPED
                msg.status == MessageStatus.STREAMING -> MessageStatus.STOPPED
                else -> msg.status
            }
            val srFinalStatus = runEndStatus ?: when (resolvedStatus) {
                MessageStatus.COMPLETE -> "completed"
                MessageStatus.STOPPED -> "stopped"
                else -> "error"
            }
            val updatedMeta = (msg.metadata - setOf("pending", "pendingRecovery")).let { base ->
                if (!official) base
                else base + (
                    SyncMapper.META_STREAM_RUN to SyncMapper.streamRunJson(
                        runId = request.streamSessionId,
                        status = srFinalStatus,
                        startedAt = start,
                        regen = request.isRegen || priorAttempts.isNotEmpty(),
                        modelId = request.modelId,
                        modelLabel = request.modelDisplayName ?: request.modelId,
                    )
                )
            }
            var finalMsg = msg.copy(
                status = resolvedStatus,
                fragments = msg.fragments.withThinkingFinished(),
                rawText = visibleText(msg),
                updatedAt = System.currentTimeMillis(),
                metadata = updatedMeta,
            )
            if (!processed) finalMsg = finalMsg.withRequestStats(request.providerKind, usage.get(), start, firstTokenAt, pricing, checkpointId, slimTurns)
            if (priorAttempts.isNotEmpty() && !finalMsg.metadata.containsKey(RetryAttempts.KEY_ATTEMPTS)) {
                finalMsg = finalMsg.withAttempts(priorAttempts)
            }
            withContext(NonCancellable + dispatchers.io) {
                if (official && dispatched && !request.privacyMode && scope == identity.value) {
                    settledByOtherClient = checkSettledByOtherClient(request.streamSessionId, scope)
                }
                if (settledByOtherClient) {
                    streamTaskDao.delete(request.sessionId, request.streamSessionId)
                    onSettledByOtherClient()
                } else {
                    saveFinalMessage(finalMsg, scope, request.streamSessionId.takeIf { official })
                }
            }
        }
    }.flowOn(dispatchers.io)

    /** 持久化单条消息（版本切换后落库）。 */
    suspend fun updateMessage(
        message: ChatMessage, expected: HistoryIdentity = identity.value, bodyVersion: Long? = null,
    ): Boolean = withSession(message.sessionId, expected, requireCurrentBody = true, bodyVersion = bodyVersion) {
        if (messageDao.createdAtOf(message.sessionId, message.messageId) == null) return@withSession false
        messageDao.upsert(message.toEntity(wireHistoryStore))
        conversationDao.touch(message.sessionId, System.currentTimeMillis(), message.rawText?.take(60))
        true
    } ?: false

    // —— 进程死亡恢复：在途任务持久化 + 续接 ——

    suspend fun persistStreamTask(
        record: StreamTaskRecord,
        expected: HistoryIdentity,
        bodyVersion: Long?,
        priorAttempts: List<RetryAttempt> = emptyList(),
    ): Boolean =
        withSession(record.sessionId, expected, requireCurrentBody = true, bodyVersion = bodyVersion) {
            if (record.providerKind != ProviderKind.MOLAGPT || !expected.canReadOfficial) return@withSession false
            streamTaskDao.upsert(record.toEntity())
            val existing = messageDao.getById(record.sessionId, record.assistantMessageId)
            if (existing == null || existing.status != MessageStatus.STREAMING.name) {
                val now = System.currentTimeMillis()
                val placeholderMeta = buildMap {
                    put("modelDisplayName", record.modelDisplayName ?: record.modelId)
                    put("providerId", record.providerId)
                    put(
                        SyncMapper.META_STREAM_RUN,
                        SyncMapper.streamRunJson(
                            runId = record.streamSessionId,
                            status = "streaming",
                            startedAt = record.createdAt,
                            regen = record.kind == "retry" || record.kind == "continue" || priorAttempts.isNotEmpty(),
                            isContinue = record.kind == "continue",
                            modelId = record.modelId,
                            modelLabel = record.modelDisplayName ?: record.modelId,
                        ),
                    )
                    if (priorAttempts.isNotEmpty()) {
                        put(RetryAttempts.KEY_ATTEMPTS, RetryAttempts.encode(priorAttempts))
                        put(RetryAttempts.KEY_CURRENT, priorAttempts.lastIndex.toString())
                    }
                }
                val placeholder = ChatMessage(
                    messageId = record.assistantMessageId,
                    sessionId = record.sessionId,
                    role = Role.ASSISTANT,
                    status = MessageStatus.STREAMING,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                    model = record.modelId,
                    rawText = if (record.kind == "continue") record.continuePrefix.orEmpty() else "",
                    metadata = placeholderMeta,
                )
                messageDao.upsert(placeholder.toEntity(wireHistoryStore))
                conversationDao.touch(record.sessionId, now, null)
            }
            true
        } ?: false

    suspend fun removeStreamTask(sessionId: String, streamSessionId: String, expected: HistoryIdentity) =
        database.withTransaction {
            if (identity.value == expected) streamTaskDao.delete(sessionId, streamSessionId)
        }

    suspend fun loadStreamTasks(expected: HistoryIdentity = identity.value): List<StreamTaskRecord> =
        database.withTransaction {
            if (expected != identity.value) return@withTransaction emptyList()
            streamTaskDao.getAll(expected.canReadOfficial).mapNotNull { record ->
                if (record.providerKind == ProviderKind.MOLAGPT.name) {
                    val status = messageDao.statusOf(record.sessionId, record.assistantMessageId)
                    if (status != null && status != MessageStatus.STREAMING.name) {
                        streamTaskDao.delete(record.sessionId, record.streamSessionId)
                        return@mapNotNull null
                    }
                }
                record.toRecord()
            }
        }

    private suspend fun checkSettledByOtherClient(runId: String, scope: HistoryIdentity): Boolean {
        repeat(StreamRunPolicy.CLAIM_MAX_ATTEMPTS) {
            val claim = try {
                claimStreamRun(runId, release = false, scope = scope)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                Logger.w("ChatRepository", "claimStreamRun failed run=$runId", e)
                return false
            } ?: return false
            if (claim.notFound || claim.granted) return false
            if (claim.acked) return true
            delay(claim.retryInSeconds.coerceIn(StreamRunPolicy.CLAIM_RETRY_MIN_SEC, StreamRunPolicy.CLAIM_RETRY_MAX_SEC) * 1_000L)
        }
        return false
    }

    private fun rebuildMessageFromRawSse(
        base: ChatMessage,
        rawSse: String,
        stopped: Boolean,
        runStatus: String?,
        continuePrefix: String? = null,
    ): ChatMessage {
        var rebuilt = base.copy(
            fragments = if (!continuePrefix.isNullOrEmpty()) {
                listOf(MessageFragment.Text(Ids.newFragmentId(), continuePrefix))
            } else {
                emptyList()
            },
            status = MessageStatus.STREAMING,
        )
        for (ev in chatService.replayRawSse(rawSse, stopped = stopped, runStatus = runStatus)) {
            controller.toCommands(ev).forEach { cmd -> rebuilt = applyCommand(rebuilt, cmd) }
        }
        return rebuilt
    }

    /** 用服务端 run_seed 补建本地会话与流式占位（跨端发起或发起端尚未推云即退出）。 */
    suspend fun materializeRunSeed(
        conversationId: String,
        runId: String,
        seed: JsonObject,
        fallbackModelId: String?,
        startedAtSec: Long,
        expected: HistoryIdentity = identity.value,
    ): ChatMessage? = database.withTransaction {
        if (expected != identity.value || !expected.canReadOfficial) return@withTransaction null
        val sessionId = SyncMapper.sessionIdOf(conversationId)
        val existingConv = conversationDao.officialById(sessionId)
        if (existingConv?.deletedAt != null) return@withTransaction null

        val all = messageDao.getAllBySession(sessionId, true)
        all.lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == runId }?.let { return@withTransaction it.toDomain() }

        val now = System.currentTimeMillis()
        val startedMs = if (startedAtSec > 0L) startedAtSec * 1_000L else now
        val kind = (seed["kind"] as? JsonPrimitive)?.contentOrNull ?: "turn"
        val modelId = (seed["model"] as? JsonPrimitive)?.contentOrNull ?: fallbackModelId ?: "auto"
        val modelLabel = (seed["model_label"] as? JsonPrimitive)?.contentOrNull ?: modelId
        val anchorRunId = (seed["anchor_run_id"] as? JsonPrimitive)?.contentOrNull

        if (existingConv == null) {
            val rawTitle = (seed["conversation_title"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: extractSeedUserText(seed["user_message"] as? JsonObject).take(30).ifBlank { "新对话" }
            conversationDao.insert(
                ConversationEntity(
                    sessionId = sessionId,
                    title = rawTitle,
                    model = modelId,
                    createdAt = startedMs,
                    updatedAt = now,
                    messageCount = 0,
                    visibleInList = true,
                    placeholder = false,
                ),
            )
        }

        val srJson = SyncMapper.streamRunJson(
            runId = runId,
            status = "streaming",
            startedAt = startedMs,
            regen = kind == "retry" || kind == "continue",
            isContinue = kind == "continue",
            modelId = modelId,
            modelLabel = modelLabel,
        )

        if (kind == "retry" || kind == "continue") {
            val target = if (!anchorRunId.isNullOrBlank()) {
                all.lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == anchorRunId }
            } else {
                all.lastOrNull()?.takeIf { it.role == Role.ASSISTANT.name && it.createdAt <= startedMs }
            } ?: return@withTransaction null
            val domain = target.toDomain()
            val priorAttempts = if (kind == "retry") {
                RetryAttempts.decode(domain.metadata[RetryAttempts.KEY_ATTEMPTS]).ifEmpty { listOf(RetryAttempts.from(domain)) }
            } else emptyList()
            val updatedMeta = domain.metadata + buildMap {
                put(SyncMapper.META_STREAM_RUN, srJson)
                put("modelDisplayName", modelLabel)
                if (priorAttempts.isNotEmpty()) {
                    put(RetryAttempts.KEY_ATTEMPTS, RetryAttempts.encode(priorAttempts))
                    put(RetryAttempts.KEY_CURRENT, priorAttempts.lastIndex.toString())
                }
            }
            val updated = domain.copy(
                status = MessageStatus.STREAMING,
                model = modelId,
                updatedAt = now,
                metadata = updatedMeta,
            )
            messageDao.upsert(updated.toEntity(wireHistoryStore))
            conversationDao.touch(sessionId, now, null)
            return@withTransaction updated
        }

        val userSeed = seed["user_message"] as? JsonObject
        val userText = extractSeedUserText(userSeed)
        val lastMsg = all.lastOrNull()
        val floorTs = (lastMsg?.createdAt ?: 0L) + 1L
        var nextTs = maxOf(startedMs, floorTs)
        if (userSeed != null && userText.isNotBlank()) {
            val userTs = (userSeed["timestamp"] as? JsonPrimitive)?.longOrNull ?: nextTs
            val sameLast = lastMsg?.role == Role.USER.name &&
                (kotlin.math.abs(lastMsg.createdAt - userTs) <= StreamRunPolicy.USER_SEED_DEDUP_WINDOW_MS || lastMsg.rawText == userText)
            if (!sameLast) {
                val persistedUserTs = maxOf(userTs, floorTs)
                val userEntity = SyncMapper.jsonToMessage(sessionId, userSeed, all.size)
                    .copy(createdAt = persistedUserTs, updatedAt = persistedUserTs)
                messageDao.upsert(userEntity)
                nextTs = maxOf(nextTs, persistedUserTs + 1L)
            }
        }
        val assistantSeedTs = (seed["assistant_timestamp"] as? JsonPrimitive)?.longOrNull
        val assistantTs = maxOf(assistantSeedTs ?: nextTs, nextTs)
        val assistantMsg = ChatMessage(
            messageId = Ids.newMessageId(),
            sessionId = sessionId,
            role = Role.ASSISTANT,
            status = MessageStatus.STREAMING,
            createdAt = assistantTs,
            updatedAt = now,
            model = modelId,
            rawText = "",
            metadata = mapOf(
                "modelDisplayName" to modelLabel,
                "providerId" to com.molagpt.app.core.model.ProviderIds.MOLAGPT,
                SyncMapper.META_STREAM_RUN to srJson,
            ),
        )
        messageDao.upsert(assistantMsg.toEntity(wireHistoryStore))
        conversationDao.touch(sessionId, now, null)
        assistantMsg
    }

    /** 将服务端已结束的 Run 日志按 run_id 精确回写到本地原助手消息。 */
    suspend fun settleRecoveredRun(
        sessionId: String,
        runId: String,
        rawSse: String,
        finalStatus: String,
        modelId: String?,
        modelLabel: String?,
        continuePrefix: String?,
        isRegen: Boolean,
        isContinue: Boolean,
        startedAtMs: Long,
        targetMessageId: String?,
        expected: HistoryIdentity = identity.value,
    ): Boolean = database.withTransaction {
        if (expected != identity.value || !expected.canReadOfficial) return@withTransaction false
        val conv = conversationDao.officialById(sessionId) ?: return@withTransaction false
        if (conv.deletedAt != null) return@withTransaction false

        val all = messageDao.getAllBySession(sessionId, true)
        val targetEntity = targetMessageId?.let { tid -> all.firstOrNull { it.messageId == tid } }
            ?: all.lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == runId }
            ?: return@withTransaction false

        val existing = targetEntity.toDomain()
        val isStopped = finalStatus == "stopped"
        val effectivePrefix = if (isContinue) (continuePrefix ?: existing.rawText.orEmpty()) else null
        var rebuilt = rebuildMessageFromRawSse(
            base = existing,
            rawSse = rawSse,
            stopped = isStopped,
            runStatus = finalStatus,
            continuePrefix = effectivePrefix,
        )
        val resolvedStatus = when (finalStatus) {
            "completed" -> MessageStatus.COMPLETE
            "stopped" -> MessageStatus.STOPPED
            else -> MessageStatus.ERROR
        }
        val priorAttempts = if (isRegen || isContinue) RetryAttempts.decode(existing.metadata[RetryAttempts.KEY_ATTEMPTS]) else emptyList()
        val srJson = SyncMapper.streamRunJson(
            runId = runId,
            status = finalStatus,
            startedAt = startedAtMs,
            regen = isRegen || isContinue,
            isContinue = isContinue,
            modelId = modelId ?: existing.model,
            modelLabel = modelLabel ?: existing.metadata["modelDisplayName"],
        )
        val now = System.currentTimeMillis()
        rebuilt = rebuilt.copy(
            status = resolvedStatus,
            fragments = rebuilt.fragments.withThinkingFinished(),
            rawText = visibleText(rebuilt),
            model = modelId ?: existing.model,
            updatedAt = now,
            metadata = (rebuilt.metadata - setOf("pending", "pendingRecovery")) + buildMap {
                put(SyncMapper.META_STREAM_RUN, srJson)
                if (!modelLabel.isNullOrBlank()) put("modelDisplayName", modelLabel)
            },
        )
        if (priorAttempts.isNotEmpty()) rebuilt = rebuilt.withAttempts(priorAttempts)
        messageDao.upsert(rebuilt.toEntity(wireHistoryStore))
        conversationDao.touch(sessionId, now, rebuilt.rawText?.take(60))
        streamTaskDao.delete(sessionId, runId)
        true
    }

    private fun extractSeedUserText(userSeed: JsonObject?): String {
        if (userSeed == null) return ""
        val content = userSeed["content"] ?: return ""
        if (content is JsonPrimitive) return content.contentOrNull.orEmpty()
        if (content is JsonArray) {
            return content.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                if ((obj["type"] as? JsonPrimitive)?.contentOrNull == "text") {
                    (obj["text"] as? JsonPrimitive)?.contentOrNull
                } else null
            }.joinToString("\n")
        }
        return ""
    }

    private suspend fun saveFinalMessage(message: ChatMessage, expected: HistoryIdentity, streamSessionId: String?) {
        withSession(message.sessionId, expected) {
            if (streamSessionId != null && !streamTaskDao.owns(message.sessionId, streamSessionId)) return@withSession
            messageDao.upsert(message.toEntity(wireHistoryStore))
            conversationDao.touch(message.sessionId, System.currentTimeMillis(), message.rawText?.take(60))
            if (streamSessionId != null) streamTaskDao.delete(message.sessionId, streamSessionId)
        }
    }

    /**
     * 续接一个被中断的助手回复：用 [ChatService.attachStream] 从字节游标 0 续接服务端 v2 Run。
     * 结束/出错都经 finally 落库一次。
     */
    fun resumeAssistant(
        assistantMessageId: String,
        sessionId: String,
        apiUrl: String,
        streamSessionId: String,
        model: String?,
        modelDisplayName: String?,
        scope: HistoryIdentity,
        kind: String = "turn",
        continuePrefix: String? = null,
        onCursor: (Long) -> Unit = {},
        onRunEnded: (String, Long?) -> Unit = { _, _ -> },
        onSettledByOtherClient: () -> Unit = {},
        wasExplicitStop: () -> Boolean = { false },
    ): Flow<ChatMessage> = flow {
        if (scope != identity.value || conversationDao.getById(sessionId, scope.canReadOfficial)?.providerKind != ProviderKind.MOLAGPT.name ||
            !streamTaskDao.owns(sessionId, streamSessionId)
        ) return@flow
        val start = System.currentTimeMillis()
        val existingEntity = messageDao.getById(sessionId, assistantMessageId)
        val existingDomain = existingEntity?.toDomain()
        val priorAttempts = if (kind == "retry" || kind == "continue") {
            RetryAttempts.decode(existingDomain?.metadata?.get(RetryAttempts.KEY_ATTEMPTS))
        } else emptyList()
        val initialFrags = if (kind == "continue" && !continuePrefix.isNullOrEmpty()) {
            listOf(MessageFragment.Text(Ids.newFragmentId(), continuePrefix))
        } else emptyList()
        var msg = ChatMessage(
            messageId = assistantMessageId,
            sessionId = sessionId,
            role = Role.ASSISTANT,
            status = MessageStatus.STREAMING,
            createdAt = existingEntity?.createdAt ?: start,
            updatedAt = start,
            model = model,
            fragments = initialFrags,
            metadata = mapOf(
                "pending" to "正在恢复回答",
                "pendingRecovery" to "true",
                "modelDisplayName" to (modelDisplayName ?: model ?: ""),
                SyncMapper.META_STREAM_RUN to SyncMapper.streamRunJson(
                    runId = streamSessionId,
                    status = "streaming",
                    startedAt = existingEntity?.createdAt ?: start,
                    regen = kind == "retry" || kind == "continue",
                    isContinue = kind == "continue",
                    modelId = model,
                    modelLabel = modelDisplayName ?: model,
                ),
            ),
        )
        var processed = false
        var confirmedCursor = 0L
        var lastCursorPersistAt = 0L
        var runEndStatus: String? = null
        var runEndStopCursor: Long? = null
        try {
            emit(msg)
            chatService.attachStream(streamSessionId, 0L)
                .flowOn(HistoryRequest { scope == identity.value })
                .onEach { ev ->
                    when (ev) {
                        is com.molagpt.app.core.model.StreamEvent.Cursor -> {
                            if (ev.cursor > confirmedCursor) confirmedCursor = ev.cursor
                            onCursor(confirmedCursor)
                            val now = System.currentTimeMillis()
                            if (now - lastCursorPersistAt >= 1_000L) {
                                lastCursorPersistAt = now
                                runCatching { streamTaskDao.updateCursor(sessionId, streamSessionId, confirmedCursor) }
                            }
                        }
                        is com.molagpt.app.core.model.StreamEvent.RunEnded -> {
                            runEndStatus = ev.status
                            runEndStopCursor = ev.stopCursor
                            onRunEnded(ev.status, ev.stopCursor)
                        }
                        else -> Unit
                    }
                }
                .webTypingPaced()
                .collect { event ->
                    controller.toCommands(event).forEach { cmd -> msg = applyCommand(msg, cmd) }
                    emit(msg.copy(updatedAt = System.currentTimeMillis()))
                }
            if (runEndStatus == "stopped" && runEndStopCursor != null &&
                (confirmedCursor > runEndStopCursor!! || wasExplicitStop())
            ) {
                val full = runCatching {
                    withContext(HistoryRequest { scope == identity.value }) {
                        chatService.fetchFullStreamLog(streamSessionId, includeSeed = false)
                    }
                }.getOrNull()
                if (full != null && !full.second.notFound) {
                    msg = rebuildMessageFromRawSse(
                        base = msg,
                        rawSse = full.first,
                        stopped = true,
                        runStatus = "stopped",
                        continuePrefix = if (kind == "continue") continuePrefix else null,
                    )
                }
            }
            if (msg.status == MessageStatus.STREAMING) {
                msg = applyCommand(msg, DeltaCommand.Fail(com.molagpt.app.core.model.StreamEvent.Failed("连接已结束，回答未完成。")))
            }
            msg = withContext(NonCancellable) { applyPostProcessing(msg) }
            processed = true
            if (priorAttempts.isNotEmpty()) msg = msg.withAttempts(priorAttempts)
            emit(msg)
        } catch (error: CancellationException) {
            if (msg.status != MessageStatus.ERROR) msg = msg.copy(status = MessageStatus.STOPPED)
            throw error
        } catch (error: Exception) {
            msg = msg.copy(status = MessageStatus.ERROR)
            throw error
        } finally {
            if (!processed) msg = withContext(NonCancellable) { applyPostProcessing(msg) }
            val resolvedStatus = when {
                runEndStatus == "completed" -> MessageStatus.COMPLETE
                runEndStatus == "stopped" -> MessageStatus.STOPPED
                msg.status == MessageStatus.STREAMING -> MessageStatus.STOPPED
                else -> msg.status
            }
            val srFinalStatus = runEndStatus ?: when (resolvedStatus) {
                MessageStatus.COMPLETE -> "completed"
                MessageStatus.STOPPED -> "stopped"
                else -> "error"
            }
            var finalMsg = msg.copy(
                status = resolvedStatus,
                fragments = msg.fragments.withThinkingFinished(),
                rawText = visibleText(msg),
                updatedAt = System.currentTimeMillis(),
                metadata = (msg.metadata - setOf("pending", "pendingRecovery")) + (
                    SyncMapper.META_STREAM_RUN to SyncMapper.streamRunJson(
                        runId = streamSessionId,
                        status = srFinalStatus,
                        startedAt = msg.createdAt,
                        regen = kind == "retry" || kind == "continue",
                        isContinue = kind == "continue",
                        modelId = model,
                        modelLabel = modelDisplayName ?: model,
                    )
                ),
            )
            if (priorAttempts.isNotEmpty() && !finalMsg.metadata.containsKey(RetryAttempts.KEY_ATTEMPTS)) {
                finalMsg = finalMsg.withAttempts(priorAttempts)
            }
            withContext(NonCancellable + dispatchers.io) {
                val settledElsewhere = if (scope == identity.value) checkSettledByOtherClient(streamSessionId, scope) else false
                if (settledElsewhere) {
                    streamTaskDao.delete(sessionId, streamSessionId)
                    onSettledByOtherClient()
                } else {
                    saveFinalMessage(finalMsg, scope, streamSessionId)
                }
            }
        }
    }.flowOn(dispatchers.io)

    /** 把「当前消息内容」作为新版本追加到 [prior] 之后，写入 metadata（KEY_ATTEMPTS/KEY_CURRENT）。 */
    private fun ChatMessage.withAttempts(prior: List<RetryAttempt>): ChatMessage {
        val all = prior + RetryAttempts.from(this.copy(rawText = rawText ?: visibleText(this)))
        return copy(
            metadata = metadata + mapOf(
                RetryAttempts.KEY_ATTEMPTS to RetryAttempts.encode(all),
                RetryAttempts.KEY_CURRENT to all.lastIndex.toString(),
            ),
        )
    }

    /**
     * 把本次请求的统计信息写进元数据，供聊天页的统计行展示（[com.molagpt.app.core.model.MessageStats]）。
     *
     * 只对 BYOK 生效：MolaGPT 官方链路计费口径是「次数」而不是 token，展示 token 统计会误导。
     * usage 缺失（provider 没上报、或用户中途停止）时只写耗时，各字段互不依赖。
     */
    private fun ChatMessage.withRequestStats(
        providerKind: ProviderKind,
        usage: Usage?,
        startedAt: Long,
        firstTokenAt: Long?,
        pricing: com.molagpt.app.core.model.ModelPricing?,
        checkpointId: String? = null,
        slimTurns: Int = 0,
    ): ChatMessage {
        if (providerKind != ProviderKind.BYOK) return this
        val stats = buildMap {
            if (pricing == null) put(ChatMessageMetadataKeys.PRICING_MISSING, "true")
            com.molagpt.app.core.model.calculateCostUsd(usage, pricing)?.let { cost ->
                put(ChatMessageMetadataKeys.COST_ID, messageId)
                put(ChatMessageMetadataKeys.COST_USD, cost.toString())
                put(ChatMessageMetadataKeys.COST_MODEL, model.orEmpty())
                pricing?.source?.let { put(ChatMessageMetadataKeys.PRICING_SOURCE, it) }
            }
            usage?.totalTokens?.let { put(ChatMessageMetadataKeys.TOTAL_TOKENS, it.toString()) }
            usage?.reasoningTokens?.let { put(ChatMessageMetadataKeys.REASONING_TOKENS, it.toString()) }
            usage?.promptTokens?.let { put(ChatMessageMetadataKeys.PROMPT_TOKENS, it.toString()) }
            usage?.completionTokens?.let { put(ChatMessageMetadataKeys.COMPLETION_TOKENS, it.toString()) }
            usage?.cachedTokens?.let { put(ChatMessageMetadataKeys.CACHED_TOKENS, it.toString()) }
            put(ChatMessageMetadataKeys.DURATION_MS, (System.currentTimeMillis() - startedAt).toString())
            firstTokenAt?.let { put(ChatMessageMetadataKeys.TTFT_MS, (it - startedAt).toString()) }
            usage?.modelRequestMs?.let { put(ChatMessageMetadataKeys.MODEL_REQUEST_MS, it.toString()) }
            usage?.contextSize?.let { put(ChatMessageMetadataKeys.CONTEXT_TOKENS, it.toString()) }
            checkpointId?.let { put(ChatMessageMetadataKeys.CONTEXT_CHECKPOINT, it) }
            if (slimTurns > 0) put(ChatMessageMetadataKeys.CONTEXT_SLIM, slimTurns.toString())
        }
        return copy(metadata = metadata + stats)
    }

    // —— 把局部增量命令合并进当前消息的 fragment 列表（绝不整段重建）——
    private fun applyCommand(msg: ChatMessage, cmd: DeltaCommand): ChatMessage {
        val frags = msg.fragments.toMutableList()
        var meta = msg.metadata
        var status = msg.status
        when (cmd) {
            is DeltaCommand.AppendText -> {
                // 仅当**末尾**片段是 Text 才续写，否则新建到末尾——保持 think/tool/text 的到达顺序，
                // 不跨越中间的工具卡片把正文并回更早的 Text 片段。
                val tail = frags.lastOrNull()
                if (tail is MessageFragment.Text) {
                    frags[frags.lastIndex] = tail.copy(markdown = tail.markdown + cmd.chunk)
                } else {
                    frags.add(MessageFragment.Text(Ids.newFragmentId(), cmd.chunk))
                }
                // 正文一旦开始，收起此前展开的思考块（思考结束的信号）。
                collapseThinking(frags)
                if (meta.containsKey("pending")) meta = meta - setOf("pending", "pendingRecovery")
            }
            is DeltaCommand.AppendThinking -> {
                // 仅续写**末尾**的 Thinking；否则新建到末尾（不再 add(0) 强插顶部）。
                // 这样「思考→调用工具→再思考」得到 [Thinking, ToolCall, Thinking] 的交错顺序，
                // 新思考出现在工具卡片下面，保持片段到达顺序。
                val tail = frags.lastOrNull()
                if (tail is MessageFragment.Thinking) {
                    frags[frags.lastIndex] = tail.copy(text = tail.text + cmd.chunk, collapsed = false)
                } else {
                    val id = Ids.newFragmentId()
                    thinkingStartedAt[id] = System.currentTimeMillis()
                    frags.add(MessageFragment.Thinking(id, cmd.chunk, collapsed = false))
                }
                // 已收到真实推理内容，连接/工具结果处理占位已结束。
                if (meta.containsKey("pending")) meta = meta - setOf("pending", "pendingRecovery")
            }
            is DeltaCommand.UpsertTool -> {
                // 工具作为独立顶层 fragment。已存在则原地更新（流式状态变更），否则追加到末尾，
                // 与思考/正文按到达顺序交错。绝不嵌进 Thinking。
                val i = frags.indexOfFirst { it is MessageFragment.ToolCall && it.id == cmd.tool.id }
                val tool = ServerSubagents.tool(cmd.tool, ServerSubagents.read(meta))
                if (i >= 0) frags[i] = tool else frags.add(tool)
                // 工具生命周期本身就是当前活动指示，不再同时显示旧 pending。
                if (meta.containsKey("pending")) meta = meta - setOf("pending", "pendingRecovery")
            }
            is DeltaCommand.UpdateSubagents -> {
                val batches = ServerSubagents.merge(ServerSubagents.read(meta), cmd.frame)
                meta = meta + (ServerSubagents.KEY to batches.toString()) - setOf("pending", "pendingRecovery")
                frags.replaceAll { if (it is MessageFragment.ToolCall) ServerSubagents.tool(it, batches) else it }
            }
            is DeltaCommand.SetSources -> {
                val i = frags.indexOfFirst { it is MessageFragment.SearchResult }
                val existing = frags.getOrNull(i) as? MessageFragment.SearchResult
                val sr = MessageFragment.SearchResult(
                    id = existing?.id ?: Ids.newFragmentId(),
                    // BYOK 自带搜索会带上搜索词；自家后端的来源表不带，保留已有的。
                    query = cmd.query ?: existing?.query ?: "",
                    refs = cmd.refs,
                )
                if (i >= 0) frags[i] = sr else frags.add(sr)
            }
            is DeltaCommand.SetPending -> {
                val selectedModelName = cmd.detail?.takeIf { it.isNotBlank() }
                if (cmd.label == "已选择模型" && selectedModelName != null) {
                    meta = meta + ("modelDisplayName" to selectedModelName)
                }
                meta = meta + ("pending" to (cmd.detail?.let { "${cmd.label} · $it" } ?: cmd.label))
                meta = if (cmd.recovery) meta + ("pendingRecovery" to "true") else meta - "pendingRecovery"
            }
            is DeltaCommand.AddImage -> {
                frags.add(MessageFragment.Image(Ids.newFragmentId(), cmd.url, cmd.prompt))
            }
            is DeltaCommand.SetMetadata -> {
                val next = mapOf(cmd.key to cmd.value)
                meta = meta + (wireHistoryStore?.storeMetadata(msg.sessionId, next) ?: next)
            }
            is DeltaCommand.Complete -> {
                if (status == MessageStatus.ERROR || status == MessageStatus.STOPPED) return msg
                status = MessageStatus.COMPLETE
                if (ServerSubagents.KEY in meta) {
                    val batches = ServerSubagents.finish(ServerSubagents.read(meta))
                    meta = meta + (ServerSubagents.KEY to batches.toString())
                    frags.replaceAll { if (it is MessageFragment.ToolCall) ServerSubagents.tool(it, batches) else it }
                }
                collapseThinking(frags)
                meta = meta - setOf("pending", "pendingRecovery")
                cmd.usage?.totalTokens?.let { meta = meta + (ChatMessageMetadataKeys.TOTAL_TOKENS to it.toString()) }
                // 记录服务端上报的推理 token 数，供运行时自校正判定「隐藏思考但确实推理了」。
                cmd.usage?.reasoningTokens?.let {
                    meta = meta + (ChatMessageMetadataKeys.REASONING_TOKENS to it.toString())
                }
            }
            is DeltaCommand.Fail -> {
                val error = cmd.error
                status = if (error.type == "stream_stopped") MessageStatus.STOPPED else MessageStatus.ERROR
                collapseThinking(frags)
                // Only remove the exact duplicated provider notice after a confirmed shared-quota error.
                if (error.type == "shared_quota_exhausted") {
                    val last = frags.lastOrNull() as? MessageFragment.Text
                    val notice = "该供应商共享额度已用完，请稍后再试。"
                    if (last != null && last.markdown.trimEnd().endsWith(notice)) {
                        val cleaned = last.markdown.trimEnd().removeSuffix(notice).trimEnd()
                        if (cleaned.isEmpty()) frags.removeAt(frags.lastIndex)
                        else frags[frags.lastIndex] = last.copy(markdown = cleaned)
                    }
                }
                frags.add(MessageFragment.Error(
                    Ids.newFragmentId(), error.message, error.type, error.action,
                    (error.requestError?.get("retry_at") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
                        ?: error.retryAfter?.takeIf { it > 0 }?.let { System.currentTimeMillis() + it * 1000L },
                    error.requestError,
                    error.rawDetails,
                    msg.metadata["providerId"],
                ))
                meta = meta - setOf("pending", "pendingRecovery")
            }
        }
        finishThinking(frags, all = status != MessageStatus.STREAMING)
        return msg.copy(fragments = frags, status = status, metadata = meta)
    }

    /** 已不在末尾的思考段（被正文、工具打断）写入耗时；[all] 为 true 时连末尾一起结算（回答结束）。 */
    private fun finishThinking(frags: MutableList<MessageFragment>, all: Boolean) {
        if (thinkingStartedAt.isEmpty()) return
        val tailId = if (all) null else frags.lastOrNull { it !is MessageFragment.SearchResult }?.id
        val now = System.currentTimeMillis()
        frags.forEachIndexed { index, fragment ->
            if (fragment is MessageFragment.Thinking && fragment.id != tailId && fragment.durationMs == null) {
                thinkingStartedAt.remove(fragment.id)?.let { start -> frags[index] = fragment.copy(durationMs = now - start) }
            }
        }
    }

    private fun List<MessageFragment>.withThinkingFinished(): List<MessageFragment> =
        toMutableList().also { finishThinking(it, all = true) }

    private fun collapseThinking(frags: MutableList<MessageFragment>) {
        frags.forEachIndexed { index, fragment ->
            if (fragment is MessageFragment.Thinking && !fragment.collapsed) {
                frags[index] = fragment.copy(collapsed = true)
            }
        }
    }

    /**
     * 对已完成（或已中断）的回答施加后处理规则。
     *
     * 只碰 [MessageFragment.Text]：思考、工具卡片、代码块、公式都是各自独立的片段，
     * 规则够不到它们——这也是移动端不必像桌面端那样为工具标记做偏移重映射的原因。
     * 正文变了的话，下一轮回放用的协议快照由 [ResponseRewrite] 一并跟上。
     *
     * 规则执行失败时保留原回答；外置文件写入失败仍正常抛出。
     */
    private suspend fun applyPostProcessing(msg: ChatMessage): ChatMessage {
        val finalized = if (ServerSubagents.KEY in msg.metadata) {
            val batches = ServerSubagents.finish(ServerSubagents.read(msg.metadata))
            msg.copy(
                metadata = msg.metadata + (ServerSubagents.KEY to batches.toString()),
                fragments = msg.fragments.map { if (it is MessageFragment.ToolCall) ServerSubagents.tool(it, batches) else it },
            )
        } else msg
        val processed = runCatching { ResponseRewrite.apply(finalized) { postProcessor.process(it) } }.getOrDefault(finalized)
        val stored = wireHistoryStore?.storeMetadata(msg.sessionId, processed.metadata) ?: processed.metadata
        return if (stored === processed.metadata) processed else processed.copy(metadata = stored)
    }

    private companion object {
        const val OVERFLOW_NOTICE = "对话超出模型上下文长度"
    }

    private fun visibleText(msg: ChatMessage): String = buildString {
        msg.fragments.forEach { frag ->
            when (frag) {
                is MessageFragment.Text -> append(frag.markdown)
                is MessageFragment.CodeBlock -> append("\n```").append(frag.language ?: "").append('\n').append(frag.code).append("\n```\n")
                is MessageFragment.Latex -> append(if (frag.display) "$$${frag.expr}$$" else "$${frag.expr}$")
                is MessageFragment.Mermaid -> append("\n```mermaid\n").append(frag.source).append("\n```\n")
                else -> Unit
            }
        }
    }.trim()
}
