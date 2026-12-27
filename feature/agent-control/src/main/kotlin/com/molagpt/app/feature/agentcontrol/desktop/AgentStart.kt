package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.RemoteModelChoice
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.model.RemoteSettings
import com.molagpt.app.core.render.ToolChip

/** 外部 Agent 新对话的起始页：可选一个项目，并接续其中的终端会话；不选时在对话自己的目录里运行。 */
@Composable
internal fun AgentStart(
    settings: RemoteSettings,
    draft: RemoteDraftUi,
    machineName: String,
    enabled: Boolean,
    onPickProject: (projectId: String?) -> Unit,
    onPickSession: (sessionId: String) -> Unit,
    contentPadding: PaddingValues,
    listState: LazyListState,
) {
    val cs = MaterialTheme.colorScheme
    LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item(key = "agent") {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    com.molagpt.app.core.render.RemoteAgentIcon(settings.provider, Modifier.size(30.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(settings.provider, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "在 $machineName 上运行",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (draft.project == null && draft.projects.isNotEmpty()) {
            item(key = "projects") { StartHeader("项目") }
            items(draft.projects, key = { "project-${it.id}" }) { project ->
                StartRow(enabled, onClick = { onPickProject(project.id) }) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(12.dp))
                    StartRowTitle(project.name, Modifier.weight(1f))
                    project.source?.let {
                        Spacer(Modifier.width(12.dp))
                        Text(it, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                }
            }
        } else if (draft.project != null) {
            item(key = "selected-project") {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    RemoteProjectControl(draft.projects, draft.project, enabled, onPickProject, compact = false)
                }
                if (draft.loadingSessions) StartHeader("正在读取终端会话…")
                else if (draft.sessions.isEmpty()) StartHeader("暂无可接续的终端会话")
            }
        }
        if (draft.sessions.isNotEmpty()) {
            item(key = "sessions") { StartHeader("终端会话") }
            items(draft.sessions, key = { "session-${it.id}" }) { session ->
                StartRow(enabled, onClick = { onPickSession(session.id) }) {
                    StartRowTitle(session.title, Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Text(relativeTime(session.updatedAtMs), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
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
        label = settings.model.substringAfter(" · "),
        limitLabel = true,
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
    val group = groups.firstOrNull { it.providerId == settings.providerId }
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
                    val alias = model.label.substringBefore(" · ").takeIf {
                        model.label.contains(" · ") && it.equals(model.id, ignoreCase = true)
                    }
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
