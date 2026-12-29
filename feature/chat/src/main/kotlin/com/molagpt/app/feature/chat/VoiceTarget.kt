package com.molagpt.app.feature.chat

import com.molagpt.app.core.model.ProviderKind

interface VoiceInputHost {
    fun voiceTarget(generation: Long): VoiceTarget?

    /** 返回是否已开始发送，未发送时切回文字输入。 */
    fun commitVoiceTranscript(start: VoiceTarget, text: String, auto: Boolean, append: (String) -> Unit): Boolean
}

data class VoiceTarget(
    val session: String,
    val generation: Long,
    val editRevision: Long?,
    val draftRevision: Long,
    val model: String?,
    val provider: String?,
    val kind: ProviderKind?,
    val plain: Boolean,
    val projectId: String? = null,
    val personaId: String? = null,
) {
    fun sameDraft(other: VoiceTarget) =
        session == other.session && generation == other.generation && editRevision == other.editRevision &&
            projectId == other.projectId

    fun canAutoSend(other: VoiceTarget) = plain && editRevision == null && this == other
}

internal fun mergeVoiceText(before: String, transcript: String): String {
    val text = transcript.trim()
    if (text.isEmpty()) return before
    return if (before.isEmpty() || before.last().isWhitespace()) before + text else "$before $text"
}
