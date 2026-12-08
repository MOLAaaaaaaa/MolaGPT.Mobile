package com.molagpt.app.feature.slides

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * 在页面上编辑文字时使用网页编辑器的 TextEditor（contenteditable、按片段保留样式、对选中文字应用样式），
 * 与 Desktop 同一个页面（assets/slides/textedit.*）。WebView 只在编辑文字期间盖在页面上：
 * 先垫在原生页面下面画好，收到 ready 才移到上面；结束时等原生页面画出新文字再移走。
 * 与页面的消息：start / apply / finish（宿主 → 页面），ready / applied / done（页面 → 宿主）。
 */
@Stable
internal class SlidesTextEditor(
    private val context: Context,
    private val fonts: SlidesFonts,
    private val asset: (sha: String) -> File?,
) {
    /** WebView 在画布中的位置；为 null 时不在界面上。 */
    var placement by mutableStateOf<PageTransform?>(null); private set
    /** 编辑在页面内结束时调用（点到文字框以外），由编辑器写回文字。 */
    var onEnded: () -> Unit = {}

    private var view: WebView? = null
    private var port: WebMessagePort? = null
    private var connected = CompletableDeferred<Unit>()
    private var ready: CompletableDeferred<Unit>? = null
    private var done: CompletableDeferred<JsonObject?>? = null
    private var finishRequested = false
    private var sessionError: IOException? = null
    private val applies = HashMap<Int, CompletableDeferred<Boolean>>()
    private var sequence = 0

    val webView: WebView get() = view ?: create().also { view = it }

    suspend fun start(deck: JsonObject, slide: JsonObject, elementId: String, transform: PageTransform, backgroundSvg: String?) {
        sessionError = null
        val web = webView
        placement = transform
        withTimeout(10_000) { connected.await() }
        val readySignal = CompletableDeferred<Unit>()
        val doneSignal = CompletableDeferred<JsonObject?>()
        ready = readySignal
        done = doneSignal
        finishRequested = false
        val used = usedAssets(slide)
        val assets = deck.assets.mapNotNull { it.obj }.filter { it.id in used }.mapNotNull { a ->
            val sha = a["sha256"].str ?: return@mapNotNull null
            val suffix = if (a["mime"].str == "image/svg+xml") ".svg" else ""
            if (asset(sha)?.isFile == true) a.id to jsonString("$ORIGIN/assets/$sha$suffix") else null
        }.toMap()
        val faces = fonts.available().map { (face, _) ->
            jsonOf("family" to face.family, "bold" to face.bold, "url" to "$ORIGIN/fonts/${face.file}")
        }
        val density = context.resources.displayMetrics.density
        post(jsonOf(
            "type" to "start",
            "deck" to deck.with("slides", jsonArrayOf(slide)),
            "elementId" to elementId,
            "assets" to JsonObject(assets),
            "fonts" to JsonArray(faces),
            "backgroundSvg" to backgroundSvg,
            // 不取整：页面尺寸必须与原生页面逐像素重合。
            "scale" to kotlinx.serialization.json.JsonPrimitive((transform.scale / density).toDouble()),
        ))
        val started = withTimeout(15_000) {
            select {
                readySignal.onAwait { true }
                doneSignal.onAwait { false }
            }
        }
        if (!started) throw IllegalStateException("该元素没有可编辑的文字")
        web.requestFocus(View.FOCUS_DOWN)
        web.post {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(web, 0)
        }
    }

    /** 结束编辑并取回文字（未改动时为 null）。 */
    suspend fun finish(): JsonObject? {
        sessionError?.let { throw it }
        val signal = done ?: return null
        if (!signal.isCompleted && !finishRequested) {
            finishRequested = true
            post(jsonOf("type" to "finish"))
        }
        return signal.await()
    }

    /** 把样式应用到选中的字符；没有选中字符时返回 false。 */
    suspend fun apply(style: JsonObject): Boolean {
        val signal = done
        if (signal == null || signal.isCompleted) return false
        val id = ++sequence
        val result = CompletableDeferred<Boolean>()
        applies[id] = result
        post(jsonOf("type" to "apply", "id" to id, "style" to style))
        return try { withTimeout(3_000) { result.await() } } finally { applies.remove(id) }
    }

    /** 移走 WebView 并收起键盘；页面保留，下次编辑直接复用。 */
    fun hide() {
        view?.let { web ->
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(web.windowToken, 0)
            web.clearFocus()
        }
        placement = null
        ready = null
        done = null
        applies.values.forEach { it.complete(false) }
        applies.clear()
    }

    fun destroy() {
        hide()
        port?.close()
        port = null
        view?.let { web ->
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        view = null
        connected = CompletableDeferred()
    }

    private fun post(message: JsonObject) {
        val channel = port ?: throw IllegalStateException("文字编辑尚未就绪")
        channel.postMessage(WebMessage(message.toString()))
    }

    private fun receive(text: String) {
        val m = runCatching { parseObject(text) }.getOrNull() ?: return
        when (m["type"].str) {
            "ready" -> ready?.complete(Unit)
            "applied" -> applies[m["id"].num().toInt()]?.complete(m["ok"].bool == true)
            "done" -> {
                val signal = done ?: return
                val changed = m["changed"].bool == true
                signal.complete(if (changed) m["text"].obj else null)
                if (!finishRequested && ready?.isCompleted == true) onEnded()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(): WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        // 字号必须与原生页面一致：不跟随系统字体缩放，也不放大过小的字。
        settings.textZoom = 100
        settings.minimumFontSize = 1
        settings.minimumLogicalFontSize = 1
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.useWideViewPort = false
        settings.loadWithOverviewMode = false
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                serve(request.url)

            override fun onPageFinished(view: WebView, url: String) {
                if (url != "$ORIGIN/textedit.html" || port != null) return
                val (host, page) = view.createWebMessageChannel()
                port = host
                host.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(channel: WebMessagePort, message: WebMessage) {
                        message.data?.let(::receive)
                    }
                })
                view.postWebMessage(WebMessage(CONNECT, arrayOf(page)), Uri.parse(ORIGIN))
                connected.complete(Unit)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                val error = IOException("文字编辑器已停止")
                val editing = ready?.isCompleted == true
                sessionError = error
                connected.completeExceptionally(error)
                ready?.completeExceptionally(error)
                done?.completeExceptionally(error)
                destroy()
                if (editing) onEnded()
                return true
            }
        }
        loadUrl("$ORIGIN/textedit.html")
    }

    /** 页面只从这里取资源：脚本与页面来自安装包，字体与图片来自本机缓存，其余一律拒绝。 */
    private fun serve(url: Uri): WebResourceResponse {
        val path = url.path.orEmpty()
        val found = if (url.scheme == "https" && url.host == HOST) when {
            path == "/textedit.html" -> WebResourceResponse("text/html", "utf-8", context.assets.open("slides/textedit.html"))
            path == "/textedit.js" -> WebResourceResponse("text/javascript", "utf-8", context.assets.open("slides/textedit.js"))
            path.startsWith("/fonts/") -> fonts.available().firstOrNull { it.first.file == path.removePrefix("/fonts/") }
                ?.second?.let { WebResourceResponse("font/ttf", null, FileInputStream(it)) }
            path.startsWith("/assets/") -> {
                val name = path.removePrefix("/assets/")
                val mime = if (name.endsWith(".svg")) "image/svg+xml" else "application/octet-stream"
                asset(name.removeSuffix(".svg"))?.takeIf { it.isFile }
                    ?.let { WebResourceResponse(mime, null, FileInputStream(it)) }
            }
            else -> null
        } else null
        return found ?: WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    private companion object {
        const val HOST = "slides-edit.molagpt.local"
        const val ORIGIN = "https://$HOST"
        const val CONNECT = "mola-textedit-connect"

        fun jsonString(value: String) = kotlinx.serialization.json.JsonPrimitive(value)
    }
}
