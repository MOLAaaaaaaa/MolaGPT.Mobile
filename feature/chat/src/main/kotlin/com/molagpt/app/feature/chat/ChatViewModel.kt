package com.molagpt.app.feature.chat

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.model.Attachment
import com.molagpt.app.core.model.AttachmentKind
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.ByokMemoryProjection
import com.molagpt.app.core.model.ByokProfileKey
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ChatMessageMetadataKeys
import com.molagpt.app.core.model.ChatRequest
import com.molagpt.app.core.model.ContextCompactionMark
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.EnabledTools
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.Ids
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.ProviderIds
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.Persona
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.PromptVariables
import com.molagpt.app.core.model.RolePromptBuilder
import com.molagpt.app.core.model.RolePromptPlan
import com.molagpt.app.core.model.RolePromptResult
import com.molagpt.app.core.model.RetryAttempt
import com.molagpt.app.core.model.Role
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.model.SlidesChatMode
import com.molagpt.app.core.network.SlidesAccess
import com.molagpt.app.core.network.SlidesStyle
import com.molagpt.app.core.model.SystemPromptComposer
import com.molagpt.app.core.model.VisualAnswerPrompt
import com.molagpt.app.core.model.UploadStatus
import com.molagpt.app.core.model.titleFallback
import com.molagpt.app.core.model.enabledSkills
import com.molagpt.app.core.model.skillCatalogForPrompt
import com.molagpt.app.core.network.HistoryRequest
import com.molagpt.app.core.network.MolaAuthExpiredException
import com.molagpt.app.core.network.ServerToolApi
import com.molagpt.app.core.network.SlidesDownloadProgress
import com.molagpt.app.core.network.resolveOpeningModelSelection
import com.molagpt.app.core.render.visual.VisualExport
import com.molagpt.app.core.storage.AppSettings
import com.molagpt.app.core.storage.ByokMemoryConsolidator
import com.molagpt.app.core.storage.ByokMemoryProjector
import com.molagpt.app.core.storage.ByokMemoryRepository
import com.molagpt.app.core.storage.ChatRepository
import com.molagpt.app.core.storage.ContextCompactor
import com.molagpt.app.core.storage.EditSnapshots
import com.molagpt.app.core.storage.LorebookRepository
import com.molagpt.app.core.storage.PersonaAvatarStore
import com.molagpt.app.core.storage.PersonaRepository
import com.molagpt.app.core.storage.RetryAttempts
import com.molagpt.app.core.storage.SessionRepository
import com.molagpt.app.core.storage.SkillRepository
import com.molagpt.app.core.storage.SyncEngine
import com.molagpt.app.core.model.ConversationThinking
import com.molagpt.app.core.model.ThinkingKinds
import com.molagpt.app.core.storage.SyncMapper
import com.molagpt.app.feature.file.AttachmentEncoder
import com.molagpt.app.feature.file.AttachmentStore
import com.molagpt.app.feature.file.DocumentTextExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 聊天页 ViewModel：组织 [ChatUiState]、对流式 token 做时间窗节流、编排发送/停止/重发。
 *
 * 数据流：Room 历史(observeMessages) ⊕ application-scoped 后台流任务 → combine → UI。
 * 流式网络 job 不绑定 VM，切换会话时仍能继续生成；结束/停止/出错时由仓库落库一次。
 */
class ChatViewModel(
    private val sessionId: String,
    private val chatRepository: ChatRepository,
    private val serverToolApi: com.molagpt.app.core.network.ServerToolApi,
    private val backgroundStreams: BackgroundStreamManager,
    private val sessionRepository: SessionRepository,
    private val personaRepository: PersonaRepository,
    /** 共享世界书；只有角色卡引用了才会去读。 */
    private val lorebookRepository: LorebookRepository,
    /** BYOK 本地记忆。仅 BYOK 会话使用；MolaGPT 会话的记忆由服务端 Tracks 负责。 */
    private val byokMemoryRepository: ByokMemoryRepository,
    private val skillRepository: SkillRepository,
    /** 记忆整理完成的通知。application scope 发出，页面存活时才展示。 */
    private val memoryConsolidatedFlow: SharedFlow<Pair<String, ByokMemoryConsolidator.Result>>,
    /** 后处理规则跑挂了的提示。规则是用户写的，出错要说出来，但不该看着像模型失败。 */
    private val postProcessFailureFlow: SharedFlow<String>,
    private val syncEngine: SyncEngine,
    private val dispatchers: DispatcherProvider,
    private val modelsFlow: StateFlow<List<ProviderModel>>,
    private val modelRefreshingFlow: StateFlow<Boolean>,
    private val modelConfigLoadedFlow: StateFlow<Boolean>,
    /** false=首次按需加载（含重试），true=用户显式强制刷新。 */
    private val molaModelLoader: suspend (forceRefresh: Boolean) -> Unit,
    private val settingsFlow: StateFlow<AppSettings?>,
    /** providerId → BYOK baseUrl 解析器（供推理弹层判断聚合网关/预算折算）；默认返回空串。 */
    private val byokBaseUrlResolver: (String?) -> String = { "" },
    private val defaultModelId: String?,
    private val defaultProviderKind: ProviderKind? = null,
    private val defaultProviderId: String? = null,
    /** 将当前选用模型记为新对话默认（含阵营），供冷启动按需拉模型。 */
    private val persistDefaultModel: suspend (modelId: String, kind: ProviderKind, providerId: String?) -> Unit =
        { _, _, _ -> },
    /** 落库「该模型关不掉推理」的观测结果，让下次的界面一开始就说实话。 */
    private val persistThinkingNotDisableable: suspend (providerId: String, modelId: String) -> Unit =
        { _, _ -> },
    private val tools: EnabledTools,
    useThinking: Boolean,
    reasoningEffort: String,
    private val throttleMs: Long,
    private val appContext: Context,
    /** BYOK 上下文压缩：压缩记录与发送前的覆盖范围。 */
    private val contextCompactor: ContextCompactor? = null,
    /** 写入「自动压缩」开关（与设置页同一项）。 */
    private val persistAutoCompaction: suspend (Boolean) -> Unit = {},
    /** 会话级未发送草稿箱（按 sessionId 隔离保存，切换会话不丢草稿）。 */
    draftStore: SessionDraftStore = SessionDraftStore(),
    private val slidesSummaryStore: SlidesSummaryStore = SlidesSummaryStore(),
    private val savedState: SavedStateHandle = SavedStateHandle(),
    private val onReconcileSession: (suspend (String) -> Unit)? = null,
) : ViewModel(), VoiceInputHost {
    suspend fun runToolCardAction(tool: MessageFragment.ToolCall): MessageFragment.ToolCall {
        val info = requireNotNull(tool.serverTool)
        val undoId = info.undoId ?: return serverToolApi.retry(requireNotNull(info.retryTicket))
        check(!backgroundStreams.isStreaming(sessionId)) { "生成完成后可撤销" }
        // 离开页面也要把撤销结果写回消息，否则重新打开时卡片仍显示已保存状态。
        return viewModelScope.async {
            val undone = serverToolApi.undoMemory(tool, undoId)
            uiState.value.messages.firstOrNull { message -> message.fragments.any { it.id == tool.id } }?.let { message ->
                val newFragments = message.fragments.map { if (it.id == tool.id) undone else it }
                val updated = message.copy(
                    fragments = newFragments,
                    metadata = updateCurrentRetryAttemptFragments(message.metadata, newFragments),
                    updatedAt = System.currentTimeMillis(),
                )
                if (chatRepository.updateMessage(updated, openingIdentity, conversationFlow.value?.bodyVersion)) {
                    backgroundStreams.updateInFlight(sessionId, updated)
                    syncEngine.schedulePush(sessionId)
                }
            }
            undone
        }.await()
    }

    private fun updateCurrentRetryAttemptFragments(
        metadata: Map<String, String>,
        fragments: List<MessageFragment>,
    ): Map<String, String> {
        val attempts = RetryAttempts.decode(metadata[RetryAttempts.KEY_ATTEMPTS])
        if (attempts.isEmpty()) return metadata
        val current = metadata[RetryAttempts.KEY_CURRENT]?.toIntOrNull()
            ?.coerceIn(0, attempts.lastIndex) ?: attempts.lastIndex
        val updated = attempts.toMutableList()
        updated[current] = updated[current].copy(fragments = fragments)
        return metadata + (RetryAttempts.KEY_ATTEMPTS to RetryAttempts.encode(updated))
    }

    internal val slidesSummaries: StateFlow<Map<String, SlidesPresentationSummary>> = slidesSummaryStore.summaries

    private val openingIdentity = sessionRepository.identity.value

    internal val officialSlidesIdentityValid: StateFlow<Boolean> = sessionRepository.identity
        .map { it == openingIdentity && it.canReadOfficial }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, openingIdentity.canReadOfficial)

    private val confirmedSlidesRuns: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val _activeSlidesAiRunId = MutableStateFlow<String?>(null)
    private val _slidesRunFailure = MutableStateFlow<com.molagpt.app.feature.slides.SlidesEditorRunFailure?>(null)
    internal val slidesRunFailure: StateFlow<com.molagpt.app.feature.slides.SlidesEditorRunFailure?> =
        _slidesRunFailure.asStateFlow()
    private val _liveSlidesRevisions = MutableStateFlow<Map<String, Int>>(emptyMap())
    internal val liveSlidesRevisions: StateFlow<Map<String, Int>> = _liveSlidesRevisions.asStateFlow()

    private fun requireSlidesAccount(presentationId: String? = null) {
        if (sessionRepository.identity.value != openingIdentity || !openingIdentity.canReadOfficial) {
            throw MolaAuthExpiredException("登录状态已变化，请重新打开")
        }
        if (presentationId != null && !ServerToolApi.isPresentationId(presentationId)) {
            throw IllegalArgumentException("无效的演示文稿")
        }
    }

    private fun requireOfficialSlidesContext() {
        requireSlidesAccount()
        check(_conversationProviderKind.value == ProviderKind.MOLAGPT) { "请在 MolaGPT 官方对话中使用 AI 修改" }
    }

    /** 原生编辑器读写文稿用的接口。 */
    internal val slidesApi get() = serverToolApi.slides
    internal var slidesComposer by mutableStateOf<SlidesComposerSelection?>(null)
        private set
    private var enteringSlidesMode = false

    internal fun slidesConversationId(): String = SyncMapper.conversationIdOf(sessionId)

    private fun activateSlidesMode(access: SlidesAccess, model: ProviderModel, style: SlidesStyle?, brand: Boolean) {
        requireOfficialSlidesContext()
        require(access.canCreate && model.providerKind == ProviderKind.MOLAGPT && model.molaGptModelKey in access.models)
        selectModel(model.id, model.providerId)
        applySlidesReasoning(model)
        slidesComposer = SlidesComposerSelection(
            mode = SlidesChatMode(style?.id, style?.builtin == true || brand),
            styleName = style?.name,
            models = access.models,
            canUseStyles = access.canUseStyles,
        )
    }

    internal fun enterSlidesMode(
        models: List<ProviderModel>,
        activeModel: ProviderModel?,
        onNotice: (String) -> Unit,
    ) {
        if (enteringSlidesMode || slidesComposer != null) return
        enteringSlidesMode = true
        viewModelScope.launch {
            try {
                val access = slidesApi.access()
                if (slidesAccount() == null) return@launch
                if (_conversationProviderKind.value != ProviderKind.MOLAGPT && uiState.value.messages.isNotEmpty()) return@launch
                if (!access.canCreate) {
                    onNotice("当前账户暂未开放 PPT 制作")
                    return@launch
                }
                fun matchModels(source: List<ProviderModel>): List<ProviderModel> = source.filter {
                    it.providerKind == ProviderKind.MOLAGPT && it.supportsChat && !it.loginRequired && !it.quotaBlocked &&
                        it.molaGptModelKey in access.models
                }
                var available = matchModels(modelsFlow.value.ifEmpty { models })
                if (available.isEmpty() && !uiState.value.isMolaModelConfigLoaded) {
                    runCatching { molaModelLoader(false) }
                    available = matchModels(modelsFlow.value)
                }
                val chosen = available.firstOrNull { it.id == activeModel?.id }
                    ?: available.firstOrNull { it.molaGptModelKey == access.preferredModel }
                    ?: available.firstOrNull()
                if (chosen == null) {
                    onNotice("PPT 制作模型暂不可用")
                    return@launch
                }
                if (_conversationProviderKind.value != ProviderKind.MOLAGPT) {
                    if (uiState.value.messages.isNotEmpty()) return@launch
                    selectModel(chosen.id, chosen.providerId)
                }
                activateSlidesMode(access, chosen, style = null, brand = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MolaAuthExpiredException) {
                _authExpired.value = true
            } catch (error: Exception) {
                onNotice(error.message ?: "无法进入 PPT 制作")
            } finally {
                enteringSlidesMode = false
            }
        }
    }

    internal fun updateSlidesStyle(style: SlidesStyle?, brand: Boolean) {
        val current = slidesComposer ?: return
        slidesComposer = current.copy(
            mode = SlidesChatMode(style?.id, style?.builtin == true || brand),
            styleName = style?.name,
        )
    }

    internal fun exitSlidesMode() {
        slidesComposer = null
        uiState.value.selectedModel?.let { adaptThinkingStateTo(it) }
    }

    private fun applySlidesReasoning(model: ProviderModel) {
        val levels = model.thinkingConfig?.let { com.molagpt.app.core.model.ThinkingKinds.resolveEffortLevels(it) }.orEmpty()
        val preferred = if (model.molaGptModelKey == "qwen36p") "xhigh" else "high"
        _useThinking.value = true
        val effort = preferred.takeIf { it in levels } ?: "high".takeIf { it in levels }
        if (effort != null) _reasoningEffort.value = effort
    }
    /** 打开本对话时的账户；登录账户变化后为 null，编辑器随即停止读写云端。 */
    internal fun slidesAccount(): String? =
        openingIdentity.owner?.takeIf { sessionRepository.identity.value == openingIdentity && openingIdentity.canReadOfficial }

    internal fun publishSlidesSummary(summary: SlidesPresentationSummary) {
        if (sessionRepository.identity.value != openingIdentity || !openingIdentity.canReadOfficial) return
        if (_conversationProviderKind.value != ProviderKind.MOLAGPT) return
        slidesSummaryStore.publish(summary)
    }

    internal suspend fun downloadSlides(
        id: String,
        revision: Int?,
        destination: Uri,
        onProgress: ((SlidesDownloadProgress) -> Unit)? = null,
    ) {
        requireSlidesAccount(id)
        withContext(HistoryRequest { openingIdentity == sessionRepository.identity.value }) {
            serverToolApi.downloadSlides(id, revision, onProgress) {
                appContext.contentResolver.openOutputStream(destination, "wt") ?: error("无法保存演示文稿")
            }
        }
    }

    internal suspend fun shareSlidesPptx(
        id: String,
        title: String?,
        revision: Int?,
        onProgress: ((SlidesDownloadProgress) -> Unit)? = null,
    ) {
        requireSlidesAccount(id)
        val tempFile = withContext(dispatchers.io) {
            VisualExport.prepareSharedTempFile(appContext, ".pptx.part")
        }
        try {
            withContext(HistoryRequest { openingIdentity == sessionRepository.identity.value }) {
                serverToolApi.downloadSlides(id, revision, onProgress) { tempFile.outputStream() }
            }
            val safeFileName = "${VisualExport.safeName(title, "演示文稿")}.pptx"
            withContext(dispatchers.main) {
                VisualExport.commitAndShareFile(
                    context = appContext,
                    tempFile = tempFile,
                    fileName = safeFileName,
                    mime = PPTX_MIME,
                    chooserTitle = "分享演示文稿",
                )
            }
        } catch (error: Throwable) {
            runCatching { tempFile.delete() }
            throw error
        }
    }

    /**
     * 编辑器内发起「让 MolaGPT 修改」：校验原对话、账户、模型与当前生成状态，
     * 不碰用户输入草稿、待发附件和正在编辑的历史消息，直接在原对话落库用户消息并走同一 Run 启动官方流。
     */
    internal suspend fun startDirectSlidesPrompt(conversationId: String, text: String): String {
        requireOfficialSlidesContext()
        val expectedConversationId = slidesConversationId()
        require(conversationId == expectedConversationId) { "请在该演示文稿原对话中发起修改" }
        val content = text.trim()
        require(content.isNotEmpty() && content.length <= 8000) { "修改要求为空或过长" }
        if (historyBlocked()) error("原对话正在同步，请稍后再试")
        if (isSubmitting || backgroundStreams.isStreaming(sessionId)) {
            error("原对话正在生成回复，请等待当前回复完成后再试")
        }
        val bodyVersion = conversationFlow.value?.bodyVersion
        isSubmitting = true
        try {
            val access = slidesApi.access()
            requireOfficialSlidesContext()
            check(access.canCreate) { "当前账户暂未开放演示文稿 AI 修改" }
            val models = modelsFlow.value.filter {
                it.providerKind == ProviderKind.MOLAGPT && it.supportsChat && it.molaGptModelKey in access.models &&
                    !it.loginRequired && !it.quotaBlocked
            }
            val selectedModel = models.firstOrNull { it.id == _selectedModel.value }
                ?: models.firstOrNull { it.molaGptModelKey == access.preferredModel } ?: models.firstOrNull()
                ?: error("演示文稿修改模型暂不可用")
            _selectedModel.value = selectedModel.id
            adaptThinkingStateTo(selectedModel)
            applySlidesReasoning(selectedModel)
            _error.value = null
            _slidesRunFailure.value = null
            val allowed = sessionRepository.ensure(
                sessionId = sessionId,
                title = conversationFlow.value?.title?.takeIf { it.isNotBlank() } ?: titleFallback(content),
                model = selectedModel.id,
                providerId = selectedModel.providerId,
                providerKind = ProviderKind.MOLAGPT,
                personaId = null,
                scope = openingIdentity,
            )
            if (!allowed) error("登录状态已变化，请重试")
            sessionRepository.updateModel(
                sessionId,
                selectedModel.id,
                selectedModel.providerId,
                ProviderKind.MOLAGPT,
                openingIdentity,
            )
            val now = System.currentTimeMillis()
            val userMsg = ChatMessage(
                messageId = Ids.newMessageId(),
                sessionId = sessionId,
                role = Role.USER,
                status = MessageStatus.COMPLETE,
                createdAt = now,
                updatedAt = now,
                rawText = content,
                fragments = listOf(MessageFragment.Text(Ids.newFragmentId(), content)),
                attachments = emptyList(),
                metadata = emptyMap(),
            )
            if (chatRepository.persistUserMessage(userMsg, null, openingIdentity, bodyVersion) == null) {
                error("对话历史已更新，请重试")
            }
            val runId = startStream(
                modelId = selectedModel.id,
                latestUserMessage = userMsg,
                generateTitleOnFinish = false,
                bodyVersion = bodyVersion,
                providerModelOverride = selectedModel,
                slidesMode = SlidesChatMode(),
            ) ?: error("当前对话暂时无法发送，请重试")
            confirmedSlidesRuns += runId
            _activeSlidesAiRunId.value = runId
            return runId
        } finally {
            isSubmitting = false
        }
    }

    /**
     * 代理编辑器对 `stream_runs.php` 的查询：严格限制只允许查询当前原会话及已确认归属的 Run。
     */
    internal suspend fun querySlidesStreamRuns(payload: JsonObject): JsonObject {
        requireOfficialSlidesContext()
        val expectedConversationId = SyncMapper.conversationIdOf(sessionId)
        val action = payload["action"]?.jsonPrimitive?.contentOrNull
        return when (action) {
            "list" -> {
                val ids = (payload["conversation_ids"] as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
                require(ids.isNotEmpty() && ids.all { it == expectedConversationId }) { "无权查询其他对话状态" }
                val result = withContext(HistoryRequest { openingIdentity == sessionRepository.identity.value }) {
                    serverToolApi.queryStreamRuns(payload)
                }
                val runs = (result["body"] as? JsonObject)?.get("runs") as? JsonArray
                runs?.forEach { entry ->
                    val obj = entry as? JsonObject ?: return@forEach
                    val conv = obj["conversation_id"]?.jsonPrimitive?.contentOrNull
                    val runId = obj["run_id"]?.jsonPrimitive?.contentOrNull
                    if ((conv == null || conv == expectedConversationId) && !runId.isNullOrBlank()) {
                        confirmedSlidesRuns += runId
                    }
                }
                result
            }
            "log" -> {
                val runId = payload["run_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("缺少任务标识")
                val streamState = backgroundStreams.observe(sessionId).value
                val owned = runId in confirmedSlidesRuns || streamState.streamSessionId == runId
                require(owned) { "无权查询该任务的日志" }
                val result = withContext(HistoryRequest { openingIdentity == sessionRepository.identity.value }) {
                    serverToolApi.queryStreamRuns(payload)
                }
                val statusCode = result["status"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                if (statusCode == 404) {
                    val latest = backgroundStreams.observe(sessionId).value
                    val localFailure = localRunTerminalFailure(latest, runId)
                    if (localFailure != null) {
                        _slidesRunFailure.value = com.molagpt.app.feature.slides.SlidesEditorRunFailure(runId, localFailure)
                        return buildJsonObject {
                            put("status", 200)
                            put(
                                "body",
                                buildJsonObject {
                                    put("success", true)
                                    put("status", "error")
                                    put("cursor", 0)
                                    put("size", 0)
                                    put("data", "")
                                },
                            )
                            put("message", localFailure)
                        }
                    }
                }
                result
            }
            else -> throw IllegalArgumentException("不支持的对话状态操作")
        }
    }

    private fun localRunTerminalFailure(state: BackgroundStreamState, runId: String): String? {
        if (state.streamSessionId != runId || state.active) return null
        val msg = state.inFlight
        val errorFragment = msg?.fragments?.filterIsInstance<MessageFragment.Error>()?.lastOrNull()?.summary
        return when {
            !state.error.isNullOrBlank() -> state.error
            errorFragment != null -> errorFragment
            msg?.status == MessageStatus.STOPPED -> "本次回复已停止"
            msg?.status == MessageStatus.ERROR -> "修改请求未完成，请在原对话查看"
            else -> null
        }
    }

    suspend fun downloadServerTool(ticket: String, destination: Uri) = withContext(dispatchers.io) {
        appContext.contentResolver.openOutputStream(destination)!!.use { serverToolApi.download(ticket, it) }
    }

    /** BYOK 附件的本地托管目录与文本抽取器。BYOK 不经服务端，附件字节只在本机流转。 */
    private val attachmentStore = AttachmentStore(appContext)

    /** 角色卡头像（列表/选择器/欢迎页共用一份解码缓存，见 PersonaAvatar）。 */
    private val personaAvatars = PersonaAvatarStore(appContext)

    fun personaAvatarFile(persona: Persona?): java.io.File? = personaAvatars.resolve(persona?.avatarPath)
    private val documentExtractor = DocumentTextExtractor(attachmentStore)
    private val initialByokChat = modelsFlow.value.filter {
        it.providerKind == ProviderKind.BYOK && it.supportsChat
    }
    private val initialSelection = resolveOpeningModelSelection(
        defaultModelId = defaultModelId,
        defaultProviderKind = defaultProviderKind,
        defaultProviderId = defaultProviderId,
        byokChatModels = initialByokChat,
    )
    private val _selectedModel = MutableStateFlow<String?>(initialSelection.modelId)
    private val _conversationProviderId = MutableStateFlow(initialSelection.providerId)
    private val _conversationProviderKind = MutableStateFlow(initialSelection.providerKind)
    private val _conversationPersonaId = MutableStateFlow<String?>(null)
    private val _conversationSystemPrompt = MutableStateFlow<String?>(null)
    private val _conversationSystemPromptMode = MutableStateFlow<String?>(null)

    /**
     * 会话级记忆覆盖。三态：null 跟随全局开关，显式 true/false 只对本会话生效。
     * 用三态而非布尔，是为了让用户在设置页改全局开关时，没有表过态的会话跟着变。
     */
    private val _conversationMemoryOverride = MutableStateFlow<Boolean?>(null)
    private val _conversationRecallOverride = MutableStateFlow<Boolean?>(null)
    private val _error = MutableStateFlow<String?>(null)
    private val _authExpired = MutableStateFlow(false)
    private val _enabledTools = MutableStateFlow(tools)
    // 推理开关/强度为**运行时**会话级状态（初值取自设置）：composer 可即时切换，不回写设置。
    private var conversationThinking: ConversationThinking? = null
    private val _useThinking = MutableStateFlow(useThinking)
    private val _reasoningEffort = MutableStateFlow(reasoningEffort)
    /** 本次回复未检测到推理内容时的自校正提示（低置信配置更易触发）。 */
    private val _reasoningMismatchHint = MutableStateFlow<ReasoningMismatchHint?>(null)
    private val draft = draftStore.getOrCreate(sessionId, savedState.get<String>("draftText").orEmpty())
    val draftText = draft.text.asStateFlow()
    private val editAttachments = MutableStateFlow<List<FileInfo>>(emptyList())
    var isSubmitting by mutableStateOf(false)
        private set
    /** 编辑用户消息：发送前按 createdAt 截断该条及之后，再按普通 send 重发。 */
    private val _editingMessage = MutableStateFlow<EditingUserMessage?>(null)

    private val currentAttachments
        get() = if (_editingMessage.value == null) draft.attachments else editAttachments

    private val _quote = MutableStateFlow<String?>(null)
    /** 从消息里选出的一段文字，作为引用块随下一条消息发出。 */
    val quote = _quote.asStateFlow()

    fun setQuote(text: String) {
        _quote.value = text.trim()
    }

    fun clearQuote() {
        _quote.value = null
    }

    fun saveDraftText(text: String) {
        draft.byok = _conversationProviderKind.value == ProviderKind.BYOK
        draft.setText(text)
        savedState["draftText"] = text
    }

    override fun voiceTarget(generation: Long): VoiceTarget? {
        if (generation != openingIdentity.generation || sessionRepository.identity.value != openingIdentity) return null
        val visible = modelsFlow.value.filter { it.providerKind == _conversationProviderKind.value && it.supportsChat }
        val model = selectedModelFor(_selectedModel.value, _conversationProviderId.value, visible)
        return VoiceTarget(
            sessionId, openingIdentity.generation, _editingMessage.value?.revision, draft.textRevision,
            model?.id, model?.providerId, _conversationProviderKind.value,
            plain = draft.text.value.isBlank() && _quote.value == null && draft.attachments.value.isEmpty() &&
                slidesComposer == null && _editingMessage.value == null && model != null && !model.loginRequired,
        )
    }

    /** 在主线程一次性校验并写入，不等 Compose 重组。发送失败或受阻时保留已经写入的草稿。 */
    override fun commitVoiceTranscript(start: VoiceTarget, text: String, auto: Boolean, append: (String) -> Unit): Boolean {
        val current = voiceTarget(start.generation) ?: return false
        if (!start.sameDraft(current) || text.isBlank()) return false
        if (current.editRevision != null) {
            append(text)
            return false
        }
        val submit = auto && start.canAutoSend(current) && !historyBlocked() && !historyConflict &&
            !_manualCompacting.value && !isSubmitting && !backgroundStreams.isStreaming(sessionId)
        saveDraftText(mergeVoiceText(draft.text.value, text))
        if (submit) send(draft.text.value)
        return isSubmitting
    }
    private val conversationFlow = sessionRepository.observe(sessionId)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _loadingHistory = MutableStateFlow(true)
    var historyConflict by mutableStateOf(false)
        private set
    private var historyRefreshJob: Job? = null
    private var manuallySelectedModel = false

    init {
        refreshHistory(opening = true)
        viewModelScope.launch {
            combine(
                conversationFlow,
                snapshotFlow { !historyConflict && !isSubmitting },
                backgroundStreams.observe(sessionId).map { it.isStreaming }.distinctUntilChanged(),
                settingsFlow.map { it?.cloudSyncEnabled == true }.distinctUntilChanged(),
            ) { conversation, ready, streaming, syncEnabled ->
                conversation?.takeIf { syncEnabled && it.needsCloudBody && ready && !streaming }
                    ?.let { it.remoteContentRev to it.remoteVersion }
            }
                .distinctUntilChanged()
                .collect { key ->
                    if (key == null) return@collect
                    historyRefreshJob?.join()
                    if (!historyConflict && !isSubmitting && !backgroundStreams.isStreaming(sessionId) &&
                        settingsFlow.value?.cloudSyncEnabled == true && conversationFlow.value?.needsCloudBody == true
                    ) refreshHistory()
                }
        }
        // 运行时自校正：本会话流正常完成后，若开启了推理但助手消息无思考片段 → 提示。
        viewModelScope.launch {
            backgroundStreams.completions.collect { completion ->
                if (completion.sessionId != sessionId) return@collect
                maybeShowReasoningMismatchHint()
            }
        }
        viewModelScope.launch {
            memoryConsolidatedFlow.collect { (consolidatedSessionId, result) ->
                if (consolidatedSessionId == sessionId && !result.isEmpty) _memoryHint.value = result
            }
        }
        viewModelScope.launch {
            postProcessFailureFlow.collect { message -> _error.value = message }
        }
        contextCompactor?.let { compactor ->
            viewModelScope.launch {
                compactor.notices.collect { (noticeSessionId, message) ->
                    if (noticeSessionId == sessionId) _error.value = message
                }
            }
        }
        // 监听本会话官方流：实时提取最新 slides_create/slides_edit 版本通知已打开的编辑器，
        // 并在明确拒绝且服务端尚未建立 Run 时第一时间通知编辑器解锁。
        viewModelScope.launch {
            backgroundStreams.observe(sessionId).collect { streamState ->
                if (streamState.official && _conversationProviderKind.value == ProviderKind.MOLAGPT) {
                    val tools = streamState.inFlight?.fragments?.filterIsInstance<MessageFragment.ToolCall>().orEmpty()
                    for (tool in tools) {
                        val slidesId = tool.openableSlidesId() ?: continue
                        val rev = tool.serverTool?.slidesRevision
                        val (title, count) = SlidesPresentationSummary.parseToolMetadata(tool.serverTool?.metadata)
                        publishSlidesSummary(
                            SlidesPresentationSummary(
                                id = slidesId,
                                title = title,
                                slideCount = count,
                                revision = rev,
                                conversationId = SyncMapper.conversationIdOf(sessionId),
                            ),
                        )
                        if (rev != null && rev > 0) {
                            _liveSlidesRevisions.update { current ->
                                if ((current[slidesId] ?: 0) >= rev) current else current + (slidesId to rev)
                            }
                        }
                    }
                }
                val trackedRunId = _activeSlidesAiRunId.value
                if (trackedRunId != null && streamState.streamSessionId == trackedRunId && !streamState.active) {
                    val failure = localRunTerminalFailure(streamState, trackedRunId)
                    if (failure != null) {
                        _slidesRunFailure.value =
                            com.molagpt.app.feature.slides.SlidesEditorRunFailure(trackedRunId, failure)
                    }
                    _activeSlidesAiRunId.value = null
                }
            }
        }
    }

    /**
     * 双向自校正。声明（方言表 + 服务商能力表）可能是错的，回复本身是唯一的事实来源：
     * 开了却没思考 → 参数形状八成猜错了；关了却仍在思考 → 禁用参数没被接受，或这模型压根关不掉。
     * 后一条不依赖任何预先知道的方言，所以对没收录过的服务商一样管用。
     */
    private fun maybeShowReasoningMismatchHint() {
        val model = uiState.value.selectedModel ?: return
        // 仅对 BYOK 且已识别为推理的模型做自校正：MolaGPT 无用户可调设置，弹「去设置」只会打扰。
        if (model.providerKind != ProviderKind.BYOK) return
        val tc = model.thinkingConfig ?: return
        val baseUrl = uiState.value.providerBaseUrl
        val lastAssistant = uiState.value.messages.lastOrNull { it.role == Role.ASSISTANT } ?: return
        val hasThinking = lastAssistant.fragments.any {
            it is com.molagpt.app.core.model.MessageFragment.Thinking && it.text.isNotBlank()
        }
        // 有些模型隐藏思考文本却会上报 reasoning_tokens——据此判定「确实推理了」，避免误报。
        // 反向判定不能只看它：实测阶跃星辰返回了思考内容却把 reasoning_tokens 报成 0。
        val reasoningTokens = lastAssistant.metadata["reasoningTokens"]?.toIntOrNull() ?: 0
        val reasoned = hasThinking || reasoningTokens > 0

        if (!_useThinking.value) {
            // 已经知道关不掉的就别再提示了，用户已经看到「该模型无法关闭推理」。
            if (!reasoned || com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(tc, baseUrl)) {
                _reasoningMismatchHint.value = null
                return
            }
            markThinkingNotDisableable(model)
            _reasoningMismatchHint.value = ReasoningMismatchHint(ReasoningMismatchHint.Kind.NOT_DISABLED)
            return
        }

        // 仅开关类（无档位）不提示——本身就没有思考强度语义。
        if (com.molagpt.app.core.model.ThinkingKinds.resolveEffortLevels(tc, baseUrl).isEmpty()) return
        if (reasoned) {
            _reasoningMismatchHint.value = null
            return
        }
        val lowConf = !com.molagpt.app.core.model.ThinkingKinds.isHighConfidence(tc.detectSource) &&
            !tc.manualOverride
        _reasoningMismatchHint.value = ReasoningMismatchHint(
            kind = ReasoningMismatchHint.Kind.MISSING,
            lowConfidence = lowConf,
            canTurnOff = !com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(tc, baseUrl),
        )
    }

    /** 把「关不掉」这个观测结果落到模型配置上，下次直接按常开渲染，不再给一个点了没用的「关」。 */
    private fun markThinkingNotDisableable(model: ProviderModel) {
        val providerId = model.providerId.takeIf { it.isNotBlank() } ?: return
        viewModelScope.launch {
            runCatching { persistThinkingNotDisableable(providerId, model.id) }
        }
    }

    /** 新对话把旧格式或失效 BYOK 默认值一次性迁移为已经解析出的有效选择。 */
    private suspend fun persistReconciledDefaultIfNeeded() {
        val modelChanged = defaultModelId?.trim() != initialSelection.modelId
        val providerChanged = when (initialSelection.providerKind) {
            ProviderKind.BYOK -> defaultProviderId != initialSelection.providerId
            ProviderKind.MOLAGPT -> !defaultProviderId.isNullOrBlank()
        }
        if (defaultProviderKind == null || defaultProviderKind != initialSelection.providerKind ||
            modelChanged || providerChanged
        ) {
            runCatching {
                persistDefaultModel(
                    initialSelection.modelId,
                    initialSelection.providerKind,
                    initialSelection.providerId,
                )
            }
        }
    }

    /** 当前实际会话（而非全局默认）需要 MolaGPT 时才加载官方列表。 */
    private suspend fun ensureMolaModelsForCurrentProvider() {
        if (_conversationProviderKind.value != ProviderKind.MOLAGPT) return
        runCatching { molaModelLoader(false) }
            .onFailure { error -> _error.value = error.message ?: "模型列表刷新失败" }
    }

    private val controls = combine(
        _error, _authExpired, _enabledTools, _useThinking, _reasoningEffort, _reasoningMismatchHint,
    ) { values ->
        val error = values[0] as String?
        val authExpired = values[1] as Boolean
        val enabledTools = values[2] as EnabledTools
        val thinking = values[3] as Boolean
        val effort = values[4] as String
        @Suppress("UNCHECKED_CAST")
        val miss = values[5] as ReasoningMismatchHint?
        ChatControlState(error, authExpired, enabledTools, thinking, effort, miss)
    }

    /** 已启用的 MCP 服务器是否存在——门控对话内 MCP 工具开关，避免空配置时仍向模型暴露 MCP。 */
    private val hasMcpServersFlow: StateFlow<Boolean> = settingsFlow
        .map { s -> s?.byokMcpServers?.any { it.enabled } == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val providerState = combine(
        _conversationProviderId, _conversationProviderKind,
    ) { providerId, providerKind -> ConversationProviderState(providerId, providerKind) }

    /** 应用级角色列表（包含内置 + 用户自定义），供选择器展示。 */
    val personas: StateFlow<List<Persona>> = personaRepository
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 当前会话绑定的角色（仅 BYOK 生效）。personaId 为空时回退内置「通用助手」；随角色编辑/删除自动刷新。 */
    val activePersona: StateFlow<Persona?> = combine(
        _conversationPersonaId, personas,
    ) { id, all ->
        val target = id ?: Persona.BUILTIN_DEFAULT_ID
        all.firstOrNull { it.id == target } ?: all.firstOrNull { it.id == Persona.BUILTIN_DEFAULT_ID }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 切换当前会话角色：更新内存态并写本地会话 personaId（仅 BYOK 会话使用）。 */
    fun selectPersona(personaId: String?) {
        _conversationPersonaId.value = personaId
        viewModelScope.launch {
            sessionRepository.updatePersona(sessionId, personaId)
            ensureRoleGreeting(personaId)
        }
    }

    /**
     * 空白会话选中角色卡时，把卡里的开场白落成第一条助手消息。
     *
     * 备选开场白直接塞进重试版本栈：消息下方那条「‹ 1/3 ›」本来就能切，不必再造一套 UI。
     * 只在会话还完全空白时写，切角色、重进页面都不会多出一条。
     */
    private suspend fun ensureRoleGreeting(personaId: String?) {
        if (_conversationProviderKind.value != ProviderKind.BYOK) return
        val persona = personaId?.let { personaRepository.get(it) } ?: return
        val profile = persona.profile ?: return
        val greetings = (listOf(profile.greeting) + profile.alternateGreetings).filter { it.isNotBlank() }
        if (greetings.isEmpty()) return
        if (chatRepository.messageCount(sessionId) > 0) return

        val baseVars = buildPromptVariables(null, "", persona)
        val vars = baseVars.copy(
            characterName = profile.nickname.ifBlank { persona.name },
            username = baseVars.username ?: profile.userName.takeIf { it.isNotBlank() },
        )
        val texts = greetings.map { SystemPromptComposer.interpolate(it, vars) }
        val now = System.currentTimeMillis()
        val attempts = texts.map { text ->
            RetryAttempt(
                fragments = listOf(MessageFragment.Text(Ids.newFragmentId(), text)),
                rawText = text,
                model = null,
                modelDisplayName = persona.name,
                status = MessageStatus.COMPLETE.name,
            )
        }
        val message = ChatMessage(
            messageId = Ids.newMessageId(),
            sessionId = sessionId,
            role = Role.ASSISTANT,
            status = MessageStatus.COMPLETE,
            createdAt = now,
            updatedAt = now,
            rawText = texts.first(),
            fragments = attempts.first().fragments,
            metadata = buildMap {
                put(ChatMessageMetadataKeys.ROLE_GREETING, "1")
                put("modelDisplayName", persona.name)
                if (attempts.size > 1) {
                    put(RetryAttempts.KEY_ATTEMPTS, RetryAttempts.encode(attempts))
                    put(RetryAttempts.KEY_CURRENT, "0")
                }
            },
        )
        chatRepository.persistGreeting(message)
    }

    /**
     * 会话覆盖优先，否则跟随全局开关。
     *
     * 请求构造读这两个函数而不是下面的 StateFlow：`WhileSubscribed` 在没有订阅者时不更新，
     * 界面还没订阅上就发送会把「已开启」读成 false，记忆静默不生效且没有任何报错。
     */
    /** 记忆总开关。关掉时注入、回忆、学习一律不生效，不看任何子开关与会话覆盖。 */
    private fun memoryMasterEnabled(): Boolean =
        settingsFlow.value?.byokMemoryMasterEnabled == true

    private fun memoryAppliesTo(persona: Persona?, selectedPersonaId: String?): Boolean {
        if (selectedPersonaId != null && persona?.id != selectedPersonaId) return false
        return persona?.isRolePlay != true
    }

    private fun memoryAppliesHere(): Boolean = memoryAppliesTo(activePersona.value, _conversationPersonaId.value)

    private fun effectiveMemoryEnabled(): Boolean = memoryAppliesHere() && memoryMasterEnabled() &&
        (_conversationMemoryOverride.value ?: (settingsFlow.value?.byokMemoryEnabled == true))

    private fun effectiveRecallEnabled(): Boolean = memoryAppliesHere() && memoryMasterEnabled() &&
        (_conversationRecallOverride.value ?: (settingsFlow.value?.byokConversationRecallEnabled == true))

    /** 记忆总开关是否打开。关着时 composer 上那个 chip 不出现——它此刻什么也控制不了。 */
    val memoryAvailable: StateFlow<Boolean> = combine(
        settingsFlow, activePersona, _conversationPersonaId,
    ) { settings, persona, personaId ->
        settings?.byokMemoryMasterEnabled == true && memoryAppliesTo(persona, personaId)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** 本会话是否使用长期记忆。仅供 UI 订阅。 */
    val memoryEnabled: StateFlow<Boolean> = combine(
        _conversationMemoryOverride, settingsFlow, activePersona, _conversationPersonaId,
    ) { override, settings, persona, personaId ->
        memoryAppliesTo(persona, personaId) &&
            settings?.byokMemoryMasterEnabled == true &&
            (override ?: settings.byokMemoryEnabled)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** 本次请求实际会注入的记忆。会话内面板据此展示，与真正发出去的内容同源。 */
    private val _memoryProjection = MutableStateFlow(ByokMemoryProjection())
    val memoryProjection: StateFlow<ByokMemoryProjection> = _memoryProjection.asStateFlow()

    /**
     * 会话记忆开关。只在首轮发出之前可调（入口是 composer 的记忆 chip，有消息后即隐藏）：
     * 记忆是否参与必须在**开口之前**决定，说完再关已经晚了。
     *
     * 关掉时历史检索一并关掉。用户点掉「记忆」要的是这轮不留痕迹，
     * 只停注入却仍去翻旧对话不符合这个预期；打开则交还给全局开关，不替用户开他没开过的东西。
     */
    fun setMemoryEnabled(enabled: Boolean) {
        _conversationMemoryOverride.value = enabled
        _conversationRecallOverride.value = if (enabled) null else false
        viewModelScope.launch { persistMemoryOverrides() }
    }

    private suspend fun persistMemoryOverrides() {
        sessionRepository.updateByokMemoryEnabled(sessionId, _conversationMemoryOverride.value)
        sessionRepository.updateByokConversationRecallEnabled(sessionId, _conversationRecallOverride.value)
    }

    /** 刷新会话内面板要展示的注入内容。打开面板时调用，不在每帧重算。 */
    fun refreshMemoryProjection() {
        viewModelScope.launch { _memoryProjection.value = byokMemoryRepository.projection() }
    }

    /**
     * 整理完成提示。只在本会话仍打开时出现，用户点掉即止；
     * 不向消息历史插入伪造的助手内容——那会让记忆写入看起来像模型说过的话。
     *
     * 写入与待确认分开计数：只排了候选却说「已更新」，是在声称一件没发生的事。
     */
    private val _memoryHint = MutableStateFlow<ByokMemoryConsolidator.Result?>(null)
    val memoryHint: StateFlow<ByokMemoryConsolidator.Result?> = _memoryHint.asStateFlow()

    fun dismissMemoryHint() {
        _memoryHint.value = null
    }

    private val uiMetaCore = combine(
        controls, modelRefreshingFlow, _loadingHistory, providerState, conversationFlow,
    ) { controls, refreshing, loadingHistory, provider, conversation ->
        ChatUiMetaCore(
            controls, refreshing, loadingHistory, provider.providerId, provider.providerKind,
            conversation?.title?.takeIf { it.isNotBlank() } ?: "新对话", conversation?.needsCloudBody == true,
        )
    }

    private val uiMeta = combine(
        uiMetaCore, draft.attachments, editAttachments, _editingMessage, modelConfigLoadedFlow,
    ) { meta, pending, edited, editing, configLoaded ->
        ChatUiMeta(
            controls = meta.controls,
            pendingAttachments = if (editing == null) pending else edited,
            editingMessage = editing,
            isModelRefreshing = meta.isModelRefreshing,
            isLoadingHistory = meta.isLoadingHistory,
            needsCloudBody = meta.needsCloudBody,
            providerId = meta.providerId,
            providerKind = meta.providerKind,
            title = meta.title,
            isMolaModelConfigLoaded = configLoaded,
        )
    }

    private val compactionMarks = contextCompactor?.observeMarks(sessionId) ?: flowOf(emptyList())
    private val compactionProgress = contextCompactor?.progress(sessionId) ?: flowOf(null)
    private val compactionCost = contextCompactor?.observeCostUsd(sessionId) ?: flowOf(0.0)

    private val historyWithSpend = combine(
        chatRepository.observeMessages(sessionId),
        _conversationProviderKind,
        compactionMarks,
        compactionProgress,
        compactionCost,
    ) { history, kind, marks, progress, cost ->
        // 刚压缩完、记录还没从数据库读回时，由进度里的结果顶上，那一行不会闪一下。
        val finished = progress?.result?.takeIf { result -> marks.none { it.id == result.id } }
        HistoryState(
            messages = history,
            spend = com.molagpt.app.core.storage.ConversationSpendCalculator.from(history, kind, cost),
            compactions = if (finished != null) marks + finished else marks,
            compacting = progress?.takeIf { it.running },
            compactionCostUsd = cost,
        )
    }

    val uiState: StateFlow<ChatUiState> = combine(
        historyWithSpend,
        backgroundStreams.observe(sessionId),
        _selectedModel,
        uiMeta,
        modelsFlow,
    ) { historyState, streamState, model, meta, models ->
        val (history, spend, marks, compacting, compactionCost) = historyState
        val controls = meta.controls
        val pending = meta.pendingAttachments
        val visibleModels = models.filter { it.providerKind == meta.providerKind && it.supportsChat }
        val selectedModel = selectedModelFor(model, meta.providerId, visibleModels)
        val selectedModelId = selectedModel?.id ?: normalizeSavedModelId(model)
        val inFlight = streamState.inFlight
        // 生成中覆盖历史；结束落库后以 Room 为准，包含停止/失败时补写的统计。
        val merged = if (inFlight == null || (!streamState.isStreaming && history.any { it.messageId == inFlight.messageId })) history
        else (history.filterNot { it.messageId == inFlight.messageId } + inFlight)
        ChatUiState(
            sessionId = sessionId,
            title = meta.title,
            messages = merged,
            compactions = marks,
            compacting = compacting,
            compactionCostUsd = compactionCost,
            spend = spend,
            models = visibleModels,
            modelGroups = buildModelGroups(models),
            selectedModelId = selectedModelId,
            selectedModel = selectedModel,
            providerKind = meta.providerKind,
            hasMolaGptModels = models.any { it.providerKind == ProviderKind.MOLAGPT && it.supportsChat },
            hasByokModels = models.any { it.providerKind == ProviderKind.BYOK && it.supportsChat },
            isMolaModelConfigLoaded = meta.isMolaModelConfigLoaded,
            isModelRefreshing = meta.isModelRefreshing,
            isStreaming = streamState.isStreaming,
            activeRunId = streamState.streamSessionId.takeIf { streamState.active && streamState.official },
            recoveryStatus = inFlight?.metadata?.takeIf {
                streamState.isStreaming && it["pendingRecovery"] == "true"
            }?.get("pending"),
            inputEnabled = !streamState.isStreaming && !meta.isLoadingHistory && !meta.needsCloudBody,
            enabledTools = controls.enabledTools,
            useThinking = controls.useThinking,
            reasoningEffort = controls.reasoningEffort,
            providerBaseUrl = byokBaseUrlResolver(meta.providerId),
            reasoningMismatchHint = controls.reasoningMismatchHint,
            pendingAttachments = pending,
            editingMessage = meta.editingMessage,
            error = controls.error ?: streamState.error,
            authExpired = controls.authExpired,
            isLoadingHistory = meta.isLoadingHistory,
            needsCloudBody = meta.needsCloudBody,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState(sessionId, inputEnabled = false, isLoadingHistory = true))

    init {
        // 必须放在 uiState 声明之后：viewModelScope 默认 Main.immediate，launch 会同步执行到第一个挂起点，
        // 若在上方 init 里读 uiState，属性尚未初始化会 NPE 闪退。
        // 模型列表异步就绪 / 切换模型后，把推理开关与档位适配到当前模型
        // （覆盖「恢复会话早于模型加载」导致 adaptThinkingStateTo 从未运行、K3 常开态/档位未生效的场景）。
        viewModelScope.launch {
            combine(
                uiState.map { it.selectedModel }.distinctUntilChanged(),
                conversationFlow.map { it?.thinking }.distinctUntilChanged(),
                settingsFlow.map { it?.takeIf { s -> s.hasThinkingPreference }?.let { s -> s.useThinking to s.reasoningEffort } }
                    .distinctUntilChanged(),
            ) { model, saved, _ -> model to saved }.collect { (model, saved) ->
                if (saved != null && saved.updatedAt >= (conversationThinking?.updatedAt ?: 0)) {
                    conversationThinking = saved
                }
                model?.let { adaptThinkingStateTo(it) }
            }
        }
    }

    /** 把全量模型按阵营→提供商分组：若用户已配置 BYOK，则 BYOK 各提供商置顶，MolaGPT 随后；否则仅显示 MolaGPT。 */
    private fun buildModelGroups(models: List<ProviderModel>): List<ModelGroup> {
        val chatModels = models.filter { it.supportsChat }
        val groups = mutableListOf<ModelGroup>()
        val byokGroups = chatModels.filter { it.providerKind == ProviderKind.BYOK }
            .groupBy { it.providerId }
            .map { (providerId, list) ->
                ModelGroup(
                    kind = ProviderKind.BYOK,
                    providerId = providerId,
                    title = "自定义 API · ${list.firstOrNull()?.providerName ?: providerId}",
                    models = list,
                )
            }
        val molaGroup = chatModels.filter { it.providerKind == ProviderKind.MOLAGPT }
            .takeIf { it.isNotEmpty() }
            ?.let { ModelGroup(ProviderKind.MOLAGPT, null, "MolaGPT", it) }
        groups.addAll(byokGroups)
        molaGroup?.let { groups.add(it) }
        return groups
    }

    fun selectModel(modelId: String, providerId: String? = null) {
        val chatModels = modelsFlow.value.filter { it.supportsChat }
        val selected = chatModels.firstOrNull { it.id == modelId && (providerId == null || it.providerId == providerId) }
            ?: chatModels.firstOrNull { it.id == modelId }
            ?: return
        manuallySelectedModel = true
        _selectedModel.value = selected.id
        _conversationProviderId.value = selected.providerId
        _conversationProviderKind.value = selected.providerKind
        draft.byok = selected.providerKind == ProviderKind.BYOK
        adaptThinkingStateTo(selected)
        viewModelScope.launch {
            runCatching {
                persistDefaultModel(selected.id, selected.providerKind, selected.providerId)
            }
        }
    }

    /**
     * 需要展示/选用 MolaGPT 模型时调用：官方 config 未成功拉取过则触发刷新。
     * 当前 MolaGPT 会话缺少模型，或 BYOK 用户显式点击“加载 MolaGPT 模型”时使用。
     */
    fun ensureMolaModelsLoaded() {
        if (modelRefreshingFlow.value) return
        viewModelScope.launch {
            runCatching { molaModelLoader(false) }
                .onFailure { error -> _error.value = error.message ?: "模型列表刷新失败" }
        }
    }

    /**
     * 切换模型后把推理状态适配到新模型：
     * - 非推理模型（thinkingConfig==NONE 且不支持 reasoning_effort）：关闭推理。
     * - 有 effortLevels 的 kind：当前档位不在可选集时重置为该 kind 默认档位。
     * - 仅开/关的 kind（如 Kimi）：保留 useThinking，不强制档位。
     */
    private fun adaptThinkingStateTo(model: ProviderModel) {
        val tc = model.thinkingConfig
        if (model.providerKind == ProviderKind.MOLAGPT) {
            if (slidesComposer != null) return
            val choice = conversationThinking
            val legacy = settingsFlow.value?.takeIf { it.hasThinkingPreference }
            val enabled = choice?.enabled ?: legacy?.useThinking
                ?: (tc != null && tc.defaultEffort != "none")
            _useThinking.value = tc?.alwaysOn == true || (model.supportsThinking && enabled)
            if (tc != null) {
                _reasoningEffort.value = ThinkingKinds.resolveEffort(tc, choice?.effort ?: legacy?.reasoningEffort)
            }
            return
        }
        val kind = tc?.kind ?: com.molagpt.app.core.model.ThinkingParamKind.NONE
        if (tc == null || kind == com.molagpt.app.core.model.ThinkingParamKind.NONE) {
            if (!model.supportsReasoningEffort && !model.supportsThinking) {
                _useThinking.value = false
            } else if (model.supportsReasoningEffort && _reasoningEffort.value !in listOf("low", "medium", "high")) {
                _reasoningEffort.value = "medium"
            }
            return
        }
        // 常开推理（Kimi K3）：强制开启。
        val baseUrl = byokBaseUrlResolver(model.providerId)
        if (com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(tc, baseUrl)) {
            _useThinking.value = true
        }
        // 校验/回落都用 resolve*（含模型自定义档位），不能用方言模板——
        // 否则自定义档（如 ultra）会在模型切换时被误判越界而重置。
        val levels = com.molagpt.app.core.model.ThinkingKinds.resolveEffortLevels(tc, baseUrl)
        if (levels.isNotEmpty() && _reasoningEffort.value !in levels) {
            _reasoningEffort.value = com.molagpt.app.core.model.ThinkingKinds.resolveDefaultEffort(tc, baseUrl)
        }
    }

    fun refreshModels() {
        if (modelRefreshingFlow.value) return
        viewModelScope.launch {
            runCatching {
                withContext(dispatchers.io) {
                    molaModelLoader(true)
                }
            }.onFailure { e ->
                _error.value = e.message ?: "模型列表刷新失败"
            }
        }
    }

    private var lastModelStatusRefreshAt = System.currentTimeMillis()

    /**
     * 峰谷计价的档位随时段变，App 常驻后台时列表里的 `$` 会过时。打开模型菜单时，
     * 距上次刷新超过几分钟就静默重拉一次（与 Web 打开下拉时刷新同理）。失败不打扰用户。
     */
    fun refreshModelStatusIfStale() {
        val now = System.currentTimeMillis()
        if (!modelConfigLoadedFlow.value || modelRefreshingFlow.value) return
        if (now - lastModelStatusRefreshAt < MODEL_STATUS_STALE_MS) return
        lastModelStatusRefreshAt = now
        viewModelScope.launch {
            runCatching { withContext(dispatchers.io) { molaModelLoader(true) } }
        }
    }

    /** 已跳转登录页，清掉标记，下次再遇到时还能再跳。 */
    fun consumeAuthExpired() {
        _authExpired.value = false
    }

    fun setWebAccessTools(enabled: Boolean) {
        _enabledTools.value = _enabledTools.value.copy(network = enabled, steelBrowser = enabled)
    }

    fun setCodeTool(enabled: Boolean) {
        _enabledTools.value = _enabledTools.value.copy(codeExecution = enabled)
    }

    fun setUseThinking(enabled: Boolean) {
        val model = uiState.value.selectedModel
        val alwaysOn = model?.thinkingConfig?.let {
            com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(it, byokBaseUrlResolver(model.providerId))
        } == true
        if (alwaysOn && !enabled) return
        _useThinking.value = enabled
        rememberThinking()
        if (!enabled) dismissReasoningMismatchHint()
    }

    fun setReasoningEffort(effort: String) {
        _reasoningEffort.value = effort
        rememberThinking()
    }

    private fun rememberThinking() {
        val model = uiState.value.selectedModel ?: return
        if (model.providerKind != ProviderKind.MOLAGPT) return
        val choice = ConversationThinking(
            _useThinking.value, if (model.supportsReasoningEffort) _reasoningEffort.value else conversationThinking?.effort,
            maxOf(System.currentTimeMillis(), (conversationThinking?.updatedAt ?: 0) + 1),
        )
        conversationThinking = choice
        viewModelScope.launch {
            sessionRepository.updateThinking(sessionId, choice, openingIdentity)
            syncEngine.schedulePush(sessionId)
        }
    }

    fun dismissReasoningMismatchHint() {
        _reasoningMismatchHint.value = null
    }

    /** 运行时自校正：用户选择关闭推理。 */
    fun applyReasoningMissOff() {
        setUseThinking(false)
        dismissReasoningMismatchHint()
    }

    /**
     * 多选一次带回来的一批附件。逐个交给 [attachFile]——每个各自起协程、各自成条、各自成败，
     * 一个失败不影响其余。附件条按加入顺序排列。
     */
    fun attachFiles(uris: List<Uri>) {
        uris.forEach(::attachFile)
    }

    /**
     * 选取附件后即时处理：MolaGPT 走服务端上传；BYOK **立即把文件复制进本地托管目录**，
     * 之后一切读取都基于这份副本。
     *
     * 之前 BYOK 只存 `content://` URI 就算完成，重开 App 后 SAF 临时授权已失效，
     * 历史里的图片/PDF 会静默从请求中消失（见 [AttachmentStore] 的说明）。
     */
    fun attachFile(uri: Uri) {
        val tempId = Ids.newFragmentId()
        val attachments = currentAttachments
        draft.byok = _conversationProviderKind.value == ProviderKind.BYOK
        attachments.update { it + FileInfo(tempId, "正在读取附件", uploadStatus = UploadStatus.UPLOADING) }

        fun updateAttachment(transform: (FileInfo) -> FileInfo) {
            attachments.update { files -> files.map { if (it.id == tempId) transform(it) else it } }
        }

        viewModelScope.launch {
            val meta = withContext(dispatchers.io) { attachmentStore.probe(uri) }
            if (meta == null) {
                attachments.update { files -> files.filterNot { it.id == tempId } }
                _error.value = "无法读取所选附件"
                return@launch
            }
            if (attachments.value.none { it.id == tempId }) return@launch
            val (name, mime, size) = meta
            val isByokAttachment = _conversationProviderKind.value == ProviderKind.BYOK
            val rejectReason = if (isByokAttachment) AttachmentMime.unsupportedReason(mime, name) else null
            updateAttachment {
                it.copy(
                    name = name,
                    mimeType = mime,
                    sizeBytes = size.takeIf { bytes -> bytes >= 0 },
                    uploadStatus = if (rejectReason == null) UploadStatus.UPLOADING else UploadStatus.FAILED,
                )
            }
            if (rejectReason != null) {
                _error.value = rejectReason
                return@launch
            }
            if (isByokAttachment) {
                val relativePath = withContext(dispatchers.io) { attachmentStore.save(uri, meta) }
                if (relativePath == null) {
                    updateAttachment { it.copy(uploadStatus = UploadStatus.FAILED) }
                    _error.value = if (size > AttachmentStore.MAX_FILE_BYTES) {
                        "附件超过 ${AttachmentStore.MAX_FILE_BYTES / 1024 / 1024}MB 上限"
                    } else {
                        "附件保存失败，请重试"
                    }
                    return@launch
                }
                val url = AttachmentStore.displayUrl(appContext, relativePath)
                updateAttachment {
                    it.copy(url = url, localPath = relativePath, uploadStatus = UploadStatus.UPLOADED)
                }
                return@launch
            }
            val bytes = withContext(dispatchers.io) {
                runCatching { appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (bytes == null) {
                updateAttachment { it.copy(uploadStatus = UploadStatus.FAILED) }
                _error.value = "无法读取所选附件"
                return@launch
            }
            try {
                val conversationId = SyncMapper.conversationIdOf(sessionId)
                if (!openingIdentity.canReadOfficial || sessionRepository.identity.value != openingIdentity) return@launch
                val info = chatRepository.uploadFile(bytes, name, mime, conversationId, openingIdentity)
                updateAttachment {
                    info.copy(
                        id = tempId,
                        uploadStatus = if (!info.url.isNullOrBlank() || !info.sandboxPath.isNullOrBlank()) {
                            UploadStatus.UPLOADED
                        } else {
                            UploadStatus.FAILED
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                updateAttachment { it.copy(uploadStatus = UploadStatus.FAILED) }
            }
        }.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                updateAttachment { file ->
                    if (file.uploadStatus == UploadStatus.UPLOADING) {
                        file.copy(uploadStatus = UploadStatus.FAILED)
                    } else {
                        file
                    }
                }
            }
        }
    }

    fun attachImage(uri: Uri) = attachFile(uri)

    fun removeAttachment(id: String) {
        currentAttachments.update { files -> files.filterNot { it.id == id } }
    }

    /** 编辑用户消息：文案填入 Composer，附件回填待发送区；发送时截断该条及之后后重发。 */
    fun startEditUser(messageId: String) {
        if (historyBlocked() || isSubmitting || backgroundStreams.isStreaming(sessionId)) return
        val msg = uiState.value.messages.firstOrNull {
            it.messageId == messageId && it.role == Role.USER
        } ?: return
        val text = msg.metadata["displayContent"]?.takeIf { it.isNotBlank() }
            ?: msg.rawText.orEmpty().ifBlank {
                msg.fragments.filterIsInstance<com.molagpt.app.core.model.MessageFragment.Text>()
                    .joinToString("\n") { it.markdown }
            }
        editAttachments.value = msg.attachments.map { attachment ->
            val missing = attachment.localPath != null && !attachmentStore.exists(attachment.localPath)
            FileInfo(
                id = attachment.id,
                name = attachment.name,
                mimeType = attachment.mimeType,
                sizeBytes = attachment.sizeBytes,
                url = AttachmentStore.displayUrl(appContext, attachment.localPath)
                    ?: attachment.thumbnailUrl
                    ?: attachment.remoteUrl,
                localPath = attachment.localPath,
                sandboxPath = attachment.sandboxPath,
                uploadStatus = if (missing || attachment.unavailable) UploadStatus.MISSING else UploadStatus.UPLOADED,
            )
        }
        _editingMessage.value = EditingUserMessage(
            messageId = msg.messageId,
            createdAt = msg.createdAt,
            text = text,
            revision = System.currentTimeMillis(),
        )
        _error.value = null
    }

    fun cancelEdit() {
        if (isSubmitting || _editingMessage.value == null) return
        _editingMessage.value = null
        editAttachments.value = emptyList()
    }

    fun send(text: String) {
        if (historyBlocked()) return
        val bodyVersion = conversationFlow.value?.bodyVersion
        val editing = _editingMessage.value
        val typed = (if (editing == null) draft.text.value else text).trim()
        val attachments = currentAttachments.value
        if (isSubmitting || backgroundStreams.isStreaming(sessionId)) return
        if ((typed.isEmpty() && attachments.isEmpty()) || attachments.any { !it.isReadyToSend }) return
        val content = withQuote(_quote.value, typed)
        // 手动压缩还没写完检查点时发送，两边会各自压一遍。
        if (_manualCompacting.value) return
        val visibleModels = modelsFlow.value.filter { it.providerKind == _conversationProviderKind.value && it.supportsChat }
        val selectedModel = selectedModelFor(_selectedModel.value, _conversationProviderId.value, visibleModels)
            ?: return
        val slides = slidesComposer
        if (slides != null && (selectedModel.providerKind != ProviderKind.MOLAGPT || selectedModel.molaGptModelKey !in slides.models)) {
            _error.value = "请选择支持 PPT 制作的 MolaGPT 模型"
            return
        }
        val modelId = selectedModel.id
        _selectedModel.value = modelId
        _error.value = null

        // 非视觉 BYOK 模型上传图片时，必须开启外挂视觉工具，否则上游 API 会拒收 image_url。
        val hasImageAttachment = attachments.any {
            AttachmentMime.isImage(AttachmentMime.resolve(it.mimeType, it.name))
        }
        if (selectedModel.providerKind == ProviderKind.BYOK &&
            hasImageAttachment &&
            selectedModel.supportsVision != true &&
            settingsFlow.value?.visionProxyEnabled != true
        ) {
            _error.value = "当前 BYOK 模型不支持视觉输入，请在「BYOK 工具」设置中开启外挂视觉，或切换到支持视觉的模型"
            return
        }
        // 服务端关了游客聊天：不发出去（发了只会落库一条用户消息再吃 403），直接去登录。
        if (selectedModel.loginRequired) {
            _authExpired.value = true
            return
        }

        val submittedDraftRevision = draft.textRevision
        isSubmitting = true
        viewModelScope.launch {
            try {
                if (selectedModel.providerKind == ProviderKind.MOLAGPT &&
                    chatRepository.hasUnsettledOfficialRun(sessionId)
                ) {
                    _error.value = "上一条回答正在恢复或收尾，请稍候再发送"
                    return@launch
                }
                val historyBeforeEdit = editing?.let { edit ->
                    uiState.value.messages.filter { it.createdAt < edit.createdAt }
                }
                // 编辑重发：先把当前整条时间线存为一个历史分支（可切回），再截断重发。
                // 分支元数据要挂到下面新建的用户消息上——被编辑的那条马上就被删了。
                val editSnapshotMeta = editing?.let { chatRepository.snapshotBeforeEdit(sessionId, it.messageId) }
                // 看「用户说过几句」而不是总条数：角色会话开场就有一条助手开场白，
                // 用总条数判断会让首轮标题永远生成不出来。
                val shouldGenerateTitle = historyBeforeEdit?.none { it.role == Role.USER }
                    ?: (chatRepository.userMessageCount(sessionId) == 0)
                val titleSeed = typed.ifBlank { attachments.firstOrNull()?.name ?: "附件" }
                val allowed = sessionRepository.ensure(
                    sessionId = sessionId,
                    title = titleFallback(titleSeed),
                    model = modelId,
                    providerId = selectedModel.providerId,
                    providerKind = selectedModel.providerKind,
                    personaId = _conversationPersonaId.value.takeIf { selectedModel.providerKind == ProviderKind.BYOK },
                    scope = openingIdentity,
                )
                if (!allowed) {
                    _error.value = "登录状态已变化，请重试"
                    return@launch
                }
                sessionRepository.updateModel(sessionId, modelId, selectedModel.providerId, selectedModel.providerKind, openingIdentity)
                if (selectedModel.providerKind == ProviderKind.MOLAGPT) {
                    conversationThinking?.let { sessionRepository.updateThinking(sessionId, it, openingIdentity) }
                }
                // 会话行到这里才第一次落库。用户在首轮之前关掉的记忆开关必须跟着写进去——
                // 否则进程重建后它会退回全局开关，用户以为关着的记忆又开了。
                persistMemoryOverrides()
                _conversationProviderId.value = selectedModel.providerId
                _conversationProviderKind.value = selectedModel.providerKind
                val now = System.currentTimeMillis()
                val storedReady = attachments
                    .map { file ->
                        val managed = !file.localPath.isNullOrBlank()
                        Attachment(
                            id = file.id,
                            name = file.name,
                            mimeType = AttachmentMime.resolve(file.mimeType, file.name),
                            localPath = file.localPath,
                            // 托管附件不落 remoteUrl/thumbnailUrl：显示用的 file:// 是绝对路径，跨安装即失效。
                            remoteUrl = file.url.takeUnless { managed },
                            thumbnailUrl = file.url.takeUnless { managed },
                            sandboxPath = file.sandboxPath,
                            label = AttachmentMime.label(file.mimeType, file.name),
                            sizeBytes = file.sizeBytes,
                        )
                    }
                val prepared = if (selectedModel.providerKind == ProviderKind.BYOK) {
                    withContext(dispatchers.io) { prepareByokAttachments(storedReady) }
                } else {
                    PreparedAttachments(storedReady, buildSandboxHint(storedReady))
                }
                val requestReady = prepared.attachments
                val sendContent = prepared.hint?.let { appendHiddenSystemHint(content, it) } ?: content
                val messageMetadata = buildMap {
                    if (sendContent != content) {
                        put("sendContent", sendContent)
                        put("displayContent", content)
                    }
                    editSnapshotMeta?.let { put(EditSnapshots.KEY, it) }
                }
                val userMsg = ChatMessage(
                    messageId = Ids.newMessageId(),
                    sessionId = sessionId,
                    role = Role.USER,
                    status = MessageStatus.COMPLETE,
                    createdAt = now,
                    updatedAt = now,
                    rawText = content,
                    fragments = if (content.isBlank()) {
                        emptyList()
                    } else {
                        listOf(com.molagpt.app.core.model.MessageFragment.Text(Ids.newFragmentId(), content))
                    },
                    attachments = storedReady,
                    metadata = messageMetadata,
                )
                if (chatRepository.persistUserMessage(userMsg, editing?.messageId, openingIdentity, bodyVersion) == null) {
                    _error.value = "对话历史已更新，请重试"
                    return@launch
                }
                if (editing != null) {
                    _editingMessage.value = null
                    editAttachments.value = emptyList()
                } else {
                    val sentIds = attachments.mapTo(hashSetOf()) { it.id }
                    draft.attachments.update { files -> files.filterNot { it.id in sentIds } }
                    if (draft.clearText(submittedDraftRevision)) savedState["draftText"] = ""
                }
                _quote.value = null
                startStream(
                    bodyVersion = bodyVersion,
                    modelId = modelId,
                    latestUserMessage = userMsg.copy(attachments = requestReady),
                    generateTitleOnFinish = shouldGenerateTitle,
                    historyOverride = historyBeforeEdit,
                    slidesMode = slides?.mode,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _error.value = error.message ?: "发送失败"
            } finally {
                isSubmitting = false
            }
        }
    }

    private fun appendHiddenSystemHint(content: String, hint: String): String =
        if (content.isBlank()) {
            "✝[系统提示: $hint]✝"
        } else {
            "$content\n\n✝[系统提示: $hint]✝"
        }

    private val attachmentAssembler = ChatAttachmentAssembler(attachmentStore, documentExtractor)

    private fun buildSandboxHint(attachments: List<Attachment>): String? =
        attachmentAssembler.buildSandboxHint(attachments)

    private fun prepareByokAttachments(attachments: List<Attachment>): PreparedAttachments =
        attachmentAssembler.prepareByokAttachments(attachments)

    private fun hydrateByokAttachments(attachments: List<Attachment>): List<Attachment> =
        attachmentAssembler.hydrateByokAttachments(attachments)

    /** 重发：保留旧答案为一个版本，重新生成一版并切到新版本（可在版本间切换）。
     *  [overrideModel] 非空表示按菜单选中的提供商和模型重试。 */
    fun regenerateLast(overrideModel: ProviderModel? = null) {
        if (historyBlocked() || isSubmitting || backgroundStreams.isStreaming(sessionId) || _manualCompacting.value) return
        val msgs = uiState.value.messages
        // MolaGPT 对齐 Web：只有停在最新编辑版本时才能重试（对应 Web 的「只能重试最新一条回答」）。
        // 历史快照是冻结的，在其上重生成会在切换分支后丢失（改动无处保存）。BYOK 无此限制——
        // navEditSnapshot 的 persistBack 会把改动写回该分支。
        if (_conversationProviderKind.value == ProviderKind.MOLAGPT && onHistoricalEditBranch(msgs)) {
            _error.value = "请先切换到最新版本，再重新生成"
            return
        }
        val lastAssistantIdx = msgs.indexOfLast { it.role == Role.ASSISTANT }
        if (lastAssistantIdx < 0) return
        val lastAssistant = msgs[lastAssistantIdx]
        val selected = overrideModel ?: uiState.value.selectedModel ?: return
        val slides = slidesComposer
        if (slides != null && (selected.providerKind != ProviderKind.MOLAGPT || selected.molaGptModelKey !in slides.models)) {
            _error.value = "请选择支持 PPT 制作的 MolaGPT 模型"
            return
        }
        val modelId = selected.id
        lastAssistant.fragments.filterIsInstance<MessageFragment.Error>().lastOrNull()
            ?.let { error ->
                val previousProvider = error.providerId ?: conversationFlow.value?.providerId
                val previousModel = lastAssistant.model.takeIf { previousProvider == null || previousProvider == selected.providerId }
                error.retryBlock(modelId, previousModel)
            }?.let { message ->
                _error.value = message
                return
            }
        _selectedModel.value = modelId
        // 已有版本则全部带上；否则把现有答案作为 v0。
        val prior = RetryAttempts.decode(lastAssistant.metadata[RetryAttempts.KEY_ATTEMPTS])
            .ifEmpty { listOf(attemptOf(lastAssistant)) }
        val anchorRunId = lastAssistant.metadata[SyncMapper.META_STREAM_RUN]?.let { raw ->
            runCatching {
                kotlinx.serialization.json.Json.parseToJsonElement(raw)
                    .let { it as? kotlinx.serialization.json.JsonObject }
                    ?.get("id")
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            }.getOrNull()
        }
        val historyForRetry = msgs.take(lastAssistantIdx)
        val bodyVersion = conversationFlow.value?.bodyVersion
        isSubmitting = true
        viewModelScope.launch {
            try {
                if (selected.providerKind == ProviderKind.MOLAGPT &&
                    chatRepository.hasUnsettledOfficialRun(sessionId)
                ) {
                    _error.value = "上一条回答正在恢复或收尾，请稍候再重试"
                    return@launch
                }
                sessionRepository.updateModel(
                    sessionId,
                    modelId,
                    selected.providerId,
                    selected.providerKind,
                    openingIdentity,
                )
                _conversationProviderId.value = selected.providerId
                _conversationProviderKind.value = selected.providerKind
                adaptThinkingStateTo(selected)
                if (!chatRepository.deleteMessagesFrom(sessionId, lastAssistant.messageId, openingIdentity, bodyVersion)) return@launch
                startStream(modelId, priorAttempts = prior, historyOverride = historyForRetry, bodyVersion = bodyVersion,
                    providerModelOverride = selected, slidesMode = slides?.mode, anchorRunId = anchorRunId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _error.value = error.message ?: "重新生成失败"
            } finally {
                isSubmitting = false
            }
        }
    }

    /**
     * 编辑一条回答：把改写后的文本存成一个新版本，随时能切回模型原本写的那一版。
     * **不重新请求模型**——这是「编辑回答」，不是「重新生成」。
     */
    fun editAssistant(messageId: String, text: String) {
        if (historyBlocked() || isSubmitting || backgroundStreams.isStreaming(sessionId)) return
        // 仅 BYOK：MolaGPT 会话与网页端双向同步，改回答要连同那边的版本语义一起想清楚，
        // 不在这次范围内。用户消息编辑、重试、EditSnapshots 两个阵营都照旧。
        if (_conversationProviderKind.value != ProviderKind.BYOK) return
        val msg = uiState.value.messages.firstOrNull { it.messageId == messageId } ?: return
        if (msg.role != Role.ASSISTANT) return
        val body = text.trim()
        if (body.isEmpty() || body == msg.rawText?.trim()) return

        val prior = RetryAttempts.decode(msg.metadata[RetryAttempts.KEY_ATTEMPTS])
            .ifEmpty { listOf(attemptOf(msg)) }
        // 编辑版只留正文：思考过程与工具卡片属于模型那一次真实生成，挂在人改过的文本下面会误导。
        // 原版完整躺在版本栈里，切回去就都在。
        val edited = RetryAttempt(
            fragments = listOf(MessageFragment.Text(Ids.newFragmentId(), body)),
            rawText = body,
            model = msg.model,
            modelDisplayName = msg.metadata["modelDisplayName"],
            status = MessageStatus.COMPLETE.name,
        )
        val all = prior + edited
        val updated = msg.copy(
            fragments = edited.fragments,
            rawText = body,
            status = MessageStatus.COMPLETE,
            updatedAt = System.currentTimeMillis(),
            metadata = (msg.metadata - RetryAttempts.statsKeys) + mapOf(
                RetryAttempts.KEY_ATTEMPTS to RetryAttempts.encode(all),
                RetryAttempts.KEY_CURRENT to all.lastIndex.toString(),
            ) - ChatMessageMetadataKeys.WIRE_HISTORY,
        )
        val bodyVersion = conversationFlow.value?.bodyVersion
        viewModelScope.launch {
            if (chatRepository.updateMessage(updated, openingIdentity, bodyVersion)) {
                backgroundStreams.updateInFlight(sessionId, updated)
                syncEngine.schedulePush(sessionId)
            }
        }
    }

    /** 切换用户消息的编辑分支（delta = -1/+1）：整体换回该分支的时间线。 */
    fun navEditSnapshot(messageId: String, delta: Int) {
        if (historyBlocked() || isSubmitting || backgroundStreams.isStreaming(sessionId)) return
        // BYOK 纯本地、无 Web 冻结快照的约束，离开历史分支时把改动写回该分支（分支可独立编辑）；
        // MolaGPT 保持 Web 语义，历史分支冻结。
        val persistBack = _conversationProviderKind.value == ProviderKind.BYOK
        val bodyVersion = conversationFlow.value?.bodyVersion
        viewModelScope.launch {
            if (chatRepository.navigateEditSnapshot(sessionId, messageId, delta, persistBack, openingIdentity, bodyVersion)) {
                // 时间线整体换过、消息 id 已重建，旧的 in-flight 帧再叠加就会多出一条。
                backgroundStreams.clearCompletedInFlight(sessionId)
                syncEngine.schedulePush(sessionId)
            }
        }
    }

    /** 是否停在某条用户消息的历史编辑分支上（非最新版）。position == total 表示停在最新版。 */
    private fun onHistoricalEditBranch(msgs: List<ChatMessage>): Boolean {
        val edited = msgs.lastOrNull {
            it.role == Role.USER && EditSnapshots.view(it.metadata[EditSnapshots.KEY]) != null
        } ?: return false
        val view = EditSnapshots.view(edited.metadata[EditSnapshots.KEY]) ?: return false
        return view.position < view.total
    }

    /** 在重试版本间切换（delta = -1/+1）。改 in-flight 帧并落库,头部模型名随版本变化。 */
    fun navVersion(messageId: String, delta: Int) {
        // 生成中禁止切换：与 navEditSnapshot、Web 一致，否则切换写库会与流式写入相互覆盖。
        if (historyBlocked() || isSubmitting || backgroundStreams.isStreaming(sessionId)) return
        val msg = uiState.value.messages.firstOrNull { it.messageId == messageId } ?: return
        val attempts = RetryAttempts.decode(msg.metadata[RetryAttempts.KEY_ATTEMPTS])
        if (attempts.size <= 1) return
        val current = msg.metadata[RetryAttempts.KEY_CURRENT]?.toIntOrNull() ?: attempts.lastIndex
        val next = (current + delta).coerceIn(0, attempts.lastIndex)
        if (next == current) return
        val v = attempts[next]
        val modelDisplayName = v.modelDisplayName
        val meta = msg.metadata.toMutableMap().apply {
            keys.removeAll(RetryAttempts.statsKeys)
            putAll(RetryAttempts.statsMetadata(v))
            put(RetryAttempts.KEY_CURRENT, next.toString())
            if (modelDisplayName != null) put("modelDisplayName", modelDisplayName) else remove("modelDisplayName")
            // 线格式快照只对写下它的那一版成立。切到别的版本还留着它，下一轮发出去的就会是
            // 屏幕上没显示的那段回答——原样回放必须跟着版本一起作废。
            keys.removeAll(ChatMessageMetadataKeys.WIRE_HISTORY)
        }
        val updated = msg.copy(
            fragments = v.fragments,
            rawText = v.rawText,
            model = v.model,
            status = runCatching { MessageStatus.valueOf(v.status) }.getOrDefault(MessageStatus.COMPLETE),
            metadata = meta,
        )
        val bodyVersion = conversationFlow.value?.bodyVersion
        viewModelScope.launch {
            if (chatRepository.updateMessage(updated, openingIdentity, bodyVersion)) {
                backgroundStreams.updateInFlight(sessionId, updated)
                syncEngine.schedulePush(sessionId)
            }
        }
    }

    private fun attemptOf(m: ChatMessage): RetryAttempt = RetryAttempts.from(m)

    fun stop() {
        backgroundStreams.stop(sessionId)
    }

    // ── 上下文用量与手动压缩（仅 BYOK） ──

    private val _manualCompacting = MutableStateFlow(false)
    private var compactJob: Job? = null

    /** 输入框旁的上下文用量；非 BYOK 或还没有任何可显示的数字时为 null。 */
    val contextUsage: StateFlow<ContextUsage?> = combine(uiState, settingsFlow, _manualCompacting) { state, settings, manual ->
        contextUsageOf(state, settings ?: AppSettings(), manual)
    }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun contextUsageOf(state: ChatUiState, settings: AppSettings, manual: Boolean): ContextUsage? {
        if (contextCompactor == null || state.providerKind != ProviderKind.BYOK) return null
        val model = state.selectedModel?.takeIf { it.providerKind == ProviderKind.BYOK } ?: return null
        val window = com.molagpt.app.core.model.ModelContextWindows.resolveOrDefault(model.id, model.contextWindow)
        val measured = state.messages.lastOrNull { message ->
            message.role == Role.ASSISTANT &&
                message.status == MessageStatus.COMPLETE &&
                message.metadata[ChatMessageMetadataKeys.CONTEXT_TOKENS] != null
        }
        val latest = state.compactions.maxByOrNull { it.createdAt }
        // 压缩发生在最近一次实测之后：实测值描述的是已被替换掉的上下文，改用压缩时的估算。
        val (tokens, approximate) = when {
            latest != null && latest.createdAt > (measured?.updatedAt ?: 0L) -> latest.tokensAfter to true
            measured != null -> measured.metadata[ChatMessageMetadataKeys.CONTEXT_TOKENS]?.toIntOrNull() to false
            else -> null to false
        }
        val compacting = manual || state.compacting != null
        if (tokens == null && !compacting) return null
        return ContextUsage(
            tokens = tokens,
            window = window,
            approximate = approximate,
            autoCompaction = settings.contextCompactionEnabled,
            compactions = state.compactions,
            latestCoveredMessages = latest?.let { mark ->
                state.messages.indexOfFirst { it.messageId == mark.anchorMessageId }.takeIf { it >= 0 }?.plus(1)
            },
            compactionCostUsd = state.compactionCostUsd,
            compacting = compacting,
            progress = state.compacting,
            manualCompacting = manual,
            replying = state.isStreaming,
        )
    }

    /** 手动压缩较早的对话。失败原因经压缩器的提示流显示在输入框上方。 */
    fun compactContext() {
        val compactor = contextCompactor ?: return
        if (_manualCompacting.value || backgroundStreams.isStreaming(sessionId)) return
        val model = uiState.value.selectedModel?.takeIf { it.providerKind == ProviderKind.BYOK } ?: return
        val history = uiState.value.messages
        val rolePlay = activePersona.value?.isRolePlay == true
        _error.value = null
        _manualCompacting.value = true
        compactJob = viewModelScope.launch {
            try {
                compactor.compactNow(sessionId, model.providerId, model.id, history, rolePlay)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "对话压缩失败：${e.message ?: e.javaClass.simpleName}"
            } finally {
                _manualCompacting.value = false
                compactJob = null
            }
        }
    }

    /** 停止正在进行的压缩。发送前的自动压缩被停止时，这条消息照原样发送。 */
    fun cancelCompaction() {
        contextCompactor?.cancel(sessionId)
        compactJob?.cancel()
    }

    fun setAutoCompaction(enabled: Boolean) {
        viewModelScope.launch { runCatching { persistAutoCompaction(enabled) } }
    }

    private suspend fun startStream(
        modelId: String,
        latestUserMessage: ChatMessage? = null,
        /** 仅首轮为 true：本轮答完后由后台流管理器起标题（重试/重生成不改已有标题）。 */
        generateTitleOnFinish: Boolean = false,
        priorAttempts: List<RetryAttempt> = emptyList(),
        historyOverride: List<ChatMessage>? = null,
        bodyVersion: Long?,
        providerModelOverride: ProviderModel? = null,
        slidesMode: SlidesChatMode? = null,
        anchorRunId: String? = null,
    ): String? {
        val storedHistory = if (_conversationProviderKind.value == ProviderKind.MOLAGPT) {
            chatRepository.allMessages(sessionId)
        } else historyOverride ?: uiState.value.messages
        val historySnapshot = storedHistory.filter { it.role != Role.SYSTEM }
        val history = if (latestUserMessage == null) {
            historySnapshot
        } else {
            historySnapshot.filterNot { it.messageId == latestUserMessage.messageId } + latestUserMessage
        }
        val assistantId = Ids.newMessageId()
        val streamSessionId = Ids.newSessionId()
        val providerModel = providerModelOverride ?: modelsFlow.value.firstOrNull {
            it.id == modelId &&
                it.providerKind == _conversationProviderKind.value &&
                (_conversationProviderId.value == null || it.providerId == _conversationProviderId.value)
        } ?: modelsFlow.value.firstOrNull {
            it.id == modelId && it.providerKind == _conversationProviderKind.value
        }
        val modelDisplayName = providerModel?.displayName ?: modelId
        val settings = settingsFlow.value ?: AppSettings()
        val skills = if (_conversationProviderKind.value == ProviderKind.BYOK && providerModel?.supportsToolCalling == true) {
            enabledSkills(skillRepository.skills.value, settings.disabledSkillIds)
        } else emptyList()
        val requestTools = resolveRequestTools(providerModel).copy(skills = skills.isNotEmpty())
        // 角色注入：仅 BYOK 模型，把当前角色的 system prompt（插值后）作为首条 system 消息 prepend。
        // 官方账号模型不注入（服务端已有系统提示 + 个性化记忆）。该 system 消息不落库，仅用于本次请求。
        val effectiveKind = providerModel?.providerKind ?: _conversationProviderKind.value
        // 已被压缩的消息不会发出去，附件也就不必重新编码。
        val coverage = if (effectiveKind == ProviderKind.BYOK) {
            runCatching { contextCompactor?.coverage(sessionId, history) }.getOrNull()
        } else {
            null
        }
        val requestHistory = if (effectiveKind == ProviderKind.BYOK) {
            withContext(dispatchers.io) {
                history.map { message ->
                    if (message.attachments.isEmpty() || coverage?.coveredIds?.contains(message.messageId) == true) {
                        message
                    } else {
                        message.copy(attachments = hydrateByokAttachments(message.attachments))
                    }
                }
            }
        } else {
            history
        }
        val visualAnswers = (settingsFlow.value ?: AppSettings()).visualAnswersEnabled
        val messages = if (effectiveKind == ProviderKind.BYOK) {
            val vars = buildPromptVariables(providerModel, modelDisplayName)
            // 角色卡（酒馆）走完整组装：人设分段、示例对话、世界书按位置插入。
            // 普通助手角色仍是「一段 system 提示」那条老路，没必要为它跑一遍匹配器。
            val role = buildRolePrompt(vars, requestHistory, streamSessionId)
            val personaText = role?.systemPrompt ?: SystemPromptComposer.compose(
                personaPrompt = activePersona.value?.systemPrompt,
                conversationPrompt = _conversationSystemPrompt.value,
                mode = _conversationSystemPromptMode.value,
                vars = vars,
            )
            // 顺序固定为 角色提示 → 会话提示 → 记忆块 → 记忆使用规则 → 可视化协议：
            // 记忆是背景数据，必须排在角色定义之后，不能反过来影响助手身份。
            // 可视化协议是这台设备能渲染什么，与桌面端一样放在最后。
            val sysText = listOfNotNull(
                personaText?.takeIf { it.isNotBlank() },
                buildMemoryContext(requestTools),
                skillCatalogForPrompt(skills),
                VisualAnswerPrompt.TEXT.takeIf { visualAnswers },
            ).joinToString("\n\n").takeIf { it.isNotBlank() }
            val body = applyRolePlan(requestHistory, role?.plan)
            if (sysText != null) listOf(systemMessage(sysText)) + body else body
        } else {
            requestHistory
        }
        val thinkingCfg = providerModel?.thinkingConfig
        val baseUrl = byokBaseUrlResolver(providerModel?.providerId ?: _conversationProviderId.value)
        val alwaysOnThinking = thinkingCfg?.let { com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(it, baseUrl) } == true
        val effectiveEffort = thinkingCfg?.let {
            com.molagpt.app.core.model.ThinkingKinds.resolveEffort(it, _reasoningEffort.value, baseUrl)
        } ?: _reasoningEffort.value
        val isRegen = priorAttempts.isNotEmpty()
        val runSeed = if (effectiveKind == ProviderKind.MOLAGPT && settings.cloudSyncEnabled && openingIdentity.canSync) {
            val lastUser = history.lastOrNull { it.role == Role.USER }
            val convTitle = conversationFlow.value?.title?.takeIf { it.isNotBlank() && it != "新对话" }
            kotlinx.serialization.json.buildJsonObject {
                put("kind", kotlinx.serialization.json.JsonPrimitive(if (isRegen) "retry" else "turn"))
                if (lastUser != null) {
                    put("user_message", kotlinx.serialization.json.buildJsonObject {
                        put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                        put("content", kotlinx.serialization.json.JsonPrimitive(
                            lastUser.metadata["sendContent"]?.takeIf { it.isNotBlank() } ?: lastUser.rawText.orEmpty(),
                        ))
                        put("timestamp", kotlinx.serialization.json.JsonPrimitive(lastUser.createdAt))
                    })
                }
                put("assistant_timestamp", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis()))
                put("model", kotlinx.serialization.json.JsonPrimitive(modelId))
                put("model_label", kotlinx.serialization.json.JsonPrimitive(modelDisplayName))
                if (!anchorRunId.isNullOrBlank()) put("anchor_run_id", kotlinx.serialization.json.JsonPrimitive(anchorRunId))
                put("anchor_count", kotlinx.serialization.json.JsonPrimitive(history.size))
                if (convTitle != null) put("conversation_title", kotlinx.serialization.json.JsonPrimitive(convTitle))
            }
        } else null
        val request = ChatRequest(
            modelId = modelId,
            modelDisplayName = modelDisplayName,
            providerId = providerModel?.providerId ?: _conversationProviderId.value ?: ProviderIds.MOLAGPT,
            providerKind = providerModel?.providerKind ?: _conversationProviderKind.value,
            messages = messages,
            sessionId = sessionId,
            streamSessionId = streamSessionId,
            conversationId = SyncMapper.conversationIdOf(sessionId),
            useThinking = _useThinking.value || alwaysOnThinking,
            reasoningEffort = effectiveEffort,
            enabledTools = requestTools,
            rolePlay = effectiveKind == ProviderKind.BYOK && activePersona.value?.isRolePlay == true,
            contextCheckpointId = coverage?.checkpointId,
            availableSkills = skills,
            visualAnswers = visualAnswers,
            slidesMode = slidesMode?.takeIf { effectiveKind == ProviderKind.MOLAGPT },
            runSeed = runSeed,
            isRegen = isRegen,
        )
        if (!backgroundStreams.start(request, assistantId, throttleMs, priorAttempts, generateTitleOnFinish, openingIdentity, bodyVersion)) {
            _error.value = "当前对话暂时无法发送，请重试"
            return null
        }
        return streamSessionId
        // 说明：流正常结束后 manager 保留最终 in-flight 帧；combine 的合并逻辑按 messageId 去重，
        // Room 落库的同一条消息不会与之重复显示，也避免“清空→回灌”的瞬时闪烁。
    }

    /**
     * 本次请求的记忆上下文：记忆块 + （工具真的挂上时的）使用规则。
     *
     * 会话记忆关闭时返回 null，请求里连一个字都不会带——这是「关闭」对用户的承诺。
     * 使用规则跟随 [requestTools] 而非全局开关：不支持工具调用的模型挂不上工具，
     * 教它调用不存在的工具只会换来一段道歉。
     */
    private suspend fun buildMemoryContext(requestTools: EnabledTools): String? {
        val memoryOn = effectiveMemoryEnabled()
        val block = if (memoryOn) byokMemoryRepository.projection().also { _memoryProjection.value = it }.block else ""
        val rules = ByokMemoryProjector.usageRules(
            memoryTools = requestTools.memory,
            recallTool = requestTools.conversationRecall,
        )
        val topics = if (requestTools.memory) {
            byokMemoryRepository.topics().joinToString(separator = "；", limit = 16, truncated = "") {
                "${it.group} / ${it.title}"
            }.takeIf { it.isNotBlank() }?.let { "已有记忆主题：$it。保存时优先沿用最匹配的主题。" }.orEmpty()
        } else {
            ""
        }
        return listOf(block, rules, topics).filter { it.isNotBlank() }.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    /**
     * 角色卡的提示词组装。只有导入过角色卡、且卡里确实有角色扮演内容的角色才走这条路；
     * 普通助手角色（一段 system 提示）不必跑一遍世界书匹配。
     *
     * 世界书匹配是 CPU 活，放 [DispatcherProvider.default]。
     */
    private suspend fun buildRolePrompt(
        vars: PromptVariables,
        history: List<ChatMessage>,
        generationId: String,
    ): RolePromptResult? {
        val persona = activePersona.value ?: return null
        val profile = persona.profile ?: return null
        if (profile.isEmpty) return null
        val shared = runCatching { lorebookRepository.byIds(profile.sharedLorebookIds) }.getOrDefault(emptyList())
        val scanText = history.filter { it.role != Role.SYSTEM }.mapNotNull { it.rawText?.takeIf(String::isNotBlank) }
        return runCatching {
            withContext(dispatchers.default) {
                RolePromptBuilder.build(
                    personaName = persona.name,
                    profile = profile,
                    personaSystemPrompt = persona.systemPrompt,
                    conversationPrompt = _conversationSystemPrompt.value,
                    promptMode = _conversationSystemPromptMode.value,
                    history = scanText,
                    books = profile.lorebooks + shared,
                    vars = vars,
                    generationId = generationId,
                )
            }
        }.onFailure { error ->
            // 卡里写坏的正则或控制项不该把这一轮对话堵死：退回普通提示词，把原因说出来。
            _error.value = error.message ?: "角色世界书解析失败"
        }.getOrNull()
    }

    /**
     * 把示例对话与按深度插入的补充放进这一轮的消息列表。
     *
     * 深度按「距末尾几条」算：0 贴在最后一条之后，1 插在最后一条之前，超出历史长度的落到最前面。
     * 插入的 system 消息带 [ChatMessageMetadataKeys.ROLE_INJECTION] 标记——网络层据此让它留在原位，
     * 而不是像普通 system 那样被收拢到最前面。
     */
    private fun applyRolePlan(history: List<ChatMessage>, plan: RolePromptPlan?): List<ChatMessage> {
        if (plan == null || plan.isEmpty) return history
        val out = mutableListOf<ChatMessage>()
        var seq = 0
        fun synthetic(role: Role, text: String, injection: Boolean): ChatMessage = ChatMessage(
            messageId = "role-${if (injection) "inject" else "example"}-$sessionId-${seq++}",
            sessionId = sessionId,
            role = role,
            status = MessageStatus.COMPLETE,
            createdAt = 0L,
            updatedAt = 0L,
            rawText = text,
            metadata = if (injection) mapOf(ChatMessageMetadataKeys.ROLE_INJECTION to "1") else emptyMap(),
        )

        // 示例对话排在历史之前。Anthropic 要求首条必须是 user，所以以 assistant 开头的块整块丢掉。
        for (block in plan.examples) {
            val usable = block.dropWhile { it.role == "assistant" }
            for (message in usable) {
                if (message.text.isBlank()) continue
                out += synthetic(if (message.role == "assistant") Role.ASSISTANT else Role.USER, message.text, false)
            }
        }

        val byDepth = plan.insertions.groupBy { it.depth }
        fun emit(depth: Int) {
            byDepth[depth]?.sortedBy { it.order }?.forEach {
                out += synthetic(
                    when (it.role) {
                        "assistant" -> Role.ASSISTANT
                        "user" -> Role.USER
                        else -> Role.SYSTEM
                    },
                    it.text,
                    injection = it.role != "assistant" && it.role != "user",
                )
            }
        }
        byDepth.keys.filter { it > history.size }.sortedDescending().forEach(::emit)
        history.forEachIndexed { index, message ->
            emit(history.size - index)
            out += message
        }
        emit(0)
        return out
    }

    /** 角色注入用的 system 消息（仅本次请求，不落库）。各 BYOK provider 均读 rawText。 */
    private fun systemMessage(text: String): ChatMessage = ChatMessage(
        messageId = "persona-system-$sessionId",
        sessionId = sessionId,
        role = Role.SYSTEM,
        status = MessageStatus.COMPLETE,
        createdAt = 0L,
        updatedAt = 0L,
        rawText = text,
    )

    /** 组装 {{var}} 插值上下文：本地日期/时间、当前模型/服务商，以及角色卡显式选择的称呼。 */
    private suspend fun buildPromptVariables(
        providerModel: ProviderModel?,
        modelDisplayName: String,
        persona: Persona? = activePersona.value,
    ): PromptVariables {
        val now = java.util.Date()
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(now)
        val time = java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        val username = if (persona?.profile?.useProfileName == true) {
            byokMemoryRepository.profileValue(ByokProfileKey.PREFERRED_NAME)
        } else {
            null
        }
        return PromptVariables(
            date = date,
            time = time,
            datetime = "$date $time",
            modelDisplayName = modelDisplayName,
            modelId = providerModel?.id,
            providerName = providerModel?.providerName,
            username = username,
        )
    }

    /**
     * 计算本次请求实际启用的工具：以 composer 当前开关为基础，按阵营与模型能力裁剪，
     * 杜绝「设置里开了但当前阵营/模型不支持」造成的静默失效。
     * - MolaGPT：清零 mcp/vision/imageGeneration（wire 层本就不传，避免脏状态）。
     * - BYOK：清零 codeExecution（无执行路径）；工具类需模型 supportsToolCalling；
     *   network/网页拉取共用 composer 的网络访问开关；mcp/vision/imageGeneration **已无 composer 开关**，
     *   改由 BYOK 工具设置页实时驱动（visionProxyEnabled / imageGenEnabled / 已启用的 MCP 服务器），
     *   实时读 [settingsFlow] 而非创建时的 [_enabledTools] 快照——避免对话存在期间去设置页开启后不生效。
     */
    private fun resolveRequestTools(providerModel: ProviderModel?): EnabledTools {
        val enabled = _enabledTools.value
        return when (_conversationProviderKind.value) {
            ProviderKind.MOLAGPT -> {
                // 合并开关上线前两项可独立保存；任一旧开关开启，都迁移为完整的联网能力。
                val webAccess = enabled.network || enabled.steelBrowser
                enabled.copy(
                    network = webAccess,
                    steelBrowser = webAccess,
                    mcp = false,
                    vision = false,
                    imageGeneration = false,
                )
            }
            ProviderKind.BYOK -> {
                val canTool = providerModel?.supportsToolCalling == true
                val webAccess = (enabled.network || enabled.steelBrowser) && canTool
                val settings = settingsFlow.value ?: AppSettings()
                enabled.copy(
                    codeExecution = false,
                    network = webAccess,
                    steelBrowser = webAccess,
                    mcp = canTool && hasMcpServersFlow.value,
                    vision = settings.visionProxyEnabled && canTool,
                    imageGeneration = settings.imageGenEnabled && canTool,
                    // 记忆读取不需要工具（走 system 注入），但显式记住/忘记与历史回忆需要。
                    // 显式「记住这条」跟着记忆注入走：注入关着时写下的记忆没有出口，写了也用不上。
                    memory = effectiveMemoryEnabled() && canTool,
                    // 主动回忆是平级的子功能，只跟自己的开关和总开关走。
                    conversationRecall = effectiveRecallEnabled() && canTool,
                )
            }
        }
    }

    private fun historyBlocked(): Boolean = _loadingHistory.value || conversationFlow.value?.needsCloudBody == true

    fun retryHistory() = refreshHistory()

    fun keepLocalHistoryAndRefresh() = refreshHistory(keepLocalCopy = true)

    private fun refreshHistory(opening: Boolean = false, keepLocalCopy: Boolean = false) {
        if (historyRefreshJob?.isActive == true) return
        _loadingHistory.value = true
        historyRefreshJob = viewModelScope.launch {
            try {
                val conversation = sessionRepository.get(sessionId)
                if (conversation?.needsCloudBody == true) {
                    when (syncEngine.loadConversationIfNeeded(sessionId, openingIdentity, keepLocalCopy)) {
                        SyncEngine.HistoryLoad.UPDATED -> {
                            historyConflict = false
                            backgroundStreams.clearCompletedInFlight(sessionId)
                            if (keepLocalCopy) _error.value = "本机副本已保留在会话列表"
                        }
                        SyncEngine.HistoryLoad.CONFLICT -> historyConflict = true
                        SyncEngine.HistoryLoad.UNAVAILABLE -> if (keepLocalCopy) {
                            _error.value = "暂时无法更新历史记录，请重试"
                        }
                        SyncEngine.HistoryLoad.CURRENT -> historyConflict = false
                    }
                }
                if (opening) {
                    val restored = restoreConversationModel()
                    if (!restored && !manuallySelectedModel) persistReconciledDefaultIfNeeded()
                }
            } finally {
                _loadingHistory.value = false
            }
            if (opening) {
                ensureMolaModelsForCurrentProvider()
                if (!backgroundStreams.isStreaming(sessionId)) {
                    runCatching { onReconcileSession?.invoke(sessionId) }
                }
            }
        }
    }

    private suspend fun restoreConversationModel(): Boolean {
        val conversation = sessionRepository.get(sessionId) ?: return false
        conversation.thinking?.let { if (it.updatedAt > (conversationThinking?.updatedAt ?: 0)) conversationThinking = it }
        if (!manuallySelectedModel) {
            _conversationProviderId.value = conversation.providerId ?: ProviderIds.MOLAGPT
            _conversationProviderKind.value = conversation.providerKind
            draft.byok = conversation.providerKind == ProviderKind.BYOK
            conversation.model?.takeIf { it.isNotBlank() }?.let { _selectedModel.value = it }
        }
        _conversationPersonaId.value = conversation.personaId
        _conversationSystemPrompt.value = conversation.systemPrompt
        _conversationSystemPromptMode.value = conversation.systemPromptMode
        _conversationMemoryOverride.value = conversation.byokMemoryEnabled
        _conversationRecallOverride.value = conversation.byokConversationRecallEnabled
        // 恢复后把推理档位适配到该模型（模型列表可能已加载）。
        val model = modelsFlow.value.firstOrNull {
            it.id == _selectedModel.value && it.providerKind == _conversationProviderKind.value
        }
        model?.let { adaptThinkingStateTo(it) }
        // 新会话带着角色 id 建出来（从角色选择器点「用这个角色开新对话」）时，
        // selectPersona 不会被调到，开场白得在这儿补上。persistGreeting 自带幂等保护。
        ensureRoleGreeting(conversation.personaId)
        return true
    }

    private fun selectedModelFor(
        candidate: String?,
        providerId: String?,
        models: List<ProviderModel>,
    ): ProviderModel? {
        val normalized = normalizeSavedModelId(candidate)
        if (normalized != null) {
            models.firstOrNull { it.id == normalized && providerId != null && it.providerId == providerId }?.let { return it }
            models.firstOrNull { it.id == normalized }?.let { return it }
        }
        return models.firstOrNull()
    }

    private fun normalizeSavedModelId(modelId: String?): String? = when (modelId?.trim()) {
        null, "" -> null
        "autoLLM" -> "auto"
        "default" -> defaultModelId ?: "auto"
        else -> modelId.trim()
    }

    private companion object {
        /** 打开模型菜单时，模型状态超过这么久没刷新就静默重拉（峰谷档位按小时级变化）。 */
        const val MODEL_STATUS_STALE_MS = 5 * 60_000L
    }
}

private data class ChatControlState(
    val error: String?,
    val authExpired: Boolean,
    val enabledTools: EnabledTools,
    val useThinking: Boolean,
    val reasoningEffort: String,
    val reasoningMismatchHint: ReasoningMismatchHint? = null,
)

private data class ChatUiMetaCore(
    val controls: ChatControlState,
    val isModelRefreshing: Boolean,
    val isLoadingHistory: Boolean,
    val providerId: String?,
    val providerKind: ProviderKind,
    val title: String,
    val needsCloudBody: Boolean,
)

private data class ChatUiMeta(
    val controls: ChatControlState,
    val pendingAttachments: List<FileInfo>,
    val editingMessage: EditingUserMessage?,
    val isModelRefreshing: Boolean,
    val isLoadingHistory: Boolean,
    val providerId: String?,
    val providerKind: ProviderKind,
    val title: String,
    val needsCloudBody: Boolean,
    val isMolaModelConfigLoaded: Boolean,
)

private data class ConversationProviderState(
    val providerId: String?,
    val providerKind: ProviderKind,
)

private data class HistoryState(
    val messages: List<ChatMessage>,
    val spend: com.molagpt.app.core.storage.ConversationSpend,
    val compactions: List<ContextCompactionMark>,
    val compacting: com.molagpt.app.core.model.ContextCompactionProgress?,
    val compactionCostUsd: Double,
)

internal const val PPTX_MIME =
    "application/vnd.openxmlformats-officedocument.presentationml.presentation"
