package com.molagpt.app.feature.slides

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** 页面在画布上的位置：[scale] 为每 pt 的像素数，[left]、[top] 为页面左上角在画布中的像素坐标。 */
internal data class PageTransform(val scale: Float, val left: Float, val top: Float) {
    fun toScreen(p: Pt) = Offset(left + p.x.toFloat() * scale, top + p.y.toFloat() * scale)
    fun toPage(o: Offset) = Pt(((o.x - left) / scale).toDouble(), ((o.y - top) / scale).toDouble())
}

/**
 * 画布视图：画布铺满整屏，顶栏与底栏浮在上面。页面默认在两者之间居中适配，[zoom] 是相对适配的放大倍数，
 * [pan] 是页面中心相对可见区域中心的偏移，放大后页面可以移到栏下面。
 * 编辑文字期间位置固定为 [frozen]，键盘弹出时页面不动，文字编辑页与原生页面保持重合。
 */
@Stable
internal class CanvasView {
    var viewport by mutableStateOf(IntSize.Zero)
    /** 顶栏、底栏盖住的高度（像素），由界面按实际尺寸设置。 */
    var insetTop by mutableFloatStateOf(0f)
    var insetBottom by mutableFloatStateOf(0f)
    /** 页面四周留白与编辑文字时元素上方的留白（像素），由界面按密度设置。 */
    var padding = 0f
    var editTop = 0f
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var frozen by mutableStateOf<PageTransform?>(null)
    /** 左右滑动翻页时页面跟手的位移。 */
    var swipe by mutableFloatStateOf(0f)
    /** 当前页位图的目标宽度（像素），随缩放取整到 256 的倍数。 */
    var renderWidth by mutableIntStateOf(0)
    /** 正在拖动的元素。 */
    var drag by mutableStateOf<Drag?>(null)

    private val visibleHeight get() = viewport.height - insetTop - insetBottom

    fun fit(pageW: Double, pageH: Double): Float {
        if (viewport.width <= 0 || visibleHeight <= 0f) return 0f
        return max(0.01f, min((viewport.width - 2 * padding) / pageW.toFloat(), (visibleHeight - 2 * padding) / pageH.toFloat()))
    }

    fun transform(pageW: Double, pageH: Double): PageTransform {
        frozen?.let { return it }
        val s = fit(pageW, pageH) * zoom
        val w = pageW.toFloat() * s
        val h = pageH.toFloat() * s
        return PageTransform(s, (viewport.width - w) / 2 + pan.x + swipe, insetTop + (visibleHeight - h) / 2 + pan.y)
    }

    /** 按当前缩放把页面左上角放到 ([left], [top])。 */
    fun place(left: Float, top: Float, pageW: Double, pageH: Double) {
        val s = fit(pageW, pageH) * zoom
        pan = Offset(
            left - (viewport.width - pageW.toFloat() * s) / 2,
            top - insetTop - (visibleHeight - pageH.toFloat() * s) / 2,
        )
        clampPan(pageW, pageH)
    }

    fun updateRenderWidth(pageW: Double, pageH: Double) {
        val s = transform(pageW, pageH).scale
        if (s <= 0f) return
        val px = min(MAX_RENDER, ceil(pageW * s / 256).toInt() * 256)
        if (px != renderWidth) renderWidth = max(256, px)
    }

    /** 放大后页面至少有一部分留在画布里。 */
    fun clampPan(pageW: Double, pageH: Double) {
        val s = fit(pageW, pageH) * zoom
        val mx = max(0f, (pageW.toFloat() * s - viewport.width) / 2 + padding * 2)
        val my = max(0f, (pageH.toFloat() * s - visibleHeight) / 2 + padding * 2)
        pan = Offset(pan.x.coerceIn(-mx, mx), pan.y.coerceIn(-my, my))
    }

    fun reset() {
        zoom = 1f
        pan = Offset.Zero
        swipe = 0f
    }

    /** 编辑文字时的页面位置：元素放大到接近画布宽度，靠上放置，键盘弹出后仍在可见区域。 */
    fun editTransform(box: Box, pageW: Double, pageH: Double): PageTransform {
        val current = transform(pageW, pageH)
        val fit = fit(pageW, pageH)
        val limit = max(fit, min(fit * 4f, (MAX_RENDER / pageW).toFloat()))
        val wanted = (viewport.width * 0.9f / box.w.toFloat()).coerceIn(fit, limit)
        val s = max(current.scale, wanted).coerceAtMost(limit)
        val left = (viewport.width - box.w.toFloat() * s) / 2 - box.x.toFloat() * s
        val top = insetTop + editTop - box.y.toFloat() * s
        return PageTransform(s, left, top)
    }

    /** 结束编辑：保持编辑时的位置，换算回缩放与偏移，不跳动。 */
    fun unfreeze(pageW: Double, pageH: Double) {
        val f = frozen ?: return
        frozen = null
        val fit = fit(pageW, pageH)
        if (fit <= 0f) return reset()
        zoom = (f.scale / fit).coerceIn(1f, MAX_ZOOM)
        if (zoom <= 1.01f) reset() else place(f.left, f.top, pageW, pageH)
    }

    companion object {
        const val MAX_RENDER = 3072
        const val MAX_ZOOM = 5f
    }
}
