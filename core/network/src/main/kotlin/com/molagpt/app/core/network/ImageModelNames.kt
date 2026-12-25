package com.molagpt.app.core.network

/**
 * 按模型 ID 识别图像模型。先统一大小写和分隔符，再在整个 ID 里查找，
 * 所以渠道前缀（官转-gpt-image-2）、路径式 ID（fal-ai/nano-banana/edit）和版本后缀都能识别。
 * 规则与桌面端 ImageModelNames.cs 相同，改一端要同步另一端。
 */
object ImageModelNames {
    private val SEPARATORS = Regex("[\\s_·]+")
    private val GPT_IMAGE = Regex("gpt-?image")
    private val GPT_IMAGE_1 = Regex("gpt-?image-?1(?!\\d)")

    /** 会出图的 GPT 对话模型：gpt-5-image、gpt-5.4-image-2、gpt-4o-image、sora_image。 */
    private val GPT_CHAT_IMAGE = Regex("gpt-?\\d+(?:[.-]\\d+)?o?(?:-mini|-pro)?-image|(?<![a-z0-9])4o-image|sora-?image")
    private val NANO_BANANA = Regex("nano-?banana|gemini-.*image")
    private val SEEDREAM_3 = Regex("seedream-?v?3")
    private val SEEDREAM_5_CAPPED = Regex("seedream-?v?5(?:[.-]0)?-(?:pro|flash)")
    private val GROK_IMAGE = Regex("grok-(?:.+-)?imag(?:e|ine)")
    private val WAN = Regex("(?<![a-z])wan(?:x|-?\\d)")
    private val OTHER_IMAGE = Regex(
        "image(?:s|n|gen)?(?![a-z])|dall-?e|flux|midjourney|sdxl|stable-diffusion|recraft|riverflow|" +
            "seededit|cogview|kolors|ideogram|jimeng|hidream|(?<![a-z])wan(?:x|-?\\d.*t2i)",
    )
    private val NOT_IMAGE_OUTPUT = Regex("video|[a-z]2v(?![a-z])|embed|understanding|vision|caption|ocr|to-text|moderation")
    private val EDIT = Regex("edit|inpaint|outpaint|kontext|i2i|image-to-image|qwen-image-[23]|recraft-?v[3-9]")

    private fun normalize(id: String): String = id.lowercase().replace(SEPARATORS, "-")

    fun isGptImage(id: String): Boolean = GPT_IMAGE in normalize(id)

    /** 只收固定尺寸的 gpt-image-1.x。 */
    fun isGptImage1(id: String): Boolean = GPT_IMAGE_1 in normalize(id)

    fun isDallE3(id: String): Boolean = "dall-e-3" in normalize(id)

    fun isSeedream(id: String): Boolean = "seedream" in normalize(id)

    /** Seedream 5.0 Pro 和 Flash 的总像素上限约为 2048x2048，其余型号支持到 4K。 */
    fun isSeedreamCapped(id: String): Boolean = SEEDREAM_5_CAPPED in normalize(id)

    fun isImageModel(id: String): Boolean {
        val name = normalize(id)
        if (NOT_IMAGE_OUTPUT in name) return false
        return NANO_BANANA in name || "seedream" in name || GROK_IMAGE in name || OTHER_IMAGE in name
    }

    /** 从对话接口出图的模型。中转站把 Gemini 接到 /images/generations 时只接受 Imagen。 */
    fun usesChatApi(id: String): Boolean {
        val name = normalize(id)
        return NANO_BANANA in name || GPT_CHAT_IMAGE in name
    }

    fun supportsEdit(id: String): Boolean {
        val name = normalize(id)
        if ("t2i" in name || SEEDREAM_3 in name || "grok-2-image" in name) return false
        return GPT_IMAGE in name || GPT_CHAT_IMAGE in name || NANO_BANANA in name || "seedream" in name ||
            GROK_IMAGE in name || EDIT in name
    }

    /** 没有蒙版参数的模型，要用红色标注图指明修改区域。 */
    fun lacksMask(id: String): Boolean {
        val name = normalize(id)
        return NANO_BANANA in name || GROK_IMAGE in name || "qwen-image" in name || WAN in name
    }

    private operator fun Regex.contains(name: String): Boolean = containsMatchIn(name)
}
