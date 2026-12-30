package com.molagpt.app.core.model

/**
 * 手机远控电脑上的 MolaGPT 对话（Work / BYOK）。协议见 `docs/desktop-remote-design.md`。
 * 对话内容只在电脑上，这里的类型都是电脑发来的投影。
 */
data class DesktopInfo(
    val machineId: String,
    val machineName: String,
    val appVersion: String,
    val online: Boolean,
    val lastSeenAtMs: Long,
    val conversations: List<DesktopConversation>,
)

data class DesktopConversation(
    val id: String,
    val title: String,
    val modelLabel: String?,
    val providerLabel: String?,
    val updatedAtMs: Long,
    val busy: Boolean,
    val pendingApprovals: Int,
    /** Work 主 Agent 正在等待回答的组数（0 或 1）；旧版电脑不下发，缺省 0。 */
    val pendingQuestions: Int = 0,
    val pendingQuestionId: String? = null,
    /** 所属项目；不属于任何项目或旧版电脑为 null。 */
    val projectName: String? = null,
    val parentId: String? = null,
    val dispatchAlert: String? = null,
)

/** 输入按最近活动排序。父子组占用最新一条的位置，搜索或分页不含父项时子项独立展示。 */
fun <T> List<T>.desktopFamilies(id: (T) -> String, parent: (T) -> String?): List<List<T>> {
    val roots = filter { parent(it) == null }.associateBy(id)
    return groupBy { parent(it)?.takeIf(roots::containsKey) ?: id(it) }.map { (key, rows) ->
        val root = roots[key]
        if (root == null || rows.size == 1) rows else listOf(root) + rows.filter { it !== root }
    }
}

fun List<DesktopConversation>.childSummary(alert: String? = null): String {
    if (isEmpty()) return ""
    val waiting = count { it.pendingApprovals > 0 || it.pendingQuestions > 0 }
    val running = count { it.busy }
    return when {
        waiting > 0 -> "$waiting 待处理"
        alert != null -> alert
        running > 0 -> "$running 运行中"
        else -> size.toString()
    }
}

fun desktopThreadTitle(title: String, parentId: String?, nested: Boolean): String = when {
    nested -> title
    parentId != null -> "子任务 · $title"
    else -> title
}

/** 手机对电脑交互式问答提案的 v1 能力声明字段。 */
const val DESKTOP_USER_QUESTIONS_V1 = "userQuestionsV1"

enum class UserQuestionTimeoutPolicy(val wireValue: String) {
    DELEGATED("delegated"),
    SKIPPED("skipped");

    companion object {
        fun fromWire(value: String?): UserQuestionTimeoutPolicy? = entries.firstOrNull { it.wireValue == value }
    }
}

enum class UserQuestionAnswerStatus(val wireValue: String) {
    ANSWERED("answered"),
    SKIPPED("skipped"),
    DELEGATED("delegated");

    companion object {
        fun fromWire(value: String?): UserQuestionAnswerStatus? = entries.firstOrNull { it.wireValue == value }
    }
}

/** 电脑上 Work 主 Agent 发起的一组交互式问题；全部时间为电脑 UTC Unix 毫秒。 */
data class PendingUserQuestion(
    val conversationId: String,
    val requestId: String,
    val createdAtMs: Long,
    val deadlineAtMs: Long,
    val timeoutPolicy: UserQuestionTimeoutPolicy,
    val questions: List<UserQuestion>,
)

data class UserQuestion(
    val id: String,
    val header: String? = null,
    val question: String,
    val options: List<UserQuestionOption> = emptyList(),
    /** 仅当有预设选项时可能为 true；缺省为单选，纯文本题不能多选。 */
    val multiSelect: Boolean = false,
)

data class UserQuestionOption(
    val id: String,
    val label: String,
    val description: String? = null,
    val recommended: Boolean = false,
)

/** 手机提交的答案；不包含来源、摘要或本地草稿。 */
data class UserQuestionAnswer(
    val id: String,
    val status: UserQuestionAnswerStatus,
    val selectedIds: List<String> = emptyList(),
    val custom: String? = null,
)

data class UserQuestionAnswerResult(
    val id: String,
    val status: UserQuestionAnswerStatus,
    val selectedIds: List<String> = emptyList(),
    val selectedLabels: List<String> = emptyList(),
    val custom: String? = null,
)

/** 工具交回原调用的成功结果，用于历史只读展示。 */
data class UserQuestionToolResult(
    val source: String,
    val answers: List<UserQuestionAnswerResult>,
)

/** 电脑发来的一条待审批。 */
data class RemoteApproval(
    val requestId: String,
    val conversationId: String,
    val kind: String,
    val toolName: String,
    val displayName: String,
    val summary: String?,
    val argumentsPreview: String?,
    val codePreview: String?,
    val resolvedPath: String?,
    val capabilities: List<String>,
    val options: List<String>,
    val createdAtMs: Long,
    /** 外部 Agent 要修改的文件。 */
    val changes: List<FileChange> = emptyList(),
    /** 「本对话内允许…」的完整文案；没有时用通用文案。 */
    val sessionGrant: String? = null,
    /** 命令或参数过长，只发来了开头。 */
    val clipped: Boolean = false,
    /** 拒绝时可以附说明，对方据此继续。 */
    val acceptsNote: Boolean = false,
    val sourceConversationId: String? = null,
    val sourceTitle: String? = null,
) {
    val isPython: Boolean get() = kind == "python"
    val isAgent: Boolean get() = kind.startsWith("agent_")
    val isPlan: Boolean get() = kind == "agent_plan"
}

object RemoteApprovalDecision {
    const val ONCE = "once"
    const val SESSION = "session"
    const val DENY = "deny"
    const val PLAN = "plan"
    const val PLAN_AUTO = "plan_auto"
}

enum class DesktopLinkState { Disconnected, Connecting, Connected }

/**
 * 电脑上一个对话在手机上可调的设置：模型、网络访问、推理。能力与档位由电脑按它自己的规则给出，
 * 手机不再按本机方言表推算，两边才不会各说各话。
 */
data class RemoteSettings(
    val providerId: String,
    val modelId: String,
    val model: String,
    val provider: String,
    /** `work`、`byok` 或 `agent`。 */
    val family: String,
    val networkAvailable: Boolean,
    val networkOn: Boolean,
    /** 推理能关；常开模型为 false。 */
    val thinkingToggle: Boolean,
    val thinkingOn: Boolean,
    /** 空表示只有开关。 */
    val effortLevels: List<String>,
    val effort: String?,
    /** 电脑能收的附件；旧版电脑不收附件，为 null。 */
    val attachments: RemoteAttachmentRules? = null,
    val approval: RemoteApprovalMode? = null,
    val agentControls: Boolean = false,
    val plan: Boolean = false,
    val canBranch: Boolean = false,
    val planAvailable: Boolean = true,
    val canRetry: Boolean = true,
) {
    val isAgent: Boolean get() = family == REMOTE_FAMILY_AGENT

    val familyLabel: String get() = if (isAgent) "Agent" else "MolaGPT"

    /** 回答者的名字：外部 Agent 用它自己的名字，其内部模型另行选择。 */
    val speaker: String get() = if (isAgent) provider else model

    /** 交给输入区的模型：能力按电脑给的来。 */
    fun composerModel(): ProviderModel {
        val adjustable = thinkingToggle || effortLevels.isNotEmpty()
        return ProviderModel(
            id = modelId,
            displayName = model,
            apiUrl = "",
            supportsThinking = thinkingToggle,
            supportsReasoningEffort = effortLevels.isNotEmpty(),
            supportsToolCalling = networkAvailable,
            providerId = providerId,
            providerName = provider,
            providerKind = ProviderKind.BYOK,
            thinkingConfig = if (!adjustable) null else ThinkingConfig(
                // 没有档位时只给开关：KIMI 在档位表里就是「仅开关」。
                kind = if (effortLevels.isEmpty()) ThinkingParamKind.KIMI else ThinkingParamKind.OPENAI_REASONING_EFFORT,
                effortLevels = effortLevels,
                defaultEffort = effort ?: effortLevels.firstOrNull() ?: ThinkingKinds.MEDIUM,
                alwaysOn = !thinkingToggle,
            ),
        )
    }
}

data class RemoteApprovalMode(
    val mode: String,
    val visible: Boolean,
    val autoSelectable: Boolean,
    val reviewModel: String?,
    val reviewMissing: String?,
    /** 只作用于当前对话；为 false 时作用于电脑上的所有对话。 */
    val perConversation: Boolean = false,
    val fullSelectable: Boolean = true,
    val manualHint: String? = null,
    val fullHint: String? = null,
    val limited: Boolean = false,
) {
    val label: String get() = when (mode) {
        "auto" -> "自动审批"
        "full" -> "完全权限"
        else -> "按需审批"
    }
}

/** 外部 Agent 的 family。 */
const val REMOTE_FAMILY_AGENT = "agent"

/** 预览消息的原文字数，或仅问答工具被截短时的 question。 */
const val REMOTE_PREVIEW_KEY = "desktopTruncated"

/** 电脑上可切换到的模型，按服务商分组；外部 Agent 自成一组，[models] 是它内部的模型。 */
data class RemoteModelGroup(
    val providerId: String,
    val provider: String,
    val family: String,
    val models: List<RemoteModelChoice>,
) {
    val isAgent: Boolean get() = family == REMOTE_FAMILY_AGENT
}

data class RemoteModelChoice(val id: String, val label: String)

/**
 * 电脑按自己输入区的规则给出的附件准入。文本、PDF、Office 文档总能发送。
 *
 * @property images 模型能看图（自身支持视觉，或电脑配置了视觉代理）。
 * @property files 能收抽不出文字的二进制文件（需电脑上的 Python 工具）。
 */
data class RemoteAttachmentRules(val images: Boolean, val files: Boolean)

/**
 * 电脑上可用来新建对话的角色。头像是电脑端的图标字形，手机不显示。
 *
 * @property preview 简介或提示词首行，空表示没有提示词。
 */
data class RemotePersona(val id: String, val name: String, val preview: String = "")

/**
 * 电脑上可用来新建对话的项目。
 *
 * @property source 外部 Agent 自己记录、电脑尚未添加的项目注明来自哪个 Agent；用到时电脑才添加。
 */
data class RemoteProject(val id: String, val name: String, val source: String? = null)

/** 在电脑终端里开始的一个外部 Agent 会话，可作为对话接续。 */
data class RemoteAgentSession(val id: String, val title: String, val updatedAtMs: Long)

/** 在电脑上新建对话时的初始设置，见协议文档 §5.8。 */
data class RemoteDraftDefaults(
    val settings: RemoteSettings,
    val personaId: String?,
    val personas: List<RemotePersona>,
    /** 当前模型不能用工具、没有项目或旧版电脑为空。 */
    val projects: List<RemoteProject> = emptyList(),
)
