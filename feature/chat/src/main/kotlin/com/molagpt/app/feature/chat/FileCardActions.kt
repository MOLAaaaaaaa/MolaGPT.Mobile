package com.molagpt.app.feature.chat

import androidx.compose.runtime.compositionLocalOf
import com.molagpt.app.core.model.FileInfo

/** 文件卡片可以打开时由页面提供；[progress] 是正在下载的文件，按 id 给出进度。 */
class FileCardActions(val progress: Map<String, Float>, val open: (FileInfo) -> Unit)

val LocalFileCardActions = compositionLocalOf<FileCardActions?> { null }
