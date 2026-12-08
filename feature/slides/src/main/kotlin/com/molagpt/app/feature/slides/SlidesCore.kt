package com.molagpt.app.feature.slides

import android.content.Context
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.Executors

/**
 * slides 仓库的排版、差异与合并（assets/slides/slides-core.js，与 Desktop 同一份构建）在 QuickJS 中运行，
 * 所以手机上的页面、保存与合并结果和网页、Desktop、服务端完全一致。QuickJS 只能在创建它的线程上调用。
 */
internal class SlidesCore(private val context: Context) {
    // QuickJS 的递归直接使用线程栈，排版深层调用需要比默认更大的栈。
    private val dispatcher = Executors.newSingleThreadExecutor { task ->
        Thread(null, task, "slides-core", 8L shl 20).apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private var functions: Map<String, JSFunction>? = null
    private lateinit var js: QuickJSContext
    private var vectorSvg: JSFunction? = null
    private var mathLoaded = false

    /** 页面 SVG：字体族名带「MolaSlides 」前缀，图片地址为 asset:<素材 ID>。 */
    suspend fun svg(layout: String, slide: String, hideTextOf: String? = null): String {
        val math = "\"type\":\"math\"" in slide
        if (hideTextOf == null && !usesExtendedLayout(layout, slide))
            return call("slideSvg", layout, slide) as String
        return withContext(dispatcher) {
            load()
            val render = vectorSvg ?: run {
                evaluate("slides-vectors.js")
                js.getGlobalObject().getJSFunction("molaSlidesSvgWithVectors").also { vectorSvg = it }
            }
            if (math && !mathLoaded) {
                evaluate("math-browser.js")
                mathLoaded = true
            }
            render.call(layout, slide, hideTextOf.orEmpty()) as String
        }
    }

    fun usesExtendedLayout(layout: String, slide: String): Boolean =
        "\"type\":\"math\"" in slide || "\"type\":\"path\"" in slide || "\"fonts\":[" in layout

    suspend fun diff(from: JsonObject, to: JsonObject): JsonArray =
        parseArray(call("diff", from.toString(), to.toString()) as String)

    /** 把相对 [base] 的本机修改重放到最新版本上。 */
    suspend fun replay(latest: JsonObject, ops: JsonArray, base: JsonObject): JsonObject =
        parseObject(call("replay", latest.toString(), ops.toString(), base.toString()) as String)

    /** 累积一次回复的运行日志：条目（模型文字与工具步骤）、当前阶段、日志中出现的文稿版本。 */
    suspend fun runLogFeed(run: String, data: String): JsonObject = parseObject(call("runLogFeed", run, data) as String)

    suspend fun runLogDrop(run: String) {
        call("runLogDrop", run)
    }

    /** 提前载入脚本，打开编辑器时少等一次。 */
    suspend fun warm() {
        withContext(dispatcher) { load() }
    }

    private suspend fun call(name: String, vararg args: String): Any? = withContext(dispatcher) {
        load().getValue(name).call(*args)
    }

    private fun load(): Map<String, JSFunction> {
        functions?.let { return it }
        QuickJSLoader.init()
        js = QuickJSContext.create()
        js.setMaxStackSize(6 shl 20)
        evaluate("slides-core.js")
        val core = js.getGlobalObject().getJSObject("MolaSlidesCore")
        return listOf("slideSvg", "diff", "replay", "runLogFeed", "runLogDrop")
            .associateWith { core.getJSFunction(it) }
            .also { functions = it }
    }

    private fun evaluate(name: String) {
        val script = context.assets.open("slides/$name").bufferedReader(Charsets.UTF_8).use { it.readText() }
        js.evaluate(script, name)
    }
}
