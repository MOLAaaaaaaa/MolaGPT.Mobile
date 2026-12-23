package com.molagpt.app.core.render.visual

import android.util.Xml
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import android.graphics.Path as AndroidPath

private data class Shape(val path: Path, val fill: String, val stroke: String, val width: Float)
private data class Vector(val x: Float, val y: Float, val w: Float, val h: Float, val shapes: List<Shape>)
private var icons: Map<String, String>? = null

private fun scalar(s: String) = s.toFloat().also { require(it in -100000f..100000f) }

// Read geometry only. No references, markup rendering or resource loading from the document.
private fun parseVector(xml: String): Vector {
    require(xml.length <= 16384 && xml.trimStart().startsWith("<svg") && "<!" !in xml && "<?" !in xml)
    val parser = Xml.newPullParser()
    parser.setInput(StringReader(xml))
    fun attr(key: String) = parser.getAttributeValue(null, key)
    fun n(key: String) = scalar(attr(key) ?: "0")
    require(parser.nextTag() == XmlPullParser.START_TAG && parser.name == "svg")
    val box = (attr("viewBox") ?: "0 0 24 24").trim().split(Regex("[,\\s]+")).map(::scalar)
    require(box.size == 4 && box[2] >= 1 && box[3] >= 1)
    val fill = attr("fill") ?: "currentColor"
    val stroke = attr("stroke") ?: "none"
    val width = attr("stroke-width") ?: "1"
    val shapes = mutableListOf<Shape>()
    while (parser.nextTag() == XmlPullParser.START_TAG) {
        require(shapes.size < 128)
        val path = when (parser.name) {
            "path" -> PathParser.createPathFromPathData(requireNotNull(attr("d")))
            "polyline", "polygon" -> PathParser.createPathFromPathData("M" + requireNotNull(attr("points")) + if (parser.name == "polygon") "Z" else "")
            "circle" -> AndroidPath().apply { addCircle(n("cx"), n("cy"), n("r"), AndroidPath.Direction.CW) }
            "ellipse" -> AndroidPath().apply {
                val x = n("cx"); val y = n("cy"); val rx = n("rx"); val ry = n("ry")
                addOval(x - rx, y - ry, x + rx, y + ry, AndroidPath.Direction.CW)
            }
            "rect" -> AndroidPath().apply {
                val x = n("x"); val y = n("y")
                addRoundRect(x, y, x + n("width"), y + n("height"), n("rx"), n("rx"), AndroidPath.Direction.CW)
            }
            "line" -> AndroidPath().apply { moveTo(n("x1"), n("y1")); lineTo(n("x2"), n("y2")) }
            else -> error("Unsupported SVG element")
        }
        shapes += Shape(requireNotNull(path).asComposePath(), attr("fill") ?: fill, attr("stroke") ?: stroke,
            scalar(attr("stroke-width") ?: width).coerceIn(0f, 1000f))
        require(parser.nextTag() == XmlPullParser.END_TAG)
    }
    require(shapes.isNotEmpty() && parser.name == "svg")
    return Vector(box[0], box[1], box[2], box[3], shapes)
}

private val rgb = Regex("#[0-9a-fA-F]{3}([0-9a-fA-F]{3})?")
private fun ink(value: String, tint: Color): Color = when {
    value == "none" -> Color.Transparent
    rgb.matches(value) -> {
        val hex = if (value.length == 4) "#" + value.drop(1).map { "$it$it" }.joinToString("") else value
        Color(android.graphics.Color.parseColor(hex))
    }
    else -> tint
}

@Composable
internal inline fun WithIcon(icon: Any?, color: Color, content: @Composable () -> Unit) {
    if (icon == null) content()
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        MolaVector(icon, color, inline = true)
        content()
    }
}

@Composable
internal fun MolaVector(source: Any?, tint: Color, inline: Boolean = false, svg: Boolean = false, label: String = "") {
    val assets = LocalContext.current.assets
    val vector = remember(source) {
        val raw = (if (source is Map<*, *>) source["svg"] else source) as? String ?: return@remember null
        try {
            if (raw.trimStart().startsWith("<svg")) parseVector(raw)
            else {
                val paths = icons ?: assets.open("mola-icons.txt").bufferedReader().useLines { lines ->
                    lines.filter { '|' in it }.associate { it.substringBefore('|') to it.substringAfter('|') }
                }.also { icons = it }
                val d = paths[raw] ?: return@remember null
                val path = requireNotNull(PathParser.createPathFromPathData(d)).asComposePath()
                Vector(0f, 0f, 24f, 24f, listOf(Shape(path, "none", "currentColor", 2f)))
            }
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            null
        } catch (_: RuntimeException) {
            // AndroidX PathParser reports malformed path data as RuntimeException.
            null
        }
    }
    if (vector == null) {
        if (!inline) Text(if (svg) "SVG 格式不支持" else "未找到图标")
        return
    }
    val frame = if (svg) Modifier.fillMaxWidth().height(180.dp) else Modifier.size(if (inline) 16.dp else 24.dp)
    Canvas(frame.clipToBounds().semantics { if (label.isNotEmpty()) contentDescription = label }) {
        val ratio = minOf(size.width / vector.w, size.height / vector.h)
        withTransform({
            translate(center.x - (vector.x + vector.w / 2) * ratio, center.y - (vector.y + vector.h / 2) * ratio)
            scale(ratio, ratio, androidx.compose.ui.geometry.Offset.Zero)
        }) {
            vector.shapes.forEach { shape ->
                if (shape.fill != "none") drawPath(shape.path, ink(shape.fill, tint))
                if (shape.stroke != "none" && shape.width > 0) drawPath(shape.path, ink(shape.stroke, tint),
                    style = Stroke(shape.width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
