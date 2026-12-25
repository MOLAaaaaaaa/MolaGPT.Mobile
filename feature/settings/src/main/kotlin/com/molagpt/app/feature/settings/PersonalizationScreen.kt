package com.molagpt.app.feature.settings

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import com.molagpt.app.core.render.MolaScaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.molagpt.app.core.render.MolaTopBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.molagpt.app.core.model.ConversationStyle
import com.molagpt.app.core.model.InsightCategory
import com.molagpt.app.core.model.MemoryCandidate
import com.molagpt.app.core.model.MemoryEntry
import com.molagpt.app.core.model.MemoryRating
import com.molagpt.app.core.model.MemorySection
import com.molagpt.app.core.model.MemoryTopic
import com.molagpt.app.core.model.matchesMemoryQuery
import com.molagpt.app.core.render.ImeDismissBackHandler
import com.molagpt.app.core.render.MolaSearchField
import com.molagpt.app.core.render.SegmentedTabs

// 语义色、分节小标题、TagChip、预算行等共享零件见 MemoryComponents.kt（与本地记忆页共用）。

/** 服务端 add/update 的文本长度上限。 */
private const val MEMORY_TEXT_MAX = 300

private fun ratingColor(r: MemoryRating): Color = when (r) {
    MemoryRating.AGREE -> Cgreen
    MemoryRating.DOUBT -> Corange
    MemoryRating.REJECT -> Cred
}

/**
 * 记忆中心。从「设置 → MolaGPT 账户 → 管理个性化回答」进入。
 *
 * 分三栏展示服务端夜间「做梦管线」维护的内容，顶部搜索对三栏都生效：
 * - 记忆：待确认候选（用户裁决）→ 记忆条目（按分节分组）→ 对话风格 → 数据清除。
 *   条目最终投影成 MEMORY.md 注入 system prompt，故顶部给出 token 预算占用；
 * - 整理记录、主题档案：见 MemoryRecordViews.kt。
 *
 * 本页不单独注册返回拦截，返回行为交给 NavHost 统一处理；顶栏返回箭头仅调 [onBack]。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalizationScreen(
    viewModel: PersonalizationViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val sections by viewModel.entriesBySection.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val candidates by viewModel.candidates.collectAsStateWithLifecycle()
    val projection by viewModel.projection.collectAsStateWithLifecycle()
    val dreams by viewModel.dreams.collectAsStateWithLifecycle()
    val topics by viewModel.topics.collectAsStateWithLifecycle()
    val organizing by viewModel.organizing.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val togglingMaster by viewModel.togglingMaster.collectAsStateWithLifecycle()
    val addingEntry by viewModel.addingEntry.collectAsStateWithLifecycle()
    val style by viewModel.style.collectAsStateWithLifecycle()
    val styleDirty by viewModel.styleDirty.collectAsStateWithLifecycle()
    val savingStyle by viewModel.savingStyle.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.clearMessage() }
    }

    val now = remember { System.currentTimeMillis() / 1000L }

    var showPrivacy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MemoryEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<ConfirmAction?>(null) }
    var entriesExpanded by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(MemoryTab.ENTRIES) }
    var query by rememberSaveable { mutableStateOf("") }

    // 键盘弹着时返回先收键盘，不退页面（三星等未启用预测式返回的机型会穿透到 NavHost）。
    ImeDismissBackHandler()

    MolaScaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        topBar = {
            MolaTopBar(
                title = { Text("记忆中心") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { showPrivacy = true }) { Text("隐私说明") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(inner)
                .padding(horizontal = 14.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MasterToggleCard(enabled, togglingMaster, viewModel::setEnabled)

            MolaSearchField(
                query = query,
                onQueryChange = { query = it },
                placeholder = "搜索记忆、整理记录和主题",
                modifier = Modifier.padding(top = 6.dp),
            )
            SegmentedTabs(
                labels = remember { MemoryTab.entries.map { it.label } },
                selectedIndex = tab.ordinal,
                onSelect = { tab = MemoryTab.entries[it] },
                modifier = Modifier.padding(top = 4.dp),
            )

            val searching = query.isNotBlank()
            when (tab) {
                MemoryTab.ENTRIES -> {
                    val shownCandidates = candidates.filter { matchesMemoryQuery(query, it.text, it.quote) }
                    val shownSections = sections.mapNotNull { (section, list) ->
                        list.filter { e -> matchesMemoryQuery(query, e.text, *e.sources.map { it.title }.toTypedArray()) }
                            .takeIf { it.isNotEmpty() }
                            ?.let { section to it }
                    }
                    // —— 待确认候选：夜间管线抽出但证据不足，交给用户裁决 ——
                    if (shownCandidates.isNotEmpty()) {
                        SectionHeader(title = "待确认 · ${shownCandidates.size}")
                        shownCandidates.forEach { c ->
                            CandidateCard(
                                candidate = c,
                                now = now,
                                onAccept = { viewModel.acceptCandidate(c) },
                                onDismiss = { viewModel.dismissCandidate(c.id) },
                            )
                        }
                    }

                    // —— 记忆条目 ——
                    SectionHeader(
                        title = "记忆条目",
                        trailing = { RefreshButton(spinning = refreshing, onClick = viewModel::refresh) },
                    )
                    when {
                        loading -> LoadingEntries()
                        entries.isEmpty() -> EmptyEntries()
                        searching && shownSections.isEmpty() -> NoSearchResult()
                        else -> {
                            if (!searching) {
                                MemoryProjectionRow(
                                    injected = projection.entries,
                                    skipped = projection.skipped,
                                    tokens = projection.tokens,
                                    budget = projection.budget,
                                    overflowHint = "${projection.skipped} 条因超出预算未注入 · 删除或降低低价值记忆可让其生效",
                                )
                            }
                            // 折叠时按分节顺序取前 N 条，展开后全量分组展示；搜索时列出全部命中。
                            val visibleSections = if (searching) {
                                shownSections
                            } else if (entriesExpanded) {
                                sections
                            } else {
                                var budget = COLLAPSED_MEMORY_ENTRY_COUNT
                                sections.mapNotNull { (section, list) ->
                                    if (budget <= 0) return@mapNotNull null
                                    val take = list.take(budget)
                                    budget -= take.size
                                    section to take
                                }
                            }
                            visibleSections.forEach { (section, list) ->
                                SectionDivider(section.label, list.size)
                                list.forEach { entry ->
                                    MemoryEntryCard(
                                        entry = entry,
                                        now = now,
                                        onRate = { r ->
                                            // 再次点击已选中项 = 撤销评分。
                                            viewModel.rateEntry(entry.id, if (entry.userRating == r) null else r)
                                        },
                                        onEdit = { editing = entry },
                                        onDelete = { confirm = ConfirmAction.DeleteEntry(entry.id) },
                                    )
                                }
                            }
                            if (!searching && entries.size > COLLAPSED_MEMORY_ENTRY_COUNT) {
                                TextButton(
                                    onClick = { entriesExpanded = !entriesExpanded },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (entriesExpanded) "收起记忆条目" else "查看全部 ${entries.size} 条记忆",
                                    )
                                }
                            }
                        }
                    }
                    if (!searching) {
                        AddMemoryButton(enabled = !loading && !addingEntry, onClick = { adding = true })

                        // —— 对话风格 ——
                        SectionHeader(title = "对话风格")
                        StyleSection(
                            style = style,
                            dirty = styleDirty,
                            saving = savingStyle,
                            onToggle = viewModel::toggleStyle,
                            onCustom = viewModel::setCustomInstruction,
                            onSave = viewModel::saveStyle,
                        )

                        // —— 数据清除 ——
                        DangerZone(onClearAll = { confirm = ConfirmAction.ClearAll })

                        Text(
                            "记忆由 MolaGPT 在夜间自动整理生成，可能不完全准确；你可随时评分、修正、删除或自行添加，帮助它更懂你。",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                            color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        )
                    }
                }

                MemoryTab.DREAMS -> DreamsPanel(
                    dreams = dreams?.filter { matchesMemoryQuery(query, it.date, it.narrative) },
                    loading = loading,
                    searching = searching,
                    canOrganize = enabled && !organizing,
                    onOrganize = viewModel::organizeNow,
                    refreshButton = { RefreshButton(spinning = refreshing, onClick = viewModel::refresh) },
                )

                MemoryTab.TOPICS -> TopicsPanel(
                    topics = topics,
                    loading = loading,
                    query = query,
                    now = now,
                    onDelete = { topic, text -> confirm = ConfirmAction.DeleteTopic(topic, text) },
                    refreshButton = { RefreshButton(spinning = refreshing, onClick = viewModel::refresh) },
                )
            }
        }
    }

    if (showPrivacy) PrivacySheet(onDismiss = { showPrivacy = false })

    editing?.let { entry ->
        EditMemorySheet(
            initial = entry.text,
            onDismiss = { editing = null },
            onSave = { viewModel.updateEntry(entry.id, it); editing = null },
        )
    }

    if (adding) {
        AddMemorySheet(
            onDismiss = { adding = false },
            onSave = { text, section -> viewModel.addEntry(text, section); adding = false },
        )
    }

    confirm?.let { action ->
        ConfirmDialog(
            action = action,
            onDismiss = { confirm = null },
            onConfirm = {
                when (action) {
                    is ConfirmAction.DeleteEntry -> viewModel.deleteEntry(action.id)
                    is ConfirmAction.DeleteTopic -> viewModel.deleteTopic(action.topic.slug, action.text)
                    ConfirmAction.ClearAll -> viewModel.clearAllMemories()
                }
                confirm = null
            },
        )
    }
}

private enum class MemoryTab(val label: String) {
    ENTRIES("记忆"),
    DREAMS("整理记录"),
    TOPICS("主题档案"),
}

private sealed interface ConfirmAction {
    data class DeleteEntry(val id: String) : ConfirmAction

    /** [text] 为 null 表示删除整个主题。 */
    data class DeleteTopic(val topic: MemoryTopic, val text: String?) : ConfirmAction
    data object ClearAll : ConfirmAction
}

@Composable
private fun MasterToggleCard(
    enabled: Boolean,
    toggling: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(cs.primary.copy(alpha = 0.08f))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "个性化记忆",
                    style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (enabled) "MolaGPT 会记住关键信息，让回答更贴合你" else "已关闭 · 不再学习与使用长期记忆",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (toggling) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            }
            Switch(
                checked = enabled,
                onCheckedChange = onChange,
                enabled = !toggling,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = cs.primary,
                ),
            )
        }
    }
}

/**
 * 待确认候选卡。
 *
 * [MemoryCandidate.text] 是 LLM 规范化后的第三人称事实，[MemoryCandidate.quote] 是用户逐字原话；
 * 两者都要展示——只看改写后的文本，用户无法确认自己是否真说过这句。
 */
@Composable
private fun CandidateCard(
    candidate: MemoryCandidate,
    now: Long,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    MemoryCandidateCard(
        text = candidate.text,
        quote = candidate.quote,
        meta = "${candidate.section.label} · ${relativeDays(candidate.observedTs, now)}",
        onAccept = onAccept,
        onDismiss = onDismiss,
    )
}

@Composable
private fun MemoryEntryCard(
    entry: MemoryEntry,
    now: Long,
    onRate: (MemoryRating) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    val tier = entry.confidenceTier
    val confColor = confidenceColor(tier)
    val status = entry.status(now)

    MemoryEntryCardFrame(
        accent = confColor,
        tierLabel = tier.label,
        confidencePercent = (entry.confidence * 100).toInt(),
        text = entry.text,
        onEdit = onEdit,
        onDelete = onDelete,
    ) {
            // 标签：分类 + 状态 + 长期 / 手动 / 已过期
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                InsightCategory.fromWire(entry.category)?.let { cat ->
                    TagChip(text = cat.label, color = categoryColor(cat), filled = true)
                }
                TagChip(text = status.label, color = statusColor(status), filled = true)
                if (entry.permanent) TagChip(text = "长期", color = CblueT, filled = false)
                if (entry.userSet) TagChip(text = "手动添加", color = Cpurple, filled = false)
                if (entry.isExpired(now)) {
                    TagChip(text = "已过期", color = Cgray, filled = false)
                } else if (status.nearExpiry && !entry.permanent) {
                    TagChip(text = "即将过期", color = Corange, filled = false)
                }
            }

            RatingRow(selected = entry.userRating, onRate = onRate, modifier = Modifier.padding(top = 12.dp))

            SourceRow(entry, now, modifier = Modifier.padding(top = 10.dp))
    }
}

/** 3 档评分。再次点击已选中项 = 撤销（由调用方转成 null）。 */
@Composable
private fun RatingRow(selected: MemoryRating?, onRate: (MemoryRating) -> Unit, modifier: Modifier = Modifier) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            if (selected == null) "这条记忆准确吗？" else "已评分 · 再次点击可撤销",
            style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MemoryRating.entries.forEach { r ->
                val sel = selected == r
                val accent = ratingColor(r)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) accent.copy(alpha = 0.16f) else Color.Transparent)
                        .border(1.dp, if (sel) accent else cs.outline.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .clickable { onRate(r) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        r.label,
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        color = if (sel) accent else cs.onSurfaceVariant,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** 溯源行：这条记忆从哪来、被观察过几次、多久没被强化。 */
@Composable
private fun SourceRow(entry: MemoryEntry, now: Long, modifier: Modifier = Modifier) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    val style = androidx.compose.material3.MaterialTheme.typography.labelSmall
    FlowRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (entry.sources.isNotEmpty()) {
            val title = entry.sources.firstNotNullOfOrNull { it.title }
            val count = entry.sources.size
            Text(
                when {
                    title == null -> "来自 $count 次对话"
                    count == 1 -> "来自「$title」"
                    else -> "来自「$title」等 $count 次对话"
                },
                style = style,
                color = cs.onSurfaceVariant,
            )
        }
        if (entry.recurrence > 1) {
            Text("提及 ${entry.recurrence} 次", style = style, color = cs.onSurfaceVariant)
        }
        val ref = if (entry.lastTs > 0) entry.lastTs else entry.createdTs
        if (ref > 0) {
            Text("${relativeDays(ref, now)}更新", style = style, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun AddMemoryButton(enabled: Boolean, onClick: () -> Unit) {
    MemoryAddButton(enabled = enabled, onClick = onClick)
}

@Composable
private fun StyleSection(
    style: com.molagpt.app.core.model.StylePreferences,
    dirty: Boolean,
    saving: Boolean,
    onToggle: (ConversationStyle) -> Unit,
    onCustom: (String) -> Unit,
    onSave: () -> Unit,
) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.4f))
            .padding(16.dp),
    ) {
        Text("选择你喜欢的风格（可多选）", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = cs.onSurface)
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConversationStyle.entries.forEach { s ->
                val selected = style.hasStyle(s)
                FilterChip(
                    selected = selected,
                    onClick = { onToggle(s) },
                    label = { Text(s.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = cs.primary.copy(alpha = 0.16f),
                        selectedLabelColor = cs.primary,
                    ),
                )
            }
        }
        Text("自定义指令（可选）", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
        OutlinedTextField(
            value = style.customInstruction,
            onValueChange = onCustom,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("例如：希望你回答更直接，先给结论再展开。") },
            minLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            supportingText = {
                Text(
                    "${style.customInstruction.length}/${com.molagpt.app.core.model.StylePreferences.CUSTOM_INSTRUCTION_MAX} · 影响后续回复的语气与组织方式",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                )
            },
        )
        Button(
            onClick = onSave,
            enabled = dirty && !saving,
            modifier = Modifier.align(Alignment.End).padding(top = 10.dp),
        ) {
            if (saving) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (saving) "保存中…" else "保存风格")
        }
    }
}

/**
 * 数据清除。
 *
 * 只保留一个按钮：服务端已把「人格洞察」与「事件记忆」合并成统一的长期记忆，
 * 两个旧 action 现在指向同一处理器，再摆两个按钮会让用户以为能分别清除。
 */
@Composable
private fun DangerZone(onClearAll: () -> Unit) {
    MemoryDangerZone(
        description = "以下操作将永久删除服务器上的数据，删除后无法恢复，请谨慎操作。",
        actionSubtitle = "上方所有记忆条目与主题档案",
        onClearAll = onClearAll,
    )
}

@Composable
private fun EmptyEntries() {
    EmptyMemoryState(
        title = "还没有形成记忆",
        description = "多与 MolaGPT 对话，它会在夜间自动整理，逐渐了解你的特点与偏好；也可以直接添加你想让它记住的事。",
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrivacySheet(onDismiss: () -> Unit) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // 自带 inset 置 0，底部留白只由内容的 navigationBarsPadding 处理一次（否则全屏展开时底部多一条白条把内容顶出屏幕）。
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Text("记忆中心 · 隐私说明", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            PrivacyBlock("功能概述", "通过安全地存储和分析你的对话，让 MolaGPT 记住关键信息、理解你的偏好，提供更连贯贴心的回答，并在多设备间无缝衔接。")
            PrivacyBlock(
                "学习机制",
                "每晚分三步：先从你的消息中抽取候选事实，再聚类反思、与既有记忆比对后写入长期记忆，每周还会做一次全库整理（合并近义、清理过期）。" +
                    "只从你说的话里学习，不会把 AI 的回复当成事实；计划到期后会改写成过去的事。",
            )
            PrivacyBlock(
                "记忆如何生效",
                "长期记忆，以及近 30 天内最多 20 个对话的日期、标题和部分原话，会随提问一并发送给你所选模型的提供商，" +
                    "角色扮演和含敏感信息的内容除外。需要当时的细节时，MolaGPT 会查找你的历史对话。",
            )
            PrivacyBlock("你的控制权", "随时启停总开关；证据不足的事实会先问过你再记；每条记忆可评分、修正或单独删除；也可一键清空服务器上的全部记忆。" +
                "在对话里可以直接让 MolaGPT 记住或忘记某件事，7 天内可以撤销；删除对话时，只由它产生的记忆会一并删除。")
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(13.dp)).background(cs.primary.copy(alpha = 0.1f)).padding(13.dp),
            ) {
                Text(
                    "隐私承诺：严格遵循「数据最小化」与「用户可控」原则，健康、信仰、证件和联系方式等敏感信息不会进入长期记忆。",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(top = 8.dp)) { Text("关闭") }
        }
    }
}

@Composable
private fun PrivacyBlock(title: String, body: String) {
    Column(modifier = Modifier.padding(top = 16.dp)) {
        Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleSmall, color = androidx.compose.material3.MaterialTheme.colorScheme.primary)
        Text(body, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditMemorySheet(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        // 键盘弹着时返回先收键盘，不关弹层（丢输入内容）。
        ImeDismissBackHandler()
        Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            Text("调整记忆", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            Text(
                "若你觉得 MolaGPT 记得不够准确，可在此修正。修改后它会按新的描述调整回答。",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= MEMORY_TEXT_MAX) text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("请输入你认为更准确的描述…") },
                minLines = 3,
                supportingText = {
                    Text("${text.length}/$MEMORY_TEXT_MAX", style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                },
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = { onSave(text) }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f)) { Text("保存修改") }
            }
        }
    }
}

/** 手动添加记忆。分节由用户选（服务端可能按内容改判并回落到推导值）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddMemorySheet(onDismiss: () -> Unit, onSave: (String, MemorySection) -> Unit) {
    var text by remember { mutableStateOf("") }
    var section by remember { mutableStateOf(MemorySection.CONTEXT) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        ImeDismissBackHandler()
        Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            Text("添加记忆", style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
            Text(
                "写下你希望 MolaGPT 长期记住的事。它会被整理成简洁的事实并在后续对话中生效。",
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= MEMORY_TEXT_MAX) text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("例如：我在做一个 Android 记忆管理应用。") },
                minLines = 3,
                supportingText = {
                    Text("${text.length}/$MEMORY_TEXT_MAX", style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                },
            )
            Text(
                "归入分节",
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MemorySection.entries.forEach { s ->
                    FilterChip(
                        selected = section == s,
                        onClick = { section = s },
                        label = { Text(s.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            selectedLabelColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                        ),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(onClick = { onSave(text, section) }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f)) { Text("添加") }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(action: ConfirmAction, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val (title, msg) = when (action) {
        is ConfirmAction.DeleteEntry -> "删除此记忆" to "确定删除这条记忆吗？删除后 MolaGPT 将不再基于它回答，且不会再次学习到相同内容。"
        is ConfirmAction.DeleteTopic ->
            if (action.text != null) "删除这条内容" to "确定删除吗？删除后 MolaGPT 不会再从旧对话中学到同一内容。"
            else "删除主题「${action.topic.title}」" to "其中 ${action.topic.items.size} 条内容会一并删除，也不会再从旧对话中学回。"
        ConfirmAction.ClearAll -> "清除全部记忆" to "将永久删除服务器上的全部长期记忆与主题档案，此操作不可撤销。"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(msg) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("确认删除", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 刷新按钮：刷新中持续旋转（复用 animation.core 的无限过渡）。InfiniteTransition 无条件创建，仅按状态决定是否应用旋转角。 */
@Composable
private fun RefreshButton(spinning: Boolean, onClick: () -> Unit) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "refresh")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing)),
        label = "refreshAngle",
    )
    TextButton(onClick = onClick, enabled = !spinning) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(16.dp).rotate(if (spinning) spin else 0f),
        )
        Spacer(Modifier.width(6.dp))
        Text(if (spinning) "刷新中…" else "刷新")
    }
}
