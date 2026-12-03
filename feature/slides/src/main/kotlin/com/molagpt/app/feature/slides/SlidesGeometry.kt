package com.molagpt.app.feature.slides

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

/** 页面坐标（pt）中的矩形。 */
internal data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right get() = x + w
    val bottom get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    fun translate(dx: Double, dy: Double) = copy(x = x + dx, y = y + dy)
    fun union(o: Box): Box {
        val l = min(x, o.x); val t = min(y, o.y)
        return Box(l, t, max(right, o.right) - l, max(bottom, o.bottom) - t)
    }
    fun intersects(o: Box) = x < o.right && o.x < right && y < o.bottom && o.y < bottom
    fun inflate(d: Double) = Box(x - d, y - d, w + 2 * d, h + 2 * d)
    fun contains(px: Double, py: Double) = px >= x && px <= right && py >= y && py <= bottom

    companion object {
        fun of(a: Pt, b: Pt) = Box(min(a.x, b.x), min(a.y, b.y), abs(b.x - a.x), abs(b.y - a.y))
    }
}

internal data class Pt(val x: Double, val y: Double) {
    operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)
    operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)
}

internal val HANDLES = listOf("nw", "n", "ne", "e", "se", "s", "sw", "w")

internal fun boxOf(el: JsonObject): Box {
    if (el.type == "line") {
        val x1 = el["x1"].num(); val y1 = el["y1"].num(); val x2 = el["x2"].num(); val y2 = el["y2"].num()
        return Box(min(x1, x2), min(y1, y2), max(1.0, abs(x2 - x1)), max(1.0, abs(y2 - y1)))
    }
    return Box(el["x"].num(), el["y"].num(), max(1.0, el["w"].num()), max(1.0, el["h"].num()))
}

private fun r2(v: Double) = round(v * 100) / 100

/** 把元素移动并缩放到目标框；组合的子元素、表格的列宽行高按比例一起变。 */
internal fun setBox(el: JsonObject, target: Box): JsonObject {
    val old = boxOf(el)
    fun mx(x: Double) = r2(target.x + (x - old.x) * target.w / old.w)
    fun my(y: Double) = r2(target.y + (y - old.y) * target.h / old.h)
    if (el.type == "line") {
        return el.with("x1", mx(el["x1"].num())).with("x2", mx(el["x2"].num()))
            .with("y1", my(el["y1"].num())).with("y2", my(el["y2"].num()))
    }
    var result = el
    el["children"].arr?.let { children ->
        result = result.with("children", JsonArray(children.map { child ->
            val c = child.obj ?: return@map child
            val b = boxOf(c)
            setBox(c, Box(mx(b.x), my(b.y), b.w * target.w / old.w, b.h * target.h / old.h))
        }))
    }
    if (el.type == "table") {
        el["columns"].arr?.let { cols -> result = result.with("columns", JsonArray(cols.map { jsonNum(max(1.0, it.num() * target.w / old.w)) })) }
        el["rows"].arr?.let { rows ->
            result = result.with("rows", JsonArray(rows.map { row ->
                val r = row.obj ?: return@map row
                r.with("height", max(1.0, r["height"].num() * target.h / old.h))
            }))
        }
    }
    return result.with("x", r2(target.x)).with("y", r2(target.y)).with("w", r2(target.w)).with("h", r2(target.h))
}

internal fun handlePoint(box: Box, name: String) = Pt(
    if ('w' in name) box.x else if ('e' in name) box.right else box.cx,
    if ('n' in name) box.y else if ('s' in name) box.bottom else box.cy,
)

/** 绕框中心反向旋转，把点换到元素未旋转时的坐标。 */
internal fun unrotate(p: Pt, box: Box, degrees: Double): Pt {
    if (degrees == 0.0) return p
    val a = -degrees * PI / 180
    val x = p.x - box.cx; val y = p.y - box.cy
    return Pt(box.cx + x * cos(a) - y * sin(a), box.cy + x * sin(a) + y * cos(a))
}

internal fun rotate(p: Pt, box: Box, degrees: Double) = if (degrees == 0.0) p else unrotate(p, box, -degrees)

internal fun distance(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)

internal fun distanceToSegment(p: Pt, a: Pt, b: Pt): Double {
    val dx = b.x - a.x; val dy = b.y - a.y
    val length = dx * dx + dy * dy
    val t = if (length == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
    return distance(p, Pt(a.x + t * dx, a.y + t * dy))
}

/** 最上层被点到的元素；[tolerance] 为页面单位的触控余量。 */
internal fun hitTest(elements: List<JsonObject>, p: Pt, tolerance: Double): JsonObject? {
    for (el in elements.asReversed()) {
        if (el.type == "line") {
            val a = Pt(el["x1"].num(), el["y1"].num()); val b = Pt(el["x2"].num(), el["y2"].num())
            if (distanceToSegment(p, a, b) <= tolerance) return el
            continue
        }
        val box = boxOf(el)
        val local = unrotate(p, box, el["rotation"].num())
        if (box.inflate(tolerance / 3).contains(local.x, local.y)) return el
    }
    return null
}

internal fun resizeBox(from: Box, handle: String, dx: Double, dy: Double, keepRatio: Boolean): Box {
    var x = from.x; var y = from.y; var w = from.w; var h = from.h
    if ('w' in handle) { x += dx; w -= dx }
    if ('e' in handle) w += dx
    if ('n' in handle) { y += dy; h -= dy }
    if ('s' in handle) h += dy
    if (keepRatio && from.w > 0 && from.h > 0) {
        val ratio = from.w / from.h
        if (abs(w - from.w) / from.w > abs(h - from.h) / from.h) {
            val nh = w / ratio
            if ('n' in handle) y += h - nh
            h = nh
        } else {
            val nw = h * ratio
            if ('w' in handle) x += w - nw
            w = nw
        }
    }
    if (w < 4) { if ('w' in handle) x -= 4 - w; w = 4.0 }
    if (h < 4) { if ('n' in handle) y -= 4 - h; h = 4.0 }
    return Box(r2(x), r2(y), r2(w), r2(h))
}

internal class Snap(val dx: Double, val dy: Double, val guideX: Double?, val guideY: Double?)

/** 吸附到页面边缘与中线，以及其他元素的边缘与中心；[threshold] 为页面单位。 */
internal fun snap(box: Box, dx: Double, dy: Double, others: List<JsonObject>, width: Double, height: Double, threshold: Double): Snap {
    val xs = mutableListOf(0.0, width / 2, width)
    val ys = mutableListOf(0.0, height / 2, height)
    for (el in others) {
        val b = boxOf(el)
        xs += listOf(b.x, b.cx, b.right)
        ys += listOf(b.y, b.cy, b.bottom)
    }
    fun pick(edges: List<Double>, targets: List<Double>): Pair<Double, Double>? {
        var best: Pair<Double, Double>? = null
        for (edge in edges) for (target in targets) {
            val delta = target - edge
            if (abs(delta) <= threshold && (best == null || abs(delta) < abs(best.first))) best = delta to target
        }
        return best
    }
    val sx = pick(listOf(box.x + dx, box.cx + dx, box.right + dx), xs)
    val sy = pick(listOf(box.y + dy, box.cy + dy, box.bottom + dy), ys)
    return Snap(dx + (sx?.first ?: 0.0), dy + (sy?.first ?: 0.0), sx?.second, sy?.second)
}
