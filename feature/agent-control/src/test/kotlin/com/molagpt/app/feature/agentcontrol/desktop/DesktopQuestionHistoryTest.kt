package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.model.QuestionRecord
import com.molagpt.app.core.model.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopQuestionHistoryTest {
    private fun resultJson(source: String = "phone"): JsonObject {
        val answers = SAMPLE_ANSWERS.reversed().map { item ->
            val status = when (source) {
                "timeout" -> "delegated"
                else -> item.getValue("status").jsonPrimitive.content
            }
            JsonObject(item + mapOf("status" to JsonPrimitive(status)))
        }
        return JsonObject(parse(SAMPLE_RESULT) + mapOf(
            "source" to JsonPrimitive(source),
            "answers" to JsonArray(answers),
        ))
    }

    private fun tool(status: String = "completed", result: String? = null, args: String = QUESTIONS_JSON): JsonObject =
        buildJsonObject {
            put("id", "tool1")
            put("name", "ask_user_question")
            put("status", status)
            put("arguments_json", args)
            if (result != null) put("result_preview_json", result)
        }

    private fun mapped(tool: JsonObject, truncated: Long? = null): Pair<ChatMessage, MessageFragment.ToolCall> {
        val message = buildJsonObject {
            put("id", "assistant1")
            put("role", "assistant")
            put("content", "")
            put("createdAtMs", 1234)
            put("meta", buildJsonObject {
                put("tool_calls", buildJsonArray { add(tool) })
            })
            if (truncated != null) put("truncated", truncated)
        }
        val mapped = requireNotNull(DesktopMessageMapper.map("chat_demo1", message))
        val fragment = mapped.fragments.filterIsInstance<MessageFragment.ToolCall>().single()
        return mapped to fragment
    }

    @Test
    fun completed_phone_desktop_and_timeout_questions_are_readable_history_not_live_cards() {
        val (_, phone) = mapped(tool(result = resultJson("phone").toString()))
        assertEquals("问答记录", phone.label)
        assertEquals(ToolStatus.SUCCESS, phone.status)
        assertEquals("已回答", phone.statusLabel)
        val phoneDetail = phone.resultPreview.orEmpty()
        assertEquals(
            setOf(
                QuestionRecord.Item("报表用哪种布局？", "卡片"),
                QuestionRecord.Item("需要哪些导出格式？", "PDF、CSV\n其他：Markdown"),
                QuestionRecord.Item("报表主要给谁看？", "已跳过"),
                QuestionRecord.Item("报表标题是什么？", "交给 MolaGPT 决定"),
            ),
            QuestionRecord.parse(phoneDetail)!!.items.toSet(),
        )
        assertFalse(phoneDetail.contains("selectedLabels"))

        val (_, desktop) = mapped(tool(result = resultJson("desktop").toString()))
        assertEquals("已回答", desktop.statusLabel)
        assertEquals(QuestionRecord.parse(phoneDetail)!!.items, QuestionRecord.parse(desktop.resultPreview!!)!!.items)

        val (_, timeout) = mapped(tool(result = resultJson("timeout").toString()))
        assertEquals("等待超时", timeout.statusLabel)
        assertEquals(ToolStatus.SUCCESS, timeout.status)
        val timeoutDetail = timeout.resultPreview.orEmpty()
        assertEquals(4, Regex("交给 MolaGPT 决定").findAll(timeoutDetail).count())
        assertTrue(QuestionRecord.parse(timeoutDetail)!!.timedOut)
    }

    @Test
    fun timeout_skipped_variant_is_readable_without_inventing_answers() {
        val skipped = JsonObject(resultJson("timeout") + mapOf("answers" to JsonArray(
            (resultJson("timeout").getValue("answers") as JsonArray).map {
                JsonObject(it.jsonObject + mapOf("status" to JsonPrimitive("skipped")))
            },
        )))
        val (_, toolCall) = mapped(tool(result = skipped.toString()))
        val detail = toolCall.resultPreview.orEmpty()
        assertEquals("等待超时", toolCall.statusLabel)
        assertEquals(4, Regex("已跳过").findAll(detail).count())
        assertFalse(detail.contains("交给 MolaGPT 决定"))
    }

    @Test
    fun running_cancelled_interrupted_and_failed_history_never_looks_answerable() {
        val (_, running) = mapped(tool(status = "running"))
        assertEquals(ToolStatus.RUNNING, running.status)
        assertEquals("问答记录", running.label)
        assertEquals("待回答", running.statusLabel)
        assertEquals("等待回答", running.resultPreview)
        assertFalse(running.resultPreview.orEmpty().contains("提交全部"))

        val (_, cancelled) = mapped(tool(status = "cancelled"))
        assertEquals(ToolStatus.CANCELLED, cancelled.status)
        assertEquals("已停止", cancelled.statusLabel)
        assertTrue(cancelled.resultPreview.orEmpty().contains("没有提交答案"))

        val (_, interrupted) = mapped(tool(status = "interrupted"))
        assertEquals(ToolStatus.FAILED, interrupted.status)
        assertEquals("已中断", interrupted.statusLabel)
        assertTrue(interrupted.resultPreview.orEmpty().contains("没有提交答案"))

        val (_, failed) = mapped(tool(status = "failed"))
        assertEquals(ToolStatus.FAILED, failed.status)
        assertEquals("未完成", failed.statusLabel)
    }

    @Test
    fun truncated_preview_has_readonly_summary_and_full_load_recovers_question_text() {
        val (message, cut) = mapped(
            tool(result = SAMPLE_RESULT.take(40), args = QUESTIONS_JSON.take(28)),
            truncated = 4096,
        )
        assertEquals("4096", message.metadata[DesktopMessageMapper.TRUNCATED_KEY])
        assertEquals(ToolStatus.SUCCESS, cut.status)
        assertEquals("问答记录", cut.label)
        assertEquals("已完成", cut.statusLabel)
        assertEquals("问答记录不完整", cut.resultPreview)
        val (toolOnly, _) = mapped(tool(result = SAMPLE_RESULT.take(40) + "…"))
        assertTrue(toolOnly.metadata.containsKey(DesktopMessageMapper.TRUNCATED_KEY))
        assertFalse(cut.resultPreview.orEmpty().contains("selectedLabels"))

        val (fullMessage, full) = mapped(tool(result = resultJson("phone").toString()))
        assertFalse(fullMessage.metadata.containsKey(DesktopMessageMapper.TRUNCATED_KEY))
        assertEquals("已回答", full.statusLabel)
        assertTrue(full.resultPreview.orEmpty().contains("报表用哪种布局？"))
        assertTrue(full.resultPreview.orEmpty().contains("Markdown"))
    }

    private fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private val SAMPLE_RESULT = """
        {"success":true,"source":"phone","answers":[{"id":"layout","status":"answered","selectedIds":["cards"],"selectedLabels":["卡片"]},{"id":"formats","status":"answered","selectedIds":["pdf","csv"],"selectedLabels":["PDF","CSV"],"custom":"Markdown"},{"id":"audience","status":"skipped","selectedIds":[],"selectedLabels":[]},{"id":"title","status":"delegated","selectedIds":[],"selectedLabels":[]}]}
    """.trimIndent()

    private val SAMPLE_ANSWERS: List<JsonObject>
        get() = (parse(SAMPLE_RESULT).getValue("answers") as JsonArray).map { it.jsonObject }

    private val QUESTIONS_JSON = """
        {"questions":[{"id":"layout","header":"布局","question":"报表用哪种布局？","options":[{"id":"cards","label":"卡片","description":"便于看关键指标","recommended":true},{"id":"table","label":"表格"}]},{"id":"formats","question":"需要哪些导出格式？","multiSelect":true,"options":[{"id":"pdf","label":"PDF","recommended":true},{"id":"csv","label":"CSV"}]},{"id":"audience","question":"报表主要给谁看？"},{"id":"title","question":"报表标题是什么？"}]}
    """.trimIndent()
}
