package com.molagpt.app.core.markdown.visual

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Collator
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.truncate

class MolaUiExpressionException(message: String) : Exception(message)

/** 按名字取值。 */
fun interface MolaUiLookup {
    /** 没有这个名字时返回 [MolaUiExpression.Undefined]。 */
    fun get(name: String): Any?
}

/**
 * mola-ui 2.0 的表达式：JavaScript 表达式的一个子集，解析成自己的语法树再解释执行。
 * 没有语句，没有赋值，只有这里列出的函数，模型写什么都碰不到别的东西。
 *
 * 缺失的值一直是缺失：null 参与运算得 null，求和、求平均时跳过它，不当作零。
 *
 * 值的类型同 [MolaUiReader]。行为由与 Web 端共用的用例 mola-ui-cases.json 固定下来。
 */
class MolaUiExpression private constructor(private val root: Node) {

    fun evaluate(lookup: MolaUiLookup): Any? {
        val result = Interpreter(lookup).run(root, null)
        if (result is Fn) throw MolaUiExpressionException("表达式的结果不能是函数")
        return result
    }

    object Undefined

    private fun interface Fn {
        fun call(args: List<Any?>): Any?
    }

    // ---- tree ----------------------------------------------------------------

    private sealed interface Node
    private class Constant(val value: Any?) : Node
    private class Name(val id: String) : Node
    private class Negate(val operand: Node) : Node
    private class Not(val operand: Node) : Node
    private class If(val test: Node, val yes: Node, val no: Node) : Node
    private class ListOf(val items: List<Node>) : Node
    private class ObjectOf(val fields: List<Pair<String, Node>>) : Node
    private class Arrow(val names: List<String>, val body: Node) : Node
    private class Member(val target: Node, val key: Node) : Node
    private class Call(val function: String, val args: List<Node>) : Node
    private class Binary(val op: String, val left: Node, val right: Node) : Node

    // ---- lexer ---------------------------------------------------------------

    private enum class TokenKind { NUMBER, NAME, STRING, OP, END }

    private class Token(val kind: TokenKind, val text: String, val number: Double = 0.0)

    // ---- parser --------------------------------------------------------------

    private class Parser(source: String) {
        private val tokens = tokenize(source)
        private var at = 0
        private var depth = 0

        fun parseAll(): Node {
            val node = expression()
            if (tokens[at].kind != TokenKind.END) throw MolaUiExpressionException("无法理解「${tokens[at].text}」")
            return node
        }

        private fun isOp(op: String, index: Int = at) = tokens[index].kind == TokenKind.OP && tokens[index].text == op

        private fun accept(op: String): Boolean {
            if (!isOp(op)) return false
            at++
            return true
        }

        private fun expect(op: String) {
            if (!accept(op)) throw MolaUiExpressionException("缺少「$op」")
        }

        private inline fun nested(parse: () -> Node): Node {
            if (++depth > MAX_DEPTH) throw MolaUiExpressionException("表达式嵌套过深")
            return parse().also { depth-- }
        }

        /** name => … 或 (a, b) => …；其他写法返回 null，不消耗任何内容。 */
        private fun tryArrow(): Node? {
            var k = at
            val names = ArrayList<String>()
            if (tokens[k].kind == TokenKind.NAME) {
                names += tokens[k++].text
            } else if (isOp("(", k)) {
                k++
                while (tokens[k].kind == TokenKind.NAME) {
                    names += tokens[k++].text
                    if (isOp(",", k)) k++ else break
                }
                if (!isOp(")", k)) return null
                k++
            } else {
                return null
            }
            if (!isOp("=>", k)) return null
            at = k + 1
            return Arrow(names, expression())
        }

        private fun expression(): Node = nested {
            tryArrow() ?: run {
                val node = binary(0)
                if (accept("?")) {
                    val yes = expression()
                    expect(":")
                    If(node, yes, expression())
                } else {
                    node
                }
            }
        }

        private fun binary(level: Int): Node {
            if (level == LEVELS.size) return unary()
            var left = binary(level + 1)
            while (tokens[at].kind == TokenKind.OP && tokens[at].text in LEVELS[level]) {
                val op = tokens[at++].text
                left = Binary(op, left, binary(level + 1))
            }
            return left
        }

        private fun unary(): Node = nested {
            when {
                accept("-") -> Negate(unary())
                accept("+") -> unary()
                accept("!") -> Not(unary())
                else -> {
                    val operand = postfix()
                    // 这里的 ^ 是乘方，与函数图像一致；没有异或。
                    if (accept("^") || accept("**")) Binary("^", operand, unary()) else operand
                }
            }
        }

        private fun arguments(): List<Node> {
            val list = ArrayList<Node>()
            if (accept(")")) return list
            do list += expression() while (accept(","))
            expect(")")
            return list
        }

        private fun postfix(): Node {
            var node = primary()
            while (true) {
                val current = node
                if (accept(".")) {
                    val name = tokens[at++]
                    if (name.kind != TokenKind.NAME) throw MolaUiExpressionException("「.」后面需要字段名")
                    val math = current is Name && current.id == "Math"
                    // rows.filter(…) 就是 filter(rows, …)；Math.round(…) 就是 round(…)。
                    node = when {
                        accept("(") -> Call(name.text, if (math) arguments() else listOf(current) + arguments())
                        math -> Name(name.text.lowercase(Locale.ROOT))
                        else -> Member(current, Constant(name.text))
                    }
                } else if (accept("[")) {
                    val key = expression()
                    expect("]")
                    node = Member(current, key)
                } else if (current is Name && accept("(")) {
                    node = Call(current.id, arguments())
                } else {
                    return node
                }
            }
        }

        private fun primary(): Node {
            val token = tokens[at++]
            return when (token.kind) {
                TokenKind.NUMBER -> Constant(token.number)
                TokenKind.STRING -> Constant(token.text)
                TokenKind.NAME -> when (token.text) {
                    "true" -> Constant(true)
                    "false" -> Constant(false)
                    "null", "undefined" -> Constant(null)
                    else -> Name(token.text)
                }
                TokenKind.END -> throw MolaUiExpressionException("表达式不完整")
                TokenKind.OP -> when (token.text) {
                    "(" -> expression().also { expect(")") }
                    "[" -> {
                        val items = ArrayList<Node>()
                        while (!accept("]")) {
                            items += expression()
                            if (!accept(",") && !isOp("]")) throw MolaUiExpressionException("缺少「]」")
                        }
                        ListOf(items)
                    }
                    "{" -> {
                        val fields = ArrayList<Pair<String, Node>>()
                        while (!accept("}")) {
                            val key = tokens[at++]
                            if (key.kind != TokenKind.NAME && key.kind != TokenKind.STRING) throw MolaUiExpressionException("对象字段名无效")
                            fields += key.text to if (accept(":")) expression() else Name(key.text)
                            if (!accept(",") && !isOp("}")) throw MolaUiExpressionException("缺少「}」")
                        }
                        ObjectOf(fields)
                    }
                    else -> throw MolaUiExpressionException("无法理解「${token.text}」")
                }
            }
        }
    }

    // ---- interpreter ---------------------------------------------------------

    private class Scope(val values: Map<String, Any?>, val parent: Scope?)

    private class Interpreter(private val lookup: MolaUiLookup) {
        private var steps = 0

        fun run(node: Node, locals: Scope?): Any? {
            if (++steps > MAX_STEPS) throw MolaUiExpressionException("计算量过大")
            return when (node) {
                is Constant -> node.value
                is Name -> resolve(node.id, locals)
                is Negate -> -num(run(node.operand, locals))
                is Not -> !truthy(run(node.operand, locals))
                is If -> run(if (truthy(run(node.test, locals))) node.yes else node.no, locals)
                is ListOf -> node.items.map { run(it, locals) }
                is ObjectOf -> node.fields.associate { (key, value) -> key to run(value, locals) }
                is Arrow -> Fn { args ->
                    val values = HashMap<String, Any?>()
                    node.names.forEachIndexed { i, name -> values[name] = args.getOrNull(i) }
                    run(node.body, Scope(values, locals))
                }
                is Member -> member(run(node.target, locals), run(node.key, locals))
                is Call -> {
                    val function = FUNCTIONS[node.function] ?: throw MolaUiExpressionException("没有函数 ${node.function}")
                    val args = node.args.map { run(it, locals) }
                    if (node.function in TAKES_ARROW && args.getOrNull(1) !is Fn) {
                        throw MolaUiExpressionException("${node.function} 的第二个参数要写成 x => …")
                    }
                    function.call(args).takeUnless { it is Double && !it.isFinite() }
                }
                is Binary -> operate(node, locals)
            }
        }

        private fun resolve(name: String, locals: Scope?): Any? {
            var scope = locals
            while (scope != null) {
                if (scope.values.containsKey(name)) return scope.values[name]
                scope = scope.parent
            }
            val value = lookup.get(name)
            if (value !== Undefined) return value
            return when (name) {
                "pi", "PI" -> PI
                "e", "E" -> Math.E
                else -> throw MolaUiExpressionException("没有定义「$name」")
            }
        }

        private fun operate(b: Binary, locals: Scope?): Any? {
            val left = run(b.left, locals)
            when (b.op) {
                "&&" -> return if (truthy(left)) run(b.right, locals) else left
                "||" -> return if (truthy(left)) left else run(b.right, locals)
                "??" -> return left ?: run(b.right, locals)
            }
            val right = run(b.right, locals)
            when (b.op) {
                "==", "===" -> return same(left, right)
                "!=", "!==" -> return !same(left, right)
                "<" -> return left != null && right != null && compare(left, right) < 0
                "<=" -> return left != null && right != null && compare(left, right) <= 0
                ">" -> return left != null && right != null && compare(left, right) > 0
                ">=" -> return left != null && right != null && compare(left, right) >= 0
                "+" -> if (left is String || right is String) return text(left) + text(right)
            }
            if (left == null || right == null) return null
            val x = num(left)
            val y = num(right)
            return when (b.op) {
                "+" -> x + y
                "-" -> x - y
                "*" -> x * y
                "/" -> x / y
                "%" -> x % y
                else -> x.pow(y)
            }
        }

        private fun member(target: Any?, key: Any?): Any? = when (target) {
            is String -> if (key == "length") target.length.toDouble() else index(key, target.length)?.let { target[it].toString() }
            is List<*> -> if (key == "length") target.size.toDouble() else index(key, target.size)?.let { target[it] }
            is Map<*, *> -> target[text(key)]
            else -> null
        }

        private fun index(key: Any?, count: Int): Int? {
            val k = num(key)
            return if (k >= 0 && k < count && k == floor(k)) k.toInt() else null
        }
    }

    companion object {
        private const val MAX_STEPS = 200_000
        private const val MAX_ITEMS = 5_000
        private const val MAX_DEPTH = 128
        private const val CACHE_LIMIT = 500
        private const val JS_EPSILON = 2.220446049250313e-16

        private val LEVELS = listOf(
            setOf("??"), setOf("||"), setOf("&&"), setOf("==", "!=", "===", "!=="),
            setOf("<", "<=", ">", ">="), setOf("+", "-"), setOf("*", "/", "%"),
        )
        private val OPERATORS = listOf(
            "===", "!==", "=>", "==", "!=", "<=", ">=", "&&", "||", "??", "**",
            "-", "+", "*", "/", "%", "^", "<", ">", "!", "?", ":", ".", ",", "(", ")", "[", "]", "{", "}",
        )
        private val TAKES_ARROW = setOf("map", "filter", "find", "some", "every", "reduce")

        /** 源码 → 解析好的表达式，或解析错误的说明。 */
        private val cache = HashMap<String, Any>()

        fun parse(source: String): MolaUiExpression {
            val entry = synchronized(cache) {
                cache[source] ?: run {
                    val parsed: Any = try {
                        MolaUiExpression(Parser(source).parseAll())
                    } catch (ex: MolaUiExpressionException) {
                        ex.message.orEmpty()
                    }
                    if (cache.size >= CACHE_LIMIT) cache.clear()
                    cache[source] = parsed
                    parsed
                }
            }
            return entry as? MolaUiExpression ?: throw MolaUiExpressionException(entry as String)
        }

        private fun isDigit(c: Char) = c in '0'..'9'

        private fun isNameStart(c: Char) =
            c in 'a'..'z' || c in 'A'..'Z' || c == '_' || c == '$' || c in '\u0370'..'\u03ff' || c in '\u4e00'..'\u9fff'

        private fun tokenize(source: String): List<Token> {
            val text = buildString(source.length) {
                for (c in source) {
                    append(
                        when (c) {
                            '−', '–', '—' -> '-'
                            '×', '·' -> '*'
                            '÷' -> '/'
                            '（' -> '('
                            '）' -> ')'
                            else -> c
                        },
                    )
                }
            }
            val tokens = ArrayList<Token>()
            var i = 0
            while (i < text.length) {
                val c = text[i]
                if (c.isWhitespace()) {
                    i++
                    continue
                }
                if (isDigit(c) || (c == '.' && i + 1 < text.length && isDigit(text[i + 1]))) {
                    val start = i
                    while (i < text.length && isDigit(text[i])) i++
                    if (i < text.length && text[i] == '.') {
                        i++
                        while (i < text.length && isDigit(text[i])) i++
                    }
                    if (i < text.length && (text[i] == 'e' || text[i] == 'E')) {
                        var j = i + 1
                        if (j < text.length && (text[j] == '+' || text[j] == '-')) j++
                        if (j < text.length && isDigit(text[j])) {
                            while (j < text.length && isDigit(text[j])) j++
                            i = j
                        }
                    }
                    val literal = text.substring(start, i)
                    tokens += Token(TokenKind.NUMBER, literal, literal.toDouble())
                    continue
                }
                if (isNameStart(c)) {
                    val start = i
                    while (i < text.length && (isNameStart(text[i]) || isDigit(text[i]))) i++
                    tokens += Token(TokenKind.NAME, text.substring(start, i))
                    continue
                }
                if (c == '"' || c == '\'') {
                    // 只有引号和反斜杠算转义，\sin 保留反斜杠。
                    val value = StringBuilder()
                    var j = i + 1
                    while (j < text.length && text[j] != c) {
                        if (text[j] == '\\' && j + 1 < text.length) {
                            if (text[j + 1] !in "\"'\\") value.append('\\')
                            j++
                        }
                        value.append(text[j])
                        j++
                    }
                    if (j >= text.length) throw MolaUiExpressionException("不支持的字符「$c」")
                    tokens += Token(TokenKind.STRING, value.toString())
                    i = j + 1
                    continue
                }
                val op = OPERATORS.firstOrNull { text.startsWith(it, i) } ?: throw MolaUiExpressionException("不支持的字符「$c」")
                tokens += Token(TokenKind.OP, op)
                i += op.length
            }
            tokens += Token(TokenKind.END, "")
            return tokens
        }

        // ---- values ------------------------------------------------------------

        private fun items(value: Any?): List<Any?> = when (value) {
            is List<*> -> value
            null -> emptyList()
            else -> listOf(value)
        }

        fun num(value: Any?): Double = when (value) {
            is Double -> value
            is Boolean -> if (value) 1.0 else 0.0
            is String -> MolaUiReader.numberOrNull(value.trim()) ?: Double.NaN
            else -> Double.NaN
        }

        fun truthy(value: Any?): Boolean = when (value) {
            null -> false
            is Boolean -> value
            is Double -> value != 0.0 && !value.isNaN()
            is String -> value.isNotEmpty()
            is List<*> -> value.isNotEmpty()
            else -> true
        }

        /** 值的文字形式，数字按 JavaScript 的写法。 */
        fun text(value: Any?): String = when (value) {
            null -> ""
            is String -> value
            is Boolean -> value.toString()
            is Double -> numberText(value)
            is List<*> -> value.joinToString(",") { text(it) }
            else -> MolaUiReader.toJson(value).toString()
        }

        private fun numberText(value: Double): String {
            if (value.isNaN()) return "NaN"
            if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
            val size = abs(value)
            if (size < 1e15 && value == floor(value)) return value.toLong().toString()
            val written = MolaUiFormat.written(value).stripTrailingZeros()
            if (size >= 1e-6 && size < 1e21) return written.toPlainString()
            val digits = written.unscaledValue().abs().toString()
            val exponent = digits.length - 1 - written.scale()
            return (if (value < 0) "-" else "") + digits[0] + (if (digits.length > 1) "." + digits.substring(1) else "") +
                (if (exponent < 0) "e-" else "e+") + abs(exponent)
        }

        private fun same(a: Any?, b: Any?): Boolean {
            if (a == null || b == null) return a == null && b == null
            if (a is Double && b is Double) return a.toDouble() == b.toDouble()
            if (a is List<*> || a is Map<*, *> || b is List<*> || b is Map<*, *>) return a === b
            return text(a) == text(b)
        }

        private fun compare(a: Any?, b: Any?): Double =
            if (a is Double && b is Double) a - b else compareText(text(a), text(b)).toDouble()

        private val collator: Collator by lazy { Collator.getInstance(Locale.CHINA) }

        /** 按拼音比较，其中的数字按大小比：第 2 周排在第 10 周前面。 */
        private fun compareText(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val x = run(a, i)
                val y = run(b, j)
                val order = if (isDigit(x[0]) && isDigit(y[0])) {
                    val p = x.trimStart('0')
                    val q = y.trimStart('0')
                    if (p.length != q.length) p.length - q.length else p.compareTo(q)
                } else {
                    synchronized(collator) { collator.compare(x, y) }
                }
                if (order != 0) return order
                i += x.length
                j += y.length
            }
            return (a.length - i) - (b.length - j)
        }

        /** 从 [start] 起连续的一段数字，或连续的一段非数字。 */
        private fun run(text: String, start: Int): String {
            var end = start + 1
            while (end < text.length && isDigit(text[end]) == isDigit(text[start])) end++
            return text.substring(start, end)
        }

        // ---- functions ----------------------------------------------------------

        /** 汇总可以给一个列表，也可以直接给几个数；缺失的跳过。 */
        private fun numbers(args: List<Any?>): List<Double> =
            ((args.singleOrNull() as? List<*>) ?: args).filter { it != null && it != "" }.map(::num)

        private fun unary(f: (Double) -> Double) = Fn { f(num(it.getOrNull(0))) }

        private fun total(f: (List<Double>) -> Double) = Fn { args -> numbers(args).let { if (it.isEmpty()) null else f(it) } }

        private fun round(value: Double, digits: Double): Double {
            val p = 10.0.pow(digits)
            return floor((value + JS_EPSILON * (if (value.isNaN()) 0.0 else sign(value))) * p + 0.5) / p
        }

        private fun arrow(args: List<Any?>): (Any?, Int) -> Any? {
            val fn = args[1] as Fn
            return { item, index -> fn.call(listOf(item, index.toDouble())) }
        }

        private val FUNCTIONS: Map<String, Fn> = HashMap<String, Fn>().apply {
            put("abs", unary { abs(it) })
            put("sqrt", unary { sqrt(it) })
            put("cbrt", unary { Math.cbrt(it) })
            put("exp", unary { kotlin.math.exp(it) })
            put("sign", unary { sign(it) })
            put("sin", unary { kotlin.math.sin(it) })
            put("cos", unary { kotlin.math.cos(it) })
            put("tan", unary { kotlin.math.tan(it) })
            put("asin", unary { kotlin.math.asin(it) })
            put("acos", unary { kotlin.math.acos(it) })
            put("atan", unary { kotlin.math.atan(it) })
            put("atan2", Fn { kotlin.math.atan2(num(it.getOrNull(0)), num(it.getOrNull(1))) })
            put("sinh", unary { kotlin.math.sinh(it) })
            put("cosh", unary { kotlin.math.cosh(it) })
            put("tanh", unary { kotlin.math.tanh(it) })
            put("floor", unary { floor(it) })
            put("ceil", unary { kotlin.math.ceil(it) })
            put("trunc", unary { truncate(it) })
            put("rad", unary { it * PI / 180 })
            put("deg", unary { it * 180 / PI })
            put("ln", unary { ln(it) })
            put("lg", unary { kotlin.math.log10(it) })
            put("log10", unary { kotlin.math.log10(it) })
            put("log2", unary { kotlin.math.log2(it) })
            put("log", Fn { if (it.size < 2) ln(num(it.getOrNull(0))) else ln(num(it[0])) / ln(num(it[1])) })
            put("pow", Fn { num(it.getOrNull(0)).pow(num(it.getOrNull(1))) })
            put("hypot", Fn { args -> sqrt(args.sumOf { num(it) * num(it) }) })
            put("mod", Fn {
                val x = num(it.getOrNull(0))
                val y = num(it.getOrNull(1))
                (x % y + y) % y
            })
            put("round", Fn { round(num(it.getOrNull(0)), if (it.size < 2) 0.0 else num(it[1])) })
            put("clamp", Fn { min(num(it.getOrNull(2)), max(num(it.getOrNull(1)), num(it.getOrNull(0)))) })
            put("min", total { it.reduce(::min) })
            put("max", total { it.reduce(::max) })
            put("sum", Fn { numbers(it).sum() })
            val average = total { it.sum() / it.size }
            put("avg", average)
            put("mean", average)
            put("average", average)
            put("median", total { values ->
                val sorted = values.sorted()
                val m = sorted.size / 2
                if (sorted.size % 2 == 1) sorted[m] else (sorted[m - 1] + sorted[m]) / 2
            })
            put("count", Fn { items(it.getOrNull(0)).size.toDouble() })
            put("len", Fn { args -> ((args.getOrNull(0) as? String)?.length ?: items(args.getOrNull(0)).size).toDouble() })
            put("map", Fn { args -> arrow(args).let { fn -> items(args[0]).mapIndexed { i, item -> fn(item, i) } } })
            put("filter", Fn { args -> arrow(args).let { fn -> items(args[0]).filterIndexed { i, item -> truthy(fn(item, i)) } } })
            put("find", Fn { args -> arrow(args).let { fn -> items(args[0]).filterIndexed { i, item -> truthy(fn(item, i)) }.firstOrNull() } })
            put("some", Fn { args -> arrow(args).let { fn -> items(args[0]).withIndex().any { (i, item) -> truthy(fn(item, i)) } } })
            put("every", Fn { args -> arrow(args).let { fn -> items(args[0]).withIndex().all { (i, item) -> truthy(fn(item, i)) } } })
            put("reduce", Fn { args ->
                val fn = args[1] as Fn
                items(args[0]).foldIndexed(if (args.size > 2) args[2] else 0.0) { i, acc, item -> fn.call(listOf(acc, item, i.toDouble())) }
            })
            put("sort", Fn(::sort))
            put("reverse", Fn { items(it.getOrNull(0)).reversed() })
            put("slice", Fn(::slice))
            put("concat", Fn { args -> if (args.all { it is String }) args.joinToString("") else args.flatMap(::items) })
            put("unique", Fn { args ->
                val seen = HashSet<Any?>()
                val containers: MutableSet<Any?> = Collections.newSetFromMap(IdentityHashMap())
                items(args.getOrNull(0)).filter { if (it is List<*> || it is Map<*, *>) containers.add(it) else seen.add(it) }
            })
            put("includes", Fn { args ->
                val target = args.getOrNull(0)
                if (target is String) text(args.getOrNull(1)) in target else items(target).any { same(it, args.getOrNull(1)) }
            })
            put("indexOf", Fn { args -> items(args.getOrNull(0)).indexOfFirst { same(it, args.getOrNull(1)) }.toDouble() })
            put("join", Fn { args -> items(args.getOrNull(0)).joinToString(if (args.size < 2) "、" else text(args[1])) { text(it) } })
            put("range", Fn(::range))
            val number = Fn { num(it.getOrNull(0)) }
            put("number", number)
            put("Number", number)
            val string = Fn { text(it.getOrNull(0)) }
            put("str", string)
            put("String", string)
            put("toString", string)
            put("fmt", Fn { MolaUiFormat.format(it.getOrNull(0), it.getOrNull(1) as? String) })
            put("toFixed", Fn {
                val value = num(it.getOrNull(0))
                val digits = if (it.size < 2) 0.0 else num(it[1])
                if (value.isFinite()) BigDecimal(value).setScale(digits.coerceIn(0.0, 20.0).toInt(), RoundingMode.HALF_UP).toPlainString() else "—"
            })
        }

        /** sort(rows, r => r.sales) 升序；第三个参数写 "desc" 则降序。 */
        private fun sort(args: List<Any?>): Any? {
            val by = args.getOrNull(1) as? Fn
            val keyed = items(args.getOrNull(0)).map { it to if (by == null) it else by.call(listOf(it, 0.0)) }
            // 数字列里夹着缺失值很常见，缺失的排在最前；掺了别的类型才整体按文字比。
            val numeric = keyed.all { it.second == null || it.second is Double }
            val order = Comparator<Pair<Any?, Any?>> { a, b ->
                if (numeric) compareValues(a.second as Double?, b.second as Double?) else compareText(text(a.second), text(b.second))
            }
            return keyed.sortedWith(if (args.getOrNull(2) == "desc") Collections.reverseOrder(order) else order).map { it.first }
        }

        private fun slice(args: List<Any?>): Any? {
            val target = args.getOrNull(0)
            val count = if (target is String) target.length else items(target).size
            fun position(value: Any?, fallback: Int): Int {
                if (value == null) return fallback
                val n = truncate(num(value))
                return if (n.isNaN()) 0 else (if (n < 0) count + n else n).coerceIn(0.0, count.toDouble()).toInt()
            }

            val from = position(args.getOrNull(1), 0)
            val to = max(from, position(args.getOrNull(2), count))
            return if (target is String) target.substring(from, to) else items(target).subList(from, to).toList()
        }

        private fun range(args: List<Any?>): Any? {
            val start = num(args.getOrNull(0))
            val step = if (args.size < 3) 1.0 else num(args[2])
            val count = floor((num(args.getOrNull(1)) - start) / step + 1e-9) + 1
            if (!count.isFinite() || count > MAX_ITEMS) throw MolaUiExpressionException("range 的项数过多")
            // 取十二位有效数字：坐标轴上 0.1 + 0.2 就是 0.3。
            return List(max(0.0, count).toInt()) { k ->
                MolaUiFormat.significant(start + k * step, 12)
            }
        }
    }
}
