package com.molagpt.app.core.network

import com.molagpt.app.core.model.ByokImageFormat
import com.molagpt.app.core.model.ByokProvider
import com.molagpt.app.core.model.ByokProviderType
import com.molagpt.app.core.model.ByokPurpose
import com.molagpt.app.core.model.ProviderKind
import com.molagpt.app.core.model.ReasoningCapability
import com.molagpt.app.core.model.ThinkingConfig
import com.molagpt.app.core.model.ThinkingDetectSource
import com.molagpt.app.core.model.ThinkingKinds
import com.molagpt.app.core.model.ThinkingParamKind
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.ModelCapabilityCatalog
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import java.net.URLEncoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class ByokModelApi(private val http: MolaHttp, private val modelsDevCatalog: ModelsDevCatalog? = null) {
    suspend fun fetchModels(provider: ByokProvider): List<ProviderModel> {
        if (provider.purpose == ByokPurpose.IMAGE && provider.isOpenRouter) {
            val images = parseImageModels(
                fetchModelsRoot(provider, provider.endpoint("v1/images/models")), provider, ByokImageFormat.OPENAI_IMAGES,
            ).associateBy { it.id }
            val chatRoot = fetchModelsRoot(provider, provider.endpoint("v1/models?output_modalities=image"))
            val chat = parseImageModels(chatRoot, provider, ByokImageFormat.OPENAI_CHAT_IMAGE).associateBy { it.id }
            // 通用目录也列出纯图像模型；只有同时输出文字的多模态模型才真正两种接口都能用。
            val multimodal = (chatRoot["data"] as? JsonArray).orEmpty().mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val outputs = ((obj["architecture"] as? JsonObject)?.get("output_modalities") as? JsonArray)
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { "text" in outputs }
            }.toSet()
            // openrouter/auto 等是路由器，不是图像模型。
            return (images.keys + chat.keys.filterNot { it.startsWith("openrouter/") }).sorted().map { id ->
                val image = images[id]
                val viaChat = chat[id]
                when {
                    image == null -> viaChat!!.withImageFormat(provider, ByokImageFormat.OPENAI_CHAT_IMAGE)
                    // 两种接口都能用的模型跟随服务默认，不替用户换接口。
                    viaChat != null && id in multimodal -> image.withImageFormat(provider, provider.imageFormat)
                        .copy(supportsImageEdit = image.supportsImageEdit || viaChat.supportsImageEdit)
                    else -> image.withImageFormat(provider, ByokImageFormat.OPENAI_IMAGES)
                }
            }
        }
        val root = fetchModelsRoot(provider, provider.modelsEndpoint())
        val catalog = modelsDevCatalog?.capabilities(provider) ?: ModelsDevCapabilities.EMPTY
        return parseByokModels(root, provider, catalog)
    }

    /** 与服务默认一致时记为跟随服务（null）。 */
    private fun ProviderModel.withImageFormat(provider: ByokProvider, format: ByokImageFormat): ProviderModel = copy(
        imageFormat = format.takeIf { it != provider.imageFormat },
        apiUrl = if (format == ByokImageFormat.OPENAI_CHAT_IMAGE) provider.chatPath else "v1/images",
    )

    private suspend fun fetchModelsRoot(provider: ByokProvider, url: String): JsonObject {
        if (provider.host == null) {
            throw MolaApiException(0, "服务地址无效：${provider.baseUrl}")
        }
        val resp = http.client.get(url) {
            provider.applyAuthHeaders { name, value -> header(name, value) }
        }
        val raw = resp.bodyAsText()
        val text = raw.trimStart('﻿')
        if (!resp.status.isSuccess()) {
            throw MolaApiException(
                resp.status.value,
                serverResponseError("模型列表获取失败", resp.status.value, raw),
            )
        }
        val root = runCatching { http.json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw MolaApiException(
                resp.status.value,
                serverResponseError("模型列表响应格式无效", resp.status.value, raw),
            )
        if (root["error"] != null) {
            throw MolaApiException(
                resp.status.value,
                serverResponseError("模型列表获取失败", resp.status.value, raw),
            )
        }
        return root
    }

    /**
     * 按 purpose 分流解析：image 用途只取图像模型，chat 用途只取聊天模型。
     * 与桌面端模型列表的 purpose 分流语义保持一致。
     */
    internal fun parseByokModels(
        root: JsonObject, provider: ByokProvider, catalog: ModelsDevCapabilities = ModelsDevCapabilities.EMPTY,
    ): List<ProviderModel> {
        if (provider.purpose == ByokPurpose.IMAGE) return parseImageModels(root, provider)
        val models = when (provider.type) {
            ByokProviderType.OPENAI_COMPAT, ByokProviderType.OPENAI_RESPONSE -> parseOpenAiModels(root, provider, catalog)
            ByokProviderType.ANTHROPIC -> parseAnthropicModels(root, provider)
            ByokProviderType.GEMINI -> parseGeminiModels(root, provider)
        }
        if (catalog === ModelsDevCapabilities.EMPTY) return models
        val items = ((root["models"] ?: root["data"]) as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>().mapNotNull { item ->
                val idNode = if (provider.type == ByokProviderType.GEMINI) item["name"] ?: item["id"] else item["id"]
                (idNode as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                    ?.removePrefix("models/")?.let { it to item }
            }.toMap()
        return models.mapNotNull { model ->
            val item = items[model.id] ?: return@mapNotNull model
            if (provider.type == ByokProviderType.GEMINI && catalog.isChat(model.id) == false) null
            else catalog.apply(model, item, provider)
        }
    }

    /**
     * MolaGPT API 账户目录直接给出名称、上下文窗口与视觉/推理能力，不必再按模型 ID 猜；
     * 推理参数的方言仍交给 [ByokProvider.thinkingConfigFor] 按 ID 识别。
     */
    fun molaApiModels(provider: ByokProvider, catalog: List<MolaApiModel>): List<ProviderModel> = catalog.map { model ->
        val thinking = if (model.reasoning) provider.thinkingConfigFor(model.id, declared = null, legacySupportsThinking = true)
        else ThinkingKinds.NONE_CONFIG.copy(detectSource = ThinkingDetectSource.CAPABILITY)
        ProviderModel(
            id = model.id,
            displayName = model.name,
            apiUrl = provider.chatPath,
            supportsVision = model.vision,
            supportsThinking = thinking != null && thinking.kind != ThinkingParamKind.NONE,
            supportsReasoningEffort = thinking?.let { ThinkingKinds.resolveEffortLevels(it, provider.baseUrl).isNotEmpty() } == true,
            supportsToolCalling = true,
            supportsChat = true,
            providerId = provider.id,
            providerName = provider.name,
            providerKind = ProviderKind.BYOK,
            thinkingConfig = thinking,
            contextWindow = model.contextWindow,
        )
    }

    private fun parseOpenAiModels(root: JsonObject, provider: ByokProvider, catalog: ModelsDevCapabilities): List<ProviderModel> {
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            // chat 用途：优先采用模型列表声明的输入/输出类型。
            val supportedParams = parseSupportedParameters(obj)
            val architecture = obj["architecture"] as? JsonObject
            val inputModalities = architecture?.get("input_modalities") as? JsonArray
            val outputModalities = architecture?.get("output_modalities") as? JsonArray
            val chat = if (inputModalities != null && outputModalities != null)
                inputModalities.any { it.jsonPrimitive.contentOrNull == "text" } &&
                    outputModalities.any { it.jsonPrimitive.contentOrNull == "text" }
            else catalog.isChat(id) ?: looksLikeByokChatModel(id)
            if (!chat) return@mapNotNull null
            val thinkingConfig = thinkingConfigFor(provider, id, supportedParams, parseReasoningCapability(obj))
            val isThinking = thinkingConfig != null && thinkingConfig.kind != ThinkingParamKind.NONE
            ProviderModel(
                id = id,
                displayName = beautifyModelName(id),
                apiUrl = provider.chatPath,
                supportsVision = inputModalities?.any { it.jsonPrimitive.contentOrNull in setOf("image", "vision") }
                    ?: looksLikeByokVisionModel(id),
                supportsThinking = isThinking,
                supportsReasoningEffort = thinkingConfig?.let { ThinkingKinds.resolveEffortLevels(it, provider.baseUrl).isNotEmpty() } == true,
                supportsToolCalling = supportedParams?.any { it.equals("tools", true) || it.equals("tool_choice", true) }
                    ?: looksLikeByokToolModel(id),
                supportsImageGeneration = false,
                supportsChat = true,
                providerId = provider.id,
                providerName = provider.name,
                providerKind = ProviderKind.BYOK,
                thinkingConfig = thinkingConfig,
                pricing = com.molagpt.app.core.model.readEndpointPricing(obj),
                contextWindow = parseContextWindow(obj),
            )
        }.sortedWith(compareByDescending<ProviderModel> { it.supportsToolCalling }.thenBy { it.id })
    }

    /**
     * 服务商声明的上下文窗口。各家字段名不同：OpenRouter/Together 用 `context_length`
     * （OpenRouter 另有 `top_provider.context_length`），Groq 用 `context_window`，
     * vLLM 用 `max_model_len`，Anthropic 用 `max_input_tokens`，Gemini 用 `inputTokenLimit`。
     * 没有声明返回 null，交给模型 ID 推断。
     */
    private fun parseContextWindow(obj: JsonObject): Int? {
        fun intOf(node: JsonObject?, key: String): Int? =
            (node?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?.toDoubleOrNull()
                ?.toInt()
                ?.takeIf { it > 0 }
        val keys = listOf("context_length", "context_window", "max_context_length", "max_model_len", "max_input_tokens", "inputTokenLimit")
        keys.forEach { key -> intOf(obj, key)?.let { return it } }
        return intOf(obj["top_provider"] as? JsonObject, "context_length")
    }

    /** OpenRouter 对话目录用数组，图像目录用参数名到能力定义的对象；无字段时返回 null。 */
    private fun parseSupportedParameters(obj: JsonObject): Set<String>? = when (val params = obj["supported_parameters"]) {
        is JsonObject -> params.keys
        is JsonArray -> params.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.toSet()
        else -> null
    }

    /**
     * 解析模型对象上的 `reasoning` 能力声明（OpenRouter）：
     * `{ mandatory, default_enabled, supported_efforts, default_effort }`。
     * 非推理模型与动态路由模型不带该字段，返回 null 表示「未公布」，交给名称推断。
     */
    private fun parseReasoningCapability(obj: JsonObject): ReasoningCapability? {
        val node = obj["reasoning"] as? JsonObject ?: return null
        val efforts = (node["supported_efforts"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        return ReasoningCapability(
            mandatory = node["mandatory"]?.jsonPrimitive?.booleanOrNull == true,
            supportedEfforts = efforts,
            defaultEffort = node["default_effort"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private fun parseAnthropicModels(root: JsonObject, provider: ByokProvider): List<ProviderModel> {
        val data = root["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val thinkingConfig = thinkingConfigFor(provider, id)
            val isThinking = thinkingConfig != null && thinkingConfig.kind != ThinkingParamKind.NONE
            ProviderModel(
                id = id,
                displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull ?: beautifyModelName(id),
                apiUrl = provider.chatPath,
                supportsVision = looksLikeByokVisionModel(id),
                supportsThinking = isThinking,
                supportsReasoningEffort = thinkingConfig?.let { ThinkingKinds.resolveEffortLevels(it, provider.baseUrl).isNotEmpty() } == true,
                supportsToolCalling = true,
                supportsImageGeneration = false,
                supportsChat = true,
                providerId = provider.id,
                providerName = provider.name,
                providerKind = ProviderKind.BYOK,
                thinkingConfig = thinkingConfig,
                pricing = com.molagpt.app.core.model.readEndpointPricing(obj),
                contextWindow = parseContextWindow(obj),
            )
        }
    }

    private fun parseGeminiModels(root: JsonObject, provider: ByokProvider): List<ProviderModel> {
        val data = (root["models"] as? JsonArray) ?: (root["data"] as? JsonArray) ?: return emptyList()
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val rawName = obj["name"]?.jsonPrimitive?.contentOrNull
                ?: obj["id"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val id = rawName.removePrefix("models/")
            val methods = obj["supportedGenerationMethods"]
                ?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            val supportsGenerateContent = methods.isEmpty() ||
                methods.any { it.equals("generateContent", ignoreCase = true) || it.equals("streamGenerateContent", ignoreCase = true) }
            val isImagen = id.contains("imagen", ignoreCase = true)
            // chat 用途：跳过 imagen 与不支持 generateContent 的模型。
            if (isImagen || !supportsGenerateContent) return@mapNotNull null
            val thinkingConfig = thinkingConfigFor(provider, id)
            val isThinking = thinkingConfig != null && thinkingConfig.kind != ThinkingParamKind.NONE
            ProviderModel(
                id = id,
                displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull ?: beautifyModelName(id),
                apiUrl = provider.chatPath,
                supportsVision = looksLikeByokVisionModel(id),
                supportsThinking = isThinking,
                supportsReasoningEffort = thinkingConfig?.let { ThinkingKinds.resolveEffortLevels(it, provider.baseUrl).isNotEmpty() } == true,
                supportsToolCalling = true,
                supportsImageGeneration = false,
                supportsChat = true,
                providerId = provider.id,
                providerName = provider.name,
                providerKind = ProviderKind.BYOK,
                thinkingConfig = thinkingConfig,
                pricing = com.molagpt.app.core.model.readEndpointPricing(obj),
                contextWindow = parseContextWindow(obj),
            )
        }
    }

    /**
     * image 用途：仅保留图像模型，并按名称标记 supportsImageEdit。
     * 中转站（New API 等）会在每个模型上声明 supported_endpoint_types，
     * 其中 image-generation 表示该模型走 /images/generations。
     */
    private fun parseImageModels(
        root: JsonObject,
        provider: ByokProvider,
        catalogFormat: ByokImageFormat? = null,
    ): List<ProviderModel> {
        val data = (root["data"] as? JsonArray)
            ?: (root["models"] as? JsonArray)
            ?: return emptyList()
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val rawName = obj["id"]?.jsonPrimitive?.contentOrNull
                ?: obj["name"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val id = rawName.removePrefix("models/")
            if (provider.type == ByokProviderType.GEMINI && id.startsWith("imagen-", ignoreCase = true)) return@mapNotNull null
            val endpointTypes = (obj["supported_endpoint_types"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            val declaredImagesApi = "image-generation" in endpointTypes
            if (id.isBlank() || !(catalogFormat != null || declaredImagesApi || looksLikeByokImageModel(id))) return@mapNotNull null
            val imageFormat = catalogFormat ?: inferByokImageFormat(provider, id, declaredImagesApi)
            val apiUrl = when {
                provider.type == ByokProviderType.GEMINI -> provider.imagePath
                (imageFormat ?: provider.imageFormat) == ByokImageFormat.OPENAI_CHAT_IMAGE -> provider.chatPath
                provider.isOpenRouter -> "v1/images"
                else -> provider.imagePath
            }
            val supportsEdit = when {
                catalogFormat == ByokImageFormat.OPENAI_IMAGES -> "input_references" in parseSupportedParameters(obj).orEmpty()
                else -> looksLikeByokImageEditModel(id)
            }
            ProviderModel(
                id = id,
                displayName = obj["displayName"]?.jsonPrimitive?.contentOrNull
                    ?: obj["display_name"]?.jsonPrimitive?.contentOrNull
                    ?: beautifyModelName(id),
                apiUrl = apiUrl,
                supportsVision = false,
                supportsThinking = false,
                supportsReasoningEffort = false,
                supportsToolCalling = false,
                supportsImageGeneration = true,
                supportsImageEdit = supportsEdit,
                imageFormat = imageFormat,
                supportsChat = false,
                providerId = provider.id,
                providerName = provider.name,
                providerKind = ProviderKind.BYOK,
            )
        }.sortedBy { it.id }
    }

    private fun beautifyModelName(id: String): String =
        id.substringAfterLast('/').replace('_', ' ')

    /**
     * 据模型 ID + provider（+ 可选能力表）推断推理配置。
     * 优先 [ThinkingKinds.autoConfigFor]（含 OpenRouter supported_parameters / K3 常开 / 网关折算）。
     * 无能力表且名字也不像推理模型时返回 null。
     */
    private fun thinkingConfigFor(
        provider: ByokProvider,
        id: String,
        supportedParams: Set<String>? = null,
        capability: ReasoningCapability? = null,
    ): ThinkingConfig? {
        // 有能力表：以能力表为准（即使名字不像推理模型）。
        if (supportedParams != null) {
            return ThinkingKinds.autoConfigFor(id, provider.baseUrl, supportedParams, capability)
                ?: ThinkingKinds.NONE_CONFIG.copy(detectSource = ThinkingDetectSource.CAPABILITY)
        }
        // 无能力表：复用 ByokProvider 单一推理能力解析规则（仅已知/精选推理模型返回配置）。
        return provider.thinkingConfigFor(id, declared = null)
            ?: ThinkingKinds.NONE_CONFIG.copy(detectSource = ThinkingDetectSource.HEURISTIC)
                .takeIf { ModelCapabilityCatalog.find(id)?.reasoning == false }
    }
}

internal fun looksLikeByokChatModel(id: String): Boolean {
    ModelCapabilityCatalog.find(id)?.let { return it.chat }
    val lower = id.lowercase()
    // 排除非聊天模型：embedding/moderation/tts/transcribe/whisper/audio/realtime/computer-use/
    // deep-research/live/veo/lyria，以及所有图像模型。
    if (listOf(
            "embedding", "moderation", "tts", "transcribe", "whisper", "audio", "realtime",
            "computer-use", "deep-research", "live", "veo", "lyria", "imagen",
        ).any { lower.contains(it) }
    ) {
        return false
    }
    if (looksLikeByokImageModel(id)) return false
    val leaf = lower.substringAfterLast('/')
    val chatPrefixes = listOf(
        "gpt-", "gpt5", "o1", "o3", "o4", "deepseek", "moonshot", "kimi", "qwen", "qwq",
        "gemini", "claude", "llama", "mistral", "mixtral", "grok", "glm", "yi-", "ernie",
    )
    return chatPrefixes.any { leaf.startsWith(it) } ||
        listOf("/gpt-", "/deepseek", "/moonshot", "/kimi", "/qwen", "/gemini", "/claude", "/llama", "/mistral", "/grok", "/glm").any {
            lower.contains(it)
        } ||
        lower.contains("chat") ||
        lower.contains("instruct")
}

/**
 * 图像生成模型启发式判定（覆盖 OpenRouter 全量图像输出清单 + 常见原生图像模型）。
 * 按家族列匹配，ID 含任一即判为图像模型：
 *  - OpenAI: gpt-image-*, gpt-5-image / gpt-5.4-image / gpt-5.1-image 等 gpt-N.N-image-*, dall-e-*
 *  - Google: imagen-*, gemini-*-flash-image, gemini-*-pro-image, gemini-3.1-*-image
 *  - Black Forest Labs: flux / flux.2-*（含 klein/max/pro/flex）
 *  - ByteDance: seedream-*
 *  - Microsoft: mai-image-*
 *  - Recraft: recraft-*
 *  - Stability: sdxl, stable-diffusion
 *  - Sourceful (OpenRouter): riverflow-*
 *  - Midjourney: midjourney-*
 *  - xAI: grok-imagine-* (Grok Imagine)
 *  - 通用兜底: *-image-generation, image generation 短语
 * 不用裸 `image` 子串——避免误伤视觉理解模型 / 带 image 的对话模型。
 */
internal fun looksLikeByokImageModel(id: String): Boolean {
    val lower = id.lowercase()
    val leaf = lower.substringAfterLast('/')
    // 中转站常把同家族的视频模型（grok-imagine-video 等）一起列出。
    if (lower.contains("video")) return false
    // OpenAI 图像：gpt-image-1 / gpt-5-image / gpt-5.4-image-2 / gpt-5.1-image-mini ...
    if (Regex("gpt-image").containsMatchIn(lower)) return true
    if (Regex("gpt-\\d+(?:\\.\\d+)?-image").containsMatchIn(lower)) return true
    if (lower.contains("dall-e") || lower.contains("dall·e")) return true
    // Google
    if (lower.contains("imagen")) return true
    if (Regex("gemini-.*-image").containsMatchIn(lower)) return true
    // Black Forest Labs flux（flux / flux.2-flex / flux.2-pro / flux-klein ...）
    if (Regex("flux[.0-9-]*").matches(leaf) || lower.contains("flux")) return true
    // ByteDance
    if (lower.contains("seedream")) return true
    // Microsoft
    if (Regex("mai-image").containsMatchIn(lower)) return true
    // Recraft / Stability / Sourceful / Midjourney / xAI Grok Imagine
    if (lower.contains("recraft") || lower.contains("sdxl") ||
        lower.contains("stable-diffusion") || lower.contains("riverflow") ||
        lower.contains("midjourney") || lower.contains("grok-imagine")) return true
    // Nano Banana、SeedEdit、千问图像、万相、智谱、可图、混元、Z-Image、Ideogram、即梦、HiDream
    if (lower.contains("nano-banana") || lower.contains("seededit") || lower.contains("qwen-image") ||
        Regex("^wanx?\\d.*(?:t2i|image)").containsMatchIn(leaf) ||
        lower.contains("cogview") || leaf.startsWith("glm-image") || lower.contains("kolors") ||
        lower.contains("hunyuan-image") || leaf.startsWith("z-image") || lower.contains("ideogram") ||
        lower.contains("jimeng") || lower.contains("hidream")) return true
    // 中转站的对话式出图模型：sora_image、grok-4-image、gpt-4o-image
    if (CHAT_ONLY_IMAGE_RE.containsMatchIn(leaf)) return true
    // 通用兜底：image generation / image-generation 短语
    if (lower.contains("image-generation") || lower.contains("image generation")) return true
    return false
}

private val CHAT_ONLY_IMAGE_RE = Regex("^(?:sora[-_]image|grok-\\d+(?:\\.\\d+)?-image|gpt-4o-image)")

/**
 * 只能从对话接口出图的模型：Gemini 图像（Nano Banana）、OpenAI 的 gpt-N-image 多模态模型，
 * 以及中转站的对话式出图模型。中转站转给 Gemini 原生渠道时，/images/generations 只接受 imagen。
 */
internal fun looksLikeChatImageModel(id: String): Boolean {
    val leaf = id.lowercase().substringAfterLast('/')
    return Regex("gemini-.*image").containsMatchIn(leaf) || leaf.contains("nano-banana") ||
        Regex("^gpt-\\d+(?:\\.\\d+)?-image").containsMatchIn(leaf) || CHAT_ONLY_IMAGE_RE.containsMatchIn(leaf)
}

/**
 * 按模型推断图像接口；与服务默认一致时返回 null，跟随服务。
 * OpenRouter 模型目录的接口来源由拉取过程明确指定。
 */
fun inferByokImageFormat(provider: ByokProvider, modelId: String, declaredImagesApi: Boolean = false): ByokImageFormat? {
    val inferred = when {
        provider.type == ByokProviderType.GEMINI -> ByokImageFormat.OPENAI_CHAT_IMAGE
        declaredImagesApi -> ByokImageFormat.OPENAI_IMAGES
        looksLikeChatImageModel(modelId) -> ByokImageFormat.OPENAI_CHAT_IMAGE
        else -> return null
    }
    return inferred.takeIf { it != provider.imageFormat }
}

/**
 * 推理/思考模型启发式判定。按常见模型命名规则与厂商标识识别：
 *  - o 系列推理模型（o1/o3/o4，排除 o1-preview/o1-mini 仍按推理）
 *  - 含 reasoning/reasoner/thinking/think 的 id
 *  - "-R\d" 后缀（如 -r1）
 *  - qwq / hunyuan-t1 / glm-zero-preview
 *  - grok-3-mini / grok-4 / grok-4-fast
 *  - gpt-5 系列、gpt-oss
 *  - DeepSeek 混合推理：deepseek-v3.x / v4+ / deepseek-chat / deepseek-reasoner / deepseek-r1
 *  - Kimi：kimi-k2-thinking / kimi-k2.5 及更新 / kimi-k3+
 *  - Qwen3 / QwQ / GLM-5 / GLM-4.x / MiniMax-M2/3 / MiMo / magistral / seed-oss / gemma-4 / pangu-pro-moe
 * 非 `-non-reasoning` 变体被显式排除。
 */
internal fun looksLikeByokVisionModel(id: String): Boolean {
    ModelCapabilityCatalog.find(id)?.let { return it.vision }
    val lower = id.lowercase()
    return lower.contains("vision") || lower.contains("gpt-4o") || lower.contains("gpt-4.1") ||
        lower.contains("gpt-5") || lower.contains("gemini") ||
        lower.contains("claude-3") || lower.contains("sonnet-4") || lower.contains("opus-4") ||
        lower.contains("haiku-4") || lower.contains("deepseek-chat") || lower.contains("qwen-vl")
}

/**
 * 图像「编辑」能力启发式：仅判定 OpenRouter 已知支持编辑/重绘的图像模型家族。
 * 避免裸 `edit` 子串误伤带 edited/editable 后缀的对话模型。
 *  - gpt-image-1 / gpt-5-image 系列（OpenAI 原生多模态编辑）
 *  - imagen-4（Imagen edit）
 *  - gemini flash-image / pro-image（Nano Banana 系列支持原生编辑）
 *  - recraft-v3 / v4 及以上（Recraft 支持 inpaint/edit）
 *  - grok-imagine（Grok Imagine 编辑）
 *  - 明确 -edit / -inpaint / -outpaint 后缀
 */
internal fun looksLikeByokImageEditModel(id: String): Boolean {
    val lower = id.lowercase()
    if (lower.contains("gpt-image") || Regex("gpt-\\d+(?:\\.\\d+)?-image").containsMatchIn(lower)) return true
    if (lower.contains("imagen")) return true
    if (Regex("gemini-.*-(flash|pro)-image").containsMatchIn(lower)) return true
    if (Regex("recraft-v[3-9]").containsMatchIn(lower)) return true
    if (lower.contains("grok-imagine")) return true
    if (Regex("-(edit|inpaint|outpaint)\\b").containsMatchIn(lower)) return true
    // Seedream 4 起支持参考图（3.0 只有文生图）；SeedEdit、千问图像 2/3 代、Nano Banana、Kontext、sora_image
    if (lower.contains("seedream") && !lower.contains("t2i")) return true
    if (lower.contains("seededit") || lower.contains("nano-banana") || lower.contains("kontext")) return true
    if (Regex("qwen-image-(?:edit|[23])").containsMatchIn(lower)) return true
    if (Regex("sora[-_]image").containsMatchIn(lower)) return true
    return false
}

/**
 * 图像模型「推理」能力启发式：判定哪些图像模型支持 OpenRouter 的 reasoning.effort 参数。
 * 依据：OpenRouter /api/v1/models 的 supported_parameters 含 "reasoning" 的图像模型。
 *  - OpenAI: gpt-image-1 / gpt-5-image / gpt-5-image-mini / gpt-5.4-image-2 等 gpt-N.N-image-*
 *  - Google: gemini-3.x-*-image（Nano Banana 2 系列；gemini-2.5-flash-image 不支持，故仅匹配 3+）
 * 其余图像模型（flux / seedream / recraft / dall-e / gemini-2.5-image 等）不支持推理。
 *
 * public 供 UI（单模型配置页）据模型 ID 决定是否展示推理强度控件。
 */
fun looksLikeByokImageReasoningModel(id: String): Boolean {
    val lower = id.lowercase()
    if (lower.contains("gpt-image")) return true
    if (Regex("gpt-\\d+(?:\\.\\d+)?-image").containsMatchIn(lower)) return true
    if (Regex("gemini-3(?:\\.\\d+)?-.*-image").containsMatchIn(lower)) return true
    return false
}

internal fun looksLikeByokToolModel(id: String): Boolean {
    ModelCapabilityCatalog.find(id)?.let { return it.tools }
    val lower = id.lowercase()
    return looksLikeByokChatModel(id) && !lower.contains("base") && !lower.contains("instruct")
}

fun ByokProvider.endpoint(path: String): String =
    baseUrl.trimEnd('/') + "/" + path.trimStart('/')

fun ByokProvider.modelsEndpoint(): String {
    val url = endpoint(modelsPath)
    if (type != ByokProviderType.GEMINI) return url
    val key = apiKey?.takeIf { it.isNotBlank() } ?: return url
    val separator = if (url.contains("?")) "&" else "?"
    return "$url${separator}key=${URLEncoder.encode(key, Charsets.UTF_8.name())}"
}

/** OpenRouter rankings 用应用名（三端统一）。 */
internal const val OpenRouterAppTitle = "MolaGPT"

/** OpenRouter rankings 用站点 URL（Mobile）。 */
internal const val OpenRouterRefererUrl =
    "https://github.com/MOLAaaaaaaa/MolaGPT.Mobile"

fun ByokProvider.applyAuthHeaders(add: (String, String) -> Unit) {
    val key = apiKey?.takeIf { it.isNotBlank() }
    val customNames = customHeaders.mapNotNull { it.name.trim().takeIf { n -> n.isNotEmpty() } }
    fun hasCustom(name: String) = customNames.any { it.equals(name, ignoreCase = true) }
    if (type == ByokProviderType.ANTHROPIC && !hasCustom("anthropic-version")) {
        add("anthropic-version", "2023-06-01")
    }
    if (key != null) {
        when (type) {
            ByokProviderType.ANTHROPIC -> add("x-api-key", key)
            ByokProviderType.GEMINI -> Unit
            ByokProviderType.OPENAI_COMPAT, ByokProviderType.OPENAI_RESPONSE -> add("Authorization", "Bearer $key")
        }
    }
    // OpenRouter rankings：默认带上 X-Title / HTTP-Referer；用户自定义头优先（见下方）。
    applyOpenRouterAttributionHeaders(add)
    // 自定义请求头在 auth 之后追加（即使无 key 也应用，支持仅靠自定义头鉴权的网关）。
    customHeaders.forEach { h ->
        if (h.name.isNotBlank()) add(h.name, h.value)
    }
}

/**
 * 当 [ByokProvider.baseUrl] 指向 OpenRouter 时，自动附加 rankings 归因头。
 * 若用户已在 [ByokProvider.customHeaders] 里配置同名头（含 `Referer` 别名），则跳过对应默认值。
 */
internal fun ByokProvider.applyOpenRouterAttributionHeaders(add: (String, String) -> Unit) {
    if (!isOpenRouter) return
    val names = customHeaders.mapNotNull { it.name.trim().takeIf { n -> n.isNotEmpty() } }
    fun has(name: String) = names.any { it.equals(name, ignoreCase = true) }
    if (!has("HTTP-Referer") && !has("Referer")) add("HTTP-Referer", OpenRouterRefererUrl)
    if (!has("X-Title")) add("X-Title", OpenRouterAppTitle)
}
