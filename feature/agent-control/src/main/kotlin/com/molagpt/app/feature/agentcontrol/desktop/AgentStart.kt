package com.molagpt.app.feature.agentcontrol.desktop

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.DesktopConversation
import com.molagpt.app.core.model.desktopFamilies
import com.molagpt.app.core.model.desktopThreadTitle
import com.molagpt.app.core.model.RemoteModelChoice
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.model.RemoteSettings
import com.molagpt.app.core.render.DesktopThreadToggle
import com.molagpt.app.core.render.RemoteConversationLogos
import com.molagpt.app.core.render.MolaSearchField
import com.molagpt.app.core.render.SegmentedTabs
import com.molagpt.app.core.render.ToolChip
import kotlinx.coroutines.launch

/** 目录展开只读。只有点击新建才改变草稿的工作目录。 */
@Composable
internal fun AgentStart(
    agentName: String,
    draft: RemoteDraftUi,
    directory: List<DesktopConversation>,
    writing: Boolean,
    enabled: Boolean,
    onNew: (String?) -> Unit,
    onOpen: (String) -> Unit,
    onLoadSessions: (String?) -> Unit,
    onContinue: (AgentThread) -> Unit,
    drawerOpen: Boolean,
    contentPadding: PaddingValues,
    listState: LazyListState,
) {
    val cs = MaterialTheme.colorScheme
    val projects = draft.projects
    val history = remember(agentName, draft.history, directory, projects) {
        // 旧电脑的侧边栏只给出项目名。同名时保留在最近对话，不猜测目录。
        val own = draft.history ?: directory.filter { it.providerLabel == agentName }.map { row ->
            val project = row.projectName?.let { name ->
                projects.singleOrNull { it.name == name }?.id ?: "unknown:${row.id}"
            }
            AgentThread(row.id, row.title, row.updatedAtMs, project, parentId = row.parentId, childState = row.dispatchAlert)
        }
        // agentHistory 只含当前引擎。其他引擎的子对话随父项展示，不混入其他项目的根会话。
        val children = directory.groupBy { it.parentId }
        val known = own.mapTo(mutableSetOf()) { it.id }
        buildList {
            for (thread in own) {
                val group = children[thread.id].orEmpty()
                val waiting = group.count { it.pendingApprovals > 0 || it.pendingQuestions > 0 }
                val running = group.count { it.busy }
                add(thread.copy(providerLabel = agentName, childState = when {
                    waiting > 0 -> "$waiting 待处理"
                    thread.childState != null -> thread.childState
                    running > 0 -> "$running 运行中"
                    else -> null
                }))
                for (child in group) if (known.add(child.id)) {
                    add(AgentThread(child.id, child.title, child.updatedAtMs, thread.projectId,
                        parentId = thread.id, providerLabel = child.providerLabel))
                }
            }
        }.sortedByDescending { it.updatedAtMs }
    }
    val threads = remember(history, draft.terminalHistory) {
        (history + draft.terminalHistory).sortedByDescending { it.updatedAtMs }
    }
    val expandedParents = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
    val byProject = remember(threads) { threads.groupBy { it.projectId }.mapValues { it.value.groupThreads() } }
    val names = remember(projects) { projects.associate { it.id to it.name } }
    // 展开后补到的终端记录不改变项目顺序。
    val folders = remember(projects, history) {
        val latest = history.groupBy { it.projectId }
        projects.sortedByDescending { latest[it.id]?.firstOrNull()?.updatedAtMs ?: 0L }
    }
    var recent by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf(history.firstOrNull { it.projectId in names }?.projectId) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<AgentThread?>(null) }
    fun open(row: AgentThread) {
        if (row.terminal) confirm = row else onOpen(row.id)
    }
    val selected = if (writing) draft.project?.id.orEmpty() else expanded
    val folder = selected?.takeIf { it in names }
    val ready = enabled && !draft.loadingProjects
    LaunchedEffect(folder, ready) {
        if (ready) onLoadSessions(folder)
    }
    val loading = folder != null && draft.loadingSessions
    val scope = rememberCoroutineScope()
    fun resetSearch() {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching && !drawerOpen, onBack = ::resetSearch)
    fun toggle(id: String, index: Int) {
        expanded = if (expanded == id && !searching) null else id
        showAll = false
        if (searching) {
            resetSearch()
            recent = false
            scope.launch { listState.scrollToItem(index) }
        } else if (expanded == id) {
            val layout = listState.layoutInfo
            val row = layout.visibleItemsInfo.firstOrNull { it.key == "project:$id" }
            if (row != null && row.offset + row.size * 3 > layout.viewportEndOffset - layout.afterContentPadding) {
                scope.launch { listState.animateScrollToItem(index) }
            }
        }
    }
    val term = query.trim()
    val results = remember(threads, term, names) {
        threads.filter {
            val project = it.projectId?.let { id -> names[id] ?: "其他项目" } ?: "无项目"
            term.isEmpty() || it.title.contains(term, true) || project.contains(term, true)
        }.groupThreads()
    }
    val matches = if (searching) folders.filter { it.name.contains(term, true) } else folders
    Column(Modifier.fillMaxSize().padding(start = 12.dp, top = contentPadding.calculateTopPadding(), end = 12.dp)) {
        if (writing) {
            RemoteProjectControl(projects, draft.project, ready, onNew, compact = false)
        } else if (searching) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MolaSearchField(query, { query = it }, "搜索项目或对话", Modifier.weight(1f))
                TextButton(onClick = ::resetSearch) { Text("取消") }
            }
        } else {
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SegmentedTabs(listOf("项目", "最近对话"), if (recent) 1 else 0, {
                    recent = it == 1
                }, Modifier.weight(1f))
                IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "搜索项目或对话") }
            }
        }
        val rowsState = when {
            searching -> rememberLazyListState()
            recent -> rememberLazyListState()
            else -> listState
        }
        LazyColumn(
            state = rowsState,
            modifier = Modifier.fillMaxSize(),
            // 列表从状态胶囊后面滚过，仅在末尾为底栏留出空间。
            contentPadding = PaddingValues(top = 6.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
        ) {
            if (!writing && (!recent || searching)) {
                matches.forEach { project ->
                    val id = project.id
                    val isExpanded = !searching && expanded == id
                    item("project:$id") {
                        ProjectRow(project.name, isExpanded, ready,
                            onExpand = { toggle(id, folders.indexOf(project)) },
                            onNew = { onNew(id) })
                    }
                    if (isExpanded) {
                        sessionRows(byProject[id].orEmpty(), loading, enabled, showAll, { showAll = !showAll }, expandedParents, ::open)
                    }
                }
                if (!searching && byProject[null].orEmpty().isNotEmpty()) {
                    item("no-project") {
                        ProjectRow("无项目", expanded == "", enabled,
                            onExpand = { expanded = if (expanded == "") null else ""; showAll = false },
                            onNew = { onNew(null) })
                    }
                    if (expanded == "") sessionRows(byProject[null].orEmpty(), false, enabled, showAll, { showAll = !showAll }, expandedParents, ::open)
                }
            }
            if (writing) {
                item { StartHeader("继续对话") }
                sessionRows(byProject[folder].orEmpty(), loading, enabled, true, null, expandedParents, ::open)
            } else if (recent || searching) {
                if (searching && results.isNotEmpty()) item { StartHeader("对话") }
                val recentRows = if (searching) results else results.visibleThreads(expandedParents)
                items(recentRows, key = { "recent:${it.terminal}:${it.projectId}:${it.id}" }) { row ->
                    StartRow(enabled, { open(row) }) {
                        val nested = !searching && row.parentId != null && results.any { it.id == row.parentId }
                        if (!row.terminal) RemoteConversationLogos(row.providerLabel,
                            if (searching || expandedParents[row.id] == true) emptyList() else row.childProviders,
                            Modifier.padding(start = if (nested) 22.dp else 0.dp, end = 8.dp))
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            StartRowTitle(if (searching && row.parentId != null) "子任务 · ${row.title.removePrefix("子任务 · ")}" else row.title)
                            Text(row.projectId?.let { names[it] ?: "其他项目" } ?: "无项目",
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (!searching) ThreadToggle(row, expandedParents)
                        if (row.terminal) Icon(Icons.Filled.Terminal, "终端会话", Modifier.padding(end = 6.dp).size(16.dp), cs.onSurfaceVariant)
                        SessionTime(row.updatedAtMs)
                    }
                }
                if (results.isEmpty() && (!searching || matches.isEmpty())) {
                    item { StartHeader(if (searching) "未找到项目或对话" else "暂无最近对话") }
                }
            } else if (folders.isEmpty() && byProject[null].isNullOrEmpty()) {
                item { StartHeader("暂无项目") }
            }
        }
    }
    confirm?.let { session ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("接续终端会话？") },
            text = { Text("「${session.title}」将加入电脑上的 MolaGPT 对话列表。") },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    confirm = null
                    onContinue(session)
                }) { Text("接续对话") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ProjectRow(name: String, open: Boolean, enabled: Boolean, onExpand: () -> Unit, onNew: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val tint = if (open) cs.primary else cs.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .then(if (open) Modifier.background(cs.surfaceContainer) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(enabled = enabled, onClick = onExpand)
            .heightIn(min = 52.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (open) Icons.Outlined.FolderOpen else Icons.Outlined.Folder, null, Modifier.size(20.dp), tint)
            Spacer(Modifier.width(10.dp))
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = if (open) 2 else 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
                if (open) "收起" else "展开", Modifier.size(19.dp), tint)
        }
        IconButton(enabled = enabled, onClick = onNew) {
            Icon(Icons.Outlined.Edit, "在${name}中新建对话", Modifier.size(19.dp), tint)
        }
    }
}

private fun List<AgentThread>.groupThreads() =
    desktopFamilies({ if (it.terminal) "terminal:${it.projectId}/${it.id}" else it.id }, { it.parentId })
        .flatMap { family -> family.mapIndexed { index, row ->
            row.copy(title = desktopThreadTitle(row.title, row.parentId, index > 0),
                childProviders = if (index == 0) family.drop(1).map { it.providerLabel } else emptyList())
        } }

private fun List<AgentThread>.visibleThreads(expanded: Map<String, Boolean>): List<AgentThread> {
    val ids = filterNot { it.terminal }.mapTo(mutableSetOf()) { it.id }
    return filter { it.parentId == null || it.parentId !in ids || expanded[it.parentId] == true }
}

@Composable
private fun ThreadToggle(row: AgentThread, expanded: MutableMap<String, Boolean>) {
    val count = row.childProviders.size
    if (count == 0 || row.terminal) return
    val open = expanded[row.id] == true
    DesktopThreadToggle(open, count, row.childState ?: count.toString()) { expanded[row.id] = !open }
}

private fun LazyListScope.sessionRows(
    list: List<AgentThread>, loading: Boolean, enabled: Boolean,
    all: Boolean, toggle: (() -> Unit)?, expanded: MutableMap<String, Boolean>, onOpen: (AgentThread) -> Unit,
) {
    val indent = if (toggle == null) 0.dp else 30.dp
    val rows = list.visibleThreads(expanded)
    val roots = rows.filter { it.parentId == null || rows.none { p -> p.id == it.parentId } }
    val preview = roots.take(3)
    items(if (all) rows else rows.filter { it in preview || preview.any { p -> p.id == it.parentId } }, key = { "session:${it.terminal}:${it.id}" }) { row ->
        Box(Modifier.padding(start = if (row in roots) indent else indent + 22.dp)) {
            StartRow(enabled, { onOpen(row) }) {
                if (!row.terminal) RemoteConversationLogos(row.providerLabel,
                    if (expanded[row.id] == true) emptyList() else row.childProviders, Modifier.padding(end = 8.dp))
                StartRowTitle(row.title, Modifier.weight(1f))
                ThreadToggle(row, expanded)
                if (row.terminal) Icon(Icons.Filled.Terminal, "终端会话", Modifier.padding(start = 6.dp).size(16.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(10.dp))
                SessionTime(row.updatedAtMs)
            }
        }
    }
    if (loading || list.isEmpty()) item {
        Box(Modifier.padding(start = indent)) { StartHeader(if (loading) "正在读取终端会话…" else "暂无对话") }
    }
    if (toggle != null && roots.size > 3) item {
        TextButton(onClick = toggle, modifier = Modifier.padding(start = indent)) {
            Text(if (all) "收起" else "查看全部 ${list.size} 条")
        }
    }
}

@Composable
private fun SessionTime(time: Long) {
    Text(relativeTime(time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}


@Composable
private fun StartHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun StartRow(enabled: Boolean, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun StartRowTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

// 只有前缀等于模型 ID 时才是别名。DSH 的“模型名 · 登录方式”需要完整显示。
private fun modelAlias(label: String, id: String): String? =
    label.substringBefore(" · ", "").takeIf { it.isNotEmpty() && it.equals(id, ignoreCase = true) }

/** 外部 Agent 内部使用的模型。Agent 本身在顶栏选择，这里只换它的模型。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentModelControl(
    settings: RemoteSettings,
    groups: List<RemoteModelGroup>,
    loading: Boolean,
    enabled: Boolean,
    onOpen: () -> Unit,
    onSelect: (RemoteModelGroup, RemoteModelChoice) -> Unit,
) {
    var showSheet by remember { mutableStateOf(false) }
    ToolChip(
        label = if (modelAlias(settings.model, settings.modelId) != null) settings.model.substringAfter(" · ") else settings.model,
        checked = false,
        enabled = enabled,
        onClick = {
            showSheet = true
            onOpen()
        },
        leadingIcon = Icons.Outlined.Memory,
        trailingIcon = Icons.Filled.ArrowDropDown,
        role = Role.Button,
    )
    if (!showSheet) return
    val group = groups.firstOrNull { it.providerId == settings.providerId && it.models.isNotEmpty() }
    ModalBottomSheet(
        onDismissRequest = { showSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(),
        ) {
            Text(
                "模型",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (group == null) {
                Text(
                    if (loading) "正在获取模型..." else "暂无可用模型",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 14.dp),
                )
            }
            group?.models.orEmpty().forEach { model ->
                val current = model.id == settings.modelId
                Row(
                    Modifier.fillMaxWidth().selectable(
                        selected = current,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = {
                            showSheet = false
                            if (!current && group != null) onSelect(group, model)
                        },
                    ).padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val alias = modelAlias(model.label, model.id)
                    if (alias != null) {
                        Text(alias, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 6.dp, vertical = 3.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (alias != null) model.label.substringAfter(" · ") else model.label,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    RadioButton(selected = current, onClick = null, enabled = enabled)
                }
            }
        }
    }
}
