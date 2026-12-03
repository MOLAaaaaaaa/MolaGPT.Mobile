package com.molagpt.app.core.model

import kotlinx.serialization.Serializable

/**
 * 推理/思考参数的种类。不同模型家族的推理参数名、语义、取值完全不同，
 * 统一用 [reasoningEffort]（符号档位 low/medium/high）在 UI 层表达，由网络层按 [kind] 翻译成各家 API 参数。
 */
@Serializable
enum class ThinkingParamKind {
    /** 非推理模型，不发送任何推理参数。 */
    NONE,

    /** OpenAI o 系列 / gpt-5 / Grok / Kimi K3 / 通用 OpenAI-compat：`reasoning_effort`；OpenRouter 走 `reasoning:{effort}`。 */
    OPENAI_REASONING_EFFORT,

    /** Anthropic Claude 3.7/4.x：`thinking:{type:"adaptive", effort}`。 */
    CLAUDE_ADAPTIVE,

    /** Anthropic 预算式：`thinking:{type:"enabled", budget_tokens}`。 */
    CLAUDE_BUDGET,

    /** DeepSeek 混合推理：`thinking:{type:"enabled"/"disabled"}` + `reasoning_effort`。 */
    DEEPSEEK_THINKING,

    /** Gemini 2.5：原生 `generationConfig.thinkingConfig.thinkingBudget`。 */
    GEMINI,

    /** Gemini 3/4：原生 `generationConfig.thinkingConfig.thinkingLevel`。 */
    GEMINI_LEVEL,

    /** Qwen3 / QwQ：`enable_thinking` + `thinking_budget`。 */
    QWEN_THINKING_BUDGET,

    /** Kimi K2.5：`thinking:{type:"enabled"/"disabled"}`（仅开/关，无档位）。K3 走 [OPENAI_REASONING_EFFORT]。 */
    KIMI,
}

/**
 * 用户可理解的推理行为类别（设置页「推理方式」用，替代厂商名）。
 * 网络层仍按 [ThinkingParamKind] 翻译参数；类别用于展示与手动覆写。
 */
@Serializable
enum class ThinkingBehavior {
    /** 强度档位（low/medium/high…）。 */
    EFFORT,
    /** 思考 token 预算（budget_tokens / thinking_budget / thinkingBudget）。 */
    BUDGET,
    /** 仅开/关，无强度档位。 */
    TOGGLE,
    /** 不支持推理。 */
    NONE,
}

/** 自动侦测来源（设置页自动卡置信度展示）。 */
@Serializable
enum class ThinkingDetectSource {
    /** 用户手动指定。 */
    OVERRIDE,
    /** 服务商能力表（如 OpenRouter supported_parameters）——权威。 */
    CAPABILITY,
    /** 已知服务商 host。 */
    HOST,
    /** 仅按模型名推测——低置信。 */
    HEURISTIC,
}

/**
 * 单模型的推理配置。auto-fill 自模型 ID（[ThinkingKinds.inferFromModelId]），可在模型编辑页手动覆盖。
 * - [effortLevels]：UI 可选的符号档位；非空时优先于方言默认（可追加 max/ultra 等自定义档）。
 * - [defaultEffort]：模型切换时 Composer 重置到的默认档位。
 * - [alwaysOn]：服务商声明该模型强制推理（OpenRouter 的 `mandatory`、Kimi K3），UI 无「关」停靠点。
 * - [detectSource]：自动侦测来源；null = 旧数据或未标注。
 * - [manualOverride]：用户在设置页手动指定了行为类别，跳过自动识别。
 * - [offIneffective]：观测到「已关闭推理但仍返回思考内容」，即声明与事实不符，按关不掉处理。
 */
@Serializable
data class ThinkingConfig(
    val kind: ThinkingParamKind = ThinkingParamKind.NONE,
    val effortLevels: List<String> = emptyList(),
    val defaultEffort: String = "medium",
    val alwaysOn: Boolean = false,
    val detectSource: ThinkingDetectSource? = null,
    val manualOverride: Boolean = false,
    val offIneffective: Boolean = false,
    val explicitNone: Boolean = false,
    val budgetMin: Int? = null,
    val budgetMax: Int? = null,
)

/** 推理参数推断与档位映射。 */
object ThinkingKinds {
    /** UI 层使用的统一符号档位。 */
    const val MINIMAL = "minimal"
    const val LOW = "low"
    const val MEDIUM = "medium"
    const val HIGH = "high"
    const val XHIGH = "xhigh"
    const val MAX = "max"

    /**
     * 各 kind 在 UI 可选的符号档位，按家族方言区分（与 Desktop ComposerViewModel 对齐）。
     * 空列表表示该 kind 仅支持开/关（如 KIMI）。off 由「推理」开关表达，故各档不含 none。
     */
    fun effortLevelsFor(kind: ThinkingParamKind): List<String> = when (kind) {
        ThinkingParamKind.NONE, ThinkingParamKind.KIMI -> emptyList()
        ThinkingParamKind.OPENAI_REASONING_EFFORT -> listOf(MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX)
        ThinkingParamKind.CLAUDE_ADAPTIVE -> listOf(LOW, MEDIUM, HIGH, XHIGH, MAX)
        ThinkingParamKind.DEEPSEEK_THINKING -> listOf(HIGH, MAX)
        ThinkingParamKind.GEMINI, ThinkingParamKind.GEMINI_LEVEL -> listOf(MINIMAL, LOW, MEDIUM, HIGH)
        ThinkingParamKind.CLAUDE_BUDGET,
        ThinkingParamKind.QWEN_THINKING_BUDGET,
        -> listOf(LOW, MEDIUM, HIGH)
    }

    /**
     * 模型切换时 Composer 重置到的默认档位（须落在该 kind 的 [effortLevelsFor] 内）。
     * [HIGH] 是每个有档位的 kind 都提供的档，故对全部 kind 通用。
     */
    fun defaultEffortFor(kind: ThinkingParamKind): String = HIGH

    /** 默认配置（非推理模型）。 */
    val NONE_CONFIG = ThinkingConfig(ThinkingParamKind.NONE)

    /** Kimi K3：顶层 reasoning_effort，档位 low/high/max，默认 max，始终开启。 */
    val KIMI_K3_CONFIG = ThinkingConfig(
        kind = ThinkingParamKind.OPENAI_REASONING_EFFORT,
        effortLevels = listOf(LOW, HIGH, MAX),
        defaultEffort = MAX,
        alwaysOn = true,
        detectSource = ThinkingDetectSource.HEURISTIC,
    )

    /**
     * Gemini 原生 API 的已知思考配置。2.5 使用 thinkingBudget，3/4 使用 thinkingLevel；
     * 已知型号按官方档位配置；未列出细分型号的 Gemini 3/4 使用对应家族默认配置，
     * 其他未知或不支持思考的 Gemini 型号返回 null。
     */
    fun geminiConfigFor(modelId: String): ThinkingConfig? {
        val model = (ModelCapabilityCatalog.find(modelId)?.canonicalId ?: modelId).lowercase().substringAfterLast('/')
        if (modelId.contains("-non-reasoning", ignoreCase = true) || ModelCapabilityCatalog.find(modelId)?.reasoning == false) return null
        fun levelConfig(
            levels: List<String>,
            default: String,
        ) = ThinkingConfig(
            kind = ThinkingParamKind.GEMINI_LEVEL,
            effortLevels = levels,
            defaultEffort = default,
            alwaysOn = true,
            detectSource = ThinkingDetectSource.HEURISTIC,
        )

        return when {
            model.startsWith("gemini-4-neon") || model.startsWith("gemini-4-hydrogen") ->
                levelConfig(listOf(LOW, MEDIUM, HIGH, XHIGH), HIGH)
            model.startsWith("gemini-4-argon") || model.startsWith("gemini-4-carbon") ->
                levelConfig(listOf(LOW, MEDIUM, HIGH), MEDIUM)
            model.startsWith("gemini-3.8-flash") || model == "gemini-flash-latest" ->
                levelConfig(listOf(LOW, MEDIUM, HIGH), MEDIUM)
            model.startsWith("gemini-3.6-flash") || model == "gemini-flash-lite-latest" ->
                levelConfig(listOf(MINIMAL, LOW, MEDIUM, HIGH), MEDIUM)
            model.startsWith("gemini-3.1-flash-lite-image") ->
                levelConfig(listOf(MINIMAL, HIGH), MINIMAL)
            model.startsWith("gemini-3.5-flash-lite") ||
                model.startsWith("gemini-3.1-flash-lite") ->
                levelConfig(listOf(MINIMAL, LOW, MEDIUM, HIGH), MINIMAL)
            model.startsWith("gemini-3.1-pro") ->
                levelConfig(listOf(LOW, MEDIUM, HIGH), HIGH)
            model.startsWith("gemini-3-pro") ->
                levelConfig(listOf(LOW, HIGH), HIGH)
            model.startsWith("gemini-3-flash") ->
                levelConfig(listOf(MINIMAL, LOW, MEDIUM, HIGH), HIGH)
            model.startsWith("gemini-2.5-pro") || model.startsWith("gemini-2.5-flash") ->
                configFor(ThinkingParamKind.GEMINI, detectSource = ThinkingDetectSource.HEURISTIC)
            model.startsWith("gemini-4") ->
                levelConfig(listOf(LOW, MEDIUM, HIGH), MEDIUM)
            model.startsWith("gemini-3") ->
                levelConfig(listOf(MINIMAL, LOW, MEDIUM, HIGH), HIGH)
            else -> null
        }
    }

    /** 模型 ID 是否为 Kimi K3（含 moonshot/kimi-k3 路径）。 */
    fun isKimiK3(id: String): Boolean {
        val lower = id.lowercase()
        val leaf = lower.substringAfterLast('/')
        return Regex("kimi-k3(?:[.\\-]|$)").containsMatchIn(leaf) ||
            Regex("kimi-k[4-9](?:[.\\-]|$)").containsMatchIn(leaf)
    }

    /** 百炼新版 Qwen 使用强度档位，旧版继续使用思考预算。 */
    fun qwenEffortConfig(modelId: String, baseUrl: String): ThinkingConfig? {
        if (isAggregatingGateway(baseUrl)) return null
        val model = (ModelCapabilityCatalog.find(modelId)?.canonicalId ?: modelId).lowercase().substringAfterLast('/')
        if (modelId.contains("-non-reasoning", ignoreCase = true)) return null
        val levels = when {
            model == "qwen4-max" || model.startsWith("qwen4-max-") -> listOf(LOW, HIGH, XHIGH)
            model == "qwen3.8-flash" || model.startsWith("qwen3.8-flash-") ||
                model == "qwen3.8-max" || model.startsWith("qwen3.8-max-") ||
                model == "qwen3.8-omni-flash" || model.startsWith("qwen3.8-omni-flash-") ||
                model == "qwen3.8-2.4t-a95b" || model.startsWith("qwen3.8-2.4t-a95b-") ||
                model == "qwen3.8-27b" || model.startsWith("qwen3.8-27b-") -> listOf(LOW, MEDIUM, XHIGH)
            else -> return null
        }
        return ThinkingConfig(
            kind = ThinkingParamKind.OPENAI_REASONING_EFFORT,
            effortLevels = levels,
            defaultEffort = if (model.startsWith("qwen4")) HIGH else XHIGH,
            detectSource = ThinkingDetectSource.HEURISTIC,
        )
    }

    /** Offline catalog first, conservative family fallback for ids not yet in the snapshot. */
    fun inferFromModelId(id: String): ThinkingParamKind {
        val raw = id.trim().lowercase()
        if (raw.contains("-non-reasoning")) return ThinkingParamKind.NONE
        val known = ModelCapabilityCatalog.find(id)
        if (known?.reasoning == false) return ThinkingParamKind.NONE
        val leaf = (known?.canonicalId ?: raw).substringAfterLast('/')
        val reasoning = known?.reasoning == true ||
            Regex("^(?:o[134](?:-|$)|gpt-[56](?:[.\\-]|$)|gpt-oss|deepseek-(?:v(?:3\\.\\d|[4-9])|flash|reasoner|r1|chat)|kimi-k(?:2-thinking|2\\.[5-9]|[3-9])|qwen[34](?:[.\\-]|$)|qwq|gemini-(?:2\\.5|[34])|claude-(?:3-7|3\\.7|(?:sonnet|opus|haiku|fable|mythos)-[45])|grok-(?:3-mini|4)|glm-(?:5|4\\.\\d)|minimax-m[23]|mimo-v2|hunyuan-t1|magistral|seed-oss|gemma-4|pangu-pro-moe)").containsMatchIn(leaf) ||
            Regex("(?:^|[-_])(?:reasoning|reasoner|thinking)(?:[-_]|$)").containsMatchIn(leaf)
        if (!reasoning) return ThinkingParamKind.NONE
        return when {
            leaf.startsWith("claude-") -> {
                if (known?.nativeEfforts?.isNotEmpty() == true ||
                    Regex("claude-(?:sonnet|opus|haiku|fable|mythos)-(?:[5-9]|4-[6-9])").containsMatchIn(leaf))
                    ThinkingParamKind.CLAUDE_ADAPTIVE else ThinkingParamKind.CLAUDE_BUDGET
            }
            leaf.startsWith("deepseek-") -> ThinkingParamKind.DEEPSEEK_THINKING
            isKimiK3(leaf) -> ThinkingParamKind.OPENAI_REASONING_EFFORT
            leaf.startsWith("kimi-") || leaf.startsWith("moonshot-") -> ThinkingParamKind.KIMI
            qwenEffortConfig(leaf, "") != null -> ThinkingParamKind.OPENAI_REASONING_EFFORT
            leaf.startsWith("qwen") || leaf.startsWith("qwq") -> ThinkingParamKind.QWEN_THINKING_BUDGET
            leaf.startsWith("gemini-") -> geminiConfigFor(id)?.kind ?: ThinkingParamKind.GEMINI
            else -> ThinkingParamKind.OPENAI_REASONING_EFFORT
        }
    }

    fun isReasoningModel(id: String): Boolean = inferFromModelId(id) != ThinkingParamKind.NONE

    /** 据 baseUrl host 推断 kind（模型 ID 启发式漏掉时的兜底）。null 表示无已知兜底。 */
    fun hostInferredKind(baseUrl: String): ThinkingParamKind? =
        ReasoningDialects.forBaseUrl(baseUrl).forceKind

    /** 该服务商按模型公布推理能力表（OpenRouter 的 reasoning 对象），可跳过名称猜测。 */
    fun hasCapabilityTable(baseUrl: String): Boolean = ReasoningDialects.hasCapabilityTable(baseUrl)

    /** 是否走统一 `reasoning` 对象（开 `{effort}`、关 `{enabled:false}`）而非顶层 reasoning_effort。 */
    fun isAggregatingGateway(baseUrl: String): Boolean =
        ReasoningDialects.forBaseUrl(baseUrl).usesReasoningObject

    /** 关闭推理该发什么。见 [ReasoningDialects.offFor]。 */
    fun offFor(baseUrl: String, kind: ThinkingParamKind): ReasoningOff =
        ReasoningDialects.offFor(baseUrl, wireKind(kind, baseUrl))

    /**
     * 该模型能否关闭推理。三种关不掉：
     * 服务商声明强制（[ThinkingConfig.alwaysOn]）、方言表无关闭手段、观测到关了也没用。
     */
    fun isAlwaysOn(config: ThinkingConfig, baseUrl: String): Boolean =
        config.kind != ThinkingParamKind.NONE &&
            (config.alwaysOn || config.offIneffective || offFor(baseUrl, config.kind) == ReasoningOff.UNSUPPORTED)

    /**
     * 符号档位 → token 预算（用于 budget 类 kind）。
     * - Claude budget_tokens：4.x 支持 1024~64000+，取 4096/12000/28000 三档。
     * - Gemini thinkingBudget：2.5 Flash 支持 0~24576；Pro 下限 128。取 2048/8192/24576。
     * - Qwen thinking_budget：取 4096/8192/16384。
     */
    fun budgetFor(kind: ThinkingParamKind, effort: String): Int = when (kind) {
        ThinkingParamKind.CLAUDE_BUDGET -> when (effort) { LOW -> 4096; HIGH -> 28000; else -> 12000 }
        ThinkingParamKind.GEMINI -> when (effort) { MINIMAL -> 1024; LOW -> 2048; HIGH -> 24576; else -> 8192 }
        ThinkingParamKind.QWEN_THINKING_BUDGET -> when (effort) { LOW -> 4096; HIGH -> 16384; else -> 8192 }
        else -> 0
    }

    fun budgetFor(config: ThinkingConfig, effort: String, kind: ThinkingParamKind = config.kind): Int =
        budgetFor(kind, effort).coerceAtLeast(config.budgetMin ?: 0)
            .coerceAtMost(config.budgetMax ?: Int.MAX_VALUE)

    /**
     * 把服务商公布的能力覆盖到推断出的配置上。
     * `mandatory` 直接落到 [ThinkingConfig.alwaysOn]——UI 的「关」档和请求的禁用分支都读这个字段，
     * 一处填对，界面与线上参数同时不再撒谎。
     */
    private fun ThinkingConfig.applyCapability(capability: ReasoningCapability?): ThinkingConfig {
        if (capability == null) return this
        val levels = normalizeEffortLevels(capability.supportedEfforts).filter { it != "none" }
        val next = copy(
            alwaysOn = capability.mandatory,
            effortLevels = levels.ifEmpty { effortLevels },
            defaultEffort = capability.defaultEffort?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "none" }
                ?: defaultEffort,
        )
        return next.copy(defaultEffort = resolveDefaultEffort(next))
    }

    /** 构造一个 kind 的默认配置（含档位列表与默认档位）。 */
    fun configFor(
        kind: ThinkingParamKind,
        alwaysOn: Boolean = false,
        detectSource: ThinkingDetectSource? = null,
    ): ThinkingConfig {
        return ThinkingConfig(
            kind = kind,
            effortLevels = effortLevelsFor(kind),
            defaultEffort = defaultEffortFor(kind),
            alwaysOn = alwaysOn,
            detectSource = detectSource,
        )
    }

    /**
     * 据模型 ID + baseUrl（+ 服务商能力表）构造完整自动配置。
     * [capability] 是按模型公布的权威数据，有就照抄，不猜。
     */
    fun autoConfigFor(
        modelId: String,
        baseUrl: String,
        supportedParams: Set<String>? = null,
        capability: ReasoningCapability? = null,
    ): ThinkingConfig? {
        val declared = supportedParams?.any {
            it.equals("reasoning", ignoreCase = true) ||
                it.equals("include_reasoning", ignoreCase = true) ||
                it.equals("reasoning_effort", ignoreCase = true)
        }
        if (declared == false) return null
        if (declared == null && ModelCapabilityCatalog.find(modelId)?.reasoning == false) return null
        if (declared == null || supportedParams?.any { it.equals("reasoning_effort", ignoreCase = true) } == true) {
            qwenEffortConfig(modelId, baseUrl)?.let { return it.applyCapability(capability) }
        }

        val inferred = inferFromModelId(modelId)
        if (isAggregatingGateway(baseUrl)) {
            if (declared != true && inferred == ThinkingParamKind.NONE) return null
            // Native limits are not necessarily the gateway's limits. Trust its capability table.
            return configFor(
                ThinkingParamKind.OPENAI_REASONING_EFFORT,
                detectSource = if (declared == true) ThinkingDetectSource.CAPABILITY else ThinkingDetectSource.HEURISTIC,
            ).applyCapability(capability)
        }
        if (inferred == ThinkingParamKind.NONE && declared != true) return null
        val kind = inferred.takeIf { it != ThinkingParamKind.NONE }
            ?: hostInferredKind(baseUrl) ?: ThinkingParamKind.OPENAI_REASONING_EFFORT
        val native = if (kind == ThinkingParamKind.GEMINI || kind == ThinkingParamKind.GEMINI_LEVEL)
            geminiConfigFor(modelId) else null
        val known = ModelCapabilityCatalog.find(modelId)
        val leaf = (known?.canonicalId ?: modelId.lowercase()).substringAfterLast('/')
        val levels = known?.nativeEfforts.orEmpty().filterNot { it == "none" }
        val openAiNative = HostUrl.parseHttpHost(baseUrl) == "api.openai.com" &&
            known?.canonicalId?.startsWith("openai/") == true
        val mandatory = isKimiK3(leaf) ||
            (openAiNative && levels.isNotEmpty() && "none" !in known!!.nativeEfforts) ||
            (leaf.startsWith("claude-fable-") || leaf.startsWith("claude-mythos-") ||
                leaf.startsWith("claude-opus-5-5") || leaf.startsWith("claude-sonnet-5-5"))
        val source = if (declared == true) ThinkingDetectSource.CAPABILITY else ThinkingDetectSource.HEURISTIC
        val result = native ?: if (isKimiK3(leaf)) KIMI_K3_CONFIG else configFor(kind, mandatory, source)
        val selected = if (levels.isNotEmpty() &&
            kind in setOf(ThinkingParamKind.OPENAI_REASONING_EFFORT, ThinkingParamKind.CLAUDE_ADAPTIVE,
                ThinkingParamKind.DEEPSEEK_THINKING, ThinkingParamKind.GEMINI_LEVEL)) {
            result.copy(effortLevels = levels)
        } else result
        return selected.copy(detectSource = source).applyCapability(capability).let {
            it.copy(defaultEffort = resolveDefaultEffort(it, baseUrl))
        }
    }

    /**
     * Composer / 设置页实际使用的档位列表，按强度从低到高排列。
     * 配置优先级：模型上持久化的 [ThinkingConfig.effortLevels]（来自服务商能力表或用户覆写）→
     * 服务商方言表声明的档位 → 参数形状的通用档位。
     */
    fun resolveEffortLevels(config: ThinkingConfig, baseUrl: String = ""): List<String> {
        if (config.kind == ThinkingParamKind.NONE) return emptyList()
        val custom = normalizeEffortLevels(config.effortLevels).filterNot { it == "none" }
        val levels = custom.ifEmpty {
            ReasoningDialects.forBaseUrl(baseUrl).effortLevels
                ?: effortLevelsFor(wireKind(config.kind, baseUrl))
        }
        val order = effortLevelsFor(ThinkingParamKind.OPENAI_REASONING_EFFORT)
        return levels.sortedBy { order.indexOf(it).takeIf { index -> index >= 0 } ?: order.size }
    }

    /** 清洗档位列表：去空白、小写、去重，保持用户输入顺序。 */
    fun normalizeEffortLevels(levels: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (raw in levels) {
            val v = raw.trim().lowercase()
            if (v.isNotEmpty()) seen.add(v)
        }
        return seen.toList()
    }

    /** 保存时校正 defaultEffort，确保落在最终档位列表内。 */
    fun resolveDefaultEffort(config: ThinkingConfig, baseUrl: String = ""): String {
        val levels = resolveEffortLevels(config, baseUrl)
        if (levels.isEmpty()) return defaultEffortFor(config.kind)
        val preferred = config.defaultEffort.trim().lowercase()
        if (preferred.isNotEmpty() && preferred in levels) return preferred
        val dialect = defaultEffortFor(config.kind)
        return if (dialect in levels) dialect else levels.first()
    }

    fun resolveEffort(config: ThinkingConfig, requested: String?, baseUrl: String = ""): String {
        val effort = requested?.trim()?.lowercase()
        return effort?.takeIf { it in resolveEffortLevels(config, baseUrl) } ?: resolveDefaultEffort(config, baseUrl)
    }

    // ---- 行为类别 / 展示辅助 ----

    /** kind → 用户可理解的行为类别。 */
    fun behaviorOf(kind: ThinkingParamKind): ThinkingBehavior = when (kind) {
        ThinkingParamKind.NONE -> ThinkingBehavior.NONE
        ThinkingParamKind.KIMI -> ThinkingBehavior.TOGGLE
        ThinkingParamKind.CLAUDE_BUDGET,
        ThinkingParamKind.GEMINI,
        ThinkingParamKind.QWEN_THINKING_BUDGET,
        -> ThinkingBehavior.BUDGET
        else -> ThinkingBehavior.EFFORT
    }

    /** 行为类别中文名。 */
    fun behaviorLabel(behavior: ThinkingBehavior): String = when (behavior) {
        ThinkingBehavior.EFFORT -> "强度档位"
        ThinkingBehavior.BUDGET -> "思考预算"
        ThinkingBehavior.TOGGLE -> "仅开关"
        ThinkingBehavior.NONE -> "不支持推理"
    }

    /**
     * 把用户选的行为类别落到一个具体 kind（用于手动指定）。
     * 尽量保留 [preferred] 若已属该类别；否则取该类别的代表 kind。
     */
    fun kindForBehavior(behavior: ThinkingBehavior, preferred: ThinkingParamKind? = null): ThinkingParamKind {
        if (preferred != null && behaviorOf(preferred) == behavior) return preferred
        // 切换行为类别时尽量留在同一家族，避免把 Claude/Gemini 一律折成 Qwen 私有参数。
        return when (behavior) {
            ThinkingBehavior.EFFORT -> when (preferred) {
                ThinkingParamKind.CLAUDE_ADAPTIVE, ThinkingParamKind.CLAUDE_BUDGET ->
                    ThinkingParamKind.CLAUDE_ADAPTIVE // thinking.effort
                ThinkingParamKind.DEEPSEEK_THINKING -> ThinkingParamKind.DEEPSEEK_THINKING
                else -> ThinkingParamKind.OPENAI_REASONING_EFFORT
            }
            ThinkingBehavior.BUDGET -> when (preferred) {
                ThinkingParamKind.CLAUDE_ADAPTIVE, ThinkingParamKind.CLAUDE_BUDGET ->
                    ThinkingParamKind.CLAUDE_BUDGET // budget_tokens
                ThinkingParamKind.GEMINI, ThinkingParamKind.GEMINI_LEVEL -> ThinkingParamKind.GEMINI // thinkingBudget
                else -> ThinkingParamKind.QWEN_THINKING_BUDGET
            }
            ThinkingBehavior.TOGGLE -> ThinkingParamKind.KIMI
            ThinkingBehavior.NONE -> ThinkingParamKind.NONE
        }
    }

    /**
     * 实际上写请求时应使用的 kind：聚合网关下预算类强制折算为 OPENAI_REASONING_EFFORT，
     * 避免把 thinking_budget 等家族私有参数发到 OpenRouter。
     */
    fun wireKind(kind: ThinkingParamKind, baseUrl: String): ThinkingParamKind {
        if (kind == ThinkingParamKind.NONE) return kind
        // 聚合网关（OpenRouter 等）统一走 reasoning:{effort}，任何家族私有参数
        // （thinking_budget / enable_thinking / thinking:{type} / budget_tokens 等）都不下发，
        // 由网关自行按目标模型翻译。这样也修好了旧 Claude 配置在 OpenAI 兼容路径下不发任何推理参数的问题。
        if (isAggregatingGateway(baseUrl)) return ThinkingParamKind.OPENAI_REASONING_EFFORT
        return kind
    }

    fun supportsExplicitNone(modelId: String, baseUrl: String): Boolean {
        val host = HostUrl.parseHttpHost(baseUrl)
        val known = ModelCapabilityCatalog.find(modelId)
        if (host == "api.openai.com") {
            return known?.canonicalId?.startsWith("openai/") == true && "none" in known.nativeEfforts
        }
        if (host == "api.deepseek.com") {
            return known?.canonicalId?.startsWith("deepseek/deepseek-v4") == true ||
                modelId.equals("deepseek-flash", ignoreCase = true)
        }
        return qwenEffortConfig(modelId, baseUrl) != null
    }


    /** UI 是否应按预算语义展示（映射 token）。聚合网关折算后为 false。 */
    fun showAsBudget(config: ThinkingConfig, baseUrl: String): Boolean =
        isBudgetKind(wireKind(config.kind, baseUrl))

    /** 侦测置信度：高（能力表/服务商/手动）或低（仅模型名）。 */
    fun isHighConfidence(source: ThinkingDetectSource?): Boolean = when (source) {
        ThinkingDetectSource.CAPABILITY, ThinkingDetectSource.HOST, ThinkingDetectSource.OVERRIDE -> true
        ThinkingDetectSource.HEURISTIC, null -> false
    }

    /** 档位符号 → 中文标签；未知自定义档（如用户添加的 turbo）原样返回。 */
    fun effortLabel(effort: String): String = when (effort.lowercase()) {
        MINIMAL -> "极低"
        LOW -> "低"
        MEDIUM -> "中"
        HIGH -> "高"
        XHIGH -> "超高"
        MAX -> "最高"
        "ultra" -> "Ultra"
        "auto" -> "自动"
        "off", "none" -> "关"
        else -> effort
    }

    /** 预算类 kind：档位经 [budgetFor] 映射成固定 token 预算上写请求（UI 据此展示映射值、禁用自定义档）。 */
    fun isBudgetKind(kind: ThinkingParamKind): Boolean = when (kind) {
        ThinkingParamKind.CLAUDE_BUDGET,
        ThinkingParamKind.GEMINI,
        ThinkingParamKind.QWEN_THINKING_BUDGET,
        -> true
        else -> false
    }

    /** 该 kind 实际上写请求的参数名（推理弹层「技术细节」提示行）。 */
    fun wireParamName(kind: ThinkingParamKind): String = when (kind) {
        ThinkingParamKind.OPENAI_REASONING_EFFORT, ThinkingParamKind.DEEPSEEK_THINKING -> "reasoning_effort"
        ThinkingParamKind.CLAUDE_ADAPTIVE -> "thinking.effort"
        ThinkingParamKind.CLAUDE_BUDGET -> "budget_tokens"
        ThinkingParamKind.GEMINI -> "thinkingBudget"
        ThinkingParamKind.GEMINI_LEVEL -> "thinkingLevel"
        ThinkingParamKind.QWEN_THINKING_BUDGET -> "thinking_budget"
        ThinkingParamKind.KIMI -> "thinking"
        ThinkingParamKind.NONE -> ""
    }

    /**
     * 当前设置实际会发出去的推理参数，供推理弹层「技术细节」行展示。
     *
     * 由模型层统一生成而不是 UI 自己拼，否则请求侧改了方言、界面还在显示旧说法——
     * 「关掉推理却仍在思考」那次就是界面写着「不发送推理参数」而用户读成「已关闭」。
     */
    fun wireSummary(config: ThinkingConfig, baseUrl: String, on: Boolean, effort: String): String {
        val kind = wireKind(config.kind, baseUrl)
        if (kind == ThinkingParamKind.NONE) return "不发送推理参数"
        if (!on) {
            return when (offFor(baseUrl, config.kind)) {
                ReasoningOff.OMIT -> "不发送推理参数"
                ReasoningOff.REASONING_DISABLED -> "reasoning: { enabled: false }"
                ReasoningOff.THINKING_DISABLED -> "thinking: { type: \"disabled\" }"
                ReasoningOff.ENABLE_THINKING_FALSE -> "enable_thinking: false"
                ReasoningOff.UNSUPPORTED -> "该服务商未提供关闭参数"
            }
        }
        if (isBudgetKind(kind)) {
            return "${wireParamName(kind)} ≈ ${"%,d".format(budgetFor(kind, effort))} tokens"
        }
        if (ReasoningDialects.forBaseUrl(baseUrl).usesReasoningObject) {
            return "reasoning: { effort: \"$effort\" }"
        }
        return "${wireParamName(kind)}=$effort"
    }

    /** token 预算短格式：8192 → "8K"、24576 → "24K"、512 → "512"（刻度行标注用）。 */
    fun formatBudgetShort(tokens: Int): String {
        if (tokens < 1024) return tokens.toString()
        val k = tokens / 1024f
        val rounded = (k * 10).toInt() / 10f
        return if (rounded % 1f == 0f) "${rounded.toInt()}K" else "${rounded}K"
    }
}
