package com.molagpt.app.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 引用块与提问之间的格式与电脑端、网页端一致：每行加「> 」，空一行后接提问。 */
internal fun withQuote(quote: String?, text: String): String {
    if (quote.isNullOrEmpty()) return text
    return quote.lines().joinToString("\n") { if (it.isEmpty()) ">" else "> $it" } + "\n\n" + text
}

private val LeadingQuote = Regex("^((?:>[^\n]*\n)+)\n")

/** 拆出用户消息开头的引用块；没有引用时第一项为 null。 */
internal fun splitQuote(text: String): Pair<String?, String> {
    val match = LeadingQuote.find(text) ?: return null to text
    val quote = match.groupValues[1].trimEnd('\n').lines()
        .joinToString("\n") { it.removePrefix(">").removePrefix(" ") }
    return quote to text.substring(match.range.last + 1)
}

private object QuoteKey

/** 「引用」借用的那次复制写到这里：有 [capture] 时交给它，不进系统剪贴板。 */
private class CapturingClipboard(private val base: Clipboard) : Clipboard {
    var capture: ((String) -> Unit)? = null

    override suspend fun getClipEntry(): ClipEntry? = base.getClipEntry()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val target = capture ?: return base.setClipEntry(clipEntry)
        capture = null
        target(clipEntry?.clipData?.getItemAt(0)?.text?.toString().orEmpty())
    }

    override val nativeClipboard: NativeClipboard get() = base.nativeClipboard
}

/**
 * 给 [content] 里各个 SelectionContainer 的文字菜单加「引用」，[content] 需把收到的 Modifier
 * 挂在这些 SelectionContainer 的外层。
 *
 * 选中的文字只有 SelectionContainer 自己拿得到，它对外只在复制时把文字写进 LocalClipboard。
 * 所以「引用」执行同一个菜单里的「复制」（顺带清掉选区、收起菜单），再截下这次写入。
 */
@Composable
internal fun QuoteMenu(onQuote: ((String) -> Unit)?, content: @Composable (Modifier) -> Unit) {
    val base = LocalClipboard.current
    val clipboard = remember(base) { CapturingClipboard(base) }
    val currentOnQuote by rememberUpdatedState(onQuote)
    val modifier = remember(clipboard) {
        var copy: TextContextMenuItem? = null
        Modifier
            .appendTextContextMenuComponents {
                copy = null
                item(QuoteKey, "引用") {
                    clipboard.capture = { text -> if (text.isNotBlank()) currentOnQuote?.invoke(text) }
                    checkNotNull(copy).onClick(this)
                }
            }
            // 复制排在引用前面：先记下本次菜单的复制项，没有复制时引用也不显示。
            .filterTextContextMenuComponents { component ->
                when (component.key) {
                    TextContextMenuKeys.CopyKey -> {
                        copy = component as? TextContextMenuItem
                        true
                    }
                    QuoteKey -> copy != null && currentOnQuote != null
                    else -> true
                }
            }
    }
    CompositionLocalProvider(LocalClipboard provides clipboard) { content(modifier) }
}

/** 输入框上方待发送的引用。 */
@Composable
internal fun ComposerQuoteCard(quote: String, onClear: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colorScheme.primary.copy(alpha = 0.06f))
            .padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .padding(vertical = 8.dp)
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(colorScheme.primary.copy(alpha = 0.4f)),
        )
        Text(
            text = quote.replace(Regex("\\s+"), " "),
            style = MaterialTheme.typography.bodyMedium,
            color = colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
        )
        Icon(
            imageVector = Icons.Filled.Close,
            contentDescription = "取消引用",
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(4.dp)
                .clip(CircleShape)
                .clickable(onClick = onClear)
                .padding(8.dp)
                .size(16.dp),
        )
    }
}
