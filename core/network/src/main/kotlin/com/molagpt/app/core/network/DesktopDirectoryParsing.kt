package com.molagpt.app.core.network

import com.molagpt.app.core.model.DesktopConversation
import kotlinx.serialization.json.JsonObject

/** 账号目录与匿名密文目录共用同一份会话投影，避免某条通道漏读待答计数。 */
internal fun parseDesktopConversation(data: JsonObject): DesktopConversation? = DesktopConversation(
    id = data.optString("id") ?: return null,
    title = data.optString("title")?.ifBlank { null } ?: "新对话",
    modelLabel = data.optString("modelLabel"),
    providerLabel = data.optString("providerLabel"),
    updatedAtMs = data.optLong("updatedAtMs") ?: 0,
    busy = data.optBool("busy") == true,
    pendingApprovals = data.optLong("pendingApprovals")?.toInt() ?: 0,
    pendingQuestionId = data.optString("pendingQuestionId")?.takeIf { it.isNotBlank() },
    pendingQuestions = data.optLong("pendingQuestions")?.toInt()?.coerceAtLeast(0) ?: 0,
    projectName = data.optString("projectName")?.takeIf { it.isNotBlank() },
    dispatchAlert = data.optString("dispatchAlert")?.takeIf { it.isNotBlank() },
    parentId = data.optString("parentId")?.takeIf { it.isNotBlank() },
)
