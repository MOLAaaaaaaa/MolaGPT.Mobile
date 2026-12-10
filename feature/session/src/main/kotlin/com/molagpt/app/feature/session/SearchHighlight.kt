package com.molagpt.app.feature.session

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import com.molagpt.app.core.render.rememberSearchHighlighted
import com.molagpt.app.core.render.searchMatchRanges

internal fun matchRanges(text: String, query: String, limit: Int = 8): List<IntRange> =
    searchMatchRanges(text, query, limit)

/**
 * 正文片段规整。rawText 带换行，而片段行是 maxLines = 1 —— 不折叠的话遇到 \n 会直接断行留下大片空白。
 */
internal fun normalizeSnippet(raw: String): String = raw.replace(WHITESPACE_RUN, " ").trim()

private val WHITESPACE_RUN = Regex("\\s+")

/** 命中处套主题色 + 加粗；复用 [rememberSearchHighlighted]。 */
@Composable
internal fun rememberHighlighted(text: String, query: String): AnnotatedString =
    rememberSearchHighlighted(text, query)
