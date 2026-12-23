package com.molagpt.app.core.markdown.visual

import kotlinx.serialization.json.JsonObject
import java.util.LinkedList
import kotlin.math.abs
import kotlin.math.floor

/** 选项类控件的一项。 */
data class MolaUiOption(val value: Any?, val label: String)

/** mola-ui 2.0 组件树里的一个节点，属性已按当前状态算好。[version] 变了界面才需要重画。 */
class MolaUiNode internal constructor(
    val component: String,
    val path: String,
    /** 还在写，且是值得先占位的那类组件。 */
    val isPending: Boolean,
    /** 这个组件读写的状态名。 */
    val bind: String?,
    internal val key: String,
    internal val written: Map<String, Any?>,
    internal val rawProps: Map<String, Any?>,
    internal val isDynamic: Boolean,
    internal val defect: String?,
    internal val plotNames: Set<String>,
) {
    var children: List<MolaUiNode> = emptyList()
        internal set
    var isVisible = true
        internal set
    var failure: String? = null
        internal set
    var props: Map<String, Any?> = emptyMap()
        internal set
    var bound: Any? = null
        internal set

    /** function-plot 用：曲线里引用到的状态值。 */
    var externals: Map<String, Double> = emptyMap()
        internal set
    var version = 0
        internal set
    internal var signature: String? = null

    fun text(name: String): String? = props[name]?.let(MolaUiExpression::text)

    fun number(name: String, fallback: Double): Double = (props[name] as? Double)?.takeIf { it.isFinite() } ?: fallback

    /** 带格式和单位的值，控件旁边显示的就是它。 */
    fun readout(value: Any?): String =
        MolaUiFormat.format(value, text("format")) + text("unit").orEmpty().let { if (it.isEmpty()) "" else " $it" }
}

private fun MolaUiNode.json() = MolaUiReader.toJson(props) as JsonObject

fun MolaUiNode.chartSpec(): SpecResult<ChartSpec> = ChartSpec.parse(json())
fun MolaUiNode.tableSpec(): SpecResult<DataTableSpec> = DataTableSpec.parse(json())
fun MolaUiNode.statSpec(): SpecResult<StatGridSpec> = StatGridSpec.parse(json())
fun MolaUiNode.cardSpec(): SpecResult<CardGridSpec> = CardGridSpec.parse(json())
fun MolaUiNode.plotSpec(): SpecResult<FunctionPlotSpec> = FunctionPlotSpec.parse(json(), externals.keys.toList())

/** 此刻的横轴（x）或纵轴（y）范围。 */
fun MolaUiNode.plotRange(axis: String): Span? = FunctionPlotSpec.range(json(), axis)

/** 曲线本身的标识：它不变时只有取值和范围在变，不必重新编译。 */
fun MolaUiNode.plotIdentity(): String = MolaUiReader.toJson(props - "x" - "y").toString() + externals.keys

/** 滑块停在离 [value] 最近的一档；[max] 不在整档上时也能拖到。 */
fun snapToStep(value: Double, min: Double, max: Double, step: Double): Double {
    val tick = min + floor((value - min) / step + 0.5) * step
    if (tick > max || abs(max - value) < abs(tick - value)) return max
    // 去掉浮点尾数：0.1 一档应当读作 0.3。
    return MolaUiFormat.significant(tick, 12)
}

/**
 * 一个 mola-ui 2.0 界面，不含外观：组件树、读者能改的状态，以及它们之间的表达式。
 *
 * 用同一份源码的更长版本再次 [load] 时，已写完的节点原样保留，回答还在写也能先操作。
 * 读者改过的状态存在 [Store] 里，比界面活得久：滚走再回来，滑块还在原处。
 *
 * 只在主线程使用。
 */
class MolaUiWidget(private val instanceKey: String? = null) {
    private lateinit var store: Store
    private var computed: Map<String, Any?> = emptyMap()
    private var scope = Scope(emptyMap(), emptyMap())

    var title: String? = null
        private set
    var children: List<MolaUiNode> = emptyList()
        private set

    /** 不会再有后续文字。在此之前算不出来的节点，多半是在等后面的定义。 */
    var isFinal = false
        private set

    fun load(document: MolaUiDocument, source: String, final: Boolean) {
        val spec = asMap(document.value).orEmpty()
        if (!::store.isInitialized) store = Store.of(instanceKey, source)
        store.source = source
        isFinal = final
        fun whole(name: String) = asMap(spec[name])?.takeIf { it !in document.partial }.orEmpty()

        computed = whole("computed")
        // 初始值只写一次，之后以读者改过的为准。
        for ((name, value) in whole("state")) if (store.seeded.add(name)) store.values[name] = value
        title = spec["title"]?.let(MolaUiExpression::text)
        children = arrange(children, spec["children"] as? List<*>, document.partial, "")
        refresh()
    }

    /** 状态变化时回调；同一份源码同时显示在两处（列表与阅读页）时，两处都会收到。返回取消函数。 */
    fun observe(listener: () -> Unit): () -> Unit {
        val target = store
        target.listeners += listener
        return { target.listeners -= listener }
    }

    // ---- tree ----------------------------------------------------------------

    private fun arrange(previous: List<MolaUiNode>, written: List<*>?, partial: Set<Any>, path: String): List<MolaUiNode> {
        val next = ArrayList<MolaUiNode>()
        for (item in written.orEmpty()) {
            val map = asMap(item) ?: continue
            val children = map["children"] as? List<*>
            // 选项卡的页常常漏写组件名。
            val component = map["component"]?.let { MolaUiExpression.text(it).trim() }
                ?: if (children == null) "" else if ("label" in map) "tab" else "card"
            if (component.isEmpty()) continue

            val container = component in CONTAINERS
            val unfinished = map in partial && !(container && children != null)
            if (unfinished && component !in SLOW) continue

            val index = next.size
            val key = if (unfinished) "…$component" else component + signature(map - "children")
            val node = previous.getOrNull(index)?.takeIf { it.key == key } ?: create(component, key, "$path/$index", map, unfinished)
            if (container) node.children = arrange(node.children, children, partial, node.path)
            next += node
        }
        return next
    }

    private fun create(component: String, key: String, path: String, written: Map<String, Any?>, unfinished: Boolean): MolaUiNode {
        var bind = (written["bind"] as? String)?.takeIf { it.isNotBlank() }
        // 在 state 里声明 picked，图表就能点选。
        if (component == "chart" && bind == null && "picked" in store.values) bind = "picked"
        val props = markExpressions(written.filterKeys { it !in STRUCTURAL }, component)
        val plot = component == "function-plot"
        return MolaUiNode(
            component = component,
            path = path,
            isPending = unfinished,
            bind = bind,
            key = key,
            written = written,
            rawProps = props,
            isDynamic = bind != null || plot || isDynamic(props),
            defect = when (component) {
                in CONTROLS -> if (bind == null) "$component 缺少 bind" else null
                in CONTAINERS, in SLOW, in SIMPLE -> null
                else -> "不认识的组件 $component"
            },
            plotNames = if (plot) IDENTIFIER.findAll(MolaUiReader.toJson(props["functions"]).toString()).mapTo(LinkedHashSet()) { it.value } else emptySet(),
        )
    }

    // ---- 模型忘了标出的表达式 ---------------------------------------------------

    /** 只该出现列表或坐标的地方写了字符串，那就是漏了开头「=」的表达式。 */
    private fun markExpressions(props: Map<String, Any?>, owner: String): Map<String, Any?> = props.mapValues { (key, value) ->
        when {
            (owner == "shape" && key in COORDINATES) || (owner == "drawing" && (key == "x" || key == "y")) -> asExpression(value)
            (key in LISTS || (key == "x" && owner == "chart")) && value is String -> asExpression(value)
            (key == "series" || key == "shapes") && value is List<*> ->
                value.map { item -> asMap(item)?.let { markExpressions(it, if (key == "shapes") "shape" else "series") } ?: item }
            else -> value
        }
    }

    private fun asExpression(value: Any?): Any? = when (value) {
        is List<*> -> value.map(::asExpression)
        is String -> if (value.isEmpty() || value[0] == '=') value else "=$value"
        else -> value
    }

    private fun isDynamic(value: Any?): Boolean = when (value) {
        is String -> value.startsWith('=') || "{{" in value
        is List<*> -> value.any(::isDynamic)
        is Map<*, *> -> value.values.any(::isDynamic)
        else -> false
    }

    // ---- state ---------------------------------------------------------------

    fun set(name: String, value: Any?) {
        store.values[name] = value
        store.changed()
    }

    /** 按钮的动作：先按点击前的状态算出全部新值，再一起写入。算不出时什么都不改，返回原因。 */
    fun apply(button: MolaUiNode): String? {
        val changes = asMap(button.written["set"]) ?: return null
        val next = try {
            changes.mapValues { (_, value) -> scope.resolve(value) }
        } catch (ex: MolaUiExpressionException) {
            return ex.message
        }
        store.values += next
        store.changed()
        return null
    }

    fun activeTab(tabs: MolaUiNode): Int = (store.tabs[tabs.path] ?: 0).coerceIn(0, maxOf(0, tabs.children.size - 1))

    fun selectTab(tabs: MolaUiNode, index: Int) {
        store.tabs[tabs.path] = index
        store.changed()
    }

    /**
     * 界面自己的状态（隐藏的系列、搜索词、移动过的视图），和读者改过的值放在一起，滚走再回来还在。
     * 同一个 [node] 第一次要时用 [create] 新建。
     */
    fun <T : Any> viewState(node: MolaUiNode, create: () -> T): T {
        @Suppress("UNCHECKED_CAST")
        return store.views.getOrPut(node.path + node.component, create) as T
    }

    // ---- evaluation ------------------------------------------------------------

    /** 按当前状态重新计算所有可见节点。 */
    fun refresh() {
        scope = Scope(store.values, computed)
        // 控件先给出初始值，写在滑块前面的数字才能用上它。
        seed(children)
        children.forEach { evaluate(it, true) }
    }

    private fun seed(nodes: List<MolaUiNode>) {
        for (node in nodes) {
            val bind = node.bind
            if (!node.isPending && node.defect == null && bind != null && (node.component in CONTROLS || node.component == "chart")) {
                try {
                    if (scope.get(bind) === MolaUiExpression.Undefined) {
                        store.values[bind] = initial(node.component, asMap(scope.resolve(node.rawProps)).orEmpty())
                    }
                } catch (_: MolaUiExpressionException) {
                    // 轮到计算这个节点时由它自己报告。
                }
            }
            seed(node.children)
        }
    }

    private fun initial(component: String, props: Map<String, Any?>): Any? = when (component) {
        "slider", "number" -> props["default"] as? Double ?: props["min"] as? Double ?: 0.0
        "select" -> props["default"] ?: options(props["options"]).firstOrNull()?.value
        "toggle" -> props["default"] == true
        else -> null
    }

    /** @param deep 没有显示的选项卡页传 false：只需要它的标题。 */
    private fun evaluate(node: MolaUiNode, deep: Boolean) {
        if (node.isPending) return
        var failure = node.defect
        if (failure == null) {
            try {
                node.isVisible = "if" !in node.written || MolaUiExpression.truthy(scope.resolve(node.written["if"]))
                if (node.isVisible && (node.isDynamic || node.signature == null || node.failure != null)) {
                    val props = if (node.isDynamic) asMap(scope.resolve(node.rawProps)).orEmpty() else node.rawProps
                    val bound = node.bind?.let(scope::get).takeIf { it !== MolaUiExpression.Undefined }
                    val externals = externals(node)
                    val signature = signature(listOf(props, bound, externals))
                    if (signature != node.signature || node.failure != null) {
                        node.props = props
                        node.bound = bound
                        node.externals = externals
                        node.version++
                    }
                    node.signature = signature
                }
            } catch (ex: MolaUiExpressionException) {
                failure = ex.message
            }
        }
        if (failure != node.failure) node.version++
        node.failure = failure
        if (!node.isVisible || !deep) return
        val active = if (node.component == "tabs") activeTab(node) else -1
        node.children.forEachIndexed { i, child -> evaluate(child, active < 0 || i == active) }
    }

    private fun externals(node: MolaUiNode): Map<String, Double> {
        val values = LinkedHashMap<String, Double>()
        for (name in node.plotNames) if (name != "x" && name != "y") (scope.get(name) as? Double)?.let { values[name] = it }
        return values
    }

    /** 名字 → 值。computed 里的按需计算，每次刷新各算一次。 */
    private class Scope(private val values: Map<String, Any?>, private val computed: Map<String, Any?>) : MolaUiLookup {
        private val done = HashMap<String, Any?>()
        private val running = HashSet<String>()

        override fun get(name: String): Any? {
            if (name !in computed) return if (name in values) values[name] else MolaUiExpression.Undefined
            if (name in done) return done[name]
            if (!running.add(name)) throw MolaUiExpressionException("「$name」循环引用了自己")
            try {
                return resolve(computed[name]).also { done[name] = it }
            } finally {
                running -= name
            }
        }

        /** 计算「=表达式」字符串和 {{表达式}} 插值，包括嵌套在列表、对象里的。 */
        fun resolve(value: Any?): Any? = when (value) {
            is String -> when {
                value.startsWith("={{") -> fill(value.substring(1), 0)
                value.startsWith('=') -> MolaUiExpression.parse(value.substring(1)).evaluate(this)
                "{{" in value -> fill(value, 0)
                else -> value
            }
            is List<*> -> value.map(::resolve)
            is Map<*, *> -> value.mapValues { resolve(it.value) }
            else -> value
        }

        /** 引号里的 }} 不结束插值；插值得到的文字里还可以有插值。 */
        private fun fill(text: String, depth: Int): String {
            val output = StringBuilder()
            var at = 0
            while (true) {
                val open = text.indexOf("{{", at)
                val end = if (open < 0) -1 else closing(text, open + 2)
                if (end < 0) return output.append(text, at, text.length).toString()
                val value = MolaUiExpression.parse(text.substring(open + 2, end).trim()).evaluate(this)
                output.append(text, at, open)
                output.append(if (value is Double && text.trimStart().startsWith("<svg")) MolaUiExpression.text(value)
                    else if (value is String && "{{" in value && depth < 3) fill(value, depth + 1) else MolaUiFormat.format(value))
                at = end + 2
            }
        }

        private fun closing(text: String, start: Int): Int {
            var quote = '\u0000'
            var i = start
            while (i < text.length) {
                val c = text[i]
                if (quote != '\u0000') {
                    if (c == '\\') i++ else if (c == quote) quote = '\u0000'
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == '}' && text.startsWith("}}", i)) {
                    return i
                }
                i++
            }
            return -1
        }
    }

    /**
     * 列表回收后只恢复同一组件实例的状态。
     */
    private class Store(val key: String?, var source: String) {
        val values = HashMap<String, Any?>()
        val seeded = HashSet<String>()
        val tabs = HashMap<String, Int>()
        val views = HashMap<String, Any>()
        val listeners = LinkedHashSet<() -> Unit>()

        fun changed() = listeners.toList().forEach { it() }

        companion object {
            private const val LIMIT = 60
            private val recent = LinkedList<Store>()

            fun of(key: String?, source: String): Store {
                if (key == null) return Store(null, source)
                val store = recent.firstOrNull { it.key == key && source.startsWith(it.source) } ?: Store(key, source)
                recent.remove(store)
                recent.addFirst(store)
                if (recent.size > LIMIT) recent.removeLast()
                return store
            }
        }
    }

    companion object {
        private val CONTAINERS = setOf("row", "grid", "column", "box", "card", "tabs", "tab")
        private val CONTROLS = setOf("slider", "number", "select", "toggle")

        /** 写起来够久、需要占位的组件。 */
        private val SLOW = setOf("function-plot", "chart", "data-table", "stat-grid", "card-grid", "drawing")
        private val SIMPLE = setOf("text", "metric", "button", "icon", "svg", "divider", "badge", "progress")
        private val STRUCTURAL = setOf("component", "children", "bind", "set", "if")
        private val LISTS = setOf("series", "data", "rows", "items", "columns", "options", "functions", "shapes", "points")
        private val COORDINATES = setOf("from", "to", "center", "size", "at", "points", "r", "angle", "length", "start", "end")
        private val IDENTIFIER = Regex("""[\p{L}_][\p{L}\p{Nd}_]*""")

        fun accepts(document: Any?): Boolean = MolaUiExpression.num(asMap(document)?.get("v")) == 2.0

        fun options(options: Any?): List<MolaUiOption> = (options as? List<*>).orEmpty().map { item ->
            val map = asMap(item)
            if (map == null) MolaUiOption(item, MolaUiExpression.text(item)) else MolaUiOption(map["value"], MolaUiExpression.text(map["label"] ?: map["value"]))
        }

        @Suppress("UNCHECKED_CAST")
        private fun asMap(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

        private fun signature(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

        private fun append(output: StringBuilder, value: Any?) {
            when (value) {
                is Map<*, *> -> {
                    output.append('{')
                    for ((key, item) in value) {
                        output.append(key).append(':')
                        append(output, item)
                        output.append(',')
                    }
                    output.append('}')
                }
                is List<*> -> {
                    output.append('[')
                    for (item in value) {
                        append(output, item)
                        output.append(',')
                    }
                    output.append(']')
                }
                is String -> output.append('"').append(value).append('"')
                else -> output.append(value)
            }
        }
    }
}
