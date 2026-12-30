package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.feature.chat.questions.UserQuestionDrafting
import com.molagpt.app.feature.chat.questions.UserQuestionDraft
import com.molagpt.app.feature.chat.questions.RemoteQuestionDraftStore
import com.molagpt.app.feature.chat.questions.RemotePendingQuestionUi

import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.model.Attachment
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.DesktopLinkState
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.RemoteAgentSession
import com.molagpt.app.core.model.RemoteApproval
import com.molagpt.app.core.model.RemoteAttachmentRules
import com.molagpt.app.core.model.RemoteModelChoice
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.model.RemotePersona
import com.molagpt.app.core.model.RemoteProject
import com.molagpt.app.core.model.RemoteSettings
import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.model.UserQuestionAnswer
import com.molagpt.app.core.model.Role
import com.molagpt.app.core.model.UploadStatus
import com.molagpt.app.core.network.DesktopPush
import com.molagpt.app.core.network.DesktopRemoteException
import com.molagpt.app.core.network.DesktopRemoteService
import com.molagpt.app.core.network.DesktopUserQuestions
import com.molagpt.app.core.network.RemoteDesktopChannel
import com.molagpt.app.core.network.UserQuestionSnapshot
import com.molagpt.app.core.network.UserQuestionsOpen
import com.molagpt.app.feature.chat.StreamRenderPacing
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

data class RemotePendingInput(val id: String, val preview: String, val followUp: Boolean)

private fun pendingInputs(data: JsonObject): List<RemotePendingInput> =
    (data["pendingInputs"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        RemotePendingInput(
            item.string("id") ?: return@mapNotNull null,
            item.string("preview") ?: return@mapNotNull null,
            item.bool("followUp") == true,
        )
    }

data class RemoteConversationUiState(
    val title: String = "",
    val modelLabel: String? = null,
    /** 对话所属项目；草稿选中的项目在 [draft] 里。 */
    val projectName: String? = null,
    val parentId: String? = null,
    val projectId: String? = null,
    /** 与电脑实时同步中：快照已打开、连接在线。 */
    val live: Boolean = false,
    /** 电脑当前在线（实时连接看到它）。 */
    val desktopOnline: Boolean = false,
    /** 与中转的连接正在建立。 */
    val connecting: Boolean = true,
    /** 已连上中转（此时打不开就是电脑那边的问题）。 */
    val linkUp: Boolean = false,
    /** 正在向电脑取对话快照；在回复之前不算离线。 */
    val opening: Boolean = false,
    /** 用户点了重试、结果还没出来。 */
    val retrying: Boolean = false,
    val busy: Boolean = false,
    val sending: Boolean = false,
    val settingApprovalMode: Boolean = false,
    val readOnly: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val hasOlder: Boolean = false,
    val loadingOlder: Boolean = false,
    val approvals: List<RemoteApproval> = emptyList(),
    val queueSupported: Boolean = false,
    val queueDefault: Boolean? = null,
    val pendingInputs: List<RemotePendingInput> = emptyList(),
    val changingInput: String? = null,
    /** 已提交、等电脑确认的审批。 */
    val answeringApproval: String? = null,
    /** 当前会话唯一尚未处理的结构化提问；断线或切会话后保留本端草稿与页码。 */
    val pendingQuestion: RemotePendingQuestionUi? = null,
    /** 仅来自电脑 open 的 userQuestionsV1 声明；从不根据消息或计数推断。 */
    val userQuestionsSupported: Boolean = false,
    /** 显示的是本机缓存，何时保存的。 */
    val cachedAtMs: Long? = null,
    val unpaired: Boolean = false,
    val notice: String? = null,
    /** 模型、网络访问、推理；只读对话为 null。 */
    val settings: RemoteSettings? = null,
    /** 可切换的模型，打开模型菜单时向电脑取。 */
    val modelGroups: List<RemoteModelGroup> = emptyList(),
    val loadingModels: Boolean = false,
    val configuring: Boolean = false,
    /** 待随下一条消息发送的附件：上传中、已在电脑上暂存或失败。 */
    val pendingAttachments: List<FileInfo> = emptyList(),
    /** 电脑上的对话 id；草稿时是首条消息发出后才会创建的那个。 */
    val conversationId: String = "",
    /** 在电脑上新建、首条消息还没发出；为 null 即普通对话。 */
    val draft: RemoteDraftUi? = null,
    val tasksSupported: Boolean = false,
    val runningTasks: List<RemoteRunningTask> = emptyList(),
    val agents: List<RemoteAgent> = emptyList(),
    val dispatchRefs: Map<String, RemoteAgent> = emptyMap(),
    val dispatchHistory: Boolean = false,
    val attentionCount: Int? = null,
    val dispatchFilter: String = "active",
    val dispatchRows: List<RemoteAgent> = emptyList(),
    val dispatchNext: Long? = null,
    val dispatchLoading: Boolean = false,
    val agentPage: RemoteAgentPage? = null,
    /** 正在从电脑下载的文件，按 id 给出进度。 */
    val downloads: Map<String, Float> = emptyMap(),
    /** 已下载、等待显示的文件。 */
    val openedFile: RemoteFile? = null,
)

/** 从电脑下载到本机的一份文件。 */
data class RemoteFile(val file: File, val name: String)

data class AgentThread(
    val id: String, val title: String, val updatedAtMs: Long, val projectId: String?,
    val terminal: Boolean = false,
    val parentId: String? = null,
    val childState: String? = null,
    val providerLabel: String? = null,
    val childProviders: List<String?> = emptyList(),
)

/** 草稿可选的角色与项目，来自电脑。 */
data class RemoteDraftUi(
    val personas: List<RemotePersona>,
    val personaId: String?,
    val projects: List<RemoteProject> = emptyList(),
    val project: RemoteProject? = null,
    /** 外部 Agent：所选项目里在终端开始、可以接续的会话。 */
    val sessions: List<RemoteAgentSession> = emptyList(),
    val loadingSessions: Boolean = false,
    val loadingProjects: Boolean = false,
    val history: List<AgentThread>? = null,
    val terminalHistory: List<AgentThread> = emptyList(),
)

data class RemoteAgentPage(
    val agentId: String,
    val activities: List<RemoteAgentActivity> = emptyList(),
    val hasEarlier: Boolean = false,
    val loading: Boolean = true,
)

/**
 * 一个电脑上的对话。电脑是唯一事实来源：打开时取一份快照整体替换本地内容，之后按序号应用推送，
 * 跳号就重新打开。断线、电脑离线时显示本机缓存的最后一份快照，不能发送。
 *
 * [existingConversationId] 为 null 时是在电脑上新建的草稿：设置向电脑要（`new_defaults`），改动只记在手机上，
 * 首条消息用 `create` 发出，电脑这时才建对话，之后与已有对话相同。见协议文档 §5.8。
 */
class RemoteConversationViewModel(
    private val service: RemoteDesktopChannel,
    private val cache: DesktopSnapshotCache,
    private val files: RemoteAttachmentStorage,
    private val machineId: String,
    existingConversationId: String?,
    private val dispatchers: DispatcherProvider,
    /** 草稿起始的模型，来自首页模型菜单。 */
    private val draftProviderId: String? = null,
    private val draftModelId: String? = null,
    /** 消息已交给电脑：用于在回合结束时提醒。 */
    private val onSent: (conversationId: String) -> Unit = {},
    /** 默认随应用进程共享；测试传独立实例即可按 key 验证隔离。 */
    private val questionDrafts: RemoteQuestionDraftStore = RemoteQuestionDraftStore.shared,
    /** 单调时钟（毫秒），只用于倒计时；测试可注入与虚拟时间同步的时钟。 */
    private val elapsedRealtimeMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : ViewModel() {
    /** 草稿的 id 由手机生成，重发时电脑据此认出已建好的对话。 */
    private val conversationId: String = existingConversationId ?: newConversationId()
    private var drafting = existingConversationId == null
    private var draftSettings: RemoteSettings? = null
    private var draftPersonaId: String? = null
    private var draftPersonas: List<RemotePersona> = emptyList()
    private var draftProjectId: String? = null
    private var draftProjects: List<RemoteProject> = emptyList()
    private var agentHistory: List<AgentThread>? = null
    /** 所选外部 Agent 自己记录、电脑尚未添加的项目。 */
    private var agentProjects: List<RemoteProject> = emptyList()
    private var agentProjectsFor: String? = null
    private var agentProjectsJob: Job? = null
    private var loadingProjects = false
    /** 选过的项目；当前模型不提供项目时不生效，换回来仍在。 */
    private val draftProject: RemoteProject? get() = (draftProjects + agentProjects).firstOrNull { it.id == draftProjectId }
    private var draftJob: Job? = null
    private var loadingSessions = false
    private var draftSessions: List<RemoteAgentSession> = emptyList()
    private var terminalHistory: List<AgentThread> = emptyList()
    private var sessionsJob: Job? = null
    /** [draftSessions] 属于哪个 Agent 的哪个项目。 */
    private var sessionsFor: Pair<String, String>? = null

    private val raw = mutableListOf<JsonObject>()
    // 已展开的正文和工具结果只在对应的预览发生变化时失效。
    private val expandedPreviews = mutableMapOf<String, JsonObject>()
    private val loadingFull = mutableSetOf<String>()
    private val mapped = HashMap<String, Pair<JsonObject, ChatMessage>>()
    private val optimistic = mutableListOf<Pending>()
    private var conversation: JsonObject = JsonObject(emptyMap())
    private var seq = -1L
    private var opened = false
    private var openJob: Job? = null
    private val openingPushes = mutableListOf<DesktopPush>()
    /** 后台续订中：界面仍保持 live，期间到达的推送先缓冲，快照回来后再按序应用。 */
    private var quietOpening = false
    private var retryOpen = false
    private var rebuiltForOpen = false
    private var saveJob: Job? = null

    /** 正在逐字放出的回答：消息 id → 进度。见 [trackReveal]。 */
    private val reveals = HashMap<String, Reveal>()
    private var revealJob: Job? = null
    /** 放出过程中的映射缓存：同一份原文、同一字数不重复映射。 */
    private val revealMapped = HashMap<String, Triple<JsonObject, Int, ChatMessage>>()
    /** 消息已发出、电脑的回答还没出现：先放一条生成中的占位，与聊天页发送后立刻出现的占位一致。 */
    private var awaitingReply: AwaitingReply? = null
    private var agentWatch: Long? = null
    private var agentJob: Job? = null
    // 回复会唤醒另一个协程，紧随其后的推送可能先被收集到。
    private val pendingAgentPushes = mutableListOf<JsonObject>()

    /**
     * 一条回答的放出进度（按 [DesktopStreamReveal] 的时间线计字）。
     * [speed] 每收到一段新内容重算一次：按最近两次推送的间隔把积压放完，下一段到时正好接上。
     */
    private class Reveal(
        var shown: Double,
        var target: Int,
        var speed: Double,
        var lastGrowthAt: Long,
        var intervalMs: Double,
        var finished: Boolean,
    )

    private class AwaitingReply(val knownAssistantIds: Set<String>, val placeholder: ChatMessage) {
        /** 发出后见过电脑「回答中」；它再变回空闲还没有回答，就不再等（电脑那边没能开始）。 */
        var sawBusy = false
    }

    /** 已在界面上生效、电脑还没确认的设置；请求都回来后以电脑为准。 */
    private var pendingSettings: RemoteSettings? = null
    private var configuring = 0

    private data class Pending(val message: ChatMessage, var messageId: String? = null)
    private data class PendingSend(val fingerprint: String, val cmdId: String)
    private var pendingSend: PendingSend? = null

    /** 一个待发送的附件。上传逐个进行；完成后 [attachmentId] 指向电脑上暂存的那份。 */
    private class Outgoing(val id: String, val uri: Uri, val name: String, val mime: String) {
        var staged: RemoteAttachmentFiles.Staged? = null
        var uploadId: String? = null
        var attachmentId: String? = null
        var status: UploadStatus = UploadStatus.UPLOADING
        var job: Job? = null
    }

    private val outgoing = mutableListOf<Outgoing>()

    /** 下载过的文件，按 id；电脑上的内容没变时直接用。 */
    private val downloaded = HashMap<String, Pair<String, RemoteFile>>()
    private val uploadLock = Mutex()

    private var questionTicker: Job? = null
    private var questionDeadlineMonoMs = 0L
    /** 同一请求到零后只自动重取一次快照，防止定时刷新循环发 open。 */
    private var expiredSyncedFor: String? = null
    /** 本进程本会话中已经处理过的请求 ID；乱序响应和迟到推送不能复活旧卡片。 */
    private val endedQuestionIds = LinkedHashSet<String>()

    private val _state = MutableStateFlow(RemoteConversationUiState(
        draft = if (drafting) RemoteDraftUi(emptyList(), null) else null,
    ))
    val state: StateFlow<RemoteConversationUiState> = _state.asStateFlow()

    init {
        service.acquire()
        viewModelScope.launch(dispatchers.io) { files.sweepStale() }
        // 缓存与电脑快照并行读取。收到过快照后，即使断线或对话为空，也不再回填旧数据。
        if (!drafting) viewModelScope.launch {
            val snapshot = withContext(dispatchers.io) { cache.load(machineId, conversationId) }
            if (snapshot != null && seq < 0 && raw.isEmpty() && settingsOf(snapshot.conversation)?.isAgent != true) {
                conversation = snapshot.conversation
                raw += snapshot.messages.mapNotNull { it as? JsonObject }
                publish { it.copy(cachedAtMs = snapshot.savedAtMs) }
            }
        }
        viewModelScope.launch {
            combine(service.link, service.onlineMachines) { link, online -> link to (machineId in online) }
                .distinctUntilChanged()
                .collect { (link, online) ->
                    publish {
                        it.copy(
                            connecting = link == DesktopLinkState.Connecting,
                            linkUp = link == DesktopLinkState.Connected,
                            desktopOnline = online,
                            retrying = it.retrying && link != DesktopLinkState.Disconnected,
                        )
                    }
                    if (link == DesktopLinkState.Connected && service.canOpen(machineId)) {
                        // 不只信在线名单：电脑重连时中转的上下线通知可能乱序，名单会过时。
                        // 直接去打开，电脑真不在线时中转会立刻回「送不到」。
                        openOrDraft()
                    } else {
                        openJob?.cancel()
                        draftJob?.cancel()
                        quietOpening = false
                        opened = false
                        openingPushes.clear()
                        agentJob?.cancel()
                        agentWatch = null
                        pendingAgentPushes.clear()
                        publish { it.copy(live = false, opening = false, agentPage = it.agentPage?.copy(loading = false)) }
                    }
                }
        }
        viewModelScope.launch {
            service.pushes
                .filter { it.machineId == machineId && it.conversationId == conversationId }
                .collect(::onPush)
        }
    }

    // ---- 同步 ---------------------------------------------------------------

    private fun openOrDraft() {
        if (drafting) loadDraft(draftSettings?.providerId ?: draftProviderId, draftSettings?.modelId ?: draftModelId)
        else open()
    }

    /** 打开失败：电脑不在线或连接断了只更新状态（状态行会说明），其余错误才作为提示显示。 */
    private fun onOpenFailed(error: DesktopRemoteException) {
        opened = false
        val lost = error.code in setOf("timeout", "disconnected", "send_failed")
        retryOpen = lost || error.code == "offline"
        if (error.code == "agent_disabled") {
            clearPendingQuestion()
            saveJob?.cancel()
            agentProjectsJob?.cancel()
            sessionsJob?.cancel()
            conversation = JsonObject(emptyMap())
            raw.clear()
            mapped.clear()
            reveals.clear()
            pendingSettings = null
            draftSettings = null
            draftProjectId = null
            draftSessions = emptyList()
            agentHistory = null
            terminalHistory = emptyList()
            agentProjects = emptyList()
            agentProjectsFor = null
            sessionsFor = null
            loadingSessions = false
            loadingProjects = false
            _state.value = RemoteConversationUiState(linkUp = true, desktopOnline = true, connecting = false)
        }
        if (error.code in setOf("unpaired", "not_found", "auth")) {
            clearPendingQuestion()
            updateConversationPendingQuestions(0)
        }
        publish {
            it.copy(
                live = false,
                opening = false,
                retrying = false,
                unpaired = error.code == "unpaired",
                desktopOnline = it.desktopOnline && error.code != "offline",
                notice = error.message.takeUnless { retryOpen },
            )
        }
        // 一次故障只主动重建一次，后续由连接状态变化或前台定时器恢复。
        if (lost && !rebuiltForOpen && service.link.value == DesktopLinkState.Connected) {
            rebuiltForOpen = true
            service.reconnectMachine(machineId)
        }
    }

    private fun open(noticeAfterOpen: String? = null, quiet: Boolean = false) {
        openJob?.cancel()
        openingPushes.clear()
        agentJob?.cancel()
        agentWatch = null
        pendingAgentPushes.clear()
        quietOpening = quiet
        if (!quiet) {
            opened = false
            publish { it.copy(live = false, opening = true) }
        }
        openJob = viewModelScope.launch {
            try {
                suspend fun snapshot(limit: Int) =
                    service.request(machineId, "open", DesktopUserQuestions.withCapability(buildJsonObject {
                        put("conversationId", conversationId)
                        put("limit", limit)
                    }))
                // 空闲续订只核对末条。游标或末条不一致时重新取完整窗口，避免漏掉离线消息。
                val brief = quiet && raw.isNotEmpty() && !_state.value.busy
                var data = snapshot(if (brief) 1 else 30)
                if (brief) {
                    val last = (data["messages"] as? JsonArray)?.lastOrNull() as? JsonObject
                    if (data.long("seq") != seq || last?.string("id") != raw.lastOrNull()?.string("id")) {
                        data = snapshot(30)
                    }
                }
                val snapshotConversation = data["conversation"] as? JsonObject ?: JsonObject(emptyMap())
                // 待发送的消息只属于本次运行，不写入离线缓存。
                conversation = JsonObject(snapshotConversation - "pendingInputs")
                val snapshotMessages = (data["messages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val firstSnapshotId = snapshotMessages.firstOrNull()?.string("id")
                val anchor = if (firstSnapshotId == null) -1 else raw.indexOfFirst { it.string("id") == firstSnapshotId }
                val keepOlder = quiet && anchor > 0 && data.bool("hasOlder") == true
                val previous = raw.associateBy { it.string("id") }
                val older = if (keepOlder) raw.take(anchor) else emptyList()
                raw.clear()
                raw += older
                for (message in snapshotMessages) {
                    val id = message.string("id") ?: continue
                    val old = previous[id]
                    if (expandedPreviews[id] != message) expandedPreviews.remove(id)
                    raw += if (old != null && (old == message || expandedPreviews.containsKey(id))) old else message
                }
                expandedPreviews.keys.retainAll(raw.mapNotNull { it.string("id") }.toSet())
                optimistic.removeAll { pending -> pending.messageId != null && raw.any { it.string("id") == pending.messageId } }
                retryOpen = false
                rebuiltForOpen = false
                seq = data.long("seq") ?: 0
                opened = true
                // 草稿刚建成对话时沿用草稿设置，直到电脑的快照带回正式设置，输入区的开关不会闪没。
                if (!drafting) draftSettings = null
                syncReveals()
                val approvals = (data["approvals"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(DesktopRemoteService::parseApproval) }
                val tasks = data["tasks"] as? JsonObject
                val version = tasks?.long("dispatchVersion")
                val refreshPage = quiet && (version == null || version != dispatchVersion)
                dispatchVersion = version
                val receivedAt = monotonicMs()
                applyQuestionSnapshot(DesktopUserQuestions.parseOpen(data, conversationId), receivedAt)
                publish {
                    it.copy(
                        live = true,
                        opening = false,
                        retrying = false,
                        desktopOnline = true,
                        cachedAtMs = null,
                        hasOlder = if (keepOlder) it.hasOlder else data.bool("hasOlder") == true,
                        approvals = approvals,
                        queueSupported = snapshotConversation["pendingInputs"] is JsonArray,
                        pendingInputs = pendingInputs(snapshotConversation),
                        queueDefault = snapshotConversation.bool("queueDefault"),
                        unpaired = false,
                        notice = if (quiet) it.notice else noticeAfterOpen,
                        tasksSupported = tasks != null,
                        runningTasks = RemoteTasks.parseRunning(tasks, receivedAt),
                        agents = RemoteTasks.parseAgents(tasks, receivedAt),
                        attentionCount = tasks?.long("attentionCount")?.toInt(),
                        dispatchHistory = tasks?.bool("dispatchHistory") == true,
                        dispatchRefs = (if (keepOlder) it.dispatchRefs else emptyMap()) + references(data),
                        agentPage = it.agentPage.takeIf { tasks != null },
                    )
                }
                quietOpening = false
                if (refreshPage) refreshDispatchPage()
                val pending = openingPushes.toList()
                openingPushes.clear()
                for (push in pending) {
                    onPush(push)
                    if (_state.value.opening) return@launch
                }
                _state.value.agentPage?.let { openAgent(it.agentId) }
                scheduleSave()
            } catch (error: DesktopRemoteException) {
                quietOpening = false
                val buffered = openingPushes.toList()
                openingPushes.clear()
                // 续订出错时仍消费已收到的连续事件，避免丢失其他设备的结算。
                if (quiet) for (push in buffered) {
                    if (push.seq > seq + 1 || push.event == "reset") break
                    onPush(push)
                }
                onOpenFailed(error)
            }
        }
    }

    /** 新对话的初始设置与可选角色；换模型、换角色时重取，草稿里改过的开关随之回到默认。 */
    private fun loadDraft(providerId: String?, modelId: String?, personaId: String? = draftPersonaId) {
        draftJob?.cancel()
        publish { it.copy(opening = true) }
        draftJob = viewModelScope.launch {
            try {
                val data = service.request(machineId, "new_defaults", buildJsonObject {
                    put("agentHistory", true)
                    providerId?.let { put("providerId", it) }
                    modelId?.let { put("modelId", it) }
                    personaId?.let { put("personaId", it) }
                })
                val defaults = DesktopRemoteService.parseDraftDefaults(data)
                    ?: throw DesktopRemoteException("bad_reply", "电脑未响应")
                retryOpen = false
                rebuiltForOpen = false
                val previous = draftSettings
                // 换 Agent 内部的模型不改已选的审批模式；换 Agent 则回到默认。
                val keptMode = previous?.approval?.takeIf { it.perConversation && previous.providerId == defaults.settings.providerId }?.mode
                draftSettings = defaults.settings.let { fresh ->
                    if (keptMode == null) fresh else fresh.copy(
                        approval = fresh.approval?.copy(mode = keptMode), plan = previous?.plan == true,
                    )
                }
                draftPersonas = defaults.personas
                draftPersonaId = defaults.personaId
                draftProjects = defaults.projects
                agentHistory = (data["agentHistory"] as? JsonArray)?.mapNotNull { item ->
                    val row = item as? JsonObject ?: return@mapNotNull null
                    AgentThread(
                        row.string("id") ?: return@mapNotNull null,
                        row.string("title").orEmpty(), row.long("updatedAtMs") ?: 0L, row.string("projectId"),
                        parentId = row.string("parentId")?.takeIf { it.isNotBlank() },
                        childState = row.string("childState"),
                    )
                }
                loadAgentProjects(defaults.settings)
                opened = true
                publish { it.copy(live = true, opening = false, retrying = false, desktopOnline = true, unpaired = false, notice = null) }
            } catch (error: DesktopRemoteException) {
                onOpenFailed(error)
            }
        }
    }

    private fun loadAgentProjects(settings: RemoteSettings) {
        val agent = settings.providerId.takeIf { settings.isAgent }
        if (agent == agentProjectsFor) return
        agentProjectsFor = agent
        agentProjectsJob?.cancel()
        agentProjects = emptyList()
        loadingProjects = agent != null
        if (agent == null) return
        agentProjectsJob = viewModelScope.launch {
            try {
                val data = service.request(machineId, "agent_projects", buildJsonObject { put("providerId", agent) })
                agentProjects = DesktopRemoteService.parseProjects(data, source = settings.provider)
            } catch (_: DesktopRemoteException) {
                // 只是补充的选项：取不到时仍可选电脑上已有的项目，或不使用项目。
                agentProjectsFor = null
            }
            loadingProjects = false
            publish { it }
        }
    }

    /** 所选外部 Agent 在所选项目里的终端会话。 */
    fun loadSessions(folderId: String?) {
        val wanted = draftSettings?.takeIf { it.isAgent }?.let { agent -> folderId?.let { agent.providerId to it } }
        if (wanted == sessionsFor) return
        sessionsFor = wanted
        sessionsJob?.cancel()
        draftSessions = emptyList()
        loadingSessions = wanted != null
        publish { it }
        val (providerId, projectId) = wanted ?: return
        sessionsJob = viewModelScope.launch {
            try {
                val data = service.request(machineId, "agent_sessions", buildJsonObject {
                    put("providerId", providerId)
                    put("projectId", projectId)
                })
                loadingSessions = false
                draftSessions = DesktopRemoteService.parseAgentSessions(data)
                terminalHistory = terminalHistory.filterNot { it.projectId == projectId } + draftSessions.map {
                    AgentThread(it.id, it.title, it.updatedAtMs, projectId, terminal = true)
                }
                publish { it }
            } catch (error: DesktopRemoteException) {
                loadingSessions = false
                sessionsFor = null
                publish { it.copy(notice = error.message) }
            }
        }
    }

    /** 把终端会话接成电脑上的一个对话，成功后由 [onOpened] 打开它。 */
    fun continueSession(sessionId: String, projectId: String? = sessionsFor?.second, onOpened: (conversationId: String) -> Unit) {
        val agent = draftSettings?.takeIf { it.isAgent } ?: return
        if (projectId == null || terminalHistory.none { it.id == sessionId && it.projectId == projectId }) return
        if (_state.value.sending) return
        publish { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, "agent_continue", buildJsonObject {
                    put("providerId", agent.providerId)
                    put("projectId", projectId)
                    put("sessionId", sessionId)
                })
                onOpened(data.string("conversationId") ?: throw DesktopRemoteException("bad_reply", "电脑未响应"))
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } finally {
                publish { it.copy(sending = false) }
            }
        }
    }

    fun selectPersona(personaId: String) {
        if (!drafting || personaId == draftPersonaId) return
        draftPersonaId = personaId
        publish { it }
        val settings = currentSettings()
        loadDraft(settings?.providerId ?: draftProviderId, settings?.modelId ?: draftModelId, personaId)
    }

    /** [projectId] 为 null 即不使用项目。归属随首条消息定下，之后不能改。 */
    fun selectProject(projectId: String?) {
        draftProjectId = projectId
        publish { it }
        loadSessions(projectId)
    }

    private fun onPush(push: DesktopPush) {
        if (!drafting && (_state.value.opening || quietOpening)) {
            openingPushes += push
            return
        }
        if (!opened || push.seq <= seq) return
        if (push.seq != seq + 1) {
            // 漏了推送：不拼补，整体重取。
            open()
            return
        }
        seq = push.seq
        when (push.event) {
            "upsert" -> upsert(push.data)
            "remove" -> push.data.string("id")?.let { id ->
                expandedPreviews.remove(id)
                raw.removeAll { it.string("id") == id }
            }
            "state" -> {
                conversation = JsonObject(conversation + buildMap {
                    push.data["busy"]?.let { put("busy", it) }
                    push.data["title"]?.let { put("title", it) }
                    push.data["pendingQuestions"]?.let { put("pendingQuestions", it) }
                })
                awaitingReply?.let { awaiting ->
                    when (push.data.bool("busy")) {
                        true -> awaiting.sawBusy = true
                        false -> if (awaiting.sawBusy) awaitingReply = null
                        null -> Unit
                    }
                }
            }
            "inputs" -> {
                _state.value = _state.value.copy(
                    pendingInputs = pendingInputs(push.data),
                    queueDefault = push.data.bool("queueDefault"),
                )
                return
            }
            "settings" -> conversation = JsonObject(conversation + ("settings" to push.data))
            "approval" -> DesktopRemoteService.parseApproval(push.data)?.let { approval ->
                publish { state -> state.copy(approvals = state.approvals.filterNot { it.requestId == approval.requestId } + approval) }
            }
            "resolved" -> push.data.string("requestId")?.let { id ->
                publish { state -> state.copy(approvals = state.approvals.filterNot { it.requestId == id }) }
            }
            DesktopUserQuestions.EVENT -> applyQuestionEvent(push.data)
            DesktopUserQuestions.RESOLVED_EVENT -> applyQuestionResolved(push.data)
            "reset" -> {
                open()
                return
            }
            "tasks" -> {
                val receivedAt = monotonicMs()
                val version = push.data.long("dispatchVersion")
                _state.value = _state.value.copy(
                    runningTasks = RemoteTasks.parseRunning(push.data, receivedAt),
                    agents = RemoteTasks.parseAgents(push.data, receivedAt),
                    dispatchRefs = _state.value.dispatchRefs + _state.value.agents.filter { it.conversationId != null }.associateBy { it.id },
                    attentionCount = push.data.long("attentionCount")?.toInt(),
                    dispatchHistory = push.data.bool("dispatchHistory") == true,
                )
                if (version == null || version != dispatchVersion) refreshDispatchPage()
                dispatchVersion = version
                return
            }
            "agent" -> {
                if (_state.value.agentPage?.loading == true && agentWatch == null) pendingAgentPushes += push.data
                else onAgentPush(push.data)
                return
            }
        }
        publish { it }
        scheduleSave()
    }

    private fun upsert(message: JsonObject) {
        val id = message.string("id") ?: return
        val index = raw.indexOfFirst { it.string("id") == id }
        if (index < 0 && _state.value.hasOlder && raw.isNotEmpty()
            && (message.long("createdAtMs") ?: 0) < (raw.first().long("createdAtMs") ?: 0)
        ) return
        expandedPreviews.remove(id)
        if (index >= 0) raw[index] = message
        else {
            raw += message
            raw.sortBy { it.long("createdAtMs") ?: 0 }
        }
        trackReveal(message, fresh = index < 0)
        if (message.string("role") == "user") {
            val text = message.string("content").orEmpty().trim()
            // 送达的消息替换手机上「发送中」的那一条：按电脑回的消息 id，插话没有 id 就按原文。
            optimistic.removeAll { it.messageId == id || (it.messageId == null && it.message.rawText?.trim() == text) }
        }
    }

    // ---- 交互式问答 ---------------------------------------------------------

    /** open 是唯一建立电脑能力与活动题目的来源；旧端缺字段时连旧草稿一并清掉。 */
    private fun applyQuestionSnapshot(open: UserQuestionsOpen, receivedAt: Long) {
        if (!open.supported) {
            clearPendingQuestion()
            _state.value = _state.value.copy(userQuestionsSupported = false)
            return
        }
        _state.value = _state.value.copy(userQuestionsSupported = true)
        val snapshot = open.snapshot
        if (snapshot == null) {
            clearPendingQuestion()
            return
        }
        if (snapshot.pendingQuestion.requestId in endedQuestionIds) return
        installPendingQuestion(snapshot, receivedAt, fromOpen = true)
    }

    private fun applyQuestionEvent(data: JsonObject) {
        val snapshot = DesktopUserQuestions.parseEvent(data, conversationId) ?: return
        val requestId = snapshot.pendingQuestion.requestId
        if (requestId in endedQuestionIds) return
        // 重复推送不重算截止时间，也不重置本端草稿和页码。
        if (_state.value.pendingQuestion?.pending?.requestId == requestId) return
        installPendingQuestion(snapshot, monotonicMs(), fromOpen = false)
    }

    /** 同一 key 保留草稿与页码；新请求或不同会话不继承任何界面状态。 */
    private fun installPendingQuestion(snapshot: UserQuestionSnapshot, receivedAt: Long, fromOpen: Boolean) {
        val pending = snapshot.pendingQuestion
        val requestId = pending.requestId
        val old = _state.value.pendingQuestion?.takeIf { it.pending.requestId == requestId }
        if (old == null && _state.value.pendingQuestion != null) {
            rememberQuestionEnded(_state.value.pendingQuestion?.pending?.requestId)
        }
        if (old == null) expiredSyncedFor = null
        questionDrafts.retain(machineId, conversationId, requestId)
        val saved = questionDrafts.load(machineId, conversationId, requestId)
        val page = (old?.page ?: saved?.page ?: 0).coerceIn(0, pending.questions.lastIndex)
        val sourceDrafts = old?.drafts ?: saved?.drafts ?: emptyMap()
        val drafts = pending.questions.associate { question ->
            question.id to UserQuestionDrafting.normalized(question, sourceDrafts[question.id] ?: UserQuestionDrafting.initial())
        }
        val lockedExpired = saved?.expired == true || snapshot.remainingMs <= 0L
        if (lockedExpired) questionDrafts.markExpired(machineId, conversationId, requestId)
        val remaining = if (lockedExpired) 0L else snapshot.remainingMs
        val submitting = old?.submitting == true
        val ui = RemotePendingQuestionUi(
            pending = pending,
            remainingMs = remaining,
            page = page,
            drafts = drafts,
            submitting = submitting,
        )
        // 已到零的请求即使后续载荷声称仍有时间也不恢复可答；只能等电脑收起或换新请求。
        questionDeadlineMonoMs = saturatingAdd(receivedAt, remaining)
        if (fromOpen && remaining == 0L) expiredSyncedFor = requestId
        _state.value = _state.value.copy(pendingQuestion = ui, userQuestionsSupported = true)
        updateConversationPendingQuestions(1)
        questionDrafts.saveDraft(machineId, conversationId, requestId, page, drafts)
        startQuestionTicker(requestId)
    }

    /** 仅接受与当前键完全匹配的收起事件；旧请求和新请求互不覆盖。 */
    private fun applyQuestionResolved(data: JsonObject) {
        val requestId = data.string("requestId")?.takeIf { it.isNotBlank() } ?: return
        val ui = _state.value.pendingQuestion ?: return
        if (ui.pending.requestId != requestId) return
        val reason = data.string("reason")
        val source = data.string("source")
        val ownSubmit = ui.submitting && reason == "submitted" && source == "phone"
        clearPendingQuestion()
        updateConversationPendingQuestions(0)
        val notice = when (reason) {
            "submitted" -> when (source) {
                "desktop" -> "已在电脑端作答"
                "phone" -> if (ownSubmit) null else "已在其他设备回答"
                else -> "问题已处理"
            }
            "timeout" -> "等待回答超时"
            "cancelled" -> "本轮已停止"
            else -> "问题已处理"
        }
        if (notice != null) _state.value = _state.value.copy(notice = notice)
    }

    private fun startQuestionTicker(requestId: String) {
        questionTicker?.cancel()
        questionTicker = viewModelScope.launch {
            while (true) {
                val ui = _state.value.pendingQuestion
                if (ui == null || ui.pending.requestId != requestId) return@launch
                val calibrated = (questionDeadlineMonoMs - elapsedRealtimeMs()).coerceAtLeast(0L)
                val locked = questionDrafts.isExpired(machineId, conversationId, requestId)
                val remaining = if (locked) 0L else calibrated
                if (remaining != ui.remainingMs) {
                    _state.value = _state.value.copy(pendingQuestion = ui.copy(remainingMs = remaining))
                }
                if (remaining == 0L) {
                    questionDrafts.markExpired(machineId, conversationId, requestId)
                    if (expiredSyncedFor != requestId) {
                        expiredSyncedFor = requestId
                        // 手机从不在本机代答、执行超时策略或续时；只向电脑核实最终状态。
                        if (opened && service.link.value == DesktopLinkState.Connected) open()
                    }
                    break
                }
                // 显示按秒向上取整；下次变化发生在跨越下一个整秒时，也正好在截止时刻归零。
                val step = ((remaining - 1L) % 1000L) + 1L
                delay(minOf(remaining, step).coerceAtLeast(1L))
            }
        }
    }

    private fun saturatingAdd(base: Long, delta: Long): Long =
        if (delta > 0L && base > Long.MAX_VALUE - delta) Long.MAX_VALUE else base + delta

    private fun updateConversationPendingQuestions(count: Int) {
        conversation = JsonObject(conversation + ("pendingQuestions" to JsonPrimitive(count)))
    }

    /** 取消计时、清内存草稿；不修改普通聊天草稿、附件或审批。 */
    private fun clearPendingQuestion() {
        questionTicker?.cancel()
        questionTicker = null
        expiredSyncedFor = null
        val pending = _state.value.pendingQuestion
        if (pending != null) {
            rememberQuestionEnded(pending.pending.requestId)
            _state.value = _state.value.copy(pendingQuestion = null)
        }
        questionDrafts.retain(machineId, conversationId, null)
    }

    private fun rememberQuestionEnded(requestId: String?) {
        if (requestId.isNullOrBlank()) return
        endedQuestionIds += requestId
        while (endedQuestionIds.size > 64) {
            val first = endedQuestionIds.firstOrNull() ?: break
            endedQuestionIds.remove(first)
        }
    }

    private fun editableQuestion(): RemotePendingQuestionUi? {
        val state = _state.value
        val ui = state.pendingQuestion ?: return null
        if (!state.live || state.readOnly != null || ui.submitting || ui.remainingMs <= 0L) return null
        return ui
    }

    private fun editQuestionDraft(questionId: String, transform: (UserQuestion, UserQuestionDraft) -> UserQuestionDraft) {
        val state = _state.value
        val ui = editableQuestion() ?: return
        val question = ui.pending.questions.getOrNull(ui.page) ?: return
        if (question.id != questionId) return
        val old = ui.drafts[questionId] ?: UserQuestionDrafting.initial()
        val next = UserQuestionDrafting.normalized(question, transform(question, old))
        if (next == old) return
        val drafts = ui.drafts + (questionId to next)
        _state.value = state.copy(pendingQuestion = ui.copy(drafts = drafts))
        questionDrafts.saveDraft(machineId, conversationId, ui.pending.requestId, ui.page, drafts)
    }

    fun toggleQuestionOption(questionId: String, optionId: String) = editQuestionDraft(questionId) { q, draft ->
        UserQuestionDrafting.toggleOption(q, draft, optionId)
    }

    fun setQuestionCustom(questionId: String, text: String) = editQuestionDraft(questionId) { q, draft ->
        UserQuestionDrafting.setCustom(q, draft, text)
    }

    fun toggleQuestionSkip(questionId: String) = editQuestionDraft(questionId) { q, draft ->
        UserQuestionDrafting.toggleSkip(q, draft)
    }

    fun toggleQuestionDelegated(questionId: String) = editQuestionDraft(questionId) { q, draft ->
        UserQuestionDrafting.toggleDelegate(q, draft)
    }

    fun nextQuestion() = changeQuestionPage(1)

    fun previousQuestion() = changeQuestionPage(-1)

    private fun changeQuestionPage(delta: Int) {
        val ui = editableQuestion() ?: return
        val question = ui.pending.questions[ui.page]
        if (delta > 0 && !UserQuestionDrafting.isValid(question, ui.drafts.getValue(question.id))) return
        val target = (ui.page + delta).coerceIn(0, ui.pending.questions.lastIndex)
        if (target == ui.page) return
        _state.value = _state.value.copy(pendingQuestion = ui.copy(page = target))
        questionDrafts.saveDraft(machineId, conversationId, ui.pending.requestId, target, ui.drafts)
    }

    /** 只提交一次完整、合法的整组答案；失败保留草稿，适合修正后重试。 */
    fun submitAnswers() {
        val state = _state.value
        val ui = editableQuestion() ?: return
        val answers = UserQuestionDrafting.toAnswers(ui.pending.questions, ui.drafts) ?: return
        val requestId = ui.pending.requestId
        _state.value = state.copy(pendingQuestion = ui.copy(submitting = true), notice = null)
        viewModelScope.launch {
            try {
                val data = service.request(
                    machineId,
                    DesktopUserQuestions.ANSWER_OP,
                    DesktopUserQuestions.answerArgs(conversationId, requestId, answers),
                )
                if (!DesktopUserQuestions.isAnswerAccepted(data, requestId)) {
                    throw DesktopRemoteException("bad_reply", "电脑未确认收到回答，请重新核实")
                }
                onAnswerAccepted(requestId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: DesktopRemoteException) {
                onAnswerFailed(requestId, error)
            } catch (error: Exception) {
                onAnswerFailed(requestId, DesktopRemoteException("error", error.message ?: "提交失败，请重试"))
            }
        }
    }

    private fun onAnswerAccepted(requestId: String) {
        if (_state.value.pendingQuestion?.pending?.requestId != requestId) return
        clearPendingQuestion()
        updateConversationPendingQuestions(0)
        _state.value = _state.value.copy(notice = null)
    }

    private fun onAnswerFailed(requestId: String, error: DesktopRemoteException) {
        val current = _state.value.pendingQuestion ?: return
        if (current.pending.requestId != requestId) return
        val message = error.message?.takeIf { it.isNotBlank() } ?: "提交失败，请重试"
        val keepDraft = {
            _state.value = _state.value.copy(
                pendingQuestion = _state.value.pendingQuestion?.takeIf { it.pending.requestId == requestId }?.copy(submitting = false),
                notice = message,
            )
        }
        when (error.code) {
            "bad_request" -> keepDraft()
            "resolved" -> {
                clearPendingQuestion()
                updateConversationPendingQuestions(0)
                _state.value = _state.value.copy(notice = message)
                if (service.link.value == DesktopLinkState.Connected) open()
            }
            "unpaired" -> {
                clearPendingQuestion()
                updateConversationPendingQuestions(0)
                _state.value = _state.value.copy(notice = message, unpaired = true)
            }
            "read_only" -> {
                conversation = JsonObject(conversation + ("readOnly" to JsonPrimitive(message)))
                _state.value = _state.value.copy(
                    pendingQuestion = current.copy(submitting = false),
                    readOnly = message,
                    notice = message,
                )
            }
            "not_found" -> {
                clearPendingQuestion()
                updateConversationPendingQuestions(0)
                _state.value = _state.value.copy(notice = message)
            }
            "unsupported", "unknown_op" -> {
                clearPendingQuestion()
                updateConversationPendingQuestions(0)
                _state.value = _state.value.copy(
                    userQuestionsSupported = false,
                    notice = "电脑端不支持交互式问答，请更新电脑端后重试",
                )
            }
            // not_subscribed 重新订阅；网络结果未知时先取快照核实，绝不自动重发答复。
            "not_subscribed", "timeout", "disconnected", "offline", "send_failed", "auth", "bad_reply", "error" -> {
                _state.value = _state.value.copy(
                    pendingQuestion = current.copy(submitting = false),
                    notice = message,
                )
                if (service.link.value == DesktopLinkState.Connected) open(noticeAfterOpen = message)
            }
            else -> keepDraft()
        }
    }

    // ---- 操作 ---------------------------------------------------------------

    /** 发出一条消息和已上传的附件；失败时把原文交给 [onFailed] 放回输入框，附件留在待发送区。 */
    fun send(text: String, followUp: Boolean = false, reportOnly: Boolean = false, onFailed: (String) -> Unit) {
        if (_state.value.pendingQuestion != null) {
            // 命令层独立拦截 UI 快捷键等入口；不让原文被 Composer 当成功清掉，也不创建乐观气泡。
            publish { it.copy(notice = QUESTION_SEND_BLOCKED) }
            viewModelScope.launch {
                kotlinx.coroutines.yield()
                onFailed(text)
            }
            return
        }
        if (!_state.value.live || _state.value.sending || _state.value.approvals.any { it.isAgent }) return
        val trimmed = text.trim()
        val attached = if (reportOnly) emptyList() else outgoing.toList()
        if (attached.any { it.status != UploadStatus.UPLOADED }) return
        if (trimmed.isEmpty() && attached.isEmpty()) return
        val creating = drafting
        val duringTurn = !creating && _state.value.busy && _state.value.queueSupported
        val settings = currentSettings()
        if (creating && settings == null) return
        val op = if (creating) "create" else "send"
        val args = DesktopUserQuestions.withCapability(buildJsonObject {
            put("conversationId", conversationId)
            put("text", trimmed)
            if (duringTurn && followUp) put("followUp", true)
            if (attached.isNotEmpty()) put("attachments", JsonArray(attached.map { JsonPrimitive(it.attachmentId) }))
            if (creating && settings != null) {
                put("providerId", settings.providerId)
                put("modelId", settings.modelId)
                draftPersonaId?.let { put("personaId", it) }
                draftProject?.let { put("projectId", it.id) }
                if (settings.networkAvailable) put("network", settings.networkOn)
                if (settings.thinkingToggle) put("thinking", settings.thinkingOn)
                settings.effort?.let { put("effort", it) }
                settings.approval?.takeIf { it.perConversation }?.let { put("approvalMode", it.mode) }
                if (settings.agentControls && settings.planAvailable) put("plan", settings.plan)
            }
        })
        val fingerprint = "$op:$args"
        val retrying = pendingSend?.fingerprint == fingerprint
        if (_state.value.busy && attached.isNotEmpty() && !retrying) {
            publish { it.copy(notice = "电脑正在回复，请等本轮结束后再发送附件") }
            onFailed(text)
            return
        }
        val command = pendingSend?.takeIf { retrying }
            ?: PendingSend(fingerprint, UUID.randomUUID().toString()).also { pendingSend = it }
        val now = System.currentTimeMillis()
        val local = Pending(
            ChatMessage(
                messageId = "local:" + UUID.randomUUID(),
                sessionId = conversationId,
                role = Role.USER,
                status = MessageStatus.PENDING,
                createdAt = now,
                updatedAt = now,
                fragments = if (trimmed.isEmpty()) emptyList() else listOf(MessageFragment.Text("local:$now", trimmed)),
                rawText = trimmed,
                attachments = attached.map { item ->
                    Attachment(
                        id = "local:" + item.id,
                        name = item.name,
                        mimeType = item.mime,
                        label = if (AttachmentMime.isImage(item.mime)) "图片" else null,
                    )
                },
            ),
        )
        // A queued input is not a transcript entry until the desktop consumes it.
        if (!duringTurn) optimistic += local
        if (!duringTurn) awaitingReply = AwaitingReply(
            knownAssistantIds = raw.filter { it.string("role") == "assistant" }.mapNotNullTo(HashSet()) { it.string("id") },
            placeholder = ChatMessage(
                messageId = "local:reply:" + UUID.randomUUID(),
                sessionId = conversationId,
                role = Role.ASSISTANT,
                status = MessageStatus.STREAMING,
                createdAt = now,
                updatedAt = now,
                fragments = emptyList(),
                rawText = "",
                model = settings?.speaker,
            ),
        )
        outgoing.removeAll(attached)
        publish { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, op, JsonObject(args + ("cmdId" to JsonPrimitive(command.cmdId))))
                pendingSend = null
                val messageId = data.string("messageId")
                if (messageId != null && raw.any { it.string("id") == messageId }) optimistic.remove(local)
                else local.messageId = messageId
                attached.forEach(::deleteStaged)
                if (creating) becomeConversation()
                onSent(conversationId)
                publish { it }
            } catch (error: DesktopRemoteException) {
                if (error.code !in listOf("timeout", "disconnected", "send_failed")) pendingSend = null
                if (creating && error.code == "conflict") {
                    // 只有本机生成的 id 会撞上：上一次 create 其实成功了，只是答复丢了。
                    optimistic.remove(local)
                    attached.forEach(::deleteStaged)
                    becomeConversation()
                    publish { it }
                    return@launch
                }
                optimistic.remove(local)
                awaitingReply = null
                // 电脑已不认这些附件（过期或电脑重启）：标为失败，点一下就重新上传。
                if (error.code == "not_found") attached.forEach { it.markFailed() }
                outgoing.addAll(0, attached)
                val heldForQuestion = error.code == "question_pending"
                publish { it.copy(notice = if (heldForQuestion) QUESTION_SEND_BLOCKED else error.message) }
                onFailed(text)
                if (heldForQuestion && opened && service.link.value == DesktopLinkState.Connected) {
                    open(noticeAfterOpen = QUESTION_SEND_BLOCKED)
                }
            } finally {
                publish { it.copy(sending = false) }
            }
        }
    }

    /** 电脑已建好对话：此后按普通对话同步。 */
    private fun becomeConversation() {
        drafting = false
        draftJob?.cancel()
        opened = false
        open()
    }

    // ---- 逐字放出 -------------------------------------------------------------

    /**
     * 电脑大约每秒才推一次整条回答，原样显示就是一秒一大段。这里把收到的内容按时间线逐字放出：
     * 速度按最近两次推送的间隔算，下一段到时正好放完；回答写完后剩下的在 [REVEAL_FINISH_MS] 内放完。
     * 推进节奏与聊天页的流式分批一样取 [StreamRenderPacing]：帧率健康时每帧推进，一卡就放宽。
     *
     * [fresh] 为真表示这条回答是这次在看时才出现的，从头放（写完才第一次出现的短回答也一样，只是放得快）；
     * 打开时已经写了一半的直接显示，只对之后的增长放字。
     */
    private fun trackReveal(message: JsonObject, fresh: Boolean) {
        if (message.string("role") != "assistant") return
        val id = message.string("id") ?: return
        val streaming = (message["meta"] as? JsonObject)?.bool("streaming") == true
        val total = DesktopStreamReveal.length(message)
        val now = monotonicMs()
        var reveal = reveals[id]
        if (reveal == null) {
            if (!fresh && !streaming) return
            reveal = Reveal(
                shown = if (fresh) 0.0 else total.toDouble(),
                target = total,
                speed = 0.0,
                lastGrowthAt = now,
                intervalMs = REVEAL_DEFAULT_INTERVAL_MS,
                finished = !streaming,
            )
            reveals[id] = reveal
        } else {
            if (total > reveal.target) {
                val gap = (now - reveal.lastGrowthAt).toDouble()
                reveal.intervalMs = (reveal.intervalMs * 0.6 + gap * 0.4)
                    .coerceIn(REVEAL_MIN_INTERVAL_MS, REVEAL_MAX_INTERVAL_MS)
                reveal.lastGrowthAt = now
            }
            reveal.target = total
            if (reveal.shown > total) reveal.shown = total.toDouble()
            reveal.finished = !streaming
        }
        val backlog = reveal.target - reveal.shown
        if (backlog <= 0.0) {
            if (reveal.finished) {
                reveals.remove(id)
                revealMapped.remove(id)
            }
            return
        }
        val window = if (reveal.finished) REVEAL_FINISH_MS else reveal.intervalMs
        reveal.speed = maxOf(backlog / window, backlog / REVEAL_MAX_LAG_MS, REVEAL_MIN_SPEED)
        ensureRevealTicker()
    }

    /** 整份快照换进来之后：已在放的回答继续放到新长度，不在了的丢掉；正等着的新回答从头放。 */
    private fun syncReveals() {
        val ids = raw.mapNotNullTo(HashSet()) { it.string("id") }
        reveals.keys.retainAll(ids)
        revealMapped.keys.retainAll(ids)
        val known = awaitingReply?.knownAssistantIds
        raw.forEach { message ->
            val id = message.string("id") ?: return@forEach
            trackReveal(message, fresh = known != null && id !in known)
        }
    }

    private fun ensureRevealTicker() {
        if (revealJob?.isActive == true) return
        revealJob = viewModelScope.launch {
            var last = monotonicMs()
            while (true) {
                delay(StreamRenderPacing.windowMillis(REVEAL_FRAME_MS))
                val now = monotonicMs()
                val elapsed = (now - last).toDouble()
                last = now
                var pending = false
                val done = ArrayList<String>()
                for ((id, reveal) in reveals) {
                    if (reveal.shown < reveal.target) {
                        reveal.shown = minOf(reveal.target.toDouble(), reveal.shown + reveal.speed * elapsed)
                    }
                    when {
                        reveal.shown < reveal.target -> pending = true
                        reveal.finished -> done += id
                    }
                }
                done.forEach {
                    reveals.remove(it)
                    revealMapped.remove(it)
                }
                publish { it }
                if (!pending) break
            }
        }
    }

    private fun revealed(id: String, item: JsonObject, reveal: Reveal): ChatMessage? {
        val budget = reveal.shown.toInt()
        revealMapped[id]?.takeIf { it.first === item && it.second == budget }?.let { return it.third }
        return DesktopMessageMapper.map(conversationId, DesktopStreamReveal.truncate(item, budget))
            ?.also { revealMapped[id] = Triple(item, budget, it) }
    }

    private fun monotonicMs(): Long = elapsedRealtimeMs()

    // ---- 附件 ---------------------------------------------------------------

    fun attach(uris: List<Uri>) = uris.forEach(::attach)

    fun attach(uri: Uri) {
        viewModelScope.launch {
            val meta = withContext(dispatchers.io) { files.probe(uri) }
            if (meta == null) {
                publish { it.copy(notice = "无法读取所选附件") }
                return@launch
            }
            if (outgoing.size >= 10) {
                publish { it.copy(notice = "单条消息最多添加 10 个附件") }
                return@launch
            }
            val item = Outgoing(UUID.randomUUID().toString(), uri, meta.name, meta.mimeType)
            outgoing += item
            val refusal = refusalFor(item)
                ?: if (meta.sizeBytes > RemoteAttachmentFiles.MAX_BYTES) tooLarge(item) else null
            if (refusal != null) {
                item.status = UploadStatus.FAILED
                publish { it.copy(notice = refusal) }
                return@launch
            }
            startUpload(item)
        }
    }

    fun retryAttachment(id: String) {
        val item = outgoing.firstOrNull { it.id == id && it.status == UploadStatus.FAILED } ?: return
        refusalFor(item)?.let { refusal ->
            publish { it.copy(notice = refusal) }
            return
        }
        startUpload(item)
    }

    fun removeAttachment(id: String) {
        val item = outgoing.firstOrNull { it.id == id } ?: return
        outgoing.remove(item)
        item.job?.cancel()
        cancelOnDesktop(item)
        deleteStaged(item)
        publish { it }
    }

    /** 拍照、选图前的提示：当前模型看不了图。 */
    fun refuseImages() = publish { it.copy(notice = IMAGE_REFUSED) }

    /** 电脑给的准入规则先在手机上拦一遍，省得传完才被拒。 */
    private fun refusalFor(item: Outgoing): String? {
        val rules = attachmentRules() ?: return "电脑端版本不支持附件，请更新"
        if (AttachmentMime.isImage(item.mime) && !rules.images) return IMAGE_REFUSED
        return null
    }

    private fun attachmentRules(): RemoteAttachmentRules? = currentSettings()?.attachments

    private fun currentSettings(): RemoteSettings? = pendingSettings ?: draftSettings ?: settingsOf(conversation)

    private fun startUpload(item: Outgoing) {
        item.status = UploadStatus.UPLOADING
        item.uploadId = null
        item.attachmentId = null
        publish { it }
        item.job = viewModelScope.launch { upload(item) }
    }

    /**
     * 先在本机留一份副本并算出摘要，再按电脑给的分片大小逐片发送，每片等到答复再发下一片。
     * 同一时刻只传一个文件：分片与其他请求共用一条连接，电脑对每台手机的请求也是逐个处理。
     */
    private suspend fun upload(item: Outgoing) {
        try {
            uploadLock.withLock {
                val staged = item.staged
                    ?: withContext(dispatchers.io) { files.stage(item.uri) }?.also { item.staged = it }
                    ?: throw IOException()
                val begin = service.request(machineId, "upload_begin", buildJsonObject {
                    put("conversationId", conversationId)
                    put("name", item.name)
                    put("mime", item.mime)
                    put("size", staged.size)
                    put("sha256", staged.sha256)
                    // 对话还没建：电脑按草稿选的模型判断附件能否接收。
                    if (drafting) draftSettings?.let { settings ->
                        put("providerId", settings.providerId)
                        put("modelId", settings.modelId)
                        draftPersonaId?.let { put("personaId", it) }
                    }
                })
                val uploadId = begin.string("uploadId") ?: throw DesktopRemoteException("bad_reply", "电脑未响应")
                item.uploadId = uploadId
                val chunkSize = (begin.long("chunkSize") ?: DEFAULT_CHUNK_BYTES).toInt()
                    .coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES)
                val buffer = ByteArray(chunkSize)
                withContext(dispatchers.io) { staged.file.inputStream() }.use { input ->
                    var index = 0
                    while (true) {
                        val read = withContext(dispatchers.io) { input.readUpTo(buffer) }
                        if (read <= 0) break
                        val data = withContext(dispatchers.default) {
                            Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                        }
                        service.request(machineId, "upload_chunk", buildJsonObject {
                            put("uploadId", uploadId)
                            put("index", index)
                            put("data", data)
                        })
                        index++
                    }
                }
                val end = service.request(machineId, "upload_end", buildJsonObject { put("uploadId", uploadId) })
                item.attachmentId = end.string("attachmentId") ?: uploadId
                item.status = UploadStatus.UPLOADED
                publish { it }
            }
        } catch (error: DesktopRemoteException) {
            failUpload(item, error.message)
        } catch (_: RemoteAttachmentFiles.TooLargeException) {
            failUpload(item, tooLarge(item))
        } catch (_: IOException) {
            failUpload(item, "无法读取 ${item.name}")
        }
    }

    private fun failUpload(item: Outgoing, reason: String?) {
        if (item !in outgoing) return
        cancelOnDesktop(item)
        item.markFailed()
        publish { it.copy(notice = reason) }
    }

    private fun Outgoing.markFailed() {
        status = UploadStatus.FAILED
        uploadId = null
        attachmentId = null
    }

    private fun cancelOnDesktop(item: Outgoing) {
        val id = item.attachmentId ?: item.uploadId ?: return
        service.requestQuietly(machineId, "upload_cancel", buildJsonObject { put("uploadId", id) })
    }

    private fun deleteStaged(item: Outgoing) {
        val file = item.staged?.file ?: return
        item.staged = null
        viewModelScope.launch(dispatchers.io) { files.delete(file) }
    }

    private fun tooLarge(item: Outgoing) =
        "${item.name} 超过 ${RemoteAttachmentFiles.MAX_BYTES / 1024 / 1024} MB，无法从手机发送"

    fun stopApproval(approval: RemoteApproval) = launchQuietly("stop", buildJsonObject {
        put("conversationId", approval.sourceConversationId ?: approval.conversationId)
        put("requestId", approval.requestId)
    })

    fun stop() = launchQuietly("stop", buildJsonObject { put("conversationId", conversationId) })

    private fun references(data: JsonObject): Map<String, RemoteAgent> =
        RemoteTasks.parseAgents(buildJsonObject { put("agents", data["dispatches"] ?: JsonArray(emptyList())) },
            monotonicMs()).associateBy { it.id }

    private var dispatchRequest = 0
    private var dispatchVersion: Long? = null
    private var dispatchPages = 0

    private fun refreshDispatchPage() {
        val filter = _state.value.dispatchFilter
        if (filter != "active") loadDispatchPage(filter, refresh = true)
    }

    fun dispatchPage(filter: String, more: Boolean = false) {
        loadDispatchPage(filter, more)
    }

    private fun loadDispatchPage(filter: String, more: Boolean = false, refresh: Boolean = false) {
        val before = if (more) _state.value.dispatchNext ?: return else null
        val request = ++dispatchRequest
        // A push during "load more" must also refresh the page being requested.
        val previousPages = dispatchPages
        dispatchPages = when {
            more -> previousPages + 1
            refresh -> previousPages.coerceAtLeast(1)
            else -> 1
        }
        _state.value = _state.value.copy(dispatchFilter = filter, dispatchLoading = filter != "active",
            dispatchRows = if (more || refresh) _state.value.dispatchRows else emptyList(), dispatchNext = null)
        if (filter == "active") return
        viewModelScope.launch {
            try {
                var cursor = before
                val rows = mutableListOf<RemoteAgent>()
                if (more) rows.addAll(_state.value.dispatchRows)
                var loaded = if (more) previousPages else 0
                do {
                    val data = service.request(machineId, "dispatch", buildJsonObject {
                        put("conversationId", conversationId)
                        put("filter", filter)
                        cursor?.let { put("before", it) }
                    })
                    if (request != dispatchRequest) return@launch
                    rows.addAll(RemoteTasks.parseAgents(data, monotonicMs()))
                    cursor = data.long("next")
                    loaded++
                } while (loaded < dispatchPages && cursor != null)
                dispatchPages = loaded
                _state.value = _state.value.copy(dispatchRows = rows.distinctBy { it.id },
                    dispatchNext = cursor, dispatchLoading = false)
            } catch (error: DesktopRemoteException) {
                if (request != dispatchRequest) return@launch
                dispatchPages = if (more) previousPages else 1
                publish { it.copy(dispatchLoading = false, notice = error.message,
                    dispatchRows = if (refresh) emptyList() else it.dispatchRows, dispatchNext = before) }
            }
        }
    }

    fun dispatchAction(action: String, task: String) {
        if (!_state.value.live) return
        if (action == "stop") return stopTask(task)
        if (action == "continue") {
            val state = _state.value
            if (state.busy || state.sending || state.pendingQuestion != null || state.approvals.isNotEmpty()) {
                publish { it.copy(notice = "请先等待主对话空闲") }
                return
            }
            send("继续回报", reportOnly = true) {}
            return
        }
        viewModelScope.launch {
            try {
                service.request(machineId, "dispatch", buildJsonObject {
                    put("conversationId", conversationId)
                    put("taskId", task)
                    put("action", action)
                })
                if (action == "resume" || action == "retry") dispatchPage("active") else refreshDispatchPage()
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            }
        }
    }

    fun stopTask(taskId: String) {
        if (!_state.value.live) return
        viewModelScope.launch {
            try {
                service.request(machineId, "stop_task", buildJsonObject {
                    put("conversationId", conversationId)
                    put("taskId", taskId)
                })
            } catch (error: DesktopRemoteException) {
                if (error.code != "resolved") publish { it.copy(notice = error.message) }
            }
        }
    }

    fun openAgent(agentId: String) {
        if (!_state.value.tasksSupported) return
        agentJob?.cancel()
        agentWatch = null
        pendingAgentPushes.clear()
        val keep = _state.value.agentPage?.takeIf { it.agentId == agentId }
        val live = _state.value.live
        _state.value = _state.value.copy(agentPage = keep?.copy(loading = live) ?: RemoteAgentPage(agentId, loading = live))
        if (!live) return
        agentJob = viewModelScope.launch {
            try {
                val data = service.request(machineId, "agent_open", buildJsonObject {
                    put("conversationId", conversationId)
                    put("agentId", agentId)
                })
                if (_state.value.agentPage?.agentId != agentId) return@launch
                agentWatch = data.long("watch")
                val activities = (data["activities"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.let(RemoteTasks::parseActivity) }
                _state.value = _state.value.copy(
                    agentPage = RemoteAgentPage(agentId, activities, data.bool("hasEarlier") == true, loading = false),
                )
                pendingAgentPushes.forEach(::onAgentPush)
                pendingAgentPushes.clear()
            } catch (error: DesktopRemoteException) {
                if (_state.value.agentPage?.agentId != agentId) return@launch
                if (error.code == "offline" || error.code == "disconnected") {
                    _state.value = _state.value.copy(agentPage = _state.value.agentPage?.copy(loading = false))
                } else {
                    publish { it.copy(agentPage = null, notice = error.message) }
                }
                pendingAgentPushes.clear()
            }
        }
    }

    fun closeAgent() {
        agentJob?.cancel()
        agentWatch = null
        pendingAgentPushes.clear()
        if (_state.value.agentPage == null) return
        _state.value = _state.value.copy(agentPage = null)
        if (opened) service.requestQuietly(machineId, "agent_close", JsonObject(emptyMap()))
    }

    private fun onAgentPush(data: JsonObject) {
        val watch = agentWatch ?: return
        val page = _state.value.agentPage ?: return
        if (data.long("watch") != watch || data.string("agentId") != page.agentId) return
        val items = (data["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        _state.value = _state.value.copy(agentPage = page.copy(
            activities = RemoteTasks.merge(if (data.bool("reset") == true) emptyList() else page.activities, items),
            hasEarlier = data.bool("hasEarlier") ?: page.hasEarlier,
        ))
    }

    /** 下载回答交付的文件，完成后放进 [RemoteConversationUiState.openedFile]。 */
    fun openFile(file: FileInfo) {
        if (!_state.value.live || file.id in _state.value.downloads) return
        publish { it.copy(downloads = it.downloads + (file.id to 0f)) }
        viewModelScope.launch {
            var part: File? = null
            try {
                var version: String? = null
                var received = 0L
                do {
                    val data = service.request(machineId, "file", buildJsonObject {
                        put("fileId", file.id)
                        put("offset", received)
                        version?.let { put("version", it) }
                    })
                    val current = data.string("version") ?: throw DesktopRemoteException("bad_reply", "电脑未响应")
                    val size = data.long("size") ?: throw DesktopRemoteException("bad_reply", "电脑未响应")
                    version = current
                    downloaded[file.id]?.takeIf { it.first == current && it.second.file.exists() }?.let { (_, kept) ->
                        publish { it.copy(openedFile = kept) }
                        return@launch
                    }
                    val bytes = kotlin.io.encoding.Base64.decode(data.string("data").orEmpty())
                    if (bytes.isEmpty() && received < size) throw DesktopRemoteException("bad_reply", "文件下载中断，请重试")
                    withContext(dispatchers.io) {
                        val target = part ?: files.newDownload().also { part = it }
                        target.appendBytes(bytes)
                    }
                    received += bytes.size
                    publish { it.copy(downloads = it.downloads + (file.id to if (size > 0) received.toFloat() / size else 1f)) }
                } while (received < size)
                val saved = RemoteFile(withContext(dispatchers.io) { files.keepDownload(part!!, file.name) }, file.name)
                downloaded[file.id] = version!! to saved
                publish { it.copy(openedFile = saved) }
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } catch (_: IOException) {
                publish { it.copy(notice = "无法保存文件，请检查存储空间") }
            } finally {
                part?.delete()
                publish { it.copy(downloads = it.downloads - file.id) }
            }
        }
    }

    fun closeFile() = publish { it.copy(openedFile = null) }

    /** [note] 随拒绝发给外部 Agent，它据此继续；不附说明时它停下。 */
    fun approve(requestId: String, decision: String, note: String? = null) {
        if (_state.value.answeringApproval == requestId) return
        publish { it.copy(answeringApproval = requestId) }
        viewModelScope.launch {
            try {
                service.request(machineId, "approve", buildJsonObject {
                    put("requestId", requestId)
                    put("decision", decision)
                    note?.trim()?.takeIf { it.isNotEmpty() }?.let { put("note", it) }
                })
                publish { state -> state.copy(approvals = state.approvals.filterNot { it.requestId == requestId }) }
            } catch (error: DesktopRemoteException) {
                publish { state ->
                    state.copy(
                        approvals = if (error.code == "resolved") state.approvals.filterNot { it.requestId == requestId } else state.approvals,
                        notice = error.message,
                    )
                }
            } finally {
                publish { it.copy(answeringApproval = it.answeringApproval.takeIf { id -> id != requestId }) }
            }
        }
    }

    fun loadOlder() {
        val first = raw.firstOrNull()?.string("id") ?: return
        if (_state.value.loadingOlder || !opened) return
        publish { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, "older", buildJsonObject {
                    put("conversationId", conversationId)
                    put("before", first)
                    put("limit", 30)
                })
                val older = (data["messages"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    .filter { item -> raw.none { it.string("id") == item.string("id") } }
                raw.addAll(0, older)
                publish { it.copy(loadingOlder = false, hasOlder = data.bool("hasOlder") == true,
                    dispatchRefs = it.dispatchRefs + references(data)) }
            } catch (error: DesktopRemoteException) {
                publish { it.copy(loadingOlder = false, notice = error.message) }
            }
        }
    }

    /** 拉取只发了预览的那条消息的全文。 */
    fun loadFull(messageId: String) {
        val preview = raw.firstOrNull { it.string("id") == messageId } ?: return
        if (!_state.value.live || !loadingFull.add(messageId)) return
        viewModelScope.launch {
            try {
                val data = service.request(machineId, "full", buildJsonObject {
                    put("conversationId", conversationId)
                    put("messageId", messageId)
                })
                (data["message"] as? JsonObject)?.let { message ->
                    val index = raw.indexOfFirst { it.string("id") == messageId }
                    if (index < 0 || raw[index] != preview || message.string("id") != messageId) return@launch
                    expandedPreviews[messageId] = preview
                    raw[index] = message
                    publish { state ->
                        if (message.long("truncated") != null) state.copy(notice = "消息过长，请在电脑上查看剩余内容")
                        else state
                    }
                }
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } finally {
                loadingFull.remove(messageId)
            }
        }
    }

    // ---- 模型与开关 -----------------------------------------------------------

    fun loadModels() {
        if (_state.value.loadingModels || !opened) return
        // 只复用当前 Agent 的模型缓存，其他 Agent 的授权状态等电脑刷新。
        val agentId = currentSettings()?.takeIf { it.isAgent }?.providerId
        val cached = service.cachedModelGroups(machineId)
            ?.filter { !it.isAgent || it.providerId == agentId }
            ?.let(::selectable)?.takeIf { it.isNotEmpty() }
        publish { it.copy(loadingModels = true, modelGroups = cached.orEmpty()) }
        viewModelScope.launch {
            try {
                val groups = service.modelGroups(machineId)
                publish { it.copy(loadingModels = false, modelGroups = if (opened) selectable(groups) else emptyList()) }
            } catch (error: DesktopRemoteException) {
                publish { it.copy(loadingModels = false, notice = error.message.takeIf { cached == null }) }
            }
        }
    }

    /** 对话开始后不能在模型与外部 Agent 之间切换，也不能换成另一个 Agent。 */
    private fun selectable(groups: List<RemoteModelGroup>): List<RemoteModelGroup> {
        val settings = currentSettings()
        if (drafting || settings == null) return groups
        return if (settings.isAgent) groups.filter { it.providerId == settings.providerId } else groups.filterNot { it.isAgent }
    }

    fun selectModel(group: RemoteModelGroup, model: RemoteModelChoice) {
        if (drafting) {
            val previous = draftSettings
            if (previous?.providerId != group.providerId) {
                agentHistory = null
                terminalHistory = emptyList()
                draftProjectId = null
                loadSessions(null)
            }
            draftSettings = previous?.copy(
                // 审批模式随 Agent 而定，换了就等电脑给出新的。
                approval = previous.approval.takeIf { previous.providerId == group.providerId || (!group.isAgent && !previous.isAgent) },
                providerId = group.providerId,
                modelId = model.id,
                model = model.label,
                provider = group.provider,
                family = group.family,
            )
            publish { it }
            loadDraft(group.providerId, model.id)
            return
        }
        switchModel(group, model)
    }

    private fun switchModel(group: RemoteModelGroup, model: RemoteModelChoice) = configure(
        apply = {
            it.copy(
                providerId = group.providerId,
                modelId = model.id,
                model = model.label,
                provider = group.provider,
                family = group.family,
            )
        },
    ) {
        put("providerId", group.providerId)
        put("modelId", model.id)
    }

    fun setNetwork(on: Boolean) = configure(apply = { it.copy(networkOn = on) }) { put("network", on) }

    fun setThinking(on: Boolean) = configure(apply = { it.copy(thinkingOn = on) }) { put("thinking", on) }

    fun setEffort(level: String) = configure(apply = { it.copy(effort = level) }) { put("effort", level) }

    fun setPlan(plan: Boolean) = configure(apply = { it.copy(plan = plan) }, op = "agent_plan") {
        put("plan", plan)
    }

    fun agentAction(messageId: String, openBranch: ((String) -> Unit)? = null) {
        val state = _state.value
        if (!state.live || state.busy || state.sending || state.opening || state.settingApprovalMode ||
            state.configuring || drafting || state.settings?.agentControls != true || state.approvals.isNotEmpty()) return
        publish { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                val op = if (openBranch == null) "agent_retry" else "agent_branch"
                val data = service.request(machineId, op, buildJsonObject {
                    put("conversationId", conversationId)
                    put("messageId", messageId)
                    put("cmdId", UUID.randomUUID().toString())
                })
                if (openBranch == null) open(quiet = true)
                else openBranch(data.string("conversationId") ?: throw DesktopRemoteException("bad_reply", "电脑未返回分支"))
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } finally {
                publish { it.copy(sending = false) }
            }
        }
    }

    fun setQueueDefault(queue: Boolean) {
        if (!_state.value.live || _state.value.queueDefault == null || drafting) return
        viewModelScope.launch {
            try {
                service.request(machineId, "input_default", buildJsonObject {
                    put("conversationId", conversationId)
                    put("queueDefault", queue)
                })
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            }
        }
    }

    fun changeInput(id: String, promote: Boolean, onWithdrawn: (String) -> Unit) {
        val state = _state.value
        if (!state.live || state.changingInput != null || state.pendingInputs.none { it.id == id }) return
        publish { it.copy(changingInput = id) }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, if (promote) "input_steer" else "input_withdraw", buildJsonObject {
                    put("conversationId", conversationId)
                    put("inputId", id)
                })
                if (!promote) data.string("text")?.let(onWithdrawn)
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
                if (error.code == "resolved") open(quiet = true)
            } finally {
                publish { it.copy(changingInput = null) }
            }
        }
    }

    fun setApprovalMode(mode: String) {
        val current = currentSettings()?.approval ?: return
        if (!_state.value.live || _state.value.settingApprovalMode || mode == current.mode) return
        if (drafting && current.perConversation) {
            // 对话还没建：随 create 一起带过去。
            draftSettings = draftSettings?.copy(approval = current.copy(mode = mode))
            publish { it }
            return
        }
        publish { it.copy(settingApprovalMode = true) }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, "approval_mode", buildJsonObject {
                    put("mode", mode)
                    if (current.perConversation || current.limited) put("conversationId", conversationId)
                    if (current.limited) put("limited", true)
                })
                val approvalJson = data["approval"] as? JsonObject
                    ?: throw DesktopRemoteException("bad_reply", "电脑未返回审批模式")
                val approval = DesktopRemoteService.parseApprovalMode(approvalJson)
                    ?: throw DesktopRemoteException("bad_reply", "电脑未返回审批模式")
                val updated = approval.copy(visible = current.visible)
                draftSettings = draftSettings?.copy(approval = updated)
                pendingSettings = pendingSettings?.copy(approval = updated)
                (conversation["settings"] as? JsonObject)?.let { settings ->
                    conversation = JsonObject(conversation + ("settings" to JsonObject(settings + ("approval" to approvalJson))))
                }
                scheduleSave()
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } finally {
                publish { it.copy(settingApprovalMode = false) }
            }
        }
    }

    private fun configure(apply: (RemoteSettings) -> RemoteSettings, op: String = "configure", args: JsonObjectBuilder.() -> Unit) {
        val current = currentSettings() ?: return
        if (!opened) return
        if (drafting) {
            // 草稿的开关随 create 一起带过去。
            draftSettings = apply(current)
            publish { it }
            return
        }
        pendingSettings = apply(current)
        configuring++
        publish { it }
        viewModelScope.launch {
            try {
                val data = service.request(machineId, op, buildJsonObject {
                    put("conversationId", conversationId)
                    args()
                })
                (data["settings"] as? JsonObject)?.let { conversation = JsonObject(conversation + ("settings" to it)) }
            } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            } finally {
                if (--configuring == 0) pendingSettings = null
                publish { it }
                scheduleSave()
            }
        }
    }

    private fun settingsOf(conversation: JsonObject): RemoteSettings? =
        DesktopRemoteService.parseSettings(conversation["settings"] as? JsonObject)

    fun dismissNotice() = publish { it.copy(notice = null) }

    /** 状态行的「重试」：已连上中转就重新向电脑打开对话，否则立刻重连（跳过退避）。 */
    fun reconnect() {
        publish { it.copy(notice = null, retrying = true) }
        rebuiltForOpen = false
        if (service.link.value == DesktopLinkState.Connected && service.canOpen(machineId)) {
            openOrDraft()
        } else service.reconnectMachine(machineId)
    }

    /**
     * 会话在前台时续订一次。电脑侧中继重连会清空本会话的订阅，但手机自己的 WebSocket、link、
     * onlineMachines 都不变，收不到任何能触发 [open] 的信号；低频静默重取用快照把它补回来。
     * 正在打开、发送、提交答案或翻历史时让路，下一轮再试，不能打断已有操作。
     */
    fun refreshSubscription() {
        val state = _state.value
        if (state.opening || state.sending || state.loadingOlder) return
        if (!state.live) {
            if (retryOpen && service.link.value == DesktopLinkState.Connected && service.canOpen(machineId)) {
                openOrDraft()
            }
            return
        }
        if (drafting) return
        if (state.pendingQuestion?.submitting == true || state.settingApprovalMode || configuring > 0) return
        if (state.readOnly != null || state.unpaired || state.agentPage != null) return
        if (service.link.value != DesktopLinkState.Connected) return
        if (openJob?.isActive == true) return
        open(quiet = true)
    }

    private fun launchQuietly(op: String, args: JsonObject) {
        viewModelScope.launch {
            try { service.request(machineId, op, args) } catch (error: DesktopRemoteException) {
                publish { it.copy(notice = error.message) }
            }
        }
    }

    // ---- 状态 ---------------------------------------------------------------

    private fun publish(update: (RemoteConversationUiState) -> RemoteConversationUiState) {
        val awaiting = awaitingReply?.takeIf { waiting ->
            raw.none { it.string("role") == "assistant" && it.string("id") !in waiting.knownAssistantIds }
        }
        if (awaiting == null) awaitingReply = null
        val settings = currentSettings()
        val messages = raw.mapNotNull { item ->
            val id = item.string("id") ?: return@mapNotNull null
            reveals[id]?.let { reveal -> return@mapNotNull revealed(id, item, reveal) }
            val message = mapped[id]?.takeIf { it.first === item }?.second
                ?: DesktopMessageMapper.map(conversationId, item)?.also { mapped[id] = item to it }
                ?: return@mapNotNull null
            var metadata = message.metadata
            if (id in expandedPreviews && DesktopMessageMapper.TRUNCATED_KEY in metadata)
                metadata = metadata - DesktopMessageMapper.TRUNCATED_KEY
            if (settings?.agentControls == true && message.role == Role.ASSISTANT && message.rawText.isNullOrBlank())
                metadata = metadata + ("remoteAgent" to "true")
            if (metadata === message.metadata) message else message.copy(metadata = metadata)
        } + optimistic.map { it.message } + listOfNotNull(awaiting?.placeholder)
        val readOnly = conversation.string("readOnly")
        _state.value = update(_state.value).copy(
            conversationId = conversationId,
            draft = if (drafting) RemoteDraftUi(
                draftPersonas, draftPersonaId, draftProjects + agentProjects, draftProject,
                draftSessions, loadingSessions, loadingProjects, agentHistory, terminalHistory,
            ) else null,
            configuring = configuring > 0,
            title = conversation.string("title") ?: _state.value.title,
            modelLabel = settings?.speaker ?: conversation.string("modelLabel") ?: _state.value.modelLabel,
            projectId = conversation.string("projectId"),
            projectName = conversation.string("projectName")?.takeIf { it.isNotBlank() },
            parentId = conversation.string("parentId")?.takeIf { it.isNotBlank() },
            settings = settings.takeIf { readOnly == null },
            busy = conversation.bool("busy") == true || messages.any { it.isStreaming && it.role == Role.ASSISTANT },
            readOnly = readOnly,
            messages = messages,
            pendingAttachments = outgoing.map { item ->
                FileInfo(
                    id = item.id,
                    name = item.name,
                    mimeType = item.mime,
                    sizeBytes = item.staged?.size,
                    url = item.uri.toString(),
                    uploadStatus = item.status,
                )
            },
        )
    }

    private fun scheduleSave() {
        if (drafting) return
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(1500)
            val messages = JsonArray(raw.toList())
            cache.save(machineId, conversationId, cachedConversation(), messages)
            saveJob = null
        }
    }

    /** 离线快照只保留只读消息与普通会话字段，不带活动问答计数或可操作卡片。 */
    private fun cachedConversation(): JsonObject = JsonObject(conversation - "pendingQuestions")

    override fun onCleared() {
        outgoing.forEach { item ->
            cancelOnDesktop(item)
            item.staged?.file?.delete()
        }
        questionTicker?.cancel()
        if (opened && !drafting) service.requestQuietly(machineId, "close", buildJsonObject { put("conversationId", conversationId) })
        if (saveJob != null && !drafting && raw.isNotEmpty()) cache.save(machineId, conversationId, cachedConversation(), JsonArray(raw.toList()))
        service.release()
    }
}

private const val IMAGE_REFUSED = "当前模型不支持图片，请切换到支持视觉的模型"
private const val QUESTION_SEND_BLOCKED = "请先处理待回答的问题"

// 逐字放出：电脑约每秒推一次；间隔按实测平滑，限在合理范围内，免得一次长停顿把速度拖到很慢。
private const val REVEAL_FRAME_MS = 16L
private const val REVEAL_DEFAULT_INTERVAL_MS = 1_000.0
private const val REVEAL_MIN_INTERVAL_MS = 250.0
private const val REVEAL_MAX_INTERVAL_MS = 1_600.0
/** 回答写完后，剩下的在这段时间内放完。 */
private const val REVEAL_FINISH_MS = 400.0
/** 无论积压多少，最多落后这么久：一次来了很长一段（如工具结果后整段输出）不会慢慢爬。 */
private const val REVEAL_MAX_LAG_MS = 2_000.0
/** 字/毫秒；积压很少时也保持可见的书写速度，不会一个字一个字地挤。 */
private const val REVEAL_MIN_SPEED = 0.03

/** 与电脑生成的对话 id 同一格式：`chat_<毫秒时间戳>_<9 位小写字母数字>`。 */
private fun newConversationId(): String {
    val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
    val random = java.security.SecureRandom()
    val suffix = CharArray(9) { alphabet[random.nextInt(alphabet.length)] }
    return "chat_${System.currentTimeMillis()}_${String(suffix)}"
}
private const val DEFAULT_CHUNK_BYTES = 256L * 1024
private const val MIN_CHUNK_BYTES = 16 * 1024
private const val MAX_CHUNK_BYTES = 512 * 1024

/** 读满 [buffer] 或读到结尾，返回读到的字节数：除最后一片外每片都必须是整片。 */
private fun InputStream.readUpTo(buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
private fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
