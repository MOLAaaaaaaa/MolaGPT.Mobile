package com.molagpt.app.core.network

import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.StreamEvent
import com.molagpt.app.core.model.TitleRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObject

/**
 * 服务端聊天能力抽象。唯一实现 [MolaGptChatService]：对接真实 MolaGPT SSE/HTTP。
 *
 * 会话/历史等本地能力不在此处——见 :core:storage 的 SessionRepository。
 * regenerate/edit/continue 由 ChatRepository 编排「改本地消息 → 重新 sendMessage」表达。
 */
interface ChatService {
    /** 发起流式对话。SSE 原始数据在实现内部解析，对外只产出 [StreamEvent]。 */
    fun sendMessage(request: ChatRequest): Flow<StreamEvent>

    /** 用户停止生成（真实：POST stop_stream.php）。 */
    suspend fun stopGeneration(streamSessionId: String)

    /** 协议 v2：带 stop_cursor 的显式停止（POST stream_runs.php action=stop）。 */
    suspend fun stopRun(runId: String, stopCursor: Long? = null): StreamStopResult? {
        stopGeneration(runId)
        return null
    }

    /** 协议 v2：列出当前账号的服务端 Run（POST stream_runs.php action=list）。 */
    suspend fun listStreamRuns(conversationIds: List<String>? = null): List<ServerStreamRun>? = null

    /** 协议 v2：按字节游标拉取 Run 日志片段（POST stream_runs.php action=log）。 */
    suspend fun fetchStreamLog(runId: String, from: Long = 0L, includeSeed: Boolean = false): StreamLogResult? = null

    /** 协议 v2：完整分页拉取 Run 日志（从 0 到有效终点/stop_cursor）。 */
    suspend fun fetchFullStreamLog(runId: String, includeSeed: Boolean = false): Pair<String, StreamLogResult>? = null

    /** 协议 v2：读取 Run 的跨端补建种子（POST stream_runs.php action=seed）。 */
    suspend fun fetchStreamSeed(runId: String): JsonObject? = null

    /** 协议 v2：按字节游标续接进行中的 Run（POST stream_runs.php action=attach）。 */
    fun attachStream(runId: String, fromCursor: Long = 0L): Flow<StreamEvent> = emptyFlow()

    /** 协议 v2：认领 / 续租 / 释放落库租约（POST stream_runs.php action=claim）。 */
    suspend fun claimStreamRun(runId: String, release: Boolean = false): StreamClaimResult? = null

    /** 协议 v2：确认终态正文已写入云端（POST stream_runs.php action=ack）。 */
    suspend fun ackStreamRun(runId: String): Boolean = false

    /** 协议 v2：将服务端原始 SSE 日志重放为结构化事件。 */
    fun replayRawSse(rawSse: String, stopped: Boolean = false, runStatus: String? = null): List<StreamEvent> = emptyList()

    /** 上传文件到 MolaGPT 服务。 */
    suspend fun uploadFile(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String,
    ): FileInfo

    /** 拉取会话已上传文件列表。 */
    suspend fun fetchFiles(conversationId: String): List<FileInfo>

    /**
     * 生成会话标题。按 [TitleRequest.providerKind] 分派：
     * MolaGPT 走 generateTitle.php；BYOK 走用户自己的 provider（见 [ByokChatService.generateTitle]）。
     */
    suspend fun generateTitle(request: TitleRequest): String
}

/** 跨端对齐的协议 v2 流恢复/停止/租约策略常量。 */
object StreamRunPolicy {
    const val LEASE_RENEW_MS = 15_000L
    const val BACKOFF_MIN_MS = 1_000L
    const val BACKOFF_MAX_MS = 15_000L
    const val BACKOFF_MAX_SHIFT = 4
    const val CLAIM_MAX_ATTEMPTS = 6
    const val CLAIM_RETRY_MIN_SEC = 1
    const val CLAIM_RETRY_MAX_SEC = 3
    const val MAX_MISSING_PROBES = 3
    const val MAX_LOG_PAGES = 16
    const val ATTACH_MAX_ATTEMPTS = 12
    const val USER_SEED_DEDUP_WINDOW_MS = 2_000L

    fun exponentialBackoffMs(attempt: Int): Long =
        minOf(BACKOFF_MAX_MS, BACKOFF_MIN_MS shl minOf(attempt.coerceAtLeast(0), BACKOFF_MAX_SHIFT))
}

data class ServerStreamRun(
    val runId: String,
    val conversationId: String?,
    val status: String,
    val endReason: String,
    val stopRequested: Boolean,
    val stopCursor: Long?,
    val hasSeed: Boolean,
    val startedAt: Long,
    val updatedAt: Long,
    val endedAt: Long?,
    val bytes: Long,
    val model: String?,
    val acked: Boolean,
    val protocol: Int,
    val privacy: Boolean,
    val claimMine: Boolean,
    val claimFree: Boolean,
)

data class StreamStopResult(
    val status: String,
    val accepted: Boolean,
    val preRegistered: Boolean,
    val stopCursor: Long?,
    val endReason: String,
)

data class StreamClaimResult(
    val granted: Boolean,
    val acked: Boolean,
    val status: String,
    val retryInSeconds: Int,
    val notFound: Boolean = false,
)

data class StreamLogResult(
    val status: String,
    val endReason: String,
    val cursor: Long,
    val size: Long,
    val data: String,
    val stopCursor: Long?,
    val truncated: Boolean,
    val seed: JsonObject?,
    val notFound: Boolean = false,
)
