package com.molagpt.app.feature.chat

import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.ServerToolApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 内存中的演示文稿摘要缓存。
 * 仅在服务端确认保存/刷新或官方聊天流产出新版本时写入；切换账户或退出登录时整体清空。
 */
class SlidesSummaryStore {
    private val _summaries = MutableStateFlow<Map<String, SlidesPresentationSummary>>(emptyMap())
    val summaries: StateFlow<Map<String, SlidesPresentationSummary>> = _summaries.asStateFlow()

    operator fun get(id: String): SlidesPresentationSummary? = _summaries.value[id]

    fun publish(incoming: SlidesPresentationSummary) {
        if (!ServerToolApi.isPresentationId(incoming.id)) return
        _summaries.update { current ->
            val existing = current[incoming.id]
            val merged = existing?.mergeWith(incoming) ?: incoming
            if (merged == existing) current else current + (incoming.id to merged)
        }
    }

    fun clear() {
        _summaries.value = emptyMap()
    }
}
