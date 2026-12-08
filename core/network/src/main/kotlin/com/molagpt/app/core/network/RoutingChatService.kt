package com.molagpt.app.core.network

import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.StreamEvent
import com.molagpt.app.core.model.TitleRequest
import kotlinx.coroutines.flow.Flow

class RoutingChatService(
    private val molaGpt: ChatService,
    private val byok: ByokChatService,
) : ChatService {
    override fun sendMessage(request: ChatRequest): Flow<StreamEvent> =
        if (request.providerKind == ProviderKind.BYOK) {
            byok.sendMessage(request)
        } else {
            molaGpt.sendMessage(request)
        }

    override suspend fun stopGeneration(streamSessionId: String) {
        molaGpt.stopGeneration(streamSessionId)
        byok.stopGeneration(streamSessionId)
    }

    override suspend fun stopRun(runId: String, stopCursor: Long?): StreamStopResult? =
        molaGpt.stopRun(runId, stopCursor)

    override suspend fun listStreamRuns(conversationIds: List<String>?): List<ServerStreamRun>? =
        molaGpt.listStreamRuns(conversationIds)

    override suspend fun fetchStreamLog(runId: String, from: Long, includeSeed: Boolean): StreamLogResult? =
        molaGpt.fetchStreamLog(runId, from, includeSeed)

    override suspend fun fetchFullStreamLog(runId: String, includeSeed: Boolean): Pair<String, StreamLogResult>? =
        molaGpt.fetchFullStreamLog(runId, includeSeed)

    override suspend fun fetchStreamSeed(runId: String): kotlinx.serialization.json.JsonObject? =
        molaGpt.fetchStreamSeed(runId)

    override fun attachStream(runId: String, fromCursor: Long): Flow<StreamEvent> =
        molaGpt.attachStream(runId, fromCursor)

    override suspend fun claimStreamRun(runId: String, release: Boolean): StreamClaimResult? =
        molaGpt.claimStreamRun(runId, release)

    override suspend fun ackStreamRun(runId: String): Boolean =
        molaGpt.ackStreamRun(runId)

    override fun replayRawSse(rawSse: String, stopped: Boolean, runStatus: String?): List<StreamEvent> =
        molaGpt.replayRawSse(rawSse, stopped, runStatus)

    override suspend fun uploadFile(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String,
    ): FileInfo = molaGpt.uploadFile(bytes, fileName, mimeType, conversationId)

    override suspend fun fetchFiles(conversationId: String): List<FileInfo> =
        molaGpt.fetchFiles(conversationId)

    override suspend fun generateTitle(request: TitleRequest): String =
        if (request.providerKind == ProviderKind.BYOK) {
            byok.generateTitle(request)
        } else {
            molaGpt.generateTitle(request)
        }
}
