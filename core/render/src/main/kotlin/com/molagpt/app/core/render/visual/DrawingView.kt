package com.molagpt.app.core.render.visual

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.molagpt.app.core.markdown.visual.DrawingScene
import com.molagpt.app.core.markdown.visual.SceneCircle
import com.molagpt.app.core.markdown.visual.ScenePath
import com.molagpt.app.core.markdown.visual.ScenePoint
import kotlin.math.max
import kotlin.math.roundToInt

private val DrawingLabelStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)

/**
 * mola-ui 2.0 的示意图。几何由 [DrawingScene] 算好，这里画图形，并把可能含公式的标签摆上去。
 *
 * @param spots 各标签上一次选的位置，就地更新。
 */
@Composable
internal fun DrawingView(scene: DrawingScene, spots: MutableList<Int>, modifier: Modifier = Modifier) {
    val palette = rememberVisualPalette()
    // 有哪些标签与宽度无关，宽度只决定它们放在哪里。
    val labels = remember(scene) {
        scene.layout(600.0)
        scene.labels.toList()
    }
    Layout(
        content = {
            labels.forEach { label ->
                RichText(
                    text = label.text,
                    style = DrawingLabelStyle,
                    color = if (label.color >= 0) palette.series(label.color) else palette.text,
                    softWrap = false,
                )
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .drawBehind { drawScene(scene, palette) },
    ) { measurables, constraints ->
        scene.layout(constraints.maxWidth.toDp().value.toDouble())
        val texts = measurables.map { it.measure(Constraints()) }
        // 图形在某个宽度下可能缩没了，它的标签也就没有地方放。
        val shown = scene.labels.size
        val boxes = if (shown > texts.size) {
            emptyList()
        } else {
            scene.place(texts.take(shown).map { it.width.toDp().value.toDouble() to it.height.toDp().value.toDouble() }, spots)
        }
        val left = max(0.0, (constraints.maxWidth.toDp().value - scene.width) / 2)
        layout(constraints.maxWidth, scene.height.dp.roundToPx()) {
            boxes.forEachIndexed { i, box ->
                texts[i].place(((left + box.left) * density).roundToInt(), (box.top * density).roundToInt())
            }
        }
    }
}

private fun DrawScope.drawScene(scene: DrawingScene, palette: VisualPalette) {
    val left = max(0f, (size.width - scene.width.toFloat() * density) / 2)
    fun at(p: ScenePoint) = Offset(left + p.x.toFloat() * density, p.y.toFloat() * density)
    fun outline(points: List<ScenePoint>, closed: Boolean) = Path().apply {
        points.forEachIndexed { i, p -> at(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        if (closed) close()
    }

    fun line(dashed: Boolean) = Stroke(
        width = 2.dp.toPx(),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 6.dp.toPx())) else null,
    )

    for (mark in scene.marks) {
        val color = if (mark.color >= 0) palette.series(mark.color) else palette.muted
        when (mark) {
            is SceneCircle -> {
                val radius = mark.radius.toFloat() * density
                if (mark.isDot) {
                    drawCircle(color, radius, at(mark.center))
                } else {
                    if (mark.filled) drawCircle(color.copy(alpha = 0.12f), radius, at(mark.center))
                    drawCircle(color, radius, at(mark.center), style = line(mark.dashed))
                }
            }
            is ScenePath -> {
                val path = outline(mark.points, mark.closed)
                if (mark.filled) drawPath(path, color.copy(alpha = 0.12f))
                drawPath(path, color, style = line(mark.dashed))
                mark.arrow?.let { drawPath(outline(it, true), color, style = Fill) }
            }
        }
    }
}
