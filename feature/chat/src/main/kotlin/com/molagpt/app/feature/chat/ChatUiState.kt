package com.molagpt.app.feature.chat

import androidx.compose.runtime.Immutable
import com.molagpt.app.core.model.ChatMessage
import com.molagpt.app.core.model.ContextCompactionMark
import com.molagpt.app.core.model.EnabledTools
import com.molagpt.app.core.model.FileInfo
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ProviderModel

/**
 * 聊天页 UI 状态。`@Immutable` 让 Compose 把它当稳定输入，配合 LazyColumn 稳定 key，
 * 一个 token 到来时只重组发生变化的 message/fragment，而非整屏。
 *
 * [messages] 已是「历史 + 内存中 in-flight 助手消息」合并后的完整列表（由 VM 维护）。
 * [selectedModel] 由 VM 据 [selectedModelId] 派生，Composer 据其 supportsThinking/supportsReasoningEffort
 * 决定是否显示「推理」开关与「推理强度」。
 */
@Immutable
data class ChatUiState(
    val sessionId: String,
    val title: String = "新对话",
    val spend: com.molagpt.app.core.storage.ConversationSpend = com.molagpt.app.core.storage.ConversationSpend(),
    val messages: List<ChatMessage> = emptyList(),
    /** 上下文压缩记录，显示在各自发生的时间点。 */
    val compactions: List<ContextCompactionMark> = emptyList(),
    /** 正在进行的压缩（仅 BYOK）。 */
    val compacting: com.molagpt.app.core.model.ContextCompactionProgress? = null,
    /** 本对话生成摘要的花费（美元）。 */
    val compactionCostUsd: Double = 0.0,
    val models: List<ProviderModel> = emptyList(),
    /** 全量模型按阵营分组（MolaGPT 一组；每个 BYOK provider 一组），供选择器分组展示与跨阵营切换。 */
    val modelGroups: List<ModelGroup> = emptyList(),
    val selectedModelId: String? = null,
    val selectedModel: ProviderModel? = null,
    val providerKind: ProviderKind = ProviderKind.MOLAGPT,
    val hasMolaGptModels: Boolean = false,
    val hasByokModels: Boolean = false,
    /** 官方配置是否至少成功加载过一次；与“当前账户过滤后列表非空”不是一回事。 */
    val isMolaModelConfigLoaded: Boolean = false,
    val isModelRefreshing: Boolean = false,
    val isStreaming: Boolean = false,
    val activeRunId: String? = null,
    val recoveryStatus: String? = null,
    val inputEnabled: Boolean = true,
    val enabledTools: EnabledTools = EnabledTools(),
    val useThinking: Boolean = false,
    val reasoningEffort: String = "medium",
    /** 当前会话所属 BYOK 提供商 baseUrl（供推理弹层判断聚合网关/预算折算）；MolaGPT 会话为空串。 */
    val providerBaseUrl: String = "",
    /** 推理开关与实际结果对不上时的自校正提示。 */
    val reasoningMismatchHint: ReasoningMismatchHint? = null,
    val pendingAttachments: List<FileInfo> = emptyList(),
    /** 正在编辑的用户消息；非空时 Composer 进入编辑态，发送会截断该条及之后消息后重发。 */
    val editingMessage: EditingUserMessage? = null,
    val error: String? = null,
    val authExpired: Boolean = false,
    val isLoadingHistory: Boolean = false,
    val needsCloudBody: Boolean = false,
)

/** Composer 编辑用户消息的会话态；[revision] 变化时输入框重新预填 [text]。 */
@Immutable
data class EditingUserMessage(
    val messageId: String,
    val createdAt: Long,
    val text: String,
    val revision: Long,
)

/**
 * 运行时自校正：界面上的推理状态与实际发生的事对不上。
 *
 * 两个方向都要盯——只盯「开了却没推理」会漏掉更难发现的反向情况，
 * 而反向那条不依赖任何预先知道的服务商方言，对没见过的服务商同样有效。
 */
@Immutable
data class ReasoningMismatchHint(
    val kind: Kind,
    /** 当前配置是否为低置信（仅按模型名推测）。 */
    val lowConfidence: Boolean = false,
    /** 是否允许「关闭推理」——关不掉的模型隐藏该操作。 */
    val canTurnOff: Boolean = true,
) {
    enum class Kind {
        /** 开了推理，回复里没有思考内容。 */
        MISSING,

        /** 关了推理，回复里仍有思考内容：禁用参数没被接受，或该模型本就关不掉。 */
        NOT_DISABLED,
    }
}

/**
 * 模型选择器分组：MolaGPT 账户为一组，每个 BYOK 提供商各自一组。
 * [providerId] 在 MolaGPT 组为 null。
 */
@Immutable
data class ModelGroup(
    val kind: ProviderKind,
    val providerId: String?,
    val title: String,
    val models: List<ProviderModel>,
)
