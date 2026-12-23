package com.molagpt.app.core.storage

import androidx.room.withTransaction
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.Ids
import com.molagpt.app.core.network.CloudConversationDetail
import com.molagpt.app.core.network.ConversationSyncApi
import com.molagpt.app.core.storage.entity.ConversationEntity
import com.molagpt.app.core.storage.entity.MessageEntity
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import com.molagpt.app.core.model.ConversationThinking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Merges metadata in the background and refreshes conversation bodies on demand. */
class SyncEngine(
    private val database: MolaDatabase,
    private val syncApi: ConversationSyncApi,
    private val settingsStore: SettingsStore,
    private val sessionProvider: () -> SyncSession?,
    private val identity: StateFlow<HistoryIdentity>,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope,
    private val isActive: (String) -> Boolean = { false },
    private val wireHistoryStore: WireHistoryStore? = null,
) {
    private val conversations = database.conversationDao()
    private val messages = database.messageDao()
    private val streamTasks = database.streamTaskDao()
    private val mutex = Mutex()
    private val pushDebounce = ConcurrentHashMap<String, Job>()
    private var lastSync: Pair<HistoryIdentity, TimeSource.Monotonic.ValueTimeMark>? = null

    suspend fun syncIfStale(expected: HistoryIdentity = identity.value): Boolean =
        sync(expected, foreground = true)

    suspend fun syncNow(expected: HistoryIdentity = identity.value): Boolean =
        sync(expected, foreground = false)

    private suspend fun sync(expected: HistoryIdentity, foreground: Boolean): Boolean =
        whileCurrent(expected, false) { session ->
            mutex.withLock {
                checkCurrent(expected)
                if (!settingsStore.cloudSyncEnabled()) return@withLock false
                val previous = lastSync
                if (foreground && previous?.first == expected && previous.second.elapsedNow() < 3.seconds)
                    return@withLock true
                val synced = doSync(session)
                if (synced) lastSync = expected to TimeSource.Monotonic.markNow()
                synced
            }
        }

    private fun checkCurrent(expected: HistoryIdentity) {
        if (identity.value != expected) throw StaleSession()
    }

    private class StaleSession : CancellationException()

    private suspend fun <T> whileCurrent(
        expected: HistoryIdentity,
        fallback: T,
        block: suspend (SyncSession) -> T,
    ): T = withContext(dispatchers.io) {
        val session = sessionProvider()?.takeIf { it.identity == expected && expected.canSync }
            ?: return@withContext fallback
        coroutineScope {
            val work = async {
                try {
                    checkCurrent(expected)
                    block(session)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w("SyncEngine", "会话同步失败", error)
                    fallback
                }
            }
            val watcher = launch { identity.first { it != expected }; work.cancel(StaleSession()) }
            try {
                work.await()
            } catch (_: StaleSession) {
                fallback
            } finally {
                watcher.cancel()
            }
        }
    }

    private suspend fun <T> transaction(expected: HistoryIdentity, body: suspend () -> T): T =
        database.withTransaction {
            checkCurrent(expected)
            body().also { checkCurrent(expected) }
        }

    fun schedulePush(sessionId: String) {
        val expected = identity.value
        if (!expected.canSync) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(2_000)
            if (identity.value == expected && conversations.officialById(sessionId) != null) syncNow(expected)
        }
        pushDebounce.put(sessionId, job)?.cancel()
        job.invokeOnCompletion { pushDebounce.remove(sessionId, job) }
        job.start()
    }

    enum class HistoryLoad { CURRENT, UPDATED, UNAVAILABLE, CONFLICT }

    enum class PushStatus { OK, UNCHANGED_SAME_BODY, DELETED, CONFLICT, SKIPPED, FAILED }

    data class PushOutcome(val status: PushStatus, val contentRev: String? = null) {
        val confirmed: Boolean
            get() = status == PushStatus.OK || status == PushStatus.UNCHANGED_SAME_BODY || status == PushStatus.DELETED
    }

    /** 已有本地历史时，只更新对应终态 Run。空会话可以导入云端历史。 */
    suspend fun refreshConversationRun(
        sessionId: String,
        runId: String,
        expected: HistoryIdentity = identity.value,
    ): Boolean = whileCurrent(expected, false) { session ->
        if (!settingsStore.cloudSyncEnabled()) return@whileCurrent false
        val before = transaction(expected) { conversations.officialById(sessionId) }
        val detail = fetch(session, sessionId)?.let { parseDetail(sessionId, it) }
            ?: return@whileCurrent false
        val imported = SyncMapper.jsonToMessages(sessionId, detail.messages)
        val incoming = imported.lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == runId }
            ?: return@whileCurrent false
        if (!isTerminalRun(SyncMapper.parseStreamRunStatus(incoming.metadataJson))) return@whileCurrent false
        val fingerprint = fingerprint(detail.messages)
        transaction(expected) {
            val current = conversations.officialById(sessionId)
            if (current != before || current?.deletedAt != null) return@transaction false
            val local = messages.getAllBySession(sessionId, true)
            if (local.isNotEmpty()) {
                val existing = local.lastOrNull { SyncMapper.parseStreamRunId(it.metadataJson) == runId }
                    ?: return@transaction false
                updateRunMessage(existing, incoming)
                val revision = detail.meta.contentRev
                if (current != null && revision != null && detail.messages ==
                    JsonArray(messages.getAllBySession(sessionId, true).map(SyncMapper::messageToJson))
                ) {
                    conversations.update(current.copy(
                        syncChanges = current.syncChanges and CloudChange.BODY.inv(),
                        bodyVersion = detail.meta.version,
                        remoteVersion = detail.meta.version,
                        bodyFingerprint = fingerprint,
                        contentRev = revision,
                        remoteContentRev = revision,
                    ))
                }
                return@transaction true
            }
            if (current?.hasBodyChanges == true) return@transaction false
            if (current == null) {
                conversations.insert(
                    ConversationEntity(
                        sessionId = sessionId,
                        title = detail.meta.title,
                        model = detail.meta.model,
                        createdAt = detail.meta.createdAt,
                        updatedAt = detail.meta.version,
                        pinned = detail.meta.pinned ?: false,
                        messageCount = imported.size,
                        visibleInList = imported.isNotEmpty(),
                        placeholder = false,
                        lastMessagePreview = imported.lastOrNull()?.rawText?.take(60),
                        remoteVersion = detail.meta.version,
                        bodyVersion = detail.meta.version,
                        bodyFingerprint = fingerprint,
                        contentRev = detail.meta.contentRev,
                        remoteContentRev = detail.meta.contentRev,
                    ),
                )
            } else {
                conversations.update(
                    merge(current, detail.meta).copy(
                        placeholder = false,
                        bodyVersion = detail.meta.version,
                        remoteVersion = detail.meta.version,
                        bodyFingerprint = fingerprint,
                        contentRev = detail.meta.contentRev ?: current.contentRev,
                        remoteContentRev = detail.meta.contentRev ?: current.remoteContentRev,
                        messageCount = imported.size,
                        visibleInList = imported.isNotEmpty(),
                        lastMessagePreview = imported.lastOrNull()?.rawText?.take(60),
                    ),
                )
            }
            messages.replaceAll(sessionId, imported)
            true
        }
    }

    private suspend fun updateRunMessage(existing: MessageEntity, incoming: MessageEntity) {
        val updated = incoming.copy(
            messageId = existing.messageId,
            createdAt = existing.createdAt,
            updatedAt = maxOf(existing.updatedAt, incoming.updatedAt),
        )
        if (updated != existing) messages.upsert(updated)
    }

    /**
     * 立即推送单个会话并依据服务端 `sync_results` 返回确认结果。
     * - `allowStreaming = true` 用于发送前把首条用户消息与流式占位异步推云，不阻塞模型请求。
     * - 发生 `conflict` 时拉取服务端最新正文，只合并匹配 `targetRunId`（或终态 stream_run）的消息并重试一次。
     */
    suspend fun pushConversationNow(
        sessionId: String,
        targetRunId: String? = null,
        allowStreaming: Boolean = false,
        expected: HistoryIdentity = identity.value,
    ): PushOutcome = whileCurrent(expected, PushOutcome(PushStatus.FAILED)) { session ->
        mutex.withLock {
            checkCurrent(expected)
            if (!settingsStore.cloudSyncEnabled()) return@withLock PushOutcome(PushStatus.SKIPPED)
            val convId = SyncMapper.conversationIdOf(sessionId)
            if (!SyncMapper.validConversationId(convId)) return@withLock PushOutcome(PushStatus.SKIPPED)
            val cursor = settingsStore.syncCursorIso()

            val snapshot = transaction(expected) {
                val row = conversations.officialById(sessionId) ?: return@transaction null
                if (row.deletedAt != null || row.placeholder) return@transaction null
                if (!allowStreaming && hasActiveStream(sessionId)) return@transaction null
                val body = JsonArray(messages.getAllBySession(sessionId, true).map(SyncMapper::messageToJson))
                if (body.isEmpty()) return@transaction null
                row to body
            } ?: return@withLock PushOutcome(PushStatus.SKIPPED)
            val (row, originalBody) = snapshot
            var body = originalBody
            var metadata = SyncMapper.conversationMetadata(row.copy(updatedAt = maxOf(row.updatedAt, System.currentTimeMillis())))
            var baseRev: String? = row.contentRev ?: if (row.remoteVersion == null) "" else null
            repeat(2) { attempt ->
                if (attempt > 0 && !transaction(expected) { matches(row) })
                    return@withLock PushOutcome(PushStatus.CONFLICT)
                val item = buildJsonObject {
                    put("metadata", metadata)
                    put("messages", body)
                    if (baseRev != null) put("base_content_rev", baseRev)
                }

                val sent = syncApi.fullSync(session.jwt, payload(cursor, JsonArray(listOf(item))))
                    ?: return@withLock PushOutcome(PushStatus.FAILED)
                if (sent["success"] != JsonPrimitive(true)) return@withLock PushOutcome(PushStatus.FAILED)

                val syncResults = sent["sync_results"] as? JsonObject
                val itemResult = syncResults?.get(convId) as? JsonObject
                val itemStatus = itemResult?.string("status")
                val itemRev = itemResult?.string("content_rev")

                when (itemStatus) {
                    "ok", "unchanged_same_body" -> {
                        val remoteMeta = parseMetadata(metadata)?.copy(contentRev = itemRev ?: row.contentRev)
                        val bodyFp = fingerprint(body)
                        if (remoteMeta != null && body == originalBody) {
                            confirm(expected, row, remoteMeta, bodyFp, allowDuringStream = allowStreaming)
                        }
                        if (itemStatus == "ok") settingsStore.clearSyncListEtag()
                        if (targetRunId != null && !isTerminalRun(findCloudRun(body, targetRunId)?.let(::runStatusOf)))
                            return@withLock PushOutcome(PushStatus.FAILED, itemRev)
                        return@withLock PushOutcome(
                            if (itemStatus == "ok") PushStatus.OK else PushStatus.UNCHANGED_SAME_BODY,
                            itemRev,
                        )
                    }
                    "deleted" -> {
                        purgeDeletedFromServer(expected, sessionId)
                        settingsStore.clearSyncListEtag()
                        return@withLock PushOutcome(PushStatus.DELETED)
                    }
                    "conflict" -> {
                        val latest = fetch(session, sessionId)?.let { parseDetail(sessionId, it) }
                        if (latest == null) return@withLock PushOutcome(PushStatus.FAILED)
                        if (targetRunId == null) return@withLock PushOutcome(PushStatus.CONFLICT, latest.meta.contentRev)
                        val remoteRun = findCloudRun(latest.messages, targetRunId)
                        if (remoteRun != null && isTerminalRun(runStatusOf(remoteRun))) {
                            val incoming = SyncMapper.jsonToMessages(sessionId, JsonArray(listOf(remoteRun))).single()
                            transaction(expected) {
                                if (!matches(row)) return@transaction
                                val existing = messages.getAllBySession(sessionId, true).lastOrNull {
                                    SyncMapper.parseStreamRunId(it.metadataJson) == targetRunId
                                } ?: return@transaction
                                updateRunMessage(existing, incoming)
                            }
                            return@withLock PushOutcome(PushStatus.OK, latest.meta.contentRev)
                        }
                        val (mergedJson, needsReupload) = mergeConflictMessages(latest.messages, body, targetRunId)
                        baseRev = latest.meta.contentRev ?: itemRev
                        if (!needsReupload || baseRev.isNullOrEmpty()) return@withLock PushOutcome(PushStatus.CONFLICT)
                        metadata = buildJsonObject {
                            latest.meta.raw.forEach { (key, value) -> put(key, value) }
                            newerThinking(row, latest.meta)?.let { put("thinking", SyncMapper.thinkingJson(it)) }
                        }
                        body = mergedJson
                    }
                    else -> {
                        Logger.w("SyncEngine", "pushConversationNow rejected conv=$convId status=${itemStatus ?: "missing_sync_results"}")
                        return@withLock PushOutcome(PushStatus.FAILED, itemRev)
                    }
                }
            }
            PushOutcome(PushStatus.CONFLICT)
        }
    }

    private suspend fun purgeDeletedFromServer(expected: HistoryIdentity, sessionId: String) {
        val removed = transaction(expected) {
            conversations.officialById(sessionId) ?: return@transaction false
            messages.deleteBySession(sessionId)
            streamTasks.deleteBySession(sessionId)
            database.contextCheckpointDao().deleteBySession(sessionId)
            database.contextCheckpointDao().deleteUsageBySession(sessionId)
            conversations.deleteById(sessionId)
            true
        }
        if (removed) wireHistoryStore?.deleteSession(sessionId)
    }

    private fun isTerminalRun(status: String?): Boolean =
        status == "completed" || status == "stopped" || status == "error" || status == "lost"

    private fun runIdOf(obj: JsonObject): String? =
        ((obj["meta"] as? JsonObject)?.get("stream_run") as? JsonObject)?.string("id")

    private fun runStatusOf(obj: JsonObject): String? =
        ((obj["meta"] as? JsonObject)?.get("stream_run") as? JsonObject)?.string("status")

    private fun findCloudRun(body: JsonArray, runId: String): JsonObject? =
        body.filterIsInstance<JsonObject>().lastOrNull { it.string("role") == "assistant" && runIdOf(it) == runId }

    private fun mergeConflictMessages(
        serverMessages: JsonArray,
        localMessages: JsonArray,
        targetRunId: String?,
    ): Pair<JsonArray, Boolean> {
        val merged = serverMessages.toMutableList()
        var needsReupload = false
        for (i in localMessages.indices) {
            val localObj = localMessages[i] as? JsonObject ?: continue
            val runId = runIdOf(localObj) ?: continue
            if (!isTerminalRun(runStatusOf(localObj))) continue
            if (targetRunId != null && runId != targetRunId) continue

            val serverIndex = merged.indexOfLast { (it as? JsonObject)?.let(::runIdOf) == runId }
            if (serverIndex >= 0) {
                val serverObj = merged[serverIndex] as? JsonObject ?: continue
                if (runStatusOf(serverObj) == "streaming") {
                    merged[serverIndex] = localObj
                    needsReupload = true
                }
                continue
            }

            // Local finished a turn whose placeholder never reached cloud; append if prior history tail matches.
            val userObj = localMessages.getOrNull(i - 1) as? JsonObject
            if (i >= 1 && i - 1 == merged.size && userObj?.string("role") == "user") {
                val tailMatches = merged.isEmpty() || run {
                    val localPrev = localMessages.getOrNull(i - 2) as? JsonObject ?: return@run false
                    val remotePrev = merged.lastOrNull() as? JsonObject ?: return@run false
                    anchorMatches(localPrev, remotePrev)
                }
                if (tailMatches) {
                    merged.add(userObj)
                    merged.add(localObj)
                    needsReupload = true
                }
            }
        }
        return JsonArray(merged) to needsReupload
    }

    private fun anchorMatches(localMsg: JsonObject, remoteMsg: JsonObject): Boolean {
        val localRun = runIdOf(localMsg)
        val remoteRun = runIdOf(remoteMsg)
        if (!localRun.isNullOrBlank() || !remoteRun.isNullOrBlank()) return localRun == remoteRun
        return localMsg.string("role") == remoteMsg.string("role") && localMsg["content"] == remoteMsg["content"]
    }

    suspend fun loadConversationIfNeeded(
        sessionId: String,
        expected: HistoryIdentity = identity.value,
        keepLocalCopy: Boolean = false,
        forceRefresh: Boolean = false,
    ): HistoryLoad = whileCurrent(expected, HistoryLoad.UNAVAILABLE) { session ->
        val local = transaction(expected) {
            conversations.officialById(sessionId)?.takeIf {
                it.deletedAt == null && !hasActiveStream(sessionId)
            }
        } ?: return@whileCurrent HistoryLoad.UNAVAILABLE
        if (!local.needsCloudBody && !forceRefresh) return@whileCurrent HistoryLoad.CURRENT
        val detail = fetch(session, sessionId)?.let { parseDetail(sessionId, it) }
            ?: return@whileCurrent HistoryLoad.UNAVAILABLE
        if (detail.meta.version < maxOf(local.remoteVersion ?: 0L, local.bodyVersion ?: 0L))
            return@whileCurrent HistoryLoad.UNAVAILABLE
        val imported = SyncMapper.jsonToMessages(sessionId, detail.messages)
        val fingerprint = fingerprint(detail.messages)
        transaction(expected) {
            val current = conversations.officialById(sessionId) ?: return@transaction HistoryLoad.UNAVAILABLE
            if (!matches(local)) return@transaction HistoryLoad.UNAVAILABLE
            val old = messages.getAllBySession(sessionId, true)
            val localBody = old.map(SyncMapper::messageToJson)
            val equalBody = detail.messages == JsonArray(localBody) ||
                (current.changed(CloudChange.LEGACY) && localBody == imported.map(SyncMapper::messageToJson))

            if (current.hasBodyChanges && !equalBody && fingerprint != current.bodyFingerprint) {
                if (!keepLocalCopy || old.isEmpty()) return@transaction HistoryLoad.CONFLICT
                val copyId = Ids.newSessionId()
                check(conversations.insert(current.copy(
                    sessionId = copyId,
                    title = current.title + "（本机副本）",
                    placeholder = false,
                    dirty = false,
                    syncChanges = 0,
                    remoteVersion = null,
                    bodyVersion = null,
                    bodyFingerprint = null,
                    contentRev = null,
                    remoteContentRev = null,
                    localRevision = 0,
                )) != -1L)
                messages.insertAll(old.map { row ->
                    row.copy(
                        sessionId = copyId,
                        messageId = Ids.newMessageId(),
                        metadataJson = wireHistoryStore?.copyMetadata(copyId, row.metadataJson) ?: row.metadataJson,
                    )
                })
            } else if (!current.placeholder && (current.hasBodyChanges || current.changed(CloudChange.LEGACY))) {
                // Unchanged remote body permits a new base; matching body acknowledges old local content.
                // The old dirty bit did not identify which metadata fields the user actually changed.
                val pending = current.syncChanges and CloudChange.LEGACY.inv() and
                    (if (equalBody) CloudChange.BODY.inv() else -1)
                conversations.update(merge(current, detail.meta).copy(
                    bodyVersion = detail.meta.version,
                    bodyFingerprint = fingerprint,
                    contentRev = detail.meta.contentRev ?: current.contentRev,
                    remoteContentRev = detail.meta.contentRev ?: current.remoteContentRev,
                    syncChanges = pending,
                    dirty = false,
                ))
                return@transaction HistoryLoad.UPDATED
            }

            val known = old.associateBy(SyncMapper::messageToJson)
            val reconciled = imported.mapIndexed { index, row ->
                val existing = known[detail.messages[index]] ?: known[SyncMapper.messageToJson(row)]
                existing?.copy(createdAt = row.createdAt, updatedAt = maxOf(existing.updatedAt, row.createdAt)) ?: row
            }.let { rows -> if (rows.map { it.messageId }.toSet().size == rows.size) rows else imported }
            messages.replaceAll(sessionId, reconciled)
            val base = when {
                current.hasBodyChanges -> current.copy(dirty = false, syncChanges = 0)
                current.changed(CloudChange.LEGACY) -> current.copy(dirty = false, syncChanges = current.syncChanges and CloudChange.LEGACY.inv())
                else -> current
            }
            conversations.update(
                merge(base, detail.meta).copy(
                    placeholder = false,
                    bodyVersion = detail.meta.version,
                    bodyFingerprint = fingerprint,
                    contentRev = detail.meta.contentRev ?: current.contentRev,
                    remoteContentRev = detail.meta.contentRev ?: current.remoteContentRev,
                    messageCount = reconciled.size,
                    visibleInList = reconciled.isNotEmpty(),
                    lastMessagePreview = reconciled.lastOrNull()?.rawText?.take(60),
                ),
            )
            HistoryLoad.UPDATED
        }
    }

    private suspend fun doSync(session: SyncSession): Boolean {
        val cursor = settingsStore.syncCursorIso()
        val hasLocalPending = transaction(session.identity) {
            conversations.getDeleted().isNotEmpty() || conversations.getDirty().isNotEmpty()
        }
        val requestEtag = if (hasLocalPending) "" else (settingsStore.syncListEtag() ?: "")
        // The push fast path returns an empty list. Only the pull-only response is a complete list.
        val pull = pull(session, cursor, requestEtag) ?: return false
        if (pull.unchanged) {
            settingsStore.recordSync(pull.cursor, pull.listEtag) { identity.value == session.identity }
            checkCurrent(session.identity)
            return true
        }
        var deferred = false
        val missing = transaction(session.identity) {
            for ((id, meta) in pull.rows) {
                val local = conversations.officialById(id)
                if (local == null) {
                    conversations.insert(
                        ConversationEntity(
                            sessionId = id, title = meta.title, model = meta.model,
                            createdAt = meta.createdAt, updatedAt = meta.version,
                            pinned = meta.pinned ?: false, visibleInList = true, placeholder = true,
                            remoteVersion = meta.version, thinking = meta.thinking,
                            remoteContentRev = meta.contentRev,
                        ),
                    )
                } else if (local.deletedAt == null &&
                    (local.remoteVersion == null || meta.version > local.remoteVersion ||
                        (meta.thinking?.updatedAt ?: 0) > (local.thinking?.updatedAt ?: 0) ||
                        (meta.contentRev != null && local.remoteContentRev != meta.contentRev))
                ) {
                    val updated = if (local.hasBodyChanges) {
                        local.copy(
                            thinking = newerThinking(local, meta),
                            remoteVersion = meta.version,
                            remoteContentRev = meta.contentRev ?: local.remoteContentRev,
                        )
                    } else {
                        merge(local, meta)
                    }
                    if (updated != local) {
                        if (hasActiveStream(id)) {
                            deferred = true
                            continue
                        }
                        conversations.update(updated)
                    }
                }
            }
            val (active, absent) = conversations.getConfirmed()
                .filter { it.sessionId !in pull.rows }
                .partition { hasActiveStream(it.sessionId) }
            if (active.isNotEmpty()) deferred = true
            absent
        }

        for (row in missing) {
            // A missing/unreadable list file can look like a valid empty list. Verify absence of the body separately.
            if (syncApi.fetchConversation(session.jwt, SyncMapper.conversationIdOf(row.sessionId)) != CloudConversationDetail.Missing) {
                return false
            }
        }
        for (row in missing) {
            val removed = transaction(session.identity) {
                val current = conversations.officialById(row.sessionId)
                if (current?.localRevision != row.localRevision || current.remoteVersion != row.remoteVersion ||
                    current.deletedAt != null || current.syncChanges != 0 || hasActiveStream(row.sessionId)
                ) return@transaction false
                messages.deleteBySession(row.sessionId)
                database.contextCheckpointDao().deleteBySession(row.sessionId)
                database.contextCheckpointDao().deleteUsageBySession(row.sessionId)
                conversations.deleteById(row.sessionId)
                true
            }
            if (removed) wireHistoryStore?.deleteSession(row.sessionId)
            else deferred = true
        }

        val deleted = transaction(session.identity) {
            conversations.getDeleted().filter { SyncMapper.validConversationId(SyncMapper.conversationIdOf(it.sessionId)) }
        }
        for (batch in deleted.chunked(100)) {
            if (!syncApi.deleteConversations(session.jwt, batch.map { SyncMapper.conversationIdOf(it.sessionId) })) return false
            transaction(session.identity) { batch.forEach { conversations.purge(it.sessionId, it.localRevision) } }
        }

        var valid = true
        var pushedChanges = deleted.isNotEmpty()
        val dirty = transaction(session.identity) { conversations.getDirty().map { it.sessionId } }
        for (id in dirty) {
            val remote = pull.rows[id]
            val row = transaction(session.identity) {
                conversations.officialById(id)?.takeIf { it.deletedAt == null && it.syncChanges != 0 && !hasActiveStream(id) }
            } ?: continue
            if (!SyncMapper.validConversationId(SyncMapper.conversationIdOf(id))) continue
            val body = if (remote == null || row.hasBodyChanges) transaction(session.identity) {
                if (!matches(row) || row.placeholder) return@transaction null
                JsonArray(messages.getAllBySession(id, true).map(SyncMapper::messageToJson))
            } ?: continue else null
            if (body?.isEmpty() == true) continue

            if (remote == null) {
                if (row.remoteVersion != null || syncApi.fetchConversation(session.jwt, SyncMapper.conversationIdOf(id)) != CloudConversationDetail.Missing) continue
            } else if (body != null) {
                val detail = fetch(session, id)?.let { parseDetail(id, it) } ?: continue
                if (detail.meta.raw != remote.raw) continue
                val remoteFingerprint = fingerprint(detail.messages)
                if (row.bodyVersion != remote.version || row.bodyFingerprint != remoteFingerprint || row.changed(CloudChange.LEGACY)) {
                    // An exact match can confirm a previous write after process death. Otherwise preserve both copies.
                    if (detail.messages == body &&
                        outgoingMeta(row, remote, remote.version).withoutVersion() == remote.raw.withoutVersion()
                    ) {
                        confirm(session.identity, row, remote, remoteFingerprint)
                    } else if (row.bodyVersion == remote.version && row.bodyFingerprint != remoteFingerprint) {
                        transaction(session.identity) {
                            if (matches(row)) {
                                val current = conversations.officialById(id) ?: return@transaction
                                conversations.update(current.copy(bodyVersion = null, bodyFingerprint = null))
                            }
                        }
                    }
                    continue
                }
            }
            val now = System.currentTimeMillis()
            val thinkingOnly = body == null && row.syncChanges == CloudChange.THINKING
            val baseRev = if (body == null) remote?.contentRev ?: row.remoteContentRev
                else row.contentRev ?: if (remote == null && row.remoteVersion == null) "" else null
            // With base_content_rev, server checks body hash CAS directly (allows same-second updates).
            val version = if (thinkingOnly) remote?.version ?: row.updatedAt else if (baseRev != null) maxOf(row.updatedAt, now)
                else if (remote == null) row.updatedAt else (remote.version / 1_000 + 1) * 1_000
            if (!thinkingOnly && baseRev == null && version > now) continue
            val metadata = outgoingMeta(row, remote, version)
            if (!transaction(session.identity) { matches(row) }) continue
            val convId = SyncMapper.conversationIdOf(id)
            val sent = syncApi.fullSync(session.jwt, payload(cursor, JsonArray(listOf(buildJsonObject {
                put("metadata", metadata)
                put("messages", body ?: JsonArray(emptyList()))
                if (thinkingOnly) put("thinking_only", true)
                else if (baseRev != null) put("base_content_rev", baseRev)
            }))))
            if (sent?.get("success") != JsonPrimitive(true)) {
                valid = false
                continue
            }
            val itemResult = (sent["sync_results"] as? JsonObject)?.get(convId) as? JsonObject
            val itemStatus = itemResult?.string("status")
            val itemRev = itemResult?.string("content_rev")
            when (itemStatus) {
                "ok", "unchanged_same_body" -> {
                    val parsedMeta = parseMetadata(metadata)?.copy(contentRev = itemRev ?: remote?.contentRev ?: row.contentRev)
                    val verified = if (body != null) fingerprint(body)
                        else row.bodyFingerprint.takeIf { !row.needsCloudBody && (itemRev == null || itemRev == row.contentRev) }
                    if (parsedMeta != null) confirm(session.identity, row, parsedMeta, verified)
                    if (itemStatus == "ok") pushedChanges = true
                }
                "deleted" -> {
                    purgeDeletedFromServer(session.identity, id)
                    pushedChanges = true
                }
                "conflict" -> valid = false
                else -> {
                    Logger.w("SyncEngine", "doSync rejected conv=$convId status=${itemStatus ?: "missing_sync_results"}")
                    valid = false
                }
            }
        }

        if (valid) {
            val nextEtag = if (pushedChanges || deferred) null else pull.listEtag
            settingsStore.recordSync(pull.cursor, nextEtag) { identity.value == session.identity }
        }
        checkCurrent(session.identity)
        return valid
    }

    private suspend fun hasActiveStream(id: String): Boolean = isActive(id) || streamTasks.hasOfficialTask(id)

    private suspend fun matches(row: ConversationEntity): Boolean {
        val current = conversations.officialById(row.sessionId) ?: return false
        return current.deletedAt == null && current.localRevision == row.localRevision &&
            current.remoteVersion == row.remoteVersion && current.bodyVersion == row.bodyVersion && !hasActiveStream(row.sessionId)
    }

    private suspend fun confirm(
        identity: HistoryIdentity,
        sent: ConversationEntity,
        meta: RemoteMeta,
        verifiedFingerprint: String?,
        allowDuringStream: Boolean = false,
    ) {
        transaction(identity) {
            val current = conversations.officialById(sent.sessionId) ?: return@transaction
            if (current.deletedAt != null || current.remoteVersion != sent.remoteVersion || current.bodyVersion != sent.bodyVersion) return@transaction
            val unchanged = current.localRevision == sent.localRevision && (allowDuringStream || !hasActiveStream(sent.sessionId))
            val row = if (unchanged) {
                merge(current.copy(syncChanges = 0, dirty = false), meta).copy(updatedAt = maxOf(current.updatedAt, meta.version))
            } else current.copy(remoteVersion = meta.version, remoteContentRev = meta.contentRev ?: current.remoteContentRev)
            conversations.update(row.copy(
                bodyVersion = if (verifiedFingerprint != null) meta.version else current.bodyVersion,
                bodyFingerprint = verifiedFingerprint ?: current.bodyFingerprint,
                contentRev = if (verifiedFingerprint != null && meta.contentRev != null) meta.contentRev else current.contentRev,
                remoteContentRev = meta.contentRev ?: current.remoteContentRev,
            ))
        }
    }

    private fun newerThinking(local: ConversationEntity, cloud: RemoteMeta): ConversationThinking? =
        cloud.thinking?.takeIf { it.updatedAt >= (local.thinking?.updatedAt ?: 0) } ?: local.thinking

    private fun merge(local: ConversationEntity, cloud: RemoteMeta): ConversationEntity =
        local.copy(
            thinking = newerThinking(local, cloud),
            title = if (local.changed(CloudChange.TITLE or CloudChange.LEGACY)) local.title else cloud.title,
            model = if (local.changed(CloudChange.MODEL or CloudChange.LEGACY)) local.model else cloud.model,
            pinned = if (local.changed(CloudChange.PIN or CloudChange.LEGACY)) local.pinned else
                cloud.pinned ?: (local.pinned && (local.remoteVersion == null || local.remoteVersion == cloud.version)),
            updatedAt = if (local.syncChanges != 0) local.updatedAt else cloud.version,
            remoteVersion = cloud.version,
            remoteContentRev = cloud.contentRev ?: local.remoteContentRev,
        )

    private fun outgoingMeta(row: ConversationEntity, remote: RemoteMeta?, version: Long): JsonObject =
        if (remote == null) SyncMapper.conversationMetadata(row.copy(updatedAt = version))
        else buildJsonObject {
            remote.raw.forEach { (key, value) -> put(key, value) }
            newerThinking(row, remote)?.let { put("thinking", SyncMapper.thinkingJson(it)) }
            put("updated_at", SyncMapper.formatIso(version))
            if (row.changed(CloudChange.TITLE) || row.changed(CloudChange.LEGACY)) put("title", row.title)
            if (row.changed(CloudChange.MODEL) || row.changed(CloudChange.LEGACY)) put("model", row.model ?: "auto")
            if (row.changed(CloudChange.PIN) || row.changed(CloudChange.LEGACY) && row.pinned != (remote.pinned ?: false)) {
                put("pinned", row.pinned)
            }
        }

    private fun fingerprint(body: JsonArray): String =
        MessageDigest.getInstance("SHA-256").digest(body.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun ConversationEntity.changed(flag: Int): Boolean = syncChanges and flag != 0
    private fun JsonObject.withoutVersion(): Map<String, kotlinx.serialization.json.JsonElement> = filterKeys { it != "updated_at" }

    private suspend fun fetch(session: SyncSession, id: String): JsonObject? =
        (syncApi.fetchConversation(session.jwt, SyncMapper.conversationIdOf(id)) as? CloudConversationDetail.Found)?.conversation

    private fun parseDetail(id: String, value: JsonObject): Detail? {
        val rawMeta = (value["metadata"] as? JsonObject)?.let(::parseMetadata)?.takeIf { it.id == id } ?: return null
        val topRev = value.string("content_rev") ?: rawMeta.contentRev
        val body = value["messages"] as? JsonArray ?: return null
        if (body.isEmpty() || body.any { it !is JsonObject || it.string("role").isNullOrBlank() || "content" !in it }) return null
        return Detail(rawMeta.copy(contentRev = topRev), body)
    }

    private suspend fun pull(session: SyncSession, cursor: String, listEtag: String): Pull? {
        val result = syncApi.fullSync(session.jwt, payload(cursor, JsonArray(emptyList()), listEtag)) ?: return null
        if (result["success"] != JsonPrimitive(true) || result["has_more"] != JsonPrimitive(false) ||
            (result["updated_content"] as? JsonArray)?.isEmpty() != true
        ) return null
        val timestamp = result.string("new_sync_timestamp")?.takeIf { SyncMapper.parseIso(it) > 0 } ?: return null
        val returnedEtag = result.string("list_etag")?.takeIf { it.isNotBlank() }
        if (result["unchanged"] == JsonPrimitive(true)) {
            if (listEtag.isEmpty()) return null
            return Pull(emptyMap(), timestamp, listEtag, unchanged = true)
        }
        val array = result["full_metadata_list"] as? JsonArray ?: return null
        val rows = LinkedHashMap<String, RemoteMeta>()
        for (item in array) {
            val meta = (item as? JsonObject)?.let(::parseMetadata) ?: return null
            if (rows.put(meta.id, meta) != null) return null
        }
        return Pull(rows, timestamp, returnedEtag, unchanged = false)
    }

    private fun parseMetadata(raw: JsonObject): RemoteMeta? {
        val id = raw.string("id")?.takeIf(SyncMapper::validConversationId) ?: return null
        val version = SyncMapper.parseIso(raw.string("updated_at")).takeIf { it > 0 } ?: return null
        val title = raw.string("title") ?: return null
        val model = raw.string("model")
        if (model == null && raw["model"] != null && raw["model"] != kotlinx.serialization.json.JsonNull) return null
        val pinned = raw["pinned"]?.let { (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.booleanOrNull ?: return null }
        val created = SyncMapper.parseIso(raw.string("time")).takeIf { it > 0 } ?: version
        val contentRev = raw.string("content_rev")
        return RemoteMeta(SyncMapper.sessionIdOf(id), title, model, pinned, version, created, raw, contentRev)
    }

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun payload(cursor: String, dirty: JsonArray, listEtag: String? = null): JsonObject = buildJsonObject {
        put("action", "full_sync")
        put("last_sync_timestamp", cursor)
        put("dirty_conversations", dirty)
        if (listEtag != null && dirty.isEmpty()) put("list_etag", listEtag)
    }

    private data class RemoteMeta(
        val id: String, val title: String, val model: String?, val pinned: Boolean?,
        val version: Long, val createdAt: Long, val raw: JsonObject, val contentRev: String? = null,
    ) {
        val thinking = (raw["thinking"] as? JsonObject)?.let { value ->
            val on = (value["enabled"] as? JsonPrimitive)?.booleanOrNull ?: return@let null
            val stamp = (value["updated_at"] as? JsonPrimitive)?.longOrNull ?: return@let null
            ConversationThinking(on, (value["effort"] as? JsonPrimitive)?.takeIf { it.isString }?.content, stamp)
        }
    }
    private data class Detail(val meta: RemoteMeta, val messages: JsonArray)
    private data class Pull(
        val rows: Map<String, RemoteMeta>,
        val cursor: String,
        val listEtag: String?,
        val unchanged: Boolean = false,
    )

}
