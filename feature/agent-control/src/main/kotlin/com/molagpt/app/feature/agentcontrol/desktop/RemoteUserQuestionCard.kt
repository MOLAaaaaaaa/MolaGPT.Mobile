package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.model.UserQuestionOption
import com.molagpt.app.core.model.UserQuestionTimeoutPolicy
import java.util.Locale

/** 剩余毫秒向上取整显示，避免最后一秒提前显示为 00:00；样例 290000 → 04:50。 */
internal fun questionRemainingClock(remainingMs: Long): String {
    val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(Locale.ROOT, seconds / 60L, seconds % 60L)
}

/** 固定于输入框上方的原生问答卡片；只读状态在历史消息里，由 ToolCallView 展示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteUserQuestionCard(
    ui: RemotePendingQuestionUi,
    enabled: Boolean,
    onOption: (questionId: String, optionId: String) -> Unit,
    onCustom: (questionId: String, text: String) -> Unit,
    onSkip: (questionId: String) -> Unit,
    onDelegate: (questionId: String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pending = ui.pending
    val page = ui.page.coerceIn(0, pending.questions.lastIndex)
    val question = pending.questions[page]
    val draft = ui.drafts[question.id] ?: UserQuestionDrafting.initial()
    val editable = enabled && !ui.submitting && !ui.expired
    val allComplete = UserQuestionDrafting.toAnswers(pending.questions, ui.drafts) != null
    val completed = UserQuestionDrafting.completedCount(pending.questions, ui.drafts)
    val scroll = rememberScrollState()
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val focusRequester = remember(question.id) { FocusRequester() }
    val selectedOption = if (draft.choice == UserQuestionChoice.ANSWERED) draft.selectedIds else emptySet()
    val clock = questionRemainingClock(ui.remainingMs)
    val policyLabel = if (pending.timeoutPolicy == UserQuestionTimeoutPolicy.DELEGATED) "交给 Agent 决定" else "跳过"
    val kind = when {
        question.options.isEmpty() -> "纯文本"
        question.multiSelect -> "可多选"
        else -> "单选"
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cs.surface,
        border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.34f)),
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(max = 370.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "待回答 · ${page + 1}/${pending.questions.size} · $kind",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        ui.submitting -> "正在提交…"
                        ui.expired -> "等待电脑确认…"
                        !enabled -> "已离线"
                        else -> "$clock 后$policyLabel"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ui.expired) MaterialTheme.colorScheme.error else cs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                question.header?.let { header ->
                    Text(header, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                }
                Text(question.question, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (question.options.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    question.options.forEach { option ->
                        QuestionOptionRow(
                            option = option,
                            selected = option.id in selectedOption,
                            multiSelect = question.multiSelect,
                            enabled = editable,
                            onClick = { onOption(question.id, option.id) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = draft.custom,
                    onValueChange = { text ->
                        if (editable) onCustom(question.id, text)
                    },
                    enabled = editable,
                    singleLine = true,
                    label = { Text(if (question.options.isEmpty()) "你的回答" else "其他") },
                    placeholder = if (draft.choice == UserQuestionChoice.SKIPPED || draft.choice == UserQuestionChoice.DELEGATED) {
                        { Text("已选择特殊处理，输入可改为正常作答") }
                    } else null,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    // 卡片内回车只结束编辑，不触发普通聊天发送。
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "已明确 $completed / ${pending.questions.size} 题",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (page == pending.questions.lastIndex && !allComplete && editable) {
                Text(
                    "还有未完成的问题，请作答或选择跳过／交给 Agent 决定。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.padding(bottom = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (page > 0) {
                    OutlinedButton(onClick = onPrevious, enabled = editable, contentPadding = PaddingValues(horizontal = 12.dp)) {
                        Text("上一步")
                    }
                }
                OutlinedButton(
                    onClick = { onSkip(question.id) },
                    enabled = editable,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (draft.choice == UserQuestionChoice.SKIPPED) cs.secondaryContainer else Color.Transparent,
                    ),
                ) { Text("跳过本题") }
                OutlinedButton(
                    onClick = { onDelegate(question.id) },
                    enabled = editable,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (draft.choice == UserQuestionChoice.DELEGATED) cs.secondaryContainer else Color.Transparent,
                    ),
                ) { Text("交给 Agent 决定") }
                if (page < pending.questions.lastIndex) {
                    FilledTonalButton(
                        onClick = onNext,
                        enabled = editable,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) { Text("下一步") }
                } else {
                    Button(
                        onClick = onSubmit,
                        enabled = editable && allComplete,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        if (ui.submitting) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text("提交全部")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionOptionRow(
    option: UserQuestionOption,
    selected: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(shape)
            .background(if (selected) cs.primary.copy(alpha = 0.08f) else Color.Transparent)
            .border(1.dp, if (selected) cs.primary.copy(alpha = 0.5f) else cs.outlineVariant.copy(alpha = 0.45f), shape)
            .selectable(selected = selected, enabled = enabled, role = if (multiSelect) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiSelect) {
            Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
        } else {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f).padding(end = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(option.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                if (option.recommended) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "推荐",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(cs.primary.copy(alpha = 0.12f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            option.description?.let { description ->
                Text(description, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        }
    }
}
