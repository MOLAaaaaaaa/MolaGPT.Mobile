package com.molagpt.app.core.markdown.visual

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor

/**
 * mola-ui 2.0 的数字格式：fixed:2、int、percent:1（0.25 → 25.0%）、currency:CNY、
 * duration 与 pace（秒）、compact（万 / 亿）。
 */
object MolaUiFormat {
    fun format(value: Any?, format: String? = null): String {
        val text = formatText(value, format)
        // −0.0 是浮点误差，不是值得显示的符号。
        val noise = value is Double && text.startsWith('-') && ':' !in text && '0' in text && text.none { it in '1'..'9' }
        return if (noise) text.substring(1) else text
    }

    private fun formatText(value: Any?, format: String?): String {
        when {
            value == null || value == "" -> return "—"
            value is Boolean -> return if (value) "是" else "否"
            value is List<*> -> return value.joinToString("、") { format(it, format) }
            value is Map<*, *> -> return MolaUiExpression.text(value)
            value is Double && !value.isFinite() -> return "—"
        }
        val n = if (value is Double) value else if (format.isNullOrEmpty()) Double.NaN else MolaUiExpression.num(value)
        if (!n.isFinite()) return MolaUiExpression.text(value)

        val parts = format.orEmpty().split(':')
        val arg = parts.getOrElse(1) { "" }
        val sign = if (n < 0) "-" else ""
        val size = abs(n)
        return when (parts[0]) {
            "fixed", "decimal" -> group(n, digits(arg, 2), digits(arg, 2))
            "int" -> group(n, 0, 0)
            "percent" -> group(n * 100, digits(arg, 1), digits(arg, 1)) + "%"
            "currency" -> {
                val symbol = when (arg) {
                    "CNY", "JPY", "" -> "¥"
                    "USD" -> "$"
                    "EUR" -> "€"
                    "GBP" -> "£"
                    else -> arg
                }
                val places = digits(parts.getOrElse(2) { "" }, 2)
                sign + symbol + group(size, places, places)
            }
            "duration" -> {
                val s = floor(size + 0.5).toLong()
                val h = s / 3600
                val minutes = s % 3600 / 60
                if (h > 0) "$sign$h:${two(minutes)}:${two(s % 60)}" else "$sign$minutes:${two(s % 60)}"
            }
            "pace" -> {
                val s = floor(size + 0.5).toLong()
                "$sign${s / 60}′${two(s % 60)}″"
            }
            "compact" -> when {
                size >= 1e8 -> group(n / 1e8, 0, 2) + " 亿"
                size >= 1e4 -> group(n / 1e4, 0, 2) + " 万"
                else -> group(n, 0, 2)
            }
            else -> if (size != 0.0 && (size >= 1e15 || size < 1e-6)) {
                exponential(n)
            } else {
                group(n, 0, if (size >= 100) 2 else if (size >= 1) 3 else 6)
            }
        }
    }

    private fun two(value: Long) = value.toString().padStart(2, '0')

    private fun digits(text: String, fallback: Int) = if (text.length == 1 && text[0] in '0'..'9') text[0] - '0' else fallback

    /** 按写出来的样子四舍五入：1.005 得 1.01，虽然背后的双精度数略小于它。 */
    private fun group(value: Double, min: Int, max: Int): String {
        val rounded = written(value).setScale(max, RoundingMode.HALF_UP)
        val plain = rounded.abs().toPlainString()
        val whole = plain.substringBefore('.')
        var fraction = plain.substringAfter('.', "")
        while (fraction.length > min && fraction.endsWith('0')) fraction = fraction.dropLast(1)
        val output = StringBuilder()
        if (rounded.signum() < 0) output.append('-')
        whole.forEachIndexed { i, c ->
            if (i > 0 && (whole.length - i) % 3 == 0) output.append(',')
            output.append(c)
        }
        if (fraction.isNotEmpty()) output.append('.').append(fraction)
        return output.toString()
    }

    private fun exponential(value: Double): String {
        val rounded = written(value).round(MathContext(3, RoundingMode.HALF_UP))
        val digits = rounded.unscaledValue().abs().toString()
        val exponent = digits.length - 1 - rounded.scale()
        val mantissa = digits.padEnd(3, '0')
        return (if (rounded.signum() < 0) "-" else "") + mantissa[0] + "." + mantissa.substring(1, 3) +
            (if (exponent < 0) "e-" else "e+") + abs(exponent)
    }

    internal fun significant(value: Double, digits: Int): Double =
        BigDecimal(value).round(MathContext(digits, RoundingMode.HALF_EVEN)).toDouble()

    /**
     * 能还原出 [value] 的最短写法。Java 的 Double.toString 偶尔会多给一两位
     * （2.0E-3 没问题，5.684341886080802E-14 会写成 …8015E-14），位数多时再试短的。
     */
    internal fun written(value: Double): BigDecimal {
        val exact = BigDecimal(value.toString())
        if (exact.precision() < 16) return exact
        for (precision in 15..exact.precision() - 1) {
            val shorter = BigDecimal(value).round(MathContext(precision, RoundingMode.HALF_EVEN))
            if (shorter.toDouble() == value) return shorter
        }
        return exact
    }
}
