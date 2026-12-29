package com.molagpt.app.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import com.molagpt.app.core.render.RemoteAgentIcon
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * 固化格式的 Promo 卡：视觉头图 + 徽标 + 标题 + 说明 + 要点 + 单个主按钮。
 * 下期换内容只换数据，不换布局；布局要变另外起格式版本。
 */
data class PromoCard(
    val id: String,
    val icon: ImageVector,
    val badge: String,
    val kicker: String,
    val title: String,
    val body: String,
    val highlights: List<String>,
    val primaryLabel: String,
    val footerNote: String? = null,
    val minCompletedTurns: Int = 0,
)

object BuiltInPromos {
    /** 当前版本只展示本期功能介绍。 */
    val RemoteAgentsV1 = PromoCard(
        id = "remote-agents-v1",
        icon = Icons.Filled.Computer,
        badge = "NEW",
        kicker = "远程控制",
        title = "在手机上管理编程任务",
        body = "连接电脑后，你可以在手机上继续 Codex 和 Claude\u00a0Code 的对话。",
        highlights = listOf(
            "查看任务进度、回复提问、处理审批请求",
            "任务在电脑上运行，需在电脑端为每个 Agent 单独授权",
        ),
        primaryLabel = "查看电脑",
    )

    /** 里程碑（累计完成 5 轮对话）：GitHub Star 引导。 */
    val GitHubStarV1 = PromoCard(
        id = "github-star-v1",
        icon = Icons.Filled.Star,
        badge = "GITHUB",
        kicker = "开源项目",
        title = "觉得 MolaGPT 好用？",
        body = "MolaGPT Android 已在 GitHub 开源。如果它对你有帮助，欢迎点亮一颗 Star。",
        highlights = listOf(
            "开源透明，支持自有 API Key、记忆与本地工具",
            "每一颗 Star 都能让更多人发现这个项目",
        ),
        primaryLabel = "前往 GitHub Star",
        minCompletedTurns = 5,
    )

    /** 里程碑（累计完成 15 轮对话）：项目支持引导。 */
    val AfdianSupportV1 = PromoCard(
        id = "afdian-support-v1",
        icon = Icons.Filled.Favorite,
        badge = "SUPPORT",
        kicker = "支持项目",
        title = "支持 MolaGPT 持续维护",
        body = "如果 MolaGPT 对你有帮助，欢迎支持服务器、模型 API 与后续开发。",
        highlights = listOf(
            "¥6 / 月：基础支持者权益，含对应模型和每日额度",
            "¥66 / 月：支持者权益，含对应模型和每日额度",
        ),
        primaryLabel = "查看支持方案",
        minCompletedTurns = 15,
    )

    val all = listOf(RemoteAgentsV1, GitHubStarV1, AfdianSupportV1)
}

/** Promo 卡底部弹窗：X / 手势 / 点遮罩关闭都算已读，由调用方落库。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PromoCardSheet(
    card: PromoCard,
    onPrimary: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
        containerColor = cs.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .background(
                        Brush.linearGradient(
                            listOf(cs.primaryContainer, cs.secondaryContainer),
                        ),
                    ),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    drawCircle(
                        color = Color.White.copy(alpha = 0.35f),
                        radius = h * 0.62f,
                        center = Offset(w * 0.5f, h * 0.42f),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.22f),
                        radius = h * 0.30f,
                        center = Offset(w * 0.82f, h * 0.30f),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.28f),
                        radius = h * 0.10f,
                        center = Offset(w * 0.20f, h * 0.30f),
                    )
                    rotate(degrees = -18f) {
                        drawOval(
                            color = Color.White.copy(alpha = 0.55f),
                            topLeft = Offset(w * 0.18f, h * 0.18f),
                            size = Size(w * 0.64f, h * 0.52f),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = if (card == BuiltInPromos.RemoteAgentsV1) 132.dp else 72.dp, height = 72.dp)
                        .clip(CircleShape)
                        .background(
                            Color.White.copy(alpha = 0.65f),
                        ),
                ) {
                    if (card == BuiltInPromos.RemoteAgentsV1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            RemoteAgentIcon("Codex", Modifier.size(38.dp))
                            RemoteAgentIcon("Claude Code", Modifier.size(38.dp))
                        }
                    } else Icon(
                        card.icon,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(38.dp),
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(cs.surface.copy(alpha = 0.75f)),
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = card.badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimaryContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(cs.primaryContainer)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = card.kicker,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                    )
                }
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
                Text(
                    text = card.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                card.highlights.forEach { item ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Button(
                    onClick = onPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                ) { Text(card.primaryLabel) }
                card.footerNote?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
