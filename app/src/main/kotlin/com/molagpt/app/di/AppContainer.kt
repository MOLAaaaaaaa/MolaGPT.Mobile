package com.molagpt.app.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import com.molagpt.app.AgentNotificationController
import com.molagpt.app.AgentNotificationMonitor
import com.molagpt.app.DesktopNotificationMonitor
import com.molagpt.app.NotificationController
import com.molagpt.app.StreamForegroundService
import com.molagpt.app.core.common.DefaultDispatchers
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.common.Logger
import com.molagpt.app.core.model.byokMcpServerTokenKey
import com.molagpt.app.core.model.enabledSkills
import com.molagpt.app.core.model.ImageGenerationConfig
import com.molagpt.app.core.model.ModelContextWindows
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.WebSearchOptions
import com.molagpt.app.core.model.WebSearchProvider
import com.molagpt.app.core.model.webSearchApiKeyKey
import com.molagpt.app.core.network.AltchaSolver
import com.molagpt.app.core.network.AccountStatusCache
import com.molagpt.app.core.network.AgentControlService
import com.molagpt.app.core.network.DesktopRemoteService
import com.molagpt.app.core.network.RemotePair
import com.molagpt.app.core.network.RemotePairStore
import com.molagpt.app.feature.agentcontrol.desktop.DesktopSnapshotCache
import com.molagpt.app.core.network.AuthApi
import com.molagpt.app.core.network.ByokChatService
import com.molagpt.app.core.network.ByokImageApi
import com.molagpt.app.core.network.ByokMemoryAnalyzer
import com.molagpt.app.core.network.ByokModelApi
import com.molagpt.app.core.network.ChatService
import com.molagpt.app.core.network.MolaGptChatService
import com.molagpt.app.core.network.MolaHttp
import com.molagpt.app.core.network.ModelApi
import com.molagpt.app.core.network.ModelRegistry
import com.molagpt.app.core.network.McpToolListApi
import com.molagpt.app.core.network.RoutingChatService
import com.molagpt.app.core.network.ShortTokenManager
import com.molagpt.app.core.network.SyncApi
import com.molagpt.app.core.network.UserAgentProvider
import com.molagpt.app.core.network.UserDataApi
import com.molagpt.app.core.network.toAccountStatus
import com.molagpt.app.core.model.ByokPurpose
import com.molagpt.app.core.storage.AppSettings
import com.molagpt.app.core.storage.ByokLocalToolExecutor
import com.molagpt.app.core.storage.ByokMemoryConsolidator
import com.molagpt.app.core.storage.ByokMemoryRepository
import com.molagpt.app.core.storage.ByokProviderRepository
import com.molagpt.app.core.storage.ChatRepository
import com.molagpt.app.core.storage.ContextCompactor
import com.molagpt.app.core.storage.ConversationRecallRepository
import com.molagpt.app.core.storage.ConversationTitler
import com.molagpt.app.core.storage.CredentialStore
import com.molagpt.app.core.storage.HistoryIdentity
import com.molagpt.app.core.storage.ImageFileStore
import com.molagpt.app.core.storage.ImageTaskRepository
import com.molagpt.app.core.storage.MolaDatabase
import com.molagpt.app.core.storage.LorebookRepository
import com.molagpt.app.core.storage.PersonaAvatarStore
import com.molagpt.app.core.storage.PersonaRepository
import com.molagpt.app.core.storage.SessionRepository
import com.molagpt.app.core.storage.SettingsStore
import com.molagpt.app.core.storage.SkillRepository
import com.molagpt.app.core.storage.StreamTaskRecord
import com.molagpt.app.core.storage.SyncEngine
import com.molagpt.app.core.storage.SyncMapper
import com.molagpt.app.core.storage.TracksToggle
import com.molagpt.app.core.storage.allModels
import com.molagpt.app.feature.auth.MolaGptAuthService
import com.molagpt.app.feature.chat.BackgroundStreamManager
import com.molagpt.app.feature.chat.SessionDraftStore
import com.molagpt.app.feature.file.AttachmentStore
import com.molagpt.app.feature.imagegen.ImageTaskManager
import com.molagpt.app.core.markdown.ResponsePostProcessor
import com.molagpt.app.core.model.ResponseTextProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 手动 DI 容器（不引 Hilt，降低多模块盲构建风险）。在 [com.molagpt.app.MolaApp] 创建一次，
 * 经 CompositionLocal 下发，ViewModel 由各屏的工厂注入。
 *
 * 关键：**固定 UA 在此处构造一次**（登录与对话共用，杜绝 JWT-UA 校验 401）；
 * **ChatService 装配真实 [MolaGptChatService]**（直连 MolaGPT，无 Mock 分支）。
 * 运行时编排（后台流前台服务、被杀任务对账、完成通知、云同步触发）也在此处接线。
 */
class AppContainer(
    context: Context,
    versionName: String,
    sdkInt: Int,
    isDebug: Boolean,
) {
    val dispatchers: DispatcherProvider = DefaultDispatchers
    private val applicationScope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val reconcileMutex = Mutex()

    /** Application context（供需要读 ContentResolver 的 VM，如图片附件读取）。 */
    val appContext: Context = context.applicationContext

    val userAgent: String = UserAgentProvider.build(versionName, sdkInt)

    val credentialStore = CredentialStore(context)
    private val http: MolaHttp = MolaHttp(
        connectivity = appContext.getSystemService(android.net.ConnectivityManager::class.java),
        userAgent = userAgent,
        enableLogging = isDebug,
        loadDeviceCookie = { credentialStore.loadSecret("molagpt.device_cookie") },
        saveDeviceCookie = { credentialStore.saveSecret("molagpt.device_cookie", it) },
        resolveAccountToken = { accountSessions.resolveToken(it) },
        onAccountTokenRejected = { accountSessions.rejectToken(it) },
    )
    val settingsStore = SettingsStore(context)
    val skillRepository = SkillRepository(java.io.File(appContext.filesDir, "skills"))
    private val agentDeviceId: String = run {
        val androidId = runCatching {
            android.provider.Settings.Secure.getString(
                appContext.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID,
            )
        }.getOrNull()?.takeIf { it.isNotBlank() }
        androidId?.let { "android-$it" }
            ?: credentialStore.loadSecret("agent.device_id")
            ?: "app-${java.util.UUID.randomUUID()}".also { credentialStore.saveSecret("agent.device_id", it) }
    }
    private val agentDeviceName: String = listOf(Build.MANUFACTURER, Build.MODEL)
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .joinToString(" ")
        .ifBlank { "Android" }

    /** null 表示 DataStore 首次快照尚未到达；不得用假默认值创建聊天 VM。 */
    private val _settingsFlow = MutableStateFlow<AppSettings?>(null)
    val settingsFlow: StateFlow<AppSettings?> = _settingsFlow.asStateFlow()
    private val currentSettings: AppSettings get() = settingsFlow.value ?: AppSettings()

    private val wireHistoryStore = com.molagpt.app.core.storage.WireHistoryStore(context.filesDir)
    private val database = MolaDatabase.build(context, wireHistoryStore)
    val modelRegistry = ModelRegistry()
    val byokProviderRepository = ByokProviderRepository(
        dao = database.byokProviderDao(),
        credentialStore = credentialStore,
        dispatchers = dispatchers,
        scope = applicationScope,
    )

    /** BYOK 首次 Room 快照到达后才允许创建聊天 VM，避免把“尚未加载”误判为“没有 BYOK”。 */
    private val _byokModelsReady = MutableStateFlow(false)
    val byokModelsReady: StateFlow<Boolean> = _byokModelsReady.asStateFlow()

    /** providerId → baseUrl 快照（与模型注册表共用同一次 providers 订阅）。 */
    private val _byokProviderBaseUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val byokProviderBaseUrls: StateFlow<Map<String, String>> = _byokProviderBaseUrls.asStateFlow()
    val personaRepository = PersonaRepository(
        personaDao = database.personaDao(),
        dispatchers = dispatchers,
    )

    /** 共享世界书（独立于角色卡，可被多个角色引用）。 */
    val lorebookRepository = LorebookRepository(
        dao = database.lorebookDao(),
        dispatchers = dispatchers,
    )

    /** 角色卡头像的托管目录。与聊天附件分开回收，见 PersonaAvatarStore。 */
    val personaAvatars = PersonaAvatarStore(appContext)

    private val accountSessions: com.molagpt.app.core.network.AccountSessionManager =
        com.molagpt.app.core.network.AccountSessionManager(
            http = http,
            current = credentialStore::sessionTokens,
            replace = credentialStore::replaceSessionIfCurrent,
            invalidate = { authService.logoutIfCurrent(it.accessToken) },
        )

    val authApi = AuthApi(http)
    val voiceClient = com.molagpt.app.core.network.VoiceClient(
        http,
        log = { android.util.Log.i("MolaVoice", it) },
    )
    val voiceStandby = com.molagpt.app.feature.chat.VoiceStandby(applicationScope, voiceClient)

    private val altchaSolver = AltchaSolver(http.json)

    // 显式类型：失效回调引用了下面的 authService，而 authService 又引用这里，互相推断会成环。
    val shortTokenManager: ShortTokenManager = ShortTokenManager(
        http = http,
        altchaSolver = altchaSolver,
        dispatchers = dispatchers,
        longTokenProvider = { credentialStore.jwt },
        onRenewedLongToken = { expected, renewed -> credentialStore.replaceJwtIfCurrent(expected, renewed) },
        // 走完整登出：只清凭据的话账号页还显示已登录，模型列表也还是注册用户的可用性。
        onLoginInvalidated = { expected -> authService.logoutIfCurrent(expected) },
    )

    val modelApi = ModelApi(
        http = http,
        registry = modelRegistry,
        authApi = authApi,
        accountTokenProvider = { credentialStore.sessionTokens()?.accessToken },
    )
    val serverToolApi = com.molagpt.app.core.network.ServerToolApi(http) { credentialStore.sessionTokens()?.accessToken }
    val slidesSummaryStore = com.molagpt.app.feature.chat.SlidesSummaryStore()
    private val molaModelLoadMutex = Mutex()
    val modelsDevCatalog = com.molagpt.app.core.network.ModelsDevCatalog(http, java.io.File(context.cacheDir, "models-dev.json"))
    val byokModelApi = ByokModelApi(http, modelsDevCatalog)
    val byokImageApi = ByokImageApi(http)
    val mcpToolListApi = McpToolListApi(http)

    /**
     * 账号配额状态缓存（容器级，跨 ViewModel 重建存活）。设置页/个性化页只读它，
     * 导航返回不再每次重拉整张额度表；登录态变化由 [MolaGptAuthService.onAuthChanged] invalidate。
     */
    val accountStatusCache = AccountStatusCache(
        scope = applicationScope,
        dispatchers = dispatchers,
        loader = {
            // status.php 校验的是账号 access token；短 token 含 user_type/purpose，服务端会按游客处理。
            // 未登录时不带 Authorization，让服务端返回游客额度。
            val accountToken = credentialStore.sessionTokens()?.accessToken
            val loaded = authApi.status(accountToken)?.toAccountStatus { mid -> modelRegistry.find(mid)?.displayName }
            if (accountToken != null && loaded?.loggedIn != true) {
                // status.php may deliberately return HTTP 200 with a guest payload when
                // an account token is rejected. Do not replace the logged-in screen with
                // fabricated guest quota/support state.
                throw IllegalStateException("账号状态未返回当前账户")
            }
            loaded
        },
    )

    val authService: MolaGptAuthService = MolaGptAuthService(
        authApi = authApi,
        credentials = credentialStore,
        userAgent = userAgent,
        dispatchers = dispatchers,
        beforeLogout = { expected ->
            backgroundStreamManager.cancelOfficialTasks(expected).joinAll()
            syncEngine.syncNow(expected)
        },
        onAuthChanged = {
            shortTokenManager.invalidate()
            accountStatusCache.invalidate()
            // 官方列表从未被需要过时不请求；已加载/正在加载则按新登录态重新过滤可用性。
            applicationScope.launch {
                if (modelRegistry.configLoaded.value || modelRegistry.isRefreshing.value) {
                    runCatching { refreshMolaModels() }
                }
            }
            if (!credentialStore.isLoggedIn) {
                applicationScope.launch {
                    runCatching { settingsStore.setIsDonorCached(false) }
                }
            }
        },
    )

    fun handleOAuthCallback(uri: android.net.Uri) {
        applicationScope.launch {
            val error = authService.completeOAuthCallback(uri)
            if (error != null) withContext(kotlinx.coroutines.Dispatchers.Main) {
                android.widget.Toast.makeText(appContext, error, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    internal val molaGptChatService = MolaGptChatService(
        http = http,
        registry = modelRegistry,
        shortTokenManager = shortTokenManager,
        dispatchers = dispatchers,
        accountTokenProvider = { credentialStore.sessionTokens()?.accessToken },
        clientIdProvider = { settingsStore.cachedStreamClientIdOrNull() },
    )

    /**
     * BYOK 本地记忆。仅本机 Room + DataStore，不依赖登录，与账户 Tracks 互不同步。
     * 声明在 [byokChatService] 之前：本地工具执行器要作为构造参数喂给它。
     */
    val byokMemoryRepository = ByokMemoryRepository(
        dao = database.byokMemoryDao(),
        settingsStore = settingsStore,
        dispatchers = dispatchers,
        // 清空记忆时把各会话的整理水位线也推到当前，否则旧消息会被重新扫一遍、刚清掉的又回来。
        onCleared = { at -> sessionRepository.resetAllByokMemoryWatermarks(at) },
    )

    private val conversationRecallRepository = ConversationRecallRepository(
        messageDao = database.messageDao(),
        dispatchers = dispatchers,
    )

    private val byokLocalToolExecutor = ByokLocalToolExecutor(
        memoryRepository = byokMemoryRepository,
        recallRepository = conversationRecallRepository,
        messageDao = database.messageDao(),
        settingsStore = settingsStore,
    )

    private val byokChatService = ByokChatService(
        http = http,
        providerResolver = { id -> byokProviderRepository.get(id) },
        mcpServersProvider = {
            currentSettings.byokMcpServers.map { server ->
                server.copy(token = credentialStore.loadSecret(byokMcpServerTokenKey(server.id)))
            }
        },
        webSearchOptionsProvider = {
            val provider = WebSearchProvider.fromId(currentSettings.webSearchProvider)
            WebSearchOptions(
                provider = provider,
                apiKey = credentialStore.loadSecret(webSearchApiKeyKey(provider.id)),
                maxResults = currentSettings.webSearchMaxResults,
                molaJwt = if (provider == WebSearchProvider.MOLAGPT) credentialStore.jwt else null,
            )
        },
        onMolaLoginInvalidated = { failedJwt ->
            authService.logoutIfCurrent(failedJwt)
        },
        imageProviderResolver = {
            byokProviderRepository.list().firstOrNull { it.enabled && it.purpose == ByokPurpose.IMAGE }
        },
        visionProviderResolver = {
            // 「BYOK 工具 → 视觉理解」配置的目标 `<providerId>::<modelId>`（可跨 provider）→ (目标 provider, modelId)。
            currentSettings.visionProxyModelKey
                ?.takeIf { it.contains("::") }
                ?.let { key ->
                    val providerId = key.substringBefore("::")
                    val modelId = key.substringAfter("::")
                    byokProviderRepository.get(providerId)
                        ?.takeIf { it.enabled }
                        ?.let { it to modelId }
                }
        },
        autoTitleEnabled = { currentSettings.autoTitleEnabled },
        titleProviderResolver = {
            // 「BYOK 工具 → 会话标题」里指定的 `<providerId>::<modelId>`（可跨 provider，通常挂个便宜小模型）；
            // 未配置时返回 null，由 ByokChatService 回退到会话自身的模型。
            currentSettings.titleModelKey
                ?.takeIf { it.contains("::") }
                ?.let { key ->
                    val providerId = key.substringBefore("::")
                    val modelId = key.substringAfter("::")
                    byokProviderRepository.get(providerId)
                        ?.takeIf { it.enabled }
                        ?.let { it to modelId }
                }
        },
        imageGenConfigProvider = {
            ImageGenerationConfig(
                imageSize = currentSettings.imageGenSize,
                aspectRatio = currentSettings.imageGenAspectRatio,
                reasoning = currentSettings.imageGenReasoning,
                reasoningEffort = currentSettings.imageGenReasoningEffort,
            )
        },
        byokImageApi = byokImageApi,
        imageFileSaver = { bytes, ext ->
            // 生成图落地到 app 私有 filesDir/gen_images，返回 file:// 供 Coil 加载（消息只存引用，不存 base64）。
            runCatching {
                val dir = java.io.File(appContext.filesDir, "gen_images").apply { mkdirs() }
                val file = java.io.File(dir, "${java.util.UUID.randomUUID()}.$ext")
                file.writeBytes(bytes)
                android.net.Uri.fromFile(file).toString()
            }.getOrNull()
        },
        localToolHandler = byokLocalToolExecutor,
        skillReader = { name, path, offset, _ ->
            val settings = settingsStore.settings.first()
            val skills = enabledSkills(skillRepository.skills.value, settings.disabledSkillIds)
            skillRepository.readForModel(name, path, offset, skills)
        },
        dispatchers = dispatchers,
    )

    /**
     * BYOK 上下文压缩。摘要走用户自己的 provider，默认用当前对话模型，
     * 设置里可以另指定一个（通常挂个便宜、窗口大的模型）。
     */
    val contextCompactor = ContextCompactor(
        checkpointDao = database.contextCheckpointDao(),
        messageDao = database.messageDao(),
        dispatchers = dispatchers,
        scope = applicationScope,
        windowOf = { providerId, modelId ->
            val declared = byokProviderRepository.get(providerId)
                ?.models
                ?.firstOrNull { it.id == modelId }
                ?.contextWindow
            ModelContextWindows.resolveOrDefault(modelId, declared)
        },
        summarize = { providerId, modelId, system, prompt, maxOutputTokens ->
            byokChatService.summarize(providerId, modelId, system, prompt, maxOutputTokens)
        },
        autoEnabled = { currentSettings.contextCompactionEnabled },
        slimEnabled = { currentSettings.contextSlimmingEnabled },
        preserveSlimBoundary = { request ->
            byokProviderRepository.get(request.providerId)?.isOfficialOpenAiResponses == true
        },
        summaryModel = {
            currentSettings.compactionModelKey
                ?.takeIf { it.contains("::") }
                ?.let { key ->
                    val providerId = key.substringBefore("::")
                    val modelId = key.substringAfter("::")
                    byokProviderRepository.get(providerId)
                        ?.takeIf { it.enabled }
                        ?.let { providerId to modelId }
                }
        },
        pricingOf = { providerId, modelId ->
            byokProviderRepository.get(providerId)?.models?.firstOrNull { it.id == modelId }?.pricing
        },
        onWindowDiscovered = { providerId, modelId, window ->
            // 服务商在报错里写明了窗口：记到模型上，下次在超长之前就压缩。
            byokProviderRepository.update(providerId) { provider ->
                provider.copy(models = provider.models.map { model ->
                    val known = model.contextWindow
                    if (model.id == modelId && (known == null || known > window)) model.copy(contextWindow = window) else model
                })
            }
        },
    )

    /** 唯一对话服务。按会话来源路由到 MolaGPT 账户或 BYOK。 */
    private val chatService: ChatService = RoutingChatService(
        molaGpt = molaGptChatService,
        byok = byokChatService,
    )

    val sessionRepository = SessionRepository(
        database = database,
        identity = credentialStore.historyIdentity,
        dispatchers = dispatchers,
        cloudSyncEnabled = settingsStore::cloudSyncEnabled,
        contextCheckpointDao = database.contextCheckpointDao(),
        wireHistoryStore = wireHistoryStore,
    )

    /**
     * 回答后处理里跑挂了的规则。规则是用户自己写的正则，写错不是模型的错，
     * 所以不占用回答本身的错误位，只在聊天页提示一次。
     */
    private val _postProcessFailures = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val postProcessFailures: SharedFlow<String> = _postProcessFailures.asSharedFlow()

    /**
     * 设置 → 后处理。规则在流结束后一次性施加，处理结果直接落库；
     * 正则是 CPU 活，放 [DispatcherProvider.default]，别占住写库用的 IO 线程。
     */
    private val responseTextProcessor = ResponseTextProcessor { markdown ->
        val settings = currentSettings
        if (!settings.responsePostProcessingEnabled) return@ResponseTextProcessor markdown
        val rules = settings.responseRegexRules
        if (rules.none { it.enabled }) return@ResponseTextProcessor markdown
        val result = withContext(dispatchers.default) { ResponsePostProcessor.apply(markdown, rules) }
        result.failures.forEach { _postProcessFailures.tryEmit("后处理规则「${it.ruleName}」未生效：${it.reason}") }
        result.text
    }

    /** ChatRepository 唯一实例（始终对接真实服务）。 */
    val chatRepository: ChatRepository = ChatRepository(
        chatService = chatService,
        database = database,
        identity = credentialStore.historyIdentity,
        dispatchers = dispatchers,
        postProcessor = responseTextProcessor,
        pricingResolver = { providerId, modelId -> byokProviderRepository.get(providerId)?.models?.firstOrNull { it.id == modelId }?.pricing },
        contextCompactor = contextCompactor,
        wireHistoryStore = wireHistoryStore,
    )

    /** 云同步底层调用（会话同步 / 用户设置写入 update_setting）。 */
    val syncApi = SyncApi(http)

    /** 个性化数据接口（长期记忆条目 / 待确认候选 / 对话风格偏好）；设置页与记忆中心共用。 */
    val userDataApi = UserDataApi(http)

    /** 个性化记忆总开关的共用写入口（账户页与记忆中心共用一份逻辑）。 */
    val tracksToggle = TracksToggle(
        store = settingsStore,
        syncApi = syncApi,
        jwtProvider = { credentialStore.jwt },
    )

    /**
     * Agent 控制 relay 客户端——手机遥控桌面 Claude Code / Codex 会话。复用登录**长 JWT**
     * （免 ALTCHA/短 token），连 `agent_*.php` 中继。详见 :core:network AgentControlService。
     */
    val agentControlService = AgentControlService(
        http = http,
        dispatchers = dispatchers,
        jwtProvider = { credentialStore.jwt },
        deviceIdProvider = { agentDeviceId },
        deviceNameProvider = { agentDeviceName },
        pendingDirectory = {
            credentialStore.username?.let { user ->
                val key = java.security.MessageDigest.getInstance("SHA-256").digest(user.toByteArray()).joinToString("") { "%02x".format(it) }
                java.io.File(appContext.noBackupFilesDir, "agent-pending/$key")
            }
        },
    )

    /**
     * 手机远控电脑上的 MolaGPT 对话（Work / BYOK）。与每台电脑的配对密钥按账号加密存在
     * CredentialStore；最后看到的电脑列表和对话快照存在 noBackupFilesDir，供打开时先显示、电脑离线时查看。
     */
    val desktopRemoteService = DesktopRemoteService(
        http = http,
        dispatchers = dispatchers,
        jwtProvider = { credentialStore.jwt },
        pairs = object : RemotePairStore {
            private fun prefix(): String? = credentialStore.username?.let { "remote.pair.${userKey(it)}." }
            private fun index(prefix: String?): List<String> =
                prefix?.let { credentialStore.loadSecret(it + "index") }?.split(',')?.filter { it.isNotBlank() }.orEmpty()

            private fun writeIndex(prefix: String, ids: List<String>) {
                credentialStore.saveSecret(prefix + "index", ids.distinct().joinToString(",").ifEmpty { null })
            }

            override fun load(machineId: String): RemotePair? {
                val raw = prefix()?.let { credentialStore.loadSecret(it + machineId) } ?: return null
                val pairId = raw.substringBefore('|')
                val secret = runCatching { android.util.Base64.decode(raw.substringAfter('|'), android.util.Base64.NO_WRAP) }.getOrNull()
                return if (pairId.isBlank() || secret == null || secret.size != 32) null else RemotePair(pairId, secret)
            }

            override fun save(machineId: String, pair: RemotePair, expectedJwt: String): Boolean {
                val prefix = prefix() ?: return false
                if (credentialStore.jwt != expectedJwt) return false
                credentialStore.saveSecret(prefix + machineId, pair.pairId + "|" + android.util.Base64.encodeToString(pair.secret, android.util.Base64.NO_WRAP))
                writeIndex(prefix, index(prefix) + machineId)
                return true
            }

            override fun remove(machineId: String) {
                val prefix = prefix() ?: return
                credentialStore.removeSecret(prefix + machineId)
                writeIndex(prefix, index(prefix) - machineId)
            }

            override fun hasAny(): Boolean = index(prefix()).isNotEmpty()
        },
        listCacheFile = {
            credentialStore.username?.let { java.io.File(appContext.noBackupFilesDir, "desktop-list/${userKey(it)}.json") }
        },
    )

    val desktopSnapshotCache = DesktopSnapshotCache {
        credentialStore.username?.let { java.io.File(appContext.noBackupFilesDir, "desktop-remote/${userKey(it)}") }
    }

    /** 无账号远控：配对码 + 校验码配对，业务帧端到端加密；不登录也能用。 */
    val anonRemoteService = com.molagpt.app.core.network.AnonRemoteService(
        http = http,
        dispatchers = dispatchers,
        pairs = EncryptedAnonPairStore(credentialStore),
        grants = AnonGrantKeys(),
        phoneName = agentDeviceName,
        phoneDeviceId = agentDeviceId,
        onAccountTwin = desktopRemoteService::dropSupersededPair,
    )

    /** 配对时告诉电脑这是哪台手机。 */
    val remoteDeviceId: String get() = agentDeviceId
    val remoteDeviceName: String get() = agentDeviceName

    private fun userKey(username: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(username.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(16)

    /** 云同步引擎（个人中心“立即同步”、登录、每轮完成均触发）。 */
    val syncEngine: SyncEngine = SyncEngine(
        database = database,
        syncApi = syncApi,
        settingsStore = settingsStore,
        sessionProvider = credentialStore::syncSession,
        identity = credentialStore.historyIdentity,
        dispatchers = dispatchers,
        scope = applicationScope,
        isActive = { backgroundStreamManager.isStreaming(it) },
        wireHistoryStore = wireHistoryStore,
    )

    /** 会话自动标题（首轮答完触发；手动「重新生成标题」也走它）。 */
    val conversationTitler = ConversationTitler(
        chatRepository = chatRepository,
        sessionRepository = sessionRepository,
        dispatchers = dispatchers,
    )

    /** BYOK 记忆整理。按窗口跑：攒够回合数、超过间隔、或用户手动触发。 */
    val byokMemoryConsolidator = ByokMemoryConsolidator(
        chatRepository = chatRepository,
        sessionRepository = sessionRepository,
        personaRepository = personaRepository,
        memoryRepository = byokMemoryRepository,
        analyzer = ByokMemoryAnalyzer(
            completeText = { providerId, modelId, prompt, maxTokens ->
                byokChatService.completeText(providerId, modelId, prompt, maxTokens)
            },
        ),
        settingsStore = settingsStore,
        dispatchers = dispatchers,
        onConsolidated = { sessionId, result -> memoryConsolidated.tryEmit(sessionId to result) },
    )

    /** 手动整理离开设置页后继续运行。 */
    suspend fun consolidateByokMemoryNow(): ByokMemoryConsolidator.Result =
        applicationScope.async { byokMemoryConsolidator.consolidateNow() }.await()

    /**
     * 记下「关了推理但模型仍在思考」这个观测结果。
     * 写在模型配置上而不是会话里：这是模型/服务商的属性，换个对话同样成立。
     */
    suspend fun markThinkingNotDisableable(providerId: String, modelId: String) {
        byokProviderRepository.update(providerId) { provider ->
            provider.copy(models = provider.models.map { model ->
                val config = model.thinkingConfig
                if (model.id == modelId && config != null && !config.offIneffective) {
                    model.copy(thinkingConfig = config.copy(offIneffective = true))
                } else model
            })
        }
    }

    /** 整理完成的轻量提示。会话仍打开时由聊天页消费，不向消息历史插伪造内容。 */
    val memoryConsolidated =
        MutableSharedFlow<Pair<String, ByokMemoryConsolidator.Result>>(extraBufferCapacity = 8)

    val backgroundStreamManager: BackgroundStreamManager = BackgroundStreamManager(
        chatRepository = chatRepository,
        scope = applicationScope,
        apiUrlResolver = { providerId, modelId -> modelRegistry.apiUrlFor(providerId, modelId) },
        titleGenerator = { id, expected ->
            conversationTitler.generate(id, expected)
            if (credentialStore.historyIdentity.value == expected) syncEngine.schedulePush(id)
        },
        memoryConsolidator = { sessionId -> byokMemoryConsolidator.onTurnFinished(sessionId) },
        onOfficialSettled = { syncEngine.schedulePush(it) },
        onPlaceholderPersisted = { sessionId, expected ->
            applicationScope.launch {
                if (credentialStore.historyIdentity.value != expected || !expected.canSync) return@launch
                repeat(3) { attempt ->
                    val outcome = syncEngine.pushConversationNow(sessionId, allowStreaming = true, expected = expected)
                    if (outcome.confirmed || outcome.status == SyncEngine.PushStatus.SKIPPED) return@launch
                    delay(1_000L shl attempt)
                }
            }
        },
        onOfficialSettledRun = { sessionId, runId, privacy, dispatched, settledByOtherClient, expected ->
            applicationScope.launch {
                if (credentialStore.historyIdentity.value != expected) return@launch
                if (settledByOtherClient) {
                    syncEngine.refreshConversationRun(sessionId, runId, expected = expected)
                    return@launch
                }
                if (privacy) {
                    if (dispatched) chatRepository.ackStreamRun(runId, expected)
                    return@launch
                }
                val push = if (expected.canSync) {
                    syncEngine.pushConversationNow(sessionId, targetRunId = runId, allowStreaming = false, expected = expected)
                } else {
                    SyncEngine.PushOutcome(SyncEngine.PushStatus.SKIPPED)
                }
                if (dispatched && (push.confirmed || !settingsStore.cloudSyncEnabled())) {
                    chatRepository.ackStreamRun(runId, expected)
                }
            }
        },
    )

    /** 会话级未发送草稿箱（内存隔离，跨会话切换与二级页往返保留）。 */
    val sessionDraftStore = SessionDraftStore()

    /** 画图任务：记录在会话表 + image_* 表，图片在 filesDir/image_workbench。 */
    val imageTaskRepository = ImageTaskRepository(
        database = database,
        files = ImageFileStore(java.io.File(appContext.filesDir, "image_workbench")),
        dispatchers = dispatchers,
    )

    /** 画图任务的执行者。应用级，页面关掉也跑完；结果按版本 id 写回。 */
    val imageTaskManager = ImageTaskManager(
        appContext = appContext,
        repository = imageTaskRepository,
        providers = byokProviderRepository,
        api = byokImageApi,
        scope = applicationScope,
        dispatchers = dispatchers,
    )

    /** 通知、主侧边栏、画廊请求打开的画图任务；工作台消费后清空。 */
    val pendingOpenImageTaskId = MutableStateFlow<String?>(null)

    /** 当前可见的画图任务，用于完成通知抑制。 */
    val foregroundImageTaskId = MutableStateFlow<String?>(null)

    fun requestOpenImageTask(taskId: String?) {
        if (!taskId.isNullOrBlank()) pendingOpenImageTaskId.value = taskId
    }

    /** App 是否在前台（MainActivity onStart/onStop 维护），用于完成通知抑制。 */
    val appForeground = MutableStateFlow(false)

    /** 当前可见会话 id（ChatHost 维护），用于完成通知抑制。 */
    val foregroundSessionId = MutableStateFlow<String?>(null)

    /** 当前可见的远程 Agent 会话 id，用于 Agent 通知抑制。 */
    val foregroundAgentSessionId = MutableStateFlow<String?>(null)

    /** 通知/深链请求打开的会话；ChatHost 消费后清空。 */
    val pendingOpenSessionId = MutableStateFlow<String?>(null)

    /** Agent 通知请求打开的远程会话；AgentControl 路由消费后清空。 */
    val pendingOpenAgentSessionId = MutableStateFlow<String?>(null)

    /** 正在等用户回答提问的官方会话。 */
    val awaitingSessions: Flow<Set<String>> = molaGptChatService.questions
        .map { it.keys.mapNotNullTo(mutableSetOf(), backgroundStreamManager::sessionOfRun).toSet() }
        .distinctUntilChanged()

    private val notificationController = NotificationController(
        appContext = appContext,
        manager = backgroundStreamManager,
        imageTasks = imageTaskManager,
        sessionRepository = sessionRepository,
        scope = applicationScope,
        notifyEnabled = { currentSettings.completionNotify },
        appForeground = { appForeground.value },
        foregroundSessionId = { foregroundSessionId.value },
        foregroundImageTaskId = { foregroundImageTaskId.value },
        awaitingSessions = awaitingSessions,
    )

    private val agentNotificationController = AgentNotificationController(
        context = appContext,
        appForeground = { appForeground.value },
        foregroundAgentSessionId = { foregroundAgentSessionId.value },
    )

    internal val agentNotificationMonitor = AgentNotificationMonitor(
        service = agentControlService,
        controller = agentNotificationController,
        scope = applicationScope,
        notifyEnabled = { currentSettings.completionNotify },
        isAuthenticated = { !credentialStore.jwt.isNullOrBlank() },
        appForeground = { appForeground.value },
    )

    /** 当前可见的电脑对话（machineId/conversationId），用于提醒抑制。 */
    val foregroundDesktopConversation = MutableStateFlow<String?>(null)

    /** 通知请求打开的电脑对话（machineId/conversationId）；导航消费后清空。 */
    val pendingOpenDesktopConversation = MutableStateFlow<String?>(null)

    internal val desktopNotificationMonitor = DesktopNotificationMonitor(
        context = appContext,
        service = desktopRemoteService,
        anon = anonRemoteService,
        scope = applicationScope,
        notifyEnabled = { currentSettings.completionNotify },
        isAuthenticated = { !credentialStore.jwt.isNullOrBlank() },
        appForeground = { appForeground.value },
        foregroundConversation = { foregroundDesktopConversation.value },
    )

    fun requestOpenDesktopConversation(key: String?) {
        if (!key.isNullOrBlank() && key.contains('/')) pendingOpenDesktopConversation.value = key
    }

    fun setAppForeground(value: Boolean) {
        val wasBackground = !appForeground.value
        appForeground.value = value
        agentNotificationMonitor.onAppForegroundChanged()
        // 回到前台时看一眼记忆整理该不该跑。这是「距上次超过间隔」那条阈值的检查点，
        // 覆盖「聊两句就放下手机」——那种会话永远攒不够回合数，只靠回合阈值会永远学不到。
        // Android 的 Doze / WorkManager 约束下做不到可靠的后台定时，何况用的是用户自己的 key，
        // 被系统随机唤醒时发请求也不合适；最长延迟到下次打开应用是可以接受的代价。
        if (value && wasBackground) {
            applicationScope.launch { runCatching { byokMemoryConsolidator.onAppForegrounded() } }
        }
    }

    fun setForegroundSession(sessionId: String?) {
        foregroundSessionId.value = sessionId
    }

    fun requestCloudCatchUp(expected: HistoryIdentity) {
        if (expected.canSync) applicationScope.launch { syncEngine.syncIfStale(expected) }
    }

    fun setForegroundAgentSession(sessionId: String?) {
        foregroundAgentSessionId.value = sessionId
    }

    /** 通知点击/深链：请求 UI 打开指定会话。 */
    fun requestOpenConversation(sessionId: String?) {
        if (!sessionId.isNullOrBlank()) pendingOpenSessionId.value = sessionId
    }

    fun requestOpenAgentSession(sessionId: String?) {
        if (!sessionId.isNullOrBlank()) pendingOpenAgentSessionId.value = sessionId
    }

    init {
        applicationScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            combine(settingsFlow, credentialStore.historyIdentity, accountStatusCache.status) { settings, identity, status ->
                identity.generation.takeIf {
                    settings?.voiceOfficialConsent == true &&
                        settings.voiceRoute != com.molagpt.app.core.model.VoiceRoute.CUSTOM &&
                        status?.voice?.available == true && identity.owner != null
                }
            }.distinctUntilChanged().collect { voiceStandby.invalidateUnless(it) }
        }
        if (isDebug) {
            Logger.sink = object : Logger.Sink {
                override fun log(level: Logger.Level, tag: String, message: String, throwable: Throwable?) {
                    when (level) {
                        Logger.Level.DEBUG -> android.util.Log.d(tag, message, throwable)
                        Logger.Level.INFO -> android.util.Log.i(tag, message, throwable)
                        Logger.Level.WARN -> android.util.Log.w(tag, message, throwable)
                        Logger.Level.ERROR -> android.util.Log.e(tag, message, throwable)
                    }
                }
            }
        }
        if (isDebug) {
            DebugCredentialImporter.importIfPresent(context, credentialStore, userAgent)
        }
        // 启动时校验 UA 是否漂移，漂移则静默清 token。
        authService.ensureJwtValidForUa()

        applicationScope.launch {
            authService.account.collect { desktopRemoteService.reconnectNow() }
        }
        applicationScope.launch {
            accountStatusCache.status.filterNotNull().collectLatest { status ->
                settingsStore.setIsDonorCached(status.loggedIn && status.isDonor)
            }
        }
        applicationScope.launch {
            combine(authService.account, settingsFlow.filterNotNull()) { account, settings ->
                !account.loggedIn && WebSearchProvider.fromId(settings.webSearchProvider) == WebSearchProvider.MOLAGPT
            }.distinctUntilChanged().collect { unavailable ->
                if (unavailable) settingsStore.resetAccountSearchProvider()
            }
        }

        // 设置快照：供 Compose、聊天 VM 与后台服务共用，避免多个 DataStore 订阅和首帧假默认值。
        applicationScope.launch {
            settingsStore.settings
                .catch { error ->
                    Logger.w("AppContainer", "load settings failed: ${error.message}", error)
                    emit(AppSettings())
                }
                .collect { settings ->
                    _settingsFlow.value = settings
                }
        }

        // Room Flow 的首次值就是完整本地快照；后续变化同时更新模型与 baseUrl。
        applicationScope.launch {
            byokProviderRepository.providers
                .catch { error ->
                    Logger.w("AppContainer", "load BYOK providers failed: ${error.message}", error)
                    emit(emptyList())
                }
                .collect { providers ->
                    _byokProviderBaseUrls.value = providers.associate { it.id to it.baseUrl }
                    modelRegistry.updateByok(
                        providers
                            .filter { it.enabled }
                            .flatMap { it.allModels() },
                    )
                    _byokModelsReady.value = true
                }
        }

        applicationScope.launch {
            runCatching { settingsStore.streamClientId() }
        }

        applicationScope.launch {
            combine(appForeground, credentialStore.historyIdentity) { foreground, expected ->
                expected.takeIf { foreground && it.canReadOfficial }
            }.collectLatest { expected ->
                if (expected != null) {
                    requestCloudCatchUp(expected)
                    reconcileStreamTasks(expected)
                }
            }
        }

        // 前台首刷由上面的回调触发，停留期间继续检查其他设备的会话变更。
        applicationScope.launch {
            combine(appForeground, credentialStore.historyIdentity, settingsFlow) { foreground, expected, settings ->
                expected.takeIf { foreground && it.canSync && settings?.cloudSyncEnabled == true }
            }.distinctUntilChanged().collectLatest { expected ->
                if (expected == null) return@collectLatest
                while (true) {
                    delay(15_000)
                    syncEngine.syncIfStale(expected)
                }
            }
        }

        // 网络恢复后重新对账离线停止意图、在途流与跨端 Run。
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        applicationScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                            voiceStandby.networkAvailable()
                        }
                        val expected = credentialStore.historyIdentity.value
                        if (!expected.canReadOfficial) return
                        if (expected.canSync) applicationScope.launch { syncEngine.syncNow(expected) }
                        applicationScope.launch {
                            reconcileStreamTasks(expected)
                        }
                    }
                })
            }
        }

        // 模型由聊天页按当前实际阵营加载；启动任务不再抢跑重复请求官方列表。
        applicationScope.launch {
            settingsFlow.filterNotNull().first()
            runCatching { personaRepository.ensureSeeded() }
            sweepOrphanAttachments()
        }
        applicationScope.launch {
            credentialStore.historyIdentity.collectLatest { expected ->
                slidesSummaryStore.clear()
                serverToolApi.slides.clearUserCache()
                com.molagpt.app.feature.chat.SlidesThumbnailCache.clearUserEntries()
                backgroundStreamManager.cancelStaleOfficialTasks(expected).joinAll()
                if (expected.resetPending) {
                    while (credentialStore.historyIdentity.value == expected) {
                        try {
                            sessionRepository.clearOfficialCache(expected) { ids ->
                                backgroundStreamManager.forgetHistory(ids)
                                sessionDraftStore.clearOfficial(ids)
                                notificationController.clearOfficial(ids)
                            }
                            settingsStore.resetSyncCursor()
                            credentialStore.finishHistoryReset(expected)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Logger.w("AppContainer", "Official history cleanup failed, retrying", e)
                            delay(2_000)
                        }
                    }
                } else if (expected.canSync) syncEngine.syncIfStale(expected)
            }
        }

        applicationScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            combine(backgroundStreamManager.activeCount, imageTaskManager.activeCount, appForeground) { chats, images, foreground ->
                val kind = when {
                    chats > 0 -> StreamForegroundService.Kind.REPLY
                    images > 0 -> StreamForegroundService.Kind.IMAGE
                    else -> null
                }
                kind to foreground
            }.collect { (kind, foreground) ->
                StreamForegroundService.update(appContext, kind, foreground)
            }
        }

        // 只统计正常完成的回合。
        applicationScope.launch {
            backgroundStreamManager.completions.collect {
                if (it.officialSession != null && it.officialSession != credentialStore.historyIdentity.value) return@collect
                runCatching { settingsStore.incrementCompletedTurnCount() }
            }
        }
    }

    /** 首次需要官方模型时加载并重试；并发调用串行化，首次成功后其余调用直接复用。 */
    suspend fun ensureMolaModelsLoaded(maxAttempts: Int = 5) {
        molaModelLoadMutex.withLock {
            if (modelRegistry.configLoaded.value) return@withLock
            val attempts = maxAttempts.coerceAtLeast(1)
            var lastFailure: Throwable? = null
            // 覆盖整轮重试（含退避）的加载状态，防止间隙中重复点击排入另一轮请求。
            modelRegistry.beginRefresh()
            try {
                repeat(attempts) { index ->
                    lastFailure = runCatching { modelApi.refresh() }.exceptionOrNull()
                    if (modelRegistry.configLoaded.value) return@withLock
                    if (index < attempts - 1) delay(1_500L * (index + 1))
                }
                lastFailure?.let { throw it }
            } finally {
                modelRegistry.endRefresh()
            }
        }
    }

    /** 用户手动刷新或登录态变化：强制重新拉取一次，但仍与在途首次加载串行。 */
    suspend fun refreshMolaModels() {
        molaModelLoadMutex.withLock { modelApi.refresh() }
    }

    /**
     * 启动回收：删掉 `filesDir/attachments` 下已经没有任何消息引用的托管副本。
     * 会话删除和编辑截断都不经过附件层，孤儿只能靠这一步统一清理。
     */
    private suspend fun sweepOrphanAttachments() {
        chatRepository.sweepWireHistoryFiles()
        runCatching {
            val referenced = chatRepository.referencedAttachmentPaths()
            AttachmentStore(appContext).sweep(referenced)
        }
        // 角色头像自成一套：删角色、重新导入同一张卡都会留下没人要的文件。
        runCatching {
            personaAvatars.sweep(personaRepository.list().mapNotNull { it.avatarPath }.toSet())
        }
    }

    suspend fun reconcileSessionRuns(sessionId: String) {
        val expected = credentialStore.historyIdentity.value
        if (!expected.canReadOfficial) return
        reconcileStreamTasks(expected, focusSessionId = sessionId)
    }

    /**
     * 协议 v2 启动/切会话/断网恢复对账：
     * 1) 重试本地未送达的离线停止意图；
     * 2) 拉取服务端 stream_runs 列表，续接在途流、补写已结束未 ack 的 Run（含 run_seed 跨端发现）；
     * 3) 另一端已 ack 时强刷云端正文；本地孤儿任务按 404 安全收尾。
     */
    private suspend fun reconcileStreamTasks(
        expected: HistoryIdentity,
        focusSessionId: String? = null,
    ) = reconcileMutex.withLock {
        if (expected != credentialStore.historyIdentity.value || !expected.canReadOfficial) return@withLock
        runCatching { settingsStore.streamClientId() }

        val localTasks = chatRepository.loadStreamTasks(expected)
        val localByRunId = localTasks.associateBy { it.streamSessionId }
        for (record in localTasks) {
            if (record.providerKind == ProviderKind.BYOK) {
                runCatching { chatRepository.removeStreamTask(record.sessionId, record.streamSessionId, expected) }
                continue
            }
            if (record.stopRequested && !backgroundStreamManager.isStreaming(record.sessionId)) {
                runCatching {
                    chatRepository.stopRun(record.sessionId, record.streamSessionId, record.stopCursor ?: record.confirmedCursor, expected)
                }.onFailure { Logger.w("AppContainer", "离线停止补发失败 run=${record.streamSessionId}", it) }
            }
        }

        val serverRuns = chatRepository.listStreamRuns(expected) ?: return@withLock
        if (expected != credentialStore.historyIdentity.value) return@withLock
        val cloudSyncOn = expected.canSync && runCatching { settingsStore.cloudSyncEnabled() }.getOrDefault(false)
        val seenRunIds = HashSet<String>()

        for (run in serverRuns) {
            if (expected != credentialStore.historyIdentity.value) return@withLock
            seenRunIds.add(run.runId)
            val convId = run.conversationId?.takeIf { it.isNotBlank() } ?: continue
            val sessionId = SyncMapper.sessionIdOf(convId)
            if (backgroundStreamManager.isStreaming(sessionId)) continue

            val localTask = localByRunId[run.runId]
            val localConv = database.conversationDao().officialById(sessionId)
            if (localConv?.deletedAt != null) {
                if (run.status == "running" || run.status == "streaming" || run.status == "stopping") {
                    runCatching { chatRepository.stopRun(sessionId, run.runId, run.stopCursor, expected) }
                        .onFailure { Logger.w("AppContainer", "停止已删会话 Run 失败 run=${run.runId}", it) }
                }
                runCatching { chatRepository.removeStreamTask(sessionId, run.runId, expected) }
                    .onFailure { Logger.w("AppContainer", "清理已删会话任务失败 run=${run.runId}", it) }
                continue
            }

            val localMsg = chatRepository.findMessageByRunId(sessionId, run.runId)
            if (run.privacy && localTask == null && localMsg == null) continue

            val isRunning = run.status == "running" || run.status == "streaming" || run.status == "stopping"
            if (isRunning) {
                val shouldAttach = localTask != null ||
                    localMsg != null ||
                    sessionId == focusSessionId ||
                    (cloudSyncOn && run.hasSeed)
                if (!shouldAttach) continue

                val targetMsg = localMsg ?: run {
                    if (!run.privacy && cloudSyncOn) {
                        syncEngine.loadConversationIfNeeded(sessionId, expected, forceRefresh = true)
                        chatRepository.findMessageByRunId(sessionId, run.runId)
                    } else null
                } ?: run {
                    if (!run.privacy && run.hasSeed) {
                        val seed = chatRepository.fetchStreamSeed(run.runId, expected)
                        seed?.let { chatRepository.materializeRunSeed(convId, run.runId, it, run.model, run.startedAt, expected) }
                    } else null
                } ?: continue

                val record = localTask ?: StreamTaskRecord(
                    sessionId = sessionId,
                    streamSessionId = run.runId,
                    conversationId = convId,
                    assistantMessageId = targetMsg.messageId,
                    modelId = run.model ?: targetMsg.model ?: "auto",
                    modelDisplayName = targetMsg.metadata["modelDisplayName"],
                    apiUrl = modelRegistry.apiUrlFor(null, run.model ?: "auto"),
                    createdAt = if (run.startedAt > 0L) run.startedAt * 1_000L else System.currentTimeMillis(),
                ).also { rec ->
                    runCatching {
                        database.streamTaskDao().upsert(
                            com.molagpt.app.core.storage.entity.StreamTaskEntity(
                                sessionId = rec.sessionId,
                                streamSessionId = rec.streamSessionId,
                                conversationId = rec.conversationId,
                                assistantMessageId = rec.assistantMessageId,
                                modelId = rec.modelId,
                                modelDisplayName = rec.modelDisplayName,
                                providerId = rec.providerId,
                                providerKind = rec.providerKind.name,
                                apiUrl = rec.apiUrl,
                                createdAt = rec.createdAt,
                                confirmedCursor = rec.confirmedCursor,
                                stopRequested = run.stopRequested,
                                stopCursor = run.stopCursor,
                                kind = rec.kind,
                                continuePrefix = rec.continuePrefix,
                            ),
                        )
                    }
                }
                backgroundStreamManager.resume(record, expected, privacyMode = run.privacy)
                continue
            }

            // Terminal server run (completed / stopped / error / lost)
            val localUnsettled = localTask != null || localMsg?.status == com.molagpt.app.core.model.MessageStatus.STREAMING
            if (run.acked) {
                if (localUnsettled && !run.privacy && cloudSyncOn
                    && syncEngine.refreshConversationRun(sessionId, run.runId, expected = expected)
                ) {
                    runCatching { chatRepository.removeStreamTask(sessionId, run.runId, expected) }
                }
                continue
            }

            if (run.protocol < 2) continue
            if (!run.claimMine && !run.claimFree) continue
            if (!localUnsettled && !run.hasSeed && !cloudSyncOn) continue

            if (!run.privacy) {
                val claim = chatRepository.claimStreamRun(run.runId, release = false, scope = expected) ?: continue
                if (claim.acked) {
                    if (cloudSyncOn && syncEngine.refreshConversationRun(sessionId, run.runId, expected = expected)) {
                        runCatching { chatRepository.removeStreamTask(sessionId, run.runId, expected) }
                    }
                    continue
                }
                if (!claim.granted && !claim.notFound) continue
            }

            val full = chatRepository.fetchFullStreamLog(run.runId, includeSeed = true, scope = expected) ?: continue
            val (rawSse, logPage) = full
            if (logPage.notFound) continue

            val targetMsg = localMsg ?: run {
                if (!run.privacy && cloudSyncOn) {
                    syncEngine.loadConversationIfNeeded(sessionId, expected, forceRefresh = true)
                    chatRepository.findMessageByRunId(sessionId, run.runId)
                } else null
            } ?: run {
                val seed = logPage.seed ?: if (run.hasSeed) chatRepository.fetchStreamSeed(run.runId, expected) else null
                if (!run.privacy && seed != null) {
                    chatRepository.materializeRunSeed(convId, run.runId, seed, run.model, run.startedAt, expected)
                } else null
            } ?: continue

            val seedKind = (logPage.seed?.get("kind") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: localTask?.kind ?: "turn"
            val isContinue = seedKind == "continue"
            val isRegen = isContinue || seedKind == "retry"
            val continuePrefix = localTask?.continuePrefix
                ?: (logPage.seed?.get("continue_prefix") as? kotlinx.serialization.json.JsonPrimitive)?.content
            val modelId = localTask?.modelId
                ?: (logPage.seed?.get("model") as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: run.model
            val modelLabel = localTask?.modelDisplayName
                ?: (logPage.seed?.get("model_label") as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: modelId

            val applied = chatRepository.settleRecoveredRun(
                sessionId = sessionId,
                runId = run.runId,
                rawSse = rawSse,
                finalStatus = run.status,
                modelId = modelId,
                modelLabel = modelLabel,
                continuePrefix = continuePrefix,
                isRegen = isRegen,
                isContinue = isContinue,
                startedAtMs = if (run.startedAt > 0L) run.startedAt * 1_000L else System.currentTimeMillis(),
                targetMessageId = targetMsg.messageId,
                expected = expected,
            )
            if (!applied) continue

            if (run.privacy || !cloudSyncOn) {
                chatRepository.ackStreamRun(run.runId, expected)
            } else {
                val push = syncEngine.pushConversationNow(sessionId, targetRunId = run.runId, allowStreaming = false, expected = expected)
                if (push.confirmed) chatRepository.ackStreamRun(run.runId, expected)
            }
        }

        // Handle local tasks whose server run was not in list (check 404).
        for (record in localTasks) {
            if (expected != credentialStore.historyIdentity.value) return@withLock
            if (record.providerKind != ProviderKind.MOLAGPT) continue
            if (record.streamSessionId in seenRunIds || backgroundStreamManager.isStreaming(record.sessionId)) continue
            val full = chatRepository.fetchFullStreamLog(record.streamSessionId, includeSeed = false, scope = expected) ?: continue
            if (full.second.notFound) {
                val status = if (record.stopRequested) "stopped" else "lost"
                chatRepository.settleRecoveredRun(
                    sessionId = record.sessionId,
                    runId = record.streamSessionId,
                    rawSse = "",
                    finalStatus = status,
                    modelId = record.modelId,
                    modelLabel = record.modelDisplayName,
                    continuePrefix = record.continuePrefix,
                    isRegen = record.kind == "retry" || record.kind == "continue",
                    isContinue = record.kind == "continue",
                    startedAtMs = record.createdAt,
                    targetMessageId = record.assistantMessageId,
                    expected = expected,
                )
                if (cloudSyncOn) syncEngine.pushConversationNow(record.sessionId, targetRunId = record.streamSessionId, allowStreaming = false, expected = expected)
            }
        }
    }
}
