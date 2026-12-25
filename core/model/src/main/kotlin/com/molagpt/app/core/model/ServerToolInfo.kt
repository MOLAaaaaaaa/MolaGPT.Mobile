package com.molagpt.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ServerToolInfo(
    val callId: String,
    val icon: String? = null,
    val runningLabel: String? = null,
    val metadata: String? = null,
    val error: String? = null,
    val retryTicket: String? = null,
    val fileTicket: String? = null,
    val filename: String? = null,
    /** 对话里记住或忘记一条记忆后，可用它撤销。 */
    val undoId: String? = null,
    val slidesId: String? = null,
    val slidesRevision: Int? = null,
)
