package com.molagpt.app.nav

import android.net.Uri
import com.molagpt.app.feature.auth.openAccountSecurityTab
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.molagpt.app.LocalAppContainer
import com.molagpt.app.di.AppContainer
import com.molagpt.app.core.model.ByokPurpose
import com.molagpt.app.core.model.DesktopInfo
import com.molagpt.app.core.model.DesktopLinkState
import com.molagpt.app.core.network.DesktopRemoteService
import com.molagpt.app.core.network.MolaApiException
import com.molagpt.app.core.network.MolaAuthExpiredException
import com.molagpt.app.core.network.RemoteDesktopChannel
import com.molagpt.app.core.model.Ids
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.rememberPageTransitions
import com.molagpt.app.core.storage.AppSettings
import com.molagpt.app.core.storage.HistoryIdentity
import com.molagpt.app.core.storage.SessionRepository
import com.molagpt.app.feature.agentcontrol.AgentControlScreen
import com.molagpt.app.feature.agentcontrol.AgentControlViewModel
import com.molagpt.app.feature.agentcontrol.desktop.DesktopsScreen
import com.molagpt.app.feature.agentcontrol.desktop.DesktopsViewModel
import com.molagpt.app.feature.agentcontrol.desktop.RemoteConversationScreen
import com.molagpt.app.feature.agentcontrol.desktop.RemoteConversationViewModel
import com.molagpt.app.feature.auth.AuthViewModel
import com.molagpt.app.feature.auth.LoginScreen
import com.molagpt.app.feature.chat.ChatScreen
import com.molagpt.app.feature.chat.SlidesLibraryScreen
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.feature.chat.ModelMenuContent
import com.molagpt.app.feature.chat.ChatViewModel
import com.molagpt.app.feature.chat.DesktopModelsState
import com.molagpt.app.feature.chat.DesktopRunTarget
import com.molagpt.app.feature.imagegen.Base64ToolScreen
import com.molagpt.app.feature.imagegen.ImageGalleryScreen
import com.molagpt.app.feature.imagegen.ImageGalleryViewModel
import com.molagpt.app.feature.imagegen.ImageWorkbenchScreen
import com.molagpt.app.feature.imagegen.ImageWorkbenchViewModel
import com.molagpt.app.feature.session.SessionDrawer
import com.molagpt.app.feature.session.DesktopSidebarConversation
import com.molagpt.app.feature.session.SessionViewModel
import com.molagpt.app.feature.settings.AboutScreen
import com.molagpt.app.feature.settings.BuiltInPromos
import com.molagpt.app.feature.settings.CommunityUrls
import com.molagpt.app.feature.settings.SupportScreen
import com.molagpt.app.feature.settings.ByokProviderDetailScreen
import com.molagpt.app.feature.settings.ByokProvidersScreen
import com.molagpt.app.feature.settings.ByokToolsScreen
import com.molagpt.app.feature.settings.LorebookScreen
import com.molagpt.app.feature.settings.McpServerDetailScreen
import com.molagpt.app.feature.settings.MolaAccountScreen
import com.molagpt.app.feature.settings.PersonaEditScreen
import com.molagpt.app.feature.settings.PersonaManagementScreen
import com.molagpt.app.feature.settings.PersonaViewScreen
import com.molagpt.app.feature.settings.ByokMemoryScreen
import com.molagpt.app.feature.settings.ByokMemoryViewModel
import com.molagpt.app.feature.settings.PersonalizationScreen
import com.molagpt.app.feature.settings.PersonalizationViewModel
import com.molagpt.app.feature.settings.PostProcessingScreen
import com.molagpt.app.feature.settings.SettingsScreen
import com.molagpt.app.feature.settings.VoiceInputSettingsScreen
import com.molagpt.app.feature.settings.SkillDetailScreen
import com.molagpt.app.feature.settings.SkillsScreen
import com.molagpt.app.feature.settings.SettingsViewModel
import com.molagpt.app.feature.settings.StartupNoticesHost
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map

private object Routes {
    const val LOGIN = "login"
    const val REAUTHENTICATE = "login/reauthenticate"
    const val AGENT_LOGIN = "login/agent-control"
    const val CHAT = "chat"
    const val SETTINGS = "settings"
    const val MOLA_ACCOUNT = "mola_account"
    const val PERSONALIZATION = "personalization"
    const val ABOUT = "about"
    const val SUPPORT = "support"
    const val IMAGE_WORKBENCH = "image_workbench"
    const val IMAGE_GALLERY = "image_gallery"
    const val IMAGE_BASE64 = "image_base64"
    const val SLIDES_LIBRARY = "slides_library"
    const val AGENT_CONTROL = "agent_control"
    const val DESKTOPS = "desktops"
    const val BYOK_PROVIDERS = "byok_providers"
    const val IMAGE_PROVIDERS = "image_providers"
    const val BYOK_PROVIDER_DETAIL = "byok_provider_detail"
    const val BYOK_TOOLS = "byok_tools"
    const val VOICE_INPUT = "voice_input"
    const val BYOK_MEMORY = "byok_memory"
    const val SKILLS = "skills"
    const val SKILL_DETAIL = "skill_detail"
    const val POST_PROCESSING = "post_processing"
    const val LOREBOOKS = "lorebooks"
    const val MCP_SERVER_DETAIL = "mcp_server_detail"
    const val PERSONA_MANAGEMENT = "persona_management"
    const val PERSONA_VIEW = "persona_view"
    const val PERSONA_EDIT = "persona_edit"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MolaNavHost(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val pageNavigator = remember { PageNavigator() }
    val navController = rememberNavController(pageNavigator)
    val navScope = androidx.compose.runtime.rememberCoroutineScope()
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val openLogin = { navController.navigate(Routes.LOGIN) { launchSingleTop = true } }
    val openSupport = {
        if (navController.currentDestination?.route != Routes.SUPPORT) {
            navController.navigate(Routes.SUPPORT) { launchSingleTop = true }
        }
    }
    val markGitHubStarSeen = {
        navScope.launch {
            runCatching { container.settingsStore.addSeenPromoId(BuiltInPromos.GitHubStarV1.id) }
        }
        Unit
    }
    val openGitHubStar = {
        markGitHubStarSeen()
        runCatching { uriHandler.openUri(CommunityUrls.MobileGitHubUrl) }
        Unit
    }
    val openAgentControl = {
        val target = if (container.authService.isLoggedIn) Routes.AGENT_CONTROL else Routes.AGENT_LOGIN
        if (navController.currentDestination?.route != target) {
            navController.navigate(target) { launchSingleTop = true }
        }
    }
    // 「电脑」页：手机控制电脑上的 MolaGPT 对话；外部 Agent（Claude Code / Codex）从它进入。
    var loginTarget by remember { mutableStateOf(Routes.AGENT_CONTROL) }
    val openDesktops = {
        // 「电脑」页不再要求登录：未登录时显示无账号配对入口与已配对电脑。
        if (navController.currentDestination?.route != Routes.DESKTOPS) {
            navController.navigate(Routes.DESKTOPS) { launchSingleTop = true }
        }
    }
    // 电脑对话和本地对话一样显示在主页上，不是二级页：从「电脑」页、通知打开的，都回到主页再切过去。
    val desktopChatRequests = remember { MutableStateFlow<DesktopChatTarget?>(null) }
    // 从独立「我的演示文稿」页跳转回聊天页查看原对话，或新建空白对话进入制作 PPT 模式。
    val slidesOpenConversationRequests = remember { MutableStateFlow<String?>(null) }
    val slidesCreateRequests = remember { MutableStateFlow(0) }
    val openSlidesLibrary = {
        if (container.authService.isLoggedIn) {
            if (navController.currentDestination?.route != Routes.SLIDES_LIBRARY) {
                navController.navigate(Routes.SLIDES_LIBRARY) { launchSingleTop = true }
            }
        } else if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
            navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
        }
    }
    val openDesktopConversation = { machineId: String, conversationId: String, machineName: String ->
        desktopChatRequests.value = DesktopChatTarget(machineId, conversationId, machineName)
        if (navController.currentDestination?.route != Routes.CHAT) {
            // 回到已有的 ChatHost，而不是重建 CHAT 条目：旧条目在转场中仍可能重组，
            // 它的 viewModel() 不能访问已销毁的 NavBackStackEntry。
            if (!navController.popBackStack(Routes.CHAT, inclusive = false)) {
                navController.navigate(Routes.CHAT) { launchSingleTop = true }
            }
        }
    }
    val pendingDesktopOpen by container.pendingOpenDesktopConversation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDesktopOpen) {
        val key = pendingDesktopOpen ?: return@LaunchedEffect
        container.pendingOpenDesktopConversation.value = null
        val machineId = key.substringBefore('/')
        if (container.authService.isLoggedIn || machineId in container.anonRemoteService.pairedDeviceIds()) {
            openDesktopConversation(machineId, key.substringAfter('/'), "")
        }
    }
    val pendingAgentOpen by container.pendingOpenAgentSessionId.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAgentOpen) {
        if (!pendingAgentOpen.isNullOrBlank()) {
            openAgentControl()
        }
    }
    // 通知、主侧边栏、画廊要打开某个画图任务：确保工作台在最上面，任务由工作台自己接走。
    val openImageWorkbench = {
        val onStack = runCatching { navController.getBackStackEntry(Routes.IMAGE_WORKBENCH) }.isSuccess
        if (onStack) {
            navController.popBackStack(Routes.IMAGE_WORKBENCH, inclusive = false)
        } else {
            navController.navigate(Routes.IMAGE_WORKBENCH) { launchSingleTop = true }
        }
    }
    val pendingImageOpen by container.pendingOpenImageTaskId.collectAsStateWithLifecycle()
    LaunchedEffect(pendingImageOpen) {
        if (!pendingImageOpen.isNullOrBlank() && navController.currentDestination?.route != Routes.IMAGE_WORKBENCH) {
            openImageWorkbench()
        }
    }
    // 游客可直接进入聊天；登录入口由设置页提供。
    val start = Routes.CHAT

    val pageTransitions = rememberPageTransitions()

    Box(modifier = modifier.fillMaxSize()) {
    PageNavHost(
        navController = navController,
        navigator = pageNavigator,
        startDestination = start,
        pageTransitions = pageTransitions,
        modifier = Modifier.fillMaxSize(),
    ) {
        page(Routes.LOGIN) {
            val vm: AuthViewModel = viewModel(factory = ViewModelFactories.auth(container))
            val previousState = remember { navController.previousBackStackEntry?.savedStateHandle }
            LoginScreen(
                viewModel = vm,
                onLoggedIn = {
                    previousState?.let { state ->
                        if (state.get<Boolean>("membership_pending") == true) {
                            state["membership_generation"] = container.credentialStore.sessionTokens()?.generation
                            state["membership_confirmed"] = true
                        }
                    }
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.CHAT) {
                            popUpTo(Routes.LOGIN) { inclusive = true }
                        }
                    }
                },
                onBack = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.CHAT) {
                            popUpTo(Routes.LOGIN) { inclusive = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.REAUTHENTICATE) {
            val vm: AuthViewModel = viewModel(factory = ViewModelFactories.auth(container))
            LoginScreen(
                viewModel = vm,
                onLoggedIn = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
                modifier = Modifier.fillMaxSize(),
                requireFreshLogin = true,
            )
        }

        page(Routes.AGENT_LOGIN) {
            val vm: AuthViewModel = viewModel(factory = ViewModelFactories.auth(container))
            // A notification target must survive a successful login so the Agent
            // route can select it, but backing out as a guest explicitly abandons it.
            DisposableEffect(Unit) {
                onDispose {
                    if (!container.authService.isLoggedIn) {
                        container.pendingOpenAgentSessionId.value = null
                    }
                }
            }
            LoginScreen(
                viewModel = vm,
                onLoggedIn = {
                    navController.navigate(loginTarget) {
                        popUpTo(Routes.AGENT_LOGIN) { inclusive = true }
                        launchSingleTop = true
                    }
                    loginTarget = Routes.AGENT_CONTROL
                },
                onBack = {
                    container.pendingOpenAgentSessionId.value = null
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.CHAT) {
                            popUpTo(Routes.AGENT_LOGIN) { inclusive = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.CHAT) {
            val identity by container.credentialStore.historyIdentity.collectAsStateWithLifecycle()
            if (identity.resetPending) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator()
                }
                return@page
            }
            key(identity) {
            ChatHost(
                historyScope = identity,
                onOpenLogin = openLogin,
                onOpenVoiceInput = { navController.navigate("${Routes.VOICE_INPUT}?configureKey=true") { launchSingleTop = true } },
                onOpenSupport = openSupport,
                settings = settings,
                onOpenSettings = {
                    if (navController.currentDestination?.route != Routes.SETTINGS) {
                        navController.navigate(Routes.SETTINGS) {
                            launchSingleTop = true
                        }
                    }
                },
                onOpenAccountUsage = {
                    if (navController.currentDestination?.route != Routes.MOLA_ACCOUNT) {
                        navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        navController.navigate(Routes.MOLA_ACCOUNT) { launchSingleTop = true }
                    }
                },
                onOpenByokModelSettings = { providerId, modelId ->
                    val encodedModel = android.net.Uri.encode(modelId)
                    val target = "${Routes.BYOK_PROVIDER_DETAIL}/$providerId?editModel=$encodedModel"
                    navController.navigate(target) { launchSingleTop = true }
                },
                onOpenByokProvider = { providerId ->
                    navController.navigate("${Routes.BYOK_PROVIDER_DETAIL}/$providerId") { launchSingleTop = true }
                },
                onOpenAgentControl = openDesktops,
                desktopChatRequests = desktopChatRequests,
                onOpenSlidesLibrary = openSlidesLibrary,
                slidesOpenConversationRequests = slidesOpenConversationRequests,
                slidesCreateRequests = slidesCreateRequests,
                onOpenImageWorkbench = {
                    if (navController.currentDestination?.route != Routes.IMAGE_WORKBENCH) {
                        navController.navigate(Routes.IMAGE_WORKBENCH) { launchSingleTop = true }
                    }
                },
                onOpenImageTask = { taskId ->
                    container.requestOpenImageTask(taskId)
                    openImageWorkbench()
                },
                onOpenPersonaManagement = {
                    if (navController.currentDestination?.route != Routes.PERSONA_MANAGEMENT) {
                        navController.navigate(Routes.PERSONA_MANAGEMENT) { launchSingleTop = true }
                    }
                },
                onOpenByokMemory = {
                    if (navController.currentDestination?.route != Routes.BYOK_MEMORY) {
                        navController.navigate(Routes.BYOK_MEMORY) { launchSingleTop = true }
                    }
                },
                onAuthExpired = {
                    if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                        navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            }
        }

        page(Routes.SETTINGS) {
            val vm: SettingsViewModel = viewModel(factory = ViewModelFactories.settings(container))
            val account by container.authService.account.collectAsStateWithLifecycle()
            var desktopStatus by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(account.loggedIn, account.username) {
                desktopStatus = null
                val anonPaired = container.anonRemoteService.pairedDeviceIds().size
                if (!account.loggedIn || account.username.isNullOrBlank()) {
                    desktopStatus = if (anonPaired > 0) "已配对 $anonPaired 台电脑" else "尚未连接电脑"
                    return@LaunchedEffect
                }
                desktopStatus = try {
                    desktopStatusText(container.desktopRemoteService.listDesktops(), anonPaired)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
            SettingsScreen(
                viewModel = vm,
                loggedIn = account.loggedIn,
                username = account.username,
                onOpenSkills = { navController.navigate(Routes.SKILLS) { launchSingleTop = true } },
                onBack = {
                    if (navController.currentDestination?.route == Routes.SETTINGS) {
                        val returnedToPrevious = navController.popBackStack()
                        if (!returnedToPrevious) {
                            navController.navigate(Routes.CHAT) {
                                launchSingleTop = true
                            }
                        }
                    }
                },
                onOpenMolaAccount = {
                    if (navController.currentDestination?.route != Routes.MOLA_ACCOUNT) {
                        navController.navigate(Routes.MOLA_ACCOUNT) { launchSingleTop = true }
                    }
                },
                onOpenAbout = {
                    if (navController.currentDestination?.route != Routes.ABOUT) {
                        navController.navigate(Routes.ABOUT) { launchSingleTop = true }
                    }
                },
                onOpenSupport = openSupport,
                onOpenGitHub = openGitHubStar,
                onOpenImageWorkbench = {
                    if (navController.currentDestination?.route != Routes.IMAGE_WORKBENCH) {
                        navController.navigate(Routes.IMAGE_WORKBENCH) { launchSingleTop = true }
                    }
                },
                onOpenAgentControl = openDesktops,
                desktopStatus = desktopStatus,
                onOpenByokProviders = {
                    if (navController.currentDestination?.route != Routes.BYOK_PROVIDERS) {
                        navController.navigate(Routes.BYOK_PROVIDERS) { launchSingleTop = true }
                    }
                },
                onOpenByokTools = {
                    if (navController.currentDestination?.route != Routes.BYOK_TOOLS) {
                        navController.navigate(Routes.BYOK_TOOLS) { launchSingleTop = true }
                    }
                },
                onOpenVoiceInput = { navController.navigate(Routes.VOICE_INPUT) { launchSingleTop = true } },
                onOpenPersonaManagement = {
                    if (navController.currentDestination?.route != Routes.PERSONA_MANAGEMENT) {
                        navController.navigate(Routes.PERSONA_MANAGEMENT) { launchSingleTop = true }
                    }
                },
                onOpenByokMemory = {
                    if (navController.currentDestination?.route != Routes.BYOK_MEMORY) {
                        navController.navigate(Routes.BYOK_MEMORY) { launchSingleTop = true }
                    }
                },
                onOpenPostProcessing = {
                    if (navController.currentDestination?.route != Routes.POST_PROCESSING) {
                        navController.navigate(Routes.POST_PROCESSING) { launchSingleTop = true }
                    }
                },
                onOpenLorebooks = {
                    if (navController.currentDestination?.route != Routes.LOREBOOKS) {
                        navController.navigate(Routes.LOREBOOKS) { launchSingleTop = true }
                    }
                },
                buildLabel = "MolaGPT v${com.molagpt.app.BuildConfig.VERSION_NAME} · 构建 ${com.molagpt.app.BuildConfig.BUILD_TIME}",
                modifier = Modifier.fillMaxSize(),
            )
        }

        // MolaGPT 账户页：账户域（账户信息/配额/云同步/个性化记忆/账户工具）整体收在此二级页，
        // 设置根页只留一行入口。复用 SettingsViewModel（与图像工作台/BYOK 各页同一惯例）。
        page(Routes.MOLA_ACCOUNT) { entry ->
            val settingsEntry = remember(entry) { navController.getBackStackEntry(Routes.SETTINGS) }
            val vm: SettingsViewModel = viewModel(
                viewModelStoreOwner = settingsEntry,
                factory = ViewModelFactories.settings(container),
            )
            val account by container.authService.account.collectAsStateWithLifecycle()
            val securityContext = androidx.compose.ui.platform.LocalContext.current
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { container.accountStatusCache.ensure(force = true) }
            MolaAccountScreen(
                onOpenSupport = openSupport,
                onOpenAccountSecurity = {
                    navScope.launch {
                        openAccountSecurity(container, securityContext) {
                            if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                                navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                            }
                        }
                    }
                },
                onOpenApiKeys = {
                    navScope.launch {
                        openApiKeys(container, securityContext) {
                            if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                                navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                            }
                        }
                    }
                },
                onOpenLibrary = {
                    navScope.launch {
                        openLibrary(container, securityContext) {
                            if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                                navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                            }
                        }
                    }
                },
                viewModel = vm,
                loggedIn = account.loggedIn,
                username = account.username,
                onOpenLogin = {
                    if (navController.currentDestination?.route != Routes.LOGIN) {
                        navController.navigate(Routes.LOGIN) { launchSingleTop = true }
                    }
                },
                onLogout = {
                    navScope.launch {
                        container.authService.logoutRemote()
                    }
                },
                onBack = {
                    if (navController.currentDestination?.route == Routes.MOLA_ACCOUNT) {
                        navController.popBackStack()
                    }
                },
                onOpenPersonalization = {
                    if (navController.currentDestination?.route != Routes.PERSONALIZATION) {
                        navController.navigate(Routes.PERSONALIZATION) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.IMAGE_WORKBENCH) {
            val vm: ImageWorkbenchViewModel = viewModel(factory = ViewModelFactories.imageWorkbench(container))
            ImageWorkbenchScreen(
                viewModel = vm,
                onBack = {
                    if (navController.currentDestination?.route == Routes.IMAGE_WORKBENCH) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.CHAT) { launchSingleTop = true }
                        }
                    }
                },
                onManageModels = {
                    navController.navigate(Routes.IMAGE_PROVIDERS) { launchSingleTop = true }
                },
                onOpenGallery = {
                    if (navController.currentDestination?.route != Routes.IMAGE_GALLERY) {
                        navController.navigate(Routes.IMAGE_GALLERY) { launchSingleTop = true }
                    }
                },
                onOpenBase64 = {
                    if (navController.currentDestination?.route != Routes.IMAGE_BASE64) {
                        navController.navigate(Routes.IMAGE_BASE64) { launchSingleTop = true }
                    }
                },
                onVisibleTaskChange = { container.foregroundImageTaskId.value = it },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.IMAGE_GALLERY) {
            val vm: ImageGalleryViewModel = viewModel(factory = ViewModelFactories.imageGallery(container))
            ImageGalleryScreen(
                viewModel = vm,
                onBack = {
                    if (navController.currentDestination?.route == Routes.IMAGE_GALLERY) navController.popBackStack()
                },
                onOpenTask = { taskId ->
                    container.requestOpenImageTask(taskId)
                    openImageWorkbench()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.IMAGE_BASE64) {
            Base64ToolScreen(
                onBack = {
                    if (navController.currentDestination?.route == Routes.IMAGE_BASE64) navController.popBackStack()
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.SLIDES_LIBRARY) {
            val identity by container.credentialStore.historyIdentity.collectAsStateWithLifecycle()
            val signedInAccount = identity.owner?.takeIf { identity.canReadOfficial }
            SlidesLibraryScreen(
                serverToolApi = container.serverToolApi,
                account = signedInAccount,
                currentAccount = {
                    container.credentialStore.historyIdentity.value
                        .let { cur -> cur.owner?.takeIf { cur.canReadOfficial } }
                },
                onBack = {
                    if (navController.currentDestination?.route == Routes.SLIDES_LIBRARY) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.CHAT) { launchSingleTop = true }
                        }
                    }
                },
                onOpenConversation = { conversation ->
                    slidesOpenConversationRequests.value = conversation
                    if (navController.currentDestination?.route != Routes.CHAT) {
                        navController.navigate(Routes.CHAT) {
                            popUpTo(Routes.CHAT)
                            launchSingleTop = true
                        }
                    }
                },
                onCreateSlides = {
                    slidesCreateRequests.value = slidesCreateRequests.value + 1
                    if (navController.currentDestination?.route != Routes.CHAT) {
                        navController.navigate(Routes.CHAT) {
                            popUpTo(Routes.CHAT)
                            launchSingleTop = true
                        }
                    }
                },
                onPublishSummary = container.slidesSummaryStore::publish,
                onAuthExpired = {
                    if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                        navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.DESKTOPS) {
            run {
                val vm: DesktopsViewModel = viewModel(factory = ViewModelFactories.desktops(container))
                DesktopsScreen(
                    vm = vm,
                    onOpenConversation = { machineId, conversationId ->
                        val name = vm.state.value.desktops.firstOrNull { it.info.machineId == machineId }?.info?.machineName.orEmpty()
                        openDesktopConversation(machineId, conversationId, name)
                    },
                    onOpenExternalAgents = openAgentControl,
                    onExit = {
                        if (navController.currentDestination?.route == Routes.DESKTOPS && !navController.popBackStack()) {
                            navController.navigate(Routes.CHAT) { launchSingleTop = true }
                        }
                    },
                )
            }
        }

        page(Routes.AGENT_CONTROL) {
            val account by container.authService.account.collectAsStateWithLifecycle()
            if (!account.loggedIn) {
                // Route-level guard covers future/direct entry paths in addition to
                // the current chat, settings and notification entry points.
                LaunchedEffect(Unit) {
                    navController.navigate(Routes.AGENT_LOGIN) {
                        popUpTo(Routes.AGENT_CONTROL) { inclusive = true }
                        launchSingleTop = true
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {}
            } else {
                val vm: AgentControlViewModel = viewModel(factory = ViewModelFactories.agentControl(container))
                val sessions by vm.sessions.collectAsStateWithLifecycle()
                val targetSessionId by container.pendingOpenAgentSessionId.collectAsStateWithLifecycle()
                LaunchedEffect(targetSessionId, sessions) {
                    val target = targetSessionId?.let { id -> sessions.firstOrNull { it.conversationId == id } }
                    if (target != null) {
                        vm.select(target)
                        container.pendingOpenAgentSessionId.value = null
                    }
                }
                AgentControlScreen(
                    vm = vm,
                    enterToSend = settings.enterToSend,
                    onVisibleSessionChanged = container::setForegroundAgentSession,
                    onExit = {
                        if (navController.currentDestination?.route == Routes.AGENT_CONTROL) {
                            if (!navController.popBackStack()) {
                                navController.navigate(Routes.CHAT) { launchSingleTop = true }
                            }
                        }
                    },
                )
            }
        }

        listOf(Routes.BYOK_PROVIDERS, Routes.IMAGE_PROVIDERS).forEach { route ->
            page(route) { entry ->
                val vmOwner = remember(entry) {
                    runCatching { navController.getBackStackEntry(Routes.SETTINGS) }.getOrElse { entry }
                }
                val vm: SettingsViewModel = viewModel(
                    viewModelStoreOwner = vmOwner,
                    factory = ViewModelFactories.settings(container),
                )
                ByokProvidersScreen(
                    viewModel = vm,
                    purpose = if (route == Routes.IMAGE_PROVIDERS) ByokPurpose.IMAGE else null,
                    onOpenDetail = { id ->
                        navController.navigate("${Routes.BYOK_PROVIDER_DETAIL}/$id?imageOnly=${route == Routes.IMAGE_PROVIDERS}") { launchSingleTop = true }
                    },
                    onBack = {
                        if (navController.currentDestination?.route == route) {
                            if (!navController.popBackStack()) {
                                navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        page(
            route = "${Routes.BYOK_PROVIDER_DETAIL}/{id}?editModel={editModel}&imageOnly={imageOnly}",
            arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("editModel") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("imageOnly") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { backStackEntry ->
            val vm: SettingsViewModel = viewModel(factory = ViewModelFactories.settings(container))
            val editModel = backStackEntry.arguments?.getString("editModel").orEmpty()
            val apiKeysContext = androidx.compose.ui.platform.LocalContext.current
            ByokProviderDetailScreen(
                providerId = backStackEntry.arguments?.getString("id").orEmpty(),
                viewModel = vm,
                initialEditModelId = editModel.ifBlank { null },
                showPurpose = backStackEntry.arguments?.getBoolean("imageOnly") != true,
                onOpenSupport = openSupport,
                onOpenApiKeys = {
                    navScope.launch {
                        openApiKeys(container, apiKeysContext) {
                            if (navController.currentDestination?.route != Routes.REAUTHENTICATE) {
                                navController.navigate(Routes.REAUTHENTICATE) { launchSingleTop = true }
                            }
                        }
                    }
                },
                onBack = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.BYOK_PROVIDERS) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(
            route = "${Routes.VOICE_INPUT}?configureKey={configureKey}",
            arguments = listOf(navArgument("configureKey") {
                type = NavType.BoolType
                defaultValue = false
            }),
        ) { entry ->
            val vm: SettingsViewModel = viewModel(factory = ViewModelFactories.settings(container))
            VoiceInputSettingsScreen(
                vm, onBack = { navController.popBackStack() }, onOpenSupport = openSupport,
                onOpenLogin = openLogin,
                configureKey = entry.arguments?.getBoolean("configureKey") == true,
            )
        }

        page(Routes.BYOK_TOOLS) {
            val vm: SettingsViewModel = viewModel(factory = ViewModelFactories.settings(container))
            ByokToolsScreen(
                viewModel = vm,
                onOpenImageWorkbench = {
                    if (navController.currentDestination?.route != Routes.IMAGE_WORKBENCH) {
                        navController.navigate(Routes.IMAGE_WORKBENCH) { launchSingleTop = true }
                    }
                },
                onOpenMcpDetail = { id ->
                    navController.navigate("${Routes.MCP_SERVER_DETAIL}/$id") { launchSingleTop = true }
                },
                onOpenByokProviders = {
                    if (navController.currentDestination?.route != Routes.BYOK_PROVIDERS) {
                        navController.navigate(Routes.BYOK_PROVIDERS) { launchSingleTop = true }
                    }
                },
                onBack = {
                    if (navController.currentDestination?.route == Routes.BYOK_TOOLS) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(
            route = "${Routes.MCP_SERVER_DETAIL}/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { backStackEntry ->
            val vm: SettingsViewModel = viewModel(factory = ViewModelFactories.settings(container))
            McpServerDetailScreen(
                serverId = backStackEntry.arguments?.getString("id").orEmpty(),
                viewModel = vm,
                onBack = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.BYOK_TOOLS) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // BYOK 本地记忆页。与 PERSONALIZATION 是两条独立链路：那边是账户 Tracks（服务端），
        // 这边只读写本机 Room，不依赖登录。
        page(Routes.BYOK_MEMORY) {
            val vm: ByokMemoryViewModel = viewModel(factory = ViewModelFactories.byokMemory(container))
            ByokMemoryScreen(
                viewModel = vm,
                onBack = {
                    if (navController.currentDestination?.route == Routes.BYOK_MEMORY) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                onOpenByokProviders = {
                    if (navController.currentDestination?.route != Routes.BYOK_PROVIDERS) {
                        navController.navigate(Routes.BYOK_PROVIDERS) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.SKILLS) {
            SkillsScreen(
                repository = container.skillRepository,
                settingsStore = container.settingsStore,
                onBack = { navController.popBackStack() },
                onOpenSkill = { id -> navController.navigate("${Routes.SKILL_DETAIL}/$id") { launchSingleTop = true } },
            )
        }

        page(
            route = "${Routes.SKILL_DETAIL}/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            SkillDetailScreen(
                skillId = entry.arguments?.getString("id").orEmpty(),
                repository = container.skillRepository,
                settingsStore = container.settingsStore,
                onBack = { navController.popBackStack() },
            )
        }

        // 回答后处理页：规则在流结束后施加、处理结果直接落库，与 BYOK 无关，对所有模型生效。
        page(Routes.POST_PROCESSING) { entry ->
            val vmOwner = remember(entry) {
                runCatching { navController.getBackStackEntry(Routes.SETTINGS) }.getOrElse { entry }
            }
            val vm: SettingsViewModel = viewModel(
                viewModelStoreOwner = vmOwner,
                factory = ViewModelFactories.settings(container),
            )
            PostProcessingScreen(
                viewModel = vm,
                onBack = {
                    if (navController.currentDestination?.route == Routes.POST_PROCESSING) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.LOREBOOKS) {
            LorebookScreen(
                repository = container.lorebookRepository,
                onBack = {
                    if (navController.currentDestination?.route == Routes.LOREBOOKS) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.PERSONALIZATION) {
            val vm: PersonalizationViewModel = viewModel(factory = ViewModelFactories.personalization(container))
            PersonalizationScreen(
                viewModel = vm,
                onBack = {
                    if (navController.currentDestination?.route == Routes.PERSONALIZATION) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.ABOUT) {
            AboutScreen(
                versionName = com.molagpt.app.BuildConfig.VERSION_NAME,
                buildTime = com.molagpt.app.BuildConfig.BUILD_TIME,
                onBack = {
                    if (navController.currentDestination?.route == Routes.ABOUT) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                onOpenSupport = openSupport,
                onGitHubOpened = markGitHubStarSeen,
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.SUPPORT) { backStackEntry ->
            val account by container.authService.account.collectAsStateWithLifecycle()
            val status by container.accountStatusCache.status.collectAsStateWithLifecycle()
            var openingMembership by remember { mutableStateOf(false) }
            val supportScope = rememberCoroutineScope()
            val supportState = backStackEntry.savedStateHandle
            val membershipConfirmed by supportState.getStateFlow("membership_confirmed", false).collectAsStateWithLifecycle()
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                if (supportState.get<Boolean>("membership_pending") == true &&
                    supportState.get<Boolean>("membership_confirmed") != true) {
                    supportState.remove<String>("membership_product")
                    supportState["membership_pending"] = false
                }
            }
            fun requestMembershipLogin(productKey: String?) {
                supportState["membership_product"] = productKey
                supportState["membership_pending"] = true
                supportState["membership_confirmed"] = false
                navController.navigate(Routes.LOGIN) { launchSingleTop = true }
            }
            fun openMembership(productKey: String?) {
                if (!account.loggedIn) {
                    requestMembershipLogin(productKey)
                } else if (!openingMembership) {
                    openingMembership = true
                    supportScope.launch {
                        val session = container.credentialStore.sessionTokens()
                        try {
                            if (session == null) throw MolaAuthExpiredException("请先登录")
                            val url = container.authApi.membershipPortal(session.accessToken, productKey)
                            if (container.credentialStore.sessionTokens()?.generation != session.generation)
                                throw MolaApiException(null, "登录账户已变化，请重试")
                            if (navController.currentBackStackEntry != backStackEntry) return@launch
                            uriHandler.openUri(url)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (expired: MolaAuthExpiredException) {
                            if (navController.currentBackStackEntry != backStackEntry) return@launch
                            val current = container.credentialStore.sessionTokens()
                            if (current != null && current.generation != session?.generation) return@launch
                            session?.let { container.authService.logoutIfCurrent(it.accessToken) }
                            if (container.authService.isLoggedIn) {
                                android.widget.Toast.makeText(appContext, "登录状态已更新，请重试", android.widget.Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            android.widget.Toast.makeText(appContext, expired.message, android.widget.Toast.LENGTH_LONG).show()
                            requestMembershipLogin(productKey)
                        } catch (error: Exception) {
                            val message = (error as? MolaApiException)?.message ?: "无法打开支持页面，请稍后重试"
                            android.widget.Toast.makeText(appContext, message, android.widget.Toast.LENGTH_LONG).show()
                        } finally {
                            openingMembership = false
                        }
                    }
                }
            }
            LaunchedEffect(account.loggedIn, account.username, membershipConfirmed) {
                container.accountStatusCache.ensure(force = true)
                if (account.loggedIn && membershipConfirmed) {
                    val productKey = supportState.remove<String>("membership_product")
                    val generation = supportState.remove<Long>("membership_generation")
                    supportState["membership_pending"] = false
                    supportState["membership_confirmed"] = false
                    if (generation != null && container.credentialStore.sessionTokens()?.generation == generation)
                        openMembership(productKey)
                }
            }
            SupportScreen(
                settingsStore = container.settingsStore,
                loggedIn = account.loggedIn,
                membership = status?.membership,
                statusLoading = container.accountStatusCache.loading.collectAsStateWithLifecycle().value,
                statusError = container.accountStatusCache.error.collectAsStateWithLifecycle().value,
                openingMembership = openingMembership,
                onRefreshMembership = { container.accountStatusCache.ensure(force = true) },
                onOpenMembership = ::openMembership,
                onBack = {
                    if (navController.currentDestination?.route == Routes.SUPPORT) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(Routes.PERSONA_MANAGEMENT) {
            PersonaManagementScreen(
                repository = container.personaRepository,
                avatars = container.personaAvatars,
                onOpenView = { id ->
                    navController.navigate("${Routes.PERSONA_VIEW}/$id") { launchSingleTop = true }
                },
                onOpenEdit = { id ->
                    navController.navigate("${Routes.PERSONA_EDIT}?personaId=$id") { launchSingleTop = true }
                },
                onNewPersona = {
                    navController.navigate(Routes.PERSONA_EDIT) { launchSingleTop = true }
                },
                onBack = {
                    if (navController.currentDestination?.route == Routes.PERSONA_MANAGEMENT) {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.SETTINGS) { launchSingleTop = true }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(
            route = "${Routes.PERSONA_VIEW}/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { backStackEntry ->
            PersonaViewScreen(
                repository = container.personaRepository,
                personaId = backStackEntry.arguments?.getString("id").orEmpty(),
                onBack = { navController.popBackStack() },
                onDuplicate = {
                    val id = backStackEntry.arguments?.getString("id").orEmpty()
                    // 复制后进入编辑页，并把查看页弹出栈：返回直接回列表，符合「复制即编辑」语义。
                    navController.navigate("${Routes.PERSONA_EDIT}?copyFromId=$id") {
                        popUpTo("${Routes.PERSONA_VIEW}/{id}") { inclusive = true }
                        launchSingleTop = true
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        page(
            route = "${Routes.PERSONA_EDIT}?personaId={personaId}&copyFromId={copyFromId}",
            arguments = listOf(
                navArgument("personaId") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("copyFromId") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { backStackEntry ->
            PersonaEditScreen(
                repository = container.personaRepository,
                lorebooks = container.lorebookRepository,
                personaId = backStackEntry.arguments?.getString("personaId"),
                copyFromId = backStackEntry.arguments?.getString("copyFromId"),
                onClose = {
                    if (!navController.popBackStack()) {
                        navController.navigate(Routes.PERSONA_MANAGEMENT) { launchSingleTop = true }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    // 进入前台时检查更新、运营消息与本地 Promo（叠在 NavHost 之上）。
    StartupNoticesHost(
        versionName = com.molagpt.app.BuildConfig.VERSION_NAME,
        settingsStore = container.settingsStore,
        onOpenPersonaManagement = {
            if (navController.currentDestination?.route != Routes.PERSONA_MANAGEMENT) {
                navController.navigate(Routes.PERSONA_MANAGEMENT) { launchSingleTop = true }
            }
        },
        onOpenSupport = openSupport,
    )
    }
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
private fun ChatHost(
    onOpenLogin: () -> Unit,
    onOpenVoiceInput: () -> Unit,
    onOpenSupport: () -> Unit,
    historyScope: HistoryIdentity,
    settings: AppSettings,
    onOpenSettings: () -> Unit,
    onOpenAccountUsage: () -> Unit,
    onOpenByokModelSettings: (providerId: String, modelId: String) -> Unit,
    onOpenByokProvider: (providerId: String) -> Unit,
    onOpenAgentControl: () -> Unit,
    /** 从主页以外（「电脑」页、通知）要打开的电脑对话，消费后清空。 */
    desktopChatRequests: MutableStateFlow<DesktopChatTarget?>,
    onOpenSlidesLibrary: () -> Unit,
    slidesOpenConversationRequests: MutableStateFlow<String?>,
    slidesCreateRequests: MutableStateFlow<Int>,
    onOpenImageWorkbench: () -> Unit,
    onOpenImageTask: (String) -> Unit,
    onOpenPersonaManagement: () -> Unit,
    onOpenByokMemory: () -> Unit,
    onAuthExpired: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val sessionVm: SessionViewModel = viewModel(key = "sessions-$historyScope", factory = ViewModelFactories.session(container))
    val account by container.authService.account.collectAsStateWithLifecycle()
    val desktopLink by container.desktopRemoteService.link.collectAsStateWithLifecycle()
    val onlineDesktopIds by container.desktopRemoteService.onlineMachines.collectAsStateWithLifecycle()
    // 电脑列表由服务保管：上次的结果（含本地缓存）随时可用，侧边栏打开时先显示它，刷新回来原地替换。
    val cachedDesktops by container.desktopRemoteService.desktops.collectAsStateWithLifecycle()
    val desktopInfos = if (account.loggedIn) cachedDesktops.orEmpty() else emptyList()
    // 配对密钥在加密存储里，逐行读太重；随列表刷新在 IO 上算一次。
    var pairedDesktopIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var desktopLoadError by remember { mutableStateOf<String?>(null) }
    var pairingDesktopId by remember { mutableStateOf<String?>(null) }

    // 当前会话需要跨二级页面往返和进程重建恢复。
    var currentSessionId by rememberSaveable { mutableStateOf<String?>(Ids.newSessionId()) }
    // 最近一次尚未发出消息的空白新对话 id：切去历史会话查资料后再点「新对话」时，可恢复未发送草稿。
    var blankSessionId by rememberSaveable { mutableStateOf<String?>(currentSessionId) }
    // 从文稿库新建 PPT 时，保留已有的聊天草稿入口。
    var blankSlidesSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var slidesCreateRequest by remember { mutableIntStateOf(0) }
    val drawerProgress = remember { Animatable(0f) }
    // 主页正在显示的电脑对话；null 即显示本地会话 currentSessionId。
    var desktopTarget by rememberSaveable(stateSaver = DesktopChatTargetSaver) { mutableStateOf<DesktopChatTarget?>(null) }
    // 电脑对话的 ViewModel 放在它自己的存储里：切走就清掉，断开实时连接；跳到设置等二级页再回来时保留。
    val remoteChatHost: RemoteChatHost = viewModel { RemoteChatHost() }
    LaunchedEffect(desktopTarget == null) {
        if (desktopTarget == null) remoteChatHost.clear()
    }
    val desktopRequest by desktopChatRequests.collectAsStateWithLifecycle()
    LaunchedEffect(desktopRequest) {
        val target = desktopRequest ?: return@LaunchedEffect
        desktopChatRequests.value = null
        desktopTarget = target
        drawerOpen = false
    }

    val scope = rememberCoroutineScope()
    val securityContext = androidx.compose.ui.platform.LocalContext.current
    val accountStatus by container.accountStatusCache.status.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (account.loggedIn) container.accountStatusCache.ensure(force = true)
    }
    LaunchedEffect(drawerOpen, historyScope) {
        if (drawerOpen) container.requestCloudCatchUp(historyScope)
    }
    // 抽屉里的删除反馈。ChatHost 没有 Scaffold，所以在根 Box 内自建宿主；
    // 抽屉盖在聊天页之上，Snackbar 必须画在最外层才可见。
    val snackbar = remember { SnackbarHostState() }

    val slidesConversationRequest by slidesOpenConversationRequests.collectAsStateWithLifecycle()
    LaunchedEffect(slidesConversationRequest) {
        val conversation = slidesConversationRequest ?: return@LaunchedEffect
        val previousSessionId = currentSessionId
        val previousDesktopTarget = desktopTarget
        val id = com.molagpt.app.core.storage.SyncMapper.sessionIdOf(conversation)
        var found = container.sessionRepository.get(id) != null
        if (!found) {
            container.syncEngine.syncNow(historyScope)
            found = container.sessionRepository.get(id) != null
        }
        if (!slidesOpenConversationRequests.compareAndSet(conversation, null)) return@LaunchedEffect
        if (container.credentialStore.historyIdentity.value != historyScope ||
            currentSessionId != previousSessionId || desktopTarget != previousDesktopTarget
        ) return@LaunchedEffect
        if (found) {
            currentSessionId = id
            desktopTarget = null
            drawerOpen = false
        } else {
            scope.launch { snackbar.showSnackbar("找不到该演示文稿的原对话") }
        }
    }
    val incomingSlidesCreate by slidesCreateRequests.collectAsStateWithLifecycle()
    LaunchedEffect(incomingSlidesCreate) {
        if (incomingSlidesCreate == 0) return@LaunchedEffect
        val previousSessionId = currentSessionId
        val previousDesktopTarget = desktopTarget
        val reusable = blankSlidesSessionId?.takeIf { container.chatRepository.userMessageCount(it) == 0 }
        if (!slidesCreateRequests.compareAndSet(incomingSlidesCreate, 0)) return@LaunchedEffect
        if (container.credentialStore.historyIdentity.value != historyScope ||
            currentSessionId != previousSessionId || desktopTarget != previousDesktopTarget
        ) return@LaunchedEffect
        val id = reusable ?: Ids.newSessionId()
        drawerOpen = false
        desktopTarget = null
        blankSlidesSessionId = id
        currentSessionId = id
        slidesCreateRequest++
    }

    // 至少成功取到过一次账号电脑列表：首页引导要等它，免得已配对的人先看到一闪。
    var desktopsLoaded by remember { mutableStateOf(false) }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var desktopModels by remember { mutableStateOf<DesktopModelsState?>(null) }
    var desktopModelsJob by remember { mutableStateOf<Job?>(null) }

    // 登录态变化时换成当前账号的缓存列表；未登录则清空。
    LaunchedEffect(account.loggedIn, account.username) {
        desktopLoadError = null
        desktopsLoaded = false
        container.desktopRemoteService.restoreDesktops()
    }

    val accountPairsVersion by container.desktopRemoteService.pairsVersion.collectAsStateWithLifecycle()
    LaunchedEffect(desktopInfos, accountPairsVersion) {
        val service = container.desktopRemoteService
        pairedDesktopIds = withContext(container.dispatchers.io) {
            desktopInfos.mapNotNullTo(HashSet()) { info -> info.machineId.takeIf(service::isPaired) }
        }
    }

    // 侧边栏与首页模型菜单共用同一份远控电脑列表和连接生命周期：
    // 任一面板打开时保持实时连接并随变更刷新；关闭时仅在首次未加载过列表时静默拉一次。
    LaunchedEffect(drawerOpen, modelMenuOpen, account.loggedIn, account.username) {
        if (!account.loggedIn || account.username.isNullOrBlank()) {
            desktopsLoaded = false
            return@LaunchedEffect
        }
        val service = container.desktopRemoteService
        suspend fun refresh(reportError: Boolean) {
            try {
                service.listDesktops()
                desktopLoadError = null
                desktopsLoaded = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (reportError) desktopLoadError = error.message ?: "电脑列表加载失败"
            }
        }
        if (!drawerOpen && !modelMenuOpen) {
            if (!desktopsLoaded) refresh(reportError = false)
            return@LaunchedEffect
        }
        service.acquire()
        try {
            refresh(reportError = drawerOpen)
            service.listChanged.debounce(400).collect { refresh(reportError = drawerOpen) }
        } finally {
            service.release()
        }
    }

    // 配对码配对的电脑：与登录无关，和账号电脑并列出现在侧边栏与模型菜单里。
    val anonService = container.anonRemoteService
    val anonOnlineIds by anonService.onlineMachines.collectAsStateWithLifecycle()
    var anonInfos by remember { mutableStateOf<List<DesktopInfo>>(emptyList()) }
    LaunchedEffect(Unit) {
        suspend fun refresh() {
            try {
                anonInfos = anonService.directoryInfos()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
            }
        }
        refresh()
        anonService.listChanged.debounce(400).collect { refresh() }
    }

    val desktopSidebarSessions = remember(desktopInfos, pairedDesktopIds, onlineDesktopIds, desktopLink, pairingDesktopId, anonInfos, anonOnlineIds) {
        val anonRows = anonInfos.flatMap { info ->
            info.conversations.map { conversation ->
                DesktopSidebarConversation(
                    machineId = info.machineId,
                    machineName = info.machineName,
                    conversation = conversation,
                    online = info.machineId in anonOnlineIds,
                    paired = true,
                )
            }
        }
        withoutAnonDuplicates(desktopInfos, pairedDesktopIds, anonInfos).flatMap { info ->
            val online = if (desktopLink == DesktopLinkState.Connected) {
                info.machineId in onlineDesktopIds
            } else {
                info.online
            }
            info.conversations.map { conversation ->
                DesktopSidebarConversation(
                    machineId = info.machineId,
                    machineName = info.machineName,
                    conversation = conversation,
                    online = online,
                    paired = info.machineId in pairedDesktopIds,
                    pairing = info.machineId == pairingDesktopId,
                )
            }
        } + anonRows
    }

    LaunchedEffect(desktopSidebarSessions) {
        sessionVm.sessionItems.setDesktopSessions(desktopSidebarSessions)
    }

    // 侧边栏或模型菜单打开期间连上配对码电脑，在线状态才准。
    val anonWanted = drawerOpen || modelMenuOpen
    DisposableEffect(anonWanted) {
        if (anonWanted) anonService.acquire()
        onDispose { if (anonWanted) anonService.release() }
    }
    val desktopTargets = remember(desktopInfos, pairedDesktopIds, onlineDesktopIds, desktopLink, anonInfos, anonOnlineIds) {
        withoutAnonDuplicates(desktopInfos, pairedDesktopIds, anonInfos).map { info ->
            DesktopRunTarget(
                machineId = info.machineId,
                name = info.machineName,
                online = if (desktopLink == DesktopLinkState.Connected) info.machineId in onlineDesktopIds else info.online,
                paired = info.machineId in pairedDesktopIds,
            )
        } + anonInfos.map { info ->
            DesktopRunTarget(info.machineId, info.machineName, online = info.machineId in anonOnlineIds, paired = true)
        }
    }

    /** 打开新对话：优先恢复尚未发送过用户消息的草稿。 */
    val openNewChat = {
        drawerOpen = false
        desktopTarget = null
        val previousSessionId = currentSessionId
        scope.launch {
            val reusable = blankSessionId?.takeIf { id ->
                container.sessionDraftStore.hasDraft(id) && container.chatRepository.userMessageCount(id) == 0
            }
            if (currentSessionId != previousSessionId || desktopTarget != null) return@launch
            if (reusable != null) {
                currentSessionId = reusable
            } else {
                val fresh = Ids.newSessionId()
                blankSessionId = fresh
                currentSessionId = fresh
            }
        }
        Unit
    }

    /** 用指定模型新建本机对话。 */
    fun newChatWithModel(modelId: String, providerId: String?, kind: ProviderKind, personaId: String?) {
        scope.launch {
            // 跨阵营会新建会话，也必须与空白会话直接切换一样更新下次启动默认值。
            if (kind == ProviderKind.MOLAGPT && !historyScope.canReadOfficial) {
                if (!historyScope.resetPending) {
                    container.credentialStore.jwt?.let { container.authService.logoutIfCurrent(it) }
                    snackbar.showSnackbar("登录状态已失效，请重新登录")
                }
                return@launch
            }
            runCatching {
                container.settingsStore.setDefaultModelSelection(modelId, kind, providerId)
            }
            val conversation = container.sessionRepository.create(
                title = SessionRepository.DEFAULT_TITLE,
                model = modelId,
                providerId = providerId,
                providerKind = kind,
                personaId = personaId,
                scope = historyScope,
            )
            currentSessionId = conversation.sessionId
            desktopTarget = null
        }
    }

    /** 点开一台电脑：没配对先用账号配对，再取它的模型。 */
    fun openDesktopModels(machineId: String) {
        desktopModelsJob?.cancel()
        val anon = machineId in anonService.pairedDeviceIds()
        val service: RemoteDesktopChannel = if (anon) anonService else container.desktopRemoteService
        // 取过就先显示上次的模型，后台刷新；只有第一次才显示读取中。
        val cached = service.cachedModelGroups(machineId)
        desktopModels = DesktopModelsState(machineId, loading = cached == null, groups = cached.orEmpty())
        desktopModelsJob = scope.launch {
            desktopModels = try {
                if (!anon && machineId !in pairedDesktopIds) {
                    container.desktopRemoteService.pairWithAccount(
                        machineId = machineId,
                        deviceName = container.remoteDeviceName,
                        deviceId = container.remoteDeviceId,
                    )
                    pairedDesktopIds = pairedDesktopIds + machineId
                }
                DesktopModelsState(machineId, groups = service.modelGroups(machineId))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 刷新失败但有上次的结果：继续显示它，不打断选择。
                if (cached != null) {
                    DesktopModelsState(machineId, groups = cached)
                } else {
                    DesktopModelsState(machineId, error = error.message ?: "无法读取电脑上的模型")
                }
            }
        }
    }

    fun openDesktopFromDrawer(row: DesktopSidebarConversation) {
        if (pairingDesktopId != null) return
        if (!row.paired && !row.online) {
            scope.launch { snackbar.showSnackbar("电脑离线，无法配对") }
            return
        }
        if (!row.paired) pairingDesktopId = row.machineId
        scope.launch {
            try {
                if (!row.paired) {
                    try {
                        container.desktopRemoteService.pairWithAccount(
                            machineId = row.machineId,
                            deviceName = container.remoteDeviceName,
                            deviceId = container.remoteDeviceId,
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        snackbar.showSnackbar(error.message ?: "配对失败")
                        return@launch
                    }
                    pairedDesktopIds = pairedDesktopIds + row.machineId
                }
                if (!drawerOpen) return@launch
                drawerOpen = false
                desktopTarget = DesktopChatTarget(row.machineId, row.conversation.id, row.machineName)
            } finally {
                if (!row.paired) pairingDesktopId = null
            }
        }
    }

    LaunchedEffect(drawerOpen) {
        val target = if (drawerOpen) 1f else 0f
        // 抽屉点按开合与返回手势共用同一动画曲线，保持触发方式之间的手感一致。
        drawerProgress.animateTo(
            targetValue = target,
            animationSpec = MolaMotion.standardDecelerate(durationMillis = 300),
        )
    }

    // 通知点击/深链：打开指定会话（消费后清空请求）。
    val pendingOpen by container.pendingOpenSessionId.collectAsStateWithLifecycle()
    LaunchedEffect(pendingOpen) {
        val target = pendingOpen
        if (!target.isNullOrBlank()) {
            val allowed = container.sessionRepository.get(target) != null
            container.pendingOpenSessionId.value = null
            if (!allowed) return@LaunchedEffect
            currentSessionId = target
            desktopTarget = null
            drawerOpen = false
        }
    }

    // 维护「当前可见会话」给完成通知做抑制；离开聊天页时清空。
    DisposableEffect(currentSessionId, desktopTarget == null) {
        container.setForegroundSession(currentSessionId.takeIf { desktopTarget == null })
        onDispose { container.setForegroundSession(null) }
    }

    // 抽屉返回手势：系统进度映射为 drawerProgress，关闭和回弹都由同一状态驱动。
    // PredictiveBackHandler 需要稳定存在，是否启用由 enabled 控制。
    PredictiveBackHandler(enabled = drawerOpen) { progress ->
        try {
            progress.collect { backEvent ->
                val eased = MolaMotion.StandardDecelerate.transform(backEvent.progress.coerceIn(0f, 1f))
                drawerProgress.snapTo(1f - eased)
            }
            drawerOpen = false
        } catch (e: CancellationException) {
            // 回弹不能跟随手势协程一起取消。
            scope.launch {
                drawerProgress.animateTo(
                    targetValue = if (drawerOpen) 1f else 0f,
                    animationSpec = MolaMotion.standardDecelerate(durationMillis = 260),
                )
            }
            throw e
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 内容：电脑对话或本地聊天页，同在主页上，共用侧边栏。
        val selectedSessionId = currentSessionId
        val shownDesktop = desktopTarget
        if (shownDesktop != null) {
            key(shownDesktop.key) {
                val owner = remember(shownDesktop.key) { remoteChatHost.ownerFor(shownDesktop.key) }
                val remoteVm: RemoteConversationViewModel = viewModel(
                    viewModelStoreOwner = owner,
                    key = shownDesktop.key,
                    factory = ViewModelFactories.remoteConversation(
                        container,
                        shownDesktop.machineId,
                        shownDesktop.conversationId,
                        providerId = shownDesktop.providerId,
                        modelId = shownDesktop.modelId,
                        // 草稿在电脑上建成后记下对话 id：侧边栏能高亮它，进程重建后也按正式对话打开。
                        onSent = { id ->
                            val current = desktopTarget
                            if (current?.key == shownDesktop.key && current.conversationId == null) {
                                desktopTarget = current.copy(conversationId = id)
                            }
                        },
                    ),
                )
                RemoteConversationScreen(
                    vm = remoteVm,
                    machineName = shownDesktop.machineName.ifBlank { "电脑" },
                    enterToSend = settings.enterToSend,
                    onVisible = { visible ->
                        container.foregroundDesktopConversation.value =
                            if (visible) "${shownDesktop.machineId}/${remoteVm.state.value.conversationId}" else null
                    },
                    onOpenDrawer = { drawerOpen = true },
                    onNewConversation = { providerId, modelId ->
                        desktopTarget = shownDesktop.copy(
                            conversationId = null,
                            providerId = providerId,
                            modelId = modelId,
                            draftKey = Ids.newSessionId(),
                        )
                    },
                    onOpenSettings = onOpenSettings,
                    drawerOpen = drawerOpen,
                    // 还没发出首条消息的新对话：模型菜单与首页同一份，可以退回手机上的模型或换一台电脑。
                    draftModelMenu = if (shownDesktop.conversationId == null) {
                        { close ->
                            DesktopDraftModelMenu(
                                container = container,
                                shownDesktop = shownDesktop,
                                remoteVm = remoteVm,
                                localSessionId = currentSessionId,
                                settings = settings,
                                desktopTargets = desktopTargets,
                                desktopModels = { desktopModels },
                                onVisible = { modelMenuOpen = it },
                                onOpenDesktopModels = ::openDesktopModels,
                                onPickOtherDesktop = { target, providerId, modelId ->
                                    close()
                                    desktopTarget = DesktopChatTarget(
                                        machineId = target.machineId,
                                        conversationId = null,
                                        machineName = target.name,
                                        providerId = providerId,
                                        modelId = modelId,
                                        draftKey = Ids.newSessionId(),
                                    )
                                },
                                onBackToPhone = { sessionId ->
                                    close()
                                    currentSessionId = sessionId
                                    desktopTarget = null
                                },
                                onNewChatWithModel = { model ->
                                    close()
                                    newChatWithModel(model.id, model.providerId, model.providerKind, null)
                                },
                                onOpenProvider = { providerId ->
                                    close()
                                    onOpenByokProvider(providerId)
                                },
                                onAuthExpired = {
                                    close()
                                    onAuthExpired()
                                },
                                onClose = close,
                            )
                        }
                    } else {
                        null
                    },
                    // 侧边栏推入时，与聊天页一样保留轻微右移视差。
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationX = size.width * 0.25f * drawerProgress.value },
                )
            }
        } else if (selectedSessionId == null) {
            androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            key(selectedSessionId) {
                val chatVm: com.molagpt.app.feature.chat.ChatViewModel =
                    viewModel(
                        key = "chat-$historyScope-$selectedSessionId",
                        factory = ViewModelFactories.chat(
                            container = container,
                            sessionId = selectedSessionId,
                            settings = settings,
                        ),
                    )
                ChatScreen(
                    viewModel = chatVm,
                    questionService = container.molaGptChatService,
                    voice = com.molagpt.app.feature.chat.rememberVoiceInput(
                        chatVm, container.voiceStandby, container.credentialStore, container.settingsStore,
                        container.settingsFlow, container.accountStatusCache, onOpenVoiceInput, onOpenSupport, onOpenLogin,
                    ),
                    securityStatus = accountStatus?.securityStatus,
                    onOpenAccountSecurity = {
                        scope.launch { openAccountSecurity(container, securityContext, onAuthExpired) }
                    },
                    onOpenAccountUsage = onOpenAccountUsage,
                    enterToSend = settings.enterToSend,
                    htmlAsCard = settings.htmlAsCard,
                    showAgentControlShortcut = settings.showAgentControlShortcut,
                    showImageWorkbenchShortcut = settings.showImageWorkbenchShortcut,
                    onOpenDrawer = { drawerOpen = true },
                    onOpenSettings = onOpenSettings,
                    onOpenByokModelSettings = onOpenByokModelSettings,
                    onOpenByokProvider = onOpenByokProvider,
                    onOpenPersonaManagement = onOpenPersonaManagement,
                    onOpenByokMemory = onOpenByokMemory,
                    onAuthExpired = onAuthExpired,
                    onOpenAgentControl = onOpenAgentControl,
                    onOpenImageWorkbench = onOpenImageWorkbench,
                    onNewChatWithModel = ::newChatWithModel,
                    onNewChat = openNewChat,
                    onOpenSlidesLibrary = onOpenSlidesLibrary,
                    slidesCreateRequest = slidesCreateRequest,
                    onSlidesCreateRequestHandled = { slidesCreateRequest = 0 },
                    onOpenSlidesConversation = { conversation ->
                        scope.launch {
                            val id = com.molagpt.app.core.storage.SyncMapper.sessionIdOf(conversation)
                            if (container.sessionRepository.get(id) == null) container.syncEngine.syncNow(historyScope)
                            if (container.credentialStore.historyIdentity.value == historyScope) {
                                if (container.sessionRepository.get(id) != null) {
                                    currentSessionId = id
                                    desktopTarget = null
                                } else snackbar.showSnackbar("找不到该演示文稿的原对话")
                            }
                        }
                    },
                    drawerOpen = drawerOpen,
                    desktopTargets = desktopTargets,
                    desktopModels = { desktopModels },
                    onModelMenuVisible = { modelMenuOpen = it },
                    onOpenDesktopModels = ::openDesktopModels,
                    onPickDesktopModel = { target, providerId, modelId ->
                        desktopTarget = DesktopChatTarget(
                            machineId = target.machineId,
                            conversationId = null,
                            machineName = target.name,
                            providerId = providerId,
                            modelId = modelId,
                            draftKey = Ids.newSessionId(),
                        )
                    },
                    showDesktopHint = account.loggedIn && desktopsLoaded &&
                        pairedDesktopIds.isEmpty() && anonInfos.isEmpty() && !settings.desktopHintDismissed,
                    onDismissDesktopHint = {
                        scope.launch { container.settingsStore.setDesktopHintDismissed(true) }
                    },
                    // 侧边栏推入时，聊天页保留轻微右移视差。
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationX = size.width * 0.25f * drawerProgress.value },
                )
            }
        }

        // 侧边栏常驻 composition 树，通过位移和透明度控制可见性，避免打开时重建列表。
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 16.dp,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val progress = drawerProgress.value
                    translationX = (-size.width * (1f - progress)).coerceAtMost(0f)
                    alpha = if (progress < 0.01f) 0f else 1f
                },
        ) {
            val personaLabels by sessionVm.personaLabels.collectAsStateWithLifecycle()
            val awaitingSessions by container.awaitingSessions.collectAsStateWithLifecycle(emptySet())
            val memorySyncEnabled by remember {
                container.settingsStore.settings.map { it.tracksEnabled && it.cloudSyncEnabled }
            }.collectAsStateWithLifecycle(false)
            SessionDrawer(
                deletesMemories = account.loggedIn && memorySyncEnabled,
                sessions = sessionVm.sessionItems,
                personaLabels = personaLabels,
                awaitingSessionIds = awaitingSessions,
                currentSessionId = currentSessionId.takeIf { desktopTarget == null },
                currentDesktopKey = desktopTarget?.let { target -> target.conversationId?.let { "${target.machineId}/$it" } },
                drawerOpen = drawerOpen,
                onNewChat = openNewChat,
                onSelect = { id ->
                    scope.launch {
                        if (container.sessionRepository.get(id) != null && container.credentialStore.historyIdentity.value == historyScope) {
                            currentSessionId = id
                            desktopTarget = null
                            drawerOpen = false
                        }
                    }
                },
                // 抽屉保持打开：从工作台返回时还在原处。
                onOpenImageTask = onOpenImageTask,
                onOpenDesktopConversation = ::openDesktopFromDrawer,
                desktopLoadError = desktopLoadError,
                desktopLoginRequired = !account.loggedIn,
                desktopPairingInProgress = pairingDesktopId != null,
                onOpenSlidesLibrary = {
                    drawerOpen = false
                    onOpenSlidesLibrary()
                },
                onDeleteMany = { ids, nextSessionId ->
                    scope.launch {
                        val expected = container.credentialStore.historyIdentity.value
                        ids.forEach { id ->
                            runCatching { container.backgroundStreamManager.stopAndDiscardSession(id, expected) }
                        }
                        val deleted = sessionVm.deleteAll(ids)
                        container.sessionDraftStore.clearAll(deleted)
                        if (currentSessionId in ids) {
                            val next = nextSessionId ?: Ids.newSessionId().also { blankSessionId = it }
                            currentSessionId = next
                        }
                        deleted.forEach { container.syncEngine.schedulePush(it) }
                        container.imageTaskManager.onConversationsDeleted()
                        snackbar.showSnackbar("已删除 ${deleted.size} 个对话")
                    }
                },
                onRequestAllIds = { sessionVm.allVisibleSessionIds(sessionVm.sessionItems.filter.value) },
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars),
        )
    }
}

/** 设置页「电脑」一行的状态。 */
/** 账号列表里同名、未配对的电脑已用配对码配对过：只留配对码那一台。 */
private fun withoutAnonDuplicates(account: List<DesktopInfo>, paired: Set<String>, anon: List<DesktopInfo>): List<DesktopInfo> {
    if (anon.isEmpty()) return account
    val anonNames = anon.mapTo(HashSet()) { it.machineName }
    return account.filter { it.machineId in paired || it.machineName !in anonNames }
}

/** 配对码电脑的在线状态要连上才知道，这里只计数。 */
private fun desktopStatusText(desktops: List<DesktopInfo>, anonPaired: Int): String {
    val online = desktops.count { it.online }
    return when {
        online > 0 -> "$online 台电脑在线"
        anonPaired > 0 -> "已配对 ${desktops.size + anonPaired} 台电脑"
        desktops.isEmpty() -> "尚未连接电脑"
        else -> "电脑离线"
    }
}

/**
 * 主页上显示的电脑对话。[conversationId] 为 null 是在电脑上起草的新对话，[draftKey] 区分每一次起草。
 * 草稿发出首条消息后会补上 [conversationId]；[key] 对草稿始终取 [draftKey]，补上后仍是同一个 ViewModel。
 */
internal data class DesktopChatTarget(
    val machineId: String,
    val conversationId: String?,
    val machineName: String,
    val providerId: String? = null,
    val modelId: String? = null,
    val draftKey: String = "",
) {
    val key: String get() = if (draftKey.isNotEmpty()) "$machineId/draft:$draftKey" else "$machineId/$conversationId"
}

private val DesktopChatTargetSaver = Saver<DesktopChatTarget?, ArrayList<String>>(
    save = { target ->
        target?.let {
            arrayListOf(it.machineId, it.conversationId.orEmpty(), it.machineName, it.providerId.orEmpty(), it.modelId.orEmpty(), it.draftKey)
        }
    },
    restore = { saved ->
        DesktopChatTarget(
            machineId = saved[0],
            conversationId = saved[1].ifEmpty { null },
            machineName = saved[2],
            providerId = saved[3].ifEmpty { null },
            modelId = saved[4].ifEmpty { null },
            draftKey = saved[5],
        )
    },
)

/**
 * 主页上电脑对话的 ViewModel 容器。电脑对话的 ViewModel 持有实时连接，不能像本地会话那样一直留在主页的存储里；
 * 放进这里的独立存储，换到别的对话就整个清掉。容器本身随主页存活，跳到二级页再回来、旋转屏幕都保留。
 */
internal class RemoteChatHost : ViewModel() {
    private var key: String? = null
    private var store: ViewModelStore? = null

    fun ownerFor(key: String): ViewModelStoreOwner {
        if (this.key != key) {
            store?.clear()
            store = ViewModelStore()
            this.key = key
        }
        val current = store!!
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = current
        }
    }

    fun clear() {
        store?.clear()
        store = null
        key = null
    }

    override fun onCleared() = clear()
}

/**
 * 电脑上还没发出首条消息的新对话，它的模型菜单。内容与首页模型菜单相同，打开时停在这台电脑的模型页；
 * 返回上一级可改选别的电脑，或手机上的模型——当前本机会话还是空白的就直接切过去，否则用那个模型新建本机对话。
 */
@Composable
private fun DesktopDraftModelMenu(
    container: AppContainer,
    shownDesktop: DesktopChatTarget,
    remoteVm: RemoteConversationViewModel,
    localSessionId: String?,
    settings: AppSettings,
    desktopTargets: List<DesktopRunTarget>,
    desktopModels: () -> DesktopModelsState?,
    onVisible: (Boolean) -> Unit,
    onOpenDesktopModels: (machineId: String) -> Unit,
    onPickOtherDesktop: (target: DesktopRunTarget, providerId: String, modelId: String) -> Unit,
    onBackToPhone: (sessionId: String) -> Unit,
    onNewChatWithModel: (ProviderModel) -> Unit,
    onOpenProvider: (providerId: String) -> Unit,
    onAuthExpired: () -> Unit,
    onClose: () -> Unit,
) {
    val sessionId = remember { localSessionId ?: Ids.newSessionId() }
    val localVm: ChatViewModel = viewModel(
        key = "chat-${container.credentialStore.historyIdentity.value}-$sessionId",
        factory = ViewModelFactories.chat(container = container, sessionId = sessionId, settings = settings),
    )
    val localState by localVm.uiState.collectAsStateWithLifecycle()
    val remoteSettings = remoteVm.state.collectAsStateWithLifecycle().value.settings
    var page by remember { mutableStateOf<String?>(shownDesktop.machineId) }
    // 菜单内容只在打开期间组合：进来即取这台电脑的模型，宿主同时保持连接、刷新电脑列表。
    DisposableEffect(Unit) {
        onVisible(true)
        onOpenDesktopModels(shownDesktop.machineId)
        onDispose { onVisible(false) }
    }
    // 电脑列表还没取到时补上这台，菜单仍能停在它的模型页。
    val targets = remember(desktopTargets, shownDesktop.machineId) {
        if (desktopTargets.any { it.machineId == shownDesktop.machineId }) {
            desktopTargets
        } else {
            listOf(DesktopRunTarget(shownDesktop.machineId, shownDesktop.machineName, online = true, paired = true)) + desktopTargets
        }
    }
    ModelMenuContent(
        state = localState,
        desktopPage = page,
        onDesktopPageChange = { page = it },
        desktopTargets = targets,
        desktopModels = desktopModels,
        onOpenDesktopModels = onOpenDesktopModels,
        onPickDesktopModel = { target, group, model ->
            if (target.machineId == shownDesktop.machineId) {
                onClose()
                remoteVm.selectModel(group, model)
            } else {
                onPickOtherDesktop(target, group.providerId, model.id)
            }
        },
        onPickModel = { model ->
            val blank = localState.messages.isEmpty() &&
                localState.pendingAttachments.isEmpty() &&
                !localState.isLoadingHistory
            when {
                model.loginRequired -> onAuthExpired()
                blank -> {
                    localVm.selectModel(model.id, model.providerId)
                    onBackToPhone(sessionId)
                }
                else -> onNewChatWithModel(model)
            }
        },
        onRefreshModels = {
            if (localState.isMolaModelConfigLoaded) localVm.refreshModels() else localVm.ensureMolaModelsLoaded()
        },
        onOpenProvider = onOpenProvider,
        showSelection = false,
        isDesktopModelSelected = { machineId, providerId, modelId ->
            machineId == shownDesktop.machineId &&
                remoteSettings?.providerId == providerId &&
                remoteSettings.modelId == modelId
        },
    )
}

private suspend fun openAccountSecurity(
    container: com.molagpt.app.di.AppContainer,
    context: android.content.Context,
    onAuthExpired: () -> Unit,
) {
    try {
        val session = container.credentialStore.sessionTokens()
            ?: throw MolaAuthExpiredException("请重新登录后查看账户安全。")
        val url = container.authApi.accountSecurityLink(session.accessToken)
        if (container.credentialStore.sessionTokens()?.generation != session.generation) {
            android.widget.Toast.makeText(context, "登录账户已变化，请重试。", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        openAccountSecurityTab(context, url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: MolaAuthExpiredException) {
        onAuthExpired()
    } catch (error: Exception) {
        android.widget.Toast.makeText(context, "暂时无法打开账户安全，请稍后重试。", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** 打开 Web 资料库页。链接只在点击时申请；申请期间换了账号就丢弃旧链接。 */
private suspend fun openLibrary(
    container: com.molagpt.app.di.AppContainer,
    context: android.content.Context,
    onAuthExpired: () -> Unit,
) {
    try {
        val session = container.credentialStore.sessionTokens()
            ?: throw MolaAuthExpiredException("请重新登录后打开资料库。")
        val url = container.authApi.libraryLink(session.accessToken)
        if (container.credentialStore.sessionTokens()?.generation != session.generation) {
            android.widget.Toast.makeText(context, "登录账户已变化，请重试。", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        openAccountSecurityTab(context, url)
    } catch (error: CancellationException) {
        throw error
    } catch (_: MolaAuthExpiredException) {
        onAuthExpired()
    } catch (_: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "没有可用的浏览器，请安装或启用浏览器后重试。", android.widget.Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "暂时无法打开资料库，请稍后重试。", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/**
 * 打开 Web API 密钥管理。密钥管理要求完整登录会话，交接票据由服务端签发；
 * 后端尚未部署交接端点时回退到裸页面——网页自己会引导登录，不算失败。
 */
private suspend fun openApiKeys(
    container: com.molagpt.app.di.AppContainer,
    context: android.content.Context,
    onAuthExpired: () -> Unit,
) {
    val session = container.credentialStore.sessionTokens()
    if (session == null) {
        onAuthExpired()
        return
    }
    val url = try {
        val link = container.authApi.apiKeysLink(session.accessToken)
        if (container.credentialStore.sessionTokens()?.generation != session.generation) {
            android.widget.Toast.makeText(context, "登录账户已变化，请重试。", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        link
    } catch (error: CancellationException) {
        throw error
    } catch (_: MolaAuthExpiredException) {
        onAuthExpired()
        return
    } catch (_: Exception) {
        "https://chatgpt.wljay.cn/v2/account/api-keys/"
    }
    openAccountSecurityTab(context, url)
}
