package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.feature.chat.questions.RemoteUserQuestionCard

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.EnabledTools
import com.molagpt.app.core.model.DesktopConversation
import com.molagpt.app.core.model.RemoteApproval
import com.molagpt.app.core.render.remoteAgentIcon
import com.molagpt.app.core.model.RemoteApprovalDecision
import com.molagpt.app.core.model.RemoteAttachmentRules
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.feature.chat.ComposerBottomEdge
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.MolaScaffold
import com.molagpt.app.core.render.MolaTopBar
import com.molagpt.app.core.render.molaGlass
import com.molagpt.app.core.render.StatusModel
import com.molagpt.app.core.render.StatusPill
import com.molagpt.app.feature.chat.Composer
import com.molagpt.app.feature.chat.ComposerDraft
import com.molagpt.app.feature.chat.VoiceInputController
import com.molagpt.app.feature.chat.VoiceInputHost
import com.molagpt.app.feature.chat.VoiceTarget
import com.molagpt.app.feature.chat.rememberVoiceHold
import com.molagpt.app.core.model.Persona
import com.molagpt.app.feature.chat.ModelPickerMessage
import com.molagpt.app.feature.chat.ModelPickerPanel
import com.molagpt.app.feature.chat.persona.PersonaPickerSheet
import com.molagpt.app.feature.chat.persona.PersonaWelcome
import com.molagpt.app.feature.chat.remoteModelItems
import com.molagpt.app.feature.chat.remoteInitialIndex
import com.molagpt.app.feature.chat.ReadOnlyMessageList
import com.molagpt.app.feature.chat.FileCardActions
import com.molagpt.app.feature.chat.LocalFileCardActions
import com.molagpt.app.feature.chat.LocalSubagentLinks
import com.molagpt.app.feature.chat.SubagentLinks
import com.molagpt.app.feature.chat.topBarOverlap
import com.molagpt.app.feature.file.CameraCapture
import com.molagpt.app.feature.file.ImagePreviewHost
import com.molagpt.app.feature.file.LocalImagePreviewUrl
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 匿名远控的中继订阅没有服务端续期通知；前台会话按此间隔静默重取，恢复被电脑侧重连清掉的订阅。 */
private const val SUBSCRIPTION_RENEW_INTERVAL_MS = 30_000L

/**
 * 一个电脑上的对话。和本地对话一样显示在主页上（不是二级页）：左上角打开会话侧边栏，
 * 顶栏是标题和模型选择，底部是同一个输入区；模型、网络访问、推理都按电脑上这个对话的设置显示，改动交给电脑执行。
 * 阵营徽章里带一枚电脑图标，和本地对话区分开。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteConversationScreen(
    vm: RemoteConversationViewModel,
    voiceInput: @Composable (VoiceInputHost) -> VoiceInputController,
    draftAgentName: String?,
    directory: List<DesktopConversation>,
    browserState: androidx.compose.runtime.saveable.SaveableStateHolder,
    browserKey: String,
    initialProject: String?,
    machineName: String,
    enterToSend: Boolean,
    onVisible: (Boolean) -> Unit,
    onOpenDrawer: () -> Unit,
    /** 在同一台电脑上起草新对话，沿用当前模型。 */
    onNewConversation: (providerId: String?, modelId: String?, projectId: String?) -> Unit,
    /** 打开同一台电脑上的另一个对话：接续终端会话后跳到它。 */
    onOpenConversation: (conversationId: String) -> Unit,
    onOpenSettings: () -> Unit,
    /** 侧边栏打开时，返回键交给侧边栏。 */
    drawerOpen: Boolean = false,
    /**
     * 新对话发出首条消息前的模型菜单内容，与首页模型菜单是同一份：停在这台电脑的模型页，
     * 返回上一级就能改选手机上的模型或别的电脑。为 null 时只列这台电脑的模型。
     */
    draftModelMenu: (@Composable (close: () -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, vm) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.refreshSubscription()
            while (true) {
                delay(SUBSCRIPTION_RENEW_INTERVAL_MS)
                vm.refreshSubscription()
            }
        }
    }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var personaSheetOpen by remember { mutableStateOf(false) }
    val composerState = rememberSaveableStateHolder()
    var restoreDraft by remember(state.conversationId) { mutableStateOf<ComposerDraft?>(null) }
    fun restore(text: String) { restoreDraft = ComposerDraft(text, System.nanoTime()) }
    fun sendInput(text: String, queue: Boolean) {
        restoreDraft = null
        vm.send(text, queue, onFailed = ::restore)
    }
    val voiceHost = remember(vm, state.conversationId) {
        object : VoiceInputHost {
            override fun voiceTarget(generation: Long): VoiceTarget {
                val current = vm.state.value
                val model = current.settings
                return VoiceTarget(
                    session = current.conversationId, generation = generation, editRevision = null,
                    draftRevision = restoreDraft?.revision ?: 0L, model = model?.modelId,
                    provider = model?.providerId, kind = null,
                    projectId = current.draft?.project?.id ?: current.projectId,
                    personaId = current.draft?.personaId,
                    plain = current.live && model != null && !current.busy && !current.sending &&
                        !current.opening && !current.configuring && !current.settingApprovalMode &&
                        current.pendingQuestion == null && current.approvals.isEmpty() &&
                        current.pendingAttachments.isEmpty() && current.changingInput == null,
                )
            }

            override fun commitVoiceTranscript(
                start: VoiceTarget, text: String, auto: Boolean, append: (String) -> Unit,
            ): Boolean {
                val current = voiceTarget(start.generation)
                if (!start.sameDraft(current) || text.isBlank()) return false
                if (auto && start.canAutoSend(current)) {
                    sendInput(text, false)
                    return vm.state.value.sending
                }
                append(text)
                return false
            }
        }
    }
    val voice = voiceInput(voiceHost)
    val hold = rememberVoiceHold(voice)
    var tasksExpanded by remember(state.conversationId) { mutableStateOf(false) }
    val agentOpen = state.agentPage != null
    val pageProgress = remember { Animatable(if (agentOpen) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var retainedAgentPage by remember { mutableStateOf(state.agentPage) }
    SideEffect { state.agentPage?.let { retainedAgentPage = it } }
    LaunchedEffect(agentOpen) {
        if (agentOpen) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
        pageProgress.animateTo(if (agentOpen) 1f else 0f, MolaMotion.standardDecelerate())
        if (!agentOpen) retainedAgentPage = null
    }
    val settings = state.settings
    // 仅预显名称和图标，审批与模型参数仍以新草稿为准。
    val preview = directory.firstOrNull { it.id == state.conversationId }
    val history = preview?.takeIf { state.draft == null && !state.live && state.cachedAtMs == null }
    val agentName = settings?.takeIf { it.isAgent }?.provider
        ?: history?.providerLabel?.takeIf { remoteAgentIcon(it) != null }
        ?: draftAgentName?.takeIf { state.draft != null && settings == null }
    val agentDraft = state.draft != null && agentName != null && state.messages.isEmpty()
    // null 浏览项目，空字符串明确表示无项目。恢复草稿时必须等电脑确认目录。
    var destination by rememberSaveable(agentName) {
        mutableStateOf(initialProject?.takeIf { agentName == draftAgentName })
    }
    val browsing = agentDraft && destination == null
    val writing = agentDraft && destination != null
    val readyDirectory = state.live && !state.opening && state.draft?.loadingProjects == false
    val awaitingProject = writing && destination != state.draft?.project?.id.orEmpty()
    fun writeIn(id: String?) {
        voice.resetInput()
        vm.selectProject(id)
        destination = id.orEmpty()
    }
    LaunchedEffect(awaitingProject, readyDirectory, destination) {
        val id = destination?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        if (awaitingProject && readyDirectory) {
            if (state.draft?.projects?.any { it.id == id } == true) vm.selectProject(id)
            else destination = null
        }
    }
    var discardAttachments by remember { mutableStateOf(false) }
    fun leaveDraft() {
        voice.resetInput()
        if (state.pendingAttachments.isNotEmpty()) discardAttachments = true
        else {
            destination = null
            vm.selectProject(null)
        }
    }
    if (discardAttachments) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { discardAttachments = false },
            title = { Text("移除草稿附件？") },
            text = { Text("返回项目列表后，重新发送需要再次添加附件。") },
            confirmButton = { TextButton(onClick = {
                state.pendingAttachments.forEach { vm.removeAttachment(it.id) }
                discardAttachments = false
                destination = null
                vm.selectProject(null)
            }) { Text("移除并返回") } },
            dismissButton = { TextButton(onClick = { discardAttachments = false }) { Text("取消") } },
        )
    }
    val homeModelMenu = draftModelMenu?.takeIf { state.messages.isEmpty() }
    // 对话开始后不能换 Agent，它内部的模型在输入区选。
    val canPickModel = homeModelMenu != null || (settings != null && !settings.isAgent)
    val approvals = state.approvals.filter { it.isAgent }
    var selectedApproval by remember(state.conversationId) { mutableStateOf<String?>(null) }
    val agentApproval = approvals.firstOrNull { it.requestId == selectedApproval } ?: approvals.firstOrNull()
    var inspected by remember(state.conversationId) { mutableStateOf<String?>(null) }
    val openTask: (String) -> Unit = { id ->
        val conversation = (state.agents.firstOrNull { it.id == id } ?: state.dispatchRows.firstOrNull { it.id == id }
            ?: state.dispatchRefs[id])?.conversationId
        if (conversation != null) onOpenConversation(conversation) else vm.openAgent(id)
    }
    val hasTasks = state.tasksSupported && (state.dispatchHistory || state.agents.isNotEmpty() || state.runningTasks.isNotEmpty())
    val controlsReady = state.live && !state.sending && !state.opening && !state.configuring && !state.settingApprovalMode
    val modeControl: (@Composable () -> Unit)? = settings?.approval
        ?.takeIf { it.visible && (!settings.isAgent || it.perConversation) }
        ?.let { approval ->
            @Composable {
                RemoteApprovalModeControl(
                    approval = approval, machineName = machineName, changing = state.settingApprovalMode,
                    pendingOperations = settings.isAgent && state.approvals.any { it.isAgent && !it.isPlan },
                    enabled = state.live && (!settings.isAgent ||
                        (!state.opening && !state.sending && state.answeringApproval == null)),
                    onSelect = vm::setApprovalMode,
                )
            }
        }
    val allowActions = settings?.agentControls == true && controlsReady && !state.busy &&
        state.pendingQuestion == null && state.approvals.isEmpty() && state.draft == null
    val retryMessage = state.messages.lastOrNull()?.takeIf {
        allowActions && settings?.canRetry == true && it.role == com.molagpt.app.core.model.Role.ASSISTANT && !it.isStreaming
    }
    val listState = rememberLazyListState()
    val overlapPx = with(LocalDensity.current) { 24.dp.toPx() }
    val backContext = LocalContext.current
    // 与聊天页一致：已有消息的对话按返回开启新对话。须先于子 Agent 页和收键盘的处理注册。
    BackHandler(enabled = !drawerOpen && !agentOpen && state.draft == null && state.messages.isNotEmpty()) {
        if (agentName == null) Toast.makeText(backContext, "已开启新对话", Toast.LENGTH_SHORT).show()
        onNewConversation(settings?.providerId, settings?.modelId, null)
    }
    BackHandler(enabled = !drawerOpen && writing) {
        if (!state.sending) leaveDraft()
    }
    PredictiveBackHandler(enabled = agentOpen && !drawerOpen) { progress ->
        val start = pageProgress.value
        try {
            progress.collect { event ->
                pageProgress.snapTo(start * (1f - MolaMotion.StandardDecelerate.transform(event.progress)))
            }
            vm.closeAgent()
        } catch (error: CancellationException) {
            // 和侧栏一样，由独立协程回弹，不切换进出场角色。
            scope.launch {
                pageProgress.animateTo(
                    if (vm.state.value.agentPage != null) 1f else 0f,
                    MolaMotion.standardDecelerate(durationMillis = 260),
                )
            }
            throw error
        }
    }
    ImeDismissBackHandler(enabled = !drawerOpen)
    DisposableEffect(state.conversationId) {
        onVisible(true)
        onDispose { onVisible(false) }
    }

    // 附件三条路径与聊天页相同：拍照交给系统相机、图片走 Photo Picker、文件走 SAF，都不需要权限。
    val context = LocalContext.current
    /** 相机在另一个进程，本进程可能被回收重建，拍照落点必须可保存。 */
    var pendingPhotoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val target = pendingPhotoUri
        pendingPhotoUri = null
        if (saved && target != null) vm.attach(target)
    }
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES_PER_PICK),
    ) { uris -> vm.attach(uris) }
    val pickDocuments = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> vm.attach(uris) }
    val launchPicker = { what: String, block: () -> Unit ->
        runCatching(block).onFailure { Toast.makeText(context, "无法打开$what", Toast.LENGTH_SHORT).show() }
        Unit
    }

    val shownAgentPage = state.agentPage ?: retainedAgentPage
    ImagePreviewHost(modifier.fillMaxSize().clipToBounds()) {
        val voiceBlocked = drawerOpen || shownAgentPage != null || state.openedFile != null ||
            LocalImagePreviewUrl.current?.current != null || modelMenuOpen || personaSheetOpen || tasksExpanded ||
            state.pendingQuestion != null || agentApproval != null || state.readOnly != null || awaitingProject
        LaunchedEffect(voice, voiceBlocked, state.busy) {
            if (voiceBlocked || state.busy) voice.resetInput()
        }
        // 聊天页保持原实例；每帧只移动图层，不重新创建正文和输入区。
        MolaScaffold(
            modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    translationX = -size.width * 0.25f * pageProgress.value
                    alpha = if (pageProgress.value == 1f) 0f else 1f
                }
                .then(if (shownAgentPage != null || hold.active) Modifier.clearAndSetSemantics {} else Modifier),
            contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            topBar = {
                val parentId = state.parentId ?: history?.parentId
                val projectName = state.projectName ?: history?.projectName
                Column {
                    MolaTopBar(
                        overlap = { listState.topBarOverlap(overlapPx) },
                        title = {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = state.title.ifBlank {
                                            history?.title?.takeIf { it.isNotBlank() }
                                                ?: when {
                                                    browsing -> machineName
                                                    state.draft != null -> "新对话"
                                                    else -> "电脑对话"
                                                }
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (parentId == null) projectName?.let { project ->
                                        Text(
                                            text = "· $project",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .padding(start = 6.dp)
                                                .widthIn(max = 96.dp),
                                        )
                                    }
                                }
                                // 副标题「阵营徽章 模型名 ▾」即模型选择器入口，与聊天页一致。
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        // 新对话里电脑离线也能打开：可以退回手机上的模型。
                                        .clickable(enabled = canPickModel && (homeModelMenu != null || state.live)) {
                                            modelMenuOpen = true
                                            if (homeModelMenu == null) vm.loadModels()
                                        }
                                        .padding(end = 4.dp),
                                ) {
                                    // 徽章前缀电脑图标：这是在电脑上运行的对话。
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                            .padding(start = 3.dp, end = 4.dp, top = 1.dp, bottom = 1.dp)
                                            .semantics(mergeDescendants = true) { contentDescription = "在 $machineName 上运行" },
                                    ) {
                                        if (agentName != null) com.molagpt.app.core.render.RemoteAgentIcon(agentName, Modifier.size(15.dp))
                                        else Icon(
                                            Icons.Outlined.DesktopWindows,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(12.dp),
                                        )
                                        (settings?.familyLabel ?: agentName?.let { "Agent" })?.let { family ->
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                text = family,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = state.modelLabel ?: agentName ?: history?.modelLabel ?: machineName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (canPickModel) {
                                        Icon(
                                            Icons.Filled.ArrowDropDown,
                                            contentDescription = "切换模型",
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        },
                        navigationIcon = {
                            if (writing) IconButton(onClick = ::leaveDraft, enabled = !state.sending) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回项目列表")
                            } else IconButton(onClick = onOpenDrawer) {
                                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "会话列表")
                            }
                        },
                        actions = {
                            if (state.draft == null && state.messages.isNotEmpty()) {
                                IconButton(onClick = {
                                    val project = if (settings?.isAgent == true) state.projectId ?: "".takeIf { state.projectName == null } else null
                                    onNewConversation(settings?.providerId, settings?.modelId, project)
                                }) {
                                    Icon(Icons.Filled.Add, contentDescription = "新对话")
                                }
                            }
                            IconButton(onClick = onOpenSettings) {
                                Icon(Icons.Filled.Settings, contentDescription = "设置")
                            }
                        },
                    )
                    if (parentId != null) {
                        val parentTitle = directory.firstOrNull { it.id == parentId }?.title
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                Modifier.weight(1f, fill = false)
                                    .molaGlass(CircleShape, elevation = 2.dp)
                                    .clickable { onOpenConversation(parentId) }
                                    .heightIn(min = 40.dp).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回主对话", Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                                Text(parentTitle?.takeIf { it.isNotBlank() } ?: "返回主对话",
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (!projectName.isNullOrBlank()) {
                                Spacer(Modifier.width(8.dp))
                                Text(projectName, Modifier.widthIn(max = 112.dp)
                                    .molaGlass(CircleShape, elevation = 2.dp)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            bottomBar = {
                Box(Modifier.graphicsLayer { alpha = 1f - hold.fade.value }) {
                    ComposerBottomEdge()
                    // 底栏内边距取 ime 与导航栏的并集，与聊天页相同。
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
                    ) {
                        StatusLine(state, onRetry = vm::reconnect, onDismiss = vm::dismissNotice)
                        state.approvals.filterNot { it.isAgent }.forEach { approval ->
                            ApprovalCard(approval, enabled = state.live) { decision -> vm.approve(approval.requestId, decision) }
                        }
                        if (hasTasks) {
                            RemoteTasksPanel(
                                expanded = tasksExpanded,
                                onExpandedChange = { tasksExpanded = it; if (!it) inspected = null },
                                inspected = inspected,
                                onInspect = { inspected = it?.id },
                                onApproval = { selectedApproval = it },
                                state = state,
                                onPage = vm::dispatchPage,
                                onAction = vm::dispatchAction,
                                onOpenAgent = openTask,
                                onStop = vm::stopTask,
                            )
                        }
                        val readOnly = state.readOnly
                        val question = state.pendingQuestion
                        if (browsing) {
                            Surface(
                                onClick = { writeIn(null) }, enabled = controlsReady,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                shape = RoundedCornerShape(26.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("向 $agentName 提问", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("无项目", style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    IconButton(
                                        enabled = controlsReady,
                                        onClick = {
                                            writeIn(null)
                                            voice.openVoiceInput()
                                        },
                                    ) {
                                        Icon(Icons.Outlined.Mic, "无项目语音输入", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        } else if (question != null && readOnly == null) {
                            RemoteUserQuestionCard(
                                ui = question,
                                agentName = settings?.takeIf { it.isAgent }?.provider ?: "MolaGPT",
                                enabled = state.live,
                                onStop = vm::stop,
                                onOption = vm::toggleQuestionOption,
                                onCustom = vm::setQuestionCustom,
                                onSkip = vm::toggleQuestionSkip,
                                onDelegate = vm::toggleQuestionDelegated,
                                onPrevious = vm::previousQuestion,
                                onNext = vm::nextQuestion,
                                onSubmit = vm::submitAnswers,
                            )
                        } else if (agentApproval != null && readOnly == null) {
                            if (approvals.size > 1) {
                                val at = approvals.indexOf(agentApproval)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { selectedApproval = approvals[(at + approvals.size - 1) % approvals.size].requestId }) { Text("上一项") }
                                    Text("${at + 1} / ${approvals.size}")
                                    TextButton(onClick = { selectedApproval = approvals[(at + 1) % approvals.size].requestId }) { Text("下一项") }
                                }
                            }
                            val approvalState = rememberSaveableStateHolder()
                            approvalState.SaveableStateProvider(agentApproval.requestId) {
                                AgentApprovalCard(
                                    approval = agentApproval,
                                    modeControl = if (agentApproval.sourceConversationId == null) modeControl else null,
                                    onOpenConversation = onOpenConversation,
                                    enabled = state.live && !state.settingApprovalMode && state.answeringApproval != agentApproval.requestId,
                                    onStop = { vm.stopApproval(agentApproval) },
                                    onDecide = { decision, note -> vm.approve(agentApproval.requestId, decision, note) },
                                )
                            }
                        } else if (readOnly != null) {
                            Text(
                                readOnly,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                            )
                        } else {
                            if (state.pendingInputs.isNotEmpty()) {
                                PendingInputs(
                                    state.pendingInputs,
                                    enabled = controlsReady && state.changingInput == null,
                                    onChange = { id, promote -> vm.changeInput(id, promote, ::restore) },
                                )
                            }
                            composerState.SaveableStateProvider(if (writing) "$agentName/$destination" else "composer") {
                                val rules = settings?.attachments
                                DisposableEffect(voice, settings?.providerId, state.draft?.project?.id) {
                                    onDispose { voice.resetInput() }
                                }
                                Composer(
                                    voice = voice,
                                    glass = true,
                                    enabled = state.live && !awaitingProject && !(writing && state.opening),
                                    focusOnOpen = writing,
                                    isStreaming = state.busy,
                                    enterToSend = enterToSend,
                                    enabledTools = EnabledTools(network = settings?.networkOn == true),
                                    selectedModel = settings?.composerModel(),
                                    useThinking = settings?.thinkingOn == true,
                                    reasoningEffort = settings?.effort.orEmpty(),
                                    providerBaseUrl = "",
                                    pendingAttachments = state.pendingAttachments,
                                    activePersona = null,
                                    showPersonaChip = false,
                                    showMemoryChip = false,
                                    memoryEnabled = false,
                                    onSetMemory = {},
                                    onSetWebAccess = vm::setNetwork,
                                    onToggleThinking = vm::setThinking,
                                    onSetReasoningEffort = vm::setEffort,
                                    onOpenPersonaPicker = {},
                                    onTakePhoto = {
                                        if (rules?.images != true) vm.refuseImages()
                                        else launchPicker("相机") {
                                            val target = CameraCapture.newPhotoUri(context) ?: error("无法创建拍照文件")
                                            pendingPhotoUri = target
                                            takePhoto.launch(target)
                                        }
                                    },
                                    onPickImages = {
                                        if (rules?.images != true) vm.refuseImages()
                                        else launchPicker("相册") {
                                            pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                        }
                                    },
                                    onPickFiles = {
                                        launchPicker("文件选择器") { pickDocuments.launch(pickerTypes(rules)) }
                                    },
                                    onRemoveAttachment = vm::removeAttachment,
                                    onRetryAttachment = vm::retryAttachment,
                                    holdSendForAttachments = true,
                                    onSend = { sendInput(it, false) },
                                    onQueue = if (state.queueSupported) ({ text -> sendInput(text, true) }) else null,
                                    queueDefault = state.queueDefault == true,
                                    onSetQueueDefault = if (state.queueDefault != null) vm::setQueueDefault else null,
                                    onStop = vm::stop,
                                    showAttachments = rules != null,
                                    showTools = settings != null,
                                    showNetworkChip = settings?.isAgent != true,
                                    beforeSend = modeControl,
                                    extraTools = {
                                        if (settings?.isAgent == true) {
                                            AgentModelControl(
                                                settings = settings,
                                                groups = state.modelGroups,
                                                loading = state.loadingModels,
                                                enabled = controlsReady && !state.busy,
                                                onOpen = vm::loadModels,
                                                onSelect = vm::selectModel,
                                            )
                                        }
                                        if (settings?.agentControls == true && settings.planAvailable) {
                                            com.molagpt.app.core.render.ToolChip("计划", settings.plan, controlsReady && !state.busy,
                                                { vm.setPlan(!settings.plan) })
                                        }
                                        state.draft?.takeIf { settings?.isAgent != true && it.projects.isNotEmpty() }?.let { draft ->
                                            RemoteProjectControl(
                                                projects = draft.projects,
                                                selected = draft.project,
                                                enabled = state.live && !state.sending,
                                                onSelect = vm::selectProject,
                                            )
                                        }
                                    },
                                    sendWhileStreaming = state.pendingAttachments.isEmpty(),
                                    sendEnabled = controlsReady &&
                                        (!state.busy || state.pendingAttachments.isEmpty()),
                                    showReasoningWireDetail = false,
                                    restoreDraft = restoreDraft,
                                )
                            }
                        }
                    }
                }
            },
        ) { inner ->
            val draft = state.draft
            if (state.messages.isEmpty() && (state.connecting || state.opening) &&
                (draft == null || (settings == null && agentName == null))
            ) {
                Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.semantics { contentDescription = "正在加载对话" })
                }
                return@MolaScaffold
            }
            if (draft == null && state.live && state.messages.isEmpty() && !state.hasOlder) {
                Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                    Text("暂无消息", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@MolaScaffold
            }
            if (draft != null && agentName != null && state.messages.isEmpty()) {
                val loading = settings == null || draft.loadingProjects || state.opening
                if (awaitingProject || (loading && !writing)) {
                    Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                        if (state.connecting || state.opening || draft.loadingProjects) CircularProgressIndicator()
                    }
                } else {
                    val key = "$browserKey/$agentName/" + if (writing) "draft/$destination" else "projects"
                    browserState.SaveableStateProvider(key) {
                        AgentStart(
                            agentName = agentName,
                            draft = draft,
                            directory = directory,
                            writing = writing,
                            enabled = controlsReady,
                            onNew = ::writeIn,
                            onOpen = onOpenConversation,
                            onLoadSessions = vm::loadSessions,
                            onContinue = { vm.continueSession(it.id, it.projectId, onOpenConversation) },
                            drawerOpen = drawerOpen,
                            contentPadding = inner,
                            listState = rememberLazyListState(),
                        )
                    }
                }
                return@MolaScaffold
            }
            if (draft != null && state.messages.isEmpty()) {
                if (settings == null) return@MolaScaffold
                // 只用来显示：提示词留在电脑上，这里放的是电脑给的预览；顺序沿用电脑的排列。
                val personas = remember(draft.personas) {
                    draft.personas.mapIndexed { index, it ->
                        Persona(id = it.id, name = it.name, systemPrompt = it.preview, sortOrder = index)
                    }
                }
                PersonaWelcome(
                    activePersona = personas.firstOrNull { it.id == draft.personaId },
                    isByok = personas.isNotEmpty(),
                    onOpenPersonaPicker = { personaSheetOpen = true },
                    subtitle = "对话保存在电脑上，手机可随时继续",
                    location = "在 $machineName 上运行",
                    modifier = Modifier.padding(inner),
                )
                if (personaSheetOpen) {
                    PersonaPickerSheet(
                        personas = personas,
                        selectedPersona = personas.firstOrNull { it.id == draft.personaId },
                        onSelect = { persona ->
                            personaSheetOpen = false
                            vm.selectPersona(persona.id)
                        },
                        onManage = null,
                        onDismiss = { personaSheetOpen = false },
                    )
                }
                return@MolaScaffold
            }
            val subagentLinks = remember(state.conversationId, state.tasksSupported, state.agents, state.dispatchRefs, state.approvals, state.live, vm, onOpenConversation) {
                val agents = state.dispatchRefs + state.agents.associateBy { it.id }
                if (state.tasksSupported) SubagentLinks(agents.keys, inlineRow = { ids ->
                    val items = ids.mapNotNull(agents::get)
                    val delegated = items.filter { it.conversationId != null }
                    if (delegated.isNotEmpty()) {
                        DispatchOverview(delegated) { task ->
                            val approval = state.approvals.firstOrNull { it.isAgent && it.sourceConversationId == task.conversationId }
                            if (task.status == "waiting" && task.waitReason == "question" && task.conversationId != null)
                                onOpenConversation(task.conversationId)
                            else if (approval != null) selectedApproval = approval.requestId
                            else { inspected = task.id; tasksExpanded = true }
                        }
                    }
                    val internal = items.filter { it.conversationId == null }
                    if (internal.isNotEmpty()) RemoteDispatchSummary(internal, state.live, openTask) { tasksExpanded = true }
                }, open = openTask) else null
            }
            val fileActions = remember(state.downloads) { FileCardActions(state.downloads, vm::openFile) }
            CompositionLocalProvider(LocalSubagentLinks provides subagentLinks, LocalFileCardActions provides fileActions) {
                ReadOnlyMessageList(
                    messages = state.messages,
                    onLoadFull = if (state.live) vm::loadFull else null,
                    onRetry = retryMessage?.let { message -> { vm.agentAction(message.messageId) } },
                    onBranch = if (allowActions && settings.canBranch)
                        ({ id -> vm.agentAction(id, onOpenConversation) }) else null,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = inner.calculateTopPadding() + 12.dp,
                        bottom = inner.calculateBottomPadding() + 16.dp,
                    ),
                    bottomOverlayPadding = inner.calculateBottomPadding(),
                    listState = listState,
                    header = if (state.hasOlder && state.live) {
                        {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(onClick = vm::loadOlder, enabled = !state.loadingOlder) {
                                    Text(if (state.loadingOlder) "加载中…" else "加载历史消息")
                                }
                            }
                        }
                    } else {
                        null
                    },
                )
            }
        }
        ModelPickerPanel(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
            if (homeModelMenu != null) {
                homeModelMenu { modelMenuOpen = false }
            } else {
                RemoteModelMenu(
                    state = state,
                    onDismiss = { modelMenuOpen = false },
                    onSelect = { group, model ->
                        modelMenuOpen = false
                        vm.selectModel(group, model)
                    },
                )
            }
        }
        if (shownAgentPage != null) {
            // 阻止详情空白区域的点击穿透到底下的输入区。
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ).clearAndSetSemantics {})
            key(shownAgentPage.agentId) {
                RemoteAgentDetailScreen(
                    agent = state.agents.firstOrNull { it.id == shownAgentPage.agentId },
                    page = shownAgentPage,
                    live = state.live,
                    statusLine = {
                        StatusLine(state, onRetry = vm::reconnect, onDismiss = vm::dismissNotice)
                        if (state.approvals.isNotEmpty() || state.pendingQuestion != null) {
                            TextButton(onClick = vm::closeAgent, modifier = Modifier.fillMaxWidth()) {
                                Text(if (state.pendingQuestion != null) "返回对话回答问题" else "返回对话处理审批（${state.approvals.size}）")
                            }
                        }
                    },
                    onBack = vm::closeAgent,
                    onStop = vm::stopTask,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        translationX = size.width * (1f - pageProgress.value)
                    },
                )
            }
        }
        hold.Overlay()
        RemoteFilePreview(state.openedFile, backEnabled = !drawerOpen, onClose = vm::closeFile)
    }
}

private const val MAX_IMAGES_PER_PICK = 9

/**
 * 文件选择器的类型：电脑能处理任意文件时不限制；否则只列出电脑能抽取文字的文本、PDF 与 Office 文档，
 * 模型能看图时再加上图片。
 */
private fun pickerTypes(rules: RemoteAttachmentRules?): Array<String> {
    if (rules?.files == true) return arrayOf("*/*")
    val types = AttachmentMime.BYOK_PICKER_MIME_TYPES.toMutableList()
    types += listOf(AttachmentMime.XLSX, AttachmentMime.PPTX)
    if (rules?.images != true) types -= "image/*"
    return types.distinct().toTypedArray()
}

/** 模型面板的内容：电脑上可切换到的模型，按服务商分组，样式与聊天页的模型面板相同。 */
@Composable
private fun RemoteModelMenu(
    state: RemoteConversationUiState,
    onDismiss: () -> Unit,
    onSelect: (com.molagpt.app.core.model.RemoteModelGroup, com.molagpt.app.core.model.RemoteModelChoice) -> Unit,
) {
    val settings = state.settings
    val isSelected = { group: com.molagpt.app.core.model.RemoteModelGroup, model: com.molagpt.app.core.model.RemoteModelChoice ->
        settings?.providerId == group.providerId && settings.modelId == model.id
    }
    val listState = rememberLazyListState(remoteInitialIndex(state.modelGroups, isSelected))
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = 10.dp),
    ) {
        if (state.modelGroups.isEmpty()) {
            item { ModelPickerMessage(if (state.loadingModels) "正在获取模型..." else "暂无可用模型") }
        } else {
            remoteModelItems(
                groups = state.modelGroups,
                isSelected = isSelected,
                // 电脑正在回答时不换模型，与电脑端一致。
                enabled = state.live && !state.busy,
                onPick = { group, model -> if (isSelected(group, model)) onDismiss() else onSelect(group, model) },
            )
        }
    }
}

/**
 * 输入区上方的状态提示：连接中、离线、错误、配对失效。
 * 底栏顶部是透明渐变，正文会从提示后面滚过，所以提示自带一枚玻璃胶囊底，不直接压在正文上。
 *
 * 进入页面到电脑回出快照通常不到一秒，这段时间不提示；超过 [SLOW_CONNECT_MS] 或用户点了重试，
 * 才显示「正在连接」，让重试有看得见的反馈。
 */
@Composable
private fun StatusLine(state: RemoteConversationUiState, onRetry: () -> Unit, onDismiss: () -> Unit) {
    val waiting = state.connecting || state.opening
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        slow = false
        if (waiting) {
            delay(SLOW_CONNECT_MS)
            slow = true
        }
    }
    val model = when {
        state.unpaired -> StatusModel("配对已失效，请重新配对", error = true)
        state.notice != null -> StatusModel(state.notice, error = true, action = if (state.live) "关闭" else "重试")
        waiting && (slow || state.retrying) -> StatusModel("正在连接电脑…", progress = true)
        waiting || state.live -> null
        else -> {
            val reason = if (state.linkUp) "电脑离线" else "无法连接，请检查网络"
            val synced = state.cachedAtMs?.let { relativeTime(it) }?.takeIf { it.isNotEmpty() }
            StatusModel(if (synced != null) "$reason · ${synced}同步" else reason, action = "重试")
        }
    }
    // 退场动画期间沿用最后一份内容，胶囊不会在淡出时变空。
    var shown by remember { mutableStateOf(model) }
    if (model != null) shown = model
    AnimatedVisibility(
        visible = model != null,
        enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
    ) {
        shown?.let { current ->
            Box(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                StatusPill(
                    model = current,
                    onAction = if (current.error && state.live) onDismiss else onRetry,
                )
            }
        }
    }
}


private const val SLOW_CONNECT_MS = 1_500L

@Composable
private fun PendingInputs(
    inputs: List<RemotePendingInput>,
    enabled: Boolean,
    onChange: (String, Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp),
    ) {
        Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
            inputs.forEach { input ->
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (input.followUp) "已排队" else "等待引导",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (input.followUp) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    var expanded by remember(input.id) { mutableStateOf(false) }
                    var truncated by remember(input.id) { mutableStateOf(false) }
                    Text(
                        input.preview, Modifier.weight(1f).clickable(enabled = expanded || truncated) { expanded = !expanded },
                        style = MaterialTheme.typography.bodySmall, maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis, onTextLayout = { truncated = it.hasVisualOverflow },
                    )
                    if (input.followUp) {
                        IconButton(onClick = { onChange(input.id, true) }, enabled = enabled, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.AutoMirrored.Filled.Send, "插队引导", Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = { onChange(input.id, false) }, enabled = enabled, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Filled.Edit, "撤回编辑", Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(approval: RemoteApproval, enabled: Boolean, onDecide: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember(approval.requestId) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cs.surface,
        border = BorderStroke(1.dp, agentPalette().amber.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("工具调用审批：${approval.displayName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            approval.summary?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            approval.resolvedPath?.takeIf { it.isNotBlank() }?.let {
                Text("路径：$it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            val detail = approval.codePreview ?: approval.argumentsPreview
            detail?.takeIf { it.isNotBlank() }?.let { body ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (expanded) 320.dp else 120.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(cs.surfaceVariant.copy(alpha = 0.6f))
                        .clickable { expanded = !expanded }
                        .padding(10.dp),
                ) {
                    Text(
                        body,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()),
                    )
                }
            }
            if (approval.codePreview != null) {
                approval.argumentsPreview?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                OutlinedButton(onClick = { onDecide(RemoteApprovalDecision.DENY) }, enabled = enabled) { Text("拒绝") }
                if (RemoteApprovalDecision.SESSION in approval.options) {
                    OutlinedButton(onClick = { onDecide(RemoteApprovalDecision.SESSION) }, enabled = enabled) { Text("本次会话内允许") }
                }
                FilledTonalButton(onClick = { onDecide(RemoteApprovalDecision.ONCE) }, enabled = enabled) {
                    Text(if (approval.isPython) "运行" else "仅允许本次")
                }
            }
        }
    }
}
