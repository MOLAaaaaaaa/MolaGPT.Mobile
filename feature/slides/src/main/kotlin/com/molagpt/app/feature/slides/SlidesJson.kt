package com.molagpt.app.feature.slides

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

// 文稿在 Kotlin 侧是不可变 JSON：每次修改得到新的文稿，撤销栈只保存引用，Compose 状态天然一致。

internal val SlidesJsonFormat = Json { ignoreUnknownKeys = true }

internal fun parseObject(text: String): JsonObject = SlidesJsonFormat.parseToJsonElement(text) as JsonObject
internal fun parseArray(text: String): JsonArray = SlidesJsonFormat.parseToJsonElement(text) as JsonArray

internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement?.arr: JsonArray? get() = this as? JsonArray
internal val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

internal fun JsonElement?.num(fallback: Double = 0.0): Double =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fallback

/** 数字写回 JSON：整数不带小数点，其余保留两位，与 Desktop 的 Math.Round(v, 2) 一致。 */
internal fun jsonNum(value: Double): JsonPrimitive {
    val rounded = (value * 100).roundToLong() / 100.0
    return if (rounded == Math.rint(rounded) && abs(rounded) < 1e15) JsonPrimitive(rounded.toLong()) else JsonPrimitive(rounded)
}

internal fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(buildMap {
    for ((key, value) in pairs) if (value != null) put(key, value.toJson())
})

internal fun jsonArrayOf(vararg items: Any?): JsonArray = JsonArray(items.map { it.toJson() })

private fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Int -> JsonPrimitive(this)
    is Long -> JsonPrimitive(this)
    is Double -> jsonNum(this)
    is Float -> jsonNum(toDouble())
    else -> error("不支持的 JSON 值")
}

/** 设置字段；值为 null 时删除该字段。 */
internal fun JsonObject.with(key: String, value: Any?): JsonObject =
    if (value == null || value is JsonNull) without(key) else JsonObject(LinkedHashMap(this).apply { put(key, value.toJson()) })

internal fun JsonObject.without(key: String): JsonObject = if (key in this) JsonObject(LinkedHashMap(this).apply { remove(key) }) else this

internal fun JsonObject.update(key: String, change: (JsonElement?) -> JsonElement?): JsonObject = with(key, change(this[key]))

internal fun JsonArray.replaceAt(index: Int, value: JsonElement): JsonArray = JsonArray(toMutableList().also { it[index] = value })
internal fun JsonArray.removeAt(index: Int): JsonArray = JsonArray(toMutableList().also { it.removeAt(index) })
internal fun JsonArray.insertAt(index: Int, value: JsonElement): JsonArray = JsonArray(toMutableList().also { it.add(index, value) })
internal fun JsonArray.plusItem(value: JsonElement): JsonArray = JsonArray(this + value)

internal val JsonElement?.id: String get() = (this as JsonObject)["id"].str!!
internal val JsonObject.type: String? get() = this["type"].str
internal val JsonObject.slides: JsonArray get() = this["slides"].arr ?: JsonArray(emptyList())
internal val JsonObject.elements: JsonArray get() = this["elements"].arr ?: JsonArray(emptyList())
internal val JsonObject.assets: JsonArray get() = this["assets"].arr ?: JsonArray(emptyList())

internal fun newId(prefix: String): String = prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(10)

/** 页面用到的素材 ID（图片元素的 asset，含组合内）。 */
internal fun usedAssets(node: JsonElement?): Set<String> {
    val result = HashSet<String>()
    fun visit(n: JsonElement?) {
        when (n) {
            is JsonArray -> n.forEach(::visit)
            is JsonObject -> {
                if (n.type == "image") n["asset"].str?.let(result::add)
                n.values.forEach(::visit)
            }
            else -> Unit
        }
    }
    visit(node)
    return result
}

/** 用于生成 SVG 和标识页面预览缓存的排版参数。 */
internal fun layoutOf(deck: JsonObject): String = JsonObject(buildMap {
    deck["size"]?.let { put("size", it) }
    deck["theme"]?.let { put("theme", it) }
    deck["fonts"].arr?.takeIf { it.isNotEmpty() }?.let { put("fonts", it) }
}).toString()

internal fun JsonObject.pageWidth(): Double = this["size"].obj?.get("width").num(960.0)
internal fun JsonObject.pageHeight(): Double = this["size"].obj?.get("height").num(540.0)
