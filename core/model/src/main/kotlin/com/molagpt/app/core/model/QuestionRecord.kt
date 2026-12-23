package com.molagpt.app.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 一组提问与回答的只读记录，问题和回答都按原文显示。
 *
 * Chat 从可读的 Markdown 列表提取，远程 Work 从工具结果读取。
 */
@Serializable
data class QuestionRecord(val source: String, val items: List<Item>) {
    @Serializable
    data class Item(val question: String, val answer: String)

    val timedOut: Boolean get() = source == "timeout"

    fun toJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** 远程 Work 的结构化工具结果。 */
        fun parse(text: String): QuestionRecord? = try {
            json.decodeFromString<QuestionRecord>(text)
        } catch (_: SerializationException) {
            null
        }
    }
}
