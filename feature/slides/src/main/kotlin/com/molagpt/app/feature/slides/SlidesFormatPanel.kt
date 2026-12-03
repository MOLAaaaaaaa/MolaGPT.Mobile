package com.molagpt.app.feature.slides

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.molagpt.app.core.render.molaGlass
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale
import kotlin.math.max
import kotlin.math.round

/** 格式面板的标签页，随选中内容变化。 */
private enum class FormatTab(val label: String) {
    Page("页面"), Theme("主题"), Text("文字"), Shape("形状"), Fill("填充"), Stroke("边框"),
    Image("图片"), Line("线条"), Table("表格"), Chart("图表"), Align("对齐"), Arrange("排列"),
}

private fun tabsFor(model: SlidesEditorModel): List<FormatTab> {
    val selected = model.selectedElements
    if (selected.isEmpty()) return listOf(FormatTab.Page, FormatTab.Theme)
    if (selected.size > 1) return listOf(FormatTab.Align, FormatTab.Arrange)
    return when (selected[0].type) {
        "text" -> listOf(FormatTab.Text, FormatTab.Fill, FormatTab.Stroke, FormatTab.Arrange)
        "shape" -> listOf(FormatTab.Shape, FormatTab.Text, FormatTab.Fill, FormatTab.Stroke, FormatTab.Arrange)
        "image" -> listOf(FormatTab.Image, FormatTab.Stroke, FormatTab.Arrange)
        "line" -> listOf(FormatTab.Line, FormatTab.Arrange)
        "table" -> listOf(FormatTab.Table, FormatTab.Arrange)
        "chart" -> listOf(FormatTab.Chart, FormatTab.Arrange)
        else -> listOf(FormatTab.Arrange)
    }
}

/** 从底部升起的格式面板，铺到屏幕底边；页面缩到面板上方继续可见。 */
@Composable
internal fun FormatPanel(model: SlidesEditorModel, pickImage: (replace: String?) -> Unit, onDone: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tabs = tabsFor(model)
    var chosen by remember(model.selection.firstOrNull(), model.selection.size) { mutableStateOf(tabs.first()) }
    val tab = if (chosen in tabs) chosen else tabs.first()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Surface(
        modifier = Modifier.fillMaxWidth().fillMaxHeight(0.46f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = colors.surface,
        shadowElevation = 6.dp,
    ) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                for (t in tabs) {
                    val active = t == tab
                    Column(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable { chosen = t; model.endMerge() }.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            t.label, fontSize = 14.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.width(18.dp).height(2.dp).clip(CircleShape).background(if (active) colors.primary else Color.Transparent))
                    }
                }
            }
            TextButton(onClick = { model.endMerge(); onDone() }) { Text("完成") }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp + navBottom),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val el = model.selected
            when (tab) {
                FormatTab.Page -> PageSection(model)
                FormatTab.Theme -> ThemeSection(model)
                FormatTab.Text -> if (el != null) TextSection(model, el)
                FormatTab.Shape -> if (el != null) ShapeSection(model, el)
                FormatTab.Fill -> if (el != null) FillSection(model, el)
                FormatTab.Stroke -> if (el != null) StrokeSection(model, el)
                FormatTab.Image -> if (el != null) ImageSection(model, el, pickImage)
                FormatTab.Line -> if (el != null) LineSection(model, el)
                FormatTab.Table -> if (el != null) TableSection(model, el)
                FormatTab.Chart -> if (el != null) ChartSection(model, el)
                FormatTab.Align -> AlignSection(model)
                FormatTab.Arrange -> ArrangeSection(model, el)
            }
        }
    }
    }
}

// ------------------------------------------------------------------ 各标签页

@Composable
private fun PageSection(model: SlidesEditorModel) {
    val page = model.page ?: return
    val theme = model.deck["theme"].obj
    val background = page["background"].obj
    ColorField("背景颜色", background?.get("color").str ?: theme?.get("background").str, model) { color ->
        model.changePage("slide.bg") { it.with("background", jsonOf("type" to "solid", "color" to color)) }
    }
    if (background?.get("type").str == "gradient") Note("当前为渐变背景")
    if (background != null) OutlinedButton(onClick = { model.changePage { it.without("background") } }) { Text("跟随主题") }
}

@Composable
private fun ThemeSection(model: SlidesEditorModel) {
    val theme = model.deck["theme"].obj ?: JsonObject(emptyMap())
    fun setTheme(key: String, value: Any?, merge: String? = null) = model.change(merge) { d ->
        d.with("theme", (d["theme"].obj ?: JsonObject(emptyMap())).with(key, value))
    }
    OptionField("中文字体", theme["fontEa"].str, FONT_OPTIONS) { setTheme("fontEa", it) }
    OptionField("西文字体", theme["fontLatin"].str, FONT_OPTIONS) { setTheme("fontLatin", it) }
    ColorField("文字颜色", theme["textColor"].str, model) { setTheme("textColor", it, "theme.textColor") }
    ColorField("页面背景", theme["background"].str, model) { setTheme("background", it, "theme.background") }
}

@Composable
private fun TextSection(model: SlidesEditorModel, el: JsonObject) {
    val body = el["text"].obj
    if (body == null) {
        OutlinedButton(onClick = {
            model.editSelected {
                it.with("text", jsonOf(
                    "paragraphs" to jsonArrayOf(jsonOf("runs" to jsonArrayOf(jsonOf("text" to "输入文字")), "align" to "center")),
                    "valign" to "middle",
                ))
            }
        }) { Text("添加文字") }
        return
    }
    val t = TextStyleInfo.of(model.deck, body)
    OptionField("中文字体", t.fontEa, FONT_OPTIONS) { v -> model.editText { setTextStyle(it, "fontEa", v) } }
    OptionField("西文字体", t.fontLatin, FONT_OPTIONS) { v -> model.editText { setTextStyle(it, "fontLatin", v) } }
    NumberField("字号", t.size, step = 1.0, key = "text.size") { model.styleText("size", it.coerceIn(6.0, 200.0), "text.size") }
    ColorField("颜色", t.color, model) { model.styleText("color", it, "text.color") }
    FieldLabel("样式") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StyleToggle("B", t.bold, weight = FontWeight.Bold) { model.styleText("bold", !t.bold) }
            StyleToggle("I", t.italic, italic = true) { model.styleText("italic", !t.italic) }
            StyleToggle("U", t.underline, decoration = TextDecoration.Underline) { model.styleText("underline", !t.underline) }
            StyleToggle("S", t.strike, decoration = TextDecoration.LineThrough) { model.styleText("strike", !t.strike) }
        }
    }
    ChipsField("对齐", t.align, listOf("left" to "左", "center" to "居中", "right" to "右", "justify" to "两端")) { v ->
        model.editText { b -> setParagraphs(b) { it.with("align", v) } }
    }
    ChipsField("垂直位置", t.valign, listOf("top" to "顶部", "middle" to "中部", "bottom" to "底部")) { v ->
        model.editText { it.with("valign", v) }
    }
    OptionField("行距", t.lineHeight?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "", LINE_HEIGHT_OPTIONS) { v ->
        model.editText { b -> setParagraphs(b) { p -> if (v.isEmpty()) p.without("lineHeight") else p.with("lineHeight", v.toDouble()) } }
    }
    ChipsField("项目符号", t.bullet, BULLET_OPTIONS) { v ->
        model.editText { b -> setParagraphs(b) { p -> if (v == "none") p.without("bullet") else p.with("bullet", jsonOf("type" to v)) } }
    }
}

@Composable
private fun ShapeSection(model: SlidesEditorModel, el: JsonObject) {
    val geometry = el["geometry"].str ?: "rect"
    OptionField("形状", geometry, GEOMETRY_OPTIONS) { v -> model.editSelected { it.with("geometry", v) } }
    if (geometry == "roundRect") {
        NumberField("圆角", el["radius"].num(minOf(el["w"].num(), el["h"].num()) * 0.1667), step = 2.0, key = "shape.radius") { v ->
            model.editSelected("shape.radius") { it.with("radius", max(0.0, v)) }
        }
    }
}

@Composable
private fun FillSection(model: SlidesEditorModel, el: JsonObject) {
    val fill = el["fill"].obj
    val solid = fill?.takeIf { it["type"].str == "solid" }
    fun solidOf(e: JsonObject) = e["fill"].obj?.takeIf { it["type"].str == "solid" } ?: jsonOf("type" to "solid", "color" to "#FFFFFF")
    ChipsField("填充", if (fill == null) "none" else "color", listOf("none" to "无填充", "color" to "纯色")) { v ->
        model.editSelected { e -> if (v == "none") e.without("fill") else e.with("fill", solidOf(e)) }
    }
    if (fill?.get("type").str == "gradient") Note("当前为渐变")
    ColorField("颜色", solid?.get("color").str ?: "#FFFFFF", model) { c ->
        model.editSelected("fill.color") { e -> e.with("fill", solidOf(e).with("color", c)) }
    }
    NumberField("不透明度 %", round(solid?.get("alpha").num(1.0) * 100), step = 5.0, key = "fill.alpha") { v ->
        model.editSelected("fill.alpha") { e ->
            val a = (v / 100).coerceIn(0.0, 1.0)
            e.with("fill", if (a < 1) solidOf(e).with("alpha", a) else solidOf(e).without("alpha"))
        }
    }
}

@Composable
private fun StrokeSection(model: SlidesEditorModel, el: JsonObject) {
    val stroke = el["stroke"].obj
    fun current(e: JsonObject) = e["stroke"].obj ?: jsonOf("color" to "#94A3B8", "width" to 1)
    ColorField("颜色", stroke?.get("color").str ?: "#94A3B8", model) { c ->
        model.editSelected("stroke.color") { e -> e.with("stroke", current(e).with("color", c)) }
    }
    NumberField("线宽", stroke?.get("width").num(), step = 0.5, key = "stroke.width") { v ->
        model.editSelected("stroke.width") { e -> if (v > 0) e.with("stroke", current(e).with("width", v)) else e.without("stroke") }
    }
    if (stroke != null) ChipsField("线型", stroke["dash"].str ?: "solid", DASH_OPTIONS) { v ->
        model.editSelected { e -> e["stroke"].obj?.let { e.with("stroke", it.with("dash", v)) } ?: e }
    }
}

@Composable
private fun ImageSection(model: SlidesEditorModel, el: JsonObject, pickImage: (String?) -> Unit) {
    OutlinedButton(onClick = { pickImage(el.id) }, enabled = model.editable) { Text("替换图片") }
    ChipsField("适应方式", el["fit"].str ?: "cover", FIT_OPTIONS) { v -> model.editSelected { it.with("fit", v) } }
    NumberField("圆角", el["radius"].num(), step = 2.0, key = "image.radius") { v ->
        model.editSelected("image.radius") { if (v > 0) it.with("radius", v) else it.without("radius") }
    }
    NumberField("不透明度 %", round(el["alpha"].num(1.0) * 100), step = 5.0, key = "image.alpha") { v ->
        model.editSelected("image.alpha") { val a = (v / 100).coerceIn(0.0, 1.0); if (a < 1) it.with("alpha", a) else it.without("alpha") }
    }
}

@Composable
private fun LineSection(model: SlidesEditorModel, el: JsonObject) {
    val stroke = el["stroke"].obj ?: jsonOf("color" to "#000000", "width" to 1)
    fun current(e: JsonObject) = e["stroke"].obj ?: jsonOf("color" to "#000000", "width" to 1)
    ColorField("颜色", stroke["color"].str, model) { c -> model.editSelected("line.color") { e -> e.with("stroke", current(e).with("color", c)) } }
    NumberField("线宽", stroke["width"].num(1.0), step = 0.5, key = "line.width") { v ->
        model.editSelected("line.width") { e -> e.with("stroke", current(e).with("width", max(0.25, v))) }
    }
    ChipsField("线型", stroke["dash"].str ?: "solid", DASH_OPTIONS) { v -> model.editSelected { e -> e.with("stroke", current(e).with("dash", v)) } }
    ChipsField("起点", el["startArrow"].str ?: "none", ARROW_OPTIONS) { v -> model.editSelected { it.with("startArrow", v) } }
    ChipsField("终点", el["endArrow"].str ?: "none", ARROW_OPTIONS) { v -> model.editSelected { it.with("endArrow", v) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TableSection(model: SlidesEditorModel, el: JsonObject) {
    val rows = el["rows"].arr?.mapNotNull { it.obj } ?: emptyList()
    val columns = el["columns"].arr?.size ?: 0
    val spans = tableHasSpans(el)
    val border = el["border"].obj
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { model.editSelected(null, ::tableAddRow) }) { Text("加一行") }
        OutlinedButton(onClick = { model.editSelected(null, ::tableRemoveRow) }, enabled = rows.size > 1 && !spans) { Text("删一行") }
        OutlinedButton(onClick = { model.editSelected(null, ::tableAddColumn) }, enabled = !spans) { Text("加一列") }
        OutlinedButton(onClick = { model.editSelected(null, ::tableRemoveColumn) }, enabled = columns > 1 && !spans) { Text("删一列") }
    }
    ColorField("边框颜色", border?.get("color").str ?: "#CBD5E1", model) { c ->
        model.editSelected("table.borderColor") { t ->
            var b = t["border"].obj ?: jsonOf("width" to 1)
            if (b["width"].num() <= 0) b = b.with("width", 1)
            t.with("border", b.with("color", c))
        }
    }
    NumberField("边框线宽", border?.get("width").num(), step = 0.5, key = "table.borderWidth") { v ->
        model.editSelected("table.borderWidth") { t ->
            if (v > 0) t.with("border", (t["border"].obj ?: jsonOf("color" to "#CBD5E1")).with("width", v)) else t.without("border")
        }
    }
    FieldLabel("内容") {
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row["cells"].arr?.mapNotNull { it.obj }?.forEachIndexed { i, cell ->
                        val span = cell["colspan"].num(1.0).toInt().coerceAtLeast(1)
                        CellInput(cellText(cell), width = 112 * span + 4 * (span - 1), multiline = true) { v ->
                            model.editSelected("table.cell:$r:$i") { setCellText(it, r, i, v) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartSection(model: SlidesEditorModel, el: JsonObject) {
    val type = el["chartType"].str ?: "column"
    val pie = type == "pie" || type == "doughnut"
    val series = el["series"].arr?.mapNotNull { it.obj } ?: emptyList()
    val categories = el["categories"].arr ?: JsonArray(emptyList())
    val shown = if (pie) series.take(1) else series
    OptionField("类型", type, CHART_OPTIONS) { v -> model.editSelected { it.with("chartType", v) } }
    OptionField("图例", el["legend"].str ?: if (pie || series.size > 1) "bottom" else "none", LEGEND_OPTIONS) { v ->
        model.editSelected { it.with("legend", v) }
    }
    OptionField("数字格式", el["numberFormat"].str ?: "General", NUMBER_FORMAT_OPTIONS) { v ->
        model.editSelected { if (v == "General") it.without("numberFormat") else it.with("numberFormat", v) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(el["dataLabels"].bool == true, onClick = { model.editSelected { it.with("dataLabels", it["dataLabels"].bool != true) } }, label = { Text("数据标签") })
        if (!pie) FilterChip(el["stacked"].bool == true, onClick = { model.editSelected { it.with("stacked", it["stacked"].bool != true) } }, label = { Text("堆积") })
    }
    FieldLabel("数据") {
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Spacer(Modifier.width(96.dp))
                shown.forEachIndexed { i, s ->
                    CellInput(s["name"].str ?: "", width = 88) { v ->
                        model.editSelected("chart.series:$i") { c -> c.with("series", c["series"].arr!!.replaceAt(i, c["series"].arr!![i].obj!!.with("name", v))) }
                    }
                }
            }
            categories.forEachIndexed { r, category ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CellInput((category as? JsonPrimitive)?.content ?: "", width = 96) { v ->
                        model.editSelected("chart.category:$r") { c -> c.with("categories", c["categories"].arr!!.replaceAt(r, JsonPrimitive(v))) }
                    }
                    shown.forEachIndexed { i, s ->
                        val value = s["values"].arr?.getOrNull(r)
                        val text = if (value == null || value is JsonNull) "" else formatNumber(value.num())
                        CellInput(text, width = 88, numeric = true) { v ->
                            if (v.isNotEmpty() && v.toDoubleOrNull() == null) return@CellInput
                            model.editSelected("chart.value:$i:$r") { c ->
                                val all = c["series"].arr!!
                                val one = all[i].obj!!
                                val values = one["values"].arr!!
                                val next = if (v.isEmpty()) JsonNull else jsonNum(v.toDouble())
                                c.with("series", all.replaceAt(i, one.with("values", values.replaceAt(r, next))))
                            }
                        }
                    }
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            model.editSelected { c ->
                val cats = c["categories"].arr!!
                c.with("categories", cats.plusItem(JsonPrimitive("分类 ${cats.size + 1}")))
                    .with("series", JsonArray(c["series"].arr!!.map { s -> s.obj!!.let { it.with("values", it["values"].arr!!.plusItem(JsonPrimitive(0))) } }))
            }
        }) { Text("加一行") }
        OutlinedButton(enabled = categories.size > 1, onClick = {
            model.editSelected { c ->
                val cats = c["categories"].arr!!
                if (cats.size <= 1) return@editSelected c
                c.with("categories", cats.removeAt(cats.lastIndex))
                    .with("series", JsonArray(c["series"].arr!!.map { s -> s.obj!!.let { it.with("values", it["values"].arr!!.let { v -> if (v.isEmpty()) v else v.removeAt(v.lastIndex) }) } }))
            }
        }) { Text("删一行") }
        if (!pie) {
            OutlinedButton(enabled = series.size < 20, onClick = {
                model.editSelected { c ->
                    val all = c["series"].arr!!
                    c.with("series", all.plusItem(jsonOf(
                        "name" to "系列 ${all.size + 1}",
                        "values" to JsonArray(c["categories"].arr!!.map { JsonPrimitive(0) }),
                    )))
                }
            }) { Text("加一列") }
            OutlinedButton(enabled = series.size > 1, onClick = {
                model.editSelected { c -> c["series"].arr!!.let { if (it.size > 1) c.with("series", it.removeAt(it.lastIndex)) else c } }
            }) { Text("删一列") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlignSection(model: SlidesEditorModel) {
    val count = model.selection.size
    Note("已选择 $count 个元素")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("left" to "左对齐", "hcenter" to "水平居中", "right" to "右对齐", "top" to "顶端对齐", "vmiddle" to "垂直居中", "bottom" to "底端对齐")
            .forEach { (how, label) -> OutlinedButton(onClick = { model.align(how) }) { Text(label) } }
        if (count > 2) {
            OutlinedButton(onClick = { model.distribute(true) }) { Text("水平分布") }
            OutlinedButton(onClick = { model.distribute(false) }) { Text("垂直分布") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArrangeSection(model: SlidesEditorModel, el: JsonObject?) {
    if (el != null && el.type != "line") {
        val b = boxOf(el)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { NumberField("X", b.x, step = 1.0, key = "el.x") { v -> model.editSelected("el.x") { setBox(it, boxOf(it).copy(x = v)) } } }
            Box(Modifier.weight(1f)) { NumberField("Y", b.y, step = 1.0, key = "el.y") { v -> model.editSelected("el.y") { setBox(it, boxOf(it).copy(y = v)) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { NumberField("宽", b.w, step = 1.0, key = "el.w") { v -> model.editSelected("el.w") { setBox(it, boxOf(it).copy(w = max(1.0, v))) } } }
            Box(Modifier.weight(1f)) { NumberField("高", b.h, step = 1.0, key = "el.h") { v -> model.editSelected("el.h") { setBox(it, boxOf(it).copy(h = max(1.0, v))) } } }
        }
        NumberField("旋转", el["rotation"].num(), step = 15.0, key = "el.rotation") { v ->
            model.editSelected("el.rotation") { val r = ((v % 360) + 360) % 360; if (r == 0.0) it.without("rotation") else it.with("rotation", r) }
        }
    }
    FieldLabel("层级") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { model.arrange("front") }) { Text("置于顶层") }
            OutlinedButton(onClick = { model.arrange("forward") }) { Text("上移一层") }
            OutlinedButton(onClick = { model.arrange("backward") }) { Text("下移一层") }
            OutlinedButton(onClick = { model.arrange("back") }) { Text("置于底层") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { model.duplicateSelection() }) { Text("创建副本") }
        OutlinedButton(onClick = { model.deleteSelection() }) { Text("删除", color = MaterialTheme.colorScheme.error) }
    }
}

// ------------------------------------------------------------------ 控件

@Composable
private fun FieldLabel(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsField(label: String, value: String, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    FieldLabel(label) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, text) in options) FilterChip(selected = v == value, onClick = { if (v != value) onPick(v) }, label = { Text(text) })
        }
    }
}

/** 选项较多时用下拉选择。 */
@Composable
private fun OptionField(label: String, value: String?, options: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    FieldLabel(label) {
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, colors.outlineVariant), RoundedCornerShape(10.dp))
                    .clickable { open = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(options.firstOrNull { it.first == value }?.second ?: value.orEmpty(), Modifier.weight(1f), color = colors.onSurface)
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.onSurfaceVariant)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((v, text) in options) DropdownMenuItem(
                    text = { Text(text) },
                    trailingIcon = if (v == value) ({ Icon(Icons.Filled.Check, contentDescription = null) }) else null,
                    onClick = { open = false; if (v != value) onPick(v) },
                )
            }
        }
    }
}

/** 数字：中间可直接输入，两侧按钮按步长增减；连续修改合并为一步撤销。 */
@Composable
private fun NumberField(label: String, value: Double, step: Double, key: String, onChange: (Double) -> Unit) {
    val shown = formatNumber(value)
    var text by remember(key) { mutableStateOf(shown) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(shown, focused) { if (!focused) text = shown }
    val colors = MaterialTheme.colorScheme
    FieldLabel(label) {
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .border(BorderStroke(1.dp, colors.outlineVariant), RoundedCornerShape(10.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onChange(value - step) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Remove, contentDescription = "减小") }
            BasicTextField(
                value = text,
                onValueChange = { input ->
                    text = input
                    input.toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 100000 }?.let(onChange)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = TextStyle(color = colors.onSurface, fontSize = 15.sp, textAlign = TextAlign.Center),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                modifier = Modifier.width(72.dp).onFocusChanged { focused = it.isFocused },
            )
            IconButton(onClick = { onChange(value + step) }, modifier = Modifier.size(40.dp)) { Icon(Icons.Filled.Add, contentDescription = "增大") }
        }
    }
}

/** 表格与图表数据的单元格；外部值变化且未在输入时同步。 */
@Composable
private fun CellInput(value: String, width: Int, multiline: Boolean = false, numeric: Boolean = false, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, focused) { if (!focused) text = value }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; onChange(it) },
        singleLine = !multiline,
        maxLines = if (multiline) 4 else 1,
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
        textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.width(width.dp).onFocusChanged { focused = it.isFocused },
    )
}

@Composable
private fun StyleToggle(
    label: String, on: Boolean, weight: FontWeight = FontWeight.Normal, italic: Boolean = false,
    decoration: TextDecoration? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) colors.primary.copy(alpha = 0.14f) else Color.Transparent)
            .border(BorderStroke(1.dp, if (on) colors.primary else colors.outlineVariant), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontSize = 16.sp, fontWeight = weight, fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = decoration, color = if (on) colors.primary else colors.onSurface,
        )
    }
}

/** 颜色字段：色块与色值，点开选色弹层。 */
@Composable
internal fun ColorField(label: String, value: String?, model: SlidesEditorModel, onPick: (String) -> Unit) {
    val current = value?.takeIf(::isHexColor)?.uppercase() ?: "#000000"
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    FieldLabel(label) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(BorderStroke(1.dp, colors.outlineVariant), RoundedCornerShape(10.dp))
                .clickable { open = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(parseColor(current)).border(1.dp, colors.outlineVariant, RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(10.dp))
            Text(current, color = colors.onSurface, fontSize = 14.sp)
        }
    }
    if (open) ColorSheet(current, deckColors(model.deck), onPick = { onPick(it) }, onDismiss = { open = false; model.endMerge() })
}

internal fun parseColor(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Black)

internal fun formatNumber(value: Double): String {
    val rounded = round(value * 100) / 100
    return if (rounded == Math.rint(rounded)) rounded.toLong().toString() else String.format(Locale.ROOT, "%.2f", rounded).trimEnd('0').trimEnd('.')
}

/** 编辑文字时替换底部工具栏，浮在键盘上方：粗体、斜体、下划线、删除线、颜色与字号作用于选中的字符。 */
@Composable
internal fun TextFormatBar(model: SlidesEditorModel) {
    val colors = MaterialTheme.colorScheme
    val el = model.textEdit?.let { s -> model.pages.firstOrNull { it.id == s.pageId }?.elements?.firstOrNull { it.obj?.id == s.elementId }?.obj }
    val body = el?.get("text").obj
    val t = body?.let { TextStyleInfo.of(model.deck, it) }
    var colorOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .molaGlass(RoundedCornerShape(22.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StyleToggle("B", t?.bold == true, weight = FontWeight.Bold) { model.styleText("bold", t?.bold != true) }
            StyleToggle("I", t?.italic == true, italic = true) { model.styleText("italic", t?.italic != true) }
            StyleToggle("U", t?.underline == true, decoration = TextDecoration.Underline) { model.styleText("underline", t?.underline != true) }
            StyleToggle("S", t?.strike == true, decoration = TextDecoration.LineThrough) { model.styleText("strike", t?.strike != true) }
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).border(BorderStroke(1.dp, colors.outlineVariant), RoundedCornerShape(10.dp))
                    .clickable { colorOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(parseColor(t?.color ?: "#000000")).border(1.dp, colors.outlineVariant, CircleShape))
            }
            StyleToggle("A−", false) { t?.let { model.styleText("size", (it.size - 2).coerceIn(6.0, 200.0)) } }
            Text(t?.size?.let(::formatNumber) ?: "", fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.width(28.dp), textAlign = TextAlign.Center)
            StyleToggle("A+", false) { t?.let { model.styleText("size", (it.size + 2).coerceIn(6.0, 200.0)) } }
        }
        TextButton(onClick = { scope.launch { model.commitTextEdit() } }) { Text("完成") }
    }
    if (colorOpen && t != null) ColorSheet(t.color.uppercase(), deckColors(model.deck), onPick = { model.styleText("color", it, "text.color") }, onDismiss = {
        colorOpen = false
        model.endMerge()
    })
}
