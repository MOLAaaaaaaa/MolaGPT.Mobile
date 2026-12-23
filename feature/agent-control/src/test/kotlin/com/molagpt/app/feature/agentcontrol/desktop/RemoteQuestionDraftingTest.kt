package com.molagpt.app.feature.agentcontrol.desktop

import com.molagpt.app.feature.chat.questions.UserQuestionDrafting
import com.molagpt.app.feature.chat.questions.UserQuestionDraft
import com.molagpt.app.feature.chat.questions.RemoteQuestionDraftStore
import com.molagpt.app.feature.chat.questions.UserQuestionChoice
import com.molagpt.app.feature.chat.questions.questionRemainingClock

import com.molagpt.app.core.model.UserQuestion
import com.molagpt.app.core.model.UserQuestionAnswerStatus
import com.molagpt.app.core.model.UserQuestionOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val OPTIONS = listOf(
    UserQuestionOption("cards", "卡片", "便于看关键指标", recommended = true),
    UserQuestionOption("table", "表格"),
)
private val LAYOUT = UserQuestion("layout", "布局", "报表用哪种布局？", OPTIONS, multiSelect = false)
private val FORMATS = UserQuestion("formats", null, "需要哪些导出格式？", listOf(
    UserQuestionOption("pdf", "PDF", recommended = true),
    UserQuestionOption("csv", "CSV"),
), multiSelect = true)
private val AUDIENCE = UserQuestion("audience", null, "报表主要给谁看？")
private val TITLE = UserQuestion("title", null, "报表标题是什么？")
private val ALL = listOf(LAYOUT, FORMATS, AUDIENCE, TITLE)

private fun draft(
    choice: UserQuestionChoice = UserQuestionChoice.UNSET,
    selected: Set<String> = emptySet(),
    custom: String = "",
) = UserQuestionDraft(choice, selected, custom)

class RemoteQuestionDraftingTest {
    @Test
    fun remaining_clock_matches_sample_a_ceiling_and_never_goes_negative() {
        assertEquals("04:50", questionRemainingClock(290_000))
        assertEquals("04:50", questionRemainingClock(289_001))
        assertEquals("04:49", questionRemainingClock(289_000))
        assertEquals("00:01", questionRemainingClock(1))
        assertEquals("00:00", questionRemainingClock(0))
        assertEquals("00:00", questionRemainingClock(-25))
        assertEquals("01:00", questionRemainingClock(60_000))
    }

    @Test
    fun initial_draft_is_unset_and_pure_text_accepts_only_nonblank_custom() {
        assertEquals(UserQuestionDraft(), UserQuestionDrafting.initial())
        assertFalse(UserQuestionDrafting.isValid(LAYOUT, UserQuestionDrafting.initial()))
        assertFalse(UserQuestionDrafting.isValid(AUDIENCE, UserQuestionDrafting.initial()))
        assertFalse(UserQuestionDrafting.isValid(AUDIENCE, draft(custom = "   ")))
        assertNull(UserQuestionDrafting.toAnswer(AUDIENCE, draft(UserQuestionChoice.ANSWERED, custom = " ")))
        val typed = UserQuestionDrafting.setCustom(AUDIENCE, UserQuestionDrafting.initial(), "  月度报表  ")
        assertEquals(UserQuestionChoice.ANSWERED, typed.choice)
        assertEquals("  月度报表  ", typed.custom)
        val answer = requireNotNull(UserQuestionDrafting.toAnswer(AUDIENCE, typed))
        assertEquals(UserQuestionAnswerStatus.ANSWERED, answer.status)
        assertEquals(emptyList<String>(), answer.selectedIds)
        assertEquals("月度报表", answer.custom)
        assertFalse(UserQuestionDrafting.isValid(FORMATS, UserQuestionDrafting.initial()))
        assertEquals(UserQuestionChoice.UNSET, UserQuestionDrafting.setCustom(AUDIENCE, typed, "  ").choice)
    }

    @Test
    fun single_choice_is_exactly_one_option_or_custom_never_both() {
        var d = UserQuestionDrafting.toggleOption(LAYOUT, UserQuestionDrafting.initial(), "cards")
        assertEquals(setOf("cards"), d.selectedIds)
        assertEquals(UserQuestionChoice.ANSWERED, d.choice)
        d = UserQuestionDrafting.toggleOption(LAYOUT, d, "table")
        assertEquals(setOf("table"), d.selectedIds)
        assertEquals("", d.custom)
        d = UserQuestionDrafting.setCustom(LAYOUT, d, "其他布局")
        assertEquals(UserQuestionChoice.ANSWERED, d.choice)
        assertEquals(emptySet<String>(), d.selectedIds)
        assertEquals("其他布局", d.custom)
        d = UserQuestionDrafting.toggleOption(LAYOUT, d, "cards")
        assertEquals(setOf("cards"), d.selectedIds)
        assertEquals("", d.custom)
        d = UserQuestionDrafting.toggleOption(LAYOUT, d, "cards")
        assertEquals(UserQuestionChoice.UNSET, d.choice)
        assertNull(UserQuestionDrafting.toAnswer(LAYOUT, d))
        val before = d
        assertEquals(before, UserQuestionDrafting.toggleOption(LAYOUT, d, "not-an-option"))
        d = UserQuestionDrafting.setCustom(LAYOUT, d, "   ")
        assertEquals(UserQuestionChoice.UNSET, d.choice)
        assertFalse(UserQuestionDrafting.isValid(LAYOUT, d))
    }

    @Test
    fun multi_select_keeps_many_options_and_custom_but_emits_in_question_option_order() {
        var d = UserQuestionDrafting.toggleOption(FORMATS, UserQuestionDrafting.initial(), "csv")
        d = UserQuestionDrafting.toggleOption(FORMATS, d, "pdf")
        d = UserQuestionDrafting.setCustom(FORMATS, d, "  Markdown  ")
        assertEquals(setOf("csv", "pdf"), d.selectedIds)
        assertEquals("  Markdown  ", d.custom)
        val answer = requireNotNull(UserQuestionDrafting.toAnswer(FORMATS, d))
        assertEquals(listOf("pdf", "csv"), answer.selectedIds)
        assertEquals("Markdown", answer.custom)
        d = UserQuestionDrafting.toggleOption(FORMATS, d, "pdf")
        assertEquals(setOf("csv"), d.selectedIds)
        assertEquals("  Markdown  ", d.custom)
        val withoutCustom = UserQuestionDrafting.setCustom(FORMATS, d, "")
        assertEquals(setOf("csv"), withoutCustom.selectedIds)
        assertTrue(UserQuestionDrafting.isValid(FORMATS, withoutCustom))
        val customOnly = UserQuestionDrafting.setCustom(
            FORMATS, draft(UserQuestionChoice.ANSWERED, setOf("csv", "bad")), "仅自填",
        )
        assertEquals(setOf("csv"), customOnly.selectedIds)
        val withoutSelection = UserQuestionDrafting.toggleOption(FORMATS, customOnly, "csv")
        assertTrue(UserQuestionDrafting.isValid(FORMATS, withoutSelection))
        assertEquals(emptySet<String>(), withoutSelection.selectedIds)
        assertEquals("仅自填", withoutSelection.custom)
        val blank = UserQuestionDrafting.setCustom(FORMATS, withoutSelection, "   ")
        assertFalse(UserQuestionDrafting.isValid(FORMATS, blank))
        assertEquals(UserQuestionChoice.UNSET, blank.choice)
    }

    @Test
    fun skip_and_delegate_are_explicit_exclusive_and_can_be_changed_before_submit() {
        var d = UserQuestionDrafting.toggleSkip(LAYOUT, draft(UserQuestionChoice.ANSWERED, setOf("cards"), "x"))
        assertEquals(UserQuestionChoice.SKIPPED, d.choice)
        assertEquals(emptySet<String>(), d.selectedIds)
        assertEquals("", d.custom)
        val skipped = requireNotNull(UserQuestionDrafting.toAnswer(LAYOUT, d))
        assertEquals(UserQuestionAnswerStatus.SKIPPED, skipped.status)
        assertEquals(emptyList<String>(), skipped.selectedIds)
        assertNull(skipped.custom)
        d = UserQuestionDrafting.toggleDelegate(LAYOUT, d)
        assertEquals(UserQuestionAnswerStatus.DELEGATED, UserQuestionDrafting.toAnswer(LAYOUT, d)?.status)
        d = UserQuestionDrafting.toggleDelegate(LAYOUT, d)
        assertEquals(UserQuestionChoice.UNSET, d.choice)
        d = UserQuestionDrafting.toggleDelegate(LAYOUT, d)
        d = UserQuestionDrafting.toggleOption(LAYOUT, d, "table")
        assertEquals(UserQuestionChoice.ANSWERED, d.choice)
        assertEquals(setOf("table"), d.selectedIds)
        d = UserQuestionDrafting.toggleSkip(LAYOUT, d)
        d = UserQuestionDrafting.setCustom(LAYOUT, d, "改为我自己写")
        assertEquals(UserQuestionAnswerStatus.ANSWERED, UserQuestionDrafting.toAnswer(LAYOUT, d)?.status)
        assertEquals("改为我自己写", d.custom)
        assertEquals(emptySet<String>(), d.selectedIds)
        val pure = UserQuestionDrafting.toggleDelegate(AUDIENCE, UserQuestionDrafting.initial())
        assertTrue(UserQuestionDrafting.isValid(AUDIENCE, pure))
        assertEquals(UserQuestionAnswerStatus.DELEGATED, UserQuestionDrafting.toAnswer(AUDIENCE, pure)?.status)
    }

    @Test
    fun normalization_discards_foreign_ids_and_group_submit_requires_every_question() {
        val staleWithCustom = draft(UserQuestionChoice.ANSWERED, linkedSetOf("foreign", "table", "cards"), "old")
        val fixedWithCustom = UserQuestionDrafting.normalized(LAYOUT, staleWithCustom)
        assertEquals(UserQuestionChoice.ANSWERED, fixedWithCustom.choice)
        // 单选绝不能同时保留选项与自填文字；已有自填是最近的有效编辑，因此让文字胜出。
        assertEquals(emptySet<String>(), fixedWithCustom.selectedIds)
        assertEquals("old", fixedWithCustom.custom)
        val staleMany = draft(UserQuestionChoice.ANSWERED, linkedSetOf("foreign", "table", "cards"))
        val fixed = UserQuestionDrafting.normalized(LAYOUT, staleMany)
        assertEquals(setOf("cards"), fixed.selectedIds)
        assertEquals("", fixed.custom)
        assertEquals(emptySet<String>(), UserQuestionDrafting.normalized(AUDIENCE, draft(UserQuestionChoice.ANSWERED, setOf("pdf"))).selectedIds)
        val multi = UserQuestionDrafting.normalized(FORMATS, draft(UserQuestionChoice.ANSWERED, setOf("foreign", "pdf")))
        assertEquals(setOf("pdf"), multi.selectedIds)
        val three = mapOf(
            "layout" to UserQuestionDrafting.toggleOption(LAYOUT, UserQuestionDrafting.initial(), "cards"),
            "formats" to UserQuestionDrafting.toggleOption(FORMATS, UserQuestionDrafting.initial(), "csv"),
            "audience" to UserQuestionDrafting.toggleSkip(AUDIENCE, UserQuestionDrafting.initial()),
        )
        assertEquals(3, UserQuestionDrafting.completedCount(ALL, three))
        assertNull(UserQuestionDrafting.toAnswers(ALL, three))
        val four = three + ("title" to UserQuestionDrafting.toggleDelegate(TITLE, UserQuestionDrafting.initial()))
        assertEquals(4, UserQuestionDrafting.completedCount(ALL, four))
        val answers = requireNotNull(UserQuestionDrafting.toAnswers(ALL, four))
        assertEquals(listOf("layout", "formats", "audience", "title"), answers.map { it.id })
        assertEquals(UserQuestionAnswerStatus.SKIPPED, answers[2].status)
        assertEquals(UserQuestionAnswerStatus.DELEGATED, answers[3].status)
    }

    @Test
    fun draft_store_is_isolated_by_machine_conversation_request_and_keeps_expiry_latch() {
        val store = RemoteQuestionDraftStore()
        val first = mapOf("layout" to draft(UserQuestionChoice.ANSWERED, setOf("cards")))
        store.saveDraft("m1", "c1", "r1", -3, first)
        assertEquals(0, store.load("m1", "c1", "r1")?.page)
        assertEquals(first, store.load("m1", "c1", "r1")?.drafts)
        assertNull(store.load("m1", "c1", "r2"))
        assertNull(store.load("m2", "c1", "r1"))
        assertNull(store.load("m1", "c2", "r1"))
        store.saveDraft("m1", "c1", "r2", 0, emptyMap())
        store.saveDraft("m1", "c2", "rx", 0, emptyMap())
        store.saveDraft("m2", "c1", "rx", 0, emptyMap())
        store.retain("m1", "c1", "r1")
        assertNull(store.load("m1", "c1", "r2"))
        assertEquals(first, store.load("m1", "c1", "r1")?.drafts)
        assertEquals(0, store.load("m1", "c2", "rx")?.page)
        assertEquals(0, store.load("m2", "c1", "rx")?.page)
        store.markExpired("m1", "c1", "r1")
        assertTrue(store.isExpired("m1", "c1", "r1"))
        store.saveDraft("m1", "c1", "r1", 1, first)
        assertTrue(store.isExpired("m1", "c1", "r1"))
        assertEquals(1, store.load("m1", "c1", "r1")?.page)
        store.retain("m1", "c1", null)
        assertNull(store.load("m1", "c1", "r1"))
        assertFalse(store.isExpired("m1", "c1", "r1"))
        assertNotNull(store.load("m1", "c2", "rx"))
        store.clearRequest("m1", "c2", "rx")
        assertNull(store.load("m1", "c2", "rx"))
    }
}
