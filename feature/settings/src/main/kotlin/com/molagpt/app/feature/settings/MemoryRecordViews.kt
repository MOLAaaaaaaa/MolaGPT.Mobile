package com.molagpt.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.DreamRecord
import com.molagpt.app.core.model.MemoryTopic

/** 整理记录：每次夜间或手动整理做了什么。[dreams] 为 null 表示没读到。 */
@Composable
internal fun DreamsPanel(
    dreams: List<DreamRecord>?,
    loading: Boolean,
    searching: Boolean,
    canOrganize: Boolean,
    onOrganize: () -> Unit,
    refreshButton: @Composable () -> Unit,
) {
    SectionHeader(title = "整理记录") {
        TextButton(onClick = onOrganize, enabled = canOrganize) { Text("立即整理") }
        refreshButton()
    }
    when {
        dreams == null -> if (loading) LoadingEntries() else ReadFailed()
        dreams.isEmpty() && searching -> NoSearchResult()
        dreams.isEmpty() -> EmptyMemoryState(title = "还没有整理记录", description = "首次整理完成后会显示在这里。")
        else -> dreams.forEach { DreamCard(it) }
    }
}

@Composable
private fun DreamCard(dream: DreamRecord) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.4f))
            .padding(16.dp),
    ) {
        Text(
            dream.date,
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            dream.narrative,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (dream.changes.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                dream.changes.forEach { (label, count) ->
                    TagChip(text = "$label $count", color = changeColor(label), filled = true)
                }
            }
        }
    }
}

private fun changeColor(label: String): Color = when (label) {
    "新增" -> Cgreen
    "强化" -> CblueT
    "更新" -> Cpurple
    "失效" -> Cred
    "清理" -> Ccyan
    else -> Cgray
}

/** 主题档案。[topics] 为 null 表示没读到；[onDelete] 的 text 为 null 时删除整个主题。 */
@Composable
internal fun TopicsPanel(
    topics: List<MemoryTopic>?,
    loading: Boolean,
    query: String,
    now: Long,
    onDelete: (topic: MemoryTopic, text: String?) -> Unit,
    refreshButton: @Composable () -> Unit,
) {
    SectionHeader(title = "主题档案", trailing = refreshButton)
    when {
        topics == null -> if (loading) LoadingEntries() else ReadFailed()
        topics.isEmpty() -> EmptyMemoryState(
            title = "还没有主题档案",
            description = "长期聊到的话题会在整理时归档，聊到相关内容时 MolaGPT 会想起来。",
        )
        else -> {
            var openSlug by rememberSaveable { mutableStateOf<String?>(null) }
            val shown = topics.mapNotNull { topic -> topic.filtered(query)?.let { topic to it } }
            if (shown.isEmpty()) NoSearchResult()
            shown.forEach { (topic, matched) ->
                // 只命中部分条目时直接展开；此时看不到全部内容，不提供整题删除。
                val partial = matched !== topic
                TopicCard(
                    topic = matched,
                    now = now,
                    expanded = partial || openSlug == topic.slug,
                    onToggle = { openSlug = if (openSlug == topic.slug) null else topic.slug },
                    onDeleteItem = { onDelete(topic, it) },
                    onDeleteTopic = if (partial) null else ({ onDelete(topic, null) }),
                )
            }
        }
    }
}

@Composable
private fun TopicCard(
    topic: MemoryTopic,
    now: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    onDeleteItem: (String) -> Unit,
    onDeleteTopic: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(topic.title, style = type.titleSmall, color = cs.onSurface, fontWeight = FontWeight.SemiBold)
                if (!expanded) {
                    Text(
                        topic.items.firstOrNull()?.text.orEmpty(),
                        style = type.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Text(
                    "${topic.items.size} 条 · ${relativeDays(topic.updatedTs, now)}更新",
                    style = type.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp).rotate(if (expanded) 180f else 0f),
            )
        }
        if (expanded) {
            topic.items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.text, style = type.bodyMedium, color = cs.onSurface)
                        Text(
                            item.date,
                            style = type.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    IconButton(onClick = { onDeleteItem(item.text) }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "删除",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            onDeleteTopic?.let {
                TextButton(onClick = it, modifier = Modifier.align(Alignment.End).padding(end = 6.dp, bottom = 4.dp)) {
                    Text("删除整个主题", color = cs.error)
                }
            }
        }
    }
}

@Composable
internal fun NoSearchResult() {
    Notice("没有找到相关内容")
}

@Composable
private fun ReadFailed() {
    Notice("暂时无法读取，请稍后刷新")
}

@Composable
private fun Notice(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp).wrapContentWidth(),
    )
}
