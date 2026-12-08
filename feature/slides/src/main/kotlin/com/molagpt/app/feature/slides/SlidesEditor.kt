package com.molagpt.app.feature.slides

import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.SlidesApi
import com.molagpt.app.core.render.MolaBottomEdge
import com.molagpt.app.core.render.MolaGlassHost
import com.molagpt.app.core.render.MolaMotion
import com.molagpt.app.core.render.MolaTopBar
import com.molagpt.app.core.render.molaGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.pow
import kotlin.math.roundToInt

/** 对话流里得知的修改失败（服务端没有建立运行记录），用于立即结束等待。 */
data class SlidesEditorRunFailure(val runId: String, val message: String)

/** 当前打开的底部弹层。 */
internal enum class SlidesSheet { Insert, Notes, Ai, History, Rename, Activity }

/** 底部区域显示的内容。 */
private enum class BottomMode { Tools, Format, Text }

/** 与 M3 TopAppBar 的高度一致（[MolaTopBar]）。 */
private val TopBarHeight = 64.dp

/**
 * 原生演示文稿编辑器（全屏层）。画布铺满整屏，顶栏、底栏浮在上面并从画布取样模糊，与应用其他页面一致；
 * 顶栏放返回、标题与同步状态、撤销重做；下方是页面缩略图条与工具栏（插入、格式、备注、让 MolaGPT 修改、放映）；
 * 选中元素后在元素旁弹出操作条；格式面板从底部升起，页面缩到面板上方继续可见；编辑文字时工具栏换成文字格式条，随键盘上移。
 */
@Composable
fun SlidesEditor(
    presentationId: String,
    api: SlidesApi,
    account: String,
    currentAccount: () -> String?,
    remoteRevisionHint: Int?,
    runFailure: SlidesEditorRunFailure?,
    onExport: suspend (title: String?, revision: Int?) -> Unit,
    onStartAiEdit: suspend (conversationId: String, text: String) -> String,
    onQueryStreamRuns: suspend (JsonObject) -> JsonObject,
    onSummary: (SlidesPresentationSummary) -> Unit,
    onOpenConversation: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cardOrigin: Rect? = null,
    resolveReturnCard: suspend () -> Rect? = { cardOrigin },
    aiConversationId: String? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val publish by rememberUpdatedState(onSummary)
    val accountNow by rememberUpdatedState(currentAccount)
    val model = remember(presentationId, account) {
        SlidesEditorModel(presentationId, context, api, account, { accountNow() }, scope) { publish(it) }
    }
    val textEditor = remember(model) {
        SlidesTextEditor(context, model.fonts) { sha -> runCatching { model.draft.assetFile(sha) }.getOrNull() }
    }
    model.textEditor = textEditor
    model.aiConversationId = aiConversationId
    textEditor.onEnded = { scope.launch { model.commitTextEdit() } }
    val startEdit by rememberUpdatedState(onStartAiEdit)
    val queryRuns by rememberUpdatedState(onQueryStreamRuns)
    model.ai.startEdit = { conversation, text -> startEdit(conversation, text) }
    model.ai.queryRuns = { payload -> queryRuns(payload) }
    val dismiss by rememberUpdatedState(onDismiss)

    DisposableEffect(model) {
        onDispose {
            textEditor.destroy()
            model.detach()
        }
    }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model) { model.paintLoop() }
    LaunchedEffect(model, remoteRevisionHint) { remoteRevisionHint?.let { model.doc.pull(it) } }
    LaunchedEffect(model, runFailure) { runFailure?.let { model.ai.fail(it.runId, it.message) } }

    // 回到前台时检查其他设备或网页的修改。
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> paused = true
                Lifecycle.Event.ON_RESUME -> if (paused) scope.launch { model.doc.pull() }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    var sheet by remember { mutableStateOf<SlidesSheet?>(null) }
    var panel by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var presenting by remember { mutableStateOf<Int?>(null) }
    var closing by remember { mutableStateOf(false) }
    val reveal = remember(model) { Animatable(0f) }
    var cardBounds by remember(model) { mutableStateOf(cardOrigin) }
    var backProgress by remember(model) { mutableFloatStateOf(0f) }
    var backEdgeSign by remember(model) { mutableIntStateOf(1) }
    val shiftPx = with(density) { 12.dp.toPx() }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(model) {
        reveal.animateTo(1f, tween(durationMillis = 380, easing = MolaMotion.Emphasized))
    }

    LaunchedEffect(model.notice) {
        val notice = model.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(notice)
        if (model.notice == notice) model.notice = null
    }
    // 换页、取消选择或文稿只读时收起操作条与格式面板。
    LaunchedEffect(model.index, model.selection.isEmpty(), model.editable) {
        if (model.selection.isEmpty()) menu = false
        if (!model.editable) { panel = false; menu = false }
    }

    fun close(onClosed: () -> Unit = dismiss) {
        if (closing) return
        closing = true
        scope.launch {
            try {
                if (model.close()) {
                    cardBounds = resolveReturnCard()
                    val gestureProgress = backProgress
                    val start = reveal.value
                    val closeSpec = if (gestureProgress > 0f) {
                        tween<Float>(durationMillis = 260, easing = MolaMotion.StandardDecelerate)
                    } else {
                        tween<Float>(durationMillis = 320, easing = MolaMotion.Emphasized)
                    }
                    reveal.animateTo(0f, closeSpec) {
                        backProgress = if (start > 0f) gestureProgress * (value / start).coerceIn(0f, 1f) else 0f
                    }
                    onClosed()
                } else {
                    Animatable(backProgress).animateTo(0f, MolaMotion.effects()) { backProgress = value }
                }
            } finally {
                closing = false
            }
        }
    }

    fun openOriginalConversation() {
        val id = model.doc.conversation?.takeIf { it.isNotBlank() && !model.doc.conversationDeleted } ?: return
        close { onOpenConversation(id) }
    }

    // 返回键先收起文字编辑、面板、操作条与选择，退出编辑器时沿用「选择文本」的跟手缩放。
    val backCloses = model.textEdit == null && !panel && !menu && model.selection.isEmpty()
    BackHandler(enabled = presenting == null && !backCloses) {
        when {
            model.textEdit != null -> scope.launch { model.commitTextEdit() }
            panel -> panel = false
            menu -> menu = false
            else -> model.select(emptyList())
        }
    }
    PredictiveBackHandler(enabled = presenting == null && backCloses && !closing) { events ->
        try {
            events.collect { event ->
                backEdgeSign = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1 else 1
                backProgress = MolaMotion.StandardDecelerate.transform(event.progress.coerceIn(0f, 1f))
            }
            close()
        } catch (e: CancellationException) {
            scope.launch {
                Animatable(backProgress).animateTo(0f, MolaMotion.effects()) { backProgress = value }
            }
            throw e
        }
    }

    val pickImage = rememberImagePicker { uri, replace -> model.insertImage(uri, replace) }
    val colors = MaterialTheme.colorScheme
    val view = model.canvas
    val insetTop = with(density) { view.insetTop.toDp() }
    val insetBottom = with(density) { view.insetBottom.toDp() }
    val barBottomPx = with(density) { WindowInsets.statusBars.getTop(this) + TopBarHeight.toPx() }
    val overlapPx = with(density) { 24.dp.toPx() }
    val bottomMode = when {
        model.textEdit != null -> BottomMode.Text
        panel && model.loaded -> BottomMode.Format
        else -> BottomMode.Tools
    }

    Box(modifier.fillMaxSize().pointerInput(Unit) {}) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = reveal.value.coerceIn(0f, 1f)
                    val back = backProgress
                    alpha = if ((cardBounds != null || back > 0f) && (p < 1f || back > 0f)) {
                        p * (1f - 0.55f * back)
                    } else {
                        0f
                    }
                }
                .background(Color.Black.copy(alpha = 0.24f)),
        )
        MolaGlassHost(
            backgroundColor = colors.surfaceContainer,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val p = reveal.value.coerceIn(0f, 1f)
                val back = backProgress
                val bounds = cardBounds
                if (bounds != null) {
                    val fadeRange = if (closing) 0.26f else 0.16f
                    alpha = (p / fadeRange).coerceIn(0f, 1f)
                    if (back > 0f) {
                        val scale = 1f - 0.1f * back
                        scaleX = scale
                        scaleY = scale
                        translationX = backEdgeSign * (size.width / 20f - shiftPx) * back
                    }
                    if (p < 1f || back > 0f) {
                        shape = SlidesCardReveal(
                            card = bounds,
                            progress = p,
                            closing = closing,
                            minCornerPx = 28.dp.toPx() * back,
                        )
                        clip = true
                    }
                } else {
                    alpha = (p / 0.55f).coerceIn(0f, 1f)
                    if (back > 0f) {
                        val scale = 1f - 0.1f * back
                        scaleX = scale
                        scaleY = scale
                        translationX = backEdgeSign * (size.width / 20f - shiftPx) * back
                        shape = RoundedCornerShape(28.dp * back)
                        clip = true
                    }
                }
            },
            // 画布随卡片中心轻微缩放与偏移，保持宽高比不被压扁。
            content = {
                Box(Modifier.fillMaxSize().graphicsLayer {
                    val p = reveal.value.coerceIn(0f, 1f)
                    val bounds = cardBounds
                    if (bounds == null) {
                        alpha = 1f
                    } else {
                        val inset = 1f - p
                        val scale = 1f - 0.08f * inset
                        scaleX = scale
                        scaleY = scale
                        translationY = (bounds.center.y - size.height * 0.5f) * 0.22f * inset
                        alpha = if (closing) {
                            ((p - 0.18f) / 0.52f).coerceIn(0f, 1f)
                        } else {
                            ((p - 0.12f) / 0.45f).coerceIn(0f, 1f)
                        }
                    }
                }) { SlidesPage(model) }
            },
        ) {
            SlidesCanvas(
                model = model,
                menuVisible = menu,
                onMenu = { menu = it },
                onAi = { sheet = SlidesSheet.Ai },
            )
            LoadingOverlay(model, Modifier.padding(top = insetTop, bottom = insetBottom))
            Column(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { view.insetTop = it.height.toFloat() }
                    .graphicsLayer {
                        val p = reveal.value.coerceIn(0f, 1f)
                        alpha = if (closing) {
                            ((p - 0.45f) / 0.45f).coerceIn(0f, 1f)
                        } else {
                            ((p - 0.22f) / 0.48f).coerceIn(0f, 1f)
                        }
                        translationY = -shiftPx * (1f - p)
                    }
                    .pointerInput(Unit) {},
            ) {
                TopBar(
                    model = model,
                    // 放大后页面移到顶栏下面时，顶栏玻璃渐显。
                    overlap = {
                        val top = view.transform(model.deck.pageWidth(), model.deck.pageHeight()).top
                        ((barBottomPx - top) / overlapPx).coerceIn(0f, 1f)
                    },
                    onClose = { close() },
                    onRename = { sheet = SlidesSheet.Rename },
                    onHistory = { sheet = SlidesSheet.History },
                    onExport = {
                        scope.launch {
                            try {
                                model.ensureSynced()
                                onExport(model.deck["title"].str, model.doc.revision)
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                model.notice = error.message
                            }
                        }
                    },
                    onOpenConversation = ::openOriginalConversation,
                )
                AiBanner(model, onOpen = { sheet = SlidesSheet.Activity })
            }
            FontProgress(model, Modifier.align(Alignment.TopCenter).padding(top = insetTop))
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .onSizeChanged { view.insetBottom = it.height.toFloat() }
                    .graphicsLayer {
                        val p = reveal.value.coerceIn(0f, 1f)
                        alpha = if (closing) {
                            ((p - 0.45f) / 0.45f).coerceIn(0f, 1f)
                        } else {
                            ((p - 0.30f) / 0.45f).coerceIn(0f, 1f)
                        }
                        translationY = shiftPx * (1f - p)
                    }
                    .pointerInput(Unit) {},
            ) {
                AnimatedContent(
                    targetState = bottomMode,
                    contentAlignment = Alignment.BottomCenter,
                    transitionSpec = {
                        (slideInVertically(MolaMotion.standardDecelerate()) { it / 3 } + fadeIn(MolaMotion.standard()))
                            .togetherWith(fadeOut(MolaMotion.standard(120)))
                            .using(SizeTransform(clip = false) { _, _ -> MolaMotion.standardDecelerate() })
                    },
                    label = "slidesBottomBar",
                ) { mode ->
                    when (mode) {
                        BottomMode.Text -> TextFormatBar(model)
                        BottomMode.Format -> FormatPanel(model, pickImage, onDone = { panel = false })
                        BottomMode.Tools -> Box(Modifier.fillMaxWidth()) {
                            MolaBottomEdge(Modifier.matchParentSize())
                            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                                Filmstrip(model, onPresent = { presenting = it })
                                BottomBar(
                                    model = model,
                                    onInsert = { sheet = SlidesSheet.Insert },
                                    onFormat = {
                                        menu = false
                                        scope.launch { if (model.commitTextEdit()) panel = true }
                                    },
                                    onNotes = { sheet = SlidesSheet.Notes },
                                    onAi = { sheet = SlidesSheet.Ai },
                                    onPresent = { presenting = model.index },
                                )
                            }
                        }
                    }
                }
                // 编辑文字时文字格式条随键盘上移；键盘高度不参与上面的切换动画。
                if (bottomMode == BottomMode.Text) {
                    Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.ime.union(WindowInsets.navigationBars)))
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = insetBottom).zIndex(4f))
        }

        when (sheet) {
            SlidesSheet.Insert -> InsertSheet(
                onPick = { kind ->
                    sheet = null
                    when (kind) {
                        "image" -> pickImage(null)
                        "page" -> model.pageAction("new")
                        else -> model.insert(kind)
                    }
                },
                onDismiss = { sheet = null },
            )
            SlidesSheet.Notes -> NotesSheet(model, onDismiss = { sheet = null; model.endMerge() })
            SlidesSheet.Ai -> AiSheet(model, onSent = { sheet = null }, onDismiss = { sheet = null })
            SlidesSheet.History -> HistorySheet(model, onExport = { revision ->
                scope.launch {
                    try { onExport(model.deck["title"].str, revision) } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        model.notice = error.message
                    }
                }
            }, onDismiss = { sheet = null })
            SlidesSheet.Rename -> RenameDialog(model, onDismiss = { sheet = null })
            SlidesSheet.Activity -> ActivitySheet(model, onOpenConversation = {
                sheet = null
                openOriginalConversation()
            }, onDismiss = { sheet = null })
            null -> Unit
        }

        presenting?.let { start ->
            SlidesShow(model, start, onExit = { presenting = null })
        }
    }
}

private class SlidesCardReveal(
    private val card: Rect,
    private val progress: Float,
    private val closing: Boolean,
    private val minCornerPx: Float = 0f,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val p = progress.coerceIn(0f, 1f)
        // 打开时横向略先铺开，收起时纵向先收拢再贴合卡片宽度，符合扁卡片与全屏之间的形变直觉。
        val px = if (closing) 1f - (1f - p).pow(1.45f) else 1f - (1f - p).pow(1.6f)
        val py = if (closing) p.pow(1.25f) else p
        val insetX = 1f - px
        val insetY = 1f - py
        val bounds = Rect(
            card.left.coerceIn(0f, size.width) * insetX,
            card.top.coerceIn(0f, size.height) * insetY,
            size.width + (card.right.coerceIn(0f, size.width) - size.width) * insetX,
            size.height + (card.bottom.coerceIn(0f, size.height) - size.height) * insetY,
        )
        val cardRadius = with(density) { 12.dp.toPx() }
        val peakRadius = with(density) { 24.dp.toPx() }
        val arc = 4f * p * (1f - p)
        val revealRadius = cardRadius * (1f - p) + (peakRadius - cardRadius) * arc
        val radius = maxOf(revealRadius, minCornerPx)
        return Outline.Rounded(RoundRect(bounds, CornerRadius(radius)))
    }
}

@Composable
private fun TopBar(
    model: SlidesEditorModel,
    overlap: () -> Float,
    onClose: () -> Unit,
    onRename: () -> Unit,
    onHistory: () -> Unit,
    onExport: () -> Unit,
    onOpenConversation: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    MolaTopBar(
        overlap = overlap,
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
        },
        title = {
            Column(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = model.editable, onClick = onRename)
                    .padding(end = 4.dp),
            ) {
                Text(
                    text = model.deck["title"].str?.takeIf { it.isNotBlank() } ?: "演示文稿",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SyncLine(model)
            }
        },
        actions = {
            IconButton(onClick = { model.undo(false) }, enabled = model.editable && model.canUndo) {
                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "撤销")
            }
            IconButton(onClick = { model.undo(true) }, enabled = model.editable && model.canRedo) {
                Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "重做")
            }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "更多") }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    if (model.doc.canEdit) DropdownMenuItem(text = { Text("版本记录") }, onClick = { more = false; onHistory() }, enabled = model.loaded)
                    DropdownMenuItem(text = { Text("下载 PPTX") }, onClick = { more = false; onExport() }, enabled = model.loaded)
                    if (!model.doc.conversationDeleted && !model.doc.conversation.isNullOrBlank()) {
                        DropdownMenuItem(text = { Text("查看对话") }, onClick = { more = false; onOpenConversation() })
                    }
                }
            }
        },
    )
}

@Composable
private fun SyncLine(model: SlidesEditorModel) {
    val colors = MaterialTheme.colorScheme
    val state = model.doc.state
    val problem = if (state == SyncState.Offline || state == SyncState.Failed) model.doc.problem ?: "同步失败" else null
    val (icon, text) = when {
        problem != null -> (if (state == SyncState.Offline) Icons.Outlined.CloudOff else Icons.Outlined.ErrorOutline) to problem
        state == SyncState.Loading -> Icons.Outlined.CloudSync to "正在读取"
        state == SyncState.Pending || state == SyncState.Saving -> Icons.Outlined.CloudSync to "正在同步"
        state == SyncState.ReadOnly -> Icons.Outlined.Lock to "只读"
        else -> Icons.Outlined.CloudDone to "已同步"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = if (problem != null) colors.error else colors.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(
            text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (problem != null) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** MolaGPT 修改期间浮在顶栏下方：耗时与当前步骤，可查看过程或恢复编辑。 */
@Composable
private fun AiBanner(model: SlidesEditorModel, onOpen: () -> Unit) {
    val activity = model.ai.activity ?: return
    val colors = MaterialTheme.colorScheme
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activity, model.ai.running) {
        while (model.ai.running) { now = System.currentTimeMillis(); delay(1_000) }
    }
    val seconds = ((now - activity.started) / 1000).coerceAtLeast(0)
    val current = activity.log?.get("current").str
    val title = if (model.ai.running) "${activity.title} · ${seconds / 60}:${"%02d".format(seconds % 60)}"
        else activity.title
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .fillMaxWidth()
            .molaGlass(RoundedCornerShape(16.dp), elevation = 2.dp)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (model.ai.running) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.primary)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurface, maxLines = 1)
            val detail = activity.error ?: current?.takeIf { model.ai.running && it.isNotBlank() }
            if (detail != null) Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (model.ai.running) TextButton(onClick = { model.ai.stop() }) { Text("恢复编辑") }
        else IconButton(onClick = { model.ai.dismiss() }) { Icon(Icons.Filled.Close, contentDescription = "关闭", modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun LoadingOverlay(model: SlidesEditorModel, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val state = model.doc.state
    val (title, detail, retry) = when {
        model.pageImage != null -> Triple(null, null, false)
        model.paintError != null -> Triple("无法显示文稿", model.paintError, true)
        !model.loaded && model.doc.problem != null && state != SyncState.Loading -> Triple("无法读取文稿", model.doc.problem, true)
        !model.loaded && (state == SyncState.Failed || state == SyncState.Offline) -> Triple("无法读取文稿", model.doc.problem, true)
        !model.loaded -> Triple("正在读取文稿", null, false)
        else -> Triple(null, null, false)
    }
    if (title == null) return
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (!retry) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.primary)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        if (detail != null) {
            Spacer(Modifier.height(4.dp))
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (retry) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = { scope.launch { model.doc.pull() } }) { Text("重试") }
        }
    }
}

/** 首次需要文稿字体时下载，期间页面先用系统字体显示。 */
@Composable
private fun FontProgress(model: SlidesEditorModel, modifier: Modifier) {
    val progress by model.fonts.progress.collectAsState()
    val p = progress ?: return
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp).widthIn(max = 320.dp).fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.surface,
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "正在准备演示文稿字体",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${"%.1f".format(p.done / 1048576.0)} / ${"%.1f".format(p.total / 1048576.0)}\u00a0MB",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { (p.done.toFloat() / p.total.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 页面缩略图条：点按切换，点当前页弹出页面操作，长按拖动调整顺序。 */
@Composable
private fun Filmstrip(model: SlidesEditorModel, onPresent: (Int) -> Unit) {
    if (!model.loaded) return
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val pages = model.pages
    var pageMenu by remember { mutableStateOf<Int?>(null) }
    var dragging by remember { mutableStateOf<Int?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val itemWidth = 88.dp
    val step = with(density) { (itemWidth + 8.dp).toPx() }
    LaunchedEffect(model.index) {
        val layout = state.layoutInfo
        val visible = layout.visibleItemsInfo.any {
            it.index == model.index && it.offset >= layout.viewportStartOffset &&
                it.offset + it.size <= layout.viewportEndOffset
        }
        if (!visible && model.index in pages.indices) state.animateScrollToItem(model.index)
    }
    val thumbPx = with(density) { (itemWidth.toPx() * 1.5f).roundToInt() }

    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = { scope.launch { state.animateScrollToItem(model.index) } },
            modifier = Modifier.semantics { contentDescription = "定位当前页" },
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text("${model.index + 1} / ${pages.size}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        LazyRow(
            state = state,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(pages, key = { _, slide -> slide.id }) { i, slide ->
                val current = i == model.index
                val lifted = dragging == i
                Box(
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer {
                            if (lifted) {
                                translationX = dragOffset
                                scaleX = 1.06f; scaleY = 1.06f
                            }
                        }
                        .then(if (!model.editable) Modifier else Modifier.pointerInput(i, pages.size) {
                            val end = {
                                val from = dragging
                                dragging = null
                                if (from != null) {
                                    val to = (from + (dragOffset / step).roundToInt()).coerceIn(0, model.pages.size - 1)
                                    model.movePage(from, to)
                                }
                                dragOffset = 0f
                            }
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragging = i; dragOffset = 0f },
                                onDrag = { change, amount -> change.consume(); dragOffset += amount.x },
                                onDragEnd = end,
                                onDragCancel = end,
                            )
                        }),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .width(itemWidth)
                                .aspectRatio((model.deck.pageWidth() / model.deck.pageHeight()).toFloat())
                                .then(if (lifted) Modifier.shadow(8.dp, RoundedCornerShape(8.dp)) else Modifier)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceVariant)
                                .border(
                                    if (current) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outline),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable {
                                    if (current && model.editable) pageMenu = i else model.selectPage(i)
                                },
                        ) {
                            val image = rememberSlideBitmap(model, model.deck, slide, thumbPx, model.doc.revision)
                            if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            if (slide.id in model.updated) {
                                Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(8.dp).clip(CircleShape).background(colors.primary))
                            }
                        }
                        FilmstripCaption("${i + 1}", current)
                        DropdownMenu(expanded = pageMenu == i, onDismissRequest = { pageMenu = null }) {
                            val pick = { action: () -> Unit -> pageMenu = null; action() }
                            DropdownMenuItem(text = { Text("新建页面") }, onClick = { pick { model.pageAction("new", slide.id) } })
                            DropdownMenuItem(text = { Text("复制页面") }, onClick = { pick { model.pageAction("copy", slide.id) } })
                            DropdownMenuItem(text = { Text("删除页面") }, enabled = pages.size > 1, onClick = { pick { model.pageAction("delete", slide.id) } })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("从此页放映") }, onClick = { pick { onPresent(i) } })
                        }
                    }
                }
            }
            if (model.editable) item(key = "add") {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .width(itemWidth)
                            .aspectRatio((model.deck.pageWidth() / model.deck.pageHeight()).toFloat())
                            .clip(RoundedCornerShape(8.dp))
                            .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
                            .clickable { model.pageAction("new") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "新建页面", tint = colors.onSurfaceVariant)
                    }
                    FilmstripCaption("")
                }
            }
        }
    }
}

@Composable
private fun FilmstripCaption(text: String, current: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Text(
        text, fontSize = 11.sp,
        color = if (current) colors.primary else colors.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
        minLines = 1,
    )
}

/** 浮在画布上的玻璃工具栏，样式与聊天输入框一致。 */
@Composable
private fun BottomBar(
    model: SlidesEditorModel,
    onInsert: () -> Unit,
    onFormat: () -> Unit,
    onNotes: () -> Unit,
    onAi: () -> Unit,
    onPresent: () -> Unit,
) {
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .molaGlass(RoundedCornerShape(22.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        val editable = model.editable
        BarItem(Icons.Outlined.AddBox, "插入", editable, onInsert)
        BarItem(Icons.Outlined.Palette, "格式", editable, onFormat)
        BarItem(Icons.AutoMirrored.Outlined.Notes, "备注", model.loaded, onNotes)
        if (model.doc.canEdit && model.canStartAi) BarItem(Icons.Outlined.AutoAwesome, "修改", editable, onAi)
        BarItem(Icons.Outlined.PlayArrow, "放映", model.loaded, onPresent)
    }
}

@Composable
private fun BarItem(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 11.sp, color = tint)
    }
}
