package com.molagpt.app.feature.agentcontrol.desktop

import android.os.SystemClock
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.render.SegmentedTabs
import com.molagpt.app.core.render.molaGlass
import com.molagpt.app.feature.chat.SubagentPill
import com.molagpt.app.feature.chat.SubagentSheet
import com.molagpt.app.feature.chat.SubagentSummary
import kotlinx.coroutines.delay

/** 与 ViewModel 的单调时钟相同，离线或无运行任务时不计时。 */
@Composable
internal fun rememberNow(running: Boolean): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(running) {
        while (running) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    return now
}

private val taskFilters = listOf("active", "attention", "history", "archive")

@Composable
internal fun RemoteTasksPanel(
    state: RemoteConversationUiState,
    onPage: (String, Boolean) -> Unit,
    onAction: (String, String) -> Unit,
    onOpenAgent: (String) -> Unit,
    onStop: (String) -> Unit,
    inspected: String?,
    onInspect: (RemoteAgent?) -> Unit,
    onApproval: (String) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    val agents = state.agents
    val enabled = state.live
    val pythonTasks = state.runningTasks.filter { it.kind == "python" }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pythonTasks.isNotEmpty()) {
            val now = rememberNow(enabled)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pythonTasks.forEach { task ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .molaGlass(CircleShape, elevation = 2.dp)
                            .heightIn(min = 34.dp)
                            .padding(start = 12.dp, end = 2.dp),
                    ) {
                        CircularProgressIndicator(strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Python · ${task.label}",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 180.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = RemoteTasks.formatElapsed(task.elapsedMs + (now - task.receivedAtMs)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { onStop(task.id) }, enabled = enabled, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "停止任务", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (agents.isNotEmpty() || state.dispatchHistory) {
            val active = agents.filter { !state.dispatchHistory || it.active }
            val count = active.distinctBy { it.conversationId ?: it.id }.size
            val attention = state.attentionCount ?: agents.count { it.needsAttention }
            val summary = if (attention > 0) "协作 · $attention 需关注" else if (!state.dispatchHistory) "$count 个子代理" else if (count > 0) "协作任务 · $count" else "协作记录"
            SubagentPill(summary, agents.any { it.isRunning }) { onExpandedChange(true) }
            if (!expanded) return@Column
            DisposableEffect(state.conversationId) {
                onDispose { onPage("active", false) }
            }

            var retry by remember(state.conversationId) { mutableStateOf<Pair<String, RemoteAgent>?>(null) }
            retry?.let { (op, task) ->
                val resume = op == "resume"
                val wake = op == "continue"
                val stop = op == "stop"
                val label = when {
                    wake -> "继续回报"
                    stop -> if (task.status == "queued") "取消排队" else "停止任务"
                    resume -> "继续任务"
                    else -> "重新回报"
                }
                AlertDialog(onDismissRequest = { retry = null },
                    title = { Text("$label？") },
                    text = {
                        Text(when {
                            wake -> "将在主对话发送「继续回报」，并可能开始新一轮回答。"
                            stop -> task.title
                            resume -> "将在「${task.title}」中重新发送原任务。请先确认已有改动，避免重复执行。"
                            else -> "主对话将再次收到任务状态，可能开始新一轮回答。"
                        })
                    },
                    confirmButton = {
                        TextButton(enabled = enabled, onClick = {
                            retry = null
                            if (stop) onStop(task.id) else onAction(op, task.id)
                            if (wake) onExpandedChange(false)
                        }) { Text(label) }
                    },
                    dismissButton = { TextButton(onClick = { retry = null }) { Text("取消") } })
            }
            // 仅在展开或恢复连接时选择初始页，推送更新不打断手动筛选。
            LaunchedEffect(enabled, state.conversationId, state.dispatchHistory) {
                if (enabled && state.dispatchHistory) {
                    val initial = when {
                        attention > 0 -> "attention"
                        active.isNotEmpty() -> "active"
                        agents.any { !it.archived } -> "history"
                        else -> "archive"
                    }
                    onPage(initial, false)
                }
            }
            val filter = state.dispatchFilter
            val now = rememberNow(enabled && agents.any { it.isRunning })
            // 内置子代理没有单独的历史接口，已结束的项随调度历史一起展示。
            val rows = when {
                !state.dispatchHistory || filter == "active" -> active
                filter == "history" -> state.dispatchRows + agents.filter { it.conversationId == null && !it.active }
                else -> state.dispatchRows
            }
            val selected = inspected?.let { id ->
                state.dispatchRows.firstOrNull { it.id == id }
                    ?: agents.firstOrNull { it.id == id }
                    ?: state.dispatchRefs[id]
            }
            SubagentSheet(if (selected == null) summary else "任务详情", onClose = { onExpandedChange(false) }) {
                if (selected != null) item {
                    TextButton(onClick = { onInspect(null) }) { Text("‹  协作任务") }
                    RemoteAgentRow(selected, now, trailing = {
                        TaskActions(selected, enabled && !state.dispatchLoading) { action ->
                            if (action in listOf("resume", "retry", "continue", "stop")) retry = action to selected
                            else { onAction(action, selected.id); onInspect(null) }
                        }
                    }) { onExpandedChange(false); onOpenAgent(selected.id) }
                    Row {
                        TextButton(onClick = { onExpandedChange(false); onOpenAgent(selected.id) }) {
                            Text(if (selected.waitReason == "question") "回答问题" else "打开子对话")
                        }
                        state.approvals.firstOrNull { it.isAgent && it.sourceConversationId == selected.conversationId }?.let { approval ->
                            TextButton(onClick = { onApproval(approval.requestId); onExpandedChange(false) }) { Text("处理审批") }
                        }
                    }
                }
                if (selected != null) return@SubagentSheet
                if (state.dispatchHistory) item {
                    SegmentedTabs(
                        labels = listOf("当前", if (attention > 0) "需关注 $attention" else "需关注", "历史", "归档"),
                        selectedIndex = taskFilters.indexOf(filter),
                        onSelect = { if (enabled && taskFilters[it] != filter) onPage(taskFilters[it], false) },
                    )
                }
                if (filter == "active" && rows.any { it.conversationId != null }) item {
                    Text("当前任务", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                }
                if (rows.isEmpty()) item {
                    Text(if (state.dispatchLoading) "正在读取…" else "暂无任务",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), textAlign = TextAlign.Center)
                }
                items(rows, key = { it.id }) { agent ->
                    RemoteAgentRow(agent, now, trailing = {
                        TaskActions(agent, enabled && !state.dispatchLoading) { action ->
                            when (action) {
                                "stop", "continue", "resume", "retry" -> retry = action to agent
                                else -> onAction(action, agent.id)
                            }
                        }
                    }) {
                        if (agent.conversationId != null) onInspect(agent)
                        else { onExpandedChange(false); onOpenAgent(agent.id) }
                    }
                }
                if (filter == "active" && rows.any { it.reportMode == "合并回报" }) item {
                    Text("同组任务结束后合并回报到主对话", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (filter != "active" && state.dispatchNext != null && state.dispatchHistory) item {
                    TextButton(enabled = enabled && !state.dispatchLoading, onClick = { onPage(filter, true) }) { Text("加载更多") }
                }
                if (filter == "history" && !state.dispatchLoading && rows.count { it.canArchive } > 1) item {
                    TextButton(enabled = enabled, onClick = { onAction("tidy", "") }) { Text("归档已结束的任务") }
                }
            }
        }
    }
}

@Composable
private fun TaskActions(agent: RemoteAgent, enabled: Boolean, onAction: (String) -> Unit) {
    val actions = buildList {
        if (agent.canStop) add("stop" to if (agent.status == "queued") "取消排队" else "停止")
        if (agent.canResume) add("resume" to "继续任务")
        if (agent.canRetry) {
            if (agent.report == "deferred") add("continue" to "继续回报") else add("retry" to "重新回报")
            add("dismiss" to "取消回报")
        }
        if (agent.canArchive) add(if (agent.archived) "restore" to "移出归档" else "archive" to "归档")
    }
    if (actions.isEmpty()) return
    val single = actions.singleOrNull()
    if (single != null) {
        TextButton(enabled = enabled, onClick = { onAction(single.first) }) { Text(single.second) }
        return
    }
    var open by remember(agent.id) { mutableStateOf(false) }
    Box {
        IconButton(enabled = enabled, onClick = { open = true }) {
            Icon(Icons.Filled.MoreHoriz, "任务操作")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { (action, label) ->
                DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = {
                    open = false
                    onAction(action)
                })
            }
        }
    }
}

@Composable
internal fun RemoteDispatchSummary(
    group: List<RemoteAgent>, live: Boolean, onOpenAgent: (String) -> Unit, onOpenList: () -> Unit,
) {
    val single = group.singleOrNull()
    val now = rememberNow(live && single?.isRunning == true)
    val elapsed = single?.elapsedMs?.let {
        RemoteTasks.formatElapsed(if (single.isRunning) it + (now - single.receivedAtMs) else it)
    }
    SubagentSummary(
        title = single?.title?.takeIf { it.isNotBlank() } ?: "${group.size} 个子代理",
        state = if (single != null) listOfNotNull(single.engine, single.stateText, single.reportText, elapsed).joinToString(" · ")
            else group.groupingBy { RemoteTasks.statusText(it.status) }.eachCount().entries
                .joinToString(" · ") { "${it.value} 个${it.key}" },
        running = group.any { it.isRunning }, failed = group.any { it.status == "failed" },
    ) { if (single != null) onOpenAgent(single.id) else onOpenList() }
}
