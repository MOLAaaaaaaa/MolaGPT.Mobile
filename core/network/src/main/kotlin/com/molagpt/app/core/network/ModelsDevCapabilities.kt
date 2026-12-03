package com.molagpt.app.core.network

import com.molagpt.app.core.model.ByokProvider
import com.molagpt.app.core.model.ByokProviderType
import com.molagpt.app.core.model.ByokPurpose
import com.molagpt.app.core.model.ProviderModel
import com.molagpt.app.core.model.ThinkingDetectSource
import com.molagpt.app.core.model.ThinkingKinds
import com.molagpt.app.core.model.ThinkingParamKind
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal class ModelsDevCapabilities private constructor(
    private val key: String,
    private val models: Map<String, JsonObject>,
) {
    fun isChat(id: String): Boolean? {
        val modalities = models[id.lowercase()]?.obj("modalities")
        val input = modalities?.strings("input") ?: return null
        val output = modalities.strings("output") ?: return null
        return "text" in input && "text" in output
    }

    fun apply(model: ProviderModel, endpoint: JsonObject, provider: ByokProvider): ProviderModel {
        val found = models[model.id.lowercase()] ?: return model
        val nativeReasoning = endpoint.obj("reasoning")
        val nativeEffort = endpoint.obj("effort")
        val nativeLevels = nativeReasoning?.strings("supported_efforts").orEmpty()
            .ifEmpty { nativeEffort?.strings("supported_levels").orEmpty() }
        val options = (found["reasoning_options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val catalogLevels = options.firstOrNull { it.string("type") == "effort" }?.strings("values").orEmpty()
        val levels = ThinkingKinds.normalizeEffortLevels(nativeLevels.ifEmpty { catalogLevels })
        val budget = options.firstOrNull { it.string("type") == "budget_tokens" }
        val parameters = endpoint["supported_parameters"]
        val declaredParameters = parameters is JsonArray || parameters is JsonObject
        val enabled = endpoint.bool(if (key == "google") "thinking" else "reasoning")
            ?: endpoint.obj("capabilities")?.bool("reasoning")
            ?: when {
                nativeReasoning != null || nativeLevels.isNotEmpty() -> true
                declaredParameters -> model.supportsThinking
                else -> found.bool("reasoning") ?: model.supportsThinking
            }
        val fallback = model.thinkingConfig ?: provider.detectThinkingConfig(model.id)
        val config = if (!enabled) ThinkingKinds.NONE_CONFIG.copy(detectSource = ThinkingDetectSource.CAPABILITY)
        else {
            val kind = when {
                key == "mistral" && levels.isNotEmpty() -> ThinkingParamKind.OPENAI_REASONING_EFFORT
                fallback.kind == ThinkingParamKind.NONE -> ThinkingParamKind.OPENAI_REASONING_EFFORT
                else -> fallback.kind
            }
            val mandatory = nativeReasoning?.bool("mandatory") ?: if (
                key in setOf("openai", "openrouter", "mistral") && levels.isNotEmpty()
            ) "none" !in levels && options.none { it.string("type") == "toggle" } else fallback.alwaysOn
            val minBudget = budget?.positiveInt("min")
            val maxBudget = budget?.positiveInt("max")?.takeIf { minBudget == null || it >= minBudget }
            val selected = fallback.copy(
                kind = kind,
                effortLevels = levels.ifEmpty { fallback.effortLevels },
                defaultEffort = nativeReasoning?.string("default_effort") ?: nativeEffort?.string("default_level")
                    ?: fallback.defaultEffort,
                alwaysOn = mandatory,
                detectSource = ThinkingDetectSource.CAPABILITY,
                explicitNone = "none" in levels,
                budgetMin = minBudget,
                budgetMax = maxBudget,
            )
            selected.copy(defaultEffort = ThinkingKinds.resolveDefaultEffort(selected, provider.baseUrl))
        }
        val input = found.obj("modalities")?.strings("input")
        return model.copy(
            contextWindow = model.contextWindow ?: found.obj("limit")?.positiveInt("context"),
            supportsVision = endpoint.obj("architecture")?.strings("input_modalities")?.let { model.supportsVision }
                ?: endpoint.obj("capabilities")?.bool("vision")
                ?: input?.any { it == "image" || it.startsWith("image/") } ?: model.supportsVision,
            supportsToolCalling = if (declaredParameters) model.supportsToolCalling
                else endpoint.obj("capabilities")?.bool("function_calling") ?: found.bool("tool_call") ?: model.supportsToolCalling,
            supportsThinking = enabled,
            supportsReasoningEffort = enabled && ThinkingKinds.resolveEffortLevels(config, provider.baseUrl).isNotEmpty(),
            thinkingConfig = config,
        )
    }

    companion object {
        val EMPTY = ModelsDevCapabilities("", emptyMap())

        fun providerKey(provider: ByokProvider): String? {
            if (provider.purpose != ByokPurpose.CHAT) return null
            val endpoint = runCatching { URI(provider.endpoint(provider.chatPath.replace("{model}", "model"))) }.getOrNull()
                ?: return null
            val host = endpoint.host?.lowercase()
            if (host != provider.host || endpoint.scheme != "https" || endpoint.port !in setOf(-1, 443)
                || endpoint.userInfo != null) return null
            val path = endpoint.path.orEmpty().trimEnd('/')
            val completions = provider.type == ByokProviderType.OPENAI_COMPAT && path.endsWith("/chat/completions")
            val responses = provider.type == ByokProviderType.OPENAI_RESPONSE && path.endsWith("/responses")
            return when (host) {
                "api.openai.com" -> "openai".takeIf { completions || responses }
                "api.deepseek.com" -> "deepseek".takeIf { completions || responses }
                "openrouter.ai" -> "openrouter".takeIf { completions }
                "api.mistral.ai" -> "mistral".takeIf { completions }
                "api.anthropic.com" -> "anthropic".takeIf {
                    provider.type == ByokProviderType.ANTHROPIC && path.endsWith("/messages")
                }
                "generativelanguage.googleapis.com" -> "google".takeIf {
                    provider.type == ByokProviderType.GEMINI && path.endsWith(":streamGenerateContent")
                }
                "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com" -> "alibaba".takeIf { completions || responses }
                "api.moonshot.cn" -> "moonshotai-cn".takeIf { completions }
                "api.moonshot.ai" -> "moonshotai".takeIf { completions }
                else -> null
            }
        }

        fun parse(raw: String, key: String): ModelsDevCapabilities = runCatching {
            val root = Json.parseToJsonElement(raw) as? JsonObject
            val models = root?.obj(key)?.obj("models").orEmpty().mapNotNull { (id, model) ->
                (model as? JsonObject)?.let { id.lowercase() to it }
            }.toMap()
            ModelsDevCapabilities(key, models)
        }.getOrDefault(EMPTY)
    }
}

private fun JsonObject.obj(key: String) = this[key] as? JsonObject
private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.positiveInt(key: String) = (this[key] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
private fun JsonObject.strings(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
