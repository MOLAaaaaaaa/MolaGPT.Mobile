package com.molagpt.app.core.storage.entity

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey
import com.molagpt.app.core.storage.CloudChange

/** 会话表。 */
@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["deletedAt", "pinned", "updatedAt"]),
        Index(value = ["deletedAt", "visibleInList", "pinned", "updatedAt"]),
        Index(value = ["placeholder"]),
    ],
)
data class ConversationEntity(
    @PrimaryKey val sessionId: String,
    val title: String,
    val model: String?,
    val providerId: String? = "molagpt",
    val providerKind: String = "MOLAGPT",
    val createdAt: Long,
    val updatedAt: Long,
    val pinned: Boolean = false,
    val favorite: Boolean = false,
    val lastMessagePreview: String? = null,
    /** Local message rows known for this conversation. Kept on the conversation row so the drawer never has to probe messages. */
    val messageCount: Int = 0,
    /** True when the conversation should appear in the drawer: cloud placeholder or at least one local message. */
    val visibleInList: Boolean = false,
    /** 云同步：本地有未推送的改动（标题/消息/置顶等）。push 成功后清零。 */
    val dirty: Boolean = false,
    /** 云同步：软删墓碑时间（ms）。非空表示已删除、待向云端 push delete，确认后才硬删。 */
    val deletedAt: Long? = null,
    /**
     * 云同步「占位会话」：只同步了元数据、本地尚无消息正文（懒加载）。
     * 侧边栏照常显示；点开时才 fetch_conversation 拉消息并置回 false。登出时占位会被清理。
     */
    val placeholder: Boolean = false,
    /** 绑定的角色 id（仅 BYOK 会话有意义）。 */
    val personaId: String? = null,
    /** 会话级系统提示覆盖（预留）。 */
    val systemPrompt: String? = null,
    /** 角色与会话级提示词的合并模式 override/append（预留）。 */
    val systemPromptMode: String? = null,
    /** 本会话是否使用 BYOK 本地记忆；null = 跟随全局开关。 */
    val byokMemoryEnabled: Boolean? = null,
    /** 本会话是否允许模型检索历史对话；null = 跟随全局开关。 */
    val byokConversationRecallEnabled: Boolean? = null,
    /** 记忆整理水位线：createdAt 大于它的消息才是待整理的。0 = 从未整理。 */
    val byokMemoryWatermarkAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val localRevision: Long = 0,
    @ColumnInfo(defaultValue = "0") val syncChanges: Int = 0,
    @ColumnInfo(defaultValue = "NULL") val remoteVersion: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val bodyVersion: Long? = null,
    @ColumnInfo(defaultValue = "NULL") val bodyFingerprint: String? = null,
    @ColumnInfo(defaultValue = "NULL") val contentRev: String? = null,
    @ColumnInfo(defaultValue = "NULL") val remoteContentRev: String? = null,
    @androidx.room.Embedded(prefix = "thinking_")
    val thinking: com.molagpt.app.core.model.ConversationThinking? = null,
) {
    val needsCloudBody: Boolean
        get() = placeholder ||
            (remoteVersion != null && bodyVersion != remoteVersion) ||
            (remoteVersion != null && remoteContentRev != null && contentRev != remoteContentRev)

    val hasBodyChanges: Boolean
        get() = syncChanges and CloudChange.BODY != 0 || !placeholder && syncChanges and CloudChange.LEGACY != 0
}
