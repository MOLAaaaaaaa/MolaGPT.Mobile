package com.molagpt.app.feature.chat.questions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import com.molagpt.app.core.model.UserQuestionOption
import com.molagpt.app.core.model.UserQuestionTimeoutPolicy
import java.util.Locale

/** 剩余毫秒向上取整显示，避免最后一秒提前显示为 00:00；样例 290000 → 04:50。 */
fun questionRemainingClock(remainingMs: Long): String {
    val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(Locale.ROOT, seconds / 60L, seconds % 60L)
}

/** 临时替代普通输入区的问答卡片；只读状态在历史消息里，由 ToolCallView 展示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteUserQuestionCard(
    ui: RemotePendingQuestionUi,
    enabled: Boolean,
    onOption: (questionId: String, optionId: String) -> Unit,
    onCustom: (questionId: String, text: String) -> Unit,
    onSkip: (questionId: String) -> Unit,
    onDelegate: (questionId: String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSubmit: () -> Unit,
    agentName: String = "MolaGPT",
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pending = ui.pending
    val page = ui.page.coerceIn(0, pending.questions.lastIndex)
    val question = pending.questions[page]
    val draft = ui.drafts[question.id] ?: UserQuestionDrafting.initial()
    val editable = enabled && !ui.submitting && !ui.expired
    val allComplete = UserQuestionDrafting.toAnswers(pending.questions, ui.drafts) != null
    val valid = UserQuestionDrafting.isValid(question, draft)
    val cs = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var otherOpen by remember(pending.requestId, page) { mutableStateOf(draft.custom.isNotEmpty()) }
    val textOnly = question.options.isEmpty()
    val selectedOption = if (draft.choice == UserQuestionChoice.ANSWERED) draft.selectedIds else emptySet()
    val clock = questionRemainingClock(ui.remainingMs)
    val policyLabel = if (pending.timeoutPolicy == UserQuestionTimeoutPolicy.DELEGATED) "交给 $agentName 决定" else "跳过"
    val kind = when {
        textOnly -> "简答"
        question.multiSelect -> "可多选"
        else -> "单选"
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cs.surface,
        border = BorderStroke(1.dp, cs.outline),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).heightIn(max = 480.dp),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (pending.questions.size > 1) "${page + 1} / ${pending.questions.size} · $kind" else kind,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        ui.submitting -> "正在提交…"
                        ui.expired -> "已超时"
                        !enabled -> "已离线"
                        else -> "$clock 后$policyLabel"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (ui.expired) MaterialTheme.colorScheme.error else cs.onSurfaceVariant,
                )
                IconButton(onClick = onStop, enabled = enabled, modifier = Modifier.semantics { contentDescription = "停止生成" }) {
                    Box(Modifier.size(14.dp).background(cs.onSurfaceVariant, RoundedCornerShape(3.dp)))
                }
            }
            key(pending.requestId, question.id) {
                val scroll = rememberScrollState()
                val focusRequester = remember { FocusRequester() }
                Column(Modifier.weight(1f, fill = false).verticalScroll(scroll)) {
                    question.header?.let {
                        Text(it, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                    Text(question.question, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    question.options.forEach { option ->
                        QuestionOptionRow(
                            option = option,
                            selected = option.id in selectedOption,
                            multiSelect = question.multiSelect,
                            enabled = editable,
                            onClick = {
                                if (!question.multiSelect) otherOpen = false
                                onOption(question.id, option.id)
                            },
                        )
                    }
                    if (!textOnly) {
                        TextButton(
                            enabled = editable,
                            colors = ButtonDefaults.textButtonColors(contentColor = if (otherOpen) cs.secondary else cs.onSurfaceVariant),
                            onClick = {
                                otherOpen = !otherOpen
                                if (!otherOpen && draft.custom.isNotEmpty()) onCustom(question.id, "")
                            },
                        ) { Text(if (otherOpen) "取消其他回答" else "其他") }
                    }
                    if (textOnly || otherOpen) {
                        OutlinedTextField(
                            value = draft.custom,
                            onValueChange = { onCustom(question.id, it) },
                            enabled = editable,
                            maxLines = 3,
                            placeholder = { Text(if (textOnly) "输入回答" else "输入其他回答") },
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        )
                        if (!textOnly) LaunchedEffect(Unit) {
                            if (editable && draft.custom.isEmpty()) focusRequester.requestFocus()
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (page > 0) {
                        TextButton(
                            onClick = onPrevious,
                            enabled = editable,
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.onSurfaceVariant),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) {
                            Text("上一题")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            otherOpen = false
                            focus.clearFocus()
                            onSkip(question.id)
                        },
                        enabled = editable,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (draft.choice == UserQuestionChoice.SKIPPED) cs.secondaryContainer else Color.Transparent,
                            contentColor = if (draft.choice == UserQuestionChoice.SKIPPED) cs.onSecondaryContainer else cs.onSurfaceVariant,
                        ),
                    ) { Text("跳过") }
                    OutlinedButton(
                        onClick = {
                            otherOpen = false
                            focus.clearFocus()
                            onDelegate(question.id)
                        },
                        enabled = editable,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (draft.choice == UserQuestionChoice.DELEGATED) cs.secondaryContainer else Color.Transparent,
                            contentColor = if (draft.choice == UserQuestionChoice.DELEGATED) cs.onSecondaryContainer else cs.onSurfaceVariant,
                        ),
                    ) { Text("交给 $agentName 决定") }
                }
                val last = page == pending.questions.lastIndex
                Button(
                    onClick = {
                        if (last) onSubmit() else {
                            focus.clearFocus()
                            onNext()
                        }
                    },
                    enabled = editable && (if (last) allComplete else valid),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.secondary,
                        contentColor = cs.onSecondary,
                        disabledContainerColor = cs.surfaceContainerHigh,
                        disabledContentColor = cs.onSurfaceVariant,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    if (ui.submitting) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.secondary)
                    } else {
                        Text(if (last) "提交" else "下一题")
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
            .padding(vertical = 4.dp)
            .clip(shape)
            .background(if (selected) cs.primary.copy(alpha = 0.08f) else Color.Transparent)
            .border(1.dp, if (selected) cs.primary else cs.outline, shape)
            .selectable(selected = selected, enabled = enabled, role = if (multiSelect) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiSelect) {
            Checkbox(checked = selected, onCheckedChange = null, enabled = enabled)
        } else {
            RadioButton(selected = selected, onClick = null, enabled = enabled)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(end = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(option.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
                if (option.recommended) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "推荐",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.secondary,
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
