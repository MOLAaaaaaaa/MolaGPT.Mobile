package com.molagpt.app.core.markdown.visual

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import java.util.Collections
import java.util.IdentityHashMap

/**
 * [MolaUiReader] 从围栏里读到的内容。值都是普通对象：Map<String, Any?>、List<Any?>、String、Double、Boolean、null。
 *
 * [done] 为 false 表示文字停在半路，已写出的部分仍在 [value] 里；
 * [partial] 是还没等到右括号的对象和列表（按引用判断）。
 */
class MolaUiDocument(val value: Any?, val done: Boolean, val partial: Set<Any>, val error: String?)

/**
 * 读模型写的 JSON，写完的和流式写到一半的都能读。
 *
 * 容忍真实回答里出现过的错误：尾逗号、注释、字符串里没转义的引号和换行、没写成双份的
 * LaTeX 反斜杠、数错的右括号，以及该写数字的地方直接写算式（[x, -2 * f]）。
 *
 * 规则与 Web 端 js/mola-ui-core.js 一致，共用用例在测试资源 mola-ui-cases.json。
 */
object MolaUiReader {
    private const val MAX_DEPTH = 32

    private val NUMBER = Regex("""^[-+]?([0-9]+\.?[0-9]*|\.[0-9]+)([eE][-+]?[0-9]+)?$""")

    /** 数字后面跟着这些，说明它其实是算式的开头。 */
    private val ARITHMETIC_AHEAD = Regex("""^\s*[-+*/^]\s*[A-Za-z0-9_(.]""")
    private val STRAY_COMPONENT = Regex("""^[\]\}\s]*,\s*\{""")
    private val ONLY_CLOSERS = Regex("""^[\]\},;\s]+$""")

    /** @param final 不会再有后续文字。 */
    fun read(source: String, final: Boolean): MolaUiDocument {
        val reader = Reader(source, final)
        return try {
            val value = reader.readAll()
            MolaUiDocument(value, !reader.cut, reader.partial, null)
        } catch (ex: ReadException) {
            MolaUiDocument(null, true, reader.partial, ex.message)
        }
    }

    /** 转成 [JsonElement] 交给各组件的规格解析。JSON 装不下的数（NaN、无穷）写成 null：算缺失，不算零。 */
    @OptIn(ExperimentalSerializationApi::class)
    fun toJson(value: Any?): JsonElement = when (value) {
        is String -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Double -> if (value.isFinite()) JsonUnquotedLiteral(MolaUiExpression.text(value)) else JsonNull
        is List<*> -> JsonArray(value.map(::toJson))
        is Map<*, *> -> JsonObject(value.entries.associate { (key, item) -> key as String to toJson(item) })
        else -> JsonNull
    }

    /** 字面数字才解析：toDouble 还会接受 1f、NaN 和十六进制。 */
    internal fun numberOrNull(text: String): Double? = if (NUMBER.matches(text)) text.toDouble() else null

    private class ReadException(message: String) : Exception(message)

    /** 「什么都没读到」，与写出来的 null 区分。 */
    private object Nothing

    private class Reader(private val text: String, final: Boolean) {
        /** 回答已结束且停在右括号上：只是少了剩下的几个右括号。 */
        private val closed = final && text.trimEnd().let { it.endsWith('}') || it.endsWith(']') }
        private var i = 0

        var cut = false
            private set
        val partial: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())

        fun readAll(): Any? {
            val value = value(0)
            // 右括号写早了，后面的组件就落在顶层：它们仍属于 children。
            @Suppress("UNCHECKED_CAST")
            val children = (value as? Map<String, Any?>)?.get("children") as? MutableList<Any?>
            while (!cut && children != null && STRAY_COMPONENT.containsMatchIn(slice(i, 80))) {
                i = text.indexOf('{', i)
                val item = value(1)
                if (item !== Nothing) children += item
            }
            if (!cut && skip() && !ONLY_CLOSERS.matches(text.substring(i))) throw ReadException("JSON 后面还有多余内容")
            return if (value === Nothing) null else value
        }

        private fun slice(start: Int, length: Int): String =
            if (start >= text.length) "" else text.substring(start, minOf(text.length, start + length))

        private fun at(index: Int): Char = if (index < text.length) text[index] else '\u0000'

        private fun skip(): Boolean {
            while (i < text.length) {
                val c = text[i]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\ufeff' || c == '\u00a0') {
                    i++
                } else if (c == '/' && at(i + 1) == '/') {
                    val end = text.indexOf('\n', i)
                    i = if (end < 0) text.length else end + 1
                } else if (c == '/' && at(i + 1) == '*') {
                    val end = text.indexOf("*/", i + 2)
                    i = if (end < 0) text.length else end + 2
                } else {
                    break
                }
            }
            return i < text.length
        }

        /** 引号后面紧跟结构字符，才算字符串结束。 */
        private fun closesString(at: Int): Boolean {
            var k = at + 1
            while (k < text.length && text[k].isWhitespace()) k++
            if (k >= text.length) return true
            return text[k] in ",}]:" || (text[k] == '/' && (at(k + 1) == '/' || at(k + 1) == '*'))
        }

        private fun string(): String {
            val output = StringBuilder()
            i++
            while (i < text.length) {
                val c = text[i]
                if (c == '"') {
                    i++
                    if (closesString(i - 1)) return output.toString()
                    output.append('"')
                    continue
                }
                if (c != '\\') {
                    if (c != '\r') output.append(c)
                    i++
                    continue
                }
                if (i + 1 >= text.length) break
                val next = text[i + 1]
                if (next == 'u') {
                    val hex = slice(i + 2, 4)
                    if (hex.length == 4 && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                        output.append(hex.toInt(16).toChar())
                        i += 6
                    } else if (hex.length < 4) {
                        break
                    } else {
                        output.append('\\')
                        i++
                    }
                    continue
                }
                // \sin、\frac、\theta 是 LaTeX：非法转义保留反斜杠，\b \f \r \t 后面跟字母时也一样。
                if (next !in "\"\\/bfnrt" || (next in "bfrt" && isLetter(at(i + 2)))) {
                    output.append('\\')
                    i++
                    continue
                }
                output.append(
                    when (next) {
                        'b' -> '\b'
                        'f' -> '\u000c'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> next
                    },
                )
                i += 2
            }
            cut = true
            return output.toString()
        }

        private fun isLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

        private fun isWord(c: Char) = isLetter(c) || c in '0'..'9' || c == '_'

        /** 读到这一层的逗号或右括号为止。不像算式时返回空串，文字停在半路时返回 null。 */
        private fun bareExpression(): String? {
            if (!(isWord(text[i]) || text[i] in "(+-.")) return ""
            var depth = 0
            var end = i
            while (end < text.length) {
                val c = text[end]
                if (c == '(') {
                    depth++
                } else if (c == ')' && depth > 0) {
                    depth--
                } else if (c == ',' && depth > 0) {
                    // 函数参数之间的逗号。
                } else if (c in ",]}") {
                    break
                } else if (!(isWord(c) || c.isWhitespace() || c in ".+-*/%^")) {
                    return ""
                }
                end++
            }
            val code = text.substring(i, end).trim()
            i = end
            if (end < text.length) return code
            cut = true
            return null
        }

        private fun literal(): Any? {
            var length = 0
            while (length < 64 && i + length < text.length && !text[i + length].isWhitespace() && text[i + length] !in ",]}:\"") length++
            val word = text.substring(i, i + length)
            val ended = i + length >= text.length
            when (word) {
                "true", "false", "null" -> {
                    i += length
                    return if (word == "null") null else word == "true"
                }
            }
            val number = numberOrNull(word)
            if (number != null && !ARITHMETIC_AHEAD.containsMatchIn(slice(i + length, 20))) {
                i += length
                if (ended) cut = true
                return number
            }
            val code = bareExpression() ?: return Nothing
            if (code.isNotEmpty()) return "=$code"
            if (ended) {
                i = text.length
                cut = true
                return Nothing
            }
            throw ReadException("第 ${i + 1} 个字符附近无法识别「${word.ifEmpty { text[i].toString() }.take(20)}」")
        }

        private fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw ReadException("嵌套过深")
            if (!skip()) {
                cut = true
                return Nothing
            }
            return when (text[i]) {
                '"' -> string()
                '{' -> obj(depth)
                '[' -> list(depth)
                else -> literal()
            }
        }

        private enum class Level { OPEN, CLOSED, CUT }

        /** 两种容器共用：这一层是读完了、还有内容，还是文字停在这里。 */
        private fun level(close: Char, other: Char, depth: Int): Level {
            while (true) {
                if (!skip()) {
                    if (closed) return Level.CLOSED
                    cut = true
                    return Level.CUT
                }
                val c = text[i]
                if (c == close) {
                    i++
                    return Level.CLOSED
                }
                if (c == ',') {
                    i++
                    continue
                }
                if (c != other) return Level.OPEN
                // 括号数错了：这里出现另一种右括号，说明本层自己的漏写了；在顶层则只是多写了一个。
                if (depth > 0) return Level.CLOSED
                i++
            }
        }

        private fun requireSeparator(close: Char) {
            if (skip() && text[i] !in ",]}") throw ReadException("第 ${i + 1} 个字符附近缺少逗号或「$close」")
        }

        private fun list(depth: Int): MutableList<Any?> {
            val output = ArrayList<Any?>()
            i++
            while (true) {
                when (level(']', '}', depth)) {
                    Level.CLOSED -> return output
                    Level.CUT -> break
                    Level.OPEN -> Unit
                }
                val item = value(depth + 1)
                val owner = output.lastOrNull() as? MutableMap<*, *>
                if (!cut && item is String && owner != null && skip() && text[i] == ':') {
                    // 前一个对象的右括号写早了，这个字段仍是它的。
                    i++
                    val rest = value(depth + 1)
                    @Suppress("UNCHECKED_CAST")
                    if (rest !== Nothing) (owner as MutableMap<String, Any?>)[item] = rest
                    if (!cut && skip() && text[i] == '}') i++
                } else if (item !== Nothing) {
                    output += item
                }
                if (cut) break
                requireSeparator(']')
            }
            partial += output
            return output
        }

        private fun obj(depth: Int): MutableMap<String, Any?> {
            val output = LinkedHashMap<String, Any?>()
            i++
            while (true) {
                when (level('}', ']', depth)) {
                    Level.CLOSED -> return output
                    Level.CUT -> break
                    Level.OPEN -> Unit
                }
                if (text[i] != '"') throw ReadException("第 ${i + 1} 个字符附近需要字段名")
                val key = string()
                if (cut || !skip()) {
                    cut = true
                    break
                }
                if (text[i] != ':') throw ReadException("「${key.take(20)}」后面缺少冒号")
                i++
                val item = value(depth + 1)
                if (item !== Nothing) output[key] = item
                if (cut) break
                requireSeparator('}')
            }
            partial += output
            return output
        }
    }
}
