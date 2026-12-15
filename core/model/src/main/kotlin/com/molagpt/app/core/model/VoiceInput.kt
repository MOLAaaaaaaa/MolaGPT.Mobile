package com.molagpt.app.core.model

enum class VoiceRoute { OFFICIAL, CUSTOM }

/** 只用于展示和首次引导，录音授权由服务端逐次签发。 */
data class VoiceAllowance(
    val available: Boolean,
    val reason: String?,
    val remainingMs: Long?,
    val resetAt: Long?,
)
