package com.molagpt.app.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ripple
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.molagpt.app.core.model.EnabledTools
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.Persona
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.UploadStatus
import com.molagpt.app.core.render.ComposerSurface
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.PersonaIcons
import com.molagpt.app.core.render.RoundIconButton
import com.molagpt.app.core.render.ToolChip

/**
 * 输入区。输入态用 [rememberSaveable] 持有在本 Composable 内，与消息列表状态分离——
 * 打字不触发列表重组，流式刷新也不重置输入框。
 *
 * 工具行（可横向滚动）：
 *  - 网络访问同时启用搜索与网页读取；BYOK 需所选模型支持工具调用；
 *  - 「推理」胶囊：所选模型支持推理开关或思考强度时显示。有档位且可关闭时主体=开/关，
 *    常开模型点击主体打开 [ReasoningSheet]；无档位 kind（Kimi）退化为纯开关；
 *  - BYOK 专属「MCP / 视觉 / 图像」：MCP 按服务器配置门控；视觉作为外挂视觉工具，
 *    只要模型支持工具调用即可启用；图像由独立的图像用途 provider 提供，当前聊天模型只要支持工具调用即可调用。
 * 底部加号 = 附件菜单（拍照 / 图片 / 文件，见 [AttachmentMenu]）；代码执行仅 MolaGPT 账户，
 * 开关在设置页。
 */
@Composable
fun Composer(
    enabled: Boolean,
    isStreaming: Boolean,
    enterToSend: Boolean,
    enabledTools: EnabledTools,
    selectedModel: ProviderModel?,
    useThinking: Boolean,
    reasoningEffort: String,
    providerBaseUrl: String,
    pendingAttachments: List<FileInfo>,
    activePersona: Persona?,
    showPersonaChip: Boolean,
    /**
     * 记忆开关只在本会话还没有任何消息时出现。
     *
     * 记忆是否参与必须在**开口之前**决定：话已经说出去、模型已经读过记忆之后再关，
     * 关掉的只是下一轮。首轮之后开关消失，避免给出一个改不动过去的假选择。
     */
    showMemoryChip: Boolean,
    memoryEnabled: Boolean,
    onSetMemory: (Boolean) -> Unit,
    onSetWebAccess: (Boolean) -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onSetReasoningEffort: (String) -> Unit,
    onOpenPersonaPicker: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    /** 非空时进入编辑用户消息态：预填文案，发送会截断重发。 */
    editingMessage: EditingUserMessage? = null,
    onCancelEdit: () -> Unit = {},
    /** BYOK：打开当前模型的推理参数编辑页；MolaGPT 传 null。 */
    onOpenModelReasoningSettings: (() -> Unit)? = null,
    /** 发送键左侧的上下文用量或远程审批模式。 */
    beforeSend: (@Composable () -> Unit)? = null,
    /** 浮在消息列表上方时用玻璃底。 */
    glass: Boolean = false,
    /** 附件入口；电脑不收附件时隐藏。 */
    showAttachments: Boolean = true,
    /** 失败的附件点一下重试；为 null 时只能移除。 */
    onRetryAttachment: ((String) -> Unit)? = null,
    /** 附件全部上传完成才能发送：有上传中或失败的附件时发送键不可用。 */
    holdSendForAttachments: Boolean = false,
    /** 工具行（角色、记忆、网络访问、推理）；拿不到可调设置时整行不显示。 */
    showTools: Boolean = true,
    /** 外部 Agent 的网络由它自己管理，不显示开关。 */
    showNetworkChip: Boolean = true,
    extraTools: (@Composable () -> Unit)? = null,
    /** 生成中允许发送文本，保留独立的停止键。 */
    sendWhileStreaming: Boolean = false,
    onQueue: ((String) -> Unit)? = null,
    queueDefault: Boolean = false,
    onSetQueueDefault: ((Boolean) -> Unit)? = null,
    /** 推理面板的「查看请求参数」，见 [ReasoningSheet]。 */
    showReasoningWireDetail: Boolean = true,
    /** 发送失败后放回输入框的原文；输入框已有新内容时不覆盖。 */
    restoreDraft: ComposerDraft? = null,
    /** 本机聊天的普通草稿，由 ViewModel 在消息落库后清理。 */
    draftText: kotlinx.coroutines.flow.StateFlow<String>? = null,
    onDraftChange: ((String) -> Unit)? = null,
    sendEnabled: Boolean = true,
    onCreateSlides: (() -> Unit)? = null,
    onOpenSlidesLibrary: (() -> Unit)? = null,
    slidesModeLabel: String? = null,
    /** 从消息里选出、随下一条消息发出的引用；发送拼接由调用方负责。 */
    quote: String? = null,
    onClearQuote: () -> Unit = {},
    voice: VoiceInputController? = null,
    focusOnOpen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    var localText by rememberSaveable { mutableStateOf("") }
    var editedText by rememberSaveable(editingMessage?.revision) {
        mutableStateOf(editingMessage?.text.orEmpty())
    }
    var showReasoningSheet by remember { mutableStateOf(false) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    val isEditing = editingMessage != null
    val inputFocus = remember { FocusRequester() }
    if (focusOnOpen && enabled) LaunchedEffect(Unit) {
        if (voice?.voiceMode != true && voice?.setupOpen != true) inputFocus.requestFocus()
    }
    val focus = LocalFocusManager.current
    val voiceMode = voice?.voiceMode == true
    // 长按时原输入栏随浮层淡出，保留布局和正在接收手势的节点。
    val run = voice?.recording?.takeUnless { it.holding }
    val recording = voice?.recording != null
    var focusAfterVoice by remember { mutableStateOf(false) }
    val appendTranscript: (String) -> Unit = {
        if (isEditing) editedText = mergeVoiceText(editedText, it)
        else localText = mergeVoiceText(localText, it)
    }
    val voiceEnabled = enabled && sendEnabled && !isStreaming
    val starter = if (voice != null) rememberVoiceStarter(voice, voiceEnabled, localText.isBlank(), appendTranscript) else null
    val regions = remember { VoiceRegions() }
    LaunchedEffect(voiceMode) {
        if (!voiceMode && focusAfterVoice) {
            focusAfterVoice = false
            kotlinx.coroutines.delay(90)
            inputFocus.requestFocus()
        }
    }
    LaunchedEffect(quote) {
        if (quote != null && !voiceMode) inputFocus.requestFocus()
    }
    val normalText = draftText?.collectAsState()?.value ?: localText
    val text = if (isEditing) editedText else normalText
    // 自动提交可能在建会话或保存消息时失败，恢复显示保留下来的转写。
    LaunchedEffect(sendEnabled, text.isNotEmpty()) {
        if ((draftText != null || restoreDraft != null) && sendEnabled && text.isNotEmpty() && voice?.recording == null) {
            voice?.voiceMode = false
        }
    }
    var restoredRevision by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(restoreDraft?.revision) {
        val draft = restoreDraft ?: return@LaunchedEffect
        if (restoredRevision == draft.revision) return@LaunchedEffect
        restoredRevision = draft.revision
        localText = if (text.isBlank()) draft.text else draft.text + "\n\n" + text
    }
    val hasReadyAttachment = pendingAttachments.any { it.isReadyToSend }
    val attachmentsUnsettled = holdSendForAttachments && pendingAttachments.any { !it.isReadyToSend }
    val canSend = !voiceMode && enabled && sendEnabled && !attachmentsUnsettled && (text.isNotBlank() || hasReadyAttachment)
    val colorScheme = MaterialTheme.colorScheme
    val toolsEnabled = enabled && !isStreaming && !recording
    val showThinking = selectedModel?.let { it.supportsThinking || it.supportsReasoningEffort } == true
    // 推理档位来源：模型 ThinkingConfig（可含 max/ultra 等自定义档，resolveEffortLevels 空则回落方言默认）；
    // 无 ThinkingConfig 的遗留模型按 supportsReasoningEffort 走标准 reasoning_effort 三档。
    val tc = selectedModel?.thinkingConfig
    val thinkingConfig: com.molagpt.app.core.model.ThinkingConfig? = when {
        tc != null && tc.kind != com.molagpt.app.core.model.ThinkingParamKind.NONE -> tc
        // 档位留空，交给方言表按服务商决定；写死三档会把 OpenRouter 的 minimal/xhigh/max 一并抹掉。
        selectedModel?.supportsReasoningEffort == true -> com.molagpt.app.core.model.ThinkingConfig(
            kind = com.molagpt.app.core.model.ThinkingParamKind.OPENAI_REASONING_EFFORT,
            defaultEffort = com.molagpt.app.core.model.ThinkingKinds.HIGH,
            alwaysOn = !selectedModel.supportsThinking,
        )
        else -> null
    }
    val effortLevels: List<String> = thinkingConfig
        ?.let { com.molagpt.app.core.model.ThinkingKinds.resolveEffortLevels(it, providerBaseUrl) }
        ?: emptyList()
    val isByok = selectedModel?.providerKind == ProviderKind.BYOK
    // BYOK 工具的通用前提：模型声明支持工具调用。
    val byokToolEnabled = toolsEnabled && (selectedModel?.supportsToolCalling == true)
    // 网络访问（搜索/网页）：MolaGPT 始终可用；BYOK 需模型支持工具调用。
    val networkEnabled = if (isByok) byokToolEnabled else toolsEnabled

    val canGuide = isStreaming && sendWhileStreaming && canSend
    val canQueue = canGuide && onQueue != null
    val queueFirst = canQueue && queueDefault
    var sendMenu by remember(canQueue) { mutableStateOf(false) }
    fun submit(queue: Boolean = queueFirst) {
        if (canSend && (!isStreaming || canGuide)) {
            (if (queue && onQueue != null) onQueue else onSend)(text.trim())
            if (draftText == null) localText = ""
        }
    }

    if (canQueue && sendMenu) {
        SendModeSheet(queueFirst, onSetQueueDefault, onDismiss = { sendMenu = false }) {
            sendMenu = false
            submit(it)
        }
    }

    val notice = voice?.notice
    // 文字模式下的提示优先放进空输入框的占位文字，输入框有内容时放在卡片顶部。
    val noticeInField = notice != null && notice.error && !voiceMode && text.isEmpty()

    if (voice != null) {
        AnimatedVisibility(
            visible = voice.setupOpen && !recording,
            enter = fadeIn(MolaMotion.standard(150)) + expandVertically(MolaMotion.emphasized(MolaMotion.Short)),
            exit = fadeOut(MolaMotion.standard(120)) + shrinkVertically(MolaMotion.standard(MolaMotion.Short)),
        ) {
            VoiceSetupCard(voice)
        }
    }

    ComposerSurface(modifier = modifier.voiceGestures(voice, starter, regions, text.isEmpty()), glass = glass) {
        if (notice != null && !voiceMode && !noticeInField && !recording) {
            Text(
                text = notice.text,
                style = MaterialTheme.typography.labelMedium,
                color = if (notice.error) colorScheme.error else colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (isEditing) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(colorScheme.primary.copy(alpha = 0.08f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "正在编辑消息",
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "取消",
                    style = MaterialTheme.typography.labelLarge,
                    color = colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = enabled, onClick = onCancelEdit)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        // 固定高度：推理开关切换时 SegmentedControl（36dp）出现/消失不再改变整行高度（避免上方按钮抖动）。
        // 录音时这一行换成取消、编辑等录音操作。
        if (showTools || run != null) Crossfade(
            targetState = run,
            modifier = Modifier.fillMaxWidth().height(40.dp),
            animationSpec = MolaMotion.standard(MolaMotion.Short),
            label = "composerTopRow",
        ) { current ->
            if (current != null && voice != null) VoiceTopRow(voice, current, appendTranscript)
            else if (showTools) Row(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isByok && showPersonaChip) {
                    PersonaChip(
                        persona = activePersona,
                        enabled = toolsEnabled,
                        onClick = onOpenPersonaPicker,
                    )
                }
                if (isByok && showMemoryChip) {
                    ToolChip(
                        label = "记忆",
                        checked = memoryEnabled,
                        enabled = toolsEnabled,
                        onClick = { onSetMemory(!memoryEnabled) },
                    )
                }
                if (showNetworkChip) {
                    val webOn = enabledTools.network || enabledTools.steelBrowser
                    ToolChip(
                        label = if (isByok) "网络访问" else "联网搜索",
                        checked = webOn,
                        enabled = networkEnabled,
                        onClick = { onSetWebAccess(!webOn) },
                    )
                }
                if (showThinking) {
                    val toggleOnly = effortLevels.isEmpty()
                    val alwaysOn = thinkingConfig != null &&
                        com.molagpt.app.core.model.ThinkingKinds.isAlwaysOn(thinkingConfig, providerBaseUrl)
                    val chipOn = alwaysOn || useThinking
                    ReasoningChip(
                        checked = chipOn,
                        effortLabel = if (!toggleOnly && chipOn) {
                            com.molagpt.app.core.model.ThinkingKinds.effortLabel(reasoningEffort)
                        } else {
                            null
                        },
                        hasLevels = !toggleOnly,
                        enabled = toolsEnabled,
                        onToggle = {
                            when {
                                toggleOnly -> onToggleThinking(!useThinking)
                                alwaysOn -> showReasoningSheet = true // 常开模型无法关闭，点主体开强度面板
                                useThinking -> onToggleThinking(false)
                                else -> {
                                    // 关→开：默认档，不弹层
                                    onToggleThinking(true)
                                    thinkingConfig?.let {
                                        onSetReasoningEffort(
                                            com.molagpt.app.core.model.ThinkingKinds
                                                .resolveDefaultEffort(it, providerBaseUrl),
                                        )
                                    }
                                }
                            }
                        },
                        onOpenLevels = { showReasoningSheet = true },
                    )
                }
                extraTools?.invoke()
            }
        }

        if (pendingAttachments.isNotEmpty()) {
            PendingAttachmentRow(files = pendingAttachments, onRemove = onRemoveAttachment, onRetry = onRetryAttachment)
        }

        if (quote != null) {
            ComposerQuoteCard(quote = quote, onClear = onClearQuote)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
        if (run != null) {
            VoiceTranscript(run)
            if (run.failure == null) {
                Spacer(Modifier.height(8.dp))
                VoiceListenArea(run)
            }
        } else {
            AnimatedVisibility(
                visible = !voiceMode,
                enter = fadeIn(MolaMotion.effects()) + expandVertically(MolaMotion.spatialSettle(), expandFrom = Alignment.Bottom),
                exit = fadeOut(MolaMotion.effects()) + shrinkVertically(MolaMotion.spatialSettle(), shrinkTowards = Alignment.Bottom),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            when {
                                isEditing -> editedText = it
                                onDraftChange != null -> onDraftChange(it)
                                else -> localText = it
                            }
                        },
                        enabled = enabled && !recording && !voiceMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { regions.field = it.boundsInWindow() }
                            .onFocusChanged { if (it.isFocused && voice?.setupOpen == true) voice.setupOpen = false }
                            .focusRequester(inputFocus)
                            .onPreviewKeyEvent {
                                if (!canQueue || !it.isAltPressed || it.isShiftPressed || it.key != Key.Enter) false
                                else {
                                    if (it.type == KeyEventType.KeyDown) submit(!queueFirst)
                                    true
                                }
                            }
                            .heightIn(min = 48.dp, max = 126.dp)
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colorScheme.onSurface),
                        cursorBrush = SolidColor(colorScheme.primary),
                        keyboardOptions = KeyboardOptions(
                            imeAction = if (enterToSend) ImeAction.Send else ImeAction.Default,
                        ),
                        keyboardActions = KeyboardActions(onSend = { submit() }),
                        maxLines = 6,
                        decorationBox = { innerTextField ->
                            Box(modifier = Modifier.fillMaxWidth()) {
                                if (noticeInField) {
                                    Text(
                                        text = notice.text,
                                        color = colorScheme.error,
                                        style = MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                } else if (text.isEmpty()) {
                                    Text(
                                        text = when {
                                            isEditing -> "修改输入..."
                                            slidesModeLabel != null -> "描述演示文稿的主题和要求…"
                                            voice != null -> "发消息"
                                            else -> "输入消息..."
                                        },
                                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(40.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showAttachments) Box {
                    RoundIconButton(
                        icon = Icons.Filled.Add,
                        contentDescription = "添加附件",
                        selected = attachMenuOpen,
                        enabled = toolsEnabled,
                        onClick = { attachMenuOpen = true },
                    )
                    AttachmentMenu(
                        expanded = attachMenuOpen,
                        onDismiss = { attachMenuOpen = false },
                        onTakePhoto = onTakePhoto,
                        onPickImages = onPickImages,
                        onPickFiles = onPickFiles,
                        onCreateSlides = onCreateSlides,
                        onOpenSlidesLibrary = onOpenSlidesLibrary,
                        slidesActive = slidesModeLabel != null,
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (voice != null && starter != null) androidx.compose.animation.AnimatedVisibility(
                        visible = voiceMode,
                        enter = fadeIn(MolaMotion.effects()),
                        exit = fadeOut(MolaMotion.effects()),
                    ) {
                        VoiceBar(
                            voice, voiceEnabled && voiceMode, starter,
                            Modifier.fillMaxWidth().onGloballyPositioned { regions.bar = it.boundsInWindow() },
                        )
                    }
                }
                if (!voiceMode) beforeSend?.invoke()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 插队和停止同时出现时，为右侧的审批与发送操作留出空间。
                    val showMic = voice != null && (beforeSend == null || !canGuide)
                    if (voice != null && showMic) {
                        RoundIconButton(
                            icon = if (voiceMode) Icons.Outlined.Keyboard else Icons.Outlined.Mic,
                            contentDescription = if (voiceMode) "切换到文字输入" else "语音输入",
                            selected = voiceMode,
                            enabled = voiceMode || voiceEnabled,
                            modifier = Modifier.onGloballyPositioned { regions.mic = it.boundsInWindow() },
                            onClick = {
                                when {
                                    voiceMode -> {
                                        voice.clearNotice()
                                        focusAfterVoice = true
                                        voice.voiceMode = false
                                    }
                                    voice.setupOpen -> voice.setupOpen = false
                                    else -> {
                                        focus.clearFocus()
                                        voice.openVoiceInput()
                                    }
                                }
                            },
                        )
                    }
                    // 语音模式没有发送键，生成中仍保留停止键；把 6dp 间距放进动画内避免首尾跳变。
                    AnimatedVisibility(
                        visible = !voiceMode || isStreaming,
                        enter = fadeIn(MolaMotion.effects()) + expandHorizontally(MolaMotion.spatialSettle(), expandFrom = Alignment.Start),
                        exit = fadeOut(MolaMotion.effects()) + shrinkHorizontally(MolaMotion.spatialSettle(), shrinkTowards = Alignment.Start),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (showMic) Spacer(Modifier.width(6.dp))
                            if (canGuide) {
                                RoundIconButton(
                                    icon = Icons.Filled.Stop, contentDescription = "停止生成",
                                    selected = true, containerColor = colorScheme.error, contentColor = colorScheme.onError,
                                    onClick = onStop,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Crossfade(
                                targetState = isStreaming && !canGuide,
                                animationSpec = MolaMotion.effects(),
                                label = "sendStop",
                            ) { streaming ->
                                if (streaming) {
                                    RoundIconButton(
                                        icon = Icons.Filled.Stop,
                                        contentDescription = "停止生成",
                                        selected = true,
                                        containerColor = colorScheme.error,
                                        contentColor = colorScheme.onError,
                                        onClick = onStop,
                                    )
                                } else {
                                    RoundIconButton(
                                        icon = if (queueFirst) Icons.Filled.Schedule else Icons.AutoMirrored.Filled.Send,
                                        onLongClick = if (canQueue) ({ sendMenu = true }) else null,
                                        contentDescription = if (!isStreaming) "发送" else if (queueFirst) "加入队列" else "插队引导",
                                        selected = canSend,
                                        enabled = canSend,
                                        containerColor = if (canSend) colorScheme.primary else colorScheme.surfaceVariant,
                                        contentColor = if (canSend) colorScheme.onPrimary else colorScheme.onSurfaceVariant.copy(alpha = 0.54f),
                                        onClick = { submit() },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showReasoningSheet && thinkingConfig != null) {
        val cannotTurnOff = com.molagpt.app.core.model.ThinkingKinds
            .isAlwaysOn(thinkingConfig, providerBaseUrl)
        ReasoningSheet(
            config = thinkingConfig,
            useThinking = useThinking || cannotTurnOff,
            reasoningEffort = reasoningEffort,
            baseUrl = providerBaseUrl,
            onPick = { pick ->
                if (pick == null) {
                    if (!cannotTurnOff) onToggleThinking(false)
                } else {
                    if (!useThinking) onToggleThinking(true)
                    onSetReasoningEffort(pick)
                }
            },
            onDismiss = { showReasoningSheet = false },
            onOpenModelSettings = onOpenModelReasoningSettings?.takeIf { isByok },
            showWireDetail = showReasoningWireDetail,
        )
    }
}

/** [Composer] 的 restoreDraft：同一段文字再次失败也要换 [revision] 才会重新填入。 */
data class ComposerDraft(val text: String, val revision: Long)

/**
 * 加号的附件菜单。
 *
 * 之前加号是直接 `OpenDocument("&#42;/&#42;")`，落到系统文档界面的「最近」页——用户想发张照片，
 * 看到的是一屏文件列表，相册还得自己从抽屉里翻。三条路径拆开各走各的系统入口：
 * 拍照给相机、图片给 Photo Picker、文件给 SAF。
 *
 * 用 [DropdownMenu] 而不是 ModalBottomSheet：三个条目撑不起一张 sheet，而且加号在输入区底部，
 * 菜单贴着按钮弹出比从屏幕下缘升起更贴近「点哪出哪」。位置由 Material3 自己算，
 * 下方空间不够时会自动向上翻。
 *
 * [PopupProperties.focusable] 必须为 false：默认可聚焦弹层会抢走输入框焦点，输入法立刻收起，
 * 整块 Composer 跟着 imePadding 掉下去，菜单才出现——键盘开着点加号时会整栏瞬移。
 * 顶栏模型菜单同样这么处理。
 */
@Composable
private fun AttachmentMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onCreateSlides: (() -> Unit)?,
    onOpenSlidesLibrary: (() -> Unit)?,
    slidesActive: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        AttachmentMenuItem(
            icon = Icons.Filled.PhotoCamera,
            label = "拍照",
            onClick = {
                onDismiss()
                onTakePhoto()
            },
        )
        AttachmentMenuItem(
            icon = Icons.Filled.Image,
            label = "图片",
            onClick = {
                onDismiss()
                onPickImages()
            },
        )
        AttachmentMenuItem(
            icon = Icons.Filled.Folder,
            label = "文件",
            onClick = {
                onDismiss()
                onPickFiles()
            },
        )
        if (onCreateSlides != null || onOpenSlidesLibrary != null) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = cs.outlineVariant,
            )
        }
        if (onCreateSlides != null) AttachmentMenuItem(
            icon = if (slidesActive) Icons.Filled.Close else Icons.Outlined.Slideshow,
            label = if (slidesActive) "退出制作 PPT" else "制作 PPT",
            tint = cs.onSurfaceVariant,
            onClick = { onDismiss(); onCreateSlides() },
        )
        if (onOpenSlidesLibrary != null) AttachmentMenuItem(
            icon = Icons.Outlined.CollectionsBookmark,
            label = "我的演示文稿",
            onClick = { onDismiss(); onOpenSlidesLibrary() },
        )
    }
}

@Composable
private fun AttachmentMenuItem(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
            )
        },
        onClick = onClick,
    )
}

/** 待发送图片条：上传中转圈、失败标红（可重试时点一下重试），右侧叉可移除。 */
@Composable
private fun PendingAttachmentRow(files: List<FileInfo>, onRemove: (String) -> Unit, onRetry: ((String) -> Unit)?) {
    val colorScheme = MaterialTheme.colorScheme
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(files, key = { it.id }) { file ->
            val retry = onRetry?.takeIf { file.uploadStatus == UploadStatus.FAILED }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .clickable(enabled = retry != null, role = Role.Button) { retry?.invoke(file.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (file.uploadStatus == UploadStatus.UPLOADING) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                val problem = when (file.uploadStatus) {
                    UploadStatus.FAILED -> if (retry != null) "重试" else "失败"
                    UploadStatus.MISSING -> "不可用"
                    else -> null
                }
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (problem != null) colorScheme.error else colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 120.dp),
                )
                if (problem != null) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = problem,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorScheme.error,
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "移除",
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(),
                        ) { onRemove(file.id) },
                    tint = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@Composable
private fun PersonaChip(
    persona: Persona?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(cs.primary.copy(alpha = 0.14f))
            .border(1.dp, cs.primary.copy(alpha = 0.32f), shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = PersonaIcons.resolve(persona?.icon),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = cs.primary,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = persona?.name ?: "通用助手",
            color = cs.primary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = cs.primary,
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SendModeSheet(
    queueFirst: Boolean,
    onSetDefault: ((Boolean) -> Unit)?,
    onDismiss: () -> Unit,
    onSend: (Boolean) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surface) {
        for (queue in listOf(false, true)) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text(if (queue) "加入队列" else "插队引导")
                        Text(
                            if (queue) "当前任务结束后按顺序发送" else "优先交给当前任务处理",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(if (queue) Icons.Filled.Schedule else Icons.AutoMirrored.Filled.Send, null) },
                trailingIcon = { if (queue == queueFirst) Icon(Icons.Filled.Check, "默认", tint = MaterialTheme.colorScheme.primary) },
                onClick = { onSend(queue) },
            )
        }
        if (onSetDefault != null) {
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (queueFirst) "各端默认改为「插队引导」" else "各端默认改为「加入队列」") },
                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                onClick = { onDismiss(); onSetDefault(!queueFirst) },
            )
        }
    }
}
