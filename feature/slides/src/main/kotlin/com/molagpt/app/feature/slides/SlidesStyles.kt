package com.molagpt.app.feature.slides

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

// 属性面板的选项与编辑规则，照网页版 panel.ts（Desktop 的 SlidesEditorWindow.Panel 同源）。

internal val FONT_OPTIONS = listOf("Noto Sans SC" to "思源黑体", "Noto Serif SC" to "思源宋体", "LXGW WenKai" to "霞鹜文楷", "Inter" to "Inter")
internal val GEOMETRY_OPTIONS = listOf(
    "rect" to "矩形", "roundRect" to "圆角矩形", "ellipse" to "椭圆", "triangle" to "三角形", "rightTriangle" to "直角三角形",
    "diamond" to "菱形", "parallelogram" to "平行四边形", "trapezoid" to "梯形", "pentagon" to "五边形", "hexagon" to "六边形",
    "octagon" to "八边形", "star5" to "五角星", "chevron" to "V 形箭头", "homePlate" to "五边形箭头",
    "rightArrow" to "右箭头", "leftArrow" to "左箭头", "upArrow" to "上箭头", "downArrow" to "下箭头",
)
internal val CHART_OPTIONS = listOf("column" to "柱形图", "bar" to "条形图", "line" to "折线图", "area" to "面积图", "pie" to "饼图", "doughnut" to "环形图")
internal val ARROW_OPTIONS = listOf("none" to "无", "triangle" to "三角", "arrow" to "箭头", "oval" to "圆点", "diamond" to "菱形")
internal val DASH_OPTIONS = listOf("solid" to "实线", "dash" to "虚线", "dot" to "点线", "dashDot" to "点划线")
internal val LINE_HEIGHT_OPTIONS = listOf("" to "单倍", "1.0" to "1.0", "1.3" to "1.3", "1.5" to "1.5", "1.8" to "1.8", "2.0" to "2.0")
internal val BULLET_OPTIONS = listOf("none" to "无", "bullet" to "圆点", "number" to "编号")
internal val FIT_OPTIONS = listOf("cover" to "裁切填满", "contain" to "完整显示", "stretch" to "拉伸")
internal val LEGEND_OPTIONS = listOf("none" to "不显示", "top" to "上", "bottom" to "下", "left" to "左", "right" to "右")
internal val NUMBER_FORMAT_OPTIONS = listOf(
    "General" to "常规", "0" to "整数", "0.0" to "一位小数", "#,##0" to "千分位", "0%" to "百分比", "0.0%" to "百分比一位小数",
)
internal val COMMON_COLORS = listOf(
    "#000000", "#1F2937", "#475569", "#94A3B8", "#CBD5E1", "#E5E7EB", "#F8FAFC", "#FFFFFF",
    "#DC2626", "#EA580C", "#F59E0B", "#16A34A", "#0F766E", "#2563EB", "#7C3AED", "#DB2777",
)

/** 整段文字共用的样式：第一段第一个片段，依次回落到段落、文字框与主题默认值。 */
internal data class TextStyleInfo(
    val size: Double, val color: String, val bold: Boolean, val italic: Boolean, val underline: Boolean, val strike: Boolean,
    val fontEa: String, val fontLatin: String, val align: String, val valign: String, val lineHeight: Double?, val bullet: String,
) {
    companion object {
        fun of(deck: JsonObject, body: JsonObject): TextStyleInfo {
            val p = body["paragraphs"].arr?.firstNotNullOfOrNull { it.obj }
            val run = p?.get("runs").arr?.firstNotNullOfOrNull { it.obj }
            fun get(key: String): JsonElement? = run?.get(key) ?: p?.get("style").obj?.get(key) ?: body["style"].obj?.get(key)
            val theme = deck["theme"].obj
            return TextStyleInfo(
                size = get("size").num(18.0),
                color = get("color").str ?: theme?.get("textColor").str ?: "#000000",
                bold = get("bold").bool ?: false, italic = get("italic").bool ?: false,
                underline = get("underline").bool ?: false, strike = get("strike").bool ?: false,
                fontEa = get("fontEa").str ?: theme?.get("fontEa").str ?: "Noto Sans SC",
                fontLatin = get("fontLatin").str ?: theme?.get("fontLatin").str ?: "Noto Sans SC",
                align = p?.get("align").str ?: "left",
                valign = body["valign"].str ?: "top",
                lineHeight = p?.get("lineHeight")?.takeIf { it !is JsonNull }?.num(),
                bullet = p?.get("bullet").obj?.get("type").str ?: "none",
            )
        }
    }
}

/** 给整段文字设样式：写在文字框的 style 上，并去掉段落与片段上的同名设置。 */
internal fun setTextStyle(body: JsonObject, key: String, value: Any?): JsonObject {
    val style = (body["style"].obj ?: JsonObject(emptyMap())).with(key, value)
    val paragraphs = body["paragraphs"].arr ?: JsonArray(emptyList())
    return body.with("style", style).with("paragraphs", JsonArray(paragraphs.map { item ->
        val p = item.obj ?: return@map item
        var next = p
        p["style"].obj?.let { next = next.with("style", it.without(key)) }
        p["runs"].arr?.let { runs -> next = next.with("runs", JsonArray(runs.map { r -> r.obj?.without(key) ?: r })) }
        next
    }))
}

internal fun setParagraphs(body: JsonObject, edit: (JsonObject) -> JsonObject): JsonObject =
    body.with("paragraphs", JsonArray((body["paragraphs"].arr ?: JsonArray(emptyList())).map { it.obj?.let(edit) ?: it }))

internal fun paragraphText(paragraph: JsonObject): String =
    paragraph["runs"].arr?.joinToString("") { it.obj?.get("text").str ?: "" } ?: ""

/** 单元格文字按行写回：每行一段，沿用第一段与第一个片段的样式。 */
internal fun setCellText(table: JsonObject, row: Int, index: Int, value: String): JsonObject {
    val rows = table["rows"].arr ?: return table
    val r = rows.getOrNull(row)?.obj ?: return table
    val cells = r["cells"].arr ?: return table
    val cell = cells.getOrNull(index)?.obj ?: return table
    val template = cell["text"].obj?.get("paragraphs").arr?.firstNotNullOfOrNull { it.obj }
    val run0 = template?.get("runs").arr?.firstNotNullOfOrNull { it.obj }
    val paragraphs = value.split('\n').map { line ->
        val run = (run0 ?: JsonObject(emptyMap())).with("text", line)
        (template ?: JsonObject(emptyMap())).with("runs", if (line.isEmpty()) JsonArray(emptyList()) else jsonArrayOf(run))
    }
    val text = (cell["text"].obj ?: JsonObject(emptyMap())).with("paragraphs", JsonArray(paragraphs))
    return table.with("rows", rows.replaceAt(row, r.with("cells", cells.replaceAt(index, cell.with("text", text)))))
}

internal fun cellText(cell: JsonObject): String =
    cell["text"].obj?.get("paragraphs").arr?.mapNotNull { it.obj }?.joinToString("\n", transform = ::paragraphText) ?: ""

internal fun tableAddRow(t: JsonObject): JsonObject {
    val rows = t["rows"].arr ?: return t
    val last = rows.lastOrNull()?.obj ?: return t
    val first = last["cells"].arr?.firstNotNullOfOrNull { it.obj }
    val cells = (t["columns"].arr ?: JsonArray(emptyList())).map {
        val text = first?.get("text").obj ?: return@map JsonObject(emptyMap())
        val paragraph = (text["paragraphs"].arr?.firstNotNullOfOrNull { p -> p.obj } ?: JsonObject(emptyMap())).with("runs", jsonArrayOf())
        jsonOf("text" to text.with("paragraphs", jsonArrayOf(paragraph)))
    }
    return t.with("rows", rows.plusItem(jsonOf("height" to last["height"].num(), "cells" to JsonArray(cells))))
        .with("h", t["h"].num() + last["height"].num())
}

internal fun tableRemoveRow(t: JsonObject): JsonObject {
    val rows = t["rows"].arr ?: return t
    if (rows.size <= 1) return t
    return t.with("h", t["h"].num() - rows.last().obj?.get("height").num()).with("rows", rows.removeAt(rows.lastIndex))
}

internal fun tableAddColumn(t: JsonObject): JsonObject {
    val columns = t["columns"].arr ?: return t
    val width = columns.lastOrNull().num()
    return t.with("columns", columns.plusItem(jsonNum(width)))
        .with("rows", JsonArray((t["rows"].arr ?: JsonArray(emptyList())).map { row ->
            val r = row.obj ?: return@map row
            r.with("cells", (r["cells"].arr ?: JsonArray(emptyList())).plusItem(JsonObject(emptyMap())))
        }))
        .with("w", t["w"].num() + width)
}

internal fun tableRemoveColumn(t: JsonObject): JsonObject {
    val columns = t["columns"].arr ?: return t
    if (columns.size <= 1) return t
    return t.with("w", t["w"].num() - columns.last().num()).with("columns", columns.removeAt(columns.lastIndex))
        .with("rows", JsonArray((t["rows"].arr ?: JsonArray(emptyList())).map { row ->
            val r = row.obj ?: return@map row
            val cells = r["cells"].arr ?: return@map row
            if (cells.isEmpty()) row else r.with("cells", cells.removeAt(cells.lastIndex))
        }))
}

/** 表格是否有合并单元格；有合并时不增删行列，与网页版一致。 */
internal fun tableHasSpans(t: JsonObject): Boolean = t["rows"].arr.orEmpty().any { row ->
    row.obj?.get("cells").arr.orEmpty().any { c -> c.obj?.get("colspan").num(1.0) > 1 || c.obj?.get("rowspan").num(1.0) > 1 }
}

/** 主题文字色、背景色与色板在前，然后是文稿里出现次数最多的颜色。 */
internal fun deckColors(deck: JsonObject): List<String> {
    val counts = HashMap<String, Int>()
    fun visit(node: JsonElement?) {
        when (node) {
            is JsonArray -> node.forEach(::visit)
            is JsonObject -> for ((key, value) in node) {
                if (key == "color") value.str?.takeIf(::isHexColor)?.uppercase()?.let { counts[it] = (counts[it] ?: 0) + 1 }
                else visit(value)
            }
            else -> Unit
        }
    }
    visit(deck["slides"])
    val theme = deck["theme"].obj
    val palette = theme?.get("palette").arr.orEmpty().mapNotNull { it.str }
    val first = (listOfNotNull(theme?.get("textColor").str, theme?.get("background").str) + palette)
        .filter(::isHexColor).map { it.uppercase() }.distinct()
    return (first + counts.entries.sortedByDescending { it.value }.map { it.key }.filter { it !in first }).distinct().take(16)
}

internal fun isHexColor(value: String?) = value != null && value.length == 7 && value[0] == '#' &&
    value.drop(1).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
