package com.molagpt.app.core.markdown.visual

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

data class ScenePoint(val x: Double, val y: Double)

data class SceneBox(val left: Double, val top: Double, val width: Double, val height: Double)

/** 屏幕坐标里的一笔。[color] 是调色板序号，−1 为中性色。 */
sealed interface SceneMark {
    val color: Int
}

class ScenePath(
    val points: List<ScenePoint>,
    val closed: Boolean,
    val filled: Boolean,
    val dashed: Boolean,
    override val color: Int,
    /** 箭头的三个顶点。 */
    val arrow: List<ScenePoint>?,
) : SceneMark

/** 圆；[isDot] 为实心点，没有轮廓。 */
class SceneCircle(
    val center: ScenePoint,
    val radius: Double,
    val filled: Boolean,
    val dashed: Boolean,
    val isDot: Boolean,
    override val color: Int,
) : SceneMark

/** 标签可以放的一个位置：锚点、文字相对锚点的方向、间距。方向 (0, 0) 表示居中压在锚点上。 */
data class SceneSpot(val x: Double, val y: Double, val dx: Double, val dy: Double, val gap: Double)

class SceneLabel(val text: String, val color: Int, internal val spots: List<SceneSpot>, internal val area: Int)

/**
 * mola-ui 2.0 的示意图：数学坐标（y 向上、两轴等比）里的图形换算成屏幕几何，标签避开线条和彼此。
 *
 * 没给范围时视图贴合图形，且只扩不缩，拖滑块时画面不会跟着缩放。
 *
 * @param previous 被替换的那一幅，沿用它的视图。
 */
class DrawingScene(props: Map<String, Any?>, previous: DrawingScene?) {
    private enum class Kind { PATH, CIRCLE, DOT, TEXT }

    private class Shape(
        val kind: Kind,
        val points: List<ScenePoint>,
        val written: Map<*, *>,
        val closed: Boolean = false,
        val radius: Double = 0.0,
        val middle: ScenePoint? = null,
    ) {
        fun has(name: String) = MolaUiExpression.truthy(written[name])
        val filled = written["fill"] != false
        val color = (written["color"] as? Double)?.takeIf { it >= 1 && it == floor(it) }?.let { (it.toInt() - 1) % 6 } ?: -1
        val label = written[if (kind == Kind.TEXT) "text" else "label"]?.let(MolaUiExpression::text)?.takeIf { it.isNotEmpty() }
    }

    private data class Bounds(val x0: Double, val x1: Double, val y0: Double, val y1: Double) {
        operator fun plus(o: Bounds) = Bounds(min(x0, o.x0), max(x1, o.x1), min(y0, o.y0), max(y1, o.y1))
    }

    private class Area(val box: Bounds, val center: ScenePoint, val size: Double)

    private val shapes: List<Shape>
    private val xRange = span(props["x"])
    private val yRange = span(props["y"])
    private val seen: Bounds

    private val _marks = ArrayList<SceneMark>()
    private val _labels = ArrayList<SceneLabel>()
    private val strokes = ArrayList<Pair<ScenePoint, ScenePoint>>()
    private val areas = ArrayList<Area>()

    init {
        // shapes 的一项本身可以是表达式，一次给出好几个图形。
        val written = (props["shapes"] as? List<*>).orEmpty().flatMap { it as? List<*> ?: listOf(it) }.take(MAX_SHAPES)
        if (written.isEmpty()) throw MolaUiExpressionException("shapes 里没有图形")
        shapes = written.mapIndexedNotNull { i, item ->
            val map = item as? Map<*, *> ?: throw MolaUiExpressionException("第 ${i + 1} 个图形不是对象")
            if ("if" in map && !MolaUiExpression.truthy(map["if"])) return@mapIndexedNotNull null
            read(map, i + 1)?.takeIf { shape ->
                shape.points.isNotEmpty() && shape.points.all { it.x.isFinite() && it.y.isFinite() } && shape.radius.isFinite()
            }
        }
        seen = if (previous == null) bounds() else bounds() + previous.seen
    }

    val isEmpty get() = shapes.isEmpty()
    var width = 0.0
        private set
    var height = 0.0
        private set

    /** 按书写顺序，后写的压在上面。 */
    val marks: List<SceneMark> get() = _marks
    val labels: List<SceneLabel> get() = _labels

    // ---- reading -------------------------------------------------------------

    /** 漏写字段是模型的错，要报出来；字段此刻没有数值（像在无穷远处）只表示这一刻不画它。 */
    private fun read(map: Map<*, *>, order: Int): Shape? {
        val type = MolaUiExpression.text(map["type"])
        fun need(vararg fields: String) {
            for (field in fields) if (field !in map) throw MolaUiExpressionException("第 $order 个图形（${NAMES[type]}）缺少 $field")
        }

        fun at(field: String) = point(map[field])
        fun value(field: String) = map[field] as? Double ?: Double.NaN
        return when (type) {
            "line" -> if ("to" !in map && "angle" in map) {
                need("from", "length")
                Shape(Kind.PATH, listOf(at("from"), along(at("from"), value("length"), value("angle"))), map)
            } else {
                need("from", "to")
                Shape(Kind.PATH, listOf(at("from"), at("to")), map)
            }
            "polyline", "polygon" -> {
                need("points")
                Shape(Kind.PATH, (map["points"] as? List<*>).orEmpty().take(MAX_POINTS).map(::point), map, closed = type == "polygon")
            }
            "rect" -> {
                need("center", "size")
                val center = at("center")
                val size = at("size")
                val angle = (if ("angle" in map) value("angle") else 0.0) * PI / 180
                val corners = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (sx, sy) ->
                    val x = sx * size.x / 2
                    val y = sy * size.y / 2
                    ScenePoint(center.x + x * cos(angle) - y * sin(angle), center.y + x * sin(angle) + y * cos(angle))
                }
                Shape(Kind.PATH, corners, map, closed = true)
            }
            "arc" -> {
                need("center", "r", "start", "end")
                val start = value("start")
                val sweep = value("end") - start
                if (!sweep.isFinite()) return null
                val steps = ceil(abs(sweep) / 3).coerceIn(2.0, 180.0).toInt()
                fun on(k: Double) = along(at("center"), value("r"), start + sweep * k / steps)
                Shape(Kind.PATH, (0..steps).map { on(it.toDouble()) }, map, middle = on(steps / 2.0))
            }
            "circle" -> {
                need("center", "r")
                Shape(Kind.CIRCLE, listOf(at("center")), map, closed = true, radius = abs(value("r")))
            }
            "point" -> {
                need("at")
                Shape(Kind.DOT, listOf(at("at")), map)
            }
            "text" -> {
                need("at", "text")
                Shape(Kind.TEXT, listOf(at("at")), map)
            }
            else -> throw MolaUiExpressionException("第 $order 个图形的 type 不支持 $type")
        }
    }

    private fun bounds(): Bounds = shapes.fold(NOTHING) { box, shape ->
        shape.points.fold(box) { inner, p ->
            inner + Bounds(p.x - shape.radius, p.x + shape.radius, p.y - shape.radius, p.y + shape.radius)
        }
    }

    // ---- layout ----------------------------------------------------------------

    /** 按可用宽度（dp）算出尺寸和几何。 */
    fun layout(available: Double) {
        _marks.clear()
        _labels.clear()
        strokes.clear()
        areas.clear()
        width = available.coerceIn(240.0, 760.0)
        height = 0.0
        if (!seen.x0.isFinite()) return

        var x0 = xRange?.min ?: seen.x0
        var x1 = xRange?.max ?: seen.x1
        var y0 = yRange?.min ?: seen.y0
        var y1 = yRange?.max ?: seen.y1
        var span = max(x1 - x0, y1 - y0)
        if (!(span > 0)) span = 1.0
        // 全在一条直线上时，另一个方向也要留出一点余地。
        val dx = max(0.0, span * 0.2 - (x1 - x0)) / 2
        val dy = max(0.0, span * 0.2 - (y1 - y0)) / 2
        x0 -= dx
        x1 += dx
        y0 -= dy
        y1 += dy

        val inner = width - MARGIN * 2
        height = round((inner * (y1 - y0) / (x1 - x0) + MARGIN * 2).coerceIn(150.0, if (width < 520) width else 440.0))
        val scale = min(inner / (x1 - x0), (height - MARGIN * 2) / (y1 - y0))
        val screen = { p: ScenePoint ->
            ScenePoint(width / 2 + (p.x - (x0 + x1) / 2) * scale, height / 2 - (p.y - (y0 + y1) / 2) * scale)
        }
        if (isEmpty) return
        val box = bounds()
        val middle = screen(ScenePoint((box.x0 + box.x1) / 2, (box.y0 + box.y1) / 2))
        for (shape in shapes) add(shape, screen, scale, middle)
    }

    private fun label(shape: Shape, spots: List<SceneSpot>, area: Int = -1) {
        if (shape.label != null) _labels += SceneLabel(shape.label, shape.color, spots, area)
    }

    private fun labelBeside(shape: Shape, at: ScenePoint, dx: Double, dy: Double, gap: Double = 6.0) =
        label(shape, listOf(SceneSpot(at.x, at.y, dx, dy, gap)) + AROUND.map { (ax, ay) -> SceneSpot(at.x, at.y, ax, ay, gap) })

    /** 封闭图形的标签放得下就放中间，否则放在外围。 */
    private fun labelInside(shape: Shape, center: ScenePoint, box: Bounds, roomy: Boolean, size: Double) {
        areas += Area(box, center, size)
        val round = if (shape.kind == Kind.CIRCLE) .71 else 1.0
        fun corner(x: Double, y: Double, dx: Double, dy: Double) =
            SceneSpot(center.x + (x - center.x) * round, center.y + (y - center.y) * round, dx, dy, 2.0)

        val spots = ArrayList<SceneSpot>()
        if (roomy) spots += SceneSpot(center.x, center.y, 0.0, 0.0, 0.0)
        spots += SceneSpot(center.x, box.y0, 0.0, -1.0, 5.0)
        spots += SceneSpot(center.x, box.y1, 0.0, 1.0, 5.0)
        spots += SceneSpot(box.x1, center.y, 1.0, 0.0, 6.0)
        spots += SceneSpot(box.x0, center.y, -1.0, 0.0, 6.0)
        spots += corner(box.x1, box.y0, 1.0, -1.0)
        spots += corner(box.x0, box.y0, -1.0, -1.0)
        spots += corner(box.x1, box.y1, 1.0, 1.0)
        spots += corner(box.x0, box.y1, -1.0, 1.0)
        label(shape, spots, areas.lastIndex)
    }

    private fun add(shape: Shape, screen: (ScenePoint) -> ScenePoint, scale: Double, middle: ScenePoint) {
        val points = shape.points.map(screen)
        val first = points[0]
        when (shape.kind) {
            Kind.TEXT -> label(shape, listOf(SceneSpot(first.x, first.y, 0.0, 0.0, 0.0)))
            Kind.DOT -> {
                _marks += SceneCircle(first, 4.0, filled = true, dashed = false, isDot = true, color = shape.color)
                val distance = distance(first, middle)
                if (distance < 4) {
                    labelBeside(shape, first, .7, -.7, 9.0)
                } else {
                    labelBeside(shape, first, (first.x - middle.x) / distance, (first.y - middle.y) / distance, 9.0)
                }
            }
            Kind.CIRCLE -> {
                val r = shape.radius * scale
                _marks += SceneCircle(first, r, shape.filled, shape.has("dashed"), isDot = false, color = shape.color)
                fun ring(k: Int) = ScenePoint(first.x + r * cos(k * PI / 12), first.y + r * sin(k * PI / 12))
                for (k in 0 until 24) strokes += ring(k) to ring(k + 1)
                val box = Bounds(first.x - r, first.x + r, first.y - r, first.y + r)
                labelInside(shape, first, box, r >= 26 && shape.filled, PI * r * r)
            }
            Kind.PATH -> addPath(shape, points, screen, middle)
        }
    }

    private fun addPath(shape: Shape, points: List<ScenePoint>, screen: (ScenePoint) -> ScenePoint, middle: ScenePoint) {
        val first = points[0]
        val last = points.last()
        val from = points.dropLast(1).lastOrNull { distance(it, last) > .5 } ?: return
        val length = distance(from, last)
        val ux = (last.x - from.x) / length
        val uy = (last.y - from.y) / length
        for (i in 1 until points.size) strokes += points[i - 1] to points[i]
        if (shape.closed) strokes += last to first

        val arrow = shape.has("arrow")
        var line = points
        var head: List<ScenePoint>? = null
        if (arrow) {
            val h = (length * .6).coerceIn(6.0, 11.0)
            line = points.dropLast(1) + ScenePoint(last.x - ux * h * .8, last.y - uy * h * .8)
            fun wing(side: Int) = ScenePoint(last.x - ux * h - uy * side * h * .42, last.y - uy * h + ux * side * h * .42)
            head = listOf(last, wing(1), wing(-1))
        }
        _marks += ScenePath(line, shape.closed, shape.closed && shape.filled, shape.has("dashed"), shape.color, head)

        if (shape.middle != null) {
            val c = screen(point(shape.written["center"]))
            val m = screen(shape.middle)
            val d = max(1e-6, distance(c, m))
            labelBeside(shape, m, (m.x - c.x) / d, (m.y - c.y) / d, 4.0)
        } else if (shape.closed) {
            val box = Bounds(points.minOf { it.x }, points.maxOf { it.x }, points.minOf { it.y }, points.maxOf { it.y })
            val size = abs(
                points.indices.sumOf { i ->
                    val next = points[(i + 1) % points.size]
                    points[i].x * next.y - next.x * points[i].y
                },
            ) / 2
            val center = ScenePoint(points.sumOf { it.x } / points.size, points.sumOf { it.y } / points.size)
            labelInside(shape, center, box, min(box.x1 - box.x0, box.y1 - box.y0) >= 26, size)
        } else if (arrow || points.size > 2) {
            labelBeside(shape, last, ux, uy)
        } else {
            // 放在线段中点旁边、朝图外的一侧。
            val outward = ((first.x + last.x) / 2 - middle.x) * -uy + ((first.y + last.y) / 2 - middle.y) * ux
            val side = if (outward >= 0) 1 else -1
            fun on(k: Double, s: Int) =
                SceneSpot(first.x + (last.x - first.x) * k, first.y + (last.y - first.y) * k, -uy * side * s, ux * side * s, 6.0)
            label(
                shape,
                listOf(
                    on(.5, 1), on(.5, -1), on(.3, 1), on(.7, 1), on(.3, -1), on(.7, -1),
                    SceneSpot(last.x, last.y, ux, uy, 6.0), SceneSpot(first.x, first.y, -ux, -uy, 6.0),
                ),
            )
        }
    }

    // ---- labels ----------------------------------------------------------------

    /**
     * 给每个标签挑位置：先不压到别的标签，再尽量少压线。
     *
     * @param sizes 各标签量好的宽高，按顺序。
     * @param chosen 上一次选的位置，就地更新。它仍不比别处差时就沿用，拖滑块时标签不会跳来跳去。
     */
    fun place(sizes: List<Pair<Double, Double>>, chosen: MutableList<Int>): List<SceneBox> {
        val step = max(1, ceil(strokes.size / 600.0).toInt())
        val lines = strokes.filterIndexed { i, _ -> i % step == 0 }
        val placed = ArrayList<SceneBox>()
        val result = arrayOfNulls<SceneBox>(_labels.size)
        while (chosen.size < _labels.size) chosen += -1

        // 位置固定的文字先占位，再排能挪动的标签。
        for (k in _labels.indices.sortedBy { _labels[it].spots.size > 1 }) {
            val label = _labels[k]
            val (w, h) = sizes[k]
            val own = areas.getOrNull(label.area)
            val nested = own != null && areas.any {
                it.size < own.size * .8 && own.center.x > it.box.x0 && own.center.x < it.box.x1 &&
                    own.center.y > it.box.y0 && own.center.y < it.box.y1
            }
            var best = -1
            var bestCost = Int.MAX_VALUE
            val boxes = label.spots.map { s ->
                SceneBox(
                    (s.x + s.dx * (s.gap + w / 2) - w / 2).coerceIn(2.0, max(2.0, width - w - 2)),
                    (s.y + s.dy * (s.gap + h / 2) - h / 2).coerceIn(2.0, max(2.0, height - h - 2)),
                    w,
                    h,
                )
            }
            boxes.forEachIndexed { i, box ->
                val overlaps = placed.count {
                    box.left < it.left + it.width && it.left < box.left + w && box.top < it.top + it.height && it.top < box.top + h
                }
                val crossings = lines.count { (a, b) -> crosses(a, b, box.left + 1, box.top + 2, w - 2, h - 4) }
                val centered = label.spots[i].dx == 0.0 && label.spots[i].dy == 0.0
                // 图形里还套着别的图形时，中间留给里面的那个。
                val cost = overlaps * 100 + crossings + if (nested && centered) 3 else 0
                if (cost < bestCost || (cost == bestCost && i == chosen[k])) {
                    best = i
                    bestCost = cost
                }
            }
            chosen[k] = best
            result[k] = boxes[best]
            placed += boxes[best]
        }
        return result.map { it!! }
    }

    /** 线段是否穿过方框（Liang–Barsky）。 */
    private fun crosses(a: ScenePoint, b: ScenePoint, left: Double, top: Double, width: Double, height: Double): Boolean {
        val dx = b.x - a.x
        val dy = b.y - a.y
        var from = 0.0
        var to = 1.0
        fun clip(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= 0
            if (p < 0) from = max(from, q / p) else to = min(to, q / p)
            return from <= to
        }
        return clip(-dx, a.x - left) && clip(dx, left + width - a.x) && clip(-dy, a.y - top) && clip(dy, top + height - a.y)
    }

    private companion object {
        const val MAX_SHAPES = 500
        const val MAX_POINTS = 2000
        const val MARGIN = 30.0
        val NAMES = mapOf(
            "line" to "线", "polyline" to "折线", "polygon" to "多边形", "rect" to "矩形",
            "circle" to "圆", "arc" to "弧", "point" to "点", "text" to "文字",
        )
        val AROUND = listOf(
            0.0 to -1.0, 0.0 to 1.0, .75 to -.75, -.75 to -.75, .75 to .75, -.75 to .75, 1.0 to 0.0, -1.0 to 0.0,
        )
        val NOTHING = Bounds(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)

        fun along(from: ScenePoint, length: Double, degrees: Double) =
            ScenePoint(from.x + length * cos(degrees * PI / 180), from.y + length * sin(degrees * PI / 180))

        fun point(value: Any?): ScenePoint {
            val list = value as? List<*>
            return ScenePoint(list?.getOrNull(0) as? Double ?: Double.NaN, list?.getOrNull(1) as? Double ?: Double.NaN)
        }

        fun span(value: Any?): Span? = point(value).let { if (it.x.isFinite() && it.y.isFinite() && it.x < it.y) Span(it.x, it.y) else null }

        fun distance(a: ScenePoint, b: ScenePoint) = hypot(a.x - b.x, a.y - b.y)
    }
}
