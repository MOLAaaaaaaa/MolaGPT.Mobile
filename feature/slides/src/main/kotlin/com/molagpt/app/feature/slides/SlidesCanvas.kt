package com.molagpt.app.feature.slides

import android.view.ViewGroup
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.molagpt.app.core.render.molaGlass
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** 拖动中的元素：移动、改大小或拖线段端点。偏移与目标框都是页面单位。 */
internal class Drag(val kind: Kind, val handle: String?, val group: Box, val originals: Map<String, JsonObject>) {
    enum class Kind { Move, Resize, LineEnd }
    var dx by mutableStateOf(0.0)
    var dy by mutableStateOf(0.0)
    var target by mutableStateOf(group)
    var guideX by mutableStateOf<Double?>(null)
    var guideY by mutableStateOf<Double?>(null)
    /** 拖动时显示的两层：不含被拖元素的页面、只含被拖元素的透明图层。 */
    var layers by mutableStateOf<Pair<ImageBitmap, ImageBitmap>?>(null)
    var released = false
}

/** 画布上画的内容：页面位图、选中框与手柄、吸附参考线。顶栏、底栏的玻璃从这里取样。 */
@Composable
internal fun SlidesPage(model: SlidesEditorModel, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val view = model.canvas
    val colors = MaterialTheme.colorScheme
    val brand = colors.primary
    view.padding = with(density) { 16.dp.toPx() }
    view.editTop = with(density) { 20.dp.toPx() }
    val deck = model.deck
    val pageW = deck.pageWidth()
    val pageH = deck.pageHeight()
    val t = view.transform(pageW, pageH)
    LaunchedEffect(t.scale, pageW) { view.updateRenderWidth(pageW, pageH) }
    val pageImage = model.pageImage
    val bitmap = remember(pageImage) { pageImage?.bitmap?.asImageBitmap() }
    val editing = model.textEdit != null

    Canvas(modifier.fillMaxSize().clipToBounds().onSizeChanged { view.viewport = it }) {
        val left = t.left; val top = t.top
        val w = (pageW * t.scale).toFloat(); val h = (pageH * t.scale).toFloat()
        if (w <= 0f) return@Canvas
        // 页面阴影与底色（位图未画好前的占位）。
        drawRect(Color.Black.copy(alpha = 0.06f), Offset(left, top + 2.dp.toPx()), Size(w, h))
        drawRect(colors.surfaceVariant, Offset(left, top), Size(w, h))
        val d = view.drag
        val layers = d?.layers
        if (layers != null) {
            drawPage(layers.first, left, top, w, h)
            withTransform({
                if (d.kind == Drag.Kind.Resize && d.group.w > 0 && d.group.h > 0) {
                    val sx = (d.target.w / d.group.w).toFloat(); val sy = (d.target.h / d.group.h).toFloat()
                    translate(left + ((d.target.x - d.group.x * sx) * t.scale).toFloat(), top + ((d.target.y - d.group.y * sy) * t.scale).toFloat())
                    scale(sx, sy, Offset.Zero)
                } else {
                    translate(left + (d.dx * t.scale).toFloat(), top + (d.dy * t.scale).toFloat())
                }
            }) { drawPage(layers.second, 0f, 0f, w, h) }
        } else if (bitmap != null) {
            drawPage(bitmap, left, top, w, h)
        }
        if (!editing) drawSelection(model, t, d, brand)
        d?.guideX?.let { x ->
            val sx = t.left + (x * t.scale).toFloat()
            drawLine(brand, Offset(sx, top), Offset(sx, top + h), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
        }
        d?.guideY?.let { y ->
            val sy = t.top + (y * t.scale).toFloat()
            drawLine(brand, Offset(left, sy), Offset(left + w, sy), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
        }
    }
}

/**
 * 画布上的手势、文字编辑页与选中元素的操作条，盖在 [SlidesPage] 上。手势照移动端办公应用的习惯：
 * 点按选中并弹出操作条，再点一次收起；按住元素片刻再拖动才移动它，直接滑动只翻页（放大时平移），
 * 拖手柄改大小；双击文字进入编辑，双击空白处放大或还原；双指缩放。
 */
@Composable
internal fun SlidesCanvas(
    model: SlidesEditorModel,
    menuVisible: Boolean,
    onMenu: (Boolean) -> Unit,
    onAi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config = LocalViewConfiguration.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val view = model.canvas
    var lastTap by remember { mutableStateOf(0L to Offset.Unspecified) }
    val menuShown by rememberUpdatedState(menuVisible)
    val setMenu by rememberUpdatedState(onMenu)
    val pageW = model.deck.pageWidth()
    val pageH = model.deck.pageHeight()
    val t = view.transform(pageW, pageH)
    val editing = model.textEdit

    Box(modifier.fillMaxSize().clipToBounds()) {
        // 手势层：文字编辑期间在 WebView 下面，只接收页面以外的点按（结束编辑）。
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .pointerInput(model) {
                    val slop = config.touchSlop
                    val handleReach = 22.dp.toPx()
                    val tapReach = 8.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!model.loaded) return@awaitEachGesture
                        if (model.textEdit != null) {
                            down.consume()
                            scope.launch { model.commitTextEdit() }
                            return@awaitEachGesture
                        }
                        val tr = view.transform(model.deck.pageWidth(), model.deck.pageHeight())
                        val start = down.position
                        val point = tr.toPage(start)
                        val editable = model.editable
                        val handle = if (editable) handleAt(model, tr, start, handleReach) else null
                        val tapTolerance = (tapReach / tr.scale).toDouble()
                        val hit = hitTest(model.elements, point, tapTolerance)
                        // 按在已选中元素的范围内（即使被别的元素盖住）时，长按拖动的是已选中的元素。
                        val onSelected = hitTest(model.selectedElements, point, tapTolerance) != null
                        val velocity = VelocityTracker()
                        velocity.addPosition(down.uptimeMillis, start)

                        // 等待：抬起（点按）、移动超过阈值（翻页、平移或拖手柄）、第二根手指（缩放）或长按。
                        var moved: PointerInputChange? = null
                        var pinch = false
                        var released = false
                        withTimeoutOrNull(config.longPressTimeoutMillis) {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.count { it.pressed } >= 2) { pinch = true; break }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                velocity.addPosition(change.uptimeMillis, change.position)
                                if (!change.pressed) { released = true; change.consume(); break }
                                if ((change.position - start).getDistance() > slop) { moved = change; break }
                            }
                        }
                        if (released) {
                            val now = System.currentTimeMillis()
                            val (lastTime, lastPos) = lastTap
                            val double = now - lastTime < config.doubleTapTimeoutMillis && lastPos != Offset.Unspecified &&
                                (start - lastPos).getDistance() < 40.dp.toPx()
                            lastTap = if (double) 0L to Offset.Unspecified else now to start
                            when {
                                double && hit != null && editable && (hit.type == "text" || hit.type == "shape") -> {
                                    setMenu(false)
                                    model.beginTextEdit(hit.id)
                                }
                                double && hit == null -> {
                                    setMenu(false)
                                    if (view.zoom > 1.05f) view.reset() else zoomAround(model, start, 2.5f)
                                }
                                hit == null -> {
                                    model.select(emptyList())
                                    setMenu(false)
                                }
                                hit.id !in model.selection -> {
                                    model.select(listOf(hit.id))
                                    setMenu(editable)
                                }
                                else -> setMenu(!menuShown && editable)
                            }
                            return@awaitEachGesture
                        }
                        setMenu(false)
                        if (pinch) {
                            pinchZoom(model)
                            return@awaitEachGesture
                        }
                        val first = moved
                        if (first != null) {
                            when {
                                handle != null -> dragElement(model, tr, start, first, handle, { view.drag = it }, scope)
                                view.zoom > 1.01f -> panCanvas(model, first)
                                else -> swipePage(model, first, velocity, scope)
                            }
                            return@awaitEachGesture
                        }

                        // 长按：选中元素（已选中时保持），震动提示后跟着手指移动；原地松手则弹出操作条。
                        if (handle == null) {
                            when {
                                onSelected -> Unit
                                hit != null -> model.select(listOf(hit.id))
                                else -> {
                                    do {
                                        val event = awaitPointerEvent()
                                        event.changes.forEach { it.consume() }
                                    } while (event.changes.any { it.pressed })
                                    return@awaitEachGesture
                                }
                            }
                        }
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        var lift: PointerInputChange? = null
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            if (editable && (change.position - start).getDistance() > slop) { lift = change; break }
                        }
                        val liftChange = lift
                        if (liftChange != null) {
                            dragElement(model, tr, start, liftChange, handle, { view.drag = it }, scope)
                        } else if (handle == null) {
                            setMenu(editable)
                        }
                    }
                },
        )

        editing?.let { session ->
            val placement = model.textEditor.placement
            if (placement != null) {
                val width = (pageW * placement.scale).roundToInt()
                val height = (pageH * placement.scale).roundToInt()
                AndroidView(
                    factory = {
                        model.textEditor.webView.also { (it.parent as? ViewGroup)?.removeView(it) }
                    },
                    modifier = Modifier
                        .zIndex(if (session.shown) 3f else -1f)
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(Constraints.fixed(max(1, width), max(1, height)))
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.place(placement.left.roundToInt(), placement.top.roundToInt())
                            }
                        },
                )
            }
        }

        if (menuVisible && editing == null && view.drag == null && model.selection.isNotEmpty()) {
            SelectionMenu(model, t, onClose = { onMenu(false) }, onAi = onAi)
        }
    }
}

private fun DrawScope.drawPage(image: ImageBitmap, left: Float, top: Float, w: Float, h: Float) {
    drawImage(
        image,
        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
        dstSize = androidx.compose.ui.unit.IntSize(w.roundToInt(), h.roundToInt()),
        filterQuality = FilterQuality.Medium,
    )
}

/** 选中框与手柄，屏幕上的粗细与大小固定。 */
private fun DrawScope.drawSelection(model: SlidesEditorModel, t: PageTransform, d: Drag?, brand: Color) {
    val selected = model.selectedElements
    if (selected.isEmpty()) return
    val stroke = 1.5.dp.toPx()
    val radius = 5.dp.toPx()
    val showHandles = selected.size == 1 && model.editable
    fun handle(at: Offset) {
        drawCircle(Color.White, radius, at)
        drawCircle(brand, radius, at, style = Stroke(1.5.dp.toPx()))
    }
    for (el in selected) {
        val moving = d != null && el.id in d.originals
        if (el.type == "line") {
            var a = Pt(el["x1"].num(), el["y1"].num())
            var b = Pt(el["x2"].num(), el["y2"].num())
            if (moving && d!!.kind == Drag.Kind.Move) { a += Pt(d.dx, d.dy); b += Pt(d.dx, d.dy) }
            if (moving && d!!.kind == Drag.Kind.LineEnd) { if (d.handle == "p1") a += Pt(d.dx, d.dy) else b += Pt(d.dx, d.dy) }
            drawLine(brand, t.toScreen(a), t.toScreen(b), stroke)
            if (showHandles) { handle(t.toScreen(a)); handle(t.toScreen(b)) }
            continue
        }
        var box = boxOf(el)
        if (moving && d!!.kind == Drag.Kind.Move) box = box.translate(d.dx, d.dy)
        if (moving && d!!.kind == Drag.Kind.Resize) box = d.target
        val rotation = el["rotation"].num()
        val topLeft = t.toScreen(Pt(box.x, box.y))
        val size = Size((box.w * t.scale).toFloat(), (box.h * t.scale).toFloat())
        rotate(rotation.toFloat(), t.toScreen(Pt(box.cx, box.cy))) {
            drawRect(brand, topLeft, size, style = Stroke(stroke))
        }
        if (showHandles && d == null) for (name in HANDLES) handle(t.toScreen(rotate(handlePoint(box, name), box, rotation)))
    }
}

private fun handleAt(model: SlidesEditorModel, t: PageTransform, at: Offset, reach: Float): String? {
    val el = model.selected ?: return null
    if (el.type == "line") {
        val a = t.toScreen(Pt(el["x1"].num(), el["y1"].num()))
        val b = t.toScreen(Pt(el["x2"].num(), el["y2"].num()))
        return when {
            (at - a).getDistance() <= reach -> "p1"
            (at - b).getDistance() <= reach -> "p2"
            else -> null
        }
    }
    val box = boxOf(el)
    val rotation = el["rotation"].num()
    return HANDLES.minByOrNull { (t.toScreen(rotate(handlePoint(box, it), box, rotation)) - at).getDistance() }
        ?.takeIf { (t.toScreen(rotate(handlePoint(box, it), box, rotation)) - at).getDistance() <= reach }
}

private fun zoomAround(model: SlidesEditorModel, focus: Offset, zoom: Float) {
    val view = model.canvas
    val w = model.deck.pageWidth(); val h = model.deck.pageHeight()
    val page = view.transform(w, h).toPage(focus)
    view.zoom = zoom.coerceIn(1f, CanvasView.MAX_ZOOM)
    val s = view.fit(w, h) * view.zoom
    view.place(focus.x - page.x.toFloat() * s, focus.y - page.y.toFloat() * s, w, h)
}

/** 双指缩放：手指下的页面位置保持不动。 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.pinchZoom(model: SlidesEditorModel) {
    val view = model.canvas
    val w = model.deck.pageWidth(); val h = model.deck.pageHeight()
    var previous: Pair<Offset, Float>? = null
    while (true) {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        event.changes.forEach { it.consume() }
        if (pressed.size < 2) { previous = null; continue }
        val a = pressed[0].position; val b = pressed[1].position
        val centroid = (a + b) / 2f
        val spread = hypot(a.x - b.x, a.y - b.y)
        previous?.let { (lastCentroid, lastSpread) ->
            val page = view.transform(w, h).toPage(lastCentroid)
            view.zoom = (view.zoom * spread / max(1f, lastSpread)).coerceIn(1f, CanvasView.MAX_ZOOM)
            val s = view.fit(w, h) * view.zoom
            view.place(centroid.x - page.x.toFloat() * s, centroid.y - page.y.toFloat() * s, w, h)
        }
        previous = centroid to spread
    }
    if (view.zoom <= 1.02f) view.reset()
}

private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.panCanvas(model: SlidesEditorModel, first: PointerInputChange) {
    val view = model.canvas
    val w = model.deck.pageWidth(); val h = model.deck.pageHeight()
    var change = first
    while (change.pressed) {
        view.pan += change.positionChange()
        view.clampPan(w, h)
        change.consume()
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } >= 2) { pinchZoom(model); return }
        change = event.changes.firstOrNull { it.id == first.id } ?: return
    }
}

/** 未放大时左右滑动翻页，页面跟手，松手后滑过去或弹回。 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.swipePage(
    model: SlidesEditorModel,
    first: PointerInputChange,
    velocity: VelocityTracker,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val view = model.canvas
    val width = view.viewport.width.toFloat()
    var offset = 0f
    var change = first
    while (change.pressed) {
        offset += change.positionChange().x
        val edge = (offset > 0 && model.index == 0) || (offset < 0 && model.index >= model.pages.size - 1)
        view.swipe = if (edge) offset * 0.3f else offset
        change.consume()
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } >= 2) { view.swipe = 0f; pinchZoom(model); return }
        change = event.changes.firstOrNull { it.id == first.id } ?: break
        velocity.addPosition(change.uptimeMillis, change.position)
    }
    val speed = velocity.calculateVelocity().x
    val direction = when {
        (offset < -width * 0.22f || speed < -900f) && model.index < model.pages.size - 1 -> 1
        (offset > width * 0.22f || speed > 900f) && model.index > 0 -> -1
        else -> 0
    }
    scope.launch {
        if (direction == 0) {
            animate(view.swipe, 0f, animationSpec = spring()) { value, _ -> view.swipe = value }
            return@launch
        }
        animate(view.swipe, -direction * width, animationSpec = tween(160)) { value, _ -> view.swipe = value }
        model.selectPage(model.index + direction)
        animate(direction * width * 0.35f, 0f, animationSpec = tween(200)) { value, _ -> view.swipe = value }
    }
}

/** 移动元素、拖手柄改大小或拖线段端点；松手后写入文稿。 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.dragElement(
    model: SlidesEditorModel,
    t: PageTransform,
    start: Offset,
    first: PointerInputChange,
    handle: String?,
    publish: (Drag?) -> Unit,
    scope: kotlinx.coroutines.CoroutineScope,
) {
    val selected = if (handle != null) listOfNotNull(model.selected) else model.selectedElements
    if (selected.isEmpty()) return
    val kind = when (handle) {
        null -> Drag.Kind.Move
        "p1", "p2" -> Drag.Kind.LineEnd
        else -> Drag.Kind.Resize
    }
    val group = selected.map(::boxOf).reduce(Box::union)
    val d = Drag(kind, handle, group, selected.associateBy { it.id })
    publish(d)
    if (kind != Drag.Kind.LineEnd) scope.launch {
        val layers = model.renderLayers(d.originals.keys) ?: return@launch
        if (!d.released || model.pageImage?.bitmap == null) d.layers = layers.first.asImageBitmap() to layers.second.asImageBitmap()
    }
    val pageW = model.deck.pageWidth(); val pageH = model.deck.pageHeight()
    val ids = d.originals.keys
    val others = model.elements.filter { it.id !in ids }
    var change = first
    while (change.pressed) {
        val dx = ((change.position.x - start.x) / t.scale).toDouble()
        val dy = ((change.position.y - start.y) / t.scale).toDouble()
        when (kind) {
            Drag.Kind.Move -> {
                val s = snap(group, dx, dy, others, pageW, pageH, 6.0 / (t.scale / 2.5))
                d.dx = s.dx; d.dy = s.dy; d.guideX = s.guideX; d.guideY = s.guideY
                d.target = group.translate(s.dx, s.dy)
            }
            Drag.Kind.Resize -> {
                val original = d.originals.values.first()
                val keep = original.type == "image" && handle!!.length == 2
                d.target = resizeBox(group, handle!!, dx, dy, keep)
            }
            Drag.Kind.LineEnd -> { d.dx = dx; d.dy = dy }
        }
        change.consume()
        change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
    }
    d.released = true
    d.guideX = null; d.guideY = null
    val changed = when (kind) {
        Drag.Kind.Move -> (d.dx != 0.0 || d.dy != 0.0) && model.changeElements(ids) { el ->
            setBox(el, boxOf(d.originals.getValue(el.id)).translate(d.dx, d.dy))
        }
        Drag.Kind.Resize -> d.target != group && model.changeElements(ids) { setBox(it, d.target) }
        Drag.Kind.LineEnd -> model.changeElements(ids) { el ->
            val original = d.originals.getValue(el.id)
            val end = if (handle == "p1") "1" else "2"
            el.with("x$end", original["x$end"].num() + d.dx).with("y$end", original["y$end"].num() + d.dy)
        }
    }
    // 拖动的图层留在屏幕上，直到整页重画完成，松手时不闪。
    if (changed && d.layers != null) scope.launch {
        runCatching { kotlinx.coroutines.withTimeout(2_000) { model.awaitPainted() } }
        publish(null)
    } else publish(null)
}

/** 选中元素上方的浮动操作条，空间不够时放到下方；不进入顶栏、底栏。 */
@Composable
private fun SelectionMenu(model: SlidesEditorModel, t: PageTransform, onClose: () -> Unit, onAi: () -> Unit) {
    val density = LocalDensity.current
    val view = model.canvas
    val selected = model.selectedElements
    if (selected.isEmpty()) return
    val bounds = selected.map { el ->
        val b = boxOf(el)
        val rotation = el["rotation"].num()
        if (rotation == 0.0) b else HANDLES.map { rotate(handlePoint(b, it), b, rotation) }.let { pts ->
            Box.of(Pt(pts.minOf { it.x }, pts.minOf { it.y }), Pt(pts.maxOf { it.x }, pts.maxOf { it.y }))
        }
    }.reduce(Box::union)
    val topLeft = t.toScreen(Pt(bounds.x, bounds.y))
    val bottomRight = t.toScreen(Pt(bounds.right, bounds.bottom))
    val single = selected.singleOrNull()
    val canText = single != null && (single.type == "text" || single.type == "shape")
    var more by remember { mutableStateOf(false) }
    val gap = with(density) { 12.dp.toPx() }
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .zIndex(2f)
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val minY = view.insetTop + gap
                val maxY = constraints.maxHeight - view.insetBottom - p.height - gap
                val cx = (topLeft.x + bottomRight.x) / 2
                val above = topLeft.y - gap - p.height
                val y = if (above >= minY) above else (bottomRight.y + gap).coerceAtMost(maxY).coerceAtLeast(minY)
                val x = (cx - p.width / 2).coerceIn(gap, max(gap, constraints.maxWidth - p.width - gap))
                layout(constraints.maxWidth, constraints.maxHeight) { p.place(x.roundToInt(), y.roundToInt()) }
            }
            .molaGlass(shape)
            .height(40.dp)
            .padding(horizontal = 4.dp),
    ) {
        if (canText) MenuButton("编辑文字") { onClose(); model.beginTextEdit(single!!.id) }
        MenuButton("复制") { model.copySelection(); onClose() }
        if (model.hasClipboard) MenuButton("粘贴") { model.paste() }
        MenuButton("删除") { model.deleteSelection(); onClose() }
        Box {
            TextButton(onClick = { more = true }) { Icon(Icons.Filled.MoreHoriz, contentDescription = "更多") }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                val pick = { action: () -> Unit -> more = false; action() }
                DropdownMenuItem(text = { Text("剪切") }, onClick = { pick { model.cutSelection(); onClose() } })
                DropdownMenuItem(text = { Text("创建副本") }, onClick = { pick { model.duplicateSelection() } })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("置于顶层") }, onClick = { pick { model.arrange("front") } })
                DropdownMenuItem(text = { Text("上移一层") }, onClick = { pick { model.arrange("forward") } })
                DropdownMenuItem(text = { Text("下移一层") }, onClick = { pick { model.arrange("backward") } })
                DropdownMenuItem(text = { Text("置于底层") }, onClick = { pick { model.arrange("back") } })
                if (model.canStartAi) {
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("让 MolaGPT 修改") }, onClick = { pick { onClose(); onAi() } })
                }
            }
        }
    }
}

@Composable
private fun MenuButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
        Text(label, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Clip, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** 页面的缩略图位图，内容不变时复用。 */
@Composable
internal fun rememberSlideBitmap(
    model: SlidesEditorModel,
    deck: JsonObject,
    slide: JsonObject,
    widthPx: Int,
    revision: Int,
    thumbnail: Boolean = true,
): ImageBitmap? {
    val generation by model.fonts.generation.collectAsState()
    val hashes = remember(deck.assets, slide) { slideAssetHashes(deck, slide) }
    val remote = thumbnail && model.painter.usesServerPreview(deck, slide, revision)
    val key = SlidesThumbnails.Key(slide.visual(), layoutOf(deck), hashes, widthPx, generation,
        if (remote) model.doc.id to revision else null)
    var image by remember(key) { mutableStateOf(SlidesThumbnails.cache.get(key)) }
    LaunchedEffect(key, revision, model.doc.refreshGeneration) {
        val cached = SlidesThumbnails.cache.get(key)
        if (cached != null) {
            image = cached
            return@LaunchedEffect
        }
        val rendered = try {
            model.painter.render(deck, slide, widthPx, revision, useServerThumbnail = remote)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            return@LaunchedEffect
        }
        val result = rendered.bitmap.asImageBitmap()
        if (rendered.complete) SlidesThumbnails.cache.put(key, result)
        image = result
    }
    return image
}

/** 缩略图缓存：按页面内容（不含备注）、排版参数、宽度与字体批次。 */
internal object SlidesThumbnails {
    data class Key(
        val slide: JsonObject,
        val layout: String,
        val hashes: Map<String, String?>,
        val width: Int,
        val fonts: Int,
        val preview: Pair<String, Int>?,
    )
    val cache = object : android.util.LruCache<Key, ImageBitmap>(48 shl 20) {
        override fun sizeOf(key: Key, value: ImageBitmap) = value.width * value.height * 4
    }
}
