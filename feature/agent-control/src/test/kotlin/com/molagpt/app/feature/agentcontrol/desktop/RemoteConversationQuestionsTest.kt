package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.feature.chat.questions.UserQuestionDrafting
import com.molagpt.app.feature.chat.questions.RemoteQuestionDraftStore
import com.molagpt.app.feature.chat.questions.UserQuestionChoice

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.molagpt.app.core.common.DispatcherProvider
import com.molagpt.app.core.model.DesktopLinkState
import com.molagpt.app.core.model.RemoteModelGroup
import com.molagpt.app.core.network.DesktopPush
import com.molagpt.app.core.network.RemoteDesktopChannel
import com.molagpt.app.core.network.DesktopRemoteException
import com.molagpt.app.feature.file.PickedFileMeta
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val MACHINE = "machine_1"
internal const val CONVERSATION = "chat_demo1"
private const val REQUEST = "ask_demo_01"
private const val BASE_NOW = 1_800_000_000_000L

internal data class WireRequest(val machineId: String, val op: String, val args: JsonObject)

internal class FakeRemoteChannel : RemoteDesktopChannel {
    val linkFlow = MutableStateFlow(DesktopLinkState.Connected)
    val onlineFlow = MutableStateFlow(setOf(MACHINE))
    override val link: StateFlow<DesktopLinkState> = linkFlow
    override val onlineMachines: StateFlow<Set<String>> = onlineFlow
    private val pushFlow = MutableSharedFlow<DesktopPush>(extraBufferCapacity = 128)
    private val listFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val pushes: SharedFlow<DesktopPush> = pushFlow
    override val listChanged: SharedFlow<Unit> = listFlow
    val requests = mutableListOf<WireRequest>()
    val quietRequests = mutableListOf<WireRequest>()
    var handler: suspend (String, JsonObject) -> JsonObject = { op, _ ->
        when (op) {
            "open" -> openA()
            "close", "stop" -> JsonObject(emptyMap())
            else -> throw AssertionError("unexpected request $op")
        }
    }
    override fun acquire() {}
    override fun release() {}
    override suspend fun request(machineId: String, op: String, args: JsonObject): JsonObject {
        requests += WireRequest(machineId, op, args)
        return handler(op, args)
    }
    override fun requestQuietly(machineId: String, op: String, args: JsonObject) {
        quietRequests += WireRequest(machineId, op, args)
    }
    var groups: List<RemoteModelGroup> = emptyList()
    override suspend fun modelGroups(machineId: String): List<RemoteModelGroup> = groups
    override fun cachedModelGroups(machineId: String): List<RemoteModelGroup>? = null
    var reconnectNowCount = 0
    override fun reconnectNow() { reconnectNowCount++ }
    fun push(event: String, seq: Long, data: JsonObject) {
        assertTrue(pushFlow.tryEmit(DesktopPush(MACHINE, CONVERSATION, event, seq, data)))
    }
    fun count(op: String): Int = requests.count { it.op == op }
}

private object NoAttachments : RemoteAttachmentStorage {
    override fun probe(uri: Uri): PickedFileMeta? = null
    override fun stage(uri: Uri): RemoteAttachmentFiles.Staged? = null
    override fun delete(file: File?) {}
    override fun sweepStale() {}
    override fun newDownload(): File = File.createTempFile("download", ".part")
    override fun keepDownload(part: File, name: String): File = File(part.parentFile, "${part.name}-$name").also(part::renameTo)
}

internal class TestOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

internal class Harness(
    val channel: FakeRemoteChannel,
    val vm: RemoteConversationViewModel,
    val drafts: RemoteQuestionDraftStore,
    val owner: TestOwner,
)

private fun jq(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

private fun sampleAnswerJson(): JsonObject = jq(SAMPLE_B_JSON)

internal fun createHarness(
    scheduler: TestCoroutineScheduler,
    dispatcher: CoroutineDispatcher,
    drafts: RemoteQuestionDraftStore = RemoteQuestionDraftStore(),
    cacheRoot: File? = null,
    channel: FakeRemoteChannel = FakeRemoteChannel(),
    existingConversationId: String? = CONVERSATION,
): Harness {
    val dispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
    }
    val owner = TestOwner()
    val factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = RemoteConversationViewModel(
            channel, DesktopSnapshotCache { cacheRoot }, NoAttachments, MACHINE, existingConversationId, dispatchers,
            questionDrafts = drafts,
            elapsedRealtimeMs = { scheduler.currentTime },
        ) as T
    }
    val vm = ViewModelProvider(owner, factory)[RemoteConversationViewModel::class.java]
    return Harness(channel, vm, drafts, owner)
}

private fun vmTest(block: suspend TestScope.(Harness) -> Unit) = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    Dispatchers.setMain(dispatcher)
    val h = createHarness(testScheduler, dispatcher, cacheRoot = null)
    try {
        block(h)
    } finally {
        h.owner.viewModelStore.clear()
        Dispatchers.resetMain()
    }
}

private fun RemoteConversationViewModel.fillSampleB() {
    toggleQuestionOption("layout", "cards")
    nextQuestion()
    toggleQuestionOption("formats", "pdf")
    toggleQuestionOption("formats", "csv")
    setQuestionCustom("formats", "Markdown")
    nextQuestion()
    toggleQuestionSkip("audience")
    nextQuestion()
    toggleQuestionDelegated("title")
}

private fun accepted(requestId: String): JsonObject = buildJsonObject {
    put("requestId", requestId)
    put("accepted", true)
}

private fun resolvedData(requestId: String, reason: String = "submitted", source: String? = "phone"): JsonObject =
    buildJsonObject {
        put("requestId", requestId)
        put("reason", reason)
        if (source == null) put("source", JsonNull) else put("source", source)
    }

private fun pendingOf(open: JsonObject): JsonObject = open.getValue("pendingQuestion").jsonObject

private fun openA(seq: Long = 12, now: Long = BASE_NOW): JsonObject =
    JsonObject(jq(SAMPLE_A_JSON) + mapOf("seq" to JsonPrimitive(seq), "serverNowMs" to JsonPrimitive(now)))

private fun emptyOpen(seq: Long = 12, now: Long = BASE_NOW): JsonObject {
    val base = openA(seq, now)
    val conv = JsonObject(base.getValue("conversation").jsonObject + mapOf(
        "busy" to JsonPrimitive(false),
        "pendingQuestions" to JsonPrimitive(0),
    ))
    return JsonObject(base + mapOf("pendingQuestion" to JsonNull, "conversation" to conv))
}

private fun questionEventData(open: JsonObject, now: Long): JsonObject = buildJsonObject {
    put("serverNowMs", now)
    put("pendingQuestion", pendingOf(open))
}

private fun withRequest(open: JsonObject, requestId: String, deadline: Long): JsonObject {
    val p = JsonObject(pendingOf(open) + mapOf(
        "requestId" to JsonPrimitive(requestId),
        "deadlineAtMs" to JsonPrimitive(deadline),
    ))
    return JsonObject(open + mapOf("pendingQuestion" to p))
}

class RemoteConversationQuestionsTest {
    @Test
    fun sampleA_to_sampleB_exact_answer_is_sent_once_and_clears_card() = vmTest { h ->
        var answerArgs: JsonObject? = null
        h.channel.handler = { op, args ->
            when (op) {
                "open" -> openA()
                "answer_question" -> {
                    answerArgs = args
                    accepted(args.getValue("requestId").jsonPrimitive.content)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.nextQuestion()
        val initial = h.vm.state.value
        assertEquals(0, initial.pendingQuestion?.page)
        assertTrue(initial.live)
        assertTrue(initial.userQuestionsSupported)
        val ui = requireNotNull(initial.pendingQuestion)
        assertEquals(290_000L, ui.remainingMs)
        assertEquals(REQUEST, ui.pending.requestId)
        assertEquals(0, ui.page)
        assertTrue(ui.drafts.values.all { it.choice == UserQuestionChoice.UNSET })
        assertEquals(1, h.channel.requests.size)
        val open = h.channel.requests.single()
        assertEquals("open", open.op)
        assertEquals(CONVERSATION, open.args.getValue("conversationId").jsonPrimitive.content)
        assertEquals(true, open.args.getValue("userQuestionsV1").jsonPrimitive.booleanOrNull)
        h.vm.fillSampleB()
        val complete = requireNotNull(UserQuestionDrafting.toAnswers(ui.pending.questions, h.vm.state.value.pendingQuestion!!.drafts))
        assertEquals(listOf("layout", "formats", "audience", "title"), complete.map { it.id })
        h.vm.submitAnswers()
        assertTrue(h.vm.state.value.pendingQuestion!!.submitting)
        runCurrent()
        assertEquals(1, h.channel.count("answer_question"))
        assertEquals(sampleAnswerJson(), answerArgs)
        assertEquals(0, h.channel.count("send"))
        assertEquals(0, h.channel.count("create"))
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        // 迟到且序号更大的旧请求推送也不能重新亮起卡片。
        h.channel.push("question", 13, questionEventData(openA(), BASE_NOW))
        h.channel.push("question_resolved", 14, resolvedData(REQUEST))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, h.channel.count("answer_question"))
    }

    @Test
    fun pending_question_blocks_regular_send_without_consuming_text_and_keeps_stop() = vmTest { h ->
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> openA()
                "stop" -> JsonObject(emptyMap())
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        var returned: String? = null
        h.vm.send("保留这段普通草稿") { returned = it }
        runCurrent()
        assertEquals("保留这段普通草稿", returned)
        assertEquals(0, h.channel.count("send"))
        assertEquals(0, h.channel.count("create"))
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertFalse(h.vm.state.value.sending)
        assertTrue(h.vm.state.value.messages.isEmpty())
        assertNotNull(h.vm.state.value.notice)
        h.vm.stop()
        runCurrent()
        assertEquals("stop", h.channel.requests.last().op)
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(0, h.channel.count("answer_question"))
        h.channel.push("question_resolved", 13, resolvedData(REQUEST, "cancelled", null))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("停止"))
    }

    @Test
    fun send_rejected_as_question_pending_returns_text_and_reopens_snapshot() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> { opens++; if (opens == 1) emptyOpen() else openA() }
                "send" -> throw DesktopRemoteException("question_pending", "请先回答电脑的问题")
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.userQuestionsSupported)
        var returned: String? = null
        h.vm.send("这条不能丢") { returned = it }
        runCurrent()
        assertEquals("这条不能丢", returned)
        assertEquals(listOf("open", "send", "open"), h.channel.requests.map { it.op })
        assertEquals(true, h.channel.requests[1].args.getValue("userQuestionsV1").jsonPrimitive.booleanOrNull)
        assertEquals("这条不能丢", h.channel.requests[1].args.getValue("text").jsonPrimitive.content)
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.messages.isEmpty())
        assertFalse(h.vm.state.value.sending)
        assertEquals(0, h.channel.count("answer_question"))
        assertTrue(h.vm.state.value.notice.orEmpty().contains("先处理"))
    }

    @Test
    fun duplicate_question_events_do_not_extend_time_or_reset_page_and_new_request_replaces_drafts() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) openA(seq = 12, now = BASE_NOW)
                    else openA(seq = 14, now = BASE_NOW + testScheduler.currentTime)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.toggleQuestionOption("layout", "cards")
        h.vm.nextQuestion()
        h.vm.toggleQuestionOption("formats", "pdf")
        h.vm.setQuestionCustom("formats", "草稿")
        advanceTimeBy(1_000)
        runCurrent()
        val before = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(289_000L, before.remainingMs)
        assertEquals(1, before.page)
        h.channel.push("question", 13, questionEventData(openA(), BASE_NOW))
        runCurrent()
        val afterFirst = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(289_000L, afterFirst.remainingMs)
        assertEquals(1, afterFirst.page)
        assertEquals(before.drafts, afterFirst.drafts)
        h.channel.push("question", 14, questionEventData(openA(), BASE_NOW + 50_000))
        runCurrent()
        assertEquals(289_000L, h.vm.state.value.pendingQuestion!!.remainingMs)
        advanceTimeBy(100_000)
        runCurrent()
        assertEquals(189_000L, h.vm.state.value.pendingQuestion!!.remainingMs)
        h.channel.linkFlow.value = DesktopLinkState.Disconnected
        runCurrent()
        assertFalse(h.vm.state.value.live)
        assertEquals(1, h.vm.state.value.pendingQuestion!!.page)
        h.channel.linkFlow.value = DesktopLinkState.Connected
        runCurrent()
        assertEquals(2, opens)
        val restored = requireNotNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.live)
        assertEquals(189_000L, restored.remainingMs)
        assertEquals(1, restored.page)
        assertEquals(before.drafts, restored.drafts)
        assertNotNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))

        val now2 = BASE_NOW + 101_000
        val deadline2 = BASE_NOW + 120_000
        val newOpen = withRequest(openA(seq = 15, now = now2), "ask_demo_02", deadline2)
        h.channel.push("question", 15, questionEventData(newOpen, now2))
        runCurrent()
        val replaced = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals("ask_demo_02", replaced.pending.requestId)
        assertEquals(0, replaced.page)
        assertEquals(19_000L, replaced.remainingMs)
        assertTrue(replaced.drafts.values.all { it.choice == UserQuestionChoice.UNSET && it.selectedIds.isEmpty() && it.custom.isEmpty() })
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        assertNotNull(h.drafts.load(MACHINE, CONVERSATION, "ask_demo_02"))

        // 旧请求的迟到收起事件不能清掉新请求。
        h.channel.push("question_resolved", 16, resolvedData(REQUEST))
        runCurrent()
        assertEquals("ask_demo_02", h.vm.state.value.pendingQuestion?.pending?.requestId)
        h.channel.push("question_resolved", 17, resolvedData("ask_demo_02", "cancelled", null))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("停止"))
        h.channel.push("question", 18, questionEventData(newOpen, now2))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, "ask_demo_02"))
    }

    @Test
    fun deadline_zero_locks_answers_does_not_send_or_extend_and_waits_for_desktop_confirmation() = vmTest { h ->
        val gate = CompletableDeferred<JsonObject>()
        var opens = 0
        var answers = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) openA() else gate.await()
                }
                "answer_question" -> { answers++; throw AssertionError("手机在到期时绝不能发送答案") }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        assertEquals(3, h.vm.state.value.pendingQuestion!!.page)
        advanceTimeBy(289_999)
        runCurrent()
        assertEquals(1_000L, h.vm.state.value.pendingQuestion!!.remainingMs)
        advanceTimeBy(1)
        runCurrent()
        val expired = requireNotNull(h.vm.state.value.pendingQuestion)
        assertTrue(expired.expired)
        assertEquals(0L, expired.remainingMs)
        assertEquals(3, expired.page)
        assertTrue(h.drafts.isExpired(MACHINE, CONVERSATION, REQUEST))
        assertEquals(2, opens)
        assertEquals(0, answers)
        assertTrue(h.vm.state.value.opening)
        assertFalse(h.vm.state.value.live)
        val frozen = expired.drafts
        h.vm.toggleQuestionDelegated("title")
        h.vm.previousQuestion()
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(frozen, h.vm.state.value.pendingQuestion!!.drafts)
        assertEquals(3, h.vm.state.value.pendingQuestion!!.page)
        assertEquals(0, answers)

        gate.complete(openA(seq = 12, now = BASE_NOW + 290_000))
        runCurrent()
        val stillExpired = requireNotNull(h.vm.state.value.pendingQuestion)
        assertTrue(stillExpired.expired)
        assertEquals(0L, stillExpired.remainingMs)
        assertEquals(3, stillExpired.page)
        assertEquals(frozen, stillExpired.drafts)
        assertEquals(2, opens)
        assertEquals(0, answers)
        h.channel.push("question_resolved", 13, resolvedData(REQUEST, "timeout", "timeout"))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        assertEquals(0, answers)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("超时"))
    }

    @Test
    fun unknown_submit_result_requires_open_and_only_explicit_user_retry_resends() = vmTest { h ->
        var answers = 0
        var opens = 0
        h.channel.handler = { op, args ->
            when (op) {
                "open" -> { opens++; openA(now = BASE_NOW + testScheduler.currentTime) }
                "answer_question" -> {
                    answers++
                    if (answers == 1) throw DesktopRemoteException("timeout", "提交结果未知")
                    accepted(args.getValue("requestId").jsonPrimitive.content)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        val draftsBefore = h.vm.state.value.pendingQuestion!!.drafts
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertEquals(2, opens)
        val waiting = requireNotNull(h.vm.state.value.pendingQuestion)
        assertFalse(waiting.submitting)
        assertEquals(draftsBefore, waiting.drafts)
        assertEquals(1, h.channel.count("answer_question"))
        assertTrue(h.vm.state.value.notice.orEmpty().contains("提交结果未知"))
        runCurrent()
        assertEquals(1, h.channel.count("answer_question"))
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(2, h.channel.count("answer_question"))
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
    }

    @Test
    fun bad_request_keeps_draft_for_correction_then_accepts_changed_answer() = vmTest { h ->
        var answers = 0
        var opens = 0
        var lastArgs: JsonObject? = null
        h.channel.handler = { op, args ->
            when (op) {
                "open" -> { opens++; openA() }
                "answer_question" -> {
                    answers++
                    if (answers == 1) throw DesktopRemoteException("bad_request", "答案格式有误")
                    lastArgs = args
                    accepted(args.getValue("requestId").jsonPrimitive.content)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        val before = h.vm.state.value.pendingQuestion!!.drafts
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertEquals(1, opens)
        val after = requireNotNull(h.vm.state.value.pendingQuestion)
        assertFalse(after.submitting)
        assertEquals(before, after.drafts)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("格式有误"))
        h.vm.toggleQuestionDelegated("title")
        h.vm.setQuestionCustom("title", "月度报表")
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(2, answers)
        assertNull(h.vm.state.value.pendingQuestion)
        val title = (lastArgs!!.getValue("answers") as kotlinx.serialization.json.JsonArray)
            .map { it.jsonObject }.single { it.getValue("id").jsonPrimitive.content == "title" }
        assertEquals("answered", title.getValue("status").jsonPrimitive.content)
        assertEquals("月度报表", title.getValue("custom").jsonPrimitive.content)
    }

    @Test
    fun resolved_error_clears_only_old_request_and_never_auto_resubmits() = vmTest { h ->
        var answers = 0
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> { opens++; openA() }
                "answer_question" -> { answers++; throw DesktopRemoteException("resolved", "该组问题已处理") }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertEquals(2, opens)
        // 即使重取到了过时的旧快照，已经 resolved 的 requestId 也不能复活。
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        runCurrent()
        assertEquals(1, answers)
        assertEquals(0, h.channel.count("send"))
    }

    @Test
    fun other_device_resolved_before_rpc_reply_clears_once_and_late_success_is_harmless() = vmTest { h ->
        val gate = CompletableDeferred<JsonObject>()
        var answers = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> openA()
                "answer_question" -> { answers++; gate.await() }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertTrue(h.vm.state.value.pendingQuestion!!.submitting)
        h.channel.push("question_resolved", 13, resolvedData(REQUEST, "submitted", "desktop"))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("电脑端作答"))
        gate.complete(accepted(REQUEST))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, answers)
        h.channel.linkFlow.value = DesktopLinkState.Disconnected
        runCurrent()
        h.channel.linkFlow.value = DesktopLinkState.Connected
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, answers)
    }

    @Test
    fun unsupported_answer_hides_card_prompts_update_and_never_turns_into_regular_send() = vmTest { h ->
        var answers = 0
        var sends = 0
        h.channel.handler = { op, args ->
            when (op) {
                "open" -> openA()
                "answer_question" -> { answers++; throw DesktopRemoteException("unsupported", "不支持的交互问答") }
                "send" -> { sends++; buildJsonObject { put("messageId", "m1") } }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertEquals(0, sends)
        assertNull(h.vm.state.value.pendingQuestion)
        assertFalse(h.vm.state.value.userQuestionsSupported)
        assertTrue(h.vm.state.value.notice.orEmpty().contains("更新电脑端"))
        var failed = false
        h.vm.send("用户随后主动输入的新消息") { failed = true }
        runCurrent()
        assertEquals(1, sends)
        assertFalse(failed)
    }

    @Test
    fun legacy_open_hides_entry_even_if_count_stays_one_and_new_phone_still_sends_normally() = vmTest { h ->
        val legacy = JsonObject(openA() - "userQuestionsV1" - "serverNowMs" - "pendingQuestion")
        var failed = false
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> legacy
                "send" -> buildJsonObject { put("messageId", "m1") }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertFalse(h.vm.state.value.userQuestionsSupported)
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, legacy.getValue("conversation").jsonObject.getValue("pendingQuestions").jsonPrimitive.content.toInt())
        h.vm.send("普通消息") { failed = true }
        runCurrent()
        assertFalse(failed)
        assertEquals(1, h.channel.count("send"))
        assertEquals(true, h.channel.requests.last().args.getValue("userQuestionsV1").jsonPrimitive.booleanOrNull)
        assertNull(h.vm.state.value.pendingQuestion)
    }

    @Test
    fun explicit_empty_reopen_snapshot_clears_old_pending_and_in_memory_drafts() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) openA(seq = 12)
                    else emptyOpen(seq = 13, now = BASE_NOW + testScheduler.currentTime)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.toggleQuestionOption("layout", "cards")
        h.vm.nextQuestion()
        h.vm.setQuestionCustom("formats", "只能留在内存")
        advanceTimeBy(1_000)
        runCurrent()
        assertNotNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        h.channel.linkFlow.value = DesktopLinkState.Disconnected
        runCurrent()
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertNotNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        h.channel.linkFlow.value = DesktopLinkState.Connected
        runCurrent()
        assertEquals(2, opens)
        assertNull(h.vm.state.value.pendingQuestion)
        assertNull(h.drafts.load(MACHINE, CONVERSATION, REQUEST))
        assertTrue(h.vm.state.value.userQuestionsSupported)
        assertTrue(h.vm.state.value.live)
    }

    @Test
    fun same_request_in_new_view_model_restores_page_and_drafts_from_process_memory() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val drafts = RemoteQuestionDraftStore()
        val first = createHarness(testScheduler, dispatcher, drafts)
        try {
            first.channel.handler = { op, _ ->
                when (op) {
                    "open" -> openA()
                    "close", "stop" -> JsonObject(emptyMap())
                    else -> throw AssertionError("unexpected request $op")
                }
            }
            runCurrent()
            first.vm.toggleQuestionOption("layout", "cards")
            first.vm.nextQuestion()
            first.vm.toggleQuestionOption("formats", "pdf")
            first.vm.setQuestionCustom("formats", "多选备注")
            first.owner.viewModelStore.clear()
            val second = createHarness(testScheduler, dispatcher, drafts)
            try {
                second.channel.handler = { op, _ ->
                    when (op) {
                        "open" -> openA(now = BASE_NOW + testScheduler.currentTime)
                        "close", "stop" -> JsonObject(emptyMap())
                        else -> throw AssertionError("unexpected request $op")
                    }
                }
                runCurrent()
                val ui = requireNotNull(second.vm.state.value.pendingQuestion)
                assertEquals(1, ui.page)
                assertEquals(setOf("pdf"), ui.drafts.getValue("formats").selectedIds)
                assertEquals("多选备注", ui.drafts.getValue("formats").custom)
                assertEquals(setOf("cards"), ui.drafts.getValue("layout").selectedIds)
            } finally {
                second.owner.viewModelStore.clear()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun question_push_during_open_is_buffered_then_applied_after_snapshot() = vmTest { h ->
        val gate = CompletableDeferred<JsonObject>()
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> { opens++; gate.await() }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertTrue(h.vm.state.value.opening)
        h.channel.push("question", 13, questionEventData(openA(), BASE_NOW + 5_000))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, opens)
        gate.complete(emptyOpen(seq = 12, now = BASE_NOW))
        runCurrent()
        val ui = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(REQUEST, ui.pending.requestId)
        assertEquals(285_000L, ui.remainingMs)
        assertEquals(1, opens)
        assertTrue(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
    }

    @Test
    fun quiet_subscription_refresh_restores_snapshot_without_flashing_live_and_keeps_page_drafts() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) openA(seq = 12) else openA(seq = 0, now = BASE_NOW + 20_000)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        val before = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(3, before.page)
        h.vm.refreshSubscription()
        h.vm.refreshSubscription() // 同一轮里只保留一个续订请求
        assertTrue(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
        runCurrent()
        assertEquals(2, opens)
        val after = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(REQUEST, after.pending.requestId)
        assertEquals(before.page, after.page)
        assertEquals(before.drafts, after.drafts)
        assertEquals(270_000L, after.remainingMs)
        assertTrue(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
        // 电脑侧重连后订阅游标从 0 重新开始：快照的 seq 成为下一轮基准。
        h.channel.push("question_resolved", 1, resolvedData(REQUEST, "submitted", "phone"))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(2, opens)
    }

    @Test
    fun quiet_refresh_timeout_rebuilds_anon_handshake_instead_of_blindly_resending_open() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) openA(seq = 12) else throw DesktopRemoteException("timeout", "电脑未响应")
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.refreshSubscription()
        runCurrent()
        assertEquals(2, opens)
        assertEquals(1, h.channel.reconnectNowCount)
        // 未恢复订阅前不能再用失效的会话提交。
        assertFalse(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
    }

    @Test
    fun quiet_refresh_buffers_question_push_until_snapshot_returns() = vmTest { h ->
        val gate = CompletableDeferred<JsonObject>()
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) emptyOpen(seq = 12) else gate.await()
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        h.vm.refreshSubscription()
        runCurrent()
        assertEquals(2, opens)
        assertTrue(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
        h.channel.push("question", 13, questionEventData(openA(), BASE_NOW + 5_000))
        runCurrent()
        // 静默 open 在途中，不能用旧 seq 直接应用；先缓冲，等快照回来后按序应用。
        assertNull(h.vm.state.value.pendingQuestion)
        gate.complete(emptyOpen(seq = 12, now = BASE_NOW))
        runCurrent()
        val ui = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(REQUEST, ui.pending.requestId)
        assertEquals(285_000L, ui.remainingMs)
        assertEquals(2, opens)
        assertTrue(h.vm.state.value.live)
        assertFalse(h.vm.state.value.opening)
    }

    @Test
    fun sequence_gap_reopens_snapshot_and_accepts_the_following_sequence_number() = vmTest { h ->
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> {
                    opens++
                    if (opens == 1) emptyOpen(seq = 12) else openA(seq = 14, now = BASE_NOW)
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, opens)
        h.channel.push("question", 14, questionEventData(openA(), BASE_NOW))
        runCurrent()
        assertEquals(2, opens)
        val ui = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(REQUEST, ui.pending.requestId)
        assertEquals(290_000L, ui.remainingMs)
        // 重取快照已经到 seq=14；下一条必须按 15 被接受，而不是再次触发缺号重开。
        h.channel.push("question_resolved", 15, resolvedData(REQUEST, "submitted", "phone"))
        runCurrent()
        assertNull(h.vm.state.value.pendingQuestion)
        assertEquals(2, opens)
    }

    @Test
    fun active_questions_and_drafts_are_not_written_to_offline_cache() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val root = Files.createTempDirectory("molagpt-question-cache").toFile()
        val h = createHarness(testScheduler, dispatcher, cacheRoot = root)
        try {
            h.channel.handler = { op, _ ->
                when (op) {
                    "open" -> openA()
                    "close", "stop" -> JsonObject(emptyMap())
                    else -> throw AssertionError("unexpected request $op")
                }
            }
            runCurrent()
            h.vm.toggleQuestionOption("layout", "cards")
            h.vm.setQuestionCustom("formats", "私密自填")
            advanceTimeBy(1_500)
            runCurrent()
            val snapshot = requireNotNull(DesktopSnapshotCache { root }.load(MACHINE, CONVERSATION))
            assertNull(snapshot.conversation["pendingQuestions"])
            assertTrue(snapshot.messages.isEmpty())
            val stored = root.walkTopDown().filter { it.isFile }.joinToString("\n") { it.readText() }
            assertFalse(stored.contains(REQUEST))
            assertFalse(stored.contains("私密自填"))
            assertFalse(stored.contains("selectedIds"))
            assertNotNull(h.vm.state.value.pendingQuestion)
        } finally {
            h.owner.viewModelStore.clear()
            Dispatchers.resetMain()
            root.deleteRecursively()
        }
    }

    @Test
    fun offline_blocks_editing_and_submission_but_retains_page_drafts_and_card_until_reconnect() = vmTest { h ->
        var answers = 0
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> { opens++; openA(now = BASE_NOW + testScheduler.currentTime) }
                "answer_question" -> { answers++; throw AssertionError("离线不能发送答案") }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        val before = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(3, before.page)
        h.channel.linkFlow.value = DesktopLinkState.Disconnected
        runCurrent()
        assertFalse(h.vm.state.value.live)
        assertNotNull(h.vm.state.value.pendingQuestion)
        h.vm.toggleQuestionDelegated("title")
        h.vm.previousQuestion()
        h.vm.submitAnswers()
        runCurrent()
        val offline = requireNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(before.drafts, offline.drafts)
        assertEquals(3, offline.page)
        assertEquals(0, answers)
        h.channel.linkFlow.value = DesktopLinkState.Connected
        runCurrent()
        assertEquals(2, opens)
        val restored = requireNotNull(h.vm.state.value.pendingQuestion)
        assertTrue(h.vm.state.value.live)
        assertEquals(3, restored.page)
        assertEquals(before.drafts, restored.drafts)
        assertEquals(0, answers)
    }

    @Test
    fun read_only_submit_failure_keeps_draft_but_blocks_edits_and_has_no_automatic_open_loop() = vmTest { h ->
        var answers = 0
        var opens = 0
        h.channel.handler = { op, _ ->
            when (op) {
                "open" -> { opens++; openA() }
                "answer_question" -> { answers++; throw DesktopRemoteException("read_only", "该对话为只读") }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        h.vm.fillSampleB()
        val before = requireNotNull(h.vm.state.value.pendingQuestion)
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(1, answers)
        assertEquals(1, opens)
        h.vm.dismissNotice()
        assertTrue(h.vm.state.value.readOnly.orEmpty().contains("只读"))
        val ui = requireNotNull(h.vm.state.value.pendingQuestion)
        assertFalse(ui.submitting)
        assertEquals(before.drafts, ui.drafts)
        h.vm.toggleQuestionDelegated("title")
        h.vm.previousQuestion()
        h.vm.submitAnswers()
        runCurrent()
        assertEquals(before.drafts, h.vm.state.value.pendingQuestion!!.drafts)
        assertEquals(3, h.vm.state.value.pendingQuestion!!.page)
        assertEquals(1, answers)
        assertEquals(1, opens)
    }

    @Test
    fun pending_question_does_not_swallow_an_independent_tool_approval() = vmTest { h ->
        val approval = buildJsonObject {
            put("requestId", "approval_1")
            put("conversationId", CONVERSATION)
            put("kind", "tool")
            put("toolName", "write_file")
            put("displayName", "写入文件")
        }
        val openWithApproval = JsonObject(openA() + mapOf("approvals" to kotlinx.serialization.json.JsonArray(listOf(approval))))
        var approves = 0
        h.channel.handler = { op, args ->
            when (op) {
                "open" -> openWithApproval
                "approve" -> {
                    approves++
                    assertEquals("approval_1", args.getValue("requestId").jsonPrimitive.content)
                    JsonObject(emptyMap())
                }
                else -> throw AssertionError("unexpected request $op")
            }
        }
        runCurrent()
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(1, h.vm.state.value.approvals.size)
        h.vm.approve("approval_1", "once")
        runCurrent()
        assertEquals(1, approves)
        assertTrue(h.vm.state.value.approvals.isEmpty())
        assertNotNull(h.vm.state.value.pendingQuestion)
        assertEquals(0, h.channel.count("answer_question"))
    }

    @Test
    fun draft_project_goes_with_the_first_message_and_shows_once_created() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val h = createHarness(testScheduler, dispatcher, existingConversationId = null)
        try {
            var offered = """[{"id":"p1","name":"网站"},{"id":"p2","name":"报表"}]"""
            h.channel.handler = { op, _ ->
                when (op) {
                    "new_defaults" -> jq("""{"settings":{"providerId":"p","modelId":"m"},"personas":[],"projects":$offered}""")
                    "create" -> jq("""{"status":"started","messageId":"m1"}""")
                    "open" -> emptyOpen().let { open ->
                        val conversation = open.getValue("conversation").jsonObject
                        JsonObject(open + ("conversation" to JsonObject(conversation + ("projectName" to JsonPrimitive("报表")))))
                    }
                    else -> JsonObject(emptyMap())
                }
            }
            runCurrent()
            assertEquals(listOf("网站", "报表"), h.vm.state.value.draft!!.projects.map { it.name })
            assertNull(h.vm.state.value.draft!!.project)
            h.vm.selectProject("p2")
            assertEquals("报表", h.vm.state.value.draft!!.project!!.name)

            // 换到不能用工具的模型时不生效，换回来仍是原来的选择。
            offered = "[]"
            h.vm.reconnect()
            runCurrent()
            assertNull(h.vm.state.value.draft!!.project)
            offered = """[{"id":"p2","name":"报表"}]"""
            h.vm.reconnect()
            runCurrent()
            assertEquals("p2", h.vm.state.value.draft!!.project!!.id)

            h.vm.send("你好") { throw AssertionError("send failed") }
            runCurrent()
            val create = h.channel.requests.single { it.op == "create" }
            assertEquals("p2", create.args.getValue("projectId").jsonPrimitive.content)
            assertNull(h.vm.state.value.draft)
            assertEquals("报表", h.vm.state.value.projectName)
        } finally {
            h.owner.viewModelStore.clear()
            Dispatchers.resetMain()
        }
    }
}

private val SAMPLE_A_JSON = """
{"userQuestionsV1":true,"seq":12,"conversation":{"id":"chat_demo1","title":"报表设计","busy":true,"pendingQuestions":1},"messages":[],"hasOlder":false,"approvals":[],"serverNowMs":1800000000000,"pendingQuestion":{"conversationId":"chat_demo1","requestId":"ask_demo_01","createdAtMs":1800000000000,"deadlineAtMs":1800000290000,"timeoutPolicy":"delegated","questions":[{"id":"layout","header":"布局","question":"报表用哪种布局？","options":[{"id":"cards","label":"卡片","description":"便于看关键指标","recommended":true},{"id":"table","label":"表格"}]},{"id":"formats","question":"需要哪些导出格式？","multiSelect":true,"options":[{"id":"pdf","label":"PDF","recommended":true},{"id":"csv","label":"CSV"}]},{"id":"audience","question":"报表主要给谁看？"},{"id":"title","question":"报表标题是什么？"}]}}
""".trimIndent()
private val SAMPLE_B_JSON = """
{"conversationId":"chat_demo1","requestId":"ask_demo_01","answers":[{"id":"layout","status":"answered","selectedIds":["cards"]},{"id":"formats","status":"answered","selectedIds":["pdf","csv"],"custom":"Markdown"},{"id":"audience","status":"skipped","selectedIds":[]},{"id":"title","status":"delegated","selectedIds":[]}]}
""".trimIndent()
