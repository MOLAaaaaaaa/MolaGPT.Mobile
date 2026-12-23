package com.molagpt.app.core.render.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.molagpt.app.core.markdown.visual.DrawingScene
import com.molagpt.app.core.markdown.visual.MolaUiDocument
import com.molagpt.app.core.markdown.visual.MolaUiExpression
import com.molagpt.app.core.markdown.visual.MolaUiExpressionException
import com.molagpt.app.core.markdown.visual.MolaUiFormat
import com.molagpt.app.core.markdown.visual.MolaUiNode
import com.molagpt.app.core.markdown.visual.MolaUiWidget
import com.molagpt.app.core.markdown.visual.SpecResult
import com.molagpt.app.core.markdown.visual.VisualSpec
import com.molagpt.app.core.markdown.visual.cardSpec
import com.molagpt.app.core.markdown.visual.chartSpec
import com.molagpt.app.core.markdown.visual.plotIdentity
import com.molagpt.app.core.markdown.visual.plotRange
import com.molagpt.app.core.markdown.visual.plotSpec
import com.molagpt.app.core.markdown.visual.snapToStep
import com.molagpt.app.core.markdown.visual.statSpec
import com.molagpt.app.core.markdown.visual.tableSpec

private val Gap = 14.dp
private val Rounded = RoundedCornerShape(10.dp)
private val Large = setOf("chart", "function-plot", "data-table", "drawing", "svg", "card", "stat-grid", "card-grid")

private val TitleText = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
private val BodyText = TextStyle(fontSize = 14.sp, lineHeight = 22.sp)
private val LabelText = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
private val NoteText = TextStyle(fontSize = 12.sp, lineHeight = 17.sp)
private val FigureText = TextStyle(fontSize = 21.sp, lineHeight = 27.sp, fontWeight = FontWeight.SemiBold)
private val ValueText = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)

/** 一处界面和它的模型。源码接着往下写时沿用同一个模型，换成别的内容时重建。 */
private class Hosted(private val instanceKey: String) {
    private var source = ""
    private var final = false
    private var tick = 0
    lateinit var widget: MolaUiWidget

    /** 每次重新计算加一。 */
    var revision = 0

    fun show(document: MolaUiDocument, source: String, final: Boolean, tick: Int) {
        if (revision == 0 || source != this.source || final != this.final) {
            if (revision == 0 || !source.startsWith(this.source)) widget = MolaUiWidget(instanceKey)
            widget.load(document, source, final)
            this.source = source
            this.final = final
        } else if (tick != this.tick) {
            widget.refresh()
        } else {
            return
        }
        this.tick = tick
        revision++
    }
}

/**
 * mola-ui 2.0 界面。模型决定有什么、怎么算，外观由这里统一决定。
 *
 * 回答还在写时，已写出的部分就能操作；滑块拖动时一帧只重算一次，没有变化的节点不重组。
 */
@Composable
internal fun MolaUiInterfaceView(document: MolaUiDocument, source: String, final: Boolean, modifier: Modifier = Modifier) {
    val instanceKey = androidx.compose.runtime.saveable.rememberSaveable { java.util.UUID.randomUUID().toString() }
    val hosted = remember(instanceKey) { Hosted(instanceKey) }
    var tick by remember { mutableIntStateOf(0) }
    hosted.show(document, source, final, tick)
    val widget = hosted.widget
    DisposableEffect(widget) {
        val stop = widget.observe { tick++ }
        onDispose { stop() }
    }
    VisualFrame(title = widget.title, modifier = modifier, imageName = "可视化") {
        CompositionLocalProvider(LocalVisualEmbedded provides true) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(Gap),
            ) { Nodes(widget, widget.children, hosted.revision) }
        }
    }
}

// ---- tree --------------------------------------------------------------------

@Composable
private fun Nodes(widget: MolaUiWidget, nodes: List<MolaUiNode>, revision: Int) {
    nodes.forEach { node -> key(node) { Node(widget, node, revision) } }
}

/** [revision] 只用来让容器跟着重组；末端组件只看自己的 version。 */
@Composable
private fun Node(widget: MolaUiWidget, node: MolaUiNode, revision: Int, inRow: Boolean = false) {
    if (!node.isVisible) return
    val failure = node.failure
    when {
        node.isPending -> Pending(node.component)
        failure != null -> Problem(node.component, failure, widget.isFinal)
        node.component == "row" || node.component == "grid" -> FitGrid(
            minColumn = if (node.children.any { it.component in Large }) 260.dp else 124.dp,
            maxColumns = node.number("columns", if (node.component == "grid") 2.0 else 6.0).toInt().coerceIn(1, 6),
        ) {
            node.children.forEach { child ->
                key(child) { if (child.isVisible) Box { Node(widget, child, revision, inRow = true) } }
            }
        }
        node.component == "card" -> Card(widget, node, revision)
        node.component == "tabs" -> Tabs(widget, node, revision)
        node.component == "tab" || node.component == "column" || node.component == "box" -> Column(verticalArrangement = Arrangement.spacedBy(Gap)) { Nodes(widget, node.children, revision) }
        else -> Leaf(widget, node, node.version, widget.isFinal, inRow)
    }
}

@Composable
private fun Leaf(widget: MolaUiWidget, node: MolaUiNode, version: Int, final: Boolean, inRow: Boolean) {
    // 节点原地更新。Leaf 按 version 重组，读取节点的子控件不能再按引用跳过。
    val selected = (node.bound as? Double)?.toInt()
    when (node.component) {
        "text" -> WithIcon(node.props["icon"], rememberVisualPalette().text) { PlainText(node) }
        "icon", "svg" -> MolaVector(node.text(if (node.component == "icon") "name" else "content"),
            rememberVisualPalette().text, svg = node.component == "svg", label = node.text("label").orEmpty())
        "divider" -> androidx.compose.material3.HorizontalDivider(color = rememberVisualPalette().border)
        "badge" -> {
            val palette = rememberVisualPalette()
            val tint = when (node.text("tone")) {
                "good" -> palette.good
                "bad" -> palette.bad
                else -> palette.text
            }
            val badgeText = node.text("text").orEmpty()
            Box(Modifier.background(tint.copy(alpha = 0.10f), Rounded).padding(horizontal = 8.dp, vertical = 3.dp)) {
                WithIcon(node.props["icon"], tint) { RichText(badgeText, LabelText, tint) }
            }
        }
        "progress" -> {
            val value = node.number("value", 0.0).coerceIn(0.0, 1.0).toFloat()
            val palette = rememberVisualPalette()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.text("label")?.let { RichText(it, LabelText, palette.muted) }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(Rounded).background(palette.border)) {
                    Box(Modifier.fillMaxWidth(value).height(6.dp).background(palette.accent))
                }
            }
        }
        "metric" -> Metric(node)
        "slider" -> SliderField(widget, node)
        "number" -> NumberField(widget, node, inRow)
        "select" -> SelectField(widget, node, version)
        "toggle" -> ToggleField(widget, node)
        "button" -> ActionButton(widget, node)
        "drawing" -> Drawing(widget, node, version, final)
        "function-plot" -> Plot(widget, node, version, final)
        "chart" -> Data(node, version, final, MolaUiNode::chartSpec) { spec ->
            val bind = node.bind
            ChartView(
                spec = spec,
                state = remember(node) { widget.viewState(node) { ChartState() } },
                selected = selected,
                onPick = if (bind == null) null else { index -> widget.set(bind, index.toDouble()) },
            )
        }
        "data-table" -> Data(node, version, final, MolaUiNode::tableSpec) { DataTableView(it) }
        "stat-grid" -> Data(node, version, final, MolaUiNode::statSpec) { StatGridView(it) }
        "card-grid" -> Data(node, version, final, MolaUiNode::cardSpec) { CardGridView(it) }
    }
}

@Composable
private fun Pending(component: String) {
    val palette = rememberVisualPalette()
    Box(
        modifier = Modifier.fillMaxWidth().height(96.dp).clip(Rounded).background(palette.grid.copy(alpha = 0.3f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(placeholderLabel(component), style = NoteText, color = palette.muted)
    }
}

/** 一个组件显示不了时说明原因，不影响其余部分。回答还在写时，多半只是还没等到后面的定义。 */
@Composable
private fun Problem(component: String, reason: String, final: Boolean) {
    val what = if (component in Large) "组件" else "这一项"
    Text(
        text = if (final) "${what}无法显示：$reason" else "…",
        style = NoteText,
        color = rememberVisualPalette().muted,
    )
}

// ---- layout ------------------------------------------------------------------

/** 等宽的几列，放得下几列就几列，并让各行尽量排满：放得下四列的六项排成两行三列。 */
@Composable
private fun FitGrid(minColumn: Dp, maxColumns: Int, content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 12.dp.roundToPx()
        if (measurables.isEmpty()) return@Layout layout(width, 0) {}
        val fit = ((width + gap) / (minColumn.roundToPx() + gap)).coerceIn(1, maxColumns)
        val rows = (measurables.size + fit - 1) / fit
        val columns = (measurables.size + rows - 1) / rows
        val cell = (width - (columns - 1) * gap) / columns
        val lines = measurables.map { it.measure(Constraints(minWidth = cell, maxWidth = cell)) }.chunked(columns)
        val heights = lines.map { line -> line.maxOf { it.height } }
        layout(width, heights.sum() + (lines.size - 1) * gap) {
            var y = 0
            lines.forEachIndexed { r, line ->
                line.forEachIndexed { c, item -> item.placeRelative(c * (cell + gap), y) }
                y += heights[r] + gap
            }
        }
    }
}

@Composable
private fun Card(widget: MolaUiWidget, node: MolaUiNode, revision: Int) {
    val palette = rememberVisualPalette()
    Column(
        modifier = Modifier.fillMaxWidth().border(1.dp, palette.border, Rounded).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(Gap),
    ) {
        node.text("title")?.takeIf { it.isNotBlank() }?.let { WithIcon(node.props["icon"], palette.text) { RichText(it, TitleText, palette.text) } }
        Nodes(widget, node.children, revision)
    }
}

@Composable
private fun Tabs(widget: MolaUiWidget, node: MolaUiNode, revision: Int) {
    // 切走再切回来，页里表格的排序、搜索还在。
    val pages = rememberSaveableStateHolder()
    val active = widget.activeTab(node)
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        Segments(node.children.mapIndexed { i, page -> page.text("label") ?: "第 ${i + 1} 页" }, active, Role.Tab, node.children.map { it.props["icon"] }) { widget.selectTab(node, it) }
        node.children.getOrNull(active)?.let { page ->
            pages.SaveableStateProvider(page.path) { Node(widget, page, revision) }
        }
    }
}

/** 几个短选项并排放在一条轨道里，放不下就换行。 */
@Composable
private fun Segments(labels: List<String>, active: Int, role: Role, icons: List<Any?> = emptyList(), onSelect: (Int) -> Unit) {
    val palette = rememberVisualPalette()
    val colors = MaterialTheme.colorScheme
    FlowRow(modifier = Modifier.clip(Rounded).background(colors.surfaceContainer).padding(3.dp)) {
        labels.forEachIndexed { i, label ->
            val chosen = i == active
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .then(if (chosen) Modifier.background(colors.surfaceBright) else Modifier)
                    .selectable(selected = chosen, role = role) { onSelect(i) }
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                val tint = if (chosen) colors.primary else palette.muted
                WithIcon(icons.getOrNull(i), tint) { RichText(label, LabelText.copy(fontWeight = FontWeight.Medium), tint) }
            }
        }
    }
}

// ---- text and figures ----------------------------------------------------------

private val HEADING = Regex("""^#{1,6}\s+""")

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun PlainText(node: MolaUiNode) {
    val palette = rememberVisualPalette()
    val text = node.text("text").orEmpty()
    // 模型有时会在这里写 Markdown 标题。
    val body = text.replaceFirst(HEADING, "")
    when (if (body.length < text.length) "title" else node.text("size")) {
        "title" -> RichText(body, TitleText, palette.text)
        "note" -> RichText(body, NoteText, palette.muted)
        else -> RichText(body, BodyText, palette.text)
    }
}

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun Metric(node: MolaUiNode) {
    val palette = rememberVisualPalette()
    Column {
        node.text("label")?.let { WithIcon(node.props["icon"], palette.muted) { RichText(it, LabelText, palette.muted) } }
        // 数字太长时单位换到下一行，不裁掉。
        FlowRow(itemVerticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = MolaUiFormat.format(node.props["value"], node.text("format")),
                style = FigureText,
                color = when (node.text("tone")) {
                    "good" -> palette.good
                    "bad" -> palette.bad
                    else -> palette.text
                },
            )
            node.text("unit")?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = LabelText, color = palette.muted, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
        node.text("note")?.takeIf { it.isNotEmpty() }?.let { RichText(it, NoteText, palette.muted) }
    }
}

// ---- controls --------------------------------------------------------------------

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun SliderField(widget: MolaUiWidget, node: MolaUiNode) {
    val palette = rememberVisualPalette()
    val bind = node.bind ?: return
    val label = node.text("label") ?: bind
    val min = node.number("min", 0.0)
    val max = maxOf(min, node.number("max", 100.0))
    val step = node.number("step", 0.0).takeIf { it > 0 } ?: ((max - min) / 100)
    val value = ((node.bound as? Double)?.takeIf { it.isFinite() } ?: min).coerceIn(min, max)
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RichText(label, LabelText, palette.muted, Modifier.weight(1f))
            Text(node.readout(node.bound), style = ValueText, color = palette.text)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = {
                val next = if (step > 0) snapToStep(it.toDouble(), min, max, step) else min
                if (next != node.bound) widget.set(bind, next)
            },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent),
            modifier = Modifier.fillMaxWidth().height(40.dp).semantics { contentDescription = label },
        )
    }
}

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun NumberField(widget: MolaUiWidget, node: MolaUiNode, inRow: Boolean) {
    val palette = rememberVisualPalette()
    val focus = LocalFocusManager.current
    val bind = node.bind ?: return
    val label = node.text("label") ?: bind
    val min = node.number("min", Double.NEGATIVE_INFINITY)
    val max = maxOf(min, node.number("max", Double.POSITIVE_INFINITY))
    var editing by remember { mutableStateOf<String?>(null) }

    val field: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier = modifier
                .height(38.dp)
                .border(1.dp, if (editing != null) palette.accent else palette.border, Rounded)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BasicTextField(
                value = editing ?: MolaUiExpression.text(node.bound),
                // 写到一半的内容（空、只有负号、超出范围）先不生效。
                onValueChange = { text ->
                    editing = text
                    val value = MolaUiExpression.num(text)
                    if (value in min..max && value != node.bound) widget.set(bind, value)
                },
                singleLine = true,
                textStyle = BodyText.copy(color = palette.text, textAlign = if (inRow) TextAlign.Start else TextAlign.End),
                cursorBrush = SolidColor(palette.accent),
                keyboardOptions = KeyboardOptions(
                    // 数字键盘多半没有负号。
                    keyboardType = if (min >= 0) KeyboardType.Decimal else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = label }
                    .onFocusChanged { state ->
                        val text = editing
                        if (state.isFocused) {
                            if (text == null) editing = MolaUiExpression.text(node.bound)
                        } else if (text != null) {
                            editing = null
                            val value = MolaUiExpression.num(text)
                            if (value.isFinite() && value !in min..max) widget.set(bind, value.coerceIn(min, max))
                        }
                    },
            )
            node.text("unit")?.takeIf { it.isNotEmpty() }?.let { Text(it, style = LabelText, color = palette.muted) }
        }
    }

    if (inRow) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            RichText(label, LabelText, palette.muted)
            field(Modifier.fillMaxWidth())
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RichText(label, LabelText, palette.muted, Modifier.weight(1f))
            field(Modifier.width(132.dp))
        }
    }
}

@Composable
private fun SelectField(widget: MolaUiWidget, node: MolaUiNode, version: Int) {
    val palette = rememberVisualPalette()
    val bind = node.bind ?: return
    val options = remember(node, version) { MolaUiWidget.options(node.props["options"]) }
    val chosen = options.indexOfFirst { it.value == node.bound }
    val choose = { index: Int -> widget.set(bind, options[index].value) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        node.text("label")?.takeIf { it.isNotEmpty() }?.let { RichText(it, LabelText, palette.muted) }
        // 选项不多就全部摊开：短的并排，长的一行一个。只有又长又多时才收进下拉框。
        if (options.size <= 12 && options.sumOf { it.label.length } <= 30) {
            Segments(options.map { it.label }, chosen, Role.RadioButton, onSelect = choose)
        } else if (options.size <= 6) {
            options.forEachIndexed { i, option ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Rounded)
                        .border(1.dp, if (i == chosen) palette.accent else palette.border, Rounded)
                        .then(if (i == chosen) Modifier.background(palette.accent.copy(alpha = 0.1f)) else Modifier)
                        .selectable(selected = i == chosen, role = Role.RadioButton) { choose(i) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) { RichText(option.label, BodyText, palette.text) }
            }
        } else {
            var open by remember { mutableStateOf(false) }
            Box {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Rounded)
                        .border(1.dp, palette.border, Rounded)
                        .clickable(role = Role.DropdownList) { open = true }
                        .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RichText(options.getOrNull(chosen)?.label.orEmpty(), BodyText, palette.text, Modifier.weight(1f), maxLines = 1)
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = palette.muted)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                    options.forEachIndexed { i, option ->
                        DropdownMenuItem(
                            text = { RichText(option.label, BodyText, if (i == chosen) palette.accent else palette.text) },
                            onClick = {
                                open = false
                                choose(i)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun ToggleField(widget: MolaUiWidget, node: MolaUiNode) {
    val palette = rememberVisualPalette()
    val bind = node.bind ?: return
    val on = MolaUiExpression.truthy(node.bound)
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch) { widget.set(bind, it) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RichText(node.text("label") ?: bind, BodyText, palette.text, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
@androidx.compose.runtime.NonSkippableComposable
private fun ActionButton(widget: MolaUiWidget, node: MolaUiNode) {
    val palette = rememberVisualPalette()
    var problem by remember { mutableStateOf<String?>(null) }
    val enabled = !MolaUiExpression.truthy(node.props["disabled"])
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(
            modifier = Modifier
                .alpha(if (enabled) 1f else 0.5f)
                .clip(Rounded)
                .background(palette.accent.copy(alpha = 0.14f))
                .clickable(enabled = enabled, role = Role.Button) { problem = widget.apply(node) }
                .padding(horizontal = 18.dp, vertical = 9.dp),
        ) { WithIcon(node.props["icon"], palette.accent) { RichText(node.text("label") ?: "确定", ValueText, palette.accent) } }
        problem?.let { Text("没有执行：$it", style = NoteText, color = palette.muted) }
    }
}

// ---- data and drawings --------------------------------------------------------------

@Composable
private fun <T : VisualSpec> Data(
    node: MolaUiNode,
    version: Int,
    final: Boolean,
    parse: (MolaUiNode) -> SpecResult<T>,
    view: @Composable (T) -> Unit,
) {
    when (val result = remember(node, version) { parse(node) }) {
        is SpecResult.Ok -> view(result.spec)
        is SpecResult.Error -> Problem(node.component, result.message, final)
    }
}

@Composable
private fun Plot(widget: MolaUiWidget, node: MolaUiNode, version: Int, final: Boolean) {
    // 曲线只编译一次，之后变的只有取值和范围。
    val identity = remember(node, version) { node.plotIdentity() }
    when (val result = remember(node, identity) { node.plotSpec() }) {
        is SpecResult.Ok -> FunctionPlotView(
            spec = result.spec,
            params = remember(node) { widget.viewState(node) { PlotParams() } },
            inputs = remember(node, version) { PlotInputs(node.externals, node.plotRange("x"), node.plotRange("y")) },
        )
        is SpecResult.Error -> Problem(node.component, result.message, final)
    }
}

/** 示意图上一次的画面和标签位置：滚走再回来，视图和标签都不跳。 */
private class DrawingMemory {
    var scene: DrawingScene? = null
    val spots = ArrayList<Int>()
}

@Composable
private fun Drawing(widget: MolaUiWidget, node: MolaUiNode, version: Int, final: Boolean) {
    val memory = remember(node) { widget.viewState(node) { DrawingMemory() } }
    val scene = remember(node, version) {
        try {
            Result.success(DrawingScene(node.props, memory.scene).also { memory.scene = it })
        } catch (ex: MolaUiExpressionException) {
            Result.failure(ex)
        }
    }
    scene.onSuccess {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            node.text("title")?.takeIf { it.isNotBlank() }?.let { title -> RichText(title, TitleText, rememberVisualPalette().text) }
            DrawingView(it, memory.spots)
        }
    }.onFailure { Problem(node.component, it.message.orEmpty(), final) }
}
