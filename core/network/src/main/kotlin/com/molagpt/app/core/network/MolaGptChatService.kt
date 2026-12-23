package com.molagpt.app.core.network

import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.Ids
import com.molagpt.app.core.model.StreamEvent
import com.molagpt.app.core.model.TitleRequest
import com.molagpt.app.core.model.UploadStatus
import com.molagpt.app.core.network.dto.ChatRequestBody
import com.molagpt.app.core.network.dto.WireEnabledTools
import com.molagpt.app.core.network.sse.sseFlow
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.molagpt.app.core.model.UserQuestionAnswer
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import com.molagpt.app.core.network.sse.SsePayload
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 真实 MolaGPT 服务实现（阶段 4）。
 * - 对话使用 [ShortTokenManager.freshToken] 获取短 token；附件上传使用账号令牌。
 * - SSE 流式：用共享 OkHttpClient 直接读 BufferedSource 逐行（最稳定）；解析止于本层只产 [StreamEvent]。
 * - stop / title：Ktor JSON。
 */
class MolaGptChatService(
    private val http: MolaHttp,
    private val registry: ModelRegistry,
    private val shortTokenManager: ShortTokenManager,
    private val dispatchers: DispatcherProvider,
    private val accountTokenProvider: () -> String?,
    private val streamHttpClient: okhttp3.OkHttpClient = http.accountOkHttp,
    private val endpointResolver: (String) -> String = MolaEndpoints::absolute,
    private val ambiguousRecheckDelayMs: Long = AMBIGUOUS_RECHECK_DELAY_MS,
    private val freshShortToken: suspend () -> String = shortTokenManager::freshToken,
    private val clientIdProvider: () -> String? = { null },
) : ChatService {
    private val streamClient = streamHttpClient.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    override fun sendMessage(request: ChatRequest): Flow<StreamEvent> = flow {
        val jwt = freshShortToken()
        var apiUrl = registry.apiUrlFor(request.modelId)
        var body = buildBody(request)
        if (isAutoRouteEndpoint(apiUrl, request.modelId)) {
            emit(StreamEvent.Pending("正在选择模型", "MolaGPT Routes", routes = true))
            val route = resolveAutoRoute(apiUrl, body, jwt)
            body = applyAutoRoute(body, route)
            apiUrl = route.apiUrl
            emit(StreamEvent.Pending("已选择模型", route.displayName ?: route.modelName, routes = true))
        }
        val url = endpointResolver(apiUrl)
        val bodyJson = http.json.encodeToString(ChatRequestBody.serializer(), body)
        val lastMessage = body.messages.lastOrNull()
        val lastPreview = lastMessage?.content?.let { content ->
            ((content as? JsonPrimitive)?.contentOrNull ?: content.toString())
                .replace('\n', ' ')
                .take(80)
        }
        Logger.d(
            "MolaChat",
            "POST $url model=${body.model} messages=${body.messages.size} " +
                "lastRole=${lastMessage?.role} lastPreview=$lastPreview",
        )
        emit(StreamEvent.Dispatched)
        val httpReq = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $jwt")
            .header("Idempotency-Key", request.streamSessionId)
            .header("Accept", "text/event-stream")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .build()
        val parser = StreamParser(http.json, serverTurn = true)
        val v2 = V2StreamState(body.sessionId)
        try {
            val finished = collectSseRequest(httpReq, "对话请求", parser, v2 = v2, expectV2Frames = true)
            if (!finished) {
                val attached = attachUntilEnd(body.sessionId, parser, v2)
                if (!attached) throw IOException("流式连接提前结束")
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: MolaAuthExpiredException) {
            emit(StreamEvent.Failed("登录状态已失效，请重新登录。", "auth_expired", "sign_in"))
        } catch (e: MolaChatRejectedException) {
            val attached = e.failure.type == "request_already_accepted" &&
                attachUntilEnd(body.sessionId, parser, v2, maxAttempts = StreamRunPolicy.ATTACH_MAX_ATTEMPTS)
            if (!attached) emit(e.failure)
        } catch (e: MolaAmbiguousResponseException) {
            if (currentCoroutineContext().isActive) {
                val restored = recoverAmbiguousRunV2(body.sessionId, parser, v2)
                if (!restored) emit(e.failure)
            }
        } catch (e: IOException) {
            if (currentCoroutineContext().isActive) {
                val restored = attachUntilEnd(body.sessionId, parser, v2)
                if (!restored) emit(StreamEvent.Failed("网络中断，回答没有完成。", "interrupted", "retry"))
            }
        } catch (e: Exception) {
            // 用户停止会导致连接被取消并抛 IOException——此时协程已不活跃，安静收尾。
            if (currentCoroutineContext().isActive) {
                Logger.w("MolaChat", "stream error", e)
                emit(StreamEvent.Failed("服务暂时不可用，请稍后重试。", "server_error", "retry"))
            }
        } finally {
            _questions.update { it - body.sessionId }
        }
    }.catch { error ->
        val failure = when (error) {
            is MolaChatRejectedException -> error.failure
            is MolaAuthExpiredException -> StreamEvent.Failed("登录状态已失效，请重新登录。", "auth_expired", "sign_in")
            is IOException -> StreamEvent.Failed("无法连接服务，请检查网络后重试。", "network", "retry")
            is MolaApiException -> StreamEvent.Failed("服务暂时不可用，请稍后重试。", "server_error", "retry")
            else -> throw error
        }
        emit(failure)
    }.flowOn(dispatchers.io)

    private val _questions = MutableStateFlow<Map<String, UserQuestionSnapshot>>(emptyMap())
    val questions = _questions.asStateFlow()

    suspend fun answerQuestion(runId: String, snapshot: UserQuestionSnapshot, answers: List<UserQuestionAnswer>): Boolean =
        withContext(dispatchers.io) {
            val p = snapshot.pendingQuestion
            val payload = DesktopUserQuestions.answerArgs(p.conversationId, p.requestId, answers)
            val (code, response) = postStreamRuns("answer_question", buildJsonObject {
                put("action", "answer_question")
                put("run_id", runId)
                payload.forEach { (name, value) -> put(name, value) }
            })
                ?: return@withContext false
            val accepted = code == 409 || (response != null && DesktopUserQuestions.isAnswerAccepted(response, p.requestId))
            if (accepted) _questions.update { if (it[runId]?.pendingQuestion?.requestId == p.requestId) it - runId else it }
            accepted
        }

    override suspend fun stopGeneration(streamSessionId: String) {
        stopRun(streamSessionId, null)
    }

    private suspend fun postStreamRuns(action: String, payload: JsonObject): Pair<Int, JsonObject?>? {
        val jwt = streamRunsJwt() ?: return null
        val req = Request.Builder()
            .url(endpointResolver(MolaEndpoints.STREAM_RUNS))
            .header("Authorization", "Bearer $jwt")
            .post(http.json.encodeToString(JsonObject.serializer(), payload).toRequestBody(JSON_MEDIA))
            .build()
        return try {
            streamHttpClient.newCall(req).useCancellable { resp ->
                val code = resp.code
                if (code == 401) {
                    Logger.w("MolaChat", "stream_runs action=$action unauthorized (401)")
                    return@useCancellable code to null
                }
                if (code == 404) return@useCancellable code to null
                if (!resp.isSuccessful) {
                    Logger.w("MolaChat", "stream_runs action=$action HTTP $code")
                    return@useCancellable code to null
                }
                val root = http.json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                code to root
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Logger.w("MolaChat", "stream_runs action=$action failed: ${e.message}", e)
            null
        }
    }

    override suspend fun stopRun(runId: String, stopCursor: Long?): StreamStopResult? = withContext(dispatchers.io) {
        val payload = buildJsonObject {
            put("action", "stop")
            put("run_id", runId)
            if (stopCursor != null && stopCursor >= 0L) put("stop_cursor", stopCursor)
        }
        val (_, root) = postStreamRuns("stop", payload) ?: return@withContext null
        if (root == null || root["success"] != JsonPrimitive(true)) return@withContext null
        StreamStopResult(
            status = root["status"]?.jsonPrimitive?.contentOrNull ?: "stopping",
            accepted = root["accepted"]?.jsonPrimitive?.booleanOrNull == true,
            preRegistered = root["pre_registered"]?.jsonPrimitive?.booleanOrNull == true,
            stopCursor = root["stop_cursor"]?.jsonPrimitive?.longOrNull,
            endReason = root["end_reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    override suspend fun listStreamRuns(conversationIds: List<String>?): List<ServerStreamRun>? = withContext(dispatchers.io) {
        val payload = buildJsonObject {
            put("action", "list")
            clientIdProvider()?.takeIf { it.isNotBlank() }?.let { put("client_id", it) }
            if (!conversationIds.isNullOrEmpty()) {
                putJsonArray("conversation_ids") { conversationIds.forEach { add(it) } }
            }
        }
        val (_, root) = postStreamRuns("list", payload) ?: return@withContext null
        if (root == null || root["success"] != JsonPrimitive(true)) return@withContext null
        val runs = root["runs"] as? JsonArray ?: return@withContext emptyList()
        runs.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val runId = item["run_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ServerStreamRun(
                runId = runId,
                conversationId = item["conversation_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                status = item["status"]?.jsonPrimitive?.contentOrNull ?: "unknown",
                endReason = item["end_reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                stopRequested = item["stop_requested"]?.jsonPrimitive?.booleanOrNull == true,
                stopCursor = item["stop_cursor"]?.jsonPrimitive?.longOrNull,
                hasSeed = item["has_seed"]?.jsonPrimitive?.booleanOrNull == true,
                startedAt = item["started_at"]?.jsonPrimitive?.longOrNull ?: 0L,
                updatedAt = item["updated_at"]?.jsonPrimitive?.longOrNull ?: 0L,
                endedAt = item["ended_at"]?.jsonPrimitive?.longOrNull,
                bytes = item["bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                model = item["model"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
                acked = item["acked"]?.jsonPrimitive?.booleanOrNull == true,
                protocol = item["protocol"]?.jsonPrimitive?.intOrNull ?: 1,
                privacy = item["privacy"]?.jsonPrimitive?.booleanOrNull == true,
                claimMine = item["claim_mine"]?.jsonPrimitive?.booleanOrNull == true,
                claimFree = item["claim_free"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
    }

    override suspend fun fetchStreamLog(runId: String, from: Long, includeSeed: Boolean): StreamLogResult? = withContext(dispatchers.io) {
        val payload = buildJsonObject {
            put("action", "log")
            put("run_id", runId)
            put("from", from.coerceAtLeast(0L))
            if (includeSeed) put("include_seed", true)
        }
        val (code, root) = postStreamRuns("log", payload) ?: return@withContext null
        if (code == 404) {
            return@withContext StreamLogResult("missing", "", 0L, 0L, "", null, false, null, notFound = true)
        }
        if (root == null || root["success"] != JsonPrimitive(true)) return@withContext null
        StreamLogResult(
            status = root["status"]?.jsonPrimitive?.contentOrNull ?: "unknown",
            endReason = root["end_reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            cursor = root["cursor"]?.jsonPrimitive?.longOrNull ?: 0L,
            size = root["size"]?.jsonPrimitive?.longOrNull ?: 0L,
            data = root["data"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            stopCursor = root["stop_cursor"]?.jsonPrimitive?.longOrNull,
            truncated = root["truncated"]?.jsonPrimitive?.booleanOrNull == true,
            seed = root["seed"] as? JsonObject,
        )
    }

    override suspend fun fetchFullStreamLog(runId: String, includeSeed: Boolean): Pair<String, StreamLogResult>? {
        val buffer = StringBuilder()
        var from = 0L
        var last: StreamLogResult? = null
        repeat(StreamRunPolicy.MAX_LOG_PAGES) { page ->
            val resp = fetchStreamLog(runId, from, includeSeed && page == 0) ?: return null
            last = resp
            if (resp.notFound) return "" to resp
            if (resp.data.isNotEmpty()) buffer.append(resp.data)
            if (resp.cursor <= from || resp.cursor >= resp.size) return buffer.toString() to resp
            from = resp.cursor
        }
        return last?.let { buffer.toString() to it }
    }

    override suspend fun fetchStreamSeed(runId: String): JsonObject? = withContext(dispatchers.io) {
        val payload = buildJsonObject {
            put("action", "seed")
            put("run_id", runId)
        }
        val (_, root) = postStreamRuns("seed", payload) ?: return@withContext null
        root?.get("seed") as? JsonObject
    }

    override fun attachStream(runId: String, fromCursor: Long): Flow<StreamEvent> = flow {
        val parser = StreamParser(http.json, serverTurn = true)
        val v2 = V2StreamState(runId, confirmedCursor = fromCursor.coerceAtLeast(0L), sawV2Frames = true)
        try {
            val ok = attachUntilEnd(runId, parser, v2)
            if (!ok && currentCoroutineContext().isActive) {
                emit(StreamEvent.Failed("网络中断，回答没有完成。", "interrupted", "retry"))
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: MolaAuthExpiredException) {
            emit(StreamEvent.Failed("登录状态已失效，请重新登录。", "auth_expired", "sign_in"))
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) {
                Logger.w("MolaChat", "attachStream error run=$runId", e)
                emit(StreamEvent.Failed("网络中断，回答没有完成。", "interrupted", "retry"))
            }
        } finally {
            _questions.update { it - runId }
        }
    }.flowOn(dispatchers.io)

    override suspend fun claimStreamRun(runId: String, release: Boolean): StreamClaimResult? = withContext(dispatchers.io) {
        val cid = clientIdProvider()?.takeIf { it.isNotBlank() } ?: run {
            Logger.w("MolaChat", "claimStreamRun skipped: missing client_id run=$runId")
            return@withContext null
        }
        val payload = buildJsonObject {
            put("action", "claim")
            put("run_id", runId)
            put("client_id", cid)
            if (release) put("release", true)
        }
        val (code, root) = postStreamRuns("claim", payload) ?: return@withContext null
        if (code == 404) {
            return@withContext StreamClaimResult(granted = true, acked = false, status = "missing", retryInSeconds = 0, notFound = true)
        }
        if (root == null || root["success"] != JsonPrimitive(true)) return@withContext null
        StreamClaimResult(
            granted = root["granted"]?.jsonPrimitive?.booleanOrNull == true,
            acked = root["acked"]?.jsonPrimitive?.booleanOrNull == true,
            status = root["status"]?.jsonPrimitive?.contentOrNull ?: "unknown",
            retryInSeconds = root["retry_in"]?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    override suspend fun ackStreamRun(runId: String): Boolean = withContext(dispatchers.io) {
        val payload = buildJsonObject {
            put("action", "ack")
            put("run_id", runId)
        }
        val (_, root) = postStreamRuns("ack", payload) ?: return@withContext false
        root?.get("acked")?.jsonPrimitive?.booleanOrNull == true
    }

    override fun replayRawSse(rawSse: String, stopped: Boolean, runStatus: String?): List<StreamEvent> {
        val cleaned = if (stopped) sanitizeStoppedRawSse(rawSse) else rawSse
        val parser = StreamParser(http.json, serverTurn = true)
        val out = ArrayList<StreamEvent>()
        val lines = cleaned.lineSequence().iterator()
        var sawFinish = false
        var sawFailed = false
        val data = StringBuilder()
        var eventName: String? = null
        var dataLines = 0

        fun dispatchFrame() {
            if (dataLines == 0) return
            val payload = SsePayload(eventName, data.toString(), dataLines)
            data.setLength(0)
            dataLines = 0
            eventName = null
            if (payload.event == "molagpt") return
            if (payload.isDone) return
            for (ev in parser.parse(payload)) {
                val deltaText = (ev as? StreamEvent.Delta)?.text
                if (stopped && ev is StreamEvent.Delta && deltaText != null) {
                    val cleanText = sanitizeStoppedFragmentText(deltaText)
                    if (cleanText.isNotEmpty() || ev.thinking != null) {
                        out.add(ev.copy(text = cleanText.takeIf { it.isNotEmpty() }))
                    }
                } else {
                    out.add(ev)
                }
                if (ev is StreamEvent.Finish) sawFinish = true
                if (ev is StreamEvent.Failed) sawFailed = true
            }
        }

        while (lines.hasNext()) {
            val line = lines.next()
            if (line.isEmpty()) {
                dispatchFrame()
                continue
            }
            if (line[0] == ':') continue
            val colon = line.indexOf(':')
            val field = if (colon < 0) line else line.substring(0, colon)
            var value = if (colon < 0) "" else line.substring(colon + 1)
            if (value.startsWith(" ")) value = value.substring(1)
            when (field) {
                "data" -> {
                    if (dataLines++ > 0) data.append('\n')
                    data.append(value)
                }
                "event" -> eventName = value
            }
        }
        dispatchFrame()
        for (tail in parser.flushTail()) {
            out.add(tail)
            if (tail is StreamEvent.Failed) sawFailed = true
        }
        if (!sawFinish && !sawFailed) {
            when {
                stopped || runStatus == "stopped" -> out.add(StreamEvent.Failed("生成已停止", "stream_stopped"))
                runStatus == "lost" -> out.add(StreamEvent.Failed("网络中断，回答没有完成。", "interrupted", "retry"))
                runStatus == "error" -> out.add(StreamEvent.Failed("请求暂时无法完成，请稍后重试。", "server_error", "retry"))
                else -> out.add(StreamEvent.Finish("stop"))
            }
        }
        return out
    }

    private suspend fun streamRunsJwt(): String? =
        accountTokenProvider()?.takeIf { it.isNotBlank() }
            ?: runCatching { freshShortToken() }.getOrElse { if (it is CancellationException) throw it else null }

    private fun sanitizeStoppedRawSse(raw: String): String = raw

    private fun sanitizeStoppedFragmentText(text: String): String =
        text.replace(PENDING_IMAGE_SKELETON_REGEX, "").replace(PENDING_IMAGE_BLOCKQUOTE_REGEX, "")

    override suspend fun uploadFile(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        conversationId: String,
    ): FileInfo = withContext(dispatchers.io) {
        val jwt = accountTokenProvider()?.takeIf { it.isNotBlank() } ?: throw MolaAuthExpiredException()
        HistoryRequest.checkCurrent()
        val imageUpload = AttachmentMime.resolve(mimeType, fileName) in
            setOf("image/jpeg", "image/png", "image/webp", "image/gif")
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("conversation_id", conversationId)
            .addFormDataPart(if (imageUpload) "files[]" else "sandbox_file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val req = Request.Builder()
            .url(MolaEndpoints.absolute(if (imageUpload) MolaEndpoints.BATCH_UPLOAD else MolaEndpoints.SANDBOX_UPLOAD))
            .header("Authorization", "Bearer $jwt")
            .post(multipart)
            .build()
        http.accountOkHttp.newCall(req).useCancellable { resp ->
            if (resp.code == 401) throw MolaAuthExpiredException()
            val text = resp.body?.string().orEmpty()
            val fileObj = runCatching {
                val result = http.json.parseToJsonElement(text).jsonObject
                if (imageUpload) result["files"]?.jsonArray?.firstOrNull()?.jsonObject else result
            }.getOrNull()
            FileInfo(
                id = fileObj?.get("id")?.jsonPrimitive?.contentOrNull ?: Ids.newFragmentId(),
                name = fileObj?.get("filename")?.jsonPrimitive?.contentOrNull ?: fileName,
                mimeType = mimeType,
                sizeBytes = bytes.size.toLong(),
                url = fileObj?.get("url")?.jsonPrimitive?.contentOrNull,
                sandboxPath = fileObj?.get("filePathOnHost")?.jsonPrimitive?.contentOrNull,
                uploadStatus = if (resp.isSuccessful) UploadStatus.UPLOADED else UploadStatus.FAILED,
            )
        }
    }

    override suspend fun fetchFiles(conversationId: String): List<FileInfo> = emptyList()

    override suspend fun generateTitle(request: TitleRequest): String {
        val fallback = request.fallbackTitle()
        val jwt = runCatching { shortTokenManager.freshToken() }.getOrElse { if (it is CancellationException) throw it else null } ?: return fallback
        val user = request.firstUserText.orEmpty().trim()
        val assistantPreview = request.lastAssistantText.orEmpty().trim().take(1000)
        if (user.isBlank() || assistantPreview.isBlank()) return fallback
        return runCatching {
            val resp = http.accountClient.post(MolaEndpoints.absolute(MolaEndpoints.GENERATE_TITLE)) {
                header(HttpHeaders.Authorization, "Bearer $jwt")
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "system")
                                put(
                                    "content",
                                    "你是一个专门生成对话标题的助手。请根据用户的问题和AI的回答，请根据对话内容生成中文标题，必须极度简短，标点符号省略，最长不得超过14个字符。只返回标题本身，不要有任何其他内容、标点符号、引号或解释。",
                                )
                            }
                            addJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    "用户问题：$user\n\nAI回答：$assistantPreview\n\n请为这段对话生成一个简洁的标题（不超过14个字）：",
                                )
                            }
                        }
                        put("max_tokens", 30)
                    },
                )
            }
            val root = http.json.parseToJsonElement(resp.bodyAsText()).jsonObject
            cleanGeneratedTitle(
                root["title"]?.jsonPrimitive?.contentOrNull
                    ?: (root["choices"] as? JsonArray)
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("message")
                        ?.jsonObject
                        ?.get("content")
                        ?.jsonPrimitive
                        ?.contentOrNull,
            )
        }.getOrElse { if (it is CancellationException) throw it else null }?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun buildBody(req: ChatRequest): ChatRequestBody = ChatRequestBody(
        sessionId = req.streamSessionId,
        conversationId = req.conversationId,
        model = req.modelId,
        messages = req.messages.map { OpenAiMessageContentBuilder.build(it, includeSubagents = true) },
        stream = req.stream,
        useThinking = req.useThinking,
        reasoningEffort = req.reasoningEffort,
        enabledTools = WireEnabledTools(
            network = req.enabledTools.network,
            steelBrowser = req.enabledTools.steelBrowser,
            codeExecution = req.enabledTools.codeExecution,
            deepResearch = false,
        ),
        privacyMode = req.privacyMode,
        clientFeatures = buildJsonObject {
            put("subagents", 1)
            put("slides", 1)
            put("mola_ui", req.visualAnswers)
            put("mola_ui_version", 2)
            if (req.slidesMode == null) put("userQuestionsV1", true)
            req.slidesMode?.let { mode ->
                put("slides_mode", true)
                mode.styleId?.let { id ->
                    put("slides_style", buildJsonObject {
                        put("id", id)
                        put("brand", mode.brand)
                    })
                }
            }
        },
        streamProtocol = 2,
        clientId = clientIdProvider()?.takeIf { it.isNotBlank() },
        runSeed = req.runSeed,
    )

    private suspend fun resolveAutoRoute(apiUrl: String, body: ChatRequestBody, jwt: String): AutoRouteResult {
        val url = endpointResolver(apiUrl)
        val bodyJson = http.json.encodeToString(ChatRequestBody.serializer(), body)
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $jwt")
            .post(bodyJson.toRequestBody(JSON_MEDIA))
            .build()
        http.accountOkHttp.newCall(req).useCancellable { resp ->
            val text = resp.body?.string().orEmpty().trimStart('\uFEFF')
            if (!resp.isSuccessful) {
                val root = runCatching { http.json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                parseMolaChatFailure(root?.get("mola_error"))?.let { throw MolaChatRejectedException(it) }
                if (resp.code == 401) throw MolaAuthExpiredException()
                val detail = molaServerErrorMessage(resp.code, text)
                throw MolaApiException(resp.code, detail ?: "MolaGPT Routes 请求失败：HTTP ${resp.code} ${text.take(160)}")
            }
            val root = runCatching { http.json.parseToJsonElement(text).jsonObject }.getOrElse {
                throw MolaApiException(resp.code, "MolaGPT Routes 返回无法解析：${text.take(160)}")
            }
            val modelName = root.readString("model_name")
                ?: throw MolaApiException(resp.code, "MolaGPT Routes 缺少 model_name")
            val routeApiUrl = root.readString("api_url")
                ?: throw MolaApiException(resp.code, "MolaGPT Routes 缺少 api_url")
            return AutoRouteResult(
                modelName = modelName,
                modelKey = root.readString("model_key"),
                displayName = root.readString("display_name"),
                apiUrl = routeApiUrl,
                reason = root.readString("reason"),
                routeSource = root.readString("route_source"),
                routeNote = root.readString("route_note"),
                routerModel = root.readString("router_model"),
                controlNote = root.readString("control_note"),
                confidence = root["confidence"]?.jsonPrimitive?.contentOrNull,
                controls = root["controls"] as? JsonObject,
            )
        }
    }

    private fun applyAutoRoute(body: ChatRequestBody, route: AutoRouteResult): ChatRequestBody {
        val controls = route.controls
        val useThinking = when (controls?.readString("thinking_mode")?.lowercase()) {
            "on" -> true
            "off" -> false
            else -> body.useThinking
        }
        val effort = controls?.readString("reasoning_effort")
            ?.takeUnless { it.equals("inherit", ignoreCase = true) }
            ?: body.reasoningEffort
        var tools = body.enabledTools
        tools = when (controls?.readString("network_mode")?.lowercase()) {
            "on" -> tools.copy(network = true)
            "off" -> tools.copy(network = false)
            else -> tools
        }
        tools = when (controls?.readString("steel_browser_mode")?.lowercase()) {
            "on" -> tools.copy(steelBrowser = true)
            "off" -> tools.copy(steelBrowser = false)
            else -> tools
        }
        return body.copy(
            model = route.modelName,
            useThinking = useThinking,
            reasoningEffort = effort,
            enabledTools = tools,
            molaGptRoutes = buildJsonObject {
                route.modelKey?.let { put("model_key", it) }
                put("model_name", route.modelName)
                route.displayName?.let { put("display_name", it) }
                route.reason?.let { put("reason", it) }
                route.routeSource?.let { put("route_source", it) }
                route.confidence?.let { put("confidence", it) }
                route.routeNote?.let { put("route_note", it) }
                route.routerModel?.let { put("router_model", it) }
                route.controlNote?.let { put("control_note", it) }
            },
        )
    }

    private fun isAutoRouteEndpoint(apiUrl: String, modelId: String): Boolean =
        modelId.equals("autoLLM", ignoreCase = true) ||
            modelId.equals("auto", ignoreCase = true) ||
            apiUrl.contains("chatAuto.php", ignoreCase = true)

    private fun JsonObject.readString(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private data class AutoRouteResult(
        val modelName: String,
        val modelKey: String?,
        val displayName: String?,
        val apiUrl: String,
        val reason: String?,
        val routeSource: String?,
        val routeNote: String?,
        val routerModel: String?,
        val controlNote: String?,
        val confidence: String?,
        val controls: JsonObject?,
    )

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        const val AMBIGUOUS_RECHECK_DELAY_MS = 1_500L
        val PENDING_IMAGE_SKELETON_REGEX = Regex(
            """<div\b(?=[^>]*\bai-image-pending-skeleton\b)[^>]*>[\s\S]*?</div>""",
            RegexOption.IGNORE_CASE,
        )
        val PENDING_IMAGE_BLOCKQUOTE_REGEX = Regex(
            """<blockquote\b(?=[^>]*\btool-image-blockquote\b)[^>]*>[\s\S]*?</blockquote>""",
            RegexOption.IGNORE_CASE,
        )
    }

    private data class V2StreamState(
        val runId: String,
        var waiting: Boolean = false,
        var confirmedCursor: Long = 0L,
        var sawV2Frames: Boolean = false,
        var rotateRequested: Boolean = false,
        var runEndStatus: String? = null,
        var runEndReason: String = "",
        var runEndStopCursor: Long? = null,
        val pendingBatch: MutableList<SsePayload> = ArrayList(),
    )

    private suspend fun FlowCollector<StreamEvent>.attachUntilEnd(
        runId: String,
        parser: StreamParser,
        v2: V2StreamState,
        maxAttempts: Int = StreamRunPolicy.ATTACH_MAX_ATTEMPTS,
    ): Boolean {
        var attempt = 0
        var missingProbes = 0
        while (v2.runEndStatus == null && attempt < maxAttempts) {
            currentCoroutineContext().ensureActive()
            if (v2.waiting) delay(2000)
            if (!v2.rotateRequested && attempt > 0) {
                delay(StreamRunPolicy.exponentialBackoffMs(attempt - 1))
            }
            v2.rotateRequested = false
            attempt++
            val jwt = streamRunsJwt() ?: return false
            val body = buildJsonObject {
                put("action", "attach")
                put("userQuestionsV1", true)
                put("run_id", runId)
                put("cursor", v2.confirmedCursor.coerceAtLeast(0L))
            }
            val req = Request.Builder()
                .url(endpointResolver(MolaEndpoints.STREAM_RUNS))
                .header("Authorization", "Bearer $jwt")
                .header("Accept", "text/event-stream")
                .post(http.json.encodeToString(JsonObject.serializer(), body).toRequestBody(JSON_MEDIA))
                .build()
            try {
                val finished = collectSseRequest(
                    request = req,
                    operationName = "流续接",
                    parser = parser,
                    waitForRun = true,
                    isResume = true,
                    v2 = v2,
                    expectV2Frames = true,
                )
                if (finished || v2.runEndStatus != null) return true
                if (v2.rotateRequested) {
                    attempt = 0 // Rotate is normal 120s worker handoff, not a failure.
                    continue
                }
                missingProbes++
                if (missingProbes >= StreamRunPolicy.MAX_MISSING_PROBES) return false
            } catch (e: MolaAuthExpiredException) {
                throw e
            } catch (e: IOException) {
                Logger.w("MolaChat", "attach attempt $attempt failed for run=$runId", e)
            }
        }
        return v2.runEndStatus != null
    }

    private class MolaAmbiguousResponseException(val failure: StreamEvent.Failed) : IOException(failure.message)

    /**
     * 收到 HTTP 520 等无法判断服务端是否已开始执行的错误时，不重发生成请求，
     * 统一通过 v2 stream_runs.php 按同一 run_id 查询并恢复（在途走 attach，已结束回放日志，不存在则保留原 520 错误）。
     */
    private suspend fun FlowCollector<StreamEvent>.recoverAmbiguousRunV2(
        runId: String,
        parser: StreamParser,
        v2: V2StreamState,
    ): Boolean {
        emit(StreamEvent.Pending("正在恢复回答", recovery = true))
        var log = fetchStreamLog(runId, from = v2.confirmedCursor)
        if (log?.notFound == true) {
            delay(ambiguousRecheckDelayMs)
            log = fetchStreamLog(runId, from = v2.confirmedCursor)
        }
        if (log == null) return attachUntilEnd(runId, parser, v2)
        if (log.notFound) return false
        return when (log.status) {
            "streaming" -> attachUntilEnd(runId, parser, v2)
            "completed", "stopped", "error", "lost" -> {
                val full = fetchFullStreamLog(runId, includeSeed = false) ?: return false
                if (full.second.notFound) return false
                val isStopped = log.status == "stopped"
                for (ev in replayRawSse(full.first, stopped = isStopped, runStatus = log.status)) emit(ev)
                emit(StreamEvent.RunEnded(log.status, log.endReason, log.stopCursor))
                true
            }
            else -> false
        }
    }

    private suspend fun FlowCollector<StreamEvent>.collectSseRequest(
        request: Request,
        operationName: String,
        parser: StreamParser,
        waitForRun: Boolean = false,
        isResume: Boolean = false,
        v2: V2StreamState? = null,
        expectV2Frames: Boolean = false,
    ): Boolean {
        val call = streamClient.newCall(request)
        call.useCancellable { resp ->
            if (!resp.isSuccessful) {
                val raw = resp.body?.string().orEmpty()
                val root = runCatching { http.json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                val business = parseMolaChatFailure(root?.get("mola_error"))
                if (business == null && resp.code == 401) throw MolaAuthExpiredException()
                if (resp.code == 404 && waitForRun) return false
                if (resp.code == 410 && root?.get("stopped") == JsonPrimitive(true)) {
                    emit(StreamEvent.Failed("生成已停止", "stream_stopped"))
                    return true
                }
                if (business == null && resp.code == 520) {
                    if (isResume) throw IOException("恢复连接失败（HTTP ${resp.code}）")
                    val baseFailure = parseMolaStreamFailure(root, statusCode = resp.code)
                        ?: providerChatFailure(molaServerErrorMessage(resp.code, raw), resp.code)
                    val detail = com.molagpt.app.core.model.ChatErrorDetails.sanitize(
                        buildString {
                            appendLine("HTTP ${resp.code}")
                            resp.header("cf-ray")?.takeIf { it.isNotBlank() }?.let { appendLine("CF-Ray: $it") }
                            if (raw.isNotBlank()) append(raw.take(4096))
                        },
                    )
                    throw MolaAmbiguousResponseException(
                        baseFailure.copy(
                            retryAfter = baseFailure.retryAfter ?: resp.header("Retry-After")?.toIntOrNull(),
                            rawDetails = baseFailure.rawDetails ?: detail,
                        ),
                    )
                }
                val failure = business ?: parseMolaStreamFailure(root, statusCode = resp.code)
                    ?: providerChatFailure(molaServerErrorMessage(resp.code, raw), resp.code)
                if (failure.type == "request_already_accepted" && !waitForRun)
                    throw MolaChatRejectedException(failure)
                emit(failure.copy(retryAfter = failure.retryAfter ?: resp.header("Retry-After")?.toIntOrNull()))
                return true
            }
            val source = resp.body?.source() ?: throw MolaApiException(resp.code, "$operationName 响应为空")
            v2?.pendingBatch?.clear()
            var finished = false
            var useCursorBatching = expectV2Frames || (v2?.sawV2Frames == true)
            var v2StoppedEarly = false

            suspend fun drainPendingBatch(emitDoneFinish: Boolean): Boolean {
                val state = v2 ?: return false
                if (state.pendingBatch.isEmpty()) return false
                val snapshot = state.pendingBatch.toList()
                state.pendingBatch.clear()
                var failed = false
                for (item in snapshot) {
                    if (item.isDone) {
                        if (emitDoneFinish) {
                            for (ev in parser.parse(item)) emit(ev)
                        }
                        continue
                    }
                    val events = parser.parse(item)
                    for (ev in events) {
                        emit(ev)
                        if (ev is StreamEvent.Failed) failed = true
                    }
                }
                return failed
            }

            sseFlow(stopOnDone = false) { source.readUtf8Line() }.takeWhile { payload ->
                currentCoroutineContext().ensureActive()
                if (v2 != null && payload.event == "molagpt") {
                    useCursorBatching = true
                    v2.sawV2Frames = true
                    val ctrl = runCatching { http.json.parseToJsonElement(payload.data) as? JsonObject }.getOrNull()
                    if (ctrl != null) {
                        val cursor = ctrl["cursor"]?.jsonPrimitive?.longOrNull
                        val runEnd = ctrl["run_end"] as? JsonObject
                        if ("pendingQuestion" in ctrl) {
                            val cid = (ctrl["pendingQuestion"] as? JsonObject)?.optString("conversationId")
                            val snapshot = cid?.let { DesktopUserQuestions.parseEvent(ctrl, it) }
                            v2.waiting = snapshot != null
                            _questions.update { old ->
                                if (snapshot == null) old - v2.runId else old + (v2.runId to snapshot)
                            }
                        }
                        val rotate = ctrl["rotate"]?.jsonPrimitive?.booleanOrNull == true
                        when {
                            cursor != null -> {
                                val batchFailed = drainPendingBatch(emitDoneFinish = false)
                                if (cursor > v2.confirmedCursor) v2.confirmedCursor = cursor
                                emit(StreamEvent.Cursor(v2.confirmedCursor))
                                if (batchFailed) {
                                    finished = true
                                    return@takeWhile false
                                }
                            }
                            runEnd != null -> {
                                drainPendingBatch(emitDoneFinish = false)
                                val status = runEnd["status"]?.jsonPrimitive?.contentOrNull ?: "completed"
                                val reason = runEnd["reason"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                val stopCursor = runEnd["stop_cursor"]?.jsonPrimitive?.longOrNull
                                v2.runEndStatus = status
                                v2.runEndReason = reason
                                v2.runEndStopCursor = stopCursor
                                for (tail in parser.flushTail()) emit(tail)
                                emit(StreamEvent.RunEnded(status, reason, stopCursor))
                                when (status) {
                                    "completed" -> if (parser.terminalReason == null) emit(StreamEvent.Finish("stop"))
                                    "stopped" -> emit(StreamEvent.Failed("生成已停止", "stream_stopped"))
                                    "lost" -> emit(StreamEvent.Failed("网络中断，回答没有完成。", "interrupted", "retry"))
                                    "error" -> emit(StreamEvent.Failed("请求暂时无法完成，请稍后重试。", "server_error", "retry"))
                                    else -> if (parser.terminalReason == null) emit(StreamEvent.Finish("stop"))
                                }
                                finished = true
                                return@takeWhile false
                            }
                            rotate -> {
                                v2.rotateRequested = true
                                v2StoppedEarly = true
                                return@takeWhile false
                            }
                        }
                    }
                    return@takeWhile true
                }

                if (v2 != null && useCursorBatching) {
                    v2.pendingBatch.add(payload)
                    return@takeWhile true
                }

                // Legacy v1 path (or before first molagpt control frame on initial POST):
                // If payload is [DONE] on initial POST with v2 enabled, wait briefly by continuing loop —
                // on real v2 server, cursor + run_end follow immediately; on legacy v1 server, EOF follows.
                if (v2 != null && payload.isDone) {
                    v2.pendingBatch.add(payload)
                    return@takeWhile true
                }

                val events = parser.parse(payload)
                for (event in events) emit(event)
                val failed = events.any { it is StreamEvent.Failed }
                finished = finished || payload.isDone || failed || events.any { it is StreamEvent.Finish }
                !payload.isDone && !failed
            }.collect { }

            if (v2 != null && !finished && !v2StoppedEarly) {
                if (!v2.sawV2Frames && v2.pendingBatch.isNotEmpty()) {
                    val hadDone = v2.pendingBatch.any { it.isDone }
                    val hadFailure = drainPendingBatch(emitDoneFinish = true)
                    finished = hadDone || hadFailure || parser.terminalReason != null
                } else {
                    // Drop unconfirmed trailing v2 bytes; attach(confirmedCursor) replays cleanly.
                    v2.pendingBatch.clear()
                }
            }
            return finished
        }
    }
}
