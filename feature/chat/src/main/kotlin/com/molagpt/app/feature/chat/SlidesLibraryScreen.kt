package com.molagpt.app.feature.chat

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.MolaAuthExpiredException
import com.molagpt.app.core.network.ServerToolApi
import com.molagpt.app.core.network.SlidesApi
import com.molagpt.app.core.network.SlidesDownloadProgress
import com.molagpt.app.core.network.SlidesLibraryItem
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.MolaScaffold
import com.molagpt.app.core.render.MolaTopBar
import com.molagpt.app.core.render.visual.VisualExport
import com.molagpt.app.feature.slides.SlidesEditor
import com.molagpt.app.feature.slides.prepareSlidesEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import java.util.Calendar

private data class SlidesSection(val label: String?, val items: List<SlidesLibraryItem>)

/**
 * 独立的「我的演示文稿」全屏二级页：
 * 使用与其它二级页一致的 [MolaScaffold] + 玻璃 [MolaTopBar]，展示真实 16:9 封面缩略图、
 * 实时搜索、按时间分段、导出/分享与跳转原对话，并直接承载全屏原生 [SlidesEditor]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlidesLibraryScreen(
    serverToolApi: ServerToolApi,
    account: String?,
    currentAccount: () -> String?,
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    onCreateSlides: () -> Unit,
    onPublishSummary: (SlidesPresentationSummary) -> Unit,
    onAuthExpired: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = serverToolApi.slides
    val context = LocalContext.current
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var decks by remember(account) {
        mutableStateOf(if (!account.isNullOrBlank()) api.cachedList() else null)
    }
    var canCreate by remember(account) {
        mutableStateOf(if (!account.isNullOrBlank()) api.cachedAccess()?.canCreate == true else false)
    }
    var refreshing by remember(account) { mutableStateOf(false) }
    var problem by remember(account) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(account) { mutableStateOf("") }
    var refreshSerial by remember(account) { mutableIntStateOf(0) }

    var openDeckId by rememberSaveable(account) { mutableStateOf<String?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    var pendingSaveTarget by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var editorExportChoice by remember {
        mutableStateOf<Pair<SlidesExportRequest, CompletableDeferred<SlidesExportAction?>>?>(null)
    }
    var activeExport by remember { mutableStateOf<ActiveSlidesExport?>(null) }

    val saveSlidesPptx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PPTX_MIME)) { uri ->
        pendingSaveTarget?.complete(uri)
    }

    LaunchedEffect(account) {
        if (account.isNullOrBlank()) {
            openDeckId = null
            editorExportChoice?.second?.complete(null)
            editorExportChoice = null
            pendingSaveTarget?.cancel()
            pendingSaveTarget = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            editorExportChoice?.second?.complete(null)
            pendingSaveTarget?.cancel()
        }
    }

    LaunchedEffect(account, refreshSerial) {
        val signedIn = account?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val explicitRefresh = refreshSerial > 0
        val hasCached = decks != null
        refreshing = explicitRefresh || !hasCached
        if (!hasCached) problem = null
        try {
            val (loaded, access) = coroutineScope {
                val needAccess = explicitRefresh || !api.isAccessFresh()
                val accessJob = if (needAccess) async { runCatching { api.access() }.getOrNull() } else null
                val items = api.list()
                items to accessJob?.await()
            }
            if (currentAccount() != signedIn) return@LaunchedEffect
            decks = loaded
            if (access != null) canCreate = access.canCreate
            problem = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MolaAuthExpiredException) {
            onAuthExpired()
        } catch (error: Exception) {
            val msg = error.message ?: "无法加载演示文稿"
            if (decks == null) {
                problem = msg
            } else if (explicitRefresh) {
                snackbar.showSnackbar(msg)
            }
        } finally {
            refreshing = false
        }
    }

    suspend fun runExport(
        id: String,
        title: String?,
        revision: Int?,
        action: SlidesExportAction,
        fromEditor: Boolean,
    ) {
        val owner = account?.takeIf { it.isNotBlank() && it == currentAccount() }
            ?: throw MolaAuthExpiredException("登录状态已变化，请重新登录")
        check(activeExport == null) { "正在导出另一份演示文稿" }
        val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "演示文稿"
        val fileName = "${VisualExport.safeName(displayTitle, "演示文稿")}.pptx"
        try {
            when (action) {
                SlidesExportAction.SHARE -> {
                    activeExport = ActiveSlidesExport(id, displayTitle, SlidesDownloadProgress.Preparing, fromEditor)
                    val tempFile = withContext(Dispatchers.IO) {
                        VisualExport.prepareSharedTempFile(appContext, ".pptx.part")
                    }
                    try {
                        withContext(Dispatchers.IO) {
                            if (currentAccount() != owner) throw MolaAuthExpiredException("登录状态已变化，请重新登录")
                            serverToolApi.downloadSlides(id, revision, onProgress = { progress ->
                                activeExport = ActiveSlidesExport(id, displayTitle, progress, fromEditor)
                            }) { tempFile.outputStream() }
                        }
                        if (currentAccount() != owner) throw MolaAuthExpiredException("登录状态已变化，请重新登录")
                        VisualExport.commitAndShareFile(
                            context = appContext,
                            tempFile = tempFile,
                            fileName = fileName,
                            mime = PPTX_MIME,
                            chooserTitle = "分享演示文稿",
                        )
                    } catch (error: Throwable) {
                        runCatching { tempFile.delete() }
                        throw error
                    }
                }
                SlidesExportAction.SAVE -> {
                    val target = CompletableDeferred<Uri?>()
                    pendingSaveTarget = target
                    val uri = try {
                        saveSlidesPptx.launch(fileName)
                        target.await()
                    } finally {
                        pendingSaveTarget = null
                    } ?: return
                    activeExport = ActiveSlidesExport(id, displayTitle, SlidesDownloadProgress.Preparing, fromEditor)
                    withContext(Dispatchers.IO) {
                        if (currentAccount() != owner) throw MolaAuthExpiredException("登录状态已变化，请重新登录")
                        serverToolApi.downloadSlides(id, revision, onProgress = { progress ->
                            activeExport = ActiveSlidesExport(id, displayTitle, progress, fromEditor)
                        }) {
                            appContext.contentResolver.openOutputStream(uri, "wt") ?: error("无法保存演示文稿")
                        }
                    }
                    Toast.makeText(context, "已保存 $fileName", Toast.LENGTH_SHORT).show()
                }
            }
        } finally {
            activeExport = null
        }
    }

    fun launchRowExport(item: SlidesLibraryItem, action: SlidesExportAction) {
        scope.launch {
            try {
                runExport(item.id, item.title, item.revision.takeIf { it > 0 }, action, fromEditor = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MolaAuthExpiredException) {
                onAuthExpired()
            } catch (error: Exception) {
                exportError = error.message ?: "演示文稿导出失败"
            }
        }
    }

    val allDecks = decks.orEmpty()
    val trimmed = query.trim()
    val visible = remember(allDecks, trimmed) {
        if (trimmed.isEmpty()) allDecks else allDecks.filter { it.title.contains(trimmed, ignoreCase = true) }
    }
    val sections = remember(visible, trimmed) {
        if (trimmed.isNotEmpty()) listOf(SlidesSection(null, visible))
        else groupDecksByTime(visible)
    }

    ImeDismissBackHandler(enabled = openDeckId == null)

    Box(modifier = modifier.fillMaxSize()) {
        MolaScaffold(
            modifier = Modifier
                .fillMaxSize()
                .then(if (openDeckId != null) Modifier.clearAndSetSemantics { } else Modifier),
            contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            containerColor = MaterialTheme.colorScheme.surface,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier.padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                )
            },
            topBar = {
                MolaTopBar(
                    title = {
                        Column {
                            Text(
                                text = "我的演示文稿",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (decks != null && allDecks.isNotEmpty()) {
                                Text(
                                    text = if (trimmed.isEmpty()) "${allDecks.size} 份" else "找到 ${visible.size} / ${allDecks.size} 份",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (refreshing && decks != null) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        IconButton(
                            onClick = { if (!refreshing) refreshSerial++ },
                            enabled = !refreshing,
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                        }
                        if (canCreate) {
                            IconButton(onClick = onCreateSlides) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "制作 PPT",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    },
                )
            },
        ) { inner ->
            val layoutDirection = LocalLayoutDirection.current
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val cs = MaterialTheme.colorScheme

            when {
                account.isNullOrBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(inner)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        SlidesSheetMessage(
                            message = "请先登录 MolaGPT 账号",
                            detail = "登录后可查看和编辑云端演示文稿",
                            actionLabel = "去登录",
                            onAction = onAuthExpired,
                        )
                    }
                }
                decks == null && problem != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(inner)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        SlidesSheetMessage(
                            message = problem.orEmpty(),
                            isError = true,
                            actionLabel = "重试",
                            onAction = { refreshSerial++ },
                        )
                    }
                }
                decks == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(inner),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    }
                }
                allDecks.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(inner)
                            .padding(horizontal = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Slideshow,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.48f),
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = "还没有演示文稿",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                            )
                            Text(
                                text = if (canCreate) {
                                    "描述主题和要求即可生成，并随时回到这里查看与编辑"
                                } else {
                                    "生成或同步的演示文稿会显示在这里"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            if (canCreate) {
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = onCreateSlides,
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("制作 PPT")
                                }
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = inner.calculateStartPadding(layoutDirection),
                                end = inner.calculateEndPadding(layoutDirection),
                            ),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = inner.calculateTopPadding() + 6.dp,
                            bottom = navBottom + 20.dp,
                        ),
                    ) {
                        item(key = "slides-search") {
                            SlidesSearchField(
                                query = query,
                                onQueryChange = { query = it },
                                placeholder = "搜索演示文稿",
                            )
                            Spacer(Modifier.height(8.dp))
                        }

                        if (visible.isEmpty()) {
                            item(key = "slides-no-match") {
                                SlidesSheetMessage(
                                    message = "没有匹配的演示文稿",
                                    detail = "换个关键词试试",
                                )
                            }
                        } else {
                            sections.forEachIndexed { secIdx, section ->
                                section.label?.let { label ->
                                    item(key = "sec-$secIdx-$label") {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.padding(
                                                start = 2.dp,
                                                top = if (secIdx == 0) 6.dp else 14.dp,
                                                bottom = 4.dp,
                                            ),
                                        )
                                    }
                                }
                                itemsIndexed(
                                    items = section.items,
                                    key = { _, item -> item.id },
                                ) { idx, item ->
                                    SlidesLibraryCoverRow(
                                        api = api,
                                        item = item,
                                        onOpen = {
                                            prepareSlidesEditor(context)
                                            openDeckId = item.id
                                        },
                                        onShare = { launchRowExport(item, SlidesExportAction.SHARE) },
                                        onSave = { launchRowExport(item, SlidesExportAction.SAVE) },
                                        onOpenConversation = item.conversationId
                                            ?.takeIf { !item.conversationDeleted }
                                            ?.let { convId -> { onOpenConversation(convId) } },
                                    )
                                    if (idx < section.items.lastIndex) {
                                        HorizontalDivider(
                                            color = cs.outlineVariant.copy(alpha = 0.52f),
                                            modifier = Modifier.padding(start = 122.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val activeDeckId = openDeckId
        if (activeDeckId != null && !account.isNullOrBlank()) {
            SlidesEditor(
                presentationId = activeDeckId,
                api = api,
                account = account,
                currentAccount = currentAccount,
                remoteRevisionHint = null,
                runFailure = null,
                onExport = { title, revision ->
                    val decision = CompletableDeferred<SlidesExportAction?>()
                    val request = SlidesExportRequest(title, revision)
                    editorExportChoice = request to decision
                    val action = try {
                        decision.await()
                    } finally {
                        if (editorExportChoice?.second === decision) editorExportChoice = null
                    } ?: return@SlidesEditor
                    runExport(
                        id = activeDeckId,
                        title = title,
                        revision = revision,
                        action = action,
                        fromEditor = true,
                    )
                },
                onStartAiEdit = { _, _ -> error("请前往原对话使用 AI 修改") },
                onQueryStreamRuns = { buildJsonObject { } },
                onSummary = { summary ->
                    onPublishSummary(summary)
                    val updated = decks?.map { existing ->
                        if (existing.id != summary.id) existing
                        else existing.copy(
                            title = summary.title?.takeIf(String::isNotBlank) ?: existing.title,
                            pages = summary.slideCount ?: existing.pages,
                            revision = summary.revision?.takeIf { it > 0 } ?: existing.revision,
                            updatedAt = if (summary.revision != null && summary.revision != existing.revision) {
                                System.currentTimeMillis() / 1000L
                            } else {
                                existing.updatedAt
                            },
                        )
                    }
                    decks = updated
                    if (updated != null && currentAccount() == account) {
                        api.updateCachedList(updated)
                    }
                },
                aiConversationId = null,
                onOpenConversation = { conversation ->
                    openDeckId = null
                    onOpenConversation(conversation)
                },
                onDismiss = { openDeckId = null },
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

        activeExport?.let { export ->
            SlidesExportProgressDialog(export = export)
        }

        exportError?.let { error ->
            AlertDialog(
                onDismissRequest = { exportError = null },
                title = { Text("文件导出失败") },
                text = { Text(error) },
                confirmButton = {
                    TextButton(onClick = { exportError = null }) { Text("确定") }
                },
            )
        }
    }
}

@Composable
private fun SlidesLibraryCoverRow(
    api: SlidesApi,
    item: SlidesLibraryItem,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onOpenConversation: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val thumbShape = RoundedCornerShape(9.dp)
    var menuOpen by remember { mutableStateOf(false) }
    val cacheKey = api.coverThumbnailCacheKey(item.id, item.revision)
    var cover by remember(cacheKey) { mutableStateOf(cacheKey?.let(SlidesThumbnailCache::get)) }

    LaunchedEffect(api, cacheKey) {
        if (cover != null || cacheKey == null) return@LaunchedEffect
        val bytes = api.coverThumbnail(item.id, item.revision) ?: return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } ?: return@LaunchedEffect
        SlidesThumbnailCache.put(cacheKey, decoded)
        cover = decoded
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(108.dp)
                .aspectRatio(16f / 9f)
                .clip(thumbShape)
                .background(cs.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Slideshow,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.42f),
                modifier = Modifier.size(22.dp),
            )
            cover?.let { img ->
                Image(
                    bitmap = img,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(1.dp, cs.outlineVariant.copy(alpha = 0.75f), thumbShape),
            )
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            val meta = remember(item.pages, item.updatedAt) { formatDeckMeta(item.pages, item.updatedAt) }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = "更多操作",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                properties = PopupProperties(focusable = false),
            ) {
                DropdownMenuItem(
                    text = { Text("打开编辑") },
                    leadingIcon = { Icon(Icons.Outlined.Slideshow, contentDescription = null) },
                    onClick = { menuOpen = false; onOpen() },
                )
                DropdownMenuItem(
                    text = { Text("分享 PPTX") },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = { menuOpen = false; onShare() },
                )
                DropdownMenuItem(
                    text = { Text("保存到手机") },
                    leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                    onClick = { menuOpen = false; onSave() },
                )
                if (onOpenConversation != null) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = cs.outlineVariant)
                    DropdownMenuItem(
                        text = { Text("查看原对话") },
                        leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null) },
                        onClick = { menuOpen = false; onOpenConversation() },
                    )
                }
            }
        }
    }
}

private fun groupDecksByTime(items: List<SlidesLibraryItem>): List<SlidesSection> {
    if (items.isEmpty()) return emptyList()
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStart = cal.timeInMillis / 1000L
    val weekStart = todayStart - 6L * 86_400L

    val today = mutableListOf<SlidesLibraryItem>()
    val recent = mutableListOf<SlidesLibraryItem>()
    val earlier = mutableListOf<SlidesLibraryItem>()
    items.forEach { item ->
        val ts = item.updatedAt ?: 0L
        when {
            ts >= todayStart -> today += item
            ts >= weekStart -> recent += item
            else -> earlier += item
        }
    }
    val nonEmpty = listOf(
        "今天" to today,
        "近 7 天" to recent,
        "更早" to earlier,
    ).filter { it.second.isNotEmpty() }

    if (nonEmpty.size <= 1) return listOf(SlidesSection(null, items))
    return nonEmpty.map { (label, list) -> SlidesSection(label, list) }
}
