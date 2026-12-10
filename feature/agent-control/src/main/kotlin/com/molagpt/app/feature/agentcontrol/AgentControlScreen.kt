package com.molagpt.app.feature.agentcontrol

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.AgentBackendIds
import com.molagpt.app.core.model.RelayMachine
import com.molagpt.app.core.model.displayWorkspace
import com.molagpt.app.core.model.wasInterrupted
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.PageTransitions
import com.molagpt.app.core.render.rememberPageTransitions

/**
 * Agent 控制主屏：Hub（会话列表）⇄ 单会话两态。
 * 两态各自是一个完整 Scaffold，由 [AnimatedContent] 用**统一的二级页转场声明**
 * （[PageTransitions]）整页推入/滑出——含顶栏，和全局 NavHost 转场完全一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentControlScreen(
    vm: AgentControlViewModel,
    onExit: () -> Unit,
    enterToSend: Boolean = false,
    onVisibleSessionChanged: (String?) -> Unit = {},
) {
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val machines by vm.machines.collectAsStateWithLifecycle()
    val selectedId by vm.selectedId.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val connectionState by vm.connectionState.collectAsStateWithLifecycle()
    val commandFailure by vm.commandFailure.collectAsStateWithLifecycle()
    val workspaceFallback by vm.workspaceFallback.collectAsStateWithLifecycle()

    var showNew by remember { mutableStateOf(false) }
    var showModel by remember { mutableStateOf(false) }
    var showMode by remember { mutableStateOf(false) }

    val inSession = selectedId != null
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(selectedId) {
        onVisibleSessionChanged(selectedId)
        onDispose { onVisibleSessionChanged(null) }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.setHubActive(true)
                Lifecycle.Event.ON_STOP -> vm.setHubActive(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            vm.setHubActive(true)
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            vm.setHubActive(false)
        }
    }

    // 会话态下系统返回（含侧滑手势）先回到 Hub，而不是直接弹出整个 Agent 路由跳到上一级。
    BackHandler(enabled = inSession) { vm.deselect() }

    // 必须排在上面那个 BackHandler **之后**：OnBackPressedDispatcher 是 LIFO，越晚注册优先级越高。
    // 否则会话里对着输入框打字时，一次返回会被上面的 deselect 抢走，直接退出会话（三星等
    // 未启用预测式返回的机型上必现）。调整本文件顺序时注意别把这两行对调。
    ImeDismissBackHandler()

    val pageTransitions = rememberPageTransitions()
    AnimatedContent(
        targetState = inSession,
        transitionSpec = {
            // 复用全局二级页转场声明，与 NavHost push/pop 完全一致。
            // 目标层置顶进入；返回时旧层（会话）保持在上向右滑出，露出下面的 Hub。
            val ct = if (targetState) pageTransitions.openEnter togetherWith pageTransitions.openExit
            else pageTransitions.closeEnter togetherWith pageTransitions.closeExit
            ct.apply { targetContentZIndex = if (targetState) 1f else 0f }
        },
        label = "agentHubSession",
        modifier = Modifier.fillMaxSize(),
    ) { showSession ->
        if (showSession) {
            SessionScaffold(
                vm = vm,
                state = selected,
                onBack = { vm.deselect() },
                onOpenModel = { showModel = true },
                onOpenMode = { showMode = true },
                enterToSend = enterToSend,
            )
        } else {
            HubScaffold(
                sessions = sessions,
                machines = machines,
                connectionState = connectionState,
                refreshing = refreshing,
                onSelect = vm::select,
                onReconnect = vm::reconnect,
                onRefresh = { vm.refresh() },
                onExit = onExit,
                onNew = { showNew = true },
            )
        }
    }

    val meta = selected.meta
    if (showNew) {
        NewSessionSheet(
            sessions = sessions,
            machines = machines,
            onDismiss = { showNew = false },
            onCreate = { backendId, cwd, title, machineId ->
                showNew = false
                vm.newSession(
                    backendId = backendId,
                    workingDirectory = cwd,
                    title = title,
                    machineId = machineId,
                )
            },
        )
    }
    if (showModel && meta != null) {
        ModelSheet(meta = meta, options = selected.modelOptions, onDismiss = { showModel = false }, onPick = { vm.switchModel(it); showModel = false })
    }
    if (showMode && meta != null) {
        ModeSheet(meta = meta, onDismiss = { showMode = false }, onSetPermissionMode = vm::switchPermissionMode, onSetApprovalPolicy = vm::switchApprovalPolicy)
    }
    commandFailure?.let { failure ->
        AlertDialog(
            onDismissRequest = vm::dismissCommandFailure,
            title = { Text("${failure.sessionTitle} 的命令未执行") },
            text = { Text(failure.message) },
            confirmButton = {
                TextButton(onClick = vm::dismissCommandFailure) { Text("知道了") }
            },
        )
    }
    workspaceFallback?.let { notice ->
        AlertDialog(
            onDismissRequest = vm::dismissWorkspaceFallback,
            title = { Text("目录不可用，已改用临时目录") },
            text = {
                Text(
                    "「${notice.sessionTitle}」请求的目录在桌面端不存在：\n${notice.requestedPath}\n\n" +
                        "会话实际创建在：\n${notice.actualPath}",
                )
            },
            confirmButton = {
                TextButton(onClick = vm::dismissWorkspaceFallback) { Text("知道了") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubScaffold(
    sessions: List<com.molagpt.app.core.model.RelaySessionMeta>,
    machines: List<RelayMachine>,
    connectionState: com.molagpt.app.core.model.RelayConnectionState,
    refreshing: Boolean,
    onSelect: (com.molagpt.app.core.model.RelaySessionMeta) -> Unit,
    onReconnect: () -> Unit,
    onRefresh: () -> Unit,
    onExit: () -> Unit,
    onNew: () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    MolaScaffold(
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            MolaTopBar(
                title = { Text("远程 Agent", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onExit) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = "刷新") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNew,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.navigationBarsPadding(),
            ) { Icon(Icons.Filled.Add, contentDescription = "新建会话") }
        },
    ) { inner ->
        AgentHub(
            sessions = sessions,
            machines = machines,
            connectionState = connectionState,
            onSelect = onSelect,
            onReconnect = onReconnect,
            modifier = Modifier.padding(start = inner.calculateStartPadding(layoutDirection), end = inner.calculateEndPadding(layoutDirection)),
            topPadding = inner.calculateTopPadding(),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionScaffold(
    vm: AgentControlViewModel,
    state: AgentSessionUiState,
    onBack: () -> Unit,
    onOpenModel: () -> Unit,
    onOpenMode: () -> Unit,
    enterToSend: Boolean,
) {
    val meta = state.meta
    MolaScaffold(
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            MolaTopBar(
                title = {
                    Column {
                        Text(meta?.title?.ifBlank { "会话" } ?: "会话", maxLines = 1, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                        meta?.let {
                            Text(
                                "${backendShort(it.backendId)} · ${it.displayWorkspace}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    meta?.let {
                        Box(Modifier.padding(end = 12.dp)) {
                            PhasePill(
                                phase = state.phase,
                                stalled = state.stalled,
                                interrupted = it.wasInterrupted,
                            )
                        }
                    }
                },
            )
        },
    ) { inner ->
        SessionPane(
            vm = vm,
            state = state,
            onOpenModel = onOpenModel,
            onOpenMode = onOpenMode,
            enterToSend = enterToSend,
            modifier = Modifier.padding(inner),
        )
    }
}

@Composable
private fun SessionPane(
    vm: AgentControlViewModel,
    state: AgentSessionUiState,
    onOpenModel: () -> Unit,
    onOpenMode: () -> Unit,
    enterToSend: Boolean,
    modifier: Modifier = Modifier,
) {
    val meta = state.meta
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.blocks.isEmpty() && state.pendingSend == null ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.blocks.isEmpty() && state.pendingSend == null ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("还没有消息", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "在下方输入消息开始远程控制",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                else -> AgentTranscriptView(
                    blocks = state.blocks,
                    pendingCommandId = state.pendingSend?.commandId,
                    pendingText = state.pendingSend?.text,
                    deliveryStatus = state.deliveryStatus,
                    canRetrySend = state.canRetrySend,
                    onRetrySend = vm::retrySend,
                    onPermissionChoice = vm::approvePermission,
                )
            }
        }
        // 输入区跟随键盘 + 浮在导航栏上方（与对话页同一 insets 处理）。
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AgentComposer(
                value = state.input,
                busy = state.busy,
                stalled = state.stalled,
                deliveryPending = state.pendingSend != null,
                enterToSend = enterToSend,
                meta = meta,
                onValueChange = vm::updateInput,
                onSend = vm::send,
                onStop = vm::interrupt,
                onOpenModel = onOpenModel,
                onOpenMode = onOpenMode,
                onSetReasoningEffort = vm::switchReasoningEffort,
            )
        }
    }
}

private fun backendShort(backendId: String): String = when (backendId) {
    AgentBackendIds.ClaudeCode -> "CC"
    AgentBackendIds.Codex -> "CX"
    else -> "AI"
}
