package com.molagpt.app.core.model

/**
 * 演示文稿在聊天列表中的展示摘要。
 * 仅由工具结果或服务端确认保存/刷新后的回传更新，滚动历史时不逐卡请求云端。
 */
data class SlidesPresentationSummary(
    val id: String,
    val title: String? = null,
    val slideCount: Int? = null,
    val revision: Int? = null,
    val conversationId: String? = null,
) {
    fun mergeWith(incoming: SlidesPresentationSummary): SlidesPresentationSummary {
        require(id == incoming.id)
        val preferIncoming = incoming.revision == null || revision == null || incoming.revision >= revision
        val nextRevision = when {
            incoming.revision != null && (revision == null || incoming.revision >= revision) -> incoming.revision
            else -> revision
        }
        val nextTitle = if (preferIncoming && !incoming.title.isNullOrBlank()) {
            incoming.title.trim()
        } else {
            title?.takeIf { it.isNotBlank() } ?: incoming.title?.trim()?.takeIf { it.isNotBlank() }
        }
        val nextSlideCount = if (preferIncoming && (incoming.slideCount ?: 0) > 0) {
            incoming.slideCount
        } else {
            slideCount?.takeIf { it > 0 } ?: incoming.slideCount?.takeIf { it > 0 }
        }
        val nextConversationId = if (preferIncoming && !incoming.conversationId.isNullOrBlank()) {
            incoming.conversationId
        } else {
            conversationId ?: incoming.conversationId
        }
        return SlidesPresentationSummary(
            id = id,
            title = nextTitle,
            slideCount = nextSlideCount,
            revision = nextRevision,
            conversationId = nextConversationId,
        )
    }

    companion object {
        private val pageCountPattern = Regex("""^(\d+)\s*页$""")

        /**
         * 解析服务端 `slides_create` / `slides_edit` 工具的 `metadata` 文本，
         * 常见格式为 `"文稿标题 · 8 页"`、`"8 页"` 或纯标题。
         */
        fun parseToolMetadata(metadata: String?): Pair<String?, Int?> {
            val trimmed = metadata?.trim().orEmpty()
            if (trimmed.isEmpty()) return null to null
            val sep = trimmed.lastIndexOf(" · ")
            if (sep > 0) {
                val tail = trimmed.substring(sep + 3).trim()
                val count = pageCountPattern.matchEntire(tail)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
                if (count != null) {
                    val head = trimmed.substring(0, sep).trim().takeIf { it.isNotEmpty() }
                    return head to count
                }
            }
            val onlyCount = pageCountPattern.matchEntire(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
            if (onlyCount != null) return null to onlyCount
            return trimmed to null
        }
    }
}
