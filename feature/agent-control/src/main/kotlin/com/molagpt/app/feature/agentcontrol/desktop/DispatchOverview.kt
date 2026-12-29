package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.render.RemoteConversationLogos

@Composable
internal fun DispatchOverview(tasks: List<RemoteAgent>, inspect: (RemoteAgent) -> Unit) {
    var expanded by rememberSaveable(tasks.first().id) { mutableStateOf(true) }
    var graph by rememberSaveable(tasks.first().id) { mutableStateOf(tasks.size <= 5) }
    var chosen by rememberSaveable(tasks.first().id) { mutableStateOf(false) }
    val showGraph = graph && (chosen || tasks.size <= 5)
    val cs = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val colors = tasks.map {
        when {
            it.reportAlert -> Color(0xFFC27A23)
            it.status in listOf("failed", "interrupted", "unknown") -> cs.error
            it.needsAttention -> Color(0xFFC27A23)
            it.status == "completed" -> Color(0xFF35926F)
            it.isRunning -> cs.primary
            else -> cs.onSurfaceVariant
        }
    }
    Column(Modifier.fillMaxWidth().border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(start = 2.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            ) {
                Icon(if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("已委派 ${tasks.size} 个任务")
            }
            Text("${tasks.count { it.status !in listOf("running", "queued", "waiting") }} 已结束",
                Modifier.weight(1f), style = type.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
            if (expanded) TextButton(onClick = { graph = !showGraph; chosen = true }) { Text(if (showGraph) "列表" else "关系图") }
        }
        if (expanded) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showGraph) {
                Text("主对话", style = type.labelMedium)
                Canvas(Modifier.width(38.dp).height((tasks.size * 66 - 6).dp)) {
                    colors.forEachIndexed { i, color ->
                        val y = (30 + i * 66).dp.toPx()
                        val w = size.width
                        drawPath(Path().apply {
                            moveTo(0f, center.y)
                            cubicTo(w * .6f, center.y, w * .4f, y, w, y)
                        }, color, style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tasks.forEachIndexed { i, task ->
                    val tint = colors[i]
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
                        .border(1.dp, if (showGraph) tint.copy(alpha = .5f) else cs.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable { inspect(task) }.padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        RemoteConversationLogos(task.engine, emptyList())
                        Column(Modifier.weight(1f)) {
                            Text(task.title, style = type.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (task.reportAlert) task.reportText.orEmpty() else listOfNotNull(task.engine,
                                if (!showGraph) task.reportMode else null).joinToString(" · "),
                                color = if (task.reportAlert) tint else cs.onSurfaceVariant,
                                style = type.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(if (task.reportAlert) "需关注" else task.stateText, color = tint, style = type.labelSmall)
                    }
                }
            }
        }
    }
}
