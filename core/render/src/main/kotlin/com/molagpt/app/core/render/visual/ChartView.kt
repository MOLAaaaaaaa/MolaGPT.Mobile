package com.molagpt.app.core.render.visual

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.molagpt.app.core.markdown.visual.ChartSpec
import com.molagpt.app.core.markdown.visual.ChartType
import com.molagpt.app.core.markdown.visual.FunctionPlotSpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal val CHART_HEIGHT = 220.dp

/**
 * 内嵌数据图表：折线、柱状、面积、散点、饼图，图例点按显隐，按住横向拖动读数。
 * 固定高度，理由同函数图像。
 *
 * @param onPick 给了就能点选数据，收到从 0 开始的序号；[selected] 是此刻选中的那个。
 */
@Composable
internal fun ChartView(
    spec: ChartSpec,
    modifier: Modifier = Modifier,
    state: ChartState = remember(spec) { ChartState() },
    selected: Int? = null,
    onPick: ((Int) -> Unit)? = null,
) {
    val host = LocalVisualHost.current
    val title = spec.title?.takeIf { it.isNotBlank() }
    // 全屏页由宿主另行组合，图里的数据变了也要跟着变。
    val live by rememberUpdatedState(ChartContent(spec, selected, onPick))
    VisualFrame(
        title = if (LocalVisualEmbedded.current) title else title ?: "图表",
        meta = spec.unit?.takeIf { it.isNotBlank() }?.let { "单位：$it" },
        modifier = modifier,
        onFullscreen = host?.let { h -> { h.openFullscreen { close -> ChartFullscreen(live, state, close) } } },
    ) {
        ChartSurface(
            chart = live,
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .padding(start = visualInset(8.dp), end = visualInset(12.dp), top = 6.dp),
        )
        ChartLegend(spec, state)
    }
}

private class ChartContent(val spec: ChartSpec, val selected: Int?, val onPick: ((Int) -> Unit)?)

@Composable
private fun ChartFullscreen(chart: ChartContent, state: ChartState, close: () -> Unit) {
    val canvas = MaterialTheme.colorScheme.background
    val spec = chart.spec
    VisualFullscreenScaffold(
        title = spec.title?.takeIf { it.isNotBlank() } ?: "图表",
        hint = spec.unit?.takeIf { it.isNotBlank() }?.let { "单位：$it" },
        onClose = close,
        canvasColor = canvas,
        topBarOverlap = { 0f },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding(),
                    bottom = innerPadding.calculateBottomPadding(),
                ),
        ) {
            ChartSurface(
                chart = chart,
                state = state,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 8.dp),
                surfaceColor = canvas,
            )
            ChartLegend(spec, state)
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 图例里被隐藏的系列。 */
@Stable
internal class ChartState {
    private val hidden = mutableStateMapOf<Int, Boolean>()
    fun isHidden(series: Int) = hidden[series] == true
    fun toggle(series: Int) { hidden[series] = !isHidden(series) }
}

/** 最近一次画出的图上，某个位置对应第几个数据。 */
private class ChartHits {
    var at: (Offset) -> Int? = { null }
}

@Composable
private fun ChartSurface(
    chart: ChartContent,
    state: ChartState,
    modifier: Modifier,
    surfaceColor: Color? = null,
) {
    val spec = chart.spec
    val palette = rememberVisualPalette()
    val measurer = rememberTextMeasurer(cacheSize = 96)
    var touch by remember(spec) { mutableStateOf<Offset?>(null) }
    val visible = spec.series.indices.filter { !state.isHidden(it) }
    val hits = remember { ChartHits() }
    val onPick by rememberUpdatedState(chart.onPick)
    // 量最宽的分类标签时不必每个都排一遍版。
    val widest = remember(spec) { spec.categories.maxByOrNull { label -> label.sumOf { if (it.code >= 0x2E80) 2L else 1L } }.orEmpty() }
    val gestures = remember(spec) {
        object : VisualGestures {
            override fun onTap(position: Offset) {
                val pick = onPick
                if (pick == null) {
                    touch = if (touch != null) null else position
                } else {
                    touch = null
                    hits.at(position)?.let(pick)
                }
            }

            override fun onScrub(position: Offset) {
                touch = position
            }
        }
    }
    Canvas(modifier = modifier.clipToBounds().visualGestures(spec, fullscreen = false, handler = gestures)) {
        if (size.width < 40 || size.height < 40) return@Canvas
        when (spec.type) {
            ChartType.PIE -> drawPie(spec, palette, measurer, touch, chart.selected, hits)
            ChartType.SCATTER -> drawScatter(spec, visible, palette, measurer, touch, chart.selected, hits)
            else -> drawCategorical(spec, visible, widest, palette, measurer, touch, surfaceColor ?: palette.surface, chart.selected, hits)
        }
    }
}

@Composable
private fun ChartLegend(spec: ChartSpec, state: ChartState) {
    val palette = rememberVisualPalette()
    val inset = visualInset(8.dp)
    if (spec.totalPoints > ChartSpec.MAX_POINTS) {
        Text(
            text = "共 ${spec.totalPoints} 个点，图中为前 ${ChartSpec.MAX_POINTS} 个",
            style = MaterialTheme.typography.labelSmall,
            color = palette.muted,
            modifier = Modifier.padding(horizontal = inset + 6.dp).padding(top = 4.dp),
        )
    }
    val entries = ArrayList<Triple<Int, String, Boolean>>()
    if (spec.type == ChartType.PIE) {
        val values = spec.series[0].values
        val total = values.sumOf { v -> if (v != null && v > 0) v else 0.0 }
        for (i in spec.categories.indices) {
            val value = values.getOrNull(i) ?: continue
            if (value <= 0) continue
            entries += Triple(i, "${spec.categories[i]}  ${VisualFormat.percent(value / total)}", false)
        }
    } else if (spec.series.size > 1 || spec.series[0].name.isNotBlank()) {
        spec.series.forEachIndexed { i, s -> entries += Triple(i, s.name, spec.series.size > 1) }
    }
    if (entries.isEmpty()) {
        Spacer(Modifier.height(visualInset(10.dp)))
        return
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(start = inset, end = inset, top = 4.dp, bottom = inset),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        entries.forEach { (index, text, toggle) ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = toggle) { state.toggle(index) }
                    .alpha(if (toggle && state.isHidden(index)) 0.45f else 1f)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(palette.series(index)))
                Spacer(Modifier.width(6.dp))
                Text(text, style = MaterialTheme.typography.bodySmall, color = palette.text)
            }
        }
    }
}

// ---- 分类图（折线 / 柱状 / 面积）----

private fun DrawScope.drawCategorical(
    spec: ChartSpec,
    visible: List<Int>,
    widestCategory: String,
    palette: VisualPalette,
    measurer: TextMeasurer,
    touch: Offset?,
    surfaceColor: Color,
    selected: Int?,
    hits: ChartHits,
) {
    val n = spec.categories.size
    if (n == 0) return
    val stacked = spec.stacked && (spec.type == ChartType.BAR || spec.type == ChartType.AREA)
    fun value(series: Int, category: Int): Double? = spec.series[series].values.getOrNull(category)

    // 柱和面积从零量起；折线看的是变化，硬把零放进来会把 82 → 77 压成一条平线。
    val fromZero = spec.type != ChartType.LINE
    var lo = if (fromZero) 0.0 else Double.POSITIVE_INFINITY
    var hi = if (fromZero) 0.0 else Double.NEGATIVE_INFINITY
    for (c in 0 until n) {
        var positive = 0.0
        var negative = 0.0
        for (s in visible) {
            val v = value(s, c) ?: continue
            if (stacked) {
                if (v >= 0) positive += v else negative += v
            } else {
                lo = min(lo, v)
                hi = max(hi, v)
            }
        }
        if (stacked) {
            lo = min(lo, negative)
            hi = max(hi, positive)
        }
    }
    if (lo > hi) {
        lo = 0.0
        hi = 1.0
    }
    if (hi - lo < 1e-12) {
        val half = if (lo == 0.0) 1.0 else abs(lo) / 2
        if (!fromZero) lo -= half
        hi += if (fromZero) 1.0 else half
    }
    val step = FunctionPlotSpec.niceStep((hi - lo) / 5)
    val yMin = floor(lo / step) * step
    val yMax = ceil(hi / step) * step

    val yLabels = ArrayList<Pair<Double, androidx.compose.ui.text.TextLayoutResult>>()
    var tick = yMin
    while (tick <= yMax + step * 1e-9 && yLabels.size < 40) {
        yLabels += tick to measureLabel(measurer, VisualFormat.tick(tick, step), palette.muted)
        tick += step
    }
    val left = yLabels.maxOf { it.second.size.width } + 8.dp.toPx()
    val bottomBand = 20.dp.toPx()
    val plot = Rect(left, 6.dp.toPx(), size.width - 2.dp.toPx(), size.height - bottomBand)
    fun y(v: Double) = (plot.bottom - (v - yMin) / (yMax - yMin) * plot.height).toFloat()
    val band = plot.width / n
    fun x(c: Int) = plot.left + band * (c + 0.5f)
    hits.at = { p -> if (p.x in plot.left..plot.right) ((p.x - plot.left) / band).toInt().coerceIn(0, n - 1) else null }

    if (selected != null && selected in 0 until n) {
        val width = min(band, 80.dp.toPx())
        drawRoundRect(
            palette.accent.copy(alpha = 0.14f),
            Offset(x(selected) - width / 2, plot.top),
            Size(width, plot.height),
            CornerRadius(6.dp.toPx()),
        )
    }

    for ((v, text) in yLabels) {
        val yy = y(v)
        drawLine(palette.grid, Offset(plot.left, yy), Offset(plot.right, yy), 1f)
        drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), yy - text.size.height / 2f))
    }
    if (yMin <= 0 && yMax >= 0) drawLine(palette.axis, Offset(plot.left, y(0.0)), Offset(plot.right, y(0.0)), 1.2f)

    // 分类标签隔 k 个画一个，不会挤在一起。
    val widest = measureLabel(measurer, widestCategory, palette.muted).size.width + 8.dp.toPx()
    val every = max(1, ceil(widest / max(1f, band)).toInt())
    var c = 0
    while (c < n) {
        val text = measureLabel(measurer, spec.categories[c], palette.muted)
        drawText(text, topLeft = Offset(x(c) - text.size.width / 2f, plot.bottom + 4.dp.toPx()))
        c += every
    }

    if (spec.type == ChartType.BAR) {
        val group = band * 0.72f
        val positiveBase = DoubleArray(n)
        val negativeBase = DoubleArray(n)
        visible.forEachIndexed { k, s ->
            val fill = palette.series(s)
            for (cat in 0 until n) {
                val v = value(s, cat) ?: continue
                val rect = if (stacked) {
                    val from = if (v >= 0) positiveBase[cat] else negativeBase[cat]
                    val to = from + v
                    if (v >= 0) positiveBase[cat] = to else negativeBase[cat] = to
                    Rect(x(cat) - group / 2, min(y(from), y(to)), x(cat) + group / 2, max(y(from), y(to)))
                } else {
                    val width = group / max(1, visible.size)
                    val left0 = x(cat) - group / 2 + width * k
                    Rect(left0 + 1, min(y(0.0), y(v)), left0 + max(1f, width - 2), max(y(0.0), y(v)))
                }
                drawRoundRect(fill, rect.topLeft, rect.size, CornerRadius(2.dp.toPx()))
            }
        }
    } else {
        val cumulative = DoubleArray(n)
        val stroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (s in visible) {
            val points = arrayOfNulls<Offset>(n)
            val lower = arrayOfNulls<Offset>(n)
            for (cat in 0 until n) {
                val v = value(s, cat) ?: continue
                val from = if (stacked) cumulative[cat] else 0.0
                val to = if (stacked) from + v else v
                if (stacked) cumulative[cat] = to
                points[cat] = Offset(x(cat), y(to))
                lower[cat] = Offset(x(cat), y(from))
            }
            val solid = points.filterNotNull()
            if (spec.type == ChartType.AREA) {
                // 数据中断的地方面积也断开，每一段连续的数据各画一块。
                var start = 0
                while (start < n) {
                    var end = start
                    while (end < n && points[end] != null) end++
                    if (end - start >= 2) {
                        val area = Path().apply {
                            moveTo(points[start]!!.x, points[start]!!.y)
                            for (i in start + 1 until end) lineTo(points[i]!!.x, points[i]!!.y)
                            for (i in end - 1 downTo start) lineTo(lower[i]!!.x, lower[i]!!.y)
                            close()
                        }
                        drawPath(area, palette.series(s).copy(alpha = 0.22f))
                    }
                    start = end + 1
                }
            }
            val line = Path()
            var open = false
            for (p in points) {
                if (p == null) {
                    open = false
                    continue
                }
                if (!open) line.moveTo(p.x, p.y) else line.lineTo(p.x, p.y)
                open = true
            }
            drawPath(line, palette.series(s), style = stroke)
            if (n <= 24) {
                for (p in solid) {
                    drawCircle(surfaceColor, 3.dp.toPx(), p)
                    drawCircle(palette.series(s), 3.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                }
            }
        }
    }

    if (touch != null && touch.x in plot.left..plot.right) {
        val cat = ((touch.x - plot.left) / band).toInt().coerceIn(0, n - 1)
        drawLine(palette.axis, Offset(x(cat), plot.top), Offset(x(cat), plot.bottom), 1f)
        val lines = ArrayList<ReadoutLine>()
        lines += ReadoutLine(spec.categories[cat], strong = true)
        for (s in visible) {
            val v = value(s, cat)
            lines += ReadoutLine("${spec.series[s].name}：${v?.let(VisualFormat::readout) ?: "–"}${spec.unit.orEmpty()}", palette.series(s))
        }
        drawReadout(measurer, lines, palette, Offset(x(cat), touch.y))
    }
}

// ---- 散点 ----

private fun DrawScope.drawScatter(
    spec: ChartSpec,
    visible: List<Int>,
    palette: VisualPalette,
    measurer: TextMeasurer,
    touch: Offset?,
    selected: Int?,
    hits: ChartHits,
) {
    val all = visible.flatMap { spec.series[it].points }
    if (all.isEmpty()) return
    val (x0, x1, xStep) = niceRange(all.minOf { it.first }, all.maxOf { it.first })
    val (y0, y1, yStep) = niceRange(all.minOf { it.second }, all.maxOf { it.second })

    val yLabels = ArrayList<Pair<Double, androidx.compose.ui.text.TextLayoutResult>>()
    var v = y0
    while (v <= y1 + yStep * 1e-9 && yLabels.size < 40) {
        yLabels += v to measureLabel(measurer, VisualFormat.tick(v, yStep), palette.muted)
        v += yStep
    }
    val left = yLabels.maxOf { it.second.size.width } + 8.dp.toPx()
    val plot = Rect(left, 6.dp.toPx(), size.width - 6.dp.toPx(), size.height - 20.dp.toPx())
    fun sx(value: Double) = (plot.left + (value - x0) / (x1 - x0) * plot.width).toFloat()
    fun sy(value: Double) = (plot.bottom - (value - y0) / (y1 - y0) * plot.height).toFloat()

    for ((value, text) in yLabels) {
        drawLine(palette.grid, Offset(plot.left, sy(value)), Offset(plot.right, sy(value)), 1f)
        drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), sy(value) - text.size.height / 2f))
    }
    v = x0
    var guard = 0
    while (v <= x1 + xStep * 1e-9 && guard++ < 40) {
        drawLine(palette.grid, Offset(sx(v), plot.top), Offset(sx(v), plot.bottom), 1f)
        val text = measureLabel(measurer, VisualFormat.tick(v, xStep), palette.muted)
        drawText(text, topLeft = Offset(sx(v) - text.size.width / 2f, plot.bottom + 4.dp.toPx()))
        v += xStep
    }

    val reach = 24.dp.toPx()
    /** 离 [at] 最近的点：第几个系列、系列里第几个。 */
    fun nearest(at: Offset): Pair<Int, Int>? {
        var best = reach
        var found: Pair<Int, Int>? = null
        for (s in visible) {
            spec.series[s].points.forEachIndexed { i, p ->
                val d = hypot(at.x - sx(p.first), at.y - sy(p.second))
                if (d < best) {
                    best = d
                    found = s to i
                }
            }
        }
        return found
    }
    hits.at = { nearest(it)?.second }

    for (s in visible) {
        val fill = palette.series(s).copy(alpha = 0.85f)
        spec.series[s].points.forEachIndexed { i, p ->
            drawCircle(fill, (if (i == selected) 7.dp else 3.6.dp).toPx(), Offset(sx(p.first), sy(p.second)))
        }
    }
    touch?.let(::nearest)?.let { (s, i) ->
        val p = spec.series[s].points[i]
        val screen = Offset(sx(p.first), sy(p.second))
        drawCircle(palette.series(s), 6.dp.toPx(), screen, style = Stroke(2.dp.toPx()))
        drawReadout(
            measurer,
            listOf(
                ReadoutLine(spec.series[s].name, palette.series(s), strong = true),
                ReadoutLine("x = ${VisualFormat.readout(p.first)}   y = ${VisualFormat.readout(p.second)}"),
            ),
            palette,
            screen,
        )
    }
}

private fun niceRange(min0: Double, max0: Double): Triple<Double, Double, Double> {
    var lo = min0
    var hi = max0
    if (hi - lo < 1e-12) {
        lo -= 1
        hi += 1
    }
    val step = FunctionPlotSpec.niceStep((hi - lo) / 5)
    return Triple(floor(lo / step) * step, ceil(hi / step) * step, step)
}

// ---- 饼图（环形）----

private fun DrawScope.drawPie(
    spec: ChartSpec,
    palette: VisualPalette,
    measurer: TextMeasurer,
    touch: Offset?,
    selected: Int?,
    hits: ChartHits,
) {
    val values = spec.series[0].values
    val slices = ArrayList<Pair<Int, Double>>()
    for (i in values.indices) {
        if (i >= spec.categories.size) break
        val v = values[i] ?: continue
        if (v > 0) slices += i to v
    }
    val total = slices.sumOf { it.second }
    if (total <= 0) return

    val center = Offset(size.width / 2, size.height / 2)
    val radius = min(size.width, size.height) / 2 - 10.dp.toPx()
    val thickness = radius * 0.44f

    fun sliceAt(at: Offset): Int? {
        val dx = at.x - center.x
        val dy = at.y - center.y
        val r = hypot(dx, dy)
        if (r < radius - thickness - 8.dp.toPx() || r > radius + 12.dp.toPx()) return null
        val angle = (atan2(dy, dx) + PI / 2 + 2 * PI) % (2 * PI)
        var acc = 0.0
        for ((index, value) in slices) {
            acc += value / total * 2 * PI
            if (angle < acc) return index
        }
        return null
    }
    hits.at = ::sliceAt
    val hovered = touch?.let(::sliceAt)

    var start = -90f
    for ((index, value) in slices) {
        val sweep = (value / total * 360).toFloat()
        val grow = if (hovered == index) 5.dp.toPx() else 0f
        val r = radius - thickness / 2 + grow / 2
        drawArc(
            color = palette.series(index).copy(alpha = if (selected == null || selected == index) 1f else 0.4f),
            startAngle = start,
            sweepAngle = max(0.1f, sweep - 0.6f),
            useCenter = false,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2, r * 2),
            style = Stroke(thickness + grow),
        )
        start += sweep
    }

    hovered?.let { h ->
        val value = values[h]!!
        drawReadout(
            measurer,
            listOf(
                ReadoutLine(spec.categories[h], palette.series(h), strong = true),
                ReadoutLine("${VisualFormat.readout(value)}${spec.unit.orEmpty()}（${VisualFormat.percent(value / total)}）"),
            ),
            palette,
            touch,
        )
    }
}
