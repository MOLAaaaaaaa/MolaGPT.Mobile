package com.molagpt.app.core.model

/**
 * 解析后的流式事件。**SSE 原始数据绝不直接进 Compose**——网络层把字节流解析成
 * 一连串 StreamEvent 对外暴露（见 :core:network 的 StreamParser）。
 * 单个事件通常只携带其中一种信息。
 */
sealed interface StreamEvent {
    /** 增量正文 / 增量思考（OpenAI 兼容 delta.content / reasoning_content）。 */
    data class Delta(val text: String? = null, val thinking: String? = null) : StreamEvent

    /** 联网搜索状态/搜索词。 */
    data class Pending(val label: String, val detail: String? = null, val routes: Boolean = false, val recovery: Boolean = false) : StreamEvent

    /**
     * 引用来源。[query] 是这批来源搜的词，只有 BYOK 端给得出——自家后端的 `molagpt_sources`
     * 不带搜索词，那条路上搜索词走 [Pending]。
     */
    data class Sources(val refs: List<SourceReference>, val query: String? = null) : StreamEvent

    /** 工具调用（运行中/成功/失败）。 */
    data class Tool(
        val id: String,
        val name: String,
        val status: ToolStatus,
        val label: String? = null,
        val argsJson: String? = null,
        val resultPreview: String? = null,
        val provider: String? = null,
        val agentId: String? = null,
        val serverTool: ServerToolInfo? = null,
    ) : StreamEvent

    data class Subagents(val frame: kotlinx.serialization.json.JsonObject) : StreamEvent

    /** 图片产物。 */
    data class Image(val url: String, val prompt: String? = null) : StreamEvent

    /** 当前可见助手回复背后的协议级历史，供下一轮原样回放。 */
    data class WireHistory(
        val json: String,
        val metadataKey: String = ChatMessageMetadataKeys.OPENAI_WIRE_HISTORY,
    ) : StreamEvent

    /** 当前请求或工具多轮的累计用量，不结束正文流。 */
    data class UsageUpdate(val usage: Usage) : StreamEvent

    /** 协议 v2：聊天请求已完成路由并正式发出（区分 Auto 路由期间停止与已建流停止）。 */
    data object Dispatched : StreamEvent

    /** 协议 v2：服务端已确认的日志字节游标，作为显式停止时的 stop_cursor。 */
    data class Cursor(val cursor: Long) : StreamEvent

    /** 协议 v2：服务端权威终态帧（含被接受的 stop_cursor）。 */
    data class RunEnded(val status: String, val reason: String = "", val stopCursor: Long? = null) : StreamEvent

    /** 正常结束。 */
    data class Finish(val reason: String? = null, val usage: Usage? = null) : StreamEvent

    /** 流内错误。 */
    data class Failed(
        val message: String,
        val type: String? = null,
        val action: String? = null,
        val retryAfter: Int? = null,
        val requestError: kotlinx.serialization.json.JsonObject? = null,
        val rawDetails: String? = null,
    ) : StreamEvent
}
