package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.RemoteApproval
import com.molagpt.app.core.model.RemoteApprovalDecision
import com.molagpt.app.core.render.FileChangesView
import com.molagpt.app.core.render.PlainOutputView

/**
 * 外部 Agent 待审批的操作。处理之前发不出新消息，所以它占用输入区的位置。
 * 计划的正文在对话里，卡片只给选择。
 */
@Composable
internal fun AgentApprovalCard(
    approval: RemoteApproval,
    enabled: Boolean,
    modeControl: (@Composable () -> Unit)? = null,
    onOpenConversation: (String) -> Unit,
    onStop: () -> Unit,
    onDecide: (decision: String, note: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var noteOpen by rememberSaveable(approval.requestId) { mutableStateOf(false) }
    var note by rememberSaveable(approval.requestId) { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cs.surface,
        border = BorderStroke(1.dp, cs.outline),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(max = 480.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            approval.sourceConversationId?.let { source ->
                Text(
                    approval.sourceTitle ?: "子任务",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onOpenConversation(source) }.padding(vertical = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (approval.changes.size > 1) "修改 ${approval.changes.size} 个文件" else
                        approval.sourceTitle?.let { approval.displayName.removePrefix("$it · ") } ?: approval.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                if (modeControl != null) androidx.compose.runtime.key(approval.requestId) { modeControl() }
                else Pill("待审批", agentPalette().amber, agentPalette().amberSoft)
                IconButton(onClick = onStop, enabled = enabled, modifier = Modifier.semantics { contentDescription = "停止生成" }) {
                    Box(Modifier.size(14.dp).background(cs.onSurfaceVariant, RoundedCornerShape(3.dp)))
                }
            }
            if (!approval.isPlan) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { ApprovalContent(approval) }
            }
            if (noteOpen) {
                NoteInput(
                    note = note,
                    placeholder = if (approval.isPlan) "说明需要调整的内容" else "说明拒绝原因或替代做法",
                    enabled = enabled,
                    onChange = { note = it },
                    onCancel = { noteOpen = false },
                    onSend = { onDecide(RemoteApprovalDecision.DENY, note) },
                )
            } else if (approval.isPlan) {
                PlanActions(enabled, RemoteApprovalDecision.PLAN_AUTO in approval.options, onEdit = { noteOpen = true }, onDecide = { onDecide(it, null) })
            } else {
                OperationActions(approval, enabled, onExplain = { noteOpen = true }, onDecide = { onDecide(it, null) })
            }
        }
    }
}

@Composable
private fun ApprovalContent(approval: RemoteApproval) {
    val cs = MaterialTheme.colorScheme
    approval.summary?.takeIf { it.isNotBlank() }?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium)
    }
    approval.codePreview?.takeIf { it.isNotBlank() }?.let { command ->
        PlainOutputView(command, wrap = true, maxHeight = Dp.Unspecified)
        approval.resolvedPath?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
    }
    if (approval.changes.isNotEmpty()) {
        FileChangesView(approval.changes, maxDiffHeight = Dp.Unspecified)
    }
    approval.argumentsPreview?.takeIf { it.isNotBlank() }?.let {
        PlainOutputView(it, wrap = true, maxHeight = Dp.Unspecified)
    }
    approval.sessionGrant?.let { scope ->
        Text(scope, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
    if (approval.clipped) {
        Text("内容过长，未完整显示", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

private val ActionPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

@Composable
private fun OperationActions(approval: RemoteApproval, enabled: Boolean, onExplain: () -> Unit, onDecide: (String) -> Unit) {
    if (RemoteApprovalDecision.SESSION in approval.options) {
        OutlinedButton(
            onClick = { onDecide(RemoteApprovalDecision.SESSION) },
            enabled = enabled,
            contentPadding = ActionPadding,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (approval.sessionGrant == null) "本对话内允许" else "按此范围允许")
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onDecide(RemoteApprovalDecision.DENY) }, enabled = enabled, contentPadding = ActionPadding) { Text("拒绝") }
        if (approval.acceptsNote) {
            TextButton(onClick = onExplain, enabled = enabled, contentPadding = ActionPadding) { Text("拒绝并说明", maxLines = 1) }
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = { onDecide(RemoteApprovalDecision.ONCE) }, enabled = enabled, contentPadding = ActionPadding) { Text("允许一次") }
    }
}

@Composable
private fun PlanActions(enabled: Boolean, allowAuto: Boolean, onEdit: () -> Unit, onDecide: (String) -> Unit) {
    Button(
        onClick = { onDecide(RemoteApprovalDecision.PLAN) },
        enabled = enabled,
        contentPadding = ActionPadding,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("批准，按需审批") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onEdit, enabled = enabled, contentPadding = ActionPadding, modifier = Modifier.weight(1f)) {
            Text("继续修改", maxLines = 1)
        }
        if (allowAuto) OutlinedButton(
            onClick = { onDecide(RemoteApprovalDecision.PLAN_AUTO) },
            enabled = enabled,
            contentPadding = ActionPadding,
            modifier = Modifier.weight(1f),
        ) { Text("批准，自动审批", maxLines = 1) }
    }
}

@Composable
private fun NoteInput(
    note: String,
    placeholder: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        value = note,
        onValueChange = onChange,
        enabled = enabled,
        maxLines = 4,
        placeholder = { Text(placeholder) },
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        TextButton(onClick = onCancel, contentPadding = ActionPadding) { Text("取消") }
        Button(onClick = onSend, enabled = enabled && note.isNotBlank(), contentPadding = ActionPadding) { Text("发送") }
    }
}
