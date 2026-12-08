package com.molagpt.app.feature.slides

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.molagpt.app.core.model.SlidesPresentationSummary
import com.molagpt.app.core.network.SlidesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** 已画好的当前页：[key] 为画它时的页面内容（不含备注）与排版参数。 */
internal class PageImage(val bitmap: Bitmap, val key: Pair<JsonObject, String>)

/** 正在画布上编辑的文字；[view] 是编辑期间固定不变的页面位置。 */
internal class TextEditSession(val pageId: String, val elementId: String, val view: PageTransform) {
    /** 文字编辑页已画好并盖在页面上。 */
    var shown by mutableStateOf(false)
    val started = CompletableDeferred<Boolean>()
}

/**
 * 编辑器状态与全部编辑操作。规则照 Desktop 的 SlidesEditorWindow（同样来自网页版）：
 * 每次修改得到新的文稿并交给 [SlidesDocument] 保存，撤销栈保存修改前的文稿。
 */
@Stable
internal class SlidesEditorModel(
    val id: String,
    context: Context,
    val api: SlidesApi,
    private val account: String,
    private val currentAccount: () -> String?,
    val scope: CoroutineScope,
    publish: (SlidesPresentationSummary) -> Unit,
) {
    private val appContext = context.applicationContext
    val core = SlidesRuntime.core(appContext)
    val fonts = SlidesRuntime.fonts(appContext, api)
    val draft = SlidesDraft(File(appContext.filesDir, "presentations"), account, id)
    val doc = SlidesDocument(id, api, core, draft, scope, ::accountValid, publish)
    val painter = SlidesPainter(id, core, fonts, draft, api)
    val canvas = CanvasView()

    val deck: JsonObject get() = doc.deck
    val loaded get() = doc.loaded
    val pages: List<JsonObject> get() = deck.slides.mapNotNull { it.obj }
    var index by mutableIntStateOf(0); private set
    val page: JsonObject? get() = deck.slides.getOrNull(index)?.obj
    val elements: List<JsonObject> get() = page?.elements?.mapNotNull { it.obj } ?: emptyList()
    var selection by mutableStateOf<List<String>>(emptyList()); private set
    val selectedElements: List<JsonObject> get() = selection.mapNotNull(::find)
    val selected: JsonObject? get() = selection.singleOrNull()?.let(::find)
    /** AI 修改或合并带来变化的页面，缩略图上标出。 */
    var updated by mutableStateOf<Set<String>>(emptySet()); private set
    /** 短暂提示（失败原因等），界面显示后清空。 */
    var notice by mutableStateOf<String?>(null)
    var closed by mutableStateOf(false); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    /** 当前页的位图；页面内容变化后由 [paintLoop] 重画。 */
    var pageImage by mutableStateOf<PageImage?>(null); private set
    var paintError by mutableStateOf<String?>(null); private set
    var textEdit by mutableStateOf<TextEditSession?>(null); private set
    lateinit var textEditor: SlidesTextEditor

    private val undoStack = ArrayList<JsonObject>()
    private val redoStack = ArrayList<JsonObject>()
    private var mergeKey: String? = null
    private var textCommit: Deferred<Boolean>? = null
    private var copied: List<JsonObject> = emptyList()
    private var copiedAssets: List<JsonObject> = emptyList()
    val ai = SlidesAiTracker(this)

    val editable: Boolean get() = !closed && !savingBeforeClose && doc.loaded && doc.canEdit && !doc.locked && accountValid()
    var aiConversationId: String? = null
    val canStartAi: Boolean get() = aiConversationId != null && aiConversationId == doc.conversation && !doc.conversationDeleted
    val hasClipboard get() = copied.isNotEmpty()

    init {
        doc.onReplaced = ::onReplaced
        painter.onMissingImage = { notice = "部分图片暂时无法读取" }
    }

    fun accountValid() = currentAccount() == account

    fun find(id: String): JsonObject? = elements.firstOrNull { it.id == id }

    suspend fun open() = doc.open()

    // ------------------------------------------------------------------ 修改与撤销

    /** 修改文稿。同一 [key] 的连续修改合并为一步撤销（输入框逐字修改时用）。 */
    fun change(key: String? = null, edit: (JsonObject) -> JsonObject): Boolean {
        if (!editable) return false
        val before = deck
        val after = edit(before)
        if (after == before) return false
        if (key == null || key != mergeKey) {
            undoStack += before
            if (undoStack.size > 100) undoStack.removeAt(0)
        }
        mergeKey = key
        redoStack.clear()
        doc.update(after)
        syncUndo()
        return true
    }

    fun changePage(key: String? = null, edit: (JsonObject) -> JsonObject) = change(key) { d ->
        val slide = d.slides.getOrNull(index)?.obj ?: return@change d
        d.with("slides", d.slides.replaceAt(index, edit(slide)))
    }

    fun changeElements(ids: Collection<String>, key: String? = null, edit: (JsonObject) -> JsonObject) = changePage(key) { p ->
        p.with("elements", JsonArray(p.elements.map { e -> val o = e.obj; if (o != null && o.id in ids) edit(o) else e }))
    }

    fun editSelected(key: String? = null, edit: (JsonObject) -> JsonObject) {
        val el = selected ?: return
        changeElements(listOf(el.id), key, edit)
    }

    fun editText(key: String? = null, edit: (JsonObject) -> JsonObject) =
        editSelected(key) { el -> el["text"].obj?.let { el.with("text", edit(it)) } ?: el }

    /** 结束一次输入框的连续修改，下一次修改另起一步撤销。 */
    fun endMerge() {
        mergeKey = null
    }

    fun undo(redo: Boolean) = scope.launch {
        if (!commitTextEdit()) return@launch
        val from = if (redo) redoStack else undoStack
        val to = if (redo) undoStack else redoStack
        if (!editable || from.isEmpty()) return@launch
        to += deck
        doc.update(from.removeAt(from.lastIndex))
        mergeKey = null
        index = index.coerceIn(0, max(0, pages.size - 1))
        selection = selection.filter { find(it) != null }
        syncUndo()
    }

    private fun syncUndo() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    private fun onReplaced(changed: Set<String>, merged: Boolean, saveReconciled: Boolean) {
        if (!saveReconciled) {
            undoStack.clear(); redoStack.clear(); mergeKey = null
            syncUndo()
        }
        index = index.coerceIn(0, max(0, pages.size - 1))
        if (!saveReconciled && (ai.running || merged)) {
            updated = updated + changed
            val first = pages.indexOfFirst { it.id in changed }
            if (ai.running && first >= 0) index = first
        }
        selection = selection.filter { find(it) != null }
    }

    // ------------------------------------------------------------------ 页面与选择

    fun select(ids: List<String>) {
        if (ids == selection) return
        selection = ids
        mergeKey = null
    }

    fun selectPage(target: Int) {
        if (!loaded || target !in pages.indices) return
        if (textEdit != null) {
            val pageId = pages[target].id
            scope.launch {
                if (commitTextEdit()) selectPage(pages.indexOfFirst { it.id == pageId })
            }
            return
        }
        index = target
        selection = emptyList()
        mergeKey = null
        if (!ai.running) updated = updated - pages[target].id
        canvas.reset()
    }

    /** 新建、复制或删除页面；新页面插在目标页之后。 */
    fun pageAction(action: String, pageId: String? = page?.id) {
        val id = pageId ?: return
        scope.launch {
            if (!commitTextEdit()) return@launch
            if (!editable || (action == "delete" && pages.size <= 1)) return@launch
            var target = pages.indexOfFirst { it.id == id }
            if (target < 0) return@launch
            val ok = change { d ->
                val slides = d.slides
                val source = slides[target].obj!!
                when (action) {
                    "new", "copy" -> {
                        var slide = if (action == "copy") source else jsonOf("elements" to JsonArray(emptyList()))
                        slide = slide.with("id", newId("slide"))
                        if (action == "copy") slide = slide.with("elements", JsonArray(slide.elements.map {
                            val el = it.obj ?: return@map it
                            el.with("id", newId(el.type ?: "element"))
                        }))
                        target += 1
                        d.with("slides", slides.insertAt(target, slide))
                    }
                    "delete" -> {
                        val next = slides.removeAt(target)
                        target = min(target, next.size - 1)
                        d.with("slides", next)
                    }
                    else -> d
                }
            }
            if (ok) {
                index = target
                selection = emptyList()
                canvas.reset()
            }
        }
    }

    fun movePage(from: Int, to: Int) {
        if (!editable || from == to || from !in pages.indices || to !in pages.indices) return
        if (change { d ->
                val slides = d.slides.toMutableList()
                val moved = slides.removeAt(from)
                slides.add(to, moved)
                d.with("slides", JsonArray(slides))
            }) index = to
    }

    // ------------------------------------------------------------------ 元素

    fun arrange(action: String) {
        val ids = selection.toList()
        if (ids.isEmpty()) return
        changePage { p ->
            val list = p.elements.toMutableList()
            for (id in if (action == "forward" || action == "front") ids.asReversed() else ids) {
                val i = list.indexOfFirst { it.obj?.id == id }
                if (i < 0) continue
                val el = list.removeAt(i)
                val to = when (action) {
                    "front" -> list.size
                    "back" -> 0
                    "forward" -> min(list.size, i + 1)
                    else -> max(0, i - 1)
                }
                list.add(to, el)
            }
            p.with("elements", JsonArray(list))
        }
    }

    fun align(how: String) {
        val els = selectedElements
        if (els.size < 2) return
        val boxes = els.map(::boxOf)
        val left = boxes.minOf { it.x }; val right = boxes.maxOf { it.right }
        val top = boxes.minOf { it.y }; val bottom = boxes.maxOf { it.bottom }
        val targets = els.indices.associate { i ->
            val b = boxes[i]
            val x = when (how) { "left" -> left; "right" -> right - b.w; "hcenter" -> (left + right - b.w) / 2; else -> b.x }
            val y = when (how) { "top" -> top; "bottom" -> bottom - b.h; "vmiddle" -> (top + bottom - b.h) / 2; else -> b.y }
            els[i].id to b.copy(x = x, y = y)
        }
        changeElements(targets.keys) { setBox(it, targets.getValue(it.id)) }
    }

    fun distribute(horizontal: Boolean) {
        val els = selectedElements
        if (els.size < 3) return
        val order = els.map { it to boxOf(it) }.sortedBy { if (horizontal) it.second.x else it.second.y }
        val start = if (horizontal) order.minOf { it.second.x } else order.minOf { it.second.y }
        val end = if (horizontal) order.maxOf { it.second.right } else order.maxOf { it.second.bottom }
        val total = order.sumOf { if (horizontal) it.second.w else it.second.h }
        val gap = (end - start - total) / (order.size - 1)
        var pos = start
        val targets = HashMap<String, Box>()
        for ((el, box) in order) {
            targets[el.id] = if (horizontal) box.copy(x = pos) else box.copy(y = pos)
            pos += (if (horizontal) box.w else box.h) + gap
        }
        changeElements(targets.keys) { setBox(it, targets.getValue(it.id)) }
    }

    fun duplicateSelection() {
        val els = selectedElements
        if (els.isEmpty()) return
        val copies = els.map { el -> setBox(el.with("id", newId(el.type ?: "element")), boxOf(el).translate(16.0, 16.0)) }
        if (changePage { p -> p.with("elements", JsonArray(p.elements + copies)) }) selection = copies.map { it.id }
    }

    fun deleteSelection() {
        val ids = selection.toSet()
        if (ids.isEmpty()) return
        if (changePage { p -> p.with("elements", JsonArray(p.elements.filter { it.obj?.id !in ids })) }) selection = emptyList()
    }

    fun copySelection() {
        val els = selectedElements
        if (els.isEmpty()) return
        copied = els
        val used = els.flatMap { usedAssets(it) }.toSet()
        copiedAssets = deck.assets.mapNotNull { it.obj }.filter { it.id in used }
        notice = if (els.size == 1) "已复制" else "已复制 ${els.size} 个元素"
    }

    fun cutSelection() {
        copySelection()
        deleteSelection()
    }

    fun paste() {
        if (copied.isEmpty() || !editable) return
        val pasted = copied.map { el -> setBox(el.with("id", newId(el.type ?: "element")), boxOf(el).translate(16.0, 16.0)) }
        val ok = change { d ->
            val known = d.assets.map { it.id }.toSet()
            val withAssets = d.with("assets", JsonArray(d.assets + copiedAssets.filter { it.id !in known }))
            val slide = withAssets.slides.getOrNull(index)?.obj ?: return@change d
            withAssets.with("slides", withAssets.slides.replaceAt(index, slide.with("elements", JsonArray(slide.elements + pasted))))
        }
        if (ok) selection = pasted.map { it.id }
    }

    /** 新元素与网页版一致：居中放置，默认尺寸与内容相同。 */
    fun insert(kind: String) = scope.launch {
        if (!commitTextEdit()) return@launch
        if (!editable) return@launch
        val width = deck.pageWidth(); val height = deck.pageHeight()
        fun centered(type: String, w: Double, h: Double) = jsonOf(
            "id" to newId(type), "type" to type,
            "x" to round((width - w) / 2), "y" to round((height - h) / 2), "w" to w, "h" to h,
        )
        val el = when (kind) {
            "text" -> centered("text", 400.0, 60.0).with("text", jsonOf(
                "paragraphs" to jsonArrayOf(jsonOf("runs" to jsonArrayOf(jsonOf("text" to "输入文字")))),
                "style" to jsonOf("size" to 24),
            ))
            "line" -> jsonOf(
                "id" to newId("line"), "type" to "line",
                "x1" to width / 2 - 150, "y1" to height / 2, "x2" to width / 2 + 150, "y2" to height / 2,
                "stroke" to jsonOf("color" to (deck["theme"].obj?.get("textColor").str ?: "#000000"), "width" to 2),
            )
            "table" -> centered("table", 480.0, 120.0)
                .with("columns", jsonArrayOf(160, 160, 160))
                .with("border", jsonOf("color" to "#CBD5E1", "width" to 1))
                .with("style", jsonOf("size" to 14))
                .with("rows", JsonArray((0 until 3).map { r ->
                    val cells = JsonArray((0 until 3).map { c ->
                        jsonOf("text" to jsonOf("paragraphs" to jsonArrayOf(jsonOf(
                            "runs" to if (r == 0) jsonArrayOf(jsonOf("text" to "标题 ${c + 1}", "bold" to true)) else jsonArrayOf(),
                        ))))
                    })
                    val row = jsonOf("height" to 40, "cells" to cells)
                    if (r == 0) row.with("fill", jsonOf("type" to "solid", "color" to "#F1F5F9")) else row
                }))
            "chart" -> centered("chart", 480.0, 300.0)
                .with("chartType", "column")
                .with("categories", jsonArrayOf("一季度", "二季度", "三季度", "四季度"))
                .with("series", jsonArrayOf(
                    jsonOf("name" to "系列 1", "values" to jsonArrayOf(12, 18, 15, 22)),
                    jsonOf("name" to "系列 2", "values" to jsonArrayOf(8, 11, 14, 16)),
                ))
                .with("legend", "bottom")
            else -> centered("shape", 240.0, 140.0)
                .with("geometry", kind)
                .with("fill", jsonOf("type" to "solid", "color" to "#E2E8F0"))
        }
        if (changePage { p -> p.with("elements", JsonArray(p.elements + el)) }) selection = listOf(el.id)
    }

    /** 插入或替换图片：图片先存入本机缓存，下一次引用它的保存时上传。 */
    fun insertImage(uri: Uri, replace: String? = null) = scope.launch {
        if (!commitTextEdit()) return@launch
        if (!editable) return@launch
        val pageId = page?.id ?: return@launch
        val image = try {
            withContext(Dispatchers.IO) { SlidesImages.normalize(appContext, uri) }.also {
                draft.cacheAsset(it.hash, it.bytes)
            }
        } catch (error: IOException) {
            notice = error.message ?: "图片无法读取"
            return@launch
        }
        if (!accountValid() || !editable) return@launch
        val target = pages.indexOfFirst { it.id == pageId }
        if (target < 0) return@launch
        val existing = deck.assets.mapNotNull { it.obj }.firstOrNull { it["sha256"].str == image.hash }
        val assetId = existing?.id ?: newId("img")
        val elementId = newId("image")
        val width = deck.pageWidth(); val height = deck.pageHeight()
        val ok = change { d ->
            var next = d
            if (existing == null) next = next.with("assets", d.assets.plusItem(jsonOf(
                "id" to assetId, "sha256" to image.hash, "mime" to image.mime, "width" to image.width, "height" to image.height,
            )))
            val slide = next.slides[target].obj!!
            val elements = slide.elements
            val replaced = replace?.let { rid -> elements.indexOfFirst { it.obj?.id == rid } }?.takeIf { it >= 0 }
            val updatedSlide = if (replaced != null) {
                slide.with("elements", elements.replaceAt(replaced, elements[replaced].obj!!.with("asset", assetId)))
            } else {
                val fit = minOf(1.0, min(480.0, width) / image.width, height * 0.8 / image.height)
                val w = max(1.0, round(image.width * fit))
                val h = max(1.0, round(image.height * fit))
                slide.with("elements", elements.plusItem(jsonOf(
                    "id" to elementId, "type" to "image", "asset" to assetId, "fit" to "cover",
                    "x" to round(((width - w) / 2).coerceIn(0.0, max(0.0, width - w))),
                    "y" to round(((height - h) / 2).coerceIn(0.0, max(0.0, height - h))),
                    "w" to round(w), "h" to round(h),
                )))
            }
            next.with("slides", next.slides.replaceAt(target, updatedSlide))
        }
        if (ok && replace == null && index == target) selection = listOf(elementId)
    }

    // ------------------------------------------------------------------ 当前页的位图

    /** 页面内容、排版参数或目标分辨率变化后重画当前页；在编辑器存在期间一直运行。 */
    @OptIn(FlowPreview::class)
    suspend fun paintLoop() {
        combine(
            snapshotFlow { Triple(page?.visual(), layoutOf(deck), doc.revision) }.distinctUntilChanged(),
            snapshotFlow { doc.refreshGeneration },
            snapshotFlow { canvas.renderWidth }.debounce(120).distinctUntilChanged(),
            fonts.generation,
        ) { content, _, width, _ -> content to width }.collectLatest { (content, width) ->
            val (slide, layout, revision) = content
            if (slide == null || width <= 0) return@collectLatest
            try {
                val rendered = painter.render(deck, slide, width, revision)
                pageImage = PageImage(rendered.bitmap, slide to layout)
                paintError = null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (pageImage == null) paintError = error.message ?: "页面无法显示"
            }
        }
    }

    /** 屏幕上的当前页已经是最新内容，并且那一帧已经画出。 */
    suspend fun awaitPainted() {
        snapshotFlow { pageImage?.key == (page?.visual() to layoutOf(deck)) || page == null }.first { it }
        withFrameNanos { }
        withFrameNanos { }
    }

    /** 拖动时：不含被拖元素的页面，与只含被拖元素的透明图层。 */
    suspend fun renderLayers(ids: Set<String>): Pair<Bitmap, Bitmap>? {
        val slide = page ?: return null
        val width = canvas.renderWidth.takeIf { it > 0 } ?: return null
        val below = slide.with("elements", JsonArray(slide.elements.filter { it.obj?.id !in ids }))
        val above = slide.with("elements", JsonArray(slide.elements.filter { it.obj?.id in ids }))
            .with("background", jsonOf("type" to "solid", "color" to "#FFFFFF", "alpha" to 0))
        val revision = doc.revision
        val baseLayer = scope.async { painter.render(deck, below, width, revision) }
        val topLayer = painter.render(deck, above, width, revision)
        return baseLayer.await().bitmap to topLayer.bitmap
    }

    // ------------------------------------------------------------------ 画布上的文字编辑

    /** 在页面上打开该元素的文字编辑（网页编辑器的 TextEditor，盖在页面上）。 */
    fun beginTextEdit(elementId: String) = scope.launch {
        if (!commitTextEdit()) return@launch
        var el = find(elementId) ?: return@launch
        if (!editable || (el.type != "text" && el.type != "shape")) return@launch
        if (el["text"].obj == null) {
            // 没有文字的形状：先加一段空文字再编辑。
            changeElements(listOf(elementId)) {
                it.with("text", jsonOf(
                    "paragraphs" to jsonArrayOf(jsonOf("runs" to jsonArrayOf(), "align" to "center")),
                    "valign" to "middle",
                ))
            }
            el = find(elementId) ?: return@launch
        }
        val slide = page ?: return@launch
        select(listOf(elementId))
        val view = canvas.editTransform(boxOf(el), deck.pageWidth(), deck.pageHeight())
        val session = TextEditSession(slide.id, elementId, view)
        textEdit = session
        textCommit = null
        canvas.frozen = view
        try {
            val editingDeck = deck
            painter.prepareTextEdit(editingDeck, slide, doc.revision)
            val layout = layoutOf(editingDeck)
            val pageJson = slide.toString()
            val background = if (core.usesExtendedLayout(layout, pageJson)) core.svg(layout, pageJson, elementId) else null
            if (textEdit !== session) {
                session.started.complete(false)
                return@launch
            }
            textEditor.start(editingDeck, slide, elementId, view, background)
            if (textEdit === session) session.shown = true
            session.started.complete(true)
        } catch (error: Exception) {
            session.started.complete(false)
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (textEdit === session) {
                endTextSession(resetView = true)
                notice = if (error is TimeoutCancellationException) "文字编辑器启动超时" else "无法编辑文字：" + (error.message ?: "")
            }
        }
    }

    /** 结束文字编辑并写回段落；编辑期间面板对整段设置的样式保留。 */
    suspend fun commitTextEdit(): Boolean {
        val session = textEdit ?: return true
        val pending = textCommit ?: scope.async { finishTextEdit(session) }.also { textCommit = it }
        return pending.await()
    }

    private suspend fun finishTextEdit(session: TextEditSession): Boolean {
        if (!session.started.await() || textEdit !== session) return false
        val text = try {
            withTimeout(3_000) { textEditor.finish() }
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (textEdit === session) {
                endTextSession(resetView = true)
                notice = "文字未能提交，已保留上次提交的内容"
            }
            return false
        }
        if (textEdit !== session) return false
        val paragraphs = text?.get("paragraphs").arr
        if (paragraphs != null && editable) {
            change { d ->
                val target = d.slides.indexOfFirst { it.obj?.id == session.pageId }
                if (target < 0) return@change d
                val slide = d.slides[target].obj!!
                val elements = slide.elements
                val at = elements.indexOfFirst { it.obj?.id == session.elementId }
                if (at < 0) return@change d
                val el = elements[at].obj!!
                val body = (el["text"].obj ?: jsonOf("valign" to "middle")).with("paragraphs", paragraphs)
                d.with("slides", d.slides.replaceAt(target, slide.with("elements", elements.replaceAt(at, el.with("text", body)))))
            }
        }
        // 文字编辑页一直盖着，直到下面的原生页面画出新文字，切换时不闪。
        if (!closing) runCatching { withTimeout(2_000) { awaitPainted() } }
        if (textEdit === session) endTextSession()
        return true
    }

    private fun endTextSession(resetView: Boolean = false) {
        textEdit = null
        textCommit = null
        if (resetView) textEditor.destroy() else textEditor.hide()
        canvas.unfreeze(deck.pageWidth(), deck.pageHeight())
    }

    /** 编辑文字时，粗体、颜色、字号先作用于选中的字符；没有选中字符时作用于整段文字。 */
    fun styleText(key: String, value: Any?, mergeKey: String? = null) = scope.launch {
        if (textEdit?.shown == true && textEditor.apply(jsonOf(key to value))) return@launch
        editText(mergeKey) { body -> setTextStyle(body, key, value) }
    }

    // ------------------------------------------------------------------ 同步

    /** 结束文字编辑并把本机修改全部保存到云端，失败时抛出原因。 */
    suspend fun ensureSynced() {
        check(commitTextEdit()) { notice ?: "文字未能提交，请重试" }
        doc.flush()
    }

    private var closing = false
    private var savingBeforeClose by mutableStateOf(false)

    /** 关闭编辑器：写回正在编辑的文字，写本机草稿并尽量保存到云端（最后的保存在进程作用域里完成）。 */
    suspend fun close(): Boolean {
        if (closing) return false
        closing = true
        try {
            if (!commitTextEdit()) return false
            savingBeforeClose = true
            if (!doc.prepareClose()) {
                notice = doc.problem ?: "本机草稿保存失败"
                return false
            }
            closed = true
            SlidesRuntime.scope.launch { doc.finishClose() }
            return true
        } finally {
            savingBeforeClose = false
            closing = false
        }
    }

    /** 编辑器被直接移出界面（未经关闭按钮）时，仍然写本机草稿并尽量保存。 */
    fun detach() {
        if (closed) return
        closed = true
        SlidesRuntime.scope.launch {
            if (doc.prepareClose()) doc.finishClose()
        }
    }
}
