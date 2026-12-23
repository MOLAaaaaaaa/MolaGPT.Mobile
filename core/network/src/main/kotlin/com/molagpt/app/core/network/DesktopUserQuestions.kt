package com.molagpt.app.core.network

import com.molagpt.app.core.model.DESKTOP_USER_QUESTIONS_V1
import com.molagpt.app.core.model.PendingUserQuestion
import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.model.UserQuestionAnswer
import com.molagpt.app.core.model.UserQuestionAnswerResult
import com.molagpt.app.core.model.UserQuestionAnswerStatus
import com.molagpt.app.core.model.UserQuestionOption
import com.molagpt.app.core.model.UserQuestionTimeoutPolicy
import com.molagpt.app.core.model.UserQuestionToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** 与电脑解析截图共享的一组协议对象；不链接 UI，也不从普通消息或工具预览推测活动问题。 */
data class UserQuestionSnapshot(val pendingQuestion: PendingUserQuestion, val serverNowMs: Long) {
    /** 收到载荷时的剩余毫秒；时钟偏移由电脑的两个时间戳消去，手机只负责用单调时钟扣减。 */
    val remainingMs: Long get() = if (serverNowMs >= pendingQuestion.deadlineAtMs) 0 else pendingQuestion.deadlineAtMs - serverNowMs
}

/** [supported] 仅由电脑的 `userQuestionsV1` 声明决定；旧电脑或应答格式不对时不出卡片。 */
data class UserQuestionsOpen(val supported: Boolean, val snapshot: UserQuestionSnapshot?)

object DesktopUserQuestions {
    const val TOOL_NAME = "ask_user_question"
    const val ANSWER_OP = "answer_question"
    const val EVENT = "question"
    const val RESOLVED_EVENT = "question_resolved"

    fun withCapability(args: JsonObject): JsonObject = JsonObject(args + (DESKTOP_USER_QUESTIONS_V1 to JsonPrimitive(true)))

    fun parseOpen(data: JsonObject, conversationId: String): UserQuestionsOpen {
        if (data.bool(DESKTOP_USER_QUESTIONS_V1) != true) return UserQuestionsOpen(false, null)
        // 声明 v1 后载荷也必须完整：缺失/错误的字段按不支持处理，绝不猜测或当成空快照。
        val serverNow = data.nonNegativeLong("serverNowMs") ?: return UserQuestionsOpen(false, null)
        if (!data.containsKey("pendingQuestion")) return UserQuestionsOpen(false, null)
        val element = data["pendingQuestion"]
        if (element is JsonNull) return UserQuestionsOpen(true, null)
        val pending = parsePendingQuestion(element, conversationId) ?: return UserQuestionsOpen(false, null)
        return UserQuestionsOpen(true, UserQuestionSnapshot(pending, serverNow))
    }

    fun parseEvent(data: JsonObject, conversationId: String): UserQuestionSnapshot? {
        val serverNow = data.nonNegativeLong("serverNowMs") ?: return null
        val pending = parsePendingQuestion(data["pendingQuestion"], conversationId) ?: return null
        return UserQuestionSnapshot(pending, serverNow)
    }

    fun parsePendingQuestion(element: JsonElement?, conversationId: String? = null): PendingUserQuestion? {
        val obj = element as? JsonObject ?: return null
        val conversation = obj.nonBlankString("conversationId") ?: return null
        if (conversationId != null && conversation != conversationId) return null
        val createdAt = obj.nonNegativeLong("createdAtMs") ?: return null
        val deadline = obj.nonNegativeLong("deadlineAtMs") ?: return null
        if (deadline <= createdAt) return null
        val policy = UserQuestionTimeoutPolicy.fromWire(obj.string("timeoutPolicy")) ?: return null
        val questions = parseQuestions(obj["questions"]) ?: return null
        return PendingUserQuestion(
            conversationId = conversation,
            requestId = obj.nonBlankString("requestId") ?: return null,
            createdAtMs = createdAt,
            deadlineAtMs = deadline,
            timeoutPolicy = policy,
            questions = questions,
        )
    }

    /** 工具入参的题目数组；1–4 题，题目与选项的 ID 各自在所属范围内唯一。 */
    fun parseQuestions(element: JsonElement?): List<UserQuestion>? {
        val array = element as? JsonArray ?: return null
        if (array.size !in 1..4) return null
        val ids = HashSet<String>()
        return array.map { item ->
            val q = parseQuestion(item as? JsonObject ?: return null) ?: return null
            if (!ids.add(q.id)) return null
            q
        }
    }

    private fun parseQuestion(obj: JsonObject): UserQuestion? {
        val id = obj.nonBlankString("id") ?: return null
        val question = obj.nonBlankString("question") ?: return null
        val header = when (val raw = obj["header"]) {
            null, JsonNull -> null
            else -> (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null
        }
        val rawOptions = obj["options"]
        val options = when (rawOptions) {
            null, JsonNull -> emptyList()
            is JsonArray -> {
                val optionIds = HashSet<String>()
                rawOptions.map { element ->
                    val option = element as? JsonObject ?: return null
                    val parsed = parseOption(option) ?: return null
                    if (!optionIds.add(parsed.id)) return null
                    parsed
                }
            }
            else -> return null
        }
        val multi = optionalBoolean(obj, "multiSelect") ?: return null
        if (multi && options.isEmpty()) return null
        return UserQuestion(id = id, header = header, question = question, options = options, multiSelect = multi)
    }

    private fun parseOption(obj: JsonObject): UserQuestionOption? {
        val description = when (val raw = obj["description"]) {
            null, JsonNull -> null
            else -> (raw as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() } ?: return null
        }
        return UserQuestionOption(
            id = obj.nonBlankString("id") ?: return null,
            label = obj.nonBlankString("label") ?: return null,
            description = description,
            recommended = optionalBoolean(obj, "recommended") ?: return null,
        )
    }

    /** 工具结果的只读解析。预览被裁剪而无法解析时返回 null，调用方不能把它当成活动问题。 */
    fun parseToolResult(data: JsonObject): UserQuestionToolResult? {
        if (data.bool("success") != true) return null
        val source = data.string("source")?.takeIf { it in listOf("desktop", "phone", "timeout") } ?: return null
        val array = data["answers"] as? JsonArray ?: return null
        if (array.isEmpty()) return null
        val ids = HashSet<String>()
        val answers = array.map { item ->
            val answer = item as? JsonObject ?: return null
            val id = answer.nonBlankString("id") ?: return null
            if (!ids.add(id)) return null
            val status = UserQuestionAnswerStatus.fromWire(answer.string("status")) ?: return null
            val selectedIds = answer.stringArray("selectedIds") ?: return null
            val selectedLabels = answer.stringArray("selectedLabels") ?: return null
            val custom = answer["custom"]?.let { raw ->
                (raw as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            }
            UserQuestionAnswerResult(
                id = id,
                status = status,
                selectedIds = selectedIds,
                selectedLabels = selectedLabels,
                custom = custom,
            )
        }
        return UserQuestionToolResult(source, answers)
    }

    /** 仅编码提交协议字段；没有本地选项集合、来源、推荐标记或任何草稿。 */
    fun answerArgs(conversationId: String, requestId: String, answers: List<UserQuestionAnswer>): JsonObject = buildJsonObject {
        put("conversationId", conversationId)
        put("requestId", requestId)
        put("answers", buildJsonArray {
            answers.forEach { answer ->
                add(buildJsonObject {
                    put("id", answer.id)
                    put("status", answer.status.wireValue)
                    put("selectedIds", buildJsonArray { answer.selectedIds.forEach { add(JsonPrimitive(it)) } })
                    answer.custom?.let { put("custom", it) }
                })
            }
        })
    }

    fun isAnswerAccepted(data: JsonObject, requestId: String): Boolean =
        data.string("requestId") == requestId && data.bool("accepted") == true

    private fun JsonObject.nonBlankString(name: String): String? = string(name)?.takeIf { it.isNotBlank() }

    private fun JsonObject.nonNegativeLong(name: String): Long? {
        val primitive = this[name] as? JsonPrimitive ?: return null
        if (primitive is JsonNull || primitive.isString) return null
        return primitive.longOrNull?.takeIf { it >= 0 }
    }

    private fun JsonObject.stringArray(name: String): List<String>? {
        val array = this[name] as? JsonArray ?: return null
        return array.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull ?: return null }
    }

    private fun optionalBoolean(obj: JsonObject, name: String): Boolean? {
        val raw = obj[name]
        if (raw == null || raw is JsonNull) return false
        return (raw as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    }
}

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.bool(name: String): Boolean? {
    val primitive = this[name] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}
