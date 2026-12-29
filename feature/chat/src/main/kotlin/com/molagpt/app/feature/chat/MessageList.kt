package com.molagpt.app.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.molagpt.app.core.render.RetryBar
import com.molagpt.app.core.render.MolaMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.molagpt.app.core.markdown.MdBlock
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ContextCompactionMark
import com.molagpt.app.core.model.ContextCompactionProgress
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.MessageStats
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.REMOTE_PREVIEW_KEY
import com.molagpt.app.core.model.Role
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.model.SourceReference
import com.molagpt.app.core.model.ToolStatus
import com.molagpt.app.core.storage.EditSnapshots
import com.molagpt.app.core.render.LocalCitationSources
import com.molagpt.app.core.render.LocalFaviconRenderer
import com.molagpt.app.core.render.LocalMarkdownImageRenderer
import com.molagpt.app.core.render.MarkdownRenderScheduler
import com.molagpt.app.core.render.MarkdownBlockView
import com.molagpt.app.core.render.RenderCache
import com.molagpt.app.core.render.visual.SlidesCardView
import com.molagpt.app.core.storage.RetryAttempts
import com.molagpt.app.feature.file.RemoteFavicon
import com.molagpt.app.feature.file.RemoteImage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
internal fun MessageList(
    messages: List<ChatMessage>,
    spend: com.molagpt.app.core.storage.ConversationSpend? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    bottomOverlayPadding: Dp = 0.dp,
    onRegenerate: () -> Unit = {},
    onBranch: ((String) -> Unit)? = null,
    onLoadFull: ((String) -> Unit)? = null,
    onAccountSecurity: () -> Unit = {},
    onViewUsage: (() -> Unit)? = null,
    onSignIn: () -> Unit = {},
    onSwitchModel: () -> Unit = {},
    onRegenerateWithModel: (ProviderModel) -> Unit = {},
    onEditUser: (String) -> Unit = {},
    onEditAssistant: (String) -> Unit = {},
    canEdit: Boolean = true,
    /** 编辑回答仅 BYOK 会话开放；用户消息编辑不受此限。 */
    canEditAssistant: Boolean = false,
    models: List<ProviderModel> = emptyList(),
    onNavVersion: (String, Int) -> Unit = { _, _ -> },
    onNavEditSnapshot: (String, Int) -> Unit = { _, _ -> },
    /** 上下文压缩记录，显示在各自发生的时间点。 */
    compactions: List<ContextCompactionMark> = emptyList(),
    /** 正在进行的压缩。 */
    compacting: ContextCompactionProgress? = null,
    onCancelCompaction: () -> Unit = {},
    /** 全屏阅读；为空时不提供「选择」入口。 */
    reader: AssistantReaderState? = null,
    /** 选中文字后菜单里的「引用」；为空时不提供。 */
    onQuote: ((String) -> Unit)? = null,
    /** 远程对话页只读：回答由电脑生成，这里不提供重新生成。 */
    canRegenerate: Boolean = true,
    /** 仅手机本地的官方会话展示演示文稿产物卡（BYOK 与远程电脑页关闭）。 */
    allowSlidesCards: Boolean = false,
    pauseAutoFollow: Boolean = false,
    /** 列表最上方的一项（如「加载历史消息」），随内容滚动。 */
    header: (@Composable () -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    // 行号换算：有表头时第 0 项是表头，消息行从 1 开始。
    val headerItems = if (header != null) 1 else 0
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val textToolbar = LocalTextToolbar.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val selectableMessages = remember(messages) {
        messages.filter { it.role == Role.ASSISTANT && !it.isStreaming }.associateBy(ChatMessage::messageId)
    }
    /** [rowKey] 是双击的那一行，阅读层优先以它对齐。 */
    val selectMessage: (String, String?) -> Unit = { messageId, rowKey ->
        val message = selectableMessages[messageId]
        if (reader != null && message != null) {
            textToolbar.hide()
            focusManager.clearFocus()
            keyboard?.hide()
            scope.launch {
                awaitImeHidden { ime.getBottom(density) }
                reader.open(message, rowKey)
            }
        }
    }
    /** 正文行：阅读层接管时隐藏，并登记位置供阅读层对齐。 */
    fun Modifier.readerTracked(key: String): Modifier = if (reader == null) this else this
        .graphicsLayer { alpha = if (key in reader.hiddenKeys) 0f else 1f }
        .onGloballyPositioned { reader.rowTops[key] = it.positionInRoot().y }
    var autoFollow by remember { mutableStateOf(true) }
    StreamRenderPacingEffect(messages.any(ChatMessage::isStreaming))
    val renderRequests = remember { Channel<MessageRenderRequest>(Channel.CONFLATED) }
    val renderRequest = MessageRenderRequest(messages, models, canEdit, canEditAssistant, allowSlidesCards, compactions, compacting)
    SideEffect {
        renderRequests.trySend(renderRequest)
    }
    DisposableEffect(renderRequests) {
        onDispose { renderRequests.close() }
    }
    val initialRows = remember(renderRequests) {
        val initialModelNameOf: (String) -> String = { id ->
            models.firstOrNull { it.id == id }?.displayName ?: id
        }
        messages.toMessageRows(
            parseMarkdown = false,
            modelDisplayNameOf = initialModelNameOf,
            canEditUser = canEdit,
            canEditAssistant = canEditAssistant,
            allowSlidesCards = allowSlidesCards,
            compactions = compactions,
            compacting = compacting,
        )
    }
    val rows by produceState(
        initialValue = initialRows,
        key1 = renderRequests,
    ) {
        var renderedRequest: MessageRenderRequest? = null
        for (latest in renderRequests) {
            if (latest == renderedRequest) continue
            val modelNameOf: (String) -> String = { id ->
                latest.models.firstOrNull { it.id == id }?.displayName ?: id
            }
            val renderedRows = withContext(MarkdownRenderScheduler.dispatcher) {
                latest.messages.toMessageRows(
                    parseMarkdown = true,
                    modelDisplayNameOf = modelNameOf,
                    canEditUser = latest.canEdit,
                    canEditAssistant = latest.canEditAssistant,
                    allowSlidesCards = latest.allowSlidesCards,
                    compactions = latest.compactions,
                    compacting = latest.compacting,
                )
            }
            renderedRequest = latest
            value = renderedRows
        }
    }

    if (reader != null) {
        val overlapPx = with(density) { 24.dp.toPx() }
        SideEffect {
            reader.listState = listState
            reader.rows = rows
            reader.density = density.density
            reader.overlapDistancePx = overlapPx
        }
    }

    // 贴底判定的容差。原来写死 48 **像素**——在 3x 屏上只有 16dp，手指停在离底一点点的地方
    // 就判成「没贴底」，跟随再也不恢复。改成按密度换算的 dp，手感才和屏幕无关。
    val bottomThresholdPx = with(LocalDensity.current) { 32.dp.roundToPx() }

    var openedCompaction by remember { mutableStateOf<ContextCompactionMark?>(null) }
    openedCompaction?.let { mark ->
        ContextCompactionSheet(
            mark = mark,
            coveredMessages = messages.indexOfFirst { it.messageId == mark.anchorMessageId }
                .takeIf { it >= 0 }
                ?.plus(1),
            onDismiss = { openedCompaction = null },
        )
    }

    // 跟随判定必须绑在**用户手势**上。别拿 isScrollInProgress 当手势的代理——它由
    // ScrollableState.scroll{} 的互斥锁驱动，程序滚动同样会置位（scrollToBottom 自己、统计卡展开时的
    // bringIntoView 都算）。一旦某次程序滚动跨了帧，snapshotFlow 就会在中途采到「正在滚 + 还没贴底」，
    // 把跟随意图误关掉；而且滚完也不会恢复——更新被 if(scrolling) 挡住，滚动结束那一刻不做任何处理。
    // 表现就是内容越高越容易「跟丢」，视角卡住不动（工具卡一次涨几百 dp 时最容易复现）。
    //
    // DragInteraction 只有真实拖拽才产生，程序滚动不发，用它当闸门就没有误判。
    // 闸门保持到滚动**完全停下**为止，这样抬手后的惯性滑行也算用户主导——一甩到底同样能恢复跟随。
    var userScrolling by remember { mutableStateOf(false) }
    // 从轮次条跳过去的那一轮，在用户自己动手滚之前一直算作「当前轮」：跳到靠后的轮次时列表
    // 会顶到底，按阅读线算出来的会是更后面的一轮，而不是用户点的那一轮。
    var pinnedTurn by remember { mutableIntStateOf(-1) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    userScrolling = true
                    pinnedTurn = -1
                }
                // 抬手/取消时如果已经不在滚（没有惯性可跟），立刻关闸。
                // 兜底而已：正常情况由下面「滚动停下」那一路关闸，那条才覆盖得到惯性滑行。
                // 少了这句，一次没产生任何滚动的拖拽会把闸门永久卡在开启状态。
                is DragInteraction.Stop, is DragInteraction.Cancel ->
                    if (!listState.isScrollInProgress) userScrolling = false
                else -> Unit
            }
        }
    }
    LaunchedEffect(listState, pauseAutoFollow) {
        snapshotFlow { listState.isScrollInProgress to listState.isAtBottom(bottomThresholdPx) }
            .collect { (scrolling, atBottom) ->
                if (!userScrolling) return@collect
                if (!pauseAutoFollow) autoFollow = atBottom
                if (!scrolling) userScrolling = false
            }
    }

    var unreadReport by remember(messages.firstOrNull()?.sessionId) { mutableStateOf(false) }
    var lastSeenMessageId by remember { mutableStateOf<String?>(null) }
    val lastMessage = messages.lastOrNull()
    // 切换版本 / 编辑分支时的视口锚定：记录切换栏当前屏幕纵坐标，新分支排版完成后把切换栏滚回原位，
    // 避免两个版本长短相差很大时按钮跳出手指位置（参考 chat-demo MessageList）。
    val switcherRowTops = remember { HashMap<String, Float>() }
    var pendingAnchor by remember { mutableStateOf<SwitcherAnchor?>(null) }
    // 以排好版的行为准触发跟随：行在后台异步排版，按消息变化去滚，滚到的是还没长高的旧布局，
    // 总慢一拍；电脑对话逐字放出时 updatedAt 不变，按消息签名判断则完全不跟。
    // 队列和审批卡也会改变可阅读高度，即使末条回答的内容没有变化。
    LaunchedEffect(rows, pauseAutoFollow, bottomOverlayPadding) {
        // 编辑期间保留卡片所在的视口，后台回复继续在原对话更新。
        if (pauseAutoFollow) {
            lastSeenMessageId = lastMessage?.messageId
            autoFollow = false
            return@LaunchedEffect
        }
        if (lastMessage == null || rows.isEmpty()) {
            pendingAnchor = null
            return@LaunchedEffect
        }
        val anchor = pendingAnchor
        if (anchor != null && !lastMessage.isStreaming) {
            val targetIdx = when (anchor.kind) {
                SwitcherAnchor.Kind.RETRY -> rows.indexOfFirst {
                    it is MessageListRow.Retry && it.key == anchor.rowKey && it.current != anchor.beforeCurrent
                }
                SwitcherAnchor.Kind.EDIT_BRANCH -> rows.indexOfFirst {
                    it is MessageListRow.EditBranch && it.current != anchor.beforeCurrent
                }
            }
            if (targetIdx >= 0) {
                lastSeenMessageId = lastMessage.messageId
                pendingAnchor = null
                val targetKey = rows[targetIdx].key
                val itemIndex = targetIdx + headerItems
                // 等两帧让新行完成测量与 onGloballyPositioned 坐标回调。
                withFrameNanos { }
                withFrameNanos { }
                if (listState.layoutInfo.visibleItemsInfo.none { it.key == targetKey }) {
                    listState.scrollToItem(itemIndex)
                    withFrameNanos { }
                    withFrameNanos { }
                }
                // 最多校准 3 帧：长分支切回短分支时，上方刚滚入视口的项可能在此帧才完成真实高度测量，
                // 单次 scrollBy 会按估算高度偏移，多校一帧即可严丝合缝回到原位。
                repeat(3) {
                    val currentTop = switcherRowTops[targetKey] ?: return@repeat
                    val delta = currentTop - anchor.anchorTopPx
                    if (abs(delta) <= 1f) return@repeat
                    val consumed = listState.scrollBy(delta)
                    if (abs(consumed) < 0.5f) return@repeat
                    withFrameNanos { }
                }
            }
            // 等待 Room 推送新分支期间不要误触发 scrollToBottom。
            return@LaunchedEffect
        }
        if (lastMessage.isStreaming) {
            pendingAnchor = null
        }
        if (lastMessage.messageId != lastSeenMessageId) {
            val previous = lastSeenMessageId
            lastSeenMessageId = lastMessage.messageId
            if (!autoFollow && previous != null) {
                val start = messages.indexOfLast { it.messageId == previous }
                if (start >= 0 && messages.subList(start + 1, messages.size).any { it.metadata["dispatch_report"] == "1" })
                    unreadReport = true
                if (unreadReport && lastMessage.role != Role.USER) return@LaunchedEffect
            }
            unreadReport = false
            autoFollow = true
            pinnedTurn = -1
            listState.scrollToBottom()
        } else if (autoFollow && !userScrolling) {
            listState.scrollToBottom()
        }
    }

    // 「回到最新」按钮的出现条件：末项底边还在视口下方超过三分之一屏，或者末项压根没进视口。
    // 用比例而不是固定 dp——同样的绝对距离在小屏上是"远得看不见"，在平板上只是"差一点"。
    val showJumpToBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.visibleItemsInfo.isEmpty()) return@derivedStateOf false
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            listState.distanceToBottomPx() > viewport / 3
        }
    }

    val turns = remember(messages) { messages.toTurnMarks() }
    val turnOfMessage = remember(messages) {
        val map = HashMap<String, Int>(messages.size)
        var turn = -1
        for (message in messages) {
            if (message.role == Role.USER) turn++
            map[message.messageId] = turn
        }
        map
    }
    val currentRows by rememberUpdatedState(rows)
    val currentTurns by rememberUpdatedState(turns)
    val currentTurnOfMessage by rememberUpdatedState(turnOfMessage)
    // 「正在读」的那一轮：顶栏下方这条线压着的行属于哪一轮。贴底时就是最后一轮。
    val readingLinePx = with(density) { 16.dp.roundToPx() }
    val activeTurn by remember {
        derivedStateOf {
            val turnCount = currentTurns.size
            when {
                turnCount == 0 -> -1
                pinnedTurn in 0 until turnCount -> pinnedTurn
                listState.isAtBottom(bottomThresholdPx) -> turnCount - 1
                else -> listState.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.offset + it.size > readingLinePx }
                    ?.let { currentRows.getOrNull(it.index - headerItems)?.ownerMessageId }
                    ?.let { currentTurnOfMessage[it] }
                    ?: -1
            }
        }
    }
    // 轮次条只在用户亲手滚动或按住它时浮现，停下 1.5 秒后淡出。不能看 isScrollInProgress：
    // 流式输出时的贴底跟随也是程序滚动，每来一段字它都会亮一下。
    var scrubbing by remember { mutableStateOf(false) }
    var railShown by remember { mutableStateOf(false) }
    LaunchedEffect(userScrolling, scrubbing) {
        if (userScrolling || scrubbing) {
            railShown = true
        } else {
            delay(1500)
            railShown = false
        }
    }

    CompositionLocalProvider(
        LocalMarkdownImageRenderer provides { url, imgModifier ->
            RemoteImage(url, imgModifier)
        },
        LocalFaviconRenderer provides { url, imgModifier ->
            RemoteFavicon(url, imgModifier)
        },
    ) {
        QuoteMenu(onQuote) { quoteMenu ->
        Box(modifier = modifier.fillMaxSize().then(quoteMenu)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (reader == null) Modifier
                    else Modifier.onGloballyPositioned {
                        reader.listContentTop = it.positionInRoot().y + listState.layoutInfo.beforeContentPadding
                    },
                )
                .layout { measurable, constraints ->
                    // 在滚动开始和结束时刷新列表测量，避免首轮滚动绘制旧的消息行位置。
                    listState.isScrollInProgress
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                },
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.Top,
        ) {
            if (header != null) item(key = "list-header", contentType = "list-header") { header() }
            items(
                items = rows,
                key = { it.key },
                contentType = { it.contentType },
            ) { row ->
                val rowModifier = Modifier
                    .fillMaxWidth()
                    .padding(top = row.topPaddingDp.dp)
                when (row) {
                    is MessageListRow.User -> MessageBubble(message = row.message, modifier = rowModifier)
                    is MessageListRow.Pending -> if (com.molagpt.app.core.render.remoteAgentIcon(row.text) != null) {
                        androidx.compose.foundation.layout.Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                            com.molagpt.app.core.render.RemoteAgentIcon(row.text, Modifier.padding(end = 6.dp).size(18.dp))
                            AssistantPendingText(row.text, Modifier)
                        }
                    } else AssistantPendingText(row.text, rowModifier)
                    is MessageListRow.ToolGroup -> ToolCallGroupRenderer(row.fragments, rowModifier)
                    is MessageListRow.ProcessTimeline -> CompositionLocalProvider(
                        LocalCitationSources provides row.citationSources,
                    ) {
                        ProcessTimelineRenderer(
                            timelineKey = row.key,
                            steps = row.steps,
                            streaming = row.streaming,
                            hasFollowingBody = row.hasFollowingBody,
                            messageStopped = row.messageStopped,
                            modifier = rowModifier,
                        )
                    }
                    is MessageListRow.SlidesCard -> {
                        val actions = LocalServerToolActions.current
                        val confirmed = actions?.slidesSummaries?.get(row.slidesId)
                        val merged = remember(row.slidesId, row.title, row.slideCount, row.revision, confirmed) {
                            val base = SlidesPresentationSummary(
                                id = row.slidesId,
                                title = row.title,
                                slideCount = row.slideCount,
                                revision = row.revision,
                            )
                            confirmed?.let { base.mergeWith(it) } ?: base
                        }
                        val openSlides = actions?.openSlides
                        if (openSlides != null) {
                            DisposableEffect(actions, row.key) {
                                onDispose { actions.slidesCardCoordinates.remove(row.key) }
                            }
                            Box(rowModifier) {
                                SlidesCardView(
                                    title = merged.title,
                                    slideCount = merged.slideCount,
                                    exporting = actions.exportingSlidesId == row.slidesId,
                                    exportLabel = actions.exportProgressLabel,
                                    onPrepare = actions.prepareSlides,
                                    onOpen = { openSlides(row.slidesId, row.key) },
                                    // 聊天卡导出云端最新版（revision = null）。
                                    onShare = actions.shareSlides?.let { fn -> { fn(row.slidesId, merged.title, null) } },
                                    onSave = actions.saveSlides?.let { fn -> { fn(row.slidesId, merged.title, null) } },
                                    modifier = Modifier.onGloballyPositioned {
                                        actions.slidesCardCoordinates[row.key] = it
                                    },
                                )
                            }
                        }
                    }
                    is MessageListRow.Fragment -> CompositionLocalProvider(
                        LocalCitationSources provides row.citationSources,
                    ) {
                        val body = row.fragment.isAssistantBodyText()
                        val errorAction = (row.fragment as? MessageFragment.Error)?.action
                        val recovery = when (errorAction) {
                            "account_security" -> onAccountSecurity
                            "view_usage" -> onViewUsage
                            "sign_in" -> onSignIn
                            "switch_model" -> onSwitchModel
                            "retry" -> onRegenerate.takeIf {
                                canRegenerate && messages.lastOrNull { it.role == Role.ASSISTANT }?.let {
                                    it.messageId == row.messageId && it.metadata["remoteAgent"] != "true"
                                } == true
                            }
                            else -> null
                        }
                        FragmentRenderer(
                            fragment = row.fragment,
                            onRequestErrorAction = recovery,
                            modifier = rowModifier
                                .then(if (body) Modifier.readerTracked(row.key) else Modifier)
                                .onAssistantTextDoubleTap(
                                    messageId = row.messageId,
                                    enabled = reader != null && body && selectableMessages.containsKey(row.messageId),
                                    onDoubleTap = { selectMessage(row.messageId, row.key) },
                                ),
                            streamingTail = row.streamingTail,
                        )
                    }
                    is MessageListRow.AssistantText -> CompositionLocalProvider(
                        LocalCitationSources provides row.citationSources,
                    ) {
                        SelectionContainer(
                            modifier = rowModifier
                                .readerTracked(row.key)
                                .onAssistantTextDoubleTap(
                                    messageId = row.messageId,
                                    enabled = reader != null && selectableMessages.containsKey(row.messageId),
                                    onDoubleTap = { selectMessage(row.messageId, row.key) },
                                ),
                        ) {
                            Column {
                                row.blocks.forEachIndexed { index, block ->
                                    // 渐隐只加在最后一个 block 上：整段套会把每个段落的行尾都淡掉。
                                    val tail = row.streamingTail && index == row.blocks.lastIndex
                                    MarkdownBlockView(
                                        block = block,
                                        modifier = Modifier.fillMaxWidth(),
                                        tailFade = tail,
                                        // 网页代码块「卡片 / 代码」的单独切换按这个键记在对话页里，
                                        // 滚出屏幕再回来不丢。
                                        blockKey = "${row.messageId}:${row.fragmentId}:$index",
                                    )
                                }
                            }
                        }
                    }
                    is MessageListRow.StreamingPlaceholder -> AssistantStreamingPlaceholder(rowModifier)
                    is MessageListRow.Children -> {
                        val links = LocalSubagentLinks.current
                        Column(rowModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val available = row.ids.filter { it in (links?.available ?: emptySet()) }
                            if (available.isNotEmpty()) links?.inlineRow?.invoke(available)
                            row.tools.filter { it.agentId !in available }.forEach { FragmentRenderer(it) }
                        }
                    }
                    is MessageListRow.Stats -> MessageStatsRow(row.stats, rowModifier, spend)
                    is MessageListRow.Actions -> Box(
                        modifier = rowModifier,
                        contentAlignment = if (row.alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                    ) {
                        MessageActionBar(
                            onCopy = { clipboard.setText(AnnotatedString(row.text)) },
                            showCopy = row.text.isNotBlank(),
                            preview = row.preview,
                            onLoadFull = if (onLoadFull != null) ({ onLoadFull(row.messageId) }) else null,
                            onBranch = if (row.editsAssistant && onBranch != null) ({ onBranch(row.messageId) }) else null,
                            onSelect = if (reader != null && selectableMessages.containsKey(row.messageId)) {
                                { selectMessage(row.messageId, null) }
                            } else {
                                null
                            },
                            onRegenerate = if (row.canRegenerate && canRegenerate) onRegenerate else null,
                            onEdit = if (row.canEdit) {
                                { if (row.editsAssistant) onEditAssistant(row.messageId) else onEditUser(row.messageId) }
                            } else {
                                null
                            },
                            regenerateModels = if (row.canRegenerate && canRegenerate) models else emptyList(),
                            onRegenerateWithModel = onRegenerateWithModel,
                        )
                    }
                    is MessageListRow.Retry -> RetryBar(
                        current = row.current,
                        total = row.total,
                        enabled = canEdit,
                        onPrev = {
                            switcherRowTops[row.key]?.let { top ->
                                pendingAnchor = SwitcherAnchor(SwitcherAnchor.Kind.RETRY, row.key, row.current, top)
                            }
                            autoFollow = false
                            pinnedTurn = -1
                            onNavVersion(row.messageId, -1)
                        },
                        onNext = {
                            switcherRowTops[row.key]?.let { top ->
                                pendingAnchor = SwitcherAnchor(SwitcherAnchor.Kind.RETRY, row.key, row.current, top)
                            }
                            autoFollow = false
                            pinnedTurn = -1
                            onNavVersion(row.messageId, 1)
                        },
                        modifier = rowModifier.onGloballyPositioned {
                            switcherRowTops[row.key] = it.positionInRoot().y
                        },
                    )
                    is MessageListRow.EditBranch -> Box(
                        modifier = rowModifier.onGloballyPositioned {
                            switcherRowTops[row.key] = it.positionInRoot().y
                        },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        RetryBar(
                            current = row.current,
                            total = row.total,
                            enabled = canEdit,
                            onPrev = {
                                switcherRowTops[row.key]?.let { top ->
                                    pendingAnchor = SwitcherAnchor(SwitcherAnchor.Kind.EDIT_BRANCH, row.key, row.current, top)
                                }
                                autoFollow = false
                                pinnedTurn = -1
                                onNavEditSnapshot(row.messageId, -1)
                            },
                            onNext = {
                                switcherRowTops[row.key]?.let { top ->
                                    pendingAnchor = SwitcherAnchor(SwitcherAnchor.Kind.EDIT_BRANCH, row.key, row.current, top)
                                }
                                autoFollow = false
                                pinnedTurn = -1
                                onNavEditSnapshot(row.messageId, 1)
                            },
                        )
                    }
                    is MessageListRow.Compaction -> ContextCompactionLine(
                        mark = row.mark,
                        progress = row.progress,
                        onOpen = { openedCompaction = it },
                        onCancel = onCancelCompaction,
                        modifier = rowModifier,
                    )
                }
            }
        }
        if (turns.size >= TURN_RAIL_MIN_TURNS) {
            TurnRail(
                turns = turns,
                activeIndex = activeTurn,
                visible = railShown && reader?.visible != true,
                onScrubbingChange = { scrubbing = it },
                onScrub = { index ->
                    val id = turns.getOrNull(index)?.messageId
                    val rowIndex = rows.indexOfFirst { it is MessageListRow.User && it.message.messageId == id }
                    if (rowIndex >= 0) {
                        autoFollow = false
                        pinnedTurn = index
                        scope.launch { listState.scrollToItem(rowIndex + headerItems) }
                    }
                },
                modifier = Modifier.padding(
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding(),
                ),
            )
        }
        LaunchedEffect(autoFollow) { if (autoFollow) unreadReport = false }
        JumpToBottomButton(
            visible = showJumpToBottom || unreadReport,
            report = unreadReport,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomOverlayPadding + 16.dp),
            onClick = {
                // 点一下 = 明确表达「我要看最新的」，所以顺手把跟随打开：
                // 之后的流式增长会继续贴底，不用再点第二次。
                autoFollow = true
                scope.launch { listState.scrollToBottom(animated = true) }
            },
        )
        }
        }
    }
}

/** 视线离最新内容太远时浮出的「回到最新」圆钮。 */
@Composable
private fun JumpToBottomButton(
    visible: Boolean,
    report: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(MolaMotion.standard()) + scaleIn(MolaMotion.emphasized(), initialScale = 0.8f),
        exit = fadeOut(MolaMotion.standard()) + scaleOut(MolaMotion.standard(), targetScale = 0.8f),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)),
            shadowElevation = 4.dp,
        ) {
            if (report) androidx.compose.material3.Text("↓  新回报", Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelMedium)
            else Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = "回到最新消息",
                modifier = Modifier.padding(6.dp).size(22.dp),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListState.isAtBottom(thresholdPx: Int = 48): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    if (last.index < info.totalItemsCount - 1) return false
    return last.offset + last.size <= info.viewportEndOffset - info.afterContentPadding + thresholdPx
}

/**
 * 视线离「最新内容」有多远（px）。末项还没进视口就返回 [Int.MAX_VALUE]——
 * 下面整整还有一项没看到，谈不上「差一点点」。
 */
private fun androidx.compose.foundation.lazy.LazyListState.distanceToBottomPx(): Int {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return 0
    if (last.index < info.totalItemsCount - 1) return Int.MAX_VALUE
    return (last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)).coerceAtLeast(0)
}

private suspend fun androidx.compose.foundation.lazy.LazyListState.scrollToBottom(animated: Boolean = false) {
    val lastIndex = (layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
    // 先跳到末项（确保它被测量），再把末项底边顶到视口底边——
    // 处理「末项比视口高时只显示顶部」与 contentPadding，避免流式增长时最新一行被顶到视口下方。
    if (animated) animateScrollToItem(lastIndex) else scrollToItem(lastIndex)
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull { it.index == lastIndex } ?: return
    val overshoot = last.offset + last.size - (info.viewportEndOffset - info.afterContentPadding)
    if (overshoot > 0) {
        if (animated) animateScrollBy(overshoot.toFloat()) else scrollBy(overshoot.toFloat())
    }
}

private data class SwitcherAnchor(
    val kind: Kind,
    val rowKey: String,
    val beforeCurrent: Int,
    val anchorTopPx: Float,
) {
    enum class Kind { RETRY, EDIT_BRANCH }
}

private data class MessageRenderRequest(
    val messages: List<ChatMessage>,
    val models: List<ProviderModel>,
    val canEdit: Boolean,
    val canEditAssistant: Boolean,
    val allowSlidesCards: Boolean,
    val compactions: List<ContextCompactionMark>,
    val compacting: ContextCompactionProgress?,
)

internal sealed interface MessageListRow {
    val key: String
    val topPaddingDp: Int
    val contentType: String

    data class User(
        val message: ChatMessage,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = message.messageId
        override val contentType = "user"
    }

    data class Pending(
        val messageId: String,
        val text: String,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:pending"
        override val contentType = "assistant-pending"
    }

    data class Fragment(
        val messageId: String,
        val fragment: MessageFragment,
        val streamingTail: Boolean,
        /** 同条消息的联网来源，供正文里的引用角标解编号。 */
        val citationSources: List<SourceReference> = emptyList(),
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:fragment:${fragment.id}"
        override val contentType = fragment::class.simpleName ?: "fragment"
    }

    /** 连续联网搜索仅在展示层合为一行；原始 ToolCall fragments 仍各自保留。 */
    data class ToolGroup(
        val messageId: String,
        val fragments: List<MessageFragment.ToolCall>,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:tool-group:${fragments.first().id}"
        override val contentType = "tool-group"
    }

    /** 思考与工具调用的统一时间线：底层 fragment 保持原样，展示层聚合成一条可折叠过程轨迹。 */
    data class ProcessTimeline(
        val messageId: String,
        val firstFragmentId: String,
        val steps: List<ProcessTimelineStep>,
        val streaming: Boolean,
        val hasFollowingBody: Boolean,
        val messageStopped: Boolean,
        val citationSources: List<SourceReference> = emptyList(),
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:timeline:$firstFragmentId"
        override val contentType = "process-timeline"
    }

    /** 演示文稿产物卡：单条助手回答内同一文稿仅出一张，跟随最后一次成功创建/修改。 */
    data class SlidesCard(
        val messageId: String,
        val slidesId: String,
        val title: String?,
        val slideCount: Int?,
        val revision: Int?,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:slides:$slidesId"
        override val contentType = "slides-card"
    }

    /** 助手正文：单个 Text fragment 解析出的全部 markdown block，合并渲染以支持跨段选择。 */
    data class AssistantText(
        val messageId: String,
        val fragmentId: String,
        val blocks: List<MdBlock>,
        /** 是否是流式中消息的最后一个正文片段（尾部渐隐只作用于它）。 */
        val streamingTail: Boolean,
        /** 同条消息的联网来源，供正文里的引用角标解编号。 */
        val citationSources: List<SourceReference> = emptyList(),
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:text:$fragmentId"
        override val contentType = "assistant-text"
    }

    data class StreamingPlaceholder(
        val messageId: String,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:streaming"
        override val contentType = "streaming"
    }

    /** 单次请求的 token / 速度统计（仅 BYOK、且用户没关掉显示时才生成此行）。 */
    data class Stats(
        val messageId: String,
        val stats: MessageStats,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:stats"
        override val contentType = "stats"
    }

    data class Children(
        val messageId: String, val ids: List<String>, override val topPaddingDp: Int,
        val tools: List<MessageFragment.ToolCall> = emptyList(),
    ) : MessageListRow {
        override val key = "$messageId:children:${ids.first()}"
        override val contentType = "children"
    }

    /** 消息下方操作栏（复制 / 编辑 / 重新生成）。 */
    data class Actions(
        val messageId: String,
        val text: String,
        val canRegenerate: Boolean,
        val preview: String? = null,
        val canEdit: Boolean = false,
        /** 编辑的是助手回答：改写后存成一个新版本，不重新请求模型。 */
        val editsAssistant: Boolean = false,
        val alignEnd: Boolean = false,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:actions"
        override val contentType = "actions"
    }

    /** 重试版本切换栏（‹ n/m ›，仅最新助手消息且版本>1）。 */
    data class Retry(
        val messageId: String,
        val current: Int,
        val total: Int,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:retry"
        override val contentType = "retry"
    }

    /** 用户消息的编辑分支切换条；与助手重试版本共用 [RetryBar] 样式。 */
    data class EditBranch(
        val messageId: String,
        val current: Int,
        val total: Int,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "$messageId:branch"
        override val contentType = "branch"
    }

    /**
     * 上下文压缩：进行中时 [mark] 为 null、[progress] 非空，完成后换成记录。
     * 两种状态共用同一个 key（即检查点 id），完成时这一行原地变化，而不是换一行。
     */
    data class Compaction(
        val id: String,
        val mark: ContextCompactionMark?,
        val progress: ContextCompactionProgress?,
        override val topPaddingDp: Int,
    ) : MessageListRow {
        override val key = "compaction:$id"
        override val contentType = "compaction"
    }
}

/** 这一行属于哪条消息；压缩记录不属于任何一条。 */
private val MessageListRow.ownerMessageId: String?
    get() = when (this) {
        is MessageListRow.User -> message.messageId
        is MessageListRow.Pending -> messageId
        is MessageListRow.Fragment -> messageId
        is MessageListRow.ToolGroup -> messageId
        is MessageListRow.ProcessTimeline -> messageId
        is MessageListRow.SlidesCard -> messageId
        is MessageListRow.AssistantText -> messageId
        is MessageListRow.StreamingPlaceholder -> messageId
        is MessageListRow.Children -> messageId
        is MessageListRow.Stats -> messageId
        is MessageListRow.Actions -> messageId
        is MessageListRow.Retry -> messageId
        is MessageListRow.EditBranch -> messageId
        is MessageListRow.Compaction -> null
    }

internal fun List<ChatMessage>.toMessageRows(
    parseMarkdown: Boolean,
    modelDisplayNameOf: (String) -> String,
    canEditUser: Boolean = true,
    canEditAssistant: Boolean = false,
    allowSlidesCards: Boolean = false,
    compactions: List<ContextCompactionMark> = emptyList(),
    compacting: ContextCompactionProgress? = null,
): List<MessageListRow> {
    val rows = ArrayList<MessageListRow>()
    val slots = placeCompactions(this, compactions)
    // 回答开始前的自动压缩：进度显示在这条回答的位置，回答本身等压缩完再出现。
    val compactingBefore = compacting
        ?.takeIf { it.running && it.reason.duringReply }
        ?.let { lastOrNull()?.takeIf { last -> last.role == Role.ASSISTANT && last.isStreaming } }
    var compactingPlaced = compacting == null || !compacting.running
    val lastAssistantId = lastOrNull { it.role == Role.ASSISTANT }?.messageId
    val lastUserId = lastOrNull { it.role == Role.USER }?.messageId
    val lastEditedUserId = lastOrNull {
        it.role == Role.USER && EditSnapshots.view(it.metadata[EditSnapshots.KEY]) != null
    }?.messageId
    var firstRowInList = true

    fun nextTopPadding(startsMessage: Boolean): Int = when {
        firstRowInList -> 0
        startsMessage -> 10
        else -> 4
    }

    fun addRow(startsMessage: Boolean, row: (Int) -> MessageListRow) {
        rows += row(nextTopPadding(startsMessage))
        firstRowInList = false
    }

    fun addCompactionRow(mark: ContextCompactionMark) {
        addRow(startsMessage = true) { top -> MessageListRow.Compaction(mark.id, mark, null, top) }
    }

    fun addCompactionProgressRow(progress: ContextCompactionProgress) {
        addRow(startsMessage = true) { top -> MessageListRow.Compaction(progress.id, null, progress, top) }
    }

    slots.leading.forEach { mark -> addCompactionRow(mark) }

    forEach { message ->
        var emittedForMessage = false
        val preview = message.metadata[REMOTE_PREVIEW_KEY]

        fun addMessageRow(row: (Int) -> MessageListRow) {
            addRow(startsMessage = !emittedForMessage, row = row)
            emittedForMessage = true
        }

        // 压缩记录排在这条消息的全部行（含操作栏）之后：它标的是「之后」，不属于这条消息。
        fun addCompactions() {
            slots.after[message.messageId]?.forEach { mark -> addCompactionRow(mark) }
        }

        slots.before[message.messageId]?.forEach { mark -> addCompactionRow(mark) }
        if (compacting != null && message.messageId == compactingBefore?.messageId) {
            addCompactionProgressRow(compacting)
            compactingPlaced = true
            if (message.fragments.isEmpty()) return@forEach
        }

        if (message.role == Role.USER) {
            addMessageRow { top -> MessageListRow.User(message, top) }
            val branches = EditSnapshots.view(message.metadata[EditSnapshots.KEY])
            val copyText = message.metadata["displayContent"]?.takeIf { it.isNotBlank() }
                ?: message.rawText.orEmpty()
            if (copyText.isNotBlank() || message.attachments.isNotEmpty()) {
                addRow(startsMessage = false) { top ->
                    MessageListRow.Actions(
                        messageId = message.messageId,
                        text = copyText,
                        canRegenerate = false,
                        preview = preview,
                        // 已有分支的、以及最后一条用户消息可编辑；中途消息不给入口，
                        // 避免在长对话里误编辑（分支条也只挂在最后被编辑的那条上）。
                        canEdit = canEditUser &&
                            (branches != null || message.messageId == lastUserId),
                        alignEnd = true,
                        topPaddingDp = top,
                    )
                }
            }
            // 与 Web 一致：分支条只显示在「最后一条被编辑过的用户消息」上。
            if (branches != null && message.messageId == lastEditedUserId) {
                addRow(startsMessage = false) { top ->
                    MessageListRow.EditBranch(
                        messageId = message.messageId,
                        current = branches.position - 1,
                        total = branches.total,
                        topPaddingDp = top,
                    )
                }
            }
            addCompactions()
            return@forEach
        }

        val assistantLabel = message.assistantHeaderLabel(modelDisplayNameOf)
        if (assistantLabel != null) {
            addMessageRow { top -> MessageListRow.Pending(message.messageId, assistantLabel, top) }
        }

        // 工具已经返回成功、但模型尚未开始下一步输出时，不另加「分析工具结果」提示；
        // 仅把当前最后一张成功工具卡在展示层继续保持为「进行中」。真实 fragment 状态不变。
        val heldToolId = message.heldToolProgressId()
        // 来源列表整条消息共用：正文里的 <ref source="N" /> 要靠它把编号解成链接，
        // 而它往往比正文晚到（后端在 [DONE] 前才发 molagpt_sources）。
        val searchResults = message.fragments.filterIsInstance<MessageFragment.SearchResult>()
        val citationSources = searchResults.flatMap { it.refs }
        // 来源片段不按到达位置渲染，一律挪到消息末尾。它是整条回答的汇总，不是发生在某个
        // 时刻的事件——BYOK 自带搜索一搜完就发来源，照原位画会夹在两张搜索卡中间，还会把
        // 「连续搜索合成一张卡」的判定切断（那个判定看的是相邻片段）。
        val bodyFragments = message.fragments.filterIndexed { index, fragment ->
            val fallback = fragment is MessageFragment.ToolCall && fragment.serverTool == null &&
                fragment.status == ToolStatus.SUCCESS && fragment.label in setOf("处理中...", "处理中…")
            val previous = if (fallback) message.fragments.subList(0, index).lastOrNull {
                it !is MessageFragment.SearchResult && (it !is MessageFragment.Text || it.markdown.isNotBlank())
            } else null
            fragment !is MessageFragment.SearchResult && !(fallback &&
                previous is MessageFragment.ToolCall && previous.name == "mcp" && previous.status != ToolStatus.RUNNING)
        }
        var fragmentIndex = 0
        val slidesCardsInMessage = HashMap<String, SlidesPresentationSummary>()

        fun emitSlidesCards(tools: List<MessageFragment.ToolCall>) {
            if (!allowSlidesCards) return
            val touchedIds = LinkedHashSet<String>()
            for (tool in tools) {
                val slidesId = tool.openableSlidesId() ?: continue
                val (parsedTitle, parsedCount) = SlidesPresentationSummary.parseToolMetadata(tool.serverTool?.metadata)
                val incoming = SlidesPresentationSummary(
                    id = slidesId,
                    title = parsedTitle,
                    slideCount = parsedCount,
                    revision = tool.serverTool?.slidesRevision,
                )
                val prev = slidesCardsInMessage[slidesId]
                val merged = prev?.mergeWith(incoming) ?: incoming
                slidesCardsInMessage[slidesId] = merged
                touchedIds += slidesId
            }
            for (slidesId in touchedIds) {
                val summary = slidesCardsInMessage[slidesId] ?: continue
                rows.removeAll { it is MessageListRow.SlidesCard && it.messageId == message.messageId && it.slidesId == slidesId }
                addMessageRow { top ->
                    MessageListRow.SlidesCard(
                        messageId = message.messageId,
                        slidesId = slidesId,
                        title = summary.title,
                        slideCount = summary.slideCount,
                        revision = summary.revision,
                        topPaddingDp = maxOf(top, 6),
                    )
                }
            }
        }

        val placed = mutableSetOf<String>()
        while (fragmentIndex < bodyFragments.size) {
            val dispatch = bodyFragments[fragmentIndex] as? MessageFragment.ToolCall
            if (dispatch != null && dispatch.isDispatch()) {
                val tools = mutableListOf<MessageFragment.ToolCall>()
                while (fragmentIndex < bodyFragments.size) {
                    val next = bodyFragments[fragmentIndex] as? MessageFragment.ToolCall ?: break
                    if (!next.isDispatch()) break
                    if (next.agentId!!.startsWith("dispatch-")) {
                        if (next.agentId !in placed) {
                            bodyFragments.filterIsInstance<MessageFragment.ToolCall>()
                                .filterTo(tools) { it.isDispatch() && it.agentId!!.startsWith("dispatch-") && placed.add(it.agentId!!) }
                        }
                    } else if (placed.add(next.agentId!!)) tools += next
                    fragmentIndex++
                    if (next.name == "server_subagents") break
                }
                if (tools.isNotEmpty()) addMessageRow { top ->
                    MessageListRow.Children(message.messageId, tools.mapNotNull { it.agentId }, top, tools)
                }
                continue
            }
            val timeline = collectProcessTimeline(bodyFragments, fragmentIndex, message, heldToolId)
            if (timeline != null) {
                if (timeline.steps.isNotEmpty()) {
                    addMessageRow { top ->
                        MessageListRow.ProcessTimeline(
                            messageId = message.messageId,
                            firstFragmentId = timeline.firstFragmentId,
                            steps = timeline.steps,
                            streaming = message.isStreaming,
                            hasFollowingBody = timeline.hasFollowingBody,
                            messageStopped = message.status == MessageStatus.STOPPED,
                            citationSources = citationSources,
                            topPaddingDp = top,
                        )
                    }
                    val timelineTools = timeline.steps.filterIsInstance<ProcessTimelineStep.Tool>().map { it.fragment }
                    emitSlidesCards(timelineTools)
                }
                fragmentIndex = timeline.nextIndex
                continue
            }
            val fragment = bodyFragments[fragmentIndex]
            // 官方链路在过程片段前后流出的空白 / 注释标记不占行，避免凭空多出一段间距。
            if (fragment is MessageFragment.Text && fragment.isVisuallyEmpty()) {
                fragmentIndex += 1
                continue
            }
            val streamingTail = message.isStreamingTail(fragment)
            if (parseMarkdown && fragment is MessageFragment.Text) {
                // 正文 markdown 的所有 block 合并进单个 row，外层套 SelectionContainer：
                // 这样跨段落可连选（长按拖拽 → 系统复制 toolbar）。拆成多行（每 block 一个 LazyColumn
                // item）会让 SelectionContainer 止于单 block，无法跨段选择。
                val blocks = if (streamingTail) {
                    RenderCache.streamingBlocks("${message.messageId}/${fragment.id}", fragment.markdown)
                } else {
                    RenderCache.blocks(fragment.markdown)
                }
                // 尾部渐隐只给「流式中消息的最后一个片段」——中间片段已定稿，跟着虚会显得没写完。
                addMessageRow { top ->
                    MessageListRow.AssistantText(
                        messageId = message.messageId,
                        fragmentId = fragment.id,
                        blocks = blocks,
                        streamingTail = streamingTail,
                        citationSources = citationSources,
                        topPaddingDp = top,
                    )
                }
            } else {
                val displayFragment = when {
                    fragment is MessageFragment.ToolCall && fragment.id == heldToolId -> fragment.copy(status = ToolStatus.RUNNING, label = fragment.serverTool?.runningLabel ?: fragment.label)
                    fragment is MessageFragment.ToolCall && !message.isStreaming && fragment.serverTool != null && fragment.status == ToolStatus.RUNNING -> fragment.copy(status = ToolStatus.CANCELLED, label = "操作已停止")
                    else -> fragment
                }
                addMessageRow { top ->
                    MessageListRow.Fragment(
                        messageId = message.messageId,
                        fragment = displayFragment,
                        streamingTail = streamingTail,
                        citationSources = citationSources,
                        topPaddingDp = top,
                    )
                }
                if (displayFragment is MessageFragment.ToolCall) {
                    emitSlidesCards(listOf(displayFragment))
                }
            }
            fragmentIndex += 1
        }

        // 来源胶囊要等这条回答写完才出现。BYOK 一搜完就把来源发下来，此时正文还在往下长，
        // 提前画出来就成了「正文中间插了一条汇总」，还会在后续搜索里跳着改数字。等写完再画，
        // 它和底下的统计行、操作栏是同一批出现的收尾信息。正文里的 <ref> 角标不受影响——
        // 那条通道靠 citationSources 解编号，来源一到就能点开。
        val sourcesSettled = message.status != MessageStatus.STREAMING &&
            message.status != MessageStatus.PENDING
        if (sourcesSettled && searchResults.isNotEmpty() && citationSources.isNotEmpty()) {
            // 多个来源片段合成一枚胶囊。同一条消息里通常只有一个（SetSources 是就地更新），
            // 合并只是为了两条链路真出现两个时不画成两枚。
            val merged = searchResults.first().copy(
                query = searchResults.mapNotNull { it.query.takeIf(String::isNotBlank) }
                    .distinct()
                    .joinToString(" / "),
                refs = citationSources,
            )
            addMessageRow { top ->
                MessageListRow.Fragment(
                    messageId = message.messageId,
                    fragment = merged,
                    streamingTail = false,
                    citationSources = citationSources,
                    topPaddingDp = top,
                )
            }
        }

        if (message.status == MessageStatus.STREAMING && message.fragments.isEmpty()) {
            addMessageRow { top -> MessageListRow.StreamingPlaceholder(message.messageId, top) }
        }
        if (message.status == MessageStatus.STOPPED && bodyFragments.all {
                it is MessageFragment.Text && it.isVisuallyEmpty()
            }
        ) {
            addMessageRow { top ->
                MessageListRow.Fragment(
                    messageId = message.messageId,
                    fragment = MessageFragment.Error(
                        id = "stopped-empty",
                        message = "已停止生成，未产生回答",
                        type = "stream_stopped",
                        action = "retry",
                    ),
                    streamingTail = false,
                    topPaddingDp = top,
                )
            }
        }

        message.metadata["remoteChildren"]?.lines()?.filterNot { it in placed }?.takeIf { it.isNotEmpty() }?.let { ids ->
            addMessageRow { top -> MessageListRow.Children(message.messageId, ids, top) }
        }

        // 助手消息（非流式、有内容）下方追加操作栏：复制 + 重新生成（仅最后一条可重新生成）。
        if (message.role == Role.ASSISTANT && message.status != MessageStatus.STREAMING &&
            message.status != MessageStatus.PENDING && emittedForMessage
        ) {
            // 重试版本切换栏：仅最新助手消息、且版本数 > 1 时显示。
            if (message.messageId == lastAssistantId) {
                val attempts = RetryAttempts.decode(message.metadata[RetryAttempts.KEY_ATTEMPTS])
                if (attempts.size > 1) {
                    val current = (message.metadata[RetryAttempts.KEY_CURRENT]?.toIntOrNull() ?: attempts.lastIndex)
                        .coerceIn(0, attempts.lastIndex)
                    addRow(startsMessage = false) { top ->
                        MessageListRow.Retry(message.messageId, current, attempts.size, top)
                    }
                }
            }
            val copyText = message.rawText
                ?: message.fragments.filterIsInstance<MessageFragment.Text>().joinToString("\n") { it.markdown }
            // 统计行排在操作栏之上：先「这次花了多少」，再「拿它做什么」。
            // durationMs 只有 ChatRepository 的 BYOK 分支会写，所以拿它当「这条属于 BYOK」的判据——
            // 光看 tokens 不行：那个键 MolaGPT 链路也会写，而官方链路按次计费，摆 token 数会误导。
            val stats = MessageStats.from(message.metadata)?.takeIf { it.durationMs != null }
            if (stats != null) {
                addRow(startsMessage = false) { top ->
                    MessageListRow.Stats(message.messageId, stats, top)
                }
            }
            if (copyText.isNotBlank() || preview != null || message.metadata["remoteAgent"] == "true") {
                addRow(startsMessage = false) { top ->
                    MessageListRow.Actions(
                        messageId = message.messageId,
                        text = copyText,
                        // 开场白是卡里写好的台词，不是模型生成的，「重新生成」对它没有意义
                        // （此时也还没有任何用户消息可供重答）。备选开场白走下面的版本栏切换。
                        preview = preview,
                        canRegenerate = message.messageId == lastAssistantId && !message.isRoleGreeting,
                        // 只给最新一条回答开编辑口子：改中途的回答不会重新生成后文，
                        // 留在那里的只会是一段和上下文对不上的历史。
                        canEdit = canEditAssistant && message.messageId == lastAssistantId,
                        editsAssistant = true,
                        topPaddingDp = top,
                    )
                }
            }
        }
        addCompactions()
    }
    if (!compactingPlaced && compacting != null) addCompactionProgressRow(compacting)

    return rows
}

/** [placeCompactions] 的结果：记录挂在哪条消息之前或之后。 */
internal class CompactionSlots(
    val leading: List<ContextCompactionMark>,
    val before: Map<String, List<ContextCompactionMark>>,
    val after: Map<String, List<ContextCompactionMark>>,
)

/**
 * 压缩记录显示在压缩发生的时间点：压缩时已有的最后一条消息之后。
 * 例外是回答开始前的自动压缩——那条回答在压缩前就建好了（正在生成中），
 * 记录要放在它前面，也就是用户消息和回答之间。
 */
internal fun placeCompactions(
    messages: List<ChatMessage>,
    marks: List<ContextCompactionMark>,
): CompactionSlots {
    if (marks.isEmpty()) return CompactionSlots(emptyList(), emptyMap(), emptyMap())
    val leading = ArrayList<ContextCompactionMark>()
    val before = HashMap<String, MutableList<ContextCompactionMark>>()
    val after = HashMap<String, MutableList<ContextCompactionMark>>()
    for (mark in marks.sortedBy { it.createdAt }) {
        val index = messages.indexOfLast { it.createdAt <= mark.createdAt }
        if (index < 0) {
            leading += mark
            continue
        }
        val message = messages[index]
        val duringThisReply = mark.reason.duringReply &&
            message.role == Role.ASSISTANT &&
            (message.isStreaming || message.updatedAt >= mark.createdAt)
        val slot = if (duringThisReply) before else after
        slot.getOrPut(message.messageId) { ArrayList() } += mark
    }
    return CompactionSlots(leading, before, after)
}

/**
 * 渐隐只给「正在写的那一段」。末尾的来源片段不算——它渲染时被挪到了最后，而且它从来不是
 * 正在写的东西；拿它当末尾会让真正在写的正文失去渐隐。
 */
internal fun ChatMessage.isStreamingTail(fragment: MessageFragment): Boolean =
    status == MessageStatus.STREAMING &&
        fragment.id == fragments.lastOrNull { it !is MessageFragment.SearchResult }?.id &&
        (fragment is MessageFragment.Text || fragment is MessageFragment.Thinking)

/**
 * 从 [startIndex] 起收集可聚合的连续联网搜索。
 * 任意正文、思考或其他工具都会形成分组边界；只有两次及以上才返回分组，
 * 单次搜索继续使用原有 ToolCall 渲染和运行中展开行为。
 */
internal fun consecutiveWebSearchTools(
    fragments: List<MessageFragment>,
    startIndex: Int,
): List<MessageFragment.ToolCall> {
    if (startIndex !in fragments.indices) return emptyList()
    val tools = fragments
        .asSequence()
        .drop(startIndex)
        .takeWhile { fragment -> fragment is MessageFragment.ToolCall && fragment.isWebSearchTool() }
        .map { it as MessageFragment.ToolCall }
        .toList()
    return tools.takeIf { it.size > 1 }.orEmpty()
}

private fun MessageFragment.ToolCall.isWebSearchTool(): Boolean =
    name == "search_web" || name == "web_search"

private fun MessageFragment.ToolCall.isDispatch() =
    agentId != null && when (name) {
        "agent_task", "spawn_agent", "server_subagents", "delegate_task", "send_message" -> true
        else -> false
    }

internal data class CollectedProcessTimeline(
    val firstFragmentId: String,
    val steps: List<ProcessTimelineStep>,
    val hasFollowingBody: Boolean,
    val nextIndex: Int,
)

/**
 * 从 [startIndex] 起收集连续的思考和工具调用，
 * 在展示层合并为单条 [MessageListRow.ProcessTimeline]。底层 fragment 顺序与数据保持不变。
 *
 * 官方链路会在思考与工具之间流出纯空白或只含 HTML 注释（如 `<!--PY_OUTPUT_END-->`）的正文片段，
 * 它们渲染出来什么也没有；夹在两段过程之间时视为透明，不切断时间线。
 */
internal fun collectProcessTimeline(
    fragments: List<MessageFragment>,
    startIndex: Int,
    message: ChatMessage,
    heldToolId: String?,
): CollectedProcessTimeline? {
    if (startIndex !in fragments.indices) return null

    fun isProcessCore(fragment: MessageFragment): Boolean =
        fragment is MessageFragment.Thinking || fragment is MessageFragment.ToolCall && !fragment.isDispatch()

    fun isBodyContent(fragment: MessageFragment): Boolean = when (fragment) {
        is MessageFragment.Text -> !fragment.isVisuallyEmpty()
        is MessageFragment.CodeBlock,
        is MessageFragment.Latex,
        is MessageFragment.Mermaid,
        is MessageFragment.Image,
        is MessageFragment.FileCard,
        -> true
        else -> false
    }

    val first = fragments[startIndex]
    if (!isProcessCore(first)) return null
    // 只有以「思考」开头的过程向后聚合工具与后续思考；
    // 先前已出现的纯工具调用（例如口播正文后的执行动作）不被后续思考倒吸。
    val startedWithThinking = first is MessageFragment.Thinking
    fun canContinueRun(fragment: MessageFragment): Boolean = when (fragment) {
        is MessageFragment.ToolCall -> !fragment.isDispatch()
        is MessageFragment.Thinking -> startedWithThinking
        else -> false
    }

    var endIndex = startIndex + 1
    while (endIndex < fragments.size) {
        val fragment = fragments[endIndex]
        if (canContinueRun(fragment)) {
            endIndex++
            continue
        }
        if (fragment is MessageFragment.Text && fragment.isVisuallyEmpty()) {
            var next = endIndex + 1
            while (next < fragments.size && (fragments[next] as? MessageFragment.Text)?.isVisuallyEmpty() == true) next++
            if (next < fragments.size && canContinueRun(fragments[next])) {
                endIndex = next
                continue
            }
        }
        break
    }

    val interrupted = message.status == MessageStatus.STOPPED || message.status == MessageStatus.ERROR
    val run = fragments.subList(startIndex, endIndex).filter(::isProcessCore)
    val steps = ArrayList<ProcessTimelineStep>()
    var i = 0
    while (i < run.size) {
        when (val fragment = run[i]) {
            is MessageFragment.Thinking -> {
                val firstId = fragment.id
                val texts = ArrayList<String>()
                var totalDuration: Long? = null
                var active = false
                while (i < run.size && run[i] is MessageFragment.Thinking) {
                    val t = run[i] as MessageFragment.Thinking
                    if (t.text.isNotBlank()) texts += t.text
                    t.durationMs?.let { ms -> totalDuration = (totalDuration ?: 0L) + ms }
                    if (message.isStreamingTail(t)) active = true
                    i++
                }
                val combined = texts.joinToString("\n\n")
                if (combined.isNotBlank() || active) {
                    steps += ProcessTimelineStep.Thinking(
                        key = "think:$firstId",
                        text = combined,
                        durationMs = totalDuration,
                        active = active,
                    )
                }
            }
            is MessageFragment.ToolCall -> {
                if (fragment.isWebSearchTool()) {
                    val firstId = fragment.id
                    val tools = ArrayList<MessageFragment.ToolCall>()
                    while (i < run.size) {
                        val candidate = run[i]
                        if (candidate is MessageFragment.ToolCall && candidate.isWebSearchTool()) {
                            tools += candidate.normalizedForDisplay(message.isStreaming, interrupted, heldToolId)
                            i++
                        } else {
                            break
                        }
                    }
                    val status = when {
                        tools.any { it.status == ToolStatus.RUNNING } -> ToolStatus.RUNNING
                        tools.all { it.status == ToolStatus.FAILED } -> ToolStatus.FAILED
                        tools.all { it.status == ToolStatus.CANCELLED } -> ToolStatus.CANCELLED
                        else -> ToolStatus.SUCCESS
                    }
                    val queries = tools.flatMap(::extractSearchQueries).distinct()
                    steps += ProcessTimelineStep.Search(
                        key = "search:$firstId",
                        tools = tools,
                        queries = queries,
                        status = status,
                    )
                } else {
                    val display = fragment.normalizedForDisplay(message.isStreaming, interrupted, heldToolId)
                    steps += ProcessTimelineStep.Tool(key = "tool:${display.id}", fragment = display)
                    i++
                }
            }
            else -> i++
        }
    }

    val hasFollowingBody = (endIndex until fragments.size).any { idx ->
        val fragment = fragments[idx]
        isBodyContent(fragment) || (!startedWithThinking && fragment is MessageFragment.Thinking)
    }
    return CollectedProcessTimeline(
        firstFragmentId = first.id,
        steps = steps,
        hasFollowingBody = hasFollowingBody,
        nextIndex = endIndex,
    )
}

/**
 * 回答已结束但工具仍停在 RUNNING 时按「已停止」展示：服务端工具一律如此；BYOK 本地工具在停止或出错时
 * 也收不到终态。带状态说明的（电脑端后台任务）可能真的还在跑，保持原样。
 * 服务端工具停止后标题回落到工具名，不再沿用「正在…」这类进行时文案。
 */
private fun MessageFragment.ToolCall.normalizedForDisplay(
    streaming: Boolean,
    interrupted: Boolean,
    heldToolId: String?,
): MessageFragment.ToolCall = when {
    id == heldToolId -> copy(status = ToolStatus.RUNNING, label = serverTool?.runningLabel ?: label)
    !streaming && status == ToolStatus.RUNNING && statusLabel == null && (serverTool != null || interrupted) ->
        copy(status = ToolStatus.CANCELLED, label = if (serverTool != null) null else label)
    else -> this
}

private val htmlCommentPattern = Regex("""<!--[\s\S]*?-->""")

/** 渲染后没有任何可见内容的正文片段：空白、零宽字符、HTML 注释标记。 */
internal fun MessageFragment.Text.isVisuallyEmpty(): Boolean =
    markdown.replace(htmlCommentPattern, "").all { it.isInvisibleChar() }

private fun Char.isInvisibleChar(): Boolean = isWhitespace() || this == '\u200B' || this == '\uFEFF'

/**
 * 返回流式消息当前需要在展示层继续保持「进行中」的工具。
 *
 * 工具真实终态仍会立即写入 fragment；只要模型还没有在它之后输出新的思考或正文，
 * 最后一张成功工具卡就继续转圈。后续工具出现时它会成为新的最后工具，因此前一张会恢复完成；
 * 图片等工具产物不算模型续写，图像生成卡也能覆盖等待模型接续的时间。
 */
internal fun ChatMessage.heldToolProgressId(): String? {
    if (status != MessageStatus.STREAMING) return null
    val toolIndex = fragments.indexOfLast { it is MessageFragment.ToolCall }
    if (toolIndex < 0) return null
    val tool = fragments[toolIndex] as MessageFragment.ToolCall
    if (tool.status != ToolStatus.SUCCESS) return null
    val modelContinued = fragments
        .asSequence()
        .drop(toolIndex + 1)
        .any {
            when (it) {
                is MessageFragment.Text -> !it.isVisuallyEmpty()
                is MessageFragment.Thinking -> !it.text.all { c -> c.isInvisibleChar() }
                else -> false
            }
        }
    return tool.id.takeUnless { modelContinued }
}

private fun ChatMessage.assistantHeaderLabel(modelDisplayNameOf: (String) -> String): String? {
    if (role != Role.ASSISTANT) return null
    val hasContent = fragments.isNotEmpty()
    // 候选取 metadata 里的(可能是路由后名/原始名)或消息的 model;再统一过一遍映射,
    // 把原始 id 转成选择器 displayName（已是友好名则原样返回）。
    val raw = metadata["modelDisplayName"]?.takeIf { it.isNotBlank() } ?: model?.takeIf { it.isNotBlank() }
    val modelLabel = raw?.let(modelDisplayNameOf)
    return if (hasContent || metadata["pendingRecovery"] == "true") {
        modelLabel
    } else {
        metadata["pending"]?.takeIf { it.isNotBlank() } ?: modelLabel
    }
}
