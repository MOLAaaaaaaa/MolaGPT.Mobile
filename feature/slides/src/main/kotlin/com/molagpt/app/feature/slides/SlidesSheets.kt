package com.molagpt.app.feature.slides

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HorizontalRule
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.RoundedCorner
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 选择图片插入或替换；参数为要替换的图片元素 ID，插入时为 null。 */
@Composable
internal fun rememberImagePicker(onPicked: (Uri, String?) -> Unit): (String?) -> Unit {
    val picked by rememberUpdatedState(onPicked)
    var replace by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) picked(uri, replace)
        replace = null
    }
    return { target ->
        replace = target
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, full: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (full) Modifier.fillMaxHeight(0.92f) else Modifier)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding()
                .padding(bottom = 12.dp),
        ) { content() }
    }
}

@Composable
private fun SheetTitle(title: String, subtitle: String? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InsertSheet(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val items = listOf(
        Triple("text", "文本框", Icons.Outlined.TextFields),
        Triple("image", "图片", Icons.Outlined.Image),
        Triple("rect", "矩形", Icons.Outlined.CropSquare),
        Triple("roundRect", "圆角矩形", Icons.Outlined.RoundedCorner),
        Triple("ellipse", "椭圆", Icons.Outlined.Circle),
        Triple("line", "直线", Icons.Outlined.HorizontalRule),
        Triple("table", "表格", Icons.Outlined.TableChart),
        Triple("chart", "图表", Icons.Outlined.BarChart),
        Triple("page", "新建页面", Icons.Outlined.NoteAdd),
    )
    Sheet(onDismiss) {
        SheetTitle("插入")
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), maxItemsInEachRow = 4) {
            for ((kind, label, icon) in items) InsertItem(icon, label, Modifier.weight(1f)) { onPick(kind) }
        }
    }
}

@Composable
private fun InsertItem(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(colors.primary.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = colors.primary)
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 12.sp, color = colors.onSurface)
    }
}

/** 当前页的演讲者备注；逐字保存，同一页的连续输入合并为一步撤销。 */
@Composable
internal fun NotesSheet(model: SlidesEditorModel, onDismiss: () -> Unit) {
    val page = model.page ?: return
    val pageId = page.id
    var text by remember(pageId) { mutableStateOf(page["notes"].str.orEmpty()) }
    Sheet(onDismiss) {
        SheetTitle("演讲者备注", "第 ${model.index + 1} 页")
        if (model.editable) {
            OutlinedTextField(
                value = text,
                onValueChange = { value ->
                    text = value
                    model.changePage("notes:$pageId") { if (value.isEmpty()) it.without("notes") else it.with("notes", value) }
                },
                placeholder = { Text("添加当前页的演讲者备注") },
                minLines = 4,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        } else {
            Text(
                text.ifEmpty { "这一页没有备注" },
                style = MaterialTheme.typography.bodyMedium,
                color = if (text.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).heightIn(min = 80.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}

/** 网页版的「让 MolaGPT 修改」：范围、要求，发到原对话。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiSheet(model: SlidesEditorModel, onSent: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val selected = remember { model.selectedElements.map { it.id } }
    val pageId = remember { model.page?.id.orEmpty() }
    val pageNumber = remember { model.index + 1 }
    val scopes = buildList {
        if (selected.isNotEmpty()) add("elements" to "选中的 ${selected.size} 个元素")
        add("slide" to "第 $pageNumber 页")
        add("deck" to "整份演示文稿")
    }
    var choice by remember { mutableStateOf(scopes.first().first) }
    var request by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        SheetTitle("让 MolaGPT 修改", "修改要求将发送到原对话内让 MolaGPT 修改，可在此页面实时预览修改进度。")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((key, label) in scopes) FilterChip(selected = choice == key, onClick = { choice = key }, label = { Text(label) })
            }
            OutlinedTextField(
                value = request,
                onValueChange = { request = it.take(2000) },
                placeholder = { Text("修改要求") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = !sending && request.isNotBlank(),
                    onClick = {
                        sending = true
                        status = null
                        scope.launch {
                            try {
                                model.ai.send(choice, request.trim(), selected, pageId)
                                onSent()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = error.message ?: "发送失败"
                                sending = false
                            }
                        }
                    },
                ) { Text("发送") }
            }
        }
    }
}

/** 修改过程：模型的文字与工具步骤，照网页编辑器的时间线。 */
@Composable
internal fun ActivitySheet(model: SlidesEditorModel, onOpenConversation: () -> Unit, onDismiss: () -> Unit) {
    val activity = model.ai.activity
    if (activity == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val colors = MaterialTheme.colorScheme
    Sheet(onDismiss, full = true) {
        SheetTitle(activity.title) {
            if (!model.doc.conversationDeleted) TextButton(onClick = onOpenConversation) { Text("查看对话") }
        }
        val entries = activity.log?.get("entries").arr?.mapNotNull { it.obj } ?: emptyList()
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            activity.error?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) } }
            items(entries) { entry -> ActivityEntry(entry) }
            val live = activity.log?.get("live").str
            if (model.ai.running && !live.isNullOrEmpty()) item { Text("$live…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            if (entries.isEmpty() && model.ai.running) item { Text("等待对话开始回复", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        }
        if (model.ai.running) {
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = { model.ai.stop(); onDismiss() }) { Text("恢复编辑") }
            }
        }
    }
}

@Composable
private fun ActivityEntry(entry: JsonObject) {
    val colors = MaterialTheme.colorScheme
    if (entry["kind"].str == "text") {
        entry["text"].str?.trim()?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        return
    }
    Row {
        when (entry["phase"].str) {
            "completed" -> Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
            "error", "cancelled" -> Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = colors.error, modifier = Modifier.size(18.dp))
            else -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.primary)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(entry["label"].str.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            val note = entry["error"].str?.takeIf { it.isNotEmpty() } ?: entry["meta"].str
            if (!note.isNullOrEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            val images = entry["images"].arr?.size ?: 0
            if (images > 0) Text("$images 张图片", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

private val SOURCES = mapOf("model" to "MolaGPT 生成", "editor" to "手动编辑", "restore" to "恢复版本", "import" to "导入")

/** 网页版的版本记录：选一个版本查看各页，可恢复或单独下载。 */
@Composable
internal fun HistorySheet(model: SlidesEditorModel, onExport: (Int) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var versions by remember { mutableStateOf<List<JsonObject>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var current by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<JsonObject?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            if (model.editable) model.ensureSynced()
            val items = model.api.versions(model.id).mapNotNull { it.obj }
            versions = items
            current = items.firstOrNull()?.get("revision").num().toInt()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "无法读取版本记录"
        }
    }
    LaunchedEffect(current) {
        if (current <= 0) return@LaunchedEffect
        preview = null
        previewError = null
        try {
            preview = model.api.get(model.id, current)["deck"].obj
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            previewError = e.message
        }
    }
    Sheet(onDismiss, full = true) {
        SheetTitle("版本记录", "可将演示文稿恢复为任一历史版本，或单独下载。")
        error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = colors.error, style = MaterialTheme.typography.bodySmall) }
        val list = versions
        if (list == null && error == null) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
        }
        if (list != null) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list) { v ->
                    val revision = v["revision"].num().toInt()
                    val active = revision == current
                    val time = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(v["created_at"].num().toLong() * 1000))
                    val source = v["source"].str.orEmpty()
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .border(BorderStroke(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.outlineVariant), RoundedCornerShape(12.dp))
                            .clickable { current = revision }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(time, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text((SOURCES[source] ?: source) + if (revision == model.doc.revision) " · 当前版本" else "", fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val deck = preview
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    previewError != null -> Text(previewError!!, Modifier.align(Alignment.Center), color = colors.onSurfaceVariant)
                    deck == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(22.dp), strokeWidth = 2.dp)
                    deck.slides.isEmpty() -> Text("该版本没有页面", Modifier.align(Alignment.Center), color = colors.onSurfaceVariant)
                    else -> LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(deck.slides.mapNotNull { it.obj }) { i, slide -> VersionPage(model, deck, slide, current, i + 1) }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                OutlinedButton(enabled = preview != null, onClick = { onExport(current) }) { Text("下载此版本") }
                if (model.doc.canEdit) {
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = preview != null && !busy && current != model.doc.revision && model.editable,
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    model.ensureSynced()
                                    model.api.restore(model.id, current)
                                    model.doc.pull()
                                    model.notice = "已恢复所选版本"
                                    onDismiss()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.message
                                    busy = false
                                }
                            }
                        },
                    ) { Text("恢复此版本") }
                }
            }
        }
    }
}

@Composable
private fun VersionPage(model: SlidesEditorModel, deck: JsonObject, slide: JsonObject, revision: Int, number: Int) {
    val colors = MaterialTheme.colorScheme
    val px = with(LocalDensity.current) { 360.dp.roundToPx() }
    val image = rememberSlideBitmap(model, deck, slide, px, revision)
    Row(verticalAlignment = Alignment.Top) {
        Text("$number", fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.width(24.dp))
        Box(
            Modifier
                .weight(1f)
                .aspectRatio((deck.pageWidth() / deck.pageHeight()).toFloat())
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceVariant)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp)),
        ) {
            if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun RenameDialog(model: SlidesEditorModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(model.deck["title"].str.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名") },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it.take(200) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                model.change { it.with("title", text.trim()) }
                onDismiss()
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 网页编辑器的选色：文稿颜色、常用颜色与色值输入；选中即应用。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColorSheet(current: String, deckColors: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var value by remember { mutableStateOf(current) }
    var hex by remember { mutableStateOf(current.removePrefix("#")) }
    val colors = MaterialTheme.colorScheme
    fun pick(color: String) {
        val c = color.uppercase()
        value = c
        hex = c.removePrefix("#")
        onPick(c)
    }
    Sheet(onDismiss) {
        SheetTitle("颜色") {
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Check, contentDescription = "完成") }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (deckColors.isNotEmpty()) {
                Text("文稿颜色", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Swatches(deckColors, value, ::pick)
            }
            Text("常用颜色", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Swatches(COMMON_COLORS, value, ::pick)
            OutlinedTextField(
                value = hex,
                onValueChange = { input ->
                    val v = input.trim().removePrefix("#").take(6)
                    hex = v
                    if (v.length == 6 && v.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                        value = "#" + v.uppercase()
                        onPick(value)
                    }
                },
                prefix = { Text("#") },
                singleLine = true,
                modifier = Modifier.width(180.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(list: List<String>, value: String, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in list) {
            val selected = c.equals(value, ignoreCase = true)
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .border(BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant), CircleShape)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(parseColor(c))
                    .clickable { onPick(c) },
            )
        }
    }
}
