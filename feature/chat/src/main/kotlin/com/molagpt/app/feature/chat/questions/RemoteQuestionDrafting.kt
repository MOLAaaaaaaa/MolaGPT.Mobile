package com.molagpt.app.feature.chat.questions

import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.model.PendingUserQuestion
import com.molagpt.app.core.model.UserQuestionAnswer
import com.molagpt.app.core.model.UserQuestionAnswerStatus

/** 每题在提交前可以显式选择的语义；未选择任何选项或特殊动作时为 [UNSET]。 */
enum class UserQuestionChoice { UNSET, ANSWERED, SKIPPED, DELEGATED }

/** 仅存在内存的答题草稿：预设选项 ID 集合与「其他／纯文本」原文。 */
data class UserQuestionDraft(
    val choice: UserQuestionChoice = UserQuestionChoice.UNSET,
    val selectedIds: Set<String> = emptySet(),
    val custom: String = "",
)

/** 切会话时 ViewModel 会销毁；这份状态随进程内存保留，不写 Room 或离线快照。 */
data class RemoteQuestionDraftMemory(
    val page: Int = 0,
    val drafts: Map<String, UserQuestionDraft> = emptyMap(),
    val expired: Boolean = false,
)

/** 纯 Kotlin 的逐题编辑和校验规则，UI 与 ViewModel 共用，避免只靠按钮禁用做校验。 */
object UserQuestionDrafting {
    fun initial(): UserQuestionDraft = UserQuestionDraft()

    /** 丢弃不属于当前题型的旧选择；空白自填不算回答，但保留原文以支持继续输入。 */
    fun normalized(question: UserQuestion, raw: UserQuestionDraft): UserQuestionDraft {
        val draft = raw
        return when (draft.choice) {
            UserQuestionChoice.SKIPPED, UserQuestionChoice.DELEGATED -> UserQuestionDraft(draft.choice)
            UserQuestionChoice.UNSET -> UserQuestionDraft(custom = draft.custom)
            UserQuestionChoice.ANSWERED -> {
                val allowed = question.options.mapTo(HashSet()) { it.id }
                var selected = draft.selectedIds.filterTo(LinkedHashSet()) { it in allowed }
                var custom = draft.custom
                if (question.options.isEmpty()) selected = LinkedHashSet()
                if (!question.multiSelect && custom.isNotBlank()) selected = LinkedHashSet()
                if (!question.multiSelect && selected.size > 1) {
                    // 读到损坏或改型的旧草稿（原为多选）时只保留题目顺序中的首项。
                    val first = question.options.firstOrNull { it.id in selected }?.id
                    selected = if (first == null) LinkedHashSet() else linkedSetOf(first)
                }
                if (selected.isEmpty() && custom.isBlank()) {
                    UserQuestionDraft(UserQuestionChoice.UNSET, custom = custom)
                } else {
                    UserQuestionDraft(UserQuestionChoice.ANSWERED, selected, custom)
                }
            }
        }
    }

    fun toggleOption(question: UserQuestion, raw: UserQuestionDraft, optionId: String): UserQuestionDraft {
        if (question.options.none { it.id == optionId }) return normalized(question, raw)
        val current = normalized(question, raw)
        if (question.multiSelect) {
            val selected = if (current.choice == UserQuestionChoice.ANSWERED) current.selectedIds else emptySet()
            val next = if (optionId in selected) selected - optionId else selected + optionId
            val custom = if (current.choice == UserQuestionChoice.ANSWERED) current.custom else ""
            return normalized(question, UserQuestionDraft(UserQuestionChoice.ANSWERED, next, custom))
        }
        if (current.choice == UserQuestionChoice.ANSWERED && current.selectedIds == setOf(optionId) && current.custom.isBlank()) {
            return initial()
        }
        return normalized(question, UserQuestionDraft(UserQuestionChoice.ANSWERED, linkedSetOf(optionId), ""))
    }

    fun setCustom(question: UserQuestion, raw: UserQuestionDraft, text: String): UserQuestionDraft {
        val current = normalized(question, raw)
        if (question.options.isEmpty()) {
            return normalized(question, UserQuestionDraft(if (text.isBlank()) UserQuestionChoice.UNSET else UserQuestionChoice.ANSWERED, custom = text))
        }
        if (current.choice == UserQuestionChoice.SKIPPED || current.choice == UserQuestionChoice.DELEGATED) {
            return normalized(question, UserQuestionDraft(if (text.isBlank()) UserQuestionChoice.UNSET else UserQuestionChoice.ANSWERED, custom = text))
        }
        if (question.multiSelect) {
            val selected = if (current.choice == UserQuestionChoice.ANSWERED) current.selectedIds else emptySet()
            val choice = if (text.isNotBlank() || selected.isNotEmpty()) UserQuestionChoice.ANSWERED else UserQuestionChoice.UNSET
            return normalized(question, UserQuestionDraft(choice, selected, text))
        }
        if (text.isNotBlank()) return normalized(question, UserQuestionDraft(UserQuestionChoice.ANSWERED, custom = text))
        val selected = if (current.choice == UserQuestionChoice.ANSWERED) current.selectedIds else emptySet()
        val choice = if (selected.isNotEmpty()) UserQuestionChoice.ANSWERED else UserQuestionChoice.UNSET
        return normalized(question, UserQuestionDraft(choice, selected, text))
    }

    fun toggleSkip(question: UserQuestion, raw: UserQuestionDraft): UserQuestionDraft {
        val current = normalized(question, raw)
        return if (current.choice == UserQuestionChoice.SKIPPED) initial() else UserQuestionDraft(UserQuestionChoice.SKIPPED)
    }

    fun toggleDelegate(question: UserQuestion, raw: UserQuestionDraft): UserQuestionDraft {
        val current = normalized(question, raw)
        return if (current.choice == UserQuestionChoice.DELEGATED) initial() else UserQuestionDraft(UserQuestionChoice.DELEGATED)
    }

    fun isValid(question: UserQuestion, raw: UserQuestionDraft): Boolean = toAnswer(question, raw) != null

    fun completedCount(questions: List<UserQuestion>, drafts: Map<String, UserQuestionDraft>): Int =
        questions.count { isValid(it, drafts[it.id] ?: initial()) }

    /** 按题目与选项原顺序规范化，不按用户点击顺序、文案或下标传输。 */
    fun toAnswer(question: UserQuestion, raw: UserQuestionDraft): UserQuestionAnswer? {
        val draft = normalized(question, raw)
        return when (draft.choice) {
            UserQuestionChoice.SKIPPED -> UserQuestionAnswer(question.id, UserQuestionAnswerStatus.SKIPPED)
            UserQuestionChoice.DELEGATED -> UserQuestionAnswer(question.id, UserQuestionAnswerStatus.DELEGATED)
            UserQuestionChoice.UNSET -> null
            UserQuestionChoice.ANSWERED -> {
                val selected = if (question.options.isEmpty()) emptyList() else
                    question.options.mapNotNull { option -> option.id.takeIf { it in draft.selectedIds } }
                val custom = draft.custom.trim().takeIf { it.isNotEmpty() }
                val valid = if (question.options.isEmpty()) {
                    selected.isEmpty() && custom != null
                } else if (question.multiSelect) {
                    (selected.isNotEmpty() || custom != null) && selected.all { id -> question.options.any { it.id == id } }
                } else {
                    (selected.size == 1 && custom == null) || (selected.isEmpty() && custom != null)
                }
                if (!valid) null else UserQuestionAnswer(
                    id = question.id,
                    status = UserQuestionAnswerStatus.ANSWERED,
                    selectedIds = selected,
                    custom = custom,
                )
            }
        }
    }

    /** 整组必须逐题明确且合法；任一无效应保留原草稿并给出验证错误。 */
    fun toAnswers(questions: List<UserQuestion>, drafts: Map<String, UserQuestionDraft>): List<UserQuestionAnswer>? =
        questions.map { toAnswer(it, drafts[it.id] ?: initial()) ?: return null }
}

/** 进程内、按 machineId + conversationId + requestId 隔离的答题草稿，只保存正在等待的本端选择与页码。 */
class RemoteQuestionDraftStore {
    private data class Key(val machineId: String, val conversationId: String, val requestId: String)

    private val entries = HashMap<Key, RemoteQuestionDraftMemory>()

    @Synchronized
    fun load(machineId: String, conversationId: String, requestId: String): RemoteQuestionDraftMemory? =
        entries[Key(machineId, conversationId, requestId)]

    /** 保存 UI 修改；已经到期的请求保持到期锁，不能被一次迟到保存恢复为可答。 */
    @Synchronized
    fun saveDraft(
        machineId: String,
        conversationId: String,
        requestId: String,
        page: Int,
        drafts: Map<String, UserQuestionDraft>,
    ) {
        val key = Key(machineId, conversationId, requestId)
        entries[key] = RemoteQuestionDraftMemory(page = page.coerceAtLeast(0), drafts = drafts.toMap(), expired = entries[key]?.expired == true)
    }

    @Synchronized
    fun markExpired(machineId: String, conversationId: String, requestId: String) {
        val key = Key(machineId, conversationId, requestId)
        entries[key] = (entries[key] ?: RemoteQuestionDraftMemory()).copy(expired = true)
    }

    @Synchronized
    fun isExpired(machineId: String, conversationId: String, requestId: String): Boolean =
        entries[Key(machineId, conversationId, requestId)]?.expired == true

    /** 新请求替换旧请求、或快照为空时，清掉该会话所有不匹配的旧草稿。 */
    @Synchronized
    fun retain(machineId: String, conversationId: String, requestId: String?) {
        val iterator = entries.keys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key.machineId == machineId && key.conversationId == conversationId && key.requestId != requestId) iterator.remove()
        }
    }

    @Synchronized
    fun clearRequest(machineId: String, conversationId: String, requestId: String) {
        entries.remove(Key(machineId, conversationId, requestId))
    }

    companion object {
        /** 应用进程内共享：远控会话 ViewModel 在切走后被清掉，但同一进程重新进入仍需恢复草稿。 */
        val shared = RemoteQuestionDraftStore()
    }
}

data class RemotePendingQuestionUi(
    val pending: PendingUserQuestion,
    /** 收到载荷或最近一次单调时钟刷新后的剩余毫秒；零即本机停止作答。 */
    val remainingMs: Long,
    val page: Int = 0,
    val drafts: Map<String, UserQuestionDraft> = emptyMap(),
    val submitting: Boolean = false,
) {
    val expired: Boolean get() = remainingMs <= 0
}
