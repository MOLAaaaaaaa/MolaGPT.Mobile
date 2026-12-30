package com.molagpt.app.core.render

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

fun remoteAgentIcon(name: String?): Int? = when (name?.substringBefore(" · ")) {
    "Codex" -> R.drawable.agent_codex
    "Claude Code" -> R.drawable.agent_claude
    "DeepSeek Harness" -> R.drawable.agent_deepseek
    "Antigravity" -> R.drawable.agent_antigravity
    else -> null
}

@Composable
fun RemoteAgentIcon(name: String?, modifier: Modifier = Modifier) {
    val icon = remoteAgentIcon(name) ?: return
    Image(painterResource(icon), null, modifier)
}

@Composable
fun RemoteConversationLogos(leader: String?, collaborators: List<String?>, modifier: Modifier = Modifier) {
    val front = remoteAgentIcon(leader) ?: R.drawable.molagpt_logo
    val behind = collaborators.map { remoteAgentIcon(it) ?: R.drawable.molagpt_logo }
        .distinct().filterNot { it == front }.sorted()
    // 后绘制的主对话图标覆盖在其他引擎之上。
    Row(modifier, horizontalArrangement = Arrangement.spacedBy((-7).dp)) {
        (behind + front).forEachIndexed { index, icon ->
            val frame = if (index == 0) Modifier else Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surface)
            // MolaGPT 的启动图标含安全留白，主体约占画布高度的一半。
            val scale = if (icon == R.drawable.molagpt_logo) 1.85f else 1f
            Image(painterResource(icon), null, Modifier.size(21.dp).then(frame).padding(1.dp).scale(scale))
        }
    }
}

@Composable
fun DesktopThreadToggle(expanded: Boolean, count: Int, summary: String, onToggle: () -> Unit) {
    Row(
        Modifier.clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onToggle)
            .heightIn(min = 40.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
            if (expanded) "收起子任务" else "展开子任务", Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
        Text(if (expanded) count.toString() else summary,
            modifier = Modifier.widthIn(max = 84.dp), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
