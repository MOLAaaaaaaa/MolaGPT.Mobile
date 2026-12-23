package com.molagpt.app.feature.chat.questions

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.network.MolaGptChatService
import com.molagpt.app.core.network.UserQuestionSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ChatQuestionCard(runId: String, snapshot: UserQuestionSnapshot, service: MolaGptChatService, stop: () -> Unit) {
    val pending = snapshot.pendingQuestion
    key(runId, pending.requestId) {
        val store = RemoteQuestionDraftStore.shared
        val cid = pending.conversationId
        val saved = remember {
            store.retain("chat", cid, pending.requestId)
            store.load("chat", cid, pending.requestId)
        }
        var page by remember { mutableIntStateOf(saved?.page ?: 0) }
        var drafts by remember { mutableStateOf(saved?.drafts ?: emptyMap<String, UserQuestionDraft>()) }
        var submitting by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var remaining by remember { mutableLongStateOf(snapshot.remainingMs) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(snapshot.serverNowMs) {
            val deadline = android.os.SystemClock.elapsedRealtime() + snapshot.remainingMs
            do {
                remaining = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
                delay(500)
            } while (remaining > 0)
        }
        val q = pending.questions[page]
        fun save() = store.saveDraft("chat", cid, pending.requestId, page, drafts)
        fun change(id: String, edit: (UserQuestion, UserQuestionDraft) -> UserQuestionDraft) {
            if (id != q.id || submitting || remaining <= 0) return
            drafts = drafts + (id to edit(q, drafts[id] ?: UserQuestionDraft()))
            failed = false
            save()
        }
        Column {
            if (failed) Text("提交失败，请重试", color = MaterialTheme.colorScheme.error)
            RemoteUserQuestionCard(
                ui = RemotePendingQuestionUi(pending, remaining, page, drafts, submitting),
                enabled = true,
                onStop = stop,
                onOption = { id, option -> change(id) { question, draft -> UserQuestionDrafting.toggleOption(question, draft, option) } },
                onCustom = { id, text -> change(id) { question, draft -> UserQuestionDrafting.setCustom(question, draft, text) } },
                onSkip = { change(it, UserQuestionDrafting::toggleSkip) },
                onDelegate = { change(it, UserQuestionDrafting::toggleDelegate) },
                onPrevious = { if (page > 0) { page--; save() } },
                onNext = { if (page < pending.questions.lastIndex) { page++; save() } },
                onSubmit = {
                    val answers = UserQuestionDrafting.toAnswers(pending.questions, drafts)
                    if (answers != null && !submitting && remaining > 0) {
                        submitting = true
                        scope.launch {
                            try {
                                failed = !service.answerQuestion(runId, snapshot, answers)
                                if (!failed) store.clearRequest("chat", cid, pending.requestId)
                            } finally { submitting = false }
                        }
                    }
                },
            )
        }
    }
}
