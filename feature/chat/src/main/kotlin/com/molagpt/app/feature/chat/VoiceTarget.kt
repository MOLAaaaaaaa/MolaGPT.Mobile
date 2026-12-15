package com.molagpt.app.feature.chat

import com.molagpt.app.core.model.ProviderKind

internal data class VoiceTarget(
    val session: String,
    val generation: Long,
    val editRevision: Long?,
    val draftRevision: Long,
    val model: String?,
    val provider: String?,
    val kind: ProviderKind,
    val plain: Boolean,
) {
    fun sameDraft(other: VoiceTarget) =
        session == other.session && generation == other.generation && editRevision == other.editRevision

    fun canAutoSend(other: VoiceTarget) = plain && editRevision == null && this == other
}

internal fun mergeVoiceText(before: String, transcript: String): String {
    val text = transcript.trim()
    if (text.isEmpty()) return before
    return if (before.isEmpty() || before.last().isWhitespace()) before + text else "$before $text"
}
