package com.molagpt.app.feature.slides

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.Xml
import androidx.core.graphics.PathParser
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 把核心输出的页面 SVG 画成位图。只实现核心实际使用的元素与属性（见 slides 仓库 render/svg.ts 与 chart/svg.ts）：
 * 矩形、路径、椭圆、直线与箭头、折线、逐字定位的文字、图片、线性渐变、投影与裁剪。
 * 文字逐字按核心给出的 x 坐标绘制，所以换行与字距和网页、Desktop、PowerPoint 一致。
 */
internal class SlideSvgRenderer(
    private val fonts: SlidesFonts,
    private val image: (assetId: String) -> Bitmap?,
) {
    private class Node(val name: String, val attrs: Map<String, String>) {
        val children = ArrayList<Node>()
        val text = StringBuilder()
    }

    private data class Style(
        val fill: String? = "#000000",
        val fillOpacity: Float = 1f,
        val stroke: String? = null,
        val strokeWidth: Float = 1f,
        val strokeOpacity: Float = 1f,
        val dash: FloatArray? = null,
        val roundJoin: Boolean = false,
        val roundCap: Boolean = false,
        val families: List<String> = emptyList(),
        val fontSize: Float = 16f,
        val bold: Boolean = false,
        val anchor: String = "start",
    )

    private lateinit var canvas: Canvas
    private val defs = HashMap<String, Node>()
    private var layer: Bitmap? = null

    /** [widthPx] 为输出宽度，高度按页面比例；页面背景透明时输出透明位图。 */
    fun render(svg: String, widthPx: Int): Bitmap {
        val root = parse(svg)
        defs.clear()
        collectIds(root)
        val box = root.attrs["viewBox"]?.let(::numbers)
            ?: floatArrayOf(0f, 0f, root.attrs.f("width").takeIf { it > 0 } ?: 960f,
                root.attrs.f("height").takeIf { it > 0 } ?: 540f)
        val scale = widthPx / box[2]
        val heightPx = max(1, (box[3] * scale).roundToInt())
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        canvas.translate(-box[0], -box[1])
        try {
            root.children.forEach { draw(it, Style()) }
        } finally {
            layer?.recycle()
            layer = null
        }
        return bitmap
    }

    private fun parse(svg: String): Node {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(svg))
        val stack = ArrayDeque<Node>()
        var root: Node? = null
        while (true) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    val attrs = HashMap<String, String>(parser.attributeCount * 2)
                    for (i in 0 until parser.attributeCount) attrs[parser.getAttributeName(i)] = parser.getAttributeValue(i)
                    val node = Node(parser.name, attrs)
                    stack.lastOrNull()?.children?.add(node) ?: run { root = node }
                    stack.addLast(node)
                }
                XmlPullParser.TEXT -> stack.lastOrNull()?.text?.append(parser.text)
                XmlPullParser.END_TAG -> stack.removeLast()
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        return root ?: error("页面内容为空")
    }

    private fun collectIds(node: Node) {
        node.attrs["id"]?.let { defs[it] = node }
        node.children.forEach(::collectIds)
    }

    private fun inherit(style: Style, a: Map<String, String>): Style {
        var s = style
        a["fill"]?.let { s = s.copy(fill = it.takeUnless { v -> v == "none" }) }
        a["fill-opacity"]?.toFloatOrNull()?.let { s = s.copy(fillOpacity = it) }
        a["stroke"]?.let { s = s.copy(stroke = it.takeUnless { v -> v == "none" }) }
        a["stroke-width"]?.toFloatOrNull()?.let { s = s.copy(strokeWidth = it) }
        a["stroke-opacity"]?.toFloatOrNull()?.let { s = s.copy(strokeOpacity = it) }
        a["stroke-dasharray"]?.let { s = s.copy(dash = numbers(it).takeIf { d -> d.isNotEmpty() && d.any { v -> v > 0 } }) }
        a["stroke-linejoin"]?.let { s = s.copy(roundJoin = it == "round") }
        a["stroke-linecap"]?.let { s = s.copy(roundCap = it == "round") }
        a["font-family"]?.let { s = s.copy(families = it.split(',').map { f -> f.trim().trim('\'', '"') }.filter(String::isNotEmpty)) }
        a["font-size"]?.toFloatOrNull()?.let { s = s.copy(fontSize = it) }
        a["font-weight"]?.let { s = s.copy(bold = it == "bold" || (it.toIntOrNull() ?: 400) >= 600) }
        a["text-anchor"]?.let { s = s.copy(anchor = it) }
        return s
    }

    private fun draw(node: Node, parent: Style) {
        when (node.name) {
            "defs", "clipPath", "linearGradient", "filter", "marker", "stop", "title", "desc" -> return
        }
        val style = inherit(parent, node.attrs)
        val saved = canvas.save()
        try {
            node.attrs["transform"]?.let { canvas.concat(transform(it)) }
            node.attrs["clip-path"]?.let(::reference)?.let(defs::get)?.let { canvas.clipPath(clipPath(it)) }
            val filter = node.attrs["filter"]?.let(::reference)?.let(defs::get)
                ?.children?.firstOrNull { it.name == "feDropShadow" }
            if (filter != null) withShadow(filter) { drawContent(node, style) } else drawContent(node, style)
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun drawContent(node: Node, style: Style) {
        val opacity = node.attrs["opacity"]?.toFloatOrNull()
        if (node.name == "g" || node.name == "svg") {
            if (opacity != null && opacity < 1f) canvas.saveLayerAlpha(null, (opacity * 255).roundToInt())
            node.children.forEach { draw(it, style) }
            return
        }
        val a = node.attrs
        when (node.name) {
            "rect" -> {
                val r = RectF(a.f("x"), a.f("y"), a.f("x") + a.f("width"), a.f("y") + a.f("height"))
                val rx = a["rx"]?.toFloatOrNull() ?: a["ry"]?.toFloatOrNull() ?: 0f
                val ry = a["ry"]?.toFloatOrNull() ?: rx
                val path = Path().apply { if (rx > 0f || ry > 0f) addRoundRect(r, rx, ry, Path.Direction.CW) else addRect(r, Path.Direction.CW) }
                shape(path, style)
            }
            "path" -> a["d"]?.let { d -> runCatching { PathParser.createPathFromPathData(d) }.getOrNull() }?.let { shape(it, style) }
            "ellipse", "circle" -> {
                val cx = a.f("cx"); val cy = a.f("cy")
                val rx = a["rx"]?.toFloatOrNull() ?: a.f("r"); val ry = a["ry"]?.toFloatOrNull() ?: a.f("r")
                shape(Path().apply { addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW) }, style)
            }
            "polyline", "polygon" -> {
                val p = numbers(a["points"].orEmpty())
                if (p.size >= 4) {
                    val path = Path().apply {
                        moveTo(p[0], p[1])
                        var i = 2
                        while (i + 1 < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
                        if (node.name == "polygon") close()
                    }
                    shape(path, style)
                }
            }
            "line" -> line(node, style)
            "text" -> text(node, style)
            "image" -> image(node, opacity ?: 1f)
        }
    }

    private fun shape(path: Path, style: Style) {
        style.fill?.let { fill ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
            val gradient = reference(fill)?.let(defs::get)?.takeIf { it.name == "linearGradient" }
            if (gradient != null) {
                paint.shader = gradient(gradient)
                paint.alpha = (style.fillOpacity * 255).roundToInt()
            } else {
                paint.color = color(fill, style.fillOpacity) ?: return@let
            }
            canvas.drawPath(path, paint)
        }
        strokePaint(style)?.let { canvas.drawPath(path, it) }
    }

    private fun strokePaint(style: Style): Paint? {
        val stroke = style.stroke ?: return null
        if (style.strokeWidth <= 0f) return null
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = color(stroke, style.strokeOpacity) ?: return null
            strokeWidth = style.strokeWidth
            strokeJoin = if (style.roundJoin) Paint.Join.ROUND else Paint.Join.MITER
            strokeCap = if (style.roundCap) Paint.Cap.ROUND else Paint.Cap.BUTT
            style.dash?.let { d -> pathEffect = DashPathEffect(if (d.size % 2 == 0) d else d + d, 0f) }
        }
    }

    private fun line(node: Node, style: Style) {
        val a = node.attrs
        val x1 = a.f("x1"); val y1 = a.f("y1"); val x2 = a.f("x2"); val y2 = a.f("y2")
        val paint = strokePaint(style) ?: return
        canvas.drawLine(x1, y1, x2, y2, paint)
        val angle = Math.toDegrees(atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())).toFloat()
        a["marker-start"]?.let(::reference)?.let(defs::get)?.let { marker(it, x1, y1, angle, style.strokeWidth, start = true) }
        a["marker-end"]?.let(::reference)?.let(defs::get)?.let { marker(it, x2, y2, angle, style.strokeWidth, start = false) }
    }

    private fun marker(marker: Node, x: Float, y: Float, angle: Float, strokeWidth: Float, start: Boolean) {
        val a = marker.attrs
        val box = a["viewBox"]?.let(::numbers) ?: floatArrayOf(0f, 0f, 3f, 3f)
        val width = a["markerWidth"]?.toFloatOrNull() ?: 3f
        val height = a["markerHeight"]?.toFloatOrNull() ?: 3f
        val orient = a["orient"]
        val rotation = when {
            orient == "auto-start-reverse" && start -> angle + 180f
            orient == "auto" || orient == "auto-start-reverse" -> angle
            else -> orient?.toFloatOrNull() ?: 0f
        }
        val saved = canvas.save()
        canvas.translate(x, y)
        canvas.rotate(rotation)
        canvas.scale(strokeWidth, strokeWidth)
        canvas.scale(width / box[2], height / box[3])
        canvas.translate(-(a["refX"]?.toFloatOrNull() ?: 0f) - box[0], -(a["refY"]?.toFloatOrNull() ?: 0f) - box[1])
        marker.children.forEach { draw(it, Style()) }
        canvas.restoreToCount(saved)
    }

    private fun text(node: Node, style: Style) {
        val a = node.attrs
        val content = node.text.toString().let { if (a["xml:space"] == "preserve") it else it.trim() }
        if (content.isEmpty()) return
        val color = color(style.fill ?: return, style.fillOpacity) ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = style.fontSize
            isSubpixelText = true
            isLinearText = true
            hinting = Paint.HINTING_OFF
        }
        val xs = numbers(a["x"].orEmpty())
        val y = a.f("y")
        val families = style.families.ifEmpty { listOf("") }
        if (xs.size > 1) {
            // 逐字定位：第 i 个码位画在 xs[i]。
            var i = 0
            var offset = 0
            var x = xs.firstOrNull() ?: 0f
            while (offset < content.length) {
                val cp = content.codePointAt(offset)
                val glyph = String(Character.toChars(cp))
                paint.typeface = typefaceFor(cp, families, style.bold)
                x = xs.getOrNull(i) ?: x
                canvas.drawText(glyph, x, y, paint)
                x += paint.measureText(glyph)
                offset += Character.charCount(cp)
                i++
            }
            return
        }
        // 图表文字：只有起点，按 text-anchor 对齐，中西文分别取字体。
        val runs = ArrayList<Pair<String, Typeface>>()
        var offset = 0
        while (offset < content.length) {
            val cp = content.codePointAt(offset)
            val face = typefaceFor(cp, families, style.bold)
            val glyph = String(Character.toChars(cp))
            if (runs.isNotEmpty() && runs.last().second == face) runs[runs.size - 1] = runs.last().first + glyph to face
            else runs.add(glyph to face)
            offset += Character.charCount(cp)
        }
        val widths = runs.map { (t, f) -> paint.typeface = f; paint.measureText(t) }
        var x = (xs.firstOrNull() ?: 0f) - when (style.anchor) {
            "middle" -> widths.sum() / 2f
            "end" -> widths.sum()
            else -> 0f
        }
        runs.forEachIndexed { index, (t, f) ->
            paint.typeface = f
            canvas.drawText(t, x, y, paint)
            x += widths[index]
        }
    }

    /** 字体列表为「西文, 中文」时，CJK 及之后的码位用后一个字体。 */
    private fun typefaceFor(cp: Int, families: List<String>, bold: Boolean): Typeface {
        val family = if (families.size > 1 && cp >= 0x2E80) families.last() else families.first()
        return fonts.typeface(family, bold)
    }

    private fun image(node: Node, opacity: Float) {
        val a = node.attrs
        val href = a["href"] ?: a["xlink:href"] ?: return
        val bitmap = href.removePrefix("asset:").takeIf { href.startsWith("asset:") }
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }?.let(image) ?: return
        val x = a.f("x"); val y = a.f("y"); val w = a.f("width"); val h = a.f("height")
        if (w <= 0f || h <= 0f) return
        val par = a["preserveAspectRatio"].orEmpty()
        val bw = bitmap.width.toFloat(); val bh = bitmap.height.toFloat()
        val target = when {
            par == "none" -> RectF(x, y, x + w, y + h)
            else -> {
                val k = if (par.endsWith("slice")) max(w / bw, h / bh) else min(w / bw, h / bh)
                val dw = bw * k; val dh = bh * k
                RectF(x + (w - dw) / 2, y + (h - dh) / 2, x + (w + dw) / 2, y + (h + dh) / 2)
            }
        }
        val saved = canvas.save()
        canvas.clipRect(x, y, x + w, y + h)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = (opacity * 255).roundToInt() }
        canvas.drawBitmap(bitmap, null, target, paint)
        canvas.restoreToCount(saved)
    }

    private fun clipPath(node: Node): Path {
        val path = Path()
        for (child in node.children) {
            val a = child.attrs
            when (child.name) {
                "rect" -> {
                    val r = RectF(a.f("x"), a.f("y"), a.f("x") + a.f("width"), a.f("y") + a.f("height"))
                    val rx = a["rx"]?.toFloatOrNull() ?: 0f
                    if (rx > 0f) path.addRoundRect(r, rx, a["ry"]?.toFloatOrNull() ?: rx, Path.Direction.CW) else path.addRect(r, Path.Direction.CW)
                }
                "path" -> a["d"]?.let { runCatching { PathParser.createPathFromPathData(it) }.getOrNull() }?.let { path.addPath(it) }
                "ellipse", "circle" -> {
                    val cx = a.f("cx"); val cy = a.f("cy")
                    val rx = a["rx"]?.toFloatOrNull() ?: a.f("r"); val ry = a["ry"]?.toFloatOrNull() ?: a.f("r")
                    path.addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW)
                }
            }
        }
        return path
    }

    private fun gradient(node: Node): Shader {
        val a = node.attrs
        val stops = node.children.filter { it.name == "stop" }
        val colors = stops.map { color(it.attrs["stop-color"] ?: "#000000", it.attrs["stop-opacity"]?.toFloatOrNull() ?: 1f) ?: Color.TRANSPARENT }
        val positions = stops.map { s -> s.attrs["offset"]?.let { if (it.endsWith("%")) it.dropLast(1).toFloatOrNull()?.div(100f) else it.toFloatOrNull() } ?: 0f }
        if (colors.size < 2) {
            val only = colors.firstOrNull() ?: Color.TRANSPARENT
            return LinearGradient(0f, 0f, 1f, 0f, only, only, Shader.TileMode.CLAMP)
        }
        return LinearGradient(a.f("x1"), a.f("y1"), a.f("x2"), a.f("y2"), colors.toIntArray(), positions.toFloatArray(), Shader.TileMode.CLAMP)
    }

    /** 投影：内容先画到图层，取其透明度模糊后按偏移画出阴影，再叠上内容。 */
    private fun withShadow(shadow: Node, content: () -> Unit) {
        val target = canvas
        @Suppress("DEPRECATION")
        val matrix = target.matrix
        val bitmapWidth = target.width; val bitmapHeight = target.height
        val surface = layer?.takeIf { it.width == bitmapWidth && it.height == bitmapHeight }
            ?: Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888).also { layer?.recycle(); layer = it }
        surface.eraseColor(Color.TRANSPARENT)
        val off = Canvas(surface)
        off.setMatrix(matrix)
        canvas = off
        try { content() } finally { canvas = target }
        val a = shadow.attrs
        val vector = floatArrayOf(a.f("dx"), a.f("dy"))
        matrix.mapVectors(vector)
        val sigma = matrix.mapRadius(a.f("stdDeviation"))
        val blur = Paint().apply { if (sigma > 0.6f) maskFilter = BlurMaskFilter((sigma - 0.5f) / 0.57735f, BlurMaskFilter.Blur.NORMAL) }
        val origin = IntArray(2)
        val alpha = surface.extractAlpha(blur, origin)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = color(a["flood-color"] ?: "#000000", a["flood-opacity"]?.toFloatOrNull() ?: 1f) ?: Color.TRANSPARENT
        }
        val saved = target.save()
        target.setMatrix(Matrix())
        target.drawBitmap(alpha, origin[0] + vector[0], origin[1] + vector[1], paint)
        target.drawBitmap(surface, 0f, 0f, null)
        target.restoreToCount(saved)
        alpha.recycle()
    }

    private fun transform(value: String): Matrix {
        val m = Matrix()
        for (match in TRANSFORM.findAll(value)) {
            val v = numbers(match.groupValues[2])
            val t = Matrix()
            when (match.groupValues[1]) {
                "matrix" -> if (v.size == 6) t.setValues(floatArrayOf(v[0], v[2], v[4], v[1], v[3], v[5], 0f, 0f, 1f))
                "translate" -> t.setTranslate(v.getOrElse(0) { 0f }, v.getOrElse(1) { 0f })
                "scale" -> t.setScale(v.getOrElse(0) { 1f }, v.getOrElse(1) { v.getOrElse(0) { 1f } })
                "rotate" -> t.setRotate(v.getOrElse(0) { 0f }, v.getOrElse(1) { 0f }, v.getOrElse(2) { 0f })
            }
            m.preConcat(t)
        }
        return m
    }

    private fun color(value: String, opacity: Float): Int? {
        if (value == "none" || value.startsWith("url(")) return null
        val hex = value.trim().removePrefix("#")
        val rgb = when (hex.length) {
            6 -> hex.toLongOrNull(16)?.toInt()
            3 -> hex.map { "$it$it" }.joinToString("").toLongOrNull(16)?.toInt()
            else -> when (value.lowercase()) { "white" -> 0xFFFFFF; "black" -> 0; else -> null }
        } ?: return null
        val alpha = (opacity.coerceIn(0f, 1f) * 255).roundToInt()
        return (alpha shl 24) or (rgb and 0xFFFFFF)
    }

    private fun reference(value: String): String? = REFERENCE.find(value)?.groupValues?.get(1)

    private fun Map<String, String>.f(key: String): Float = this[key]?.toFloatOrNull() ?: 0f

    private companion object {
        val TRANSFORM = Regex("""(matrix|translate|scale|rotate)\s*\(([^)]*)\)""")
        val REFERENCE = Regex("""url\(#([^)]+)\)""")
        val SEPARATOR = Regex("""[\s,]+""")

        fun numbers(value: String): FloatArray =
            value.trim().split(SEPARATOR).mapNotNull { it.toFloatOrNull() }.toFloatArray()
    }
}
