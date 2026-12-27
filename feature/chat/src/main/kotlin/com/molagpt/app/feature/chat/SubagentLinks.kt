package com.molagpt.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/** 对话中的派发摘要和侧栏共用同一批子代理状态。 */
class SubagentLinks(
    val available: Set<String>,
    val inlineRow: @Composable (List<String>) -> Unit,
    val open: (String) -> Unit,
)

val LocalSubagentLinks = compositionLocalOf<SubagentLinks?> { null }
