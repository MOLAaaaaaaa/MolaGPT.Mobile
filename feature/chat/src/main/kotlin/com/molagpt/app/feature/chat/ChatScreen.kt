package com.molagpt.app.feature.chat

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import com.molagpt.app.core.render.visual.LocalVisualHost
import com.molagpt.app.core.render.visual.VisualExport
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.SlidesDownloadProgress
import com.molagpt.app.feature.webview.HtmlRunner
import com.molagpt.app.feature.slides.SlidesEditor
import com.molagpt.app.feature.slides.prepareSlidesEditor
import android.net.Uri
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.SmartToy
import com.molagpt.app.core.render.StatusModel
import com.molagpt.app.core.render.StatusPill
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.Persona
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.RemoteModelChoice
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.MolaBottomEdge
import com.molagpt.app.feature.chat.persona.PersonaPickerSheet
import com.molagpt.app.feature.chat.persona.PersonaWelcome
import com.molagpt.app.feature.file.CameraCapture
import com.molagpt.app.feature.file.ImagePreviewHost
import com.molagpt.app.feature.file.LocalAnimatedVisibilityScope
import com.molagpt.app.feature.file.LocalImagePreviewUrl
import com.molagpt.app.feature.file.LocalSharedTransitionScope
import kotlin.math.abs

/**
 * 一次多选图片的上限。系统 Photo Picker 自身也有平台上限
 * （`MediaStore.getPickImagesMaxLimit()`），取两者较小值生效，这里只是别让用户一次塞太多。
 */
private const val MAX_IMAGES_PER_PICK = 9

/**
 * 聊天页（单 Activity 内的主屏）。顶栏：菜单(打开会话抽屉) + 模型选择下拉；
 * 中间消息列表；底部输入框。主聊天体验使用原生 Compose。
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    enterToSend: Boolean,
    showAgentControlShortcut: Boolean,
    showImageWorkbenchShortcut: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPersonaManagement: () -> Unit,
    onOpenByokMemory: () -> Unit,
    onAuthExpired: () -> Unit,
    securityStatus: String? = null,
    onOpenAccountSecurity: () -> Unit = {},
    onOpenAccountUsage: (() -> Unit)? = null,
    onNewChatWithModel: (modelId: String, providerId: String?, kind: ProviderKind, personaId: String?) -> Unit,
    onNewChat: () -> Unit,
    onOpenAgentControl: () -> Unit = {},
    onOpenImageWorkbench: () -> Unit = {},
    /** 打开 BYOK 当前模型的推理参数编辑页。 */
    onOpenByokModelSettings: (providerId: String, modelId: String) -> Unit = { _, _ -> },
    onOpenByokProvider: (providerId: String) -> Unit = {},
    drawerOpen: Boolean = false,
    /** 设置「网页以卡片显示」。 */
    htmlAsCard: Boolean = true,
    /** 模型菜单最上方「在电脑上运行」的电脑；为空时不显示这一节。 */
    desktopTargets: List<DesktopRunTarget> = emptyList(),
    /** 菜单里点开的那台电脑的模型。 */
    desktopModels: DesktopModelsState? = null,
    /** 模型菜单开合：打开期间宿主保持电脑连接、刷新电脑列表。 */
    onModelMenuVisible: (Boolean) -> Unit = {},
    onOpenDesktopModels: (machineId: String) -> Unit = {},
    /** 选了电脑的模型：在那台电脑上新建对话。 */
    onPickDesktopModel: (target: DesktopRunTarget, providerId: String, modelId: String) -> Unit = { _, _, _ -> },
    /** 欢迎页显示「在手机上继续电脑上的对话」引导。 */
    showDesktopHint: Boolean = false,
    onDismissDesktopHint: () -> Unit = {},
    onOpenSlidesLibrary: () -> Unit = {},
    slidesCreateRequest: Int = 0,
    onSlidesCreateRequestHandled: () -> Unit = {},
    onOpenSlidesConversation: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext
    val htmlAsCardState = rememberUpdatedState(htmlAsCard)
    val visualHost = remember { ChatVisualHost(appContext, htmlAsCardState) }
    val reader = remember { AssistantReaderState() }
    val visualOverlayTransition = updateTransition(visualHost.overlay, label = "chatVisualOverlay")
    val visualOverlayVisible = visualOverlayTransition.currentState != null ||
        visualOverlayTransition.targetState != null
    visualHost.sessionId = state.sessionId
    val activePersona by viewModel.activePersona.collectAsStateWithLifecycle()
    val personas by viewModel.personas.collectAsStateWithLifecycle()
    val memoryEnabled by viewModel.memoryEnabled.collectAsStateWithLifecycle()
    val memoryAvailable by viewModel.memoryAvailable.collectAsStateWithLifecycle()
    val memoryProjection by viewModel.memoryProjection.collectAsStateWithLifecycle()
    val memoryHint by viewModel.memoryHint.collectAsStateWithLifecycle()
    val contextUsage by viewModel.contextUsage.collectAsStateWithLifecycle()
    val serverAgents = remember(state.messages) {
        state.messages.flatMap { message ->
            val batches = com.molagpt.app.core.model.ServerSubagents.read(message.metadata)
            com.molagpt.app.core.model.ServerSubagents.agents(
                if (message.isStreaming) batches else com.molagpt.app.core.model.ServerSubagents.finish(batches),
            )
        }.distinctBy { it.id }
    }
    var subagentPanelOpen by remember(state.sessionId) { mutableStateOf(false) }
    var subagentBatch by remember(state.sessionId) { mutableStateOf<String?>(null) }
    val subagentLinks = SubagentLinks(serverAgents.map { "server:" + it.batch }.toSet()) {
        subagentBatch = it.removePrefix("server:")
        subagentPanelOpen = true
    }
    var modelMenuOpen by remember { mutableStateOf(false) }
    /** 模型菜单里点开的电脑；为 null 时显示菜单首页。 */
    var desktopPage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(modelMenuOpen) {
        onModelMenuVisible(modelMenuOpen)
        if (!modelMenuOpen) desktopPage = null
    }
    var personaSheetOpen by remember { mutableStateOf(false) }
    /** 正在改写的助手消息 id。编辑回答走独立弹层而不是输入框——输入框的按钮是「发送」，语义不同。 */
    var editingAssistantId by remember { mutableStateOf<String?>(null) }
    var memoryPanelOpen by remember { mutableStateOf(false) }
    var pendingCrossModel by remember { mutableStateOf<ProviderModel?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val textToolbar = LocalTextToolbar.current
    val closeVisualOverlay = {
        textToolbar.hide()
        focusManager.clearFocus()
        visualHost.close()
    }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    // 阵营做成徽章，副标题只留模型名：顶栏 title 区被汉堡和 3~4 个图标夹住，
    // 360dp 下仅约 152dp，再拼提供商名（下拉分组标题里已有）会把模型名挤成「ge…」。
    val modelKindLabel = if (state.providerKind == ProviderKind.BYOK) "BYOK" else "MolaGPT"
    // 已有明确选中模型时不覆盖为「正在获取」；仅当前阵营是 MolaGPT 且尚未选中时才提示。
    val modelNameText = state.selectedModel?.displayName
        ?: if (state.providerKind == ProviderKind.MOLAGPT && state.isModelRefreshing) {
            "正在获取模型"
        } else {
            "选择模型"
        }
    val conversationTitle = state.title.ifBlank { "新对话" }
    /** 空白会话：无消息、无未发送附件、且不在加载历史中；此时跨阵营切换模型不弹确认窗。 */
    val isBlankConversation = state.messages.isEmpty() &&
        state.pendingAttachments.isEmpty() &&
        !state.isLoadingHistory
    /** 已加载具体对话：有消息历史。此时返回应开启新对话，顶栏显示新建按钮。 */
    val isActiveConversation = state.messages.isNotEmpty() && !state.isLoadingHistory
    val context = LocalContext.current
    val toolActionScope = rememberCoroutineScope()
    var downloadTicket by remember { mutableStateOf<String?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var slidesId by androidx.compose.runtime.saveable.rememberSaveable(viewModel) { mutableStateOf<String?>(null) }
    var slidesRowKey by rememberSaveable(viewModel) { mutableStateOf<String?>(null) }
    var slidesOrigin by remember(viewModel) { mutableStateOf<Rect?>(null) }
    val slidesCardCoordinates = remember(viewModel) { HashMap<String, LayoutCoordinates>() }
    var chatCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

    fun slidesCardBounds(rowKey: String): Rect? {
        val chat = chatCoordinates?.takeIf { it.isAttached } ?: return null
        val card = slidesCardCoordinates[rowKey]?.takeIf { it.isAttached } ?: return null
        val bounds = chat.localBoundingBoxOf(card, clipBounds = true)
        val chatTop = chat.positionInRoot().y
        val visible = Rect(
            left = bounds.left,
            top = maxOf(bounds.top, reader.chromeTop - chatTop),
            right = bounds.right,
            bottom = minOf(bounds.bottom, reader.chromeBottom - chatTop),
        )
        return visible.takeIf { it.width > 0f && it.height > 0f }
    }

    suspend fun slidesReturnBounds(): Rect? {
        val rowKey = slidesRowKey ?: return null
        val card = slidesCardCoordinates[rowKey]
        val bounds = slidesCardBounds(rowKey)
        if (bounds != null && card != null && bounds.height >= card.size.height - 1f) return bounds

        // 流式更新或横竖屏切换可能把原卡片移出视口，先把同一张卡片滚回可见区。
        val list = reader.listState ?: return bounds
        val index = reader.rows.indexOfFirst { it.key == rowKey }
        if (index < 0) return null
        try {
            list.scrollToItem(index)
        } catch (_: CancellationException) {
            // 其它滚动抢占时仍允许关闭，已经退出页面的协程则正常取消。
            currentCoroutineContext().ensureActive()
        }
        withFrameNanos { }
        withFrameNanos { }
        return slidesCardBounds(rowKey)
    }

    val slidesSummaries by viewModel.slidesSummaries.collectAsStateWithLifecycle()
    val officialSlidesIdentityValid by viewModel.officialSlidesIdentityValid.collectAsStateWithLifecycle()
    val liveSlidesRevisions by viewModel.liveSlidesRevisions.collectAsStateWithLifecycle()
    val slidesRunFailure by viewModel.slidesRunFailure.collectAsStateWithLifecycle()
    val slidesAllowed = state.providerKind == ProviderKind.MOLAGPT && officialSlidesIdentityValid
    val slidesComposer = viewModel.slidesComposer
    val slidesHomeState = if (slidesAllowed && slidesComposer != null && !state.isLoadingHistory && state.messages.isEmpty()) {
        rememberLazyListState()
    } else {
        null
    }
    val slidesOverlapPx = with(density) { 24.dp.toPx() }
    LaunchedEffect(slidesCreateRequest, officialSlidesIdentityValid, state.isLoadingHistory) {
        if (slidesCreateRequest != 0 && !state.isLoadingHistory) {
            onSlidesCreateRequestHandled()
            if (!officialSlidesIdentityValid) {
                onAuthExpired()
            } else if (slidesComposer == null) {
                viewModel.enterSlidesMode(
                    models = state.modelGroups.flatMap { it.models },
                    activeModel = state.selectedModel,
                    onNotice = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
                )
            }
        }
    }

    var pendingSlidesSaveTarget by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var editorExportChoice by remember {
        mutableStateOf<Pair<SlidesExportRequest, CompletableDeferred<SlidesExportAction?>>?>(null)
    }
    var activeSlidesExport by remember { mutableStateOf<ActiveSlidesExport?>(null) }

    LaunchedEffect(slidesAllowed, officialSlidesIdentityValid) {
        if (!officialSlidesIdentityValid || !slidesAllowed) {
            slidesId = null
            slidesRowKey = null
            slidesOrigin = null
            editorExportChoice?.second?.complete(null)
            editorExportChoice = null
            pendingSlidesSaveTarget?.cancel()
            pendingSlidesSaveTarget = null
        }
    }
    DisposableEffect(viewModel) {
        onDispose {
            editorExportChoice?.second?.complete(null)
            pendingSlidesSaveTarget?.cancel()
        }
    }

    val saveToolFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val ticket = downloadTicket
        downloadTicket = null
        if (uri != null && ticket != null) toolActionScope.launch {
            try { viewModel.downloadServerTool(ticket, uri) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { downloadError = error.message ?: "文件保存失败" }
        }
    }
    val saveSlidesPptx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PPTX_MIME)) { uri ->
        pendingSlidesSaveTarget?.complete(uri)
    }

    suspend fun runSlidesExport(
        id: String,
        title: String?,
        revision: Int?,
        action: SlidesExportAction,
        fromEditor: Boolean,
    ) {
        check(activeSlidesExport == null) { "正在导出另一份演示文稿" }
        val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "演示文稿"
        val fileName = "${VisualExport.safeName(displayTitle, "演示文稿")}.pptx"
        try {
            when (action) {
                SlidesExportAction.SHARE -> {
                    activeSlidesExport = ActiveSlidesExport(id, displayTitle, SlidesDownloadProgress.Preparing, fromEditor)
                    viewModel.shareSlidesPptx(id, displayTitle, revision) { progress ->
                        activeSlidesExport = ActiveSlidesExport(id, displayTitle, progress, fromEditor)
                    }
                }
                SlidesExportAction.SAVE -> {
                    val target = CompletableDeferred<Uri?>()
                    pendingSlidesSaveTarget = target
                    val uri = try {
                        saveSlidesPptx.launch(fileName)
                        target.await()
                    } finally {
                        pendingSlidesSaveTarget = null
                    } ?: return
                    activeSlidesExport = ActiveSlidesExport(id, displayTitle, SlidesDownloadProgress.Preparing, fromEditor)
                    viewModel.downloadSlides(id, revision, uri) { progress ->
                        activeSlidesExport = ActiveSlidesExport(id, displayTitle, progress, fromEditor)
                    }
                    Toast.makeText(context, "已保存 $fileName", Toast.LENGTH_SHORT).show()
                }
            }
        } finally {
            activeSlidesExport = null
        }
    }

    val toolActions = remember(viewModel, saveToolFile, slidesAllowed) {
        ServerToolActions(
            retry = viewModel::retryServerTool,
            download = { ticket, filename ->
                downloadTicket = ticket
                saveToolFile.launch(filename.ifBlank { "download" })
            },
            prepareSlides = { prepareSlidesEditor(context) },
            slidesCardCoordinates = slidesCardCoordinates,
            openSlides = if (slidesAllowed) ({ id, rowKey ->
                slidesRowKey = rowKey
                slidesOrigin = slidesCardBounds(rowKey)
                textToolbar.hide()
                focusManager.clearFocus()
                keyboard?.hide()
                slidesId = id
            }) else null,
            shareSlides = if (slidesAllowed) ({ id, title, revision ->
                toolActionScope.launch {
                    try {
                        runSlidesExport(id, title, revision, SlidesExportAction.SHARE, fromEditor = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        downloadError = error.message ?: "演示文稿导出失败"
                    }
                }
            }) else null,
            saveSlides = if (slidesAllowed) ({ id, title, revision ->
                toolActionScope.launch {
                    try {
                        runSlidesExport(id, title, revision, SlidesExportAction.SAVE, fromEditor = false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        downloadError = error.message ?: "演示文稿保存失败"
                    }
                }
            }) else null,
        )
    }
    SideEffect {
        toolActions.slidesSummaries = slidesSummaries
        toolActions.exportingSlidesId = activeSlidesExport?.takeIf { !it.fromEditor }?.id
        toolActions.exportProgressLabel = activeSlidesExport?.takeIf { !it.fromEditor }?.let {
            formatSlidesDownloadProgress(it.progress)
        }
    }
    downloadError?.let { error ->
        AlertDialog(onDismissRequest = { downloadError = null }, title = { Text("文件导出失败") },
            text = { Text(error) }, confirmButton = { TextButton(onClick = { downloadError = null }) { Text("确定") } })
    }
    val startNewChat = {
        Toast.makeText(context, "已开启新对话", Toast.LENGTH_SHORT).show()
        onNewChat()
    }
    // —— 附件三条路径 ——
    // 都不需要任何权限：Photo Picker 零权限、SAF 自己就是授权入口、拍照委托系统相机 app。
    // 见 AndroidManifest 里的说明。

    /**
     * 拍照的目标文件。必须 [rememberSaveable]：相机是另一个进程的 Activity，本进程在低内存
     * 机器上会被回收重建，普通 remember 回来就是 null，照片明明拍好了却取不到。
     */
    var pendingPhotoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { saved ->
        val target = pendingPhotoUri
        pendingPhotoUri = null
        // saved=false 表示用户在相机里取消了，空文件留给 CameraCapture 下次清理。
        if (saved && target != null) viewModel.attachFile(target)
    }
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES_PER_PICK),
    ) { uris -> viewModel.attachFiles(uris) }
    val pickDocuments = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.attachFiles(uris) }

    /** 系统选择器在个别定制 ROM 上会缺失或被禁用，起不来就提示而不是崩掉。 */
    val launchPicker = { what: String, block: () -> Unit ->
        runCatching(block).onFailure {
            Toast.makeText(context, "无法打开$what", Toast.LENGTH_SHORT).show()
        }
        Unit
    }

    if (state.authExpired) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            onAuthExpired()
            viewModel.consumeAuthExpired()
        }
    }

    BackHandler(
        enabled = !drawerOpen && slidesId == null &&
            (imeVisible || modelMenuOpen || slidesComposer != null || isActiveConversation),
    ) {
        if (modelMenuOpen) {
            modelMenuOpen = false
        } else if (imeVisible) {
            keyboard?.hide()
            focusManager.clearFocus()
        } else if (slidesComposer != null) {
            viewModel.exitSlidesMode()
        } else if (isActiveConversation) {
            startNewChat()
        }
    }

    pendingCrossModel?.let { model ->
        val targetLabel = if (model.providerKind == ProviderKind.BYOK) "自定义 API · ${model.providerName}" else "MolaGPT"
        AlertDialog(
            onDismissRequest = { pendingCrossModel = null },
            title = { Text("切换到 $targetLabel") },
            text = { Text("切换到该模型将开始一个新对话，当前对话会保留在历史里。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingCrossModel = null
                    onNewChatWithModel(
                        model.id,
                        model.providerId,
                        model.providerKind,
                        activePersona?.id.takeIf { model.providerKind == ProviderKind.BYOK },
                    )
                }) { Text("新建对话") }
            },
            dismissButton = { TextButton(onClick = { pendingCrossModel = null }) { Text("取消") } },
        )
    }

    if (personaSheetOpen) {
        PersonaPickerSheet(
            personas = personas,
            selectedPersona = activePersona,
            avatarOf = viewModel::personaAvatarFile,
            onSelect = { viewModel.selectPersona(it.id) },
            onManage = onOpenPersonaManagement,
            onDismiss = { personaSheetOpen = false },
        )
    }

    editingAssistantId?.let { id ->
        val target = state.messages.firstOrNull { it.messageId == id }
        if (target == null) {
            editingAssistantId = null
        } else {
            AssistantEditSheet(
                initial = target.editableMarkdown(),
                onDismiss = { editingAssistantId = null },
                onSave = { text ->
                    viewModel.editAssistant(id, text)
                    editingAssistantId = null
                },
            )
        }
    }

    if (memoryPanelOpen) {
        MemoryPanel(
            projection = memoryProjection,
            memoryEnabled = memoryEnabled,
            onOpenMemorySettings = { memoryPanelOpen = false; onOpenByokMemory() },
            onDismiss = { memoryPanelOpen = false },
        )
    }

    val currentOnOpenDrawer by rememberUpdatedState(onOpenDrawer)
    val systemGestureInsets = WindowInsets.systemGestures
    val layoutDirection = LocalLayoutDirection.current
    val drawerSwipeEnabled = !drawerOpen && !visualOverlayVisible && !reader.visible && slidesId == null
    val drawerSwipeModifier = Modifier.pointerInput(drawerSwipeEnabled, density, layoutDirection) {
        if (!drawerSwipeEnabled) return@pointerInput
        val minimumDeadZone = 32.dp.toPx()
        val openDistance = 48.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val leftDeadZone = maxOf(minimumDeadZone, systemGestureInsets.getLeft(density, layoutDirection).toFloat())
            val rightDeadZone = maxOf(minimumDeadZone, systemGestureInsets.getRight(density, layoutDirection).toFloat())
            // 按下位置落在系统返回区域内时，放弃整次手势。
            if (down.position.x <= leftDeadZone || down.position.x >= size.width - rightDeadZone) {
                return@awaitEachGesture
            }
            var draggingRight = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (event.changes.size != 1 || change.isConsumed || !change.pressed) break
                val movement = change.position - down.position
                if (!draggingRight) {
                    if (movement.getDistance() <= viewConfiguration.touchSlop) continue
                    if (movement.x <= abs(movement.y)) break
                    draggingRight = true
                }
                change.consume()
                if (movement.x >= openDistance) {
                    currentOnOpenDrawer()
                    break
                }
            }
        }
    }

    // 图片预览宿主包在最外层（Scaffold 外），全屏 overlay 才能盖住顶栏和输入框。
    ImagePreviewHost(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalVisualHost provides visualHost, LocalSubagentLinks provides subagentLinks, LocalServerToolActions provides toolActions) {
            Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { chatCoordinates = it }) {
                MolaScaffold(
                    modifier = Modifier.fillMaxSize().then(drawerSwipeModifier).then(
                        if (visualOverlayVisible || reader.visible || slidesId != null) Modifier.clearAndSetSemantics { } else Modifier,
                    ),
                    contentWindowInsets = WindowInsets.systemBars.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                    topBar = {
                        MolaTopBar(
                overlap = { slidesHomeState?.topBarOverlap(slidesOverlapPx) ?: reader.listOverlap() },
                modifier = Modifier
                    .graphicsLayer { alpha = reader.chromeAlpha() }
                    .onGloballyPositioned { reader.chromeTop = it.positionInRoot().y + it.size.height },
                title = {
                    Column {
                        Text(
                            text = conversationTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 副标题「阵营徽章 模型名 ▾」即模型选择器入口：点击弹模型菜单。
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    modelMenuOpen = true
                                    // 当前会话确实属于 MolaGPT 时自动补拉；BYOK 用户仅打开菜单不发官方请求。
                                    if (state.providerKind == ProviderKind.MOLAGPT &&
                                        !state.isMolaModelConfigLoaded
                                    ) {
                                        viewModel.ensureMolaModelsLoaded()
                                    } else {
                                        viewModel.refreshModelStatusIfStale()
                                    }
                                }
                                .padding(end = 4.dp),
                        ) {
                            // 徽章宽度固定，不参与压缩，把剩余空间全留给模型名。
                            if (state.selectedModel != null) {
                                Text(
                                    text = modelKindLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                            }
                            Text(
                                text = modelNameText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                Icons.Filled.ArrowDropDown,
                                contentDescription = "切换模型",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = modelMenuOpen,
                        onDismissRequest = { modelMenuOpen = false },
                        properties = PopupProperties(focusable = false),
                    ) {
                        ModelMenuContent(
                            state = state,
                            desktopPage = desktopPage,
                            onDesktopPageChange = { desktopPage = it },
                            desktopTargets = desktopTargets,
                            desktopModels = desktopModels,
                            onOpenDesktopModels = onOpenDesktopModels,
                            onPickDesktopModel = { target, group, model ->
                                modelMenuOpen = false
                                onPickDesktopModel(target, group.providerId, model.id)
                            },
                            onPickModel = { model ->
                                modelMenuOpen = false
                                if (slidesComposer != null && (model.providerKind != ProviderKind.MOLAGPT ||
                                        model.molaGptModelKey !in slidesComposer.models)
                                ) {
                                    Toast.makeText(context, "当前 PPT 制作模式不支持该模型", Toast.LENGTH_SHORT).show()
                                } else if (model.loginRequired) {
                                    onAuthExpired()
                                } else if (model.providerKind == state.providerKind || isBlankConversation) {
                                    // 同阵营直接切换；空白会话跨阵营切换也直接生效，不弹新建确认。
                                    viewModel.selectModel(model.id, model.providerId)
                                } else {
                                    // 跨阵营：历史不互通，弹确认后新建对话。
                                    pendingCrossModel = model
                                }
                            },
                            onRefreshModels = {
                                if (state.isMolaModelConfigLoaded) viewModel.refreshModels()
                                else viewModel.ensureMolaModelsLoaded()
                            },
                            onOpenProvider = { providerId ->
                                modelMenuOpen = false
                                onOpenByokProvider(providerId)
                            },
                            slidesAllowedModelKeys = slidesComposer?.models,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = "会话列表")
                    }
                },
                actions = {
                    if (isActiveConversation) {
                        IconButton(onClick = onNewChat) {
                            Icon(Icons.Filled.Add, contentDescription = "新对话")
                        }
                    }
                    if (showAgentControlShortcut) {
                        IconButton(onClick = onOpenAgentControl) {
                            AgentMonitorIcon(MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (showImageWorkbenchShortcut) {
                        IconButton(onClick = onOpenImageWorkbench) {
                            Icon(Icons.Filled.Palette, contentDescription = "图像工作台")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "设置")
                    }
                },
            )
        },
        bottomBar = {
          // 输入框浮在消息上方：背后一段软边缘铺到屏幕底，滚过手势条的正文渐隐而不是被色带切断。
          // 全屏阅读打开时随之淡出、下沉。
          Box(
              Modifier
                  .onGloballyPositioned { reader.chromeBottom = it.positionInRoot().y }
                  .graphicsLayer {
                      val a = reader.chromeAlpha()
                      alpha = a
                      translationY = (1f - a) * 24.dp.toPx()
                  },
          ) {
            MolaBottomEdge(Modifier.matchParentSize())
            // 底栏内边距 = ime 与 navigationBars 的**并集**（取较大者），再用 windowInsetsPadding 一次性消费：
            //  - 无键盘：等于导航栏高度，输入框浮在导航栏上方；
            //  - 键盘弹出：ime 已含底部系统栏区域，union 取 ime，逐帧跟随键盘动画，零额外动画层。
            // 不能把 navigationBarsPadding()+imePadding() 链式叠加——那是两段 padding 相加，键盘弹出时会多垫一个导航栏高度。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
            ) {
                state.recoveryStatus?.let { status ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (state.providerKind == ProviderKind.MOLAGPT && securityStatus != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(securityStatus, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium)
                        androidx.compose.material3.TextButton(onClick = onOpenAccountSecurity) { Text("查看详情") }
                    }
                }
                if (state.needsCloudBody && !state.isLoadingHistory) {
                    Row(
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (viewModel.historyConflict) {
                            Text("本机与云端历史存在冲突", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = viewModel::keepLocalHistoryAndRefresh) { Text("保留副本并更新") }
                        } else {
                            Text("历史记录待更新", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(onClick = viewModel::retryHistory) { Text("重试") }
                        }
                    }
                }
                state.error?.let { err ->
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
                memoryHint?.let { hint ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            listOfNotNull(
                                hint.written.takeIf { it > 0 }?.let { "已更新 $it 条记忆" },
                                hint.pending.takeIf { it > 0 }?.let { "$it 条待确认" },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            viewModel.dismissMemoryHint()
                            viewModel.refreshMemoryProjection()
                            memoryPanelOpen = true
                        }) { Text("查看") }
                        TextButton(onClick = viewModel::dismissMemoryHint) {
                            Text("知道了", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                state.reasoningMismatchHint?.let { hint ->
                    ReasoningMismatchCard(
                        hint = hint,
                        onManual = {
                            viewModel.dismissReasoningMismatchHint()
                            onOpenSettings()
                        },
                        onTurnOff = viewModel::applyReasoningMissOff,
                        onDismiss = viewModel::dismissReasoningMismatchHint,
                    )
                }
                if (serverAgents.isNotEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        StatusPill(
                            model = StatusModel("${serverAgents.size} 个子代理", progress = serverAgents.any { it.running }),
                            icon = Icons.Outlined.SmartToy,
                            onClick = { subagentBatch = null; subagentPanelOpen = true },
                        )
                    }
                }
                Composer(
                    glass = true,
                    enabled = state.inputEnabled && contextUsage?.manualCompacting != true &&
                        !(viewModel.isSubmitting && state.editingMessage != null),
                    isStreaming = state.isStreaming,
                    enterToSend = enterToSend,
                    enabledTools = state.enabledTools,
                    selectedModel = state.selectedModel,
                    useThinking = state.useThinking,
                    reasoningEffort = state.reasoningEffort,
                    providerBaseUrl = state.providerBaseUrl,
                    pendingAttachments = state.pendingAttachments,
                    activePersona = activePersona,
                    showPersonaChip = isActiveConversation,
                    // 首轮之前才给记忆开关：之后再关也改不了已经发出去的那一轮。
                    showMemoryChip = memoryAvailable && state.messages.isEmpty() && !state.isLoadingHistory,
                    memoryEnabled = memoryEnabled,
                    onSetMemory = viewModel::setMemoryEnabled,
                    onSetWebAccess = viewModel::setWebAccessTools,
                    onToggleThinking = viewModel::setUseThinking,
                    onSetReasoningEffort = viewModel::setReasoningEffort,
                    onOpenPersonaPicker = { personaSheetOpen = true },
                    onTakePhoto = {
                        launchPicker("相机") {
                            val target = CameraCapture.newPhotoUri(context)
                                ?: error("无法创建拍照文件")
                            pendingPhotoUri = target
                            takePhoto.launch(target)
                        }
                    },
                    onPickImages = {
                        launchPicker("相册") {
                            pickImages.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        }
                    },
                    onPickFiles = {
                        launchPicker("文件选择器") {
                            // MolaGPT 账户的附件进服务端沙箱，什么格式都收，不能收窄；
                            // BYOK 全在本机解析，收不了的直接在选择器里置灰。
                            val types = if (state.providerKind == ProviderKind.BYOK) {
                                AttachmentMime.BYOK_PICKER_MIME_TYPES.toTypedArray()
                            } else {
                                arrayOf("*/*")
                            }
                            pickDocuments.launch(types)
                        }
                    },
                    onRemoveAttachment = viewModel::removeAttachment,
                    onCreateSlides = if (state.providerKind == ProviderKind.MOLAGPT) ({
                        if (!officialSlidesIdentityValid) {
                            onAuthExpired()
                        } else if (slidesComposer != null) {
                            viewModel.exitSlidesMode()
                        } else {
                            viewModel.enterSlidesMode(
                                models = state.modelGroups.flatMap { it.models },
                                activeModel = state.selectedModel,
                                onNotice = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() },
                            )
                        }
                    }) else null,
                    onOpenSlidesLibrary = {
                        if (officialSlidesIdentityValid) onOpenSlidesLibrary() else onAuthExpired()
                    },
                    slidesModeLabel = slidesComposer?.let { it.styleName ?: "制作 PPT" },
                    extraTools = slidesComposer?.let { selection ->
                        {
                            SlidesModeChip(
                                styleName = selection.styleName,
                                enabled = !state.isStreaming,
                                onExit = viewModel::exitSlidesMode,
                            )
                        }
                    },
                    onSend = viewModel::send,
                    onStop = viewModel::stop,
                    editingMessage = state.editingMessage,
                    onCancelEdit = viewModel::cancelEdit,
                    draftText = viewModel.draftText,
                    onDraftChange = viewModel::saveDraftText,
                    sendEnabled = !viewModel.isSubmitting && !state.isLoadingHistory && !state.needsCloudBody,
                    holdSendForAttachments = true,
                    onOpenModelReasoningSettings = {
                        val model = state.selectedModel ?: return@Composer
                        if (model.providerKind == ProviderKind.BYOK) {
                            onOpenByokModelSettings(model.providerId, model.id)
                        }
                    },
                    contextGauge = contextUsage?.let { usage ->
                        {
                            ContextGaugeButton(
                                usage = usage,
                                onCompact = viewModel::compactContext,
                                onCancelCompact = viewModel::cancelCompaction,
                                onSetAutoCompaction = viewModel::setAutoCompaction,
                                onOpenModelSettings = state.selectedModel
                                    ?.takeIf { it.providerKind == ProviderKind.BYOK }
                                    ?.let { model -> { onOpenByokModelSettings(model.providerId, model.id) } },
                            )
                        }
                    },
                )
            }
          }
        },
    ) { inner ->
        // 列表铺满整屏，从顶栏和输入框下方经过；让位的留白放在列表的 contentPadding 里。
        Box(modifier = Modifier.fillMaxSize()) {
            if (!state.isLoadingHistory && state.messages.isEmpty()) {
                if (slidesComposer != null && slidesHomeState != null) {
                    SlidesHomeStage(
                        api = viewModel.slidesApi,
                        selection = slidesComposer,
                        gridState = slidesHomeState,
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = inner.calculateTopPadding() + 12.dp,
                            bottom = inner.calculateBottomPadding() + 20.dp,
                        ),
                        onPickStyle = { style, brand -> viewModel.updateSlidesStyle(style, brand) },
                        onOpenLibrary = onOpenSlidesLibrary,
                    )
                } else {
                    PersonaWelcome(
                        activePersona = activePersona,
                        isByok = state.providerKind == ProviderKind.BYOK,
                        avatar = viewModel.personaAvatarFile(activePersona),
                        onOpenPersonaPicker = { personaSheetOpen = true },
                        modifier = Modifier.fillMaxSize().padding(inner),
                        footer = if (showDesktopHint) {
                            { DesktopHint(onOpen = onOpenAgentControl, onDismiss = onDismissDesktopHint) }
                        } else {
                            null
                        },
                    )
                }
            } else {
                MessageList(
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = inner.calculateTopPadding() + 12.dp,
                        bottom = inner.calculateBottomPadding() + 16.dp,
                    ),
                    bottomOverlayPadding = inner.calculateBottomPadding(),
                    messages = state.messages,
                    spend = state.spend.takeIf { state.providerKind == ProviderKind.BYOK },
                    models = state.models,
                    onRegenerate = { viewModel.regenerateLast() },
                    onAccountSecurity = onOpenAccountSecurity,
                    onViewUsage = onOpenAccountUsage.takeIf { state.providerKind == ProviderKind.MOLAGPT },
                    onSignIn = onAuthExpired,
                    onSwitchModel = { modelMenuOpen = true },
                    onRegenerateWithModel = { viewModel.regenerateLast(it) },
                    onEditUser = viewModel::startEditUser,
                    onEditAssistant = { editingAssistantId = it },
                    canEdit = state.inputEnabled && !viewModel.isSubmitting,
                    canEditAssistant = !state.isStreaming && !viewModel.isSubmitting &&
                        state.providerKind == ProviderKind.BYOK,
                    canRegenerate = state.inputEnabled && !viewModel.isSubmitting,
                    allowSlidesCards = slidesAllowed,
                    pauseAutoFollow = slidesId != null,
                    onNavVersion = viewModel::navVersion,
                    onNavEditSnapshot = viewModel::navEditSnapshot,
                    compactions = state.compactions,
                    compacting = state.compacting,
                    onCancelCompaction = viewModel::cancelCompaction,
                    reader = reader,
                )
            }
            if (state.isLoadingHistory && state.messages.isEmpty()) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            // 仅当前阵营依赖官方列表时显示顶栏进度，避免 BYOK 会话被无关刷新打扰。
            if (state.isModelRefreshing && state.providerKind == ProviderKind.MOLAGPT) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(top = inner.calculateTopPadding()),
                )
            }
        }
    } // Scaffold content lambda

                // ── 网页运行 / 组件全屏 overlay ──
                // 与图片预览同一层：盖住顶栏和输入框。空 pointerInput 阻挡触摸穿透，
                // 不消费子控件的事件，让全屏正文仍能长按选字。
                // 退场期间也接住返回键；AnimatedContent 保留旧内容直到动画完成。
                // Fullscreen（Mermaid / 图表 / 函数图像）与自由选择页一致地铺满整屏、由内部
                // VisualFullscreenScaffold 提供上下沉浸玻璃；HtmlRunner 仍保留系统栏与键盘留白，
                // 避免第三方网页固定顶/底按钮被浮层遮挡。
                var overlayBackProgress by remember { mutableFloatStateOf(0f) }
                var overlayBackEdgeSign by remember { mutableIntStateOf(1) }
                val overlayBackInset = with(density) { 12.dp.toPx() }
                LaunchedEffect(visualOverlayVisible) {
                    if (!visualOverlayVisible) overlayBackProgress = 0f
                }
                LaunchedEffect(visualHost.overlay) {
                    if (visualHost.overlay != null) overlayBackProgress = 0f
                }
                PredictiveBackHandler(enabled = visualOverlayVisible) { events ->
                    try {
                        events.collect { event ->
                            if (visualHost.overlay != null) {
                                overlayBackEdgeSign = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1 else 1
                                overlayBackProgress = MolaMotion.StandardDecelerate.transform(event.progress.coerceIn(0f, 1f))
                            }
                        }
                        closeVisualOverlay()
                    } catch (e: CancellationException) {
                        Animatable(overlayBackProgress).animateTo(0f, MolaMotion.effects()) { overlayBackProgress = value }
                        throw e
                    }
                }
                visualOverlayTransition.AnimatedContent(
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        val enter = if (targetState == null) EnterTransition.None else
                            fadeIn(MolaMotion.standard(180))
                        val exit = if (initialState == null) ExitTransition.None else
                            fadeOut(MolaMotion.standard(140))
                        (enter togetherWith exit).using(null)
                    },
                ) { overlay ->
                    if (overlay != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val b = overlayBackProgress
                                    if (b > 0f) {
                                        val scale = 1f - 0.1f * b
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = overlayBackEdgeSign * (size.width / 20f - overlayBackInset) * b
                                        shape = RoundedCornerShape(28.dp * b)
                                        clip = true
                                    }
                                }
                                .pointerInput(Unit) { },
                        ) {
                            when (overlay) {
                                is VisualOverlay.Html -> Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(MaterialTheme.colorScheme.surface)
                                        .systemBarsPadding()
                                        .imePadding(),
                                ) {
                                    HtmlRunner(
                                        source = overlay.request.source,
                                        title = overlay.request.title,
                                        fileName = overlay.request.fileName,
                                        originKey = overlay.originKey,
                                        onClose = closeVisualOverlay,
                                    )
                                }
                                is VisualOverlay.Fullscreen -> overlay.content(closeVisualOverlay)
                            }
                        }
                    }
                }
                if (subagentPanelOpen) ServerSubagentSheet(serverAgents, subagentBatch) { subagentPanelOpen = false }
                AssistantReaderOverlay(reader)
                val openSlidesId = slidesId?.takeIf { officialSlidesIdentityValid && slidesAllowed }
                val slidesAccount = if (openSlidesId != null) viewModel.slidesAccount() else null
                if (openSlidesId != null && slidesAccount != null) {
                    val dismissSlides = {
                        slidesId = null
                        slidesRowKey = null
                        slidesOrigin = null
                    }
                    SlidesEditor(
                        presentationId = openSlidesId,
                        api = viewModel.slidesApi,
                        account = slidesAccount,
                        currentAccount = viewModel::slidesAccount,
                        remoteRevisionHint = liveSlidesRevisions[openSlidesId],
                        runFailure = slidesRunFailure,
                        onExport = { title, revision ->
                            val decision = CompletableDeferred<SlidesExportAction?>()
                            val request = SlidesExportRequest(title, revision)
                            editorExportChoice = request to decision
                            val action = try {
                                decision.await()
                            } finally {
                                if (editorExportChoice?.second === decision) editorExportChoice = null
                            } ?: return@SlidesEditor
                            runSlidesExport(
                                id = openSlidesId,
                                title = title,
                                revision = revision,
                                action = action,
                                fromEditor = true,
                            )
                        },
                        onStartAiEdit = { convId, text -> viewModel.startDirectSlidesPrompt(convId, text) },
                        onQueryStreamRuns = { payload -> viewModel.querySlidesStreamRuns(payload) },
                        onSummary = viewModel::publishSlidesSummary,
                        aiConversationId = viewModel.slidesConversationId().takeIf { slidesAllowed },
                        onOpenConversation = { conversation ->
                            dismissSlides()
                            if (conversation != viewModel.slidesConversationId()) onOpenSlidesConversation(conversation)
                        },
                        onDismiss = dismissSlides,
                        cardOrigin = slidesOrigin,
                        resolveReturnCard = ::slidesReturnBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                editorExportChoice?.let { (req, decision) ->
                    SlidesExportActionSheet(
                        title = req.title?.trim()?.takeIf { it.isNotEmpty() } ?: "演示文稿",
                        onPick = { action -> decision.complete(action) },
                        onDismiss = { decision.complete(null) },
                    )
                }
                activeSlidesExport?.takeIf { it.fromEditor }?.let { export ->
                    SlidesExportProgressDialog(export = export)
                }
            } // outer Box
        } // CompositionLocalProvider
    } // ImagePreviewHost
}
/** 推理开关与实际结果对不上时的自校正卡片，两个方向共用。 */
@Composable
private fun ReasoningMismatchCard(
    hint: ReasoningMismatchHint,
    onManual: () -> Unit,
    onTurnOff: () -> Unit,
    onDismiss: () -> Unit,
) {
    val notDisabled = hint.kind == ReasoningMismatchHint.Kind.NOT_DISABLED
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(cs.tertiaryContainer.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = cs.onTertiaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                if (notDisabled) "该模型无法关闭推理" else "本次回复未推理",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = cs.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", modifier = Modifier.size(16.dp))
            }
        }
        Text(
            text = when {
                notDisabled -> "已关闭推理，模型仍返回了思考内容。已按常开处理。"
                hint.lowConfidence -> "推理参数按模型名推测，可能不对。"
                else -> "请求已按当前推理参数发出，模型未返回思考内容。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = cs.onTertiaryContainer.copy(alpha = 0.9f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onManual) { Text("去设置") }
            // 关不掉的模型不给「关闭推理」，避免给出一个点了没用的操作。
            if (!notDisabled && hint.canTurnOff) {
                OutlinedButton(onClick = onTurnOff) { Text("关闭推理") }
            }
        }
    }
}

@Composable
internal fun AgentMonitorIcon(
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier.size(22.dp),
) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = 2.dp.toPx()
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
            width = sw, cap = cap, join = androidx.compose.ui.graphics.StrokeJoin.Round,
        )
        drawRoundRect(
            color = tint,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.12f, h * 0.20f),
            size = androidx.compose.ui.geometry.Size(w * 0.76f, h * 0.46f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
            style = stroke,
        )
        drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.66f), androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.80f), strokeWidth = sw, cap = cap)
        drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.34f, h * 0.84f), androidx.compose.ui.geometry.Offset(w * 0.66f, h * 0.84f), strokeWidth = sw, cap = cap)
    }
}

/**
 * 编辑回答的弹层。改写的结果存成一个新版本，用消息下方的版本条就能切回模型写的那一版，
 * 所以这里不需要「确认覆盖」一类的拦截。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantEditSheet(
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
        ) {
            Text("编辑回答", style = MaterialTheme.typography.titleMedium)
            Text(
                "编辑模型的回答将直接改动对话结构。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 340.dp),
                label = { Text("回答内容") },
                textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 20.dp)) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(text) },
                    enabled = text.isNotBlank() && text.trim() != initial.trim(),
                ) { Text("保存") }
            }
        }
    }
}

/** 编辑时使用当前消息实际展示的 Markdown；rawText 只作为没有可见片段时的兼容镜像。 */
private fun ChatMessage.editableMarkdown(): String {
    val fromFragments = buildString {
        fragments.forEach { fragment ->
            when (fragment) {
                is MessageFragment.Text -> append(fragment.markdown)
                is MessageFragment.CodeBlock -> append("\n```")
                    .append(fragment.language.orEmpty())
                    .append('\n')
                    .append(fragment.code)
                    .append("\n```\n")
                is MessageFragment.Latex -> append(
                    if (fragment.display) "$$${fragment.expr}$$" else "\$${fragment.expr}\$",
                )
                is MessageFragment.Mermaid -> append("\n```mermaid\n")
                    .append(fragment.source)
                    .append("\n```\n")
                else -> Unit
            }
        }
    }.trim()
    return fromFragments.ifBlank { rawText.orEmpty() }
}

/**
 * 模型菜单的内容：「在电脑上运行」的电脑（点开后是那台电脑的模型），然后是本机模型。
 * 首页与电脑上的新对话共用这一份，两边可以来回切换。[desktopPage] 为 null 时显示首页。
 */
@Composable
fun ModelMenuContent(
    state: ChatUiState,
    desktopPage: String?,
    onDesktopPageChange: (String?) -> Unit,
    desktopTargets: List<DesktopRunTarget>,
    desktopModels: DesktopModelsState?,
    onOpenDesktopModels: (machineId: String) -> Unit,
    onPickDesktopModel: (DesktopRunTarget, RemoteModelGroup, RemoteModelChoice) -> Unit,
    onPickModel: (ProviderModel) -> Unit,
    onRefreshModels: () -> Unit,
    /** 点 BYOK 提供商标题，进入该提供商的管理页。 */
    onOpenProvider: (providerId: String) -> Unit = {},
    /** 本机模型是否标出当前选中项；在电脑对话里打开时不标。 */
    showSelection: Boolean = true,
    isDesktopModelSelected: (machineId: String, providerId: String, modelId: String) -> Boolean = { _, _, _ -> false },
    /** PPT 制作模式下允许的模型配置键集合；非 null 时其余模型在菜单中禁用并说明。 */
    slidesAllowedModelKeys: Set<String>? = null,
) {
    val openDesktop = desktopPage?.let { id -> desktopTargets.firstOrNull { it.machineId == id } }
    if (openDesktop != null) {
        DesktopModelMenuPage(
            target = openDesktop,
            state = desktopModels?.takeIf { it.machineId == openDesktop.machineId },
            onBack = { onDesktopPageChange(null) },
            onRetry = { onOpenDesktopModels(openDesktop.machineId) },
            selected = { group, model -> isDesktopModelSelected(openDesktop.machineId, group.providerId, model.id) },
            onPick = { group, model -> onPickDesktopModel(openDesktop, group, model) },
        )
    } else {
        // 在电脑上运行：对话由那台电脑执行，放在本机模型之前。
        if (desktopTargets.isNotEmpty()) {
            ModelMenuHeader("在电脑上运行")
            desktopTargets.forEach { target ->
                DesktopTargetMenuItem(target) {
                    onDesktopPageChange(target.machineId)
                    onOpenDesktopModels(target.machineId)
                }
            }
            HorizontalDivider()
        }
        if (state.modelGroups.isEmpty()) {
            DropdownMenuItem(
                text = {
                    Text(
                        when {
                            state.isModelRefreshing -> "正在获取 MolaGPT 模型..."
                            state.isMolaModelConfigLoaded -> "暂无可用 MolaGPT 模型 · 点此刷新"
                            else -> "未获取到 MolaGPT 模型 · 点此重试"
                        },
                    )
                },
                onClick = {
                    if (!state.isModelRefreshing) {
                        onRefreshModels()
                    }
                },
                enabled = !state.isModelRefreshing,
            )
        } else {
            state.modelGroups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider()
                ModelMenuHeader(
                    group.title,
                    onClick = group.providerId?.let { id -> { onOpenProvider(id) } },
                )
                group.models.forEach { model ->
                    val selected = showSelection && state.selectedModel?.let {
                        it.id == model.id && it.providerId == model.providerId
                    } == true
                    val slidesIncompatible = slidesAllowedModelKeys != null &&
                        (model.providerKind != ProviderKind.MOLAGPT || model.molaGptModelKey !in slidesAllowedModelKeys)
                    val quotaNote = model.quotaMessage
                        ?.lineSequence()
                        ?.firstOrNull { it.isNotBlank() }
                    val noteText = quotaNote ?: if (slidesIncompatible) "暂不支持制作 PPT" else null
                    val noteIsError = quotaNote != null && !model.loginRequired
                    ModelMenuItem(
                        label = model.displayName,
                        selected = selected,
                        trailing = {
                            // 点数档位：$ 越多扣得越狠。服务端给什么画什么。
                            model.creditSymbol?.takeIf { it.isNotEmpty() }?.let { sym ->
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    sym,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            // 峰谷计价的模型标出当前时段，档位随时段变化（与 Web 一致）。
                            model.pricingPeriodLabel?.let { period ->
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    period,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        // 挡住的原因直接用服务端文案。首行是标题（如「今日点数已用完」），
                        // 菜单项里只放得下这一行。
                        note = noteText?.let { msg ->
                            {
                                Text(
                                    msg,
                                    style = MaterialTheme.typography.labelSmall,
                                    // 「请登录后使用」「暂不支持制作 PPT」不是故障，不用错误色
                                    color = if (noteIsError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        // 额度/风控挡住的模型留在列表里但不可选（与 Web 一致）。
                        // 直接从列表删掉会让「点数用完」表现为模型凭空消失。
                        // 需要登录的例外：点了直接去登录页。
                        enabled = !slidesIncompatible && (!model.quotaBlocked || model.loginRequired),
                        onClick = { onPickModel(model) },
                    )
                }
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = {
                    Text(
                        when {
                            state.isModelRefreshing -> "正在获取 MolaGPT 模型..."
                            state.isMolaModelConfigLoaded -> "刷新 MolaGPT 模型列表"
                            else -> "加载 MolaGPT 模型"
                        },
                    )
                },
                onClick = {
                    if (!state.isModelRefreshing) {
                        onRefreshModels()
                    }
                },
                enabled = !state.isModelRefreshing,
            )
        }
    }
}
