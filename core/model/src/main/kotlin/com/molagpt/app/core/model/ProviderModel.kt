package com.molagpt.app.core.model

import kotlinx.serialization.Serializable

/**
 * 一个可选模型。来源：`GET model_config_public.php` 的服务端驱动注册表。
 * [id] 使用 modelName，也就是最终发送到请求体的 `model` 值。
 */
@Serializable
data class ProviderModel(
    /** 模型标识：请求体 model 字段，例如 auto、deepseek-v4-flash。 */
    val id: String,
    /** 展示名：优先 tipText，其次 modelName。 */
    val displayName: String,
    /** 相对代理路径（如 "api/auth/chator.php"）。 */
    val apiUrl: String,
    val supportsVision: Boolean = false,
    val supportsThinking: Boolean = false,
    val supportsReasoningEffort: Boolean = false,
    val supportsToolCalling: Boolean = false,
    val supportsImageGeneration: Boolean = false,
    /** 图像模型支持参考图编辑，仅 image 用途 provider 的模型有意义。 */
    val supportsImageEdit: Boolean = false,
    /** 图像模型单独指定的接口；null 跟随服务设置。同一个中转站里不同模型可能走不同接口。 */
    val imageFormat: ByokImageFormat? = null,
    val supportsChat: Boolean = true,
    val group: String? = null,
    val description: String? = null,
    val providerId: String = ProviderIds.MOLAGPT,
    val providerName: String = "MolaGPT",
    val providerKind: ProviderKind = ProviderKind.MOLAGPT,
    /** 推理参数配置（仅 BYOK 聊天模型有意义）。null 表示未配置，按模型 ID/host 启发式处理。 */
    val thinkingConfig: ThinkingConfig? = null,
    /** BYOK: 覆盖该模型请求体顶层字段（type: string|number|boolean|json）。 */
    val customBody: List<CustomBodyParam> = emptyList(),
    /**
     * BYOK: 上下文窗口（token）。用户填写或服务商 `/models` 声明的值；null 时由
     * [ModelContextWindows] 按模型 ID 推断。决定何时自动压缩上下文。
     */
    val contextWindow: Int? = null,
    /**
     * MolaGPT 点数额度/风控暂时挡住了这个模型。模型仍留在列表里置灰不可选（与 Web 一致），
     * 不从列表移除：点数是全站共享的，耗尽时所有计费模型都会被挡，按可用性硬过滤
     * 会把整个模型选择器清空。BYOK 模型恒为 false。
     */
    val quotaBlocked: Boolean = false,
    /** [quotaBlocked] 时展示给用户的原因，直接用服务端 `status.php` 的 message。 */
    val quotaMessage: String? = null,
    /**
     * 服务端关了游客聊天、当前又没登录：模型置灰，点发送直接去登录，
     * 不让消息先落库再吃一个 403。
     */
    val loginRequired: Boolean = false,
    /** 点数档位符号：`""`=免费，`"$"`..`"$$$$"`，null=未定价或不适用（BYOK）。 */
    val creditSymbol: String? = null,
    /** 峰谷计价模型当前所处时段：`peak` / `off_peak`；平价模型为 null。档位已是当前时段的。 */
    val pricingPeriod: String? = null,
    val pricing: ModelPricing? = null,
    /** MolaGPT 模型配置中的键，用于匹配 PPT 等账号功能的配置。 */
    val molaGptModelKey: String = id,
) {
    /** 「峰时」/「谷时」，平价模型为 null。 */
    val pricingPeriodLabel: String?
        get() = when (pricingPeriod) {
            "peak" -> "峰时"
            "off_peak" -> "谷时"
            else -> null
        }
}

/** 用户自定义请求体覆写项。[type] ∈ string|number|boolean|json，决定 [value] 如何解析成 JSON 值。 */
@Serializable
data class CustomBodyParam(val key: String = "", val type: String = "string", val value: String = "")

/**
 * 图像生成参数（OpenRouter /v1/chat/completions 出图）。
 * 纯 API 入参——由图像工作台（本地记住）或对话工具设置组装后传给网络层，不挂在模型上。
 * - [imageSize]: OpenRouter image_config.image_size，0.5K/1K/2K/4K。
 * - [aspectRatio]: image_config.aspect_ratio，1:1/16:9/9:16/4:3/3:4 等。
 * - [reasoning]: 是否启用推理（仅 GPT-5 Image / Gemini 3 Image 系列生效）。
 * - [reasoningEffort]: reasoning.effort，low/medium/high/xhigh/max。
 */
@Serializable
data class ImageGenerationConfig(
    val imageSize: String = "1K",
    val aspectRatio: String = "1:1",
    val reasoning: Boolean = false,
    val reasoningEffort: String = "medium",
) {
    companion object {
        val IMAGE_SIZES = listOf("0.5K", "1K", "2K", "4K")
        val ASPECT_RATIOS = listOf("1:1", "16:9", "9:16", "4:3", "3:4")
        val REASONING_EFFORTS = listOf("low", "medium", "high", "xhigh", "max")
    }
}

@Serializable
enum class ProviderKind {
    MOLAGPT,
    BYOK,
}

object ProviderIds {
    const val MOLAGPT = "molagpt"

    /**
     * 画图任务在会话表里的占位来源。任务借会话行进侧边栏（标题、置顶、排序、搜索都复用），
     * 但没有消息，不走聊天、同步、记忆和回溯；打开时改道画图工作台。
     */
    const val IMAGE_WORKBENCH = "image-workbench"
}
