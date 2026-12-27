package com.molagpt.app.core.render

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.FileChange

/**
 * 文件改动，每个文件一块：路径、增删行数和差异。
 * [maxDiffHeight] 限制单个差异的高度，超出在块内滚动；外层自己会滚动时传 [Dp.Unspecified]。
 */
@Composable
fun FileChangesView(changes: List<FileChange>, modifier: Modifier = Modifier, maxDiffHeight: Dp = 320.dp) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        changes.forEach { FileChangeBlock(it, maxDiffHeight) }
    }
}

@Composable
private fun FileChangeBlock(change: FileChange, maxDiffHeight: Dp) {
    val cs = MaterialTheme.colorScheme
    val colors = diffColors()
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, cs.outlineVariant.copy(alpha = 0.7f), shape)) {
        Row(
            Modifier.fillMaxWidth().background(cs.surfaceVariant.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                change.movedTo?.let { "${change.path} → $it" } ?: change.path,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            val kind = when (change.kind) {
                "add" -> "新增"
                "delete" -> "删除"
                else -> null
            }
            if (kind != null) Text(kind, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            Text("+${change.added}", style = MaterialTheme.typography.labelSmall, color = colors.added)
            Text("−${change.removed}", style = MaterialTheme.typography.labelSmall, color = colors.removed)
        }
        val diff = change.diff
        when {
            diff == null -> Text(
                "差异请在电脑上查看",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
            diff.isNotBlank() -> Box(
                if (maxDiffHeight == Dp.Unspecified) Modifier
                else Modifier.heightIn(max = maxDiffHeight).verticalScroll(rememberScrollState()),
            ) { DiffText(diff, colors) }
        }
    }
}

/** 整段差异是一个文本，行底色按排版结果画在它后面，铺满可见宽度，不随横向滚动移动。 */
@Composable
private fun DiffText(diff: String, colors: DiffColors) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val lines = remember(diff) { diff.replace("\r", "").trimEnd('\n').split('\n') }
    val text = remember(lines, muted) {
        buildAnnotatedString {
            lines.forEachIndexed { index, line ->
                if (index > 0) append('\n')
                if (line.startsWith("@@")) withStyle(SpanStyle(color = muted)) { append(line) } else append(line)
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Box(
        Modifier
            .padding(vertical = 6.dp)
            .fillMaxWidth()
            .drawBehind {
                val result = layout ?: return@drawBehind
                for (index in 0 until minOf(result.lineCount, lines.size)) {
                    val color = when (lines[index].firstOrNull()) {
                        '+' -> colors.addedLine
                        '-' -> colors.removedLine
                        else -> continue
                    }
                    val top = result.getLineTop(index)
                    drawRect(color, Offset(0f, top), Size(size.width, result.getLineBottom(index) - top))
                }
            }
            .horizontalScroll(rememberScrollState()),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            softWrap = false,
            onTextLayout = { layout = it },
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

/** 命令、终端输出这类原样文本。[wrap] 为 false 时保留原来的行，横向滚动。 */
@Composable
fun PlainOutputView(text: String, modifier: Modifier = Modifier, wrap: Boolean = false, maxHeight: Dp = 320.dp) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.5f))
            .then(if (maxHeight == Dp.Unspecified) Modifier else Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()))
            .then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState())),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            color = cs.onSurface,
            softWrap = wrap,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

private class DiffColors(val added: Color, val addedLine: Color, val removed: Color, val removedLine: Color)

@Composable
private fun diffColors(): DiffColors =
    // 跟随应用主题，不看系统深浅色。
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
        DiffColors(Color(0xFF68C598), Color(0xFF18352A), Color(0xFFFF8D89), Color(0xFF3A1918))
    } else {
        DiffColors(Color(0xFF23865F), Color(0xFFE6F5EF), Color(0xFFC2413D), Color(0xFFFDEBEA))
    }
