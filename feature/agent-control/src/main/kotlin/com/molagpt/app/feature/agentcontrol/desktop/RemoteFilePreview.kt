package com.molagpt.app.feature.agentcontrol.desktop

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.model.AttachmentKind
import com.molagpt.app.core.model.AttachmentMime
import com.molagpt.app.core.model.MessageFragment
import com.molagpt.app.core.render.MolaScaffold
import com.molagpt.app.core.render.MolaTopBar
import com.molagpt.app.core.render.visual.VisualExport
import com.molagpt.app.feature.chat.FragmentRenderer
import com.molagpt.app.feature.file.LocalImagePreviewUrl
import com.molagpt.app.feature.webview.HtmlRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 再长的文本在应用内排版会卡住界面，交给系统应用打开。 */
private const val MAX_TEXT_BYTES = 256 * 1024L

private enum class FileView { Image, Html, Text, External }

private val RemoteFile.mime: String
    get() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: AttachmentMime.resolve(null, name)

private val RemoteFile.extension: String get() = name.substringAfterLast('.', "").lowercase()

private val RemoteFile.isMarkdown: Boolean get() = extension == "md" || extension == "markdown"

private val RemoteFile.view: FileView
    get() = when {
        AttachmentMime.isImage(mime) -> FileView.Image
        extension == "html" || extension == "htm" -> FileView.Html
        extension == "csv" || extension == "tsv" -> FileView.External
        AttachmentMime.classify(null, name) == AttachmentKind.TEXT && file.length() <= MAX_TEXT_BYTES -> FileView.Text
        else -> FileView.External
    }

/** 显示从电脑下载的文件：图片、网页和文本在应用内查看，其余由系统里能打开它的应用处理。 */
@Composable
internal fun RemoteFilePreview(file: RemoteFile?, backEnabled: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val images = LocalImagePreviewUrl.current
    val page = file?.takeIf { it.view == FileView.Html || it.view == FileView.Text }
    LaunchedEffect(file) {
        when (file?.view) {
            FileView.Image -> images?.request(Uri.fromFile(file.file).toString())
            FileView.External -> VisualExport.openFile(context, file.file, file.mime)
            else -> return@LaunchedEffect
        }
        onClose()
    }
    // 退场动画期间沿用最后一份内容。
    var shown by remember { mutableStateOf(page) }
    if (page != null) shown = page
    BackHandler(enabled = page != null && backEnabled, onBack = onClose)
    AnimatedVisibility(visible = page != null, enter = fadeIn(), exit = fadeOut()) {
        val current = shown ?: return@AnimatedVisibility
        val text by produceState<String?>(null, current) {
            value = withContext(Dispatchers.IO) { current.file.readText() }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).pointerInput(Unit) { detectTapGestures { } }) {
            val content = text ?: return@Box
            if (current.view == FileView.Html) {
                Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                    HtmlRunner(
                        source = content,
                        title = current.name,
                        fileName = current.name,
                        originKey = current.file.path,
                        onClose = onClose,
                    )
                }
            } else {
                TextFilePage(current, content, onClose)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextFilePage(file: RemoteFile, text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    MolaScaffold(
        contentWindowInsets = WindowInsets.systemBars,
        topBar = {
            MolaTopBar(
                overlap = { (scroll.value / 60f).coerceIn(0f, 1f) },
                title = {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "关闭") } },
                actions = {
                    IconButton(onClick = { VisualExport.shareFile(context, file.file, file.mime) }) {
                        Icon(Icons.Filled.Share, contentDescription = "分享")
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(inner).padding(horizontal = 16.dp, vertical = 12.dp)) {
            FragmentRenderer(
                fragment = if (file.isMarkdown) MessageFragment.Text("file", text)
                    else MessageFragment.CodeBlock("file", file.extension, text),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
