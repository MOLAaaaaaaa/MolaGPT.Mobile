package com.molagpt.app.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.molagpt.app.core.model.AccountStatus
import com.molagpt.app.core.model.EnabledTools
import com.molagpt.app.core.network.toAccountStatus
import com.molagpt.app.core.storage.AppSettings
import com.molagpt.app.di.AppContainer
import com.molagpt.app.feature.auth.AuthViewModel
import com.molagpt.app.feature.agentcontrol.AgentControlViewModel
import com.molagpt.app.feature.agentcontrol.desktop.DesktopsViewModel
import com.molagpt.app.feature.agentcontrol.desktop.RemoteAttachmentFiles
import com.molagpt.app.feature.agentcontrol.desktop.RemoteConversationViewModel
import com.molagpt.app.feature.chat.ChatViewModel
import com.molagpt.app.feature.imagegen.ImageGalleryViewModel
import com.molagpt.app.feature.imagegen.ImageWorkbenchViewModel
import com.molagpt.app.feature.session.SessionViewModel
import com.molagpt.app.feature.settings.ByokMemoryViewModel
import com.molagpt.app.feature.settings.PersonalizationViewModel
import com.molagpt.app.feature.settings.SettingsViewModel
import kotlinx.coroutines.flow.map

/** 简单 ViewModel 工厂集合（手动 DI；按需把容器依赖喂给各 VM）。 */
object ViewModelFactories {

    fun auth(container: AppContainer) = factory {
        AuthViewModel(container.authService)
    }

    fun session(container: AppContainer) = factory {
        SessionViewModel(
            container.sessionRepository,
            container.personaRepository,
            onSessionMutated = container.syncEngine::schedulePush,
        )
    }

    fun agentControl(container: AppContainer) = factory {
        AgentControlViewModel(
            service = container.agentControlService,
            onTurnSubmitted = container.agentNotificationMonitor::watch,
            loadDismissedFailures = { container.settingsStore.seenAgentCommandFailureKeys() },
            saveDismissedFailure = { container.settingsStore.addSeenAgentCommandFailureKey(it) },
        )
    }

    fun desktops(container: AppContainer) = factory {
        DesktopsViewModel(
            service = container.desktopRemoteService,
            anon = container.anonRemoteService,
            cache = container.desktopSnapshotCache,
            deviceName = container.remoteDeviceName,
            deviceId = container.remoteDeviceId,
        )
    }

    /** [conversationId] 为 null：在电脑上新建，从 [providerId] / [modelId] 起草。 */
    fun remoteConversation(
        container: AppContainer,
        machineId: String,
        conversationId: String?,
        providerId: String? = null,
        modelId: String? = null,
        /** 消息已交给电脑（草稿则是电脑已建好对话）。 */
        onSent: (conversationId: String) -> Unit = {},
    ) = factory {
        // machineId 匹配到匿名配对记录时走端到端通道，否则走账号通道。
        val channel: com.molagpt.app.core.network.RemoteDesktopChannel =
            if (machineId in container.anonRemoteService.pairedDeviceIds()) container.anonRemoteService
            else container.desktopRemoteService
        RemoteConversationViewModel(
            service = channel,
            cache = container.desktopSnapshotCache,
            files = RemoteAttachmentFiles(container.appContext),
            machineId = machineId,
            existingConversationId = conversationId,
            dispatchers = container.dispatchers,
            draftProviderId = providerId,
            draftModelId = modelId,
            onSent = { id ->
                container.desktopNotificationMonitor.watch(machineId, id)
                onSent(id)
            },
        )
    }

    fun settings(container: AppContainer) = factory {
        SettingsViewModel(
            store = container.settingsStore,
            syncEngine = container.syncEngine,
            tracksToggle = container.tracksToggle,
            accountStatus = container.accountStatusCache,
            byokProviders = container.byokProviderRepository,
            byokModelApi = container.byokModelApi,
            modelsDevCatalog = container.modelsDevCatalog,
            mcpToolListApi = container.mcpToolListApi,
            credentialStore = container.credentialStore,
            dispatchers = container.dispatchers,
            molaLoginState = container.authService.account.map { it.loggedIn },
            authApi = container.authApi,
            voiceClient = container.voiceClient,
            initialSettings = container.settingsFlow.value ?: AppSettings(),
            initialSignedIn = container.authService.account.value.loggedIn,
        )
    }

    fun imageWorkbench(container: AppContainer) = factory {
        ImageWorkbenchViewModel(
            manager = container.imageTaskManager,
            repository = container.imageTaskRepository,
            providerRepository = container.byokProviderRepository,
            appContext = container.appContext,
            pendingOpen = container.pendingOpenImageTaskId,
        )
    }

    fun imageGallery(container: AppContainer) = factory {
        ImageGalleryViewModel(container.imageTaskRepository)
    }

    fun personalization(container: AppContainer) = factory {
        PersonalizationViewModel(
            userDataApi = container.userDataApi,
            tracksToggle = container.tracksToggle,
            store = container.settingsStore,
            jwtProvider = { container.credentialStore.jwt },
            accountStatusLoader = { loadAccountStatus(container) },
            dispatchers = container.dispatchers,
        )
    }

    fun byokMemory(container: AppContainer) = factory {
        ByokMemoryViewModel(
            repository = container.byokMemoryRepository,
            store = container.settingsStore,
            byokProviders = container.byokProviderRepository,
            consolidateNow = { container.consolidateByokMemoryNow() },
        )
    }

    fun chat(
        container: AppContainer,
        sessionId: String,
        settings: AppSettings,
    ) = viewModelFactory {
        initializer {
            ChatViewModel(
                sessionId = sessionId,
                chatRepository = container.chatRepository,
                serverToolApi = container.serverToolApi,
                backgroundStreams = container.backgroundStreamManager,
                sessionRepository = container.sessionRepository,
                personaRepository = container.personaRepository,
                lorebookRepository = container.lorebookRepository,
                byokMemoryRepository = container.byokMemoryRepository,
                skillRepository = container.skillRepository,
                memoryConsolidatedFlow = container.memoryConsolidated,
                postProcessFailureFlow = container.postProcessFailures,
                syncEngine = container.syncEngine,
                dispatchers = container.dispatchers,
                modelsFlow = container.modelRegistry.models,
                modelRefreshingFlow = container.modelRegistry.isRefreshing,
                modelConfigLoadedFlow = container.modelRegistry.configLoaded,
                molaModelLoader = { forceRefresh ->
                    if (forceRefresh) container.refreshMolaModels() else container.ensureMolaModelsLoaded()
                },
                settingsFlow = container.settingsFlow,
                byokBaseUrlResolver = { providerId -> providerId?.let { container.byokProviderBaseUrls.value[it] }.orEmpty() },
                defaultModelId = settings.defaultModel,
                defaultProviderKind = settings.defaultProviderKind,
                defaultProviderId = settings.defaultProviderId,
                persistDefaultModel = { modelId, kind, providerId ->
                    container.settingsStore.setDefaultModelSelection(modelId, kind, providerId)
                },
                persistThinkingNotDisableable = { providerId, modelId ->
                    container.markThinkingNotDisableable(providerId, modelId)
                },
                // composer 运行时工具开关初值（network/网页拉取/代码执行）。
                // mcp/vision/imageGeneration 在对话内无开关，由 BYOK 工具设置页实时驱动（见 resolveRequestTools），不在此初始化。
                tools = EnabledTools(
                    network = settings.toolNetwork,
                    steelBrowser = settings.toolSteel,
                    codeExecution = settings.toolCode,
                ),
                useThinking = settings.useThinking,
                reasoningEffort = settings.reasoningEffort,
                throttleMs = settings.throttleMs,
                appContext = container.appContext,
                contextCompactor = container.contextCompactor,
                persistAutoCompaction = { enabled -> container.settingsStore.setContextCompactionEnabled(enabled) },
                draftStore = container.sessionDraftStore,
                slidesSummaryStore = container.slidesSummaryStore,
                savedState = createSavedStateHandle(),
                onReconcileSession = { sid -> container.reconcileSessionRuns(sid) },
            )
        }
    }

    /** 短 token → status.php → AccountStatus（设置页 / 个性化页共用，含读回服务端个性化开关）。 */
    private suspend fun loadAccountStatus(container: AppContainer): AccountStatus? {
        val accountToken = container.credentialStore.sessionTokens()?.accessToken
        val loaded = container.authApi.status(accountToken)?.toAccountStatus { mid ->
            container.modelRegistry.find(mid)?.displayName
        }
        if (accountToken != null && loaded?.loggedIn != true) {
            throw IllegalStateException("账号状态未返回当前账户")
        }
        return loaded
    }

    private inline fun <reified VM : ViewModel> factory(crossinline create: () -> VM) =
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
        }
}
