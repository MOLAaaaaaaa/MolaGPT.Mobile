package com.molagpt.app.core.network

import com.molagpt.app.core.model.DesktopConversation
import com.molagpt.app.core.model.UserQuestionAnswer
import com.molagpt.app.core.model.UserQuestionAnswerStatus
import com.molagpt.app.core.model.UserQuestionTimeoutPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopUserQuestionsTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun parse(text: String): JsonObject = json.parseToJsonElement(text).jsonObject
    private fun openA(): JsonObject = parse(SAMPLE_A)
    private fun dataOf(o: JsonObject) = openA()["pendingQuestion"]!!.jsonObject.let { it["questions"]!! }
    private fun sampleAnswers() = listOf(
        UserQuestionAnswer("layout", UserQuestionAnswerStatus.ANSWERED, listOf("cards")),
        UserQuestionAnswer("formats", UserQuestionAnswerStatus.ANSWERED, listOf("pdf", "csv"), "Markdown"),
        UserQuestionAnswer("audience", UserQuestionAnswerStatus.SKIPPED),
        UserQuestionAnswer("title", UserQuestionAnswerStatus.DELEGATED),
    )

    @Test fun sampleA_open_parses_all_question_types_and_290_seconds() {
        val data = openA()
        val open = DesktopUserQuestions.parseOpen(data, "chat_demo1")
        assertTrue(open.supported)
        val snapshot = requireNotNull(open.snapshot)
        assertEquals(290_000L, snapshot.remainingMs)
        val pending = snapshot.pendingQuestion
        assertEquals("chat_demo1", pending.conversationId)
        assertEquals("ask_demo_01", pending.requestId)
        assertEquals(UserQuestionTimeoutPolicy.DELEGATED, pending.timeoutPolicy)
        assertEquals(4, pending.questions.size)
        val layout = pending.questions[0]
        assertEquals("布局", layout.header)
        assertEquals(listOf("cards", "table"), layout.options.map { it.id })
        assertFalse(layout.multiSelect)
        assertTrue(layout.options[0].recommended)
        assertFalse(layout.options[1].recommended) // 不因推荐而默认选中
        assertEquals("便于看关键指标", layout.options[0].description)
        val formats = pending.questions[1]
        assertTrue(formats.multiSelect)
        assertTrue(formats.options[0].recommended)
        assertTrue(pending.questions[2].options.isEmpty())
        assertFalse(pending.questions[2].multiSelect)
        assertTrue(pending.questions[3].options.isEmpty())
        assertEquals(listOf("layout", "formats", "audience", "title"), pending.questions.map { it.id })
        assertEquals(data.getValue("pendingQuestion").jsonObject["questions"], dataOf(openA()))
        assertEquals(snapshot, DesktopUserQuestions.parseEvent(data, "chat_demo1"))
        assertNull(DesktopUserQuestions.parseEvent(data, "other_chat"))
        assertEquals(true, DesktopUserQuestions.withCapability(JsonObject(emptyMap()))["userQuestionsV1"]?.let { (it as JsonPrimitive).booleanOrNullForTest() })
        assertTrue(DesktopUserQuestions.withCapability(JsonObject(emptyMap())).containsKey("userQuestionsV1"))
    }

    @Test fun old_desktop_and_incomplete_v1_are_unsupported_not_guessed() {
        assertFalse(DesktopUserQuestions.parseOpen(parse("{}"), "chat_demo1").supported)
        assertFalse(DesktopUserQuestions.parseOpen(parse("{\"userQuestionsV1\":\"true\"}"), "chat_demo1").supported)
        val noNow = JsonObject(openA() - "serverNowMs")
        assertFalse(DesktopUserQuestions.parseOpen(noNow, "chat_demo1").supported)
        val noPending = JsonObject(openA() - "pendingQuestion")
        assertFalse(DesktopUserQuestions.parseOpen(noPending, "chat_demo1").supported)
        val wrongNow = JsonObject(openA() + ("serverNowMs" to JsonPrimitive("1800000000000")))
        assertFalse(DesktopUserQuestions.parseOpen(wrongNow, "chat_demo1").supported)
        val invalidPending = JsonObject(openA() + ("pendingQuestion" to JsonPrimitive("bad")))
        assertFalse(DesktopUserQuestions.parseOpen(invalidPending, "chat_demo1").supported)
        val empty = DesktopUserQuestions.parseOpen(JsonObject(openA() + ("pendingQuestion" to JsonNull)), "chat_demo1")
        assertTrue(empty.supported)
        assertNull(empty.snapshot)
    }

    @Test fun sampleB_exact_encoding_uses_only_wire_fields_and_keeps_option_order() {
        val afterDeadline = DesktopUserQuestions.parseOpen(
            JsonObject(openA() + ("serverNowMs" to JsonPrimitive(1800000290000L))), "chat_demo1",
        )
        assertEquals(0L, afterDeadline.snapshot?.remainingMs)
        val encoded = DesktopUserQuestions.answerArgs("chat_demo1", "ask_demo_01", sampleAnswers())
        assertEquals(parse(SAMPLE_B), encoded)
        val text = encoded.toString()
        for (forbidden in listOf("selectedLabels", "source", "draft", "recommended", "multiSelect")) {
            assertFalse("$forbidden 不应发送", text.contains(forbidden))
        }
        assertFalse(encoded["answers"]!!.let { (it as JsonArray)[0].jsonObject }.containsKey("custom"))
        assertEquals("Markdown", (encoded["answers"] as JsonArray)[1].jsonObject["custom"]?.let { (it as JsonPrimitive).content })
        assertTrue(DesktopUserQuestions.isAnswerAccepted(parse(SAMPLE_D_RPC), "ask_demo_01"))
        assertFalse(DesktopUserQuestions.isAnswerAccepted(parse(SAMPLE_D_RPC), "ask_new"))
        assertFalse(DesktopUserQuestions.isAnswerAccepted(parse("{}"), "ask_demo_01"))
    }

    @Test fun sampleC_and_E_tool_results_are_read_only_and_parse_both_policies() {
        val c = requireNotNull(DesktopUserQuestions.parseToolResult(parse(SAMPLE_C)))
        assertEquals("phone", c.source)
        assertEquals(4, c.answers.size)
        assertEquals(listOf("卡片"), c.answers[0].selectedLabels)
        assertEquals(listOf("PDF", "CSV"), c.answers[1].selectedLabels)
        assertEquals("Markdown", c.answers[1].custom)
        assertEquals(UserQuestionAnswerStatus.SKIPPED, c.answers[2].status)
        assertEquals(UserQuestionAnswerStatus.DELEGATED, c.answers[3].status)
        assertEquals("desktop", DesktopUserQuestions.parseToolResult(JsonObject(parse(SAMPLE_C) + ("source" to JsonPrimitive("desktop"))))?.source)
        val e = requireNotNull(DesktopUserQuestions.parseToolResult(parse(SAMPLE_E)))
        assertEquals("timeout", e.source)
        assertTrue(e.answers.all { it.status == UserQuestionAnswerStatus.DELEGATED && it.selectedIds.isEmpty() && it.selectedLabels.isEmpty() })
        val skipped = JsonObject(parse(SAMPLE_E) + ("answers" to JsonArray(
            (parse(SAMPLE_E)["answers"] as JsonArray).map { JsonObject(it.jsonObject + ("status" to JsonPrimitive("skipped"))) },
        )))
        assertTrue(DesktopUserQuestions.parseToolResult(skipped)!!.answers.all { it.status == UserQuestionAnswerStatus.SKIPPED })
        assertNull(DesktopUserQuestions.parseToolResult(parse("{\"success\":false}")))
        assertNull(DesktopUserQuestions.parseToolResult(parse("{\"success\":true,\"source\":\"phone\",\"answers\":[{\"id\":\"x\",\"status\":\"answered\"}]}")))
        assertNull(DesktopUserQuestions.parseToolResult(parse("{\"success\":true,\"source\":\"phone\",\"answers\":[]}")))
    }

    @Test fun malformed_questions_are_rejected_without_partial_card() {
        val pending = openA()["pendingQuestion"]!!.jsonObject
        fun withQuestions(value: JsonArray): Boolean {
            val p = JsonObject(pending + ("questions" to value))
            return DesktopUserQuestions.parseOpen(JsonObject(openA() + ("pendingQuestion" to p)), "chat_demo1").snapshot != null
        }
        val original = pending["questions"] as JsonArray
        assertFalse(withQuestions(JsonArray(emptyList())))
        assertFalse(withQuestions(JsonArray(List(5) { original[0] })))
        val pure = original[2].jsonObject
        assertFalse("有选项才能多选", withQuestions(JsonArray(listOf(JsonObject(pure + ("multiSelect" to JsonPrimitive(true)))))))
        val multi = original[1].jsonObject
        val duplicated = JsonObject(multi + ("options" to JsonArray(listOf(
            (multi["options"] as JsonArray)[0], (multi["options"] as JsonArray)[0],
        ))))
        assertFalse(withQuestions(JsonArray(listOf(duplicated))))
        val stringRecommended = JsonObject(original[0].jsonObject + ("options" to JsonArray(listOf(
            JsonObject((original[0].jsonObject["options"] as JsonArray)[0].jsonObject + ("recommended" to JsonPrimitive("true"))),
            (original[0].jsonObject["options"] as JsonArray)[1],
        ))))
        assertFalse(withQuestions(JsonArray(listOf(stringRecommended))))
        val missingQuestion = JsonObject(pure - "question")
        assertFalse(withQuestions(JsonArray(listOf(missingQuestion))))
        val duplicateQuestion = JsonObject(multi + ("id" to JsonPrimitive("layout")))
        assertFalse(withQuestions(JsonArray(listOf(original[0], duplicateQuestion))))
        val badId = JsonObject(openA()["pendingQuestion"]!!.jsonObject + ("conversationId" to JsonPrimitive("other")))
        assertFalse(DesktopUserQuestions.parseOpen(JsonObject(openA() + ("pendingQuestion" to badId)), "chat_demo1").supported)
        val badTime = JsonObject(openA()["pendingQuestion"]!!.jsonObject + ("deadlineAtMs" to JsonPrimitive(1800000000000L)))
        assertNull(DesktopUserQuestions.parsePendingQuestion(badTime, "chat_demo1"))
    }

    @Test fun directory_projection_reads_pending_questions_independently_and_normalizes_old_values() {
        val live = parseDesktopConversation(parse("{\"id\":\"c1\",\"busy\":true,\"pendingApprovals\":1,\"pendingQuestions\":1}"))!!
        assertEquals(1, live.pendingQuestions)
        assertEquals(1, live.pendingApprovals)
        assertTrue(live.busy)
        val absent = parseDesktopConversation(parse("{\"id\":\"c1\",\"pendingApprovals\":2}"))!!
        assertEquals(0, absent.pendingQuestions)
        assertEquals(2, absent.pendingApprovals)
        assertEquals(0, parseDesktopConversation(parse("{\"id\":\"c1\",\"pendingQuestions\":-3}"))!!.pendingQuestions)
        assertEquals(0, parseDesktopConversation(parse("{\"id\":\"c1\",\"pendingQuestions\":null}"))!!.pendingQuestions)
        assertEquals(3, parseDesktopConversation(parse("{\"id\":\"c1\",\"pendingQuestions\":3}"))!!.pendingQuestions)
        assertNull(parseDesktopConversation(parse("{\"title\":\"no id\"}")))
        val default = DesktopConversation(id = "x", title = "t", modelLabel = null, providerLabel = null, updatedAtMs = 0, busy = false, pendingApprovals = 0)
        assertEquals(0, default.pendingQuestions)
    }

    @Test fun project_fields_are_optional() {
        assertEquals("报表", parseDesktopConversation(parse("{\"id\":\"c1\",\"projectName\":\"报表\"}"))!!.projectName)
        assertNull(parseDesktopConversation(parse("{\"id\":\"c1\",\"projectName\":\"\"}"))!!.projectName)
        assertNull(parseDesktopConversation(parse("{\"id\":\"c1\",\"projectName\":null}"))!!.projectName)
        assertNull(parseDesktopConversation(parse("{\"id\":\"c1\"}"))!!.projectName)
    }
}

private fun JsonPrimitive.booleanOrNullForTest(): Boolean? = content.toBooleanStrictOrNull()

private val SAMPLE_A = """
{"userQuestionsV1":true,"seq":12,"conversation":{"id":"chat_demo1","title":"报表设计","busy":true,"pendingQuestions":1},"messages":[],"hasOlder":false,"approvals":[],"serverNowMs":1800000000000,"pendingQuestion":{"conversationId":"chat_demo1","requestId":"ask_demo_01","createdAtMs":1800000000000,"deadlineAtMs":1800000290000,"timeoutPolicy":"delegated","questions":[{"id":"layout","header":"布局","question":"报表用哪种布局？","options":[{"id":"cards","label":"卡片","description":"便于看关键指标","recommended":true},{"id":"table","label":"表格"}]},{"id":"formats","question":"需要哪些导出格式？","multiSelect":true,"options":[{"id":"pdf","label":"PDF","recommended":true},{"id":"csv","label":"CSV"}]},{"id":"audience","question":"报表主要给谁看？"},{"id":"title","question":"报表标题是什么？"}]}}
""".trimIndent()
private val SAMPLE_B = """
{"conversationId":"chat_demo1","requestId":"ask_demo_01","answers":[{"id":"layout","status":"answered","selectedIds":["cards"]},{"id":"formats","status":"answered","selectedIds":["pdf","csv"],"custom":"Markdown"},{"id":"audience","status":"skipped","selectedIds":[]},{"id":"title","status":"delegated","selectedIds":[]}]}
""".trimIndent()
private val SAMPLE_C = """
{"success":true,"source":"phone","answers":[{"id":"layout","status":"answered","selectedIds":["cards"],"selectedLabels":["卡片"]},{"id":"formats","status":"answered","selectedIds":["pdf","csv"],"selectedLabels":["PDF","CSV"],"custom":"Markdown"},{"id":"audience","status":"skipped","selectedIds":[],"selectedLabels":[]},{"id":"title","status":"delegated","selectedIds":[],"selectedLabels":[]}]}
""".trimIndent()
private val SAMPLE_E = """
{"success":true,"source":"timeout","answers":[{"id":"layout","status":"delegated","selectedIds":[],"selectedLabels":[]},{"id":"formats","status":"delegated","selectedIds":[],"selectedLabels":[]},{"id":"audience","status":"delegated","selectedIds":[],"selectedLabels":[]},{"id":"title","status":"delegated","selectedIds":[],"selectedLabels":[]}]}
""".trimIndent()
private val SAMPLE_D_RPC = """{"requestId":"ask_demo_01","accepted":true}"""
