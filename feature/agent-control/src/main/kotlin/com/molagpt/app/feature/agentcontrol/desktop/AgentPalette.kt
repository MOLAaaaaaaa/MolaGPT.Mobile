package com.molagpt.app.feature.agentcontrol.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 状态标签用色：前景与软底色。 */
internal data class AgentPalette(
    val green: Color, val greenSoft: Color,
    val blue: Color, val blueSoft: Color,
    val amber: Color, val amberSoft: Color,
)

@Composable
internal fun agentPalette(): AgentPalette {
    // 跟随 App 主题（themeMode），不要看系统 isSystemInDarkTheme：
    // 用户选「深色」而系统仍是浅色时，软底色会错用浅色粉/绿，状态卡在夜间页里刺眼且字看不清。
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (dark) {
        AgentPalette(
            green = Color(0xFF68C598), greenSoft = Color(0xFF18352A),
            blue = Color(0xFF8FB5FF), blueSoft = Color(0xFF1D2B44),
            amber = Color(0xFFE6B45F), amberSoft = Color(0xFF3B2C16),
        )
    } else {
        AgentPalette(
            green = Color(0xFF23865F), greenSoft = Color(0xFFE6F5EF),
            blue = Color(0xFF3F74C8), blueSoft = Color(0xFFE9F0FB),
            amber = Color(0xFFA56A1B), amberSoft = Color(0xFFFFF4DF),
        )
    }
}

@Composable
internal fun Pill(text: String, fg: Color, bg: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(999.dp)).background(bg).padding(horizontal = 9.dp, vertical = 3.dp),
    ) { Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = fg) }
}

/** 显示器图标（Canvas 绘制，替代 emoji）。 */
@Composable
internal fun MonitorIcon(tint: Color, dimen: Dp = 22.dp) {
    Canvas(Modifier.size(dimen)) {
        val w = size.width
        val h = size.height
        val sw = 2.dp.toPx()
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.20f),
            size = Size(w * 0.76f, h * 0.46f),
            cornerRadius = CornerRadius(3.dp.toPx()),
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(tint, Offset(w * 0.5f, h * 0.66f), Offset(w * 0.5f, h * 0.80f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.34f, h * 0.84f), Offset(w * 0.66f, h * 0.84f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}
