package com.molagpt.app.feature.chat

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.SlidesChatMode
import com.molagpt.app.core.network.SlidesApi
import com.molagpt.app.core.network.SlidesStyle
import com.molagpt.app.core.render.MolaLogo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal data class SlidesComposerSelection(
    val mode: SlidesChatMode,
    val styleName: String?,
    val models: Set<String>,
    val canUseStyles: Boolean = true,
)

/** 内存中已解码的风格预览与文稿封面缩略图缓存，避免页面往返时卡片先闪占位图再重解码。 */
object SlidesThumbnailCache {
    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            val kb = ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt()
            return kb.coerceAtLeast(1)
        }
    }

    internal fun get(key: String): ImageBitmap? = cache.get(key)

    internal fun put(key: String, bitmap: ImageBitmap) {
        cache.put(key, bitmap)
    }

    fun clearUserEntries() {
        cache.snapshot().keys.forEach { key ->
            if (!key.startsWith("builtin:")) cache.remove(key)
        }
    }
}

/**
 * 输入区工具行的 PPT 制作激活态胶囊，与 [ReasoningChip] 共用尺寸、圆角与配色：
 * 左侧展示当前制作模式与所选风格，右侧「×」一键退出制作模式。
 */
@Composable
internal fun SlidesModeChip(
    styleName: String?,
    enabled: Boolean,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val contentColor = if (enabled) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.42f)
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(cs.primary.copy(alpha = 0.14f))
            .border(1.dp, cs.primary.copy(alpha = 0.32f), shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Slideshow,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = if (!styleName.isNullOrBlank()) "PPT · $styleName" else "制作 PPT",
                color = contentColor,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 148.dp),
            )
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(16.dp)
                .background(contentColor.copy(alpha = 0.22f)),
        )
        Box(
            modifier = Modifier
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(),
                    onClick = onExit,
                )
                .padding(start = 6.dp, end = 9.dp, top = 6.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "退出制作 PPT",
                tint = contentColor.copy(alpha = 0.8f),
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/**
 * 空对话进入 PPT 制作模式后的舞台（参考 Web 端 MolaGPT Slides）：
 * 替换普通聊天欢迎页，直接在当前舞台呈现品牌标题、内置/我的设计 16:9 画廊与「我的演示文稿」入口。
 */
@Composable
internal fun SlidesHomeStage(
    api: SlidesApi,
    selection: SlidesComposerSelection,
    gridState: LazyListState,
    contentPadding: PaddingValues,
    onPickStyle: (SlidesStyle?, Boolean) -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var styles by remember(api, selection.canUseStyles) {
        mutableStateOf(if (selection.canUseStyles) api.cachedStyles() else emptyList())
    }
    var problem by remember(api, selection.canUseStyles) { mutableStateOf<String?>(null) }
    var attempt by remember(api, selection.canUseStyles) { mutableIntStateOf(0) }
    var showPersonalTab by rememberSaveable {
        mutableStateOf(styles?.firstOrNull { it.id == selection.mode.styleId }?.builtin == false)
    }

    val selectedStyleId = selection.mode.styleId
    val brand = selection.mode.brand

    LaunchedEffect(api, selection.canUseStyles, attempt) {
        if (!selection.canUseStyles) {
            styles = emptyList()
            problem = null
            return@LaunchedEffect
        }
        val hasCached = styles != null
        if (hasCached && attempt == 0 && api.isStylesFresh()) {
            problem = null
            return@LaunchedEffect
        }
        if (!hasCached) problem = null
        try {
            val loaded = api.styles()
            styles = loaded
            problem = null
            if (loaded.firstOrNull { it.id == selectedStyleId }?.builtin == false) {
                showPersonalTab = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (styles == null) {
                problem = error.message ?: "设计暂时无法加载"
            }
        }
    }

    val allStyles = styles.orEmpty()
    val builtinStyles = remember(allStyles) { allStyles.filter { it.builtin } }
    val personalStyles = remember(allStyles) { allStyles.filterNot { it.builtin } }
    val hasPersonalTab = personalStyles.isNotEmpty()
    val chosenStyle = allStyles.firstOrNull { it.id == selectedStyleId }
    val activeList = if (showPersonalTab && hasPersonalTab) personalStyles else builtinStyles
    val rows = remember(activeList) { activeList.chunked(2) }

    LazyColumn(
        state = gridState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "slides-home-header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MolaLogo(size = 38.dp, cornerRadius = 11.dp, contentDescription = "MolaGPT")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "MolaGPT",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Slides",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Normal,
                            color = cs.onSurface,
                        )
                    }
                }
            }
        }

        if (!selection.canUseStyles) {
            item(key = "slides-home-no-styles") {
                SlidesSheetMessage(
                    message = "在下方描述演示文稿的主题和要求即可开始制作",
                    actionLabel = "我的演示文稿",
                    onAction = onOpenLibrary,
                )
            }
        } else {
            item(key = "slides-home-bar") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasPersonalTab) {
                            StyleFlatTabs(
                                showPersonal = showPersonalTab,
                                builtinCount = builtinStyles.size,
                                personalCount = personalStyles.size,
                                onSelect = { next ->
                                    if (showPersonalTab != next) {
                                        showPersonalTab = next
                                        if (gridState.firstVisibleItemIndex > 1) {
                                            scope.launch { gridState.scrollToItem(0) }
                                        }
                                    }
                                },
                            )
                        } else {
                            Text(
                                text = if (builtinStyles.isNotEmpty()) "内置设计 · ${builtinStyles.size}" else "内置设计",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button, onClick = onOpenLibrary)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "我的演示文稿",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    AnimatedVisibility(visible = chosenStyle != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = chosenStyle?.name?.let { "已选：$it" }.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "恢复自动",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onPickStyle(null, true) }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }

                            if (chosenStyle?.builtin == false) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onPickStyle(chosenStyle, !brand) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = brand, onCheckedChange = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "沿用品牌元素",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurface,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "保留原模板标识与装饰",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            when {
                problem != null -> {
                    item(key = "slides-home-error") {
                        SlidesSheetMessage(
                            message = problem.orEmpty(),
                            isError = true,
                            actionLabel = "重试",
                            onAction = { attempt++ },
                        )
                    }
                }
                styles == null -> {
                    item(key = "slides-home-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                        }
                    }
                }
                else -> {
                    itemsIndexed(
                        rows,
                        key = { idx, pair -> pair.joinToString("-") { it.id } + "-$idx" },
                    ) { _, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            pair.forEach { option ->
                                val isSelected = selectedStyleId == option.id
                                StyleGridTile(
                                    api = api,
                                    style = option,
                                    selected = isSelected,
                                    onClick = {
                                        if (isSelected) onPickStyle(null, true)
                                        else onPickStyle(option, true)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleFlatTabs(
    showPersonal: Boolean,
    builtinCount: Int,
    personalCount: Int,
    onSelect: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(
            false to if (builtinCount > 0) "内置设计 · $builtinCount" else "内置设计",
            true to if (personalCount > 0) "我的设计 · $personalCount" else "我的设计",
        ).forEach { (isPersonal, label) ->
            val active = showPersonal == isPersonal
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) cs.surfaceContainerHighest else Color.Transparent)
                    .clickable(role = Role.Tab, onClick = { onSelect(isPersonal) })
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) cs.onSurface else cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StyleGridTile(
    api: SlidesApi,
    style: SlidesStyle,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val thumbShape = RoundedCornerShape(12.dp)
    val cacheKey = api.styleThumbnailCacheKey(style)
    var bitmap by remember(cacheKey) { mutableStateOf(cacheKey?.let(SlidesThumbnailCache::get)) }

    LaunchedEffect(api, cacheKey) {
        if (bitmap != null || cacheKey == null) return@LaunchedEffect
        val bytes = api.styleThumbnail(style) ?: return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        } ?: return@LaunchedEffect
        SlidesThumbnailCache.put(cacheKey, decoded)
        bitmap = decoded
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.RadioButton, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(thumbShape)
                .background(cs.surfaceContainerLow),
        ) {
            PaletteSlidePlaceholder(colors = style.colors)
            bitmap?.let { img ->
                Image(
                    bitmap = img,
                    contentDescription = style.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            StyleColorStrip(
                colors = style.colors,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp),
            )

            // Draw selection / frame border above the thumbnail so all four edges stay crisp.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) cs.primary else cs.outlineVariant,
                        shape = thumbShape,
                    ),
            )

            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(cs.primary)
                        .border(1.5.dp, cs.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = "已选中",
                        tint = cs.onPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = style.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) cs.primary else cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (style.status.equals("draft", ignoreCase = true)) {
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "待确认",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSecondaryContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(cs.secondaryContainer)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        val desc = style.description
        val pages = style.sourcePages
        val source = style.sourceName
        val subtitle = when {
            !desc.isNullOrBlank() -> desc
            style.status.equals("draft", ignoreCase = true) -> "确认配色、字体与品牌元素"
            pages != null && pages > 0 -> "个人风格 · ${pages} 页参考"
            else -> source ?: "沿用已有文稿的设计"
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

@Composable
private fun StyleColorStrip(colors: List<String>, modifier: Modifier = Modifier) {
    val parsed = remember(colors) { colors.mapNotNull(::parseHexColor).take(5) }
    if (parsed.isEmpty()) return
    Row(modifier = modifier) {
        parsed.forEach { color ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(color),
            )
        }
    }
}

@Composable
private fun PaletteSlidePlaceholder(colors: List<String>) {
    val cs = MaterialTheme.colorScheme
    val parsed = remember(colors) { colors.mapNotNull(::parseHexColor) }
    if (parsed.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.surfaceContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Slideshow,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(22.dp),
            )
        }
        return
    }
    val bg = parsed[0]
    val fg = parsed.getOrNull(1) ?: if (isLightColor(bg)) Color(0xFF1F2429) else Color(0xFFF2F4F7)
    val accent = parsed.getOrNull(2) ?: fg
    val soft = parsed.getOrNull(3) ?: fg.copy(alpha = 0.16f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(fg.copy(alpha = 0.82f)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.48f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(fg.copy(alpha = 0.42f)),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(soft),
        )
    }
}

@Composable
internal fun SlidesSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
) {
    val cs = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(shape)
            .background(cs.surfaceContainer)
            .then(if (focused) Modifier.border(1.dp, cs.primary, shape) else Modifier)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
            cursorBrush = SolidColor(cs.primary),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = placeholder },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "清除搜索",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun SlidesSheetMessage(
    message: String,
    detail: String? = null,
    isError: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!isError) {
            Icon(
                imageVector = Icons.Outlined.Slideshow,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (isError) cs.error else cs.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

internal fun formatDeckMeta(pages: Int?, updatedAt: Long?): String {
    val time = formatUpdatedAt(updatedAt)
    return when {
        pages != null && pages > 0 && time != null -> "$pages 页 · $time"
        pages != null && pages > 0 -> "$pages 页"
        time != null -> time
        else -> "演示文稿"
    }
}

internal fun formatUpdatedAt(unixSeconds: Long?): String? {
    if (unixSeconds == null || unixSeconds <= 0L) return null
    val millis = unixSeconds * 1000L
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = millis }
    val diffMin = (now.timeInMillis - millis) / 60_000L
    if (diffMin in -5..0) return "刚刚"
    val sameYear = now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
    val sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (sameDay) return "今天 " + SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(millis))
    val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "昨天 " + SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(millis))
    return if (sameYear) {
        SimpleDateFormat("M月d日", Locale.CHINA).format(Date(millis))
    } else {
        SimpleDateFormat("yyyy/M/d", Locale.CHINA).format(Date(millis))
    }
}

private fun parseHexColor(raw: String): Color? {
    val clean = raw.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return null
    val parsed = clean.toLongOrNull(16) ?: return null
    return if (clean.length == 6) Color(0xFF000000L or parsed) else Color(parsed)
}

private fun isLightColor(color: Color): Boolean =
    (0.299f * color.red + 0.587f * color.green + 0.114f * color.blue) > 0.6f
