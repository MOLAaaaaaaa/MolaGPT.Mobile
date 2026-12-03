package com.molagpt.app.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.network.SlidesDownloadProgress
import java.util.Locale

internal enum class SlidesExportAction { SHARE, SAVE }

/** 编辑器里发起的导出：标题与版本（下载当前版本或版本记录中的某一版）。 */
internal data class SlidesExportRequest(val title: String?, val revision: Int?)

internal data class ActiveSlidesExport(
    val id: String,
    val title: String,
    val progress: SlidesDownloadProgress,
    val fromEditor: Boolean,
)

internal fun formatSlidesDownloadProgress(progress: SlidesDownloadProgress): String = when (progress) {
    SlidesDownloadProgress.Preparing -> "正在准备 PPTX…"
    is SlidesDownloadProgress.Downloading -> {
        val total = progress.totalBytes
        if (total != null && total > 0L) {
            val pct = ((progress.bytesRead * 100L) / total).coerceIn(0L, 100L)
            "正在下载 $pct%"
        } else if (progress.bytesRead > 0L) {
            "正在下载 ${formatBytes(progress.bytesRead)}"
        } else {
            "正在下载 PPTX…"
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SlidesExportActionSheet(
    title: String,
    onPick: (SlidesExportAction) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Text(
                text = "选择导出方式",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SlidesExportSheetRow(
                icon = Icons.Outlined.Share,
                title = "分享 PPTX",
                subtitle = "发送到微信、WPS 等其他应用",
                onClick = { onPick(SlidesExportAction.SHARE) },
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            SlidesExportSheetRow(
                icon = Icons.Outlined.FileDownload,
                title = "保存到手机",
                subtitle = "选择本地文件夹保存 .pptx 文件",
                onClick = { onPick(SlidesExportAction.SAVE) },
            )
        }
    }
}

@Composable
private fun SlidesExportSheetRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SlidesExportProgressDialog(export: ActiveSlidesExport) {
    AlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                text = "正在导出",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    text = export.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                val progress = export.progress
                val total = (progress as? SlidesDownloadProgress.Downloading)?.totalBytes
                if (progress is SlidesDownloadProgress.Downloading && total != null && total > 0L) {
                    val ratio = (progress.bytesRead.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = formatSlidesDownloadProgress(progress),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {},
    )
}
