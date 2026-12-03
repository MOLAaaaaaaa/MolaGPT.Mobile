package com.molagpt.app.core.render.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * 聊天流内的演示文稿产物卡。
 * 视觉层级与 [HtmlFenceView] 的 `HtmlCard` 一致（12dp 圆角、单层 1dp 描边，不叠底色避免卡中卡），
 * 提供「打开」主入口和「分享 PPTX / 保存到手机」导出菜单；按下时即触发 [onPrepare] 预热 WebView。
 */
@Composable
fun SlidesCardView(
    title: String?,
    slideCount: Int?,
    exporting: Boolean = false,
    exportLabel: String? = null,
    onPrepare: () -> Unit = {},
    onOpen: () -> Unit,
    onShare: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = rememberVisualPalette()
    val shape = RoundedCornerShape(12.dp)
    val openNow by rememberUpdatedState(onOpen)
    val prepare by rememberUpdatedState(onPrepare)
    var exportMenuOpen by remember { mutableStateOf(false) }
    val displayTitle = title?.trim()?.takeIf { it.isNotEmpty() } ?: "演示文稿"
    val subtitle = when {
        exporting && !exportLabel.isNullOrBlank() -> exportLabel
        exporting -> "正在导出 PPTX…"
        slideCount != null && slideCount > 0 -> "演示文稿 · $slideCount 页"
        else -> "演示文稿"
    }
    val hasExport = onShare != null || onSave != null

    DisableSelection {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, palette.border, shape)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = { prepare() },
                        onTap = { openNow() },
                    )
                }
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Slideshow,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (exporting) palette.accent else palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasExport) {
                Box {
                    IconButton(
                        onClick = { if (!exporting) exportMenuOpen = true },
                        enabled = !exporting,
                    ) {
                        if (exporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = palette.accent,
                            )
                        } else {
                            Icon(
                                Icons.Outlined.FileDownload,
                                contentDescription = "导出演示文稿",
                                tint = palette.muted,
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = exportMenuOpen,
                        onDismissRequest = { exportMenuOpen = false },
                    ) {
                        if (onShare != null) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                text = { Text("分享 PPTX") },
                                onClick = {
                                    exportMenuOpen = false
                                    onShare()
                                },
                            )
                        }
                        if (onSave != null) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                                text = { Text("保存到手机") },
                                onClick = {
                                    exportMenuOpen = false
                                    onSave()
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            Button(
                onClick = onOpen,
                contentPadding = PaddingValues(horizontal = 14.dp),
                interactionSource = rememberSlidesPressAction(onPrepare),
                modifier = Modifier.height(36.dp),
            ) {
                Text("打开")
            }
        }
    }
}

@Composable
private fun rememberSlidesPressAction(action: () -> Unit): MutableInteractionSource {
    val source = remember { MutableInteractionSource() }
    val current by rememberUpdatedState(action)
    LaunchedEffect(source) {
        source.interactions.collect { if (it is PressInteraction.Press) current() }
    }
    return source
}
