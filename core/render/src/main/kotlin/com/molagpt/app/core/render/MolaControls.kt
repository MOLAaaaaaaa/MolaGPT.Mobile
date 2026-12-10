package com.molagpt.app.core.render

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.absoluteValue

/*
 * 跨模块复用的轻量通用控件（侧边栏会话列表、模型选择器、账户页等共用）。
 * 尺寸、圆角与色彩令牌集中于此，避免各功能页各自画出一套风格。
 */

/**
 * 单行搜索输入栏：12dp 圆角、`surfaceContainer` 浅底、聚焦时 1dp 主色边框。
 * 有输入时右侧显示清除键；无输入且提供 [trailing] 时在相同位置展示尾随图标（如刷新）。
 */
@Composable
fun MolaSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    contentDescription: String = placeholder,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(shape)
            .background(colors.surfaceContainer)
            .then(if (focused) Modifier.border(1.dp, colors.primary, shape) else Modifier)
            .padding(start = 12.dp, end = if (query.isNotEmpty() || trailing != null) 6.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused }
                .semantics { this.contentDescription = contentDescription },
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = { onQueryChange("") }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "清除搜索",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else if (trailing != null) {
            Box(
                modifier = Modifier.size(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                trailing()
            }
        }
    }
}

/**
 * 等宽分段标签栏：浅色轨道 + 亮面滑块，一行放下全部选项，不横向滚动。
 *
 * 选中态是同一块滑块在分段间移动；分段本身不带按压水波纹，文字颜色随滑块覆盖比例过渡，
 * 字重固定避免切换时宽度跳动。传入 [pagerPosition] 时滑块跟随 HorizontalPager 实时移动。
 */
@Composable
fun SegmentedTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    pagerPosition: Float? = null,
) {
    if (labels.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val clampedIndex = selectedIndex.coerceIn(0, labels.lastIndex)
    val thumbShape = RoundedCornerShape(8.dp)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceContainer)
            .padding(3.dp),
    ) {
        val segmentWidth = maxWidth / labels.size
        val animatedOffset by animateDpAsState(
            targetValue = segmentWidth * clampedIndex,
            animationSpec = MolaMotion.spatialSettle(),
            label = "segmented-tab-thumb",
        )
        val thumbOffset = if (pagerPosition != null) {
            segmentWidth * pagerPosition.coerceIn(0f, labels.lastIndex.toFloat())
        } else {
            animatedOffset
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .width(segmentWidth)
                .fillMaxHeight()
                .shadow(1.dp, thumbShape)
                .background(colors.surfaceBright, thumbShape),
        )
        Row(modifier = Modifier.fillMaxSize()) {
            labels.forEachIndexed { index, label ->
                val active = index == clampedIndex
                // 文字颜色跟随滑块位置渐变：滑块盖住哪一段，哪一段才变成主色。
                val coverage = if (segmentWidth > 0.dp) {
                    1f - ((thumbOffset - segmentWidth * index) / segmentWidth).absoluteValue.coerceAtMost(1f)
                } else {
                    if (active) 1f else 0f
                }
                val textColor = lerp(colors.onSurfaceVariant, colors.primary, coverage)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = active,
                            interactionSource = null,
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        // 中英混排时按行框居中，而不是按各自字体的基线落位。
                        style = MaterialTheme.typography.labelMedium.copy(
                            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                        ),
                        color = textColor,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 轻量行内小标（顶栏阵营徽章、峰谷时段、能力标记共用）：4dp 圆角、14% 同色浅底。 */
@Composable
fun InlineBadge(
    text: String,
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Medium,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = fontWeight,
        color = color,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** 档位符号：`""`=限免，`"$"`..`"$$$$"`，null=未定价（不画）。分级由服务端决定。 */
@Composable
fun CreditSymbol(
    symbol: String?,
    modifier: Modifier = Modifier,
) {
    if (symbol == null) return
    if (symbol.isEmpty()) {
        Text(
            // 「限免」而非「免费」：免费额度池只在池子没烧完时把倍率压到 0。
            text = "限免",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = modifier,
        )
        return
    }
    Text(
        text = symbol,
        style = MaterialTheme.typography.labelMedium,
        fontFamily = FontFamily.Monospace,
        color = when (symbol.length) {
            1 -> MaterialTheme.colorScheme.tertiary
            2 -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.error
        },
        modifier = modifier,
    )
}

/**
 * 搜索命中区间（大小写不敏感）。
 *
 * @param limit 病态输入（如单字符搜索词命中几十处）时的上限，避免堆出过多 span。
 */
fun searchMatchRanges(text: String, query: String, limit: Int = 8): List<IntRange> {
    if (query.isEmpty() || text.isEmpty()) return emptyList()
    val ranges = mutableListOf<IntRange>()
    var from = 0
    while (ranges.size < limit) {
        val index = text.indexOf(query, from, ignoreCase = true)
        if (index < 0) break
        ranges += index until (index + query.length)
        from = index + query.length
    }
    return ranges
}

/** 命中处套主题色 + 加粗；无命中时返回纯文本，非搜索态无额外样式开销。 */
@Composable
fun rememberSearchHighlighted(text: String, query: String): AnnotatedString {
    val accent = MaterialTheme.colorScheme.primary
    return remember(text, query, accent) {
        val ranges = searchMatchRanges(text, query)
        if (ranges.isEmpty()) {
            AnnotatedString(text)
        } else {
            buildAnnotatedString {
                append(text)
                val style = SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)
                ranges.forEach { range -> addStyle(style, range.first, range.last + 1) }
            }
        }
    }
}
