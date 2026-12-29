package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.core.model.Attachment
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ChatMessageMetadataKeys
import com.molagpt.app.core.model.FileChange
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.MessageStatus
import com.molagpt.app.core.model.QuestionRecord
import com.molagpt.app.core.model.Role
import com.molagpt.app.core.model.SearchStatus
import com.molagpt.app.core.model.SourceReference
import com.molagpt.app.core.model.ToolStatus
import com.molagpt.app.core.model.UserQuestionAnswerStatus
import com.molagpt.app.core.network.DesktopRemoteService
import com.molagpt.app.core.network.DesktopUserQuestions
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 电脑发来的消息 → 聊天页的 [ChatMessage]。
 *
 * 电脑把一条回答存成一段正文加若干「插在某个字符位置」的思考段与工具卡：
 * `content_offset` 是插入点，同一位置按 `timeline_index` 排先后。这里按插入点把正文切开，
 * 依次生成 Text / Thinking / ToolCall 片段。片段 id 只取决于位置序号与工具 id，
 * 回答还在增长时已有片段的 id 不变，列表只重组变化的部分。
 */
object DesktopMessageMapper {

    fun map(conversationId: String, message: JsonObject): ChatMessage? {
        val id = message.string("id") ?: return null
        val role = when (message.string("role")) {
            "user" -> Role.USER
            "assistant" -> Role.ASSISTANT
            else -> return null
        }
        val content = message.string("content").orEmpty()
        val meta = message["meta"] as? JsonObject ?: JsonObject(emptyMap())
        val createdAt = message.long("createdAtMs") ?: 0
        val truncated = message.long("truncated")

        if (role == Role.USER) {
            val task = message.string("kind") == "task_notification"
            val notice = task || message.string("kind") == "agent_message"
            val text = if (task) taskNotice(content, message.string("taskTitle")) else content
            return ChatMessage(
                messageId = id,
                sessionId = conversationId,
                // 任务通知以 user 角色交给模型，界面按系统事件显示。
                role = if (notice) Role.SYSTEM else Role.USER,
                status = MessageStatus.COMPLETE,
                createdAt = createdAt,
                updatedAt = createdAt,
                fragments = if (notice) listOf(MessageFragment.Tip("$id:t0", text))
                    else listOf(MessageFragment.Text("$id:t0", text)),
                rawText = text,
                attachments = attachments(id, meta),
                metadata = buildMap {
                    if (truncated != null) put(TRUNCATED_KEY, truncated.toString())
                    if (task && "<task-id>dispatch-" in content) put("dispatch_report", "1")
                },
            )
        }

        val status = when {
            meta.bool("streaming") == true -> MessageStatus.STREAMING
            meta.bool("stopped") == true -> MessageStatus.STOPPED
            else -> MessageStatus.COMPLETE
        }
        val children = (meta["childIds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val fragments = assistantFragments(id, content, meta, status == MessageStatus.STREAMING, children) + files(id, message)
        return ChatMessage(
            messageId = id,
            sessionId = conversationId,
            role = Role.ASSISTANT,
            // 还没有任何内容时也算生成中：聊天列表只给生成中的空回答画占位，标成等待就只剩一个模型名。
            status = status,
            createdAt = createdAt,
            updatedAt = createdAt,
            fragments = fragments,
            rawText = content,
            model = meta.string("model"),
            metadata = stats(meta) + buildMap {
                if (children.isNotEmpty()) put("remoteChildren", children.joinToString("\n"))
                if (truncated != null) put(TRUNCATED_KEY, truncated.toString())
                else if ((meta["tool_calls"] as? JsonArray).orEmpty().any { item ->
                        val tool = item as? JsonObject ?: return@any false
                        tool.string("name") == DesktopUserQuestions.TOOL_NAME && isQuestionPreview(tool)
                    }) put(TRUNCATED_KEY, "question")
            },
        )
    }

    // 桌面会单独裁剪工具参数和结果，此时正文未必有 truncated 字段。
    private fun isQuestionPreview(tool: JsonObject): Boolean {
        if (tool.string("status")?.lowercase() !in setOf("completed", "succeeded", "success")) return false
        return listOf("arguments_json", "result_preview_json").any { field ->
            val text = tool.string(field)
            text.isNullOrBlank() || text.endsWith("…")
        }
    }

    const val TRUNCATED_KEY = com.molagpt.app.core.model.REMOTE_PREVIEW_KEY

    private sealed interface Insert {
        val offset: Int
        val order: Int
    }

    private data class ThinkingInsert(override val offset: Int, override val order: Int, val text: String, val seconds: Double?) : Insert
    private data class ToolInsert(override val offset: Int, override val order: Int, val tool: JsonObject) : Insert

    private fun assistantFragments(id: String, content: String, meta: JsonObject, streaming: Boolean, children: List<String>): List<MessageFragment> {
        val inserts = mutableListOf<Insert>()
        (meta["thinking_segments"] as? JsonArray)?.forEachIndexed { index, item ->
            val segment = item as? JsonObject ?: return@forEachIndexed
            val text = segment.string("source")?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            inserts += ThinkingInsert(
                offset = (segment.int("content_offset") ?: 0).coerceIn(0, content.length),
                order = segment.int("timeline_index") ?: index,
                text = text,
                seconds = (segment["elapsed_seconds"] as? JsonPrimitive)?.doubleOrNull,
            )
        }
        // 没有分段信息的老消息：整段思考放在最前面。
        if (inserts.isEmpty()) {
            meta.string("thinking")?.takeIf { it.isNotBlank() }?.let { inserts += ThinkingInsert(0, -1, it, null) }
        }
        (meta["tool_calls"] as? JsonArray)?.forEachIndexed { index, item ->
            val tool = item as? JsonObject ?: return@forEachIndexed
            inserts += ToolInsert(
                offset = (tool.int("content_offset") ?: content.length).coerceIn(0, content.length),
                order = tool.int("timeline_index") ?: (1000 + index),
                tool = tool,
            )
        }
        inserts.sortWith(compareBy<Insert> { it.offset }.thenBy { it.order })

        val fragments = mutableListOf<MessageFragment>()
        var position = 0
        var textIndex = 0
        var thinkingIndex = 0
        fun text(until: Int) {
            if (until <= position) return
            val piece = content.substring(position, until)
            if (piece.isNotBlank()) fragments += MessageFragment.Text("$id:t${textIndex++}", piece)
            position = until
        }
        for (insert in inserts) {
            text(insert.offset)
            when (insert) {
                is ThinkingInsert -> fragments += MessageFragment.Thinking(
                    id = "$id:th${thinkingIndex++}",
                    text = insert.text,
                    durationMs = insert.seconds?.let { (it * 1000).toLong() },
                )
                is ToolInsert -> fragments += modeNotice(id, insert.tool, fragments.size) ?: tool(id, insert.tool, fragments.size)
            }
        }
        text(content.length)

        // 旧版电脑只发子代理列表，工具行上没有关联 ID。
        if (children.isNotEmpty()) {
            val dispatches = fragments.filterIsInstance<MessageFragment.ToolCall>().filter { it.name == "agent_task" }
            if (dispatches.size == children.size && dispatches.all { it.agentId == null }) {
                dispatches.forEachIndexed { index, tool -> fragments[fragments.indexOf(tool)] = tool.copy(agentId = children[index]) }
            }
        }

        // 与聊天页一致：思考进行中展开，后面出现正文才收起；写完的回答一律收起。
        fragments.forEachIndexed { index, fragment ->
            if (fragment is MessageFragment.Thinking) {
                val answered = fragments.subList(index + 1, fragments.size).any { it is MessageFragment.Text }
                fragments[index] = fragment.copy(collapsed = !streaming || answered)
            }
        }

        sources(meta)?.let { refs -> fragments += MessageFragment.SearchResult("$id:sources", query = "", refs = refs, status = SearchStatus.DONE) }
        if (!streaming && fragments.isEmpty() && meta.bool("stopped") == true) {
            fragments += MessageFragment.Tip("$id:stopped", "已停止")
        }
        return fragments
    }

    /** 回答途中切换了审批模式：不是工具调用，显示为一行提示。 */
    private fun modeNotice(messageId: String, tool: JsonObject, position: Int): MessageFragment.Tip? {
        if (tool.string("name") != "agent_mode") return null
        val args = parseObject(tool.string("arguments_json"))
        val mode = when (args?.string("mode")) {
            "FullAccess" -> "完全权限"
            "AutoReview" -> "自动审批"
            else -> "按需审批"
        }
        val text = if (args?.string("from") == "next_turn") "审批模式将在下一轮切换为$mode" else "审批模式已切换为$mode"
        return MessageFragment.Tip("$messageId:mode:${tool.string("id") ?: position}", text)
    }

    internal fun tool(messageId: String, tool: JsonObject, position: Int): MessageFragment.ToolCall {
        val toolId = tool.string("id")?.takeIf { it.isNotBlank() } ?: "p$position"
        val name = tool.string("name").orEmpty()
        val result = tool.string("result_preview_json")
        val resultJson = parseObject(result)
        val taskId = tool.string("background_task_id")
            ?: resultJson?.takeIf { it.bool("background") == true }?.string("task_id")
        val taskState = taskId?.let { tool.string("task_state") ?: "running" }
        val status = when (taskState) {
            null -> when (tool.string("status")?.lowercase()) {
                "completed", "succeeded", "success", "info" -> ToolStatus.SUCCESS
                "failed", "error", "denied", "interrupted" -> ToolStatus.FAILED
                "cancelled", "canceled", "declined" -> ToolStatus.CANCELLED
                else -> ToolStatus.RUNNING
            }
            "running" -> ToolStatus.RUNNING
            "completed" -> ToolStatus.SUCCESS
            else -> ToolStatus.FAILED
        }
        val statusLabel = when (taskState) {
            "running" -> "后台运行中"
            "cancelled" -> "已停止"
            "interrupted" -> "已中断"
            else -> if (tool.string("status")?.lowercase() == "declined") "已拒绝" else null
        }
        val subagent = name == "spawn_agent" || name == "followup_agent"
        val agentId = tool.string("agent_id") ?: resultJson?.string("agent_id")?.takeIf { subagent }
        val agentLabel = resultJson?.string("label")?.takeIf { it.isNotBlank() && name == "spawn_agent" }
        val task = if (taskState == "running" && subagent) parseObject(tool.string("arguments_json"))?.string("task") else null
        val question = if (name == DesktopUserQuestions.TOOL_NAME) {
            userQuestionSummary(tool, resultJson, status, taskState)
        } else null
        val changes = DesktopRemoteService.parseFileChanges(tool["changes"])
        val todos = if (name == "agent_todo") tool.string("detail")?.lines() else null
        // 外部 Agent 的结果是包在 JSON 里的原样输出。
        val output = if (resultJson?.bool("plain") == true) {
            listOfNotNull(
                resultJson.string("content")?.takeIf { it.isNotBlank() },
                resultJson.int("exit_code")?.takeIf { it != 0 }?.let { "退出码 $it" },
            ).joinToString("\n")
        } else null
        return MessageFragment.ToolCall(
            id = "$messageId:tool:$toolId",
            name = name,
            status = question?.status ?: status,
            label = if (question != null) "问答记录" else agentLabel?.let { "子代理 · $it" } ?: tool.string("label")?.takeIf { it.isNotBlank() }
                ?: tool.string("summary")?.takeIf { it.isNotBlank() },
            argsJson = tool.string("arguments_json"),
            resultPreview = question?.detail ?: task?.takeIf { it.isNotBlank() }?.let { "**任务**\n\n$it" }
                ?: output ?: result ?: tool.string("detail"),
            provider = when {
                changes.isNotEmpty() -> changesSummary(changes)
                todos != null -> "${todos.count { it.startsWith('✓') }}/${todos.size}"
                else -> tool.string("provider")
            },
            statusLabel = question?.statusLabel ?: statusLabel,
            agentId = agentId,
            changes = changes,
            plainResult = output != null || todos != null,
        )
    }

    private fun changesSummary(changes: List<FileChange>): String {
        val name = changes.singleOrNull()?.let { it.movedTo ?: it.path } ?: "${changes.size} 个文件"
        return "$name  +${changes.sumOf { it.added }} −${changes.sumOf { it.removed }}"
    }

    private data class QuestionSummary(val status: ToolStatus, val statusLabel: String, val detail: String)

    /** 历史只读摘要：仅用已结束的工具结果和题目参数，不把运行中的工具预览渲染成可答卡片。 */
    private fun userQuestionSummary(
        tool: JsonObject,
        resultJson: JsonObject?,
        status: ToolStatus,
        taskState: String?,
    ): QuestionSummary {
        val result = resultJson?.let(DesktopUserQuestions::parseToolResult)
        if (result != null) {
            val questions = parseObject(tool.string("arguments_json"))?.get("questions")
                ?.let(DesktopUserQuestions::parseQuestions)
            val byId = questions.orEmpty().associateBy { it.id }
            val rows = result.answers.map { answer ->
                val question = byId[answer.id]
                val value = when (answer.status) {
                    UserQuestionAnswerStatus.SKIPPED -> "已跳过"
                    UserQuestionAnswerStatus.DELEGATED -> "交给 ${resultJson.string("agent") ?: "MolaGPT"} 决定"
                    UserQuestionAnswerStatus.ANSWERED -> {
                        val parts = ArrayList<String>()
                        if (answer.selectedLabels.isNotEmpty()) parts += answer.selectedLabels.joinToString("、")
                        answer.custom?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            parts += if (question?.options.isNullOrEmpty()) it else "其他：$it"
                        }
                        parts.joinToString("\n").ifEmpty { "已回答" }
                    }
                }
                QuestionRecord.Item(question?.question ?: answer.id, value)
            }
            return QuestionSummary(
                status = ToolStatus.SUCCESS,
                statusLabel = if (result.source == "timeout") "等待超时" else "已回答",
                detail = QuestionRecord(result.source, rows).toJson(),
            )
        }
        val rawStatus = tool.string("status")?.lowercase()
        val cancelled = taskState in setOf("cancelled", "canceled") || rawStatus in setOf("cancelled", "canceled")
        val interrupted = taskState == "interrupted" || rawStatus == "interrupted"
        return when {
            status == ToolStatus.RUNNING -> QuestionSummary(
                status,
                "待回答",
                "等待回答",
            )
            cancelled -> QuestionSummary(
                ToolStatus.CANCELLED,
                "已停止",
                "本轮已结束，没有提交答案。",
            )
            interrupted -> QuestionSummary(
                ToolStatus.FAILED,
                "已中断",
                "本轮已中断，没有提交答案。",
            )
            status == ToolStatus.FAILED -> QuestionSummary(
                status,
                "未完成",
                "本轮问答未完成，没有提交答案。",
            )
            else -> QuestionSummary(
                ToolStatus.SUCCESS,
                "已完成",
                "问答记录不完整",
            )
        }
    }

    // 电脑发来的预览可能被截断，无法解析时仍显示原文。
    private fun parseObject(text: String?): JsonObject? =
        text?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    private val noticeBlock = Regex("<task-notification>(.*?)</task-notification>", RegexOption.DOT_MATCHES_ALL)

    internal fun taskNotice(content: String, title: String? = null): String {
        val blocks = noticeBlock.findAll(content).toList()
        if (blocks.size > 1 && blocks.all { "<task-id>dispatch-" in it.value }) return "${blocks.size} 项结果已回报"
        val lines = blocks.map { block ->
            fun tag(name: String): String? = Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL)
                .find(block.groupValues[1])?.groupValues?.get(1)?.trim()
            val label = tag("label")?.takeIf { it.isNotBlank() }?.let { "后台任务「$it」" }
                ?: title?.takeIf { blocks.size == 1 }?.let { "子任务「$it」" } ?: "子任务"
            val status = when (tag("status")) {
                "completed" -> "已完成"
                "failed" -> "失败"
                "cancelled", "stopped" -> "已停止"
                "interrupted" -> "已中断"
                "unknown" -> "状态未知"
                else -> "已结束"
            }
            listOfNotNull("$label$status", tag("elapsed")).joinToString(" · ")
        }.toList()
        return lines.joinToString("\n").ifEmpty { "（后台任务完成，已通知 Agent）" }
    }

    private fun sources(meta: JsonObject): List<SourceReference>? {
        val items = (meta["sources"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        val refs = items.mapIndexedNotNull { index, source ->
            val url = source.string("url")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            SourceReference(title = source.string("title")?.takeIf { it.isNotBlank() } ?: url, url = url, index = index + 1)
        }
        return refs.ifEmpty { null }
    }

    /** 回答交付的文件，内容点开时才向电脑取。 */
    private fun files(messageId: String, message: JsonObject): List<MessageFragment.FileCard> =
        (message["files"] as? JsonArray).orEmpty().mapNotNull { item ->
            val file = item as? JsonObject ?: return@mapNotNull null
            val fileId = file.string("id") ?: return@mapNotNull null
            val name = file.string("name") ?: return@mapNotNull null
            MessageFragment.FileCard(
                "$messageId:f:$fileId",
                FileInfo(id = fileId, name = name, sizeBytes = file.long("size"), label = file.string("label")),
            )
        }

    private fun attachments(messageId: String, meta: JsonObject): List<Attachment> =
        (meta["attachments"] as? JsonArray).orEmpty().mapIndexedNotNull { index, item ->
            val attachment = item as? JsonObject ?: return@mapIndexedNotNull null
            val name = attachment.string("filename") ?: attachment.string("label") ?: return@mapIndexedNotNull null
            Attachment(
                id = "$messageId:a$index",
                name = name,
                mimeType = attachment.string("mime") ?: if (attachment.string("kind") == "image") "image/*" else "application/octet-stream",
                label = attachment.string("label"),
            )
        }

    private fun stats(meta: JsonObject): Map<String, String> {
        val stats = meta["response_stats"] as? JsonObject ?: return emptyMap()
        return buildMap {
            stats.long("promptTokens")?.let { put(ChatMessageMetadataKeys.PROMPT_TOKENS, it.toString()) }
            (stats.long("completionTokens") ?: stats.long("answerTokens"))?.let { put(ChatMessageMetadataKeys.COMPLETION_TOKENS, it.toString()) }
            stats.long("totalTokens")?.let { put(ChatMessageMetadataKeys.TOTAL_TOKENS, it.toString()) }
            stats.long("cacheReadTokens")?.let { put(ChatMessageMetadataKeys.CACHED_TOKENS, it.toString()) }
            stats.long("reasoningTokens")?.let { put(ChatMessageMetadataKeys.REASONING_TOKENS, it.toString()) }
            stats.long("totalTime")?.let { put(ChatMessageMetadataKeys.DURATION_MS, it.toString()) }
            stats.long("ttft")?.let { put(ChatMessageMetadataKeys.TTFT_MS, it.toString()) }
        }
    }

    private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
    private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this ?: emptyList()
}
