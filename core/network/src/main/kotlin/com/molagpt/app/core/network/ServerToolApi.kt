package com.molagpt.app.core.network

import com.molagpt.app.core.model.MessageFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

sealed interface SlidesDownloadProgress {
    data object Preparing : SlidesDownloadProgress
    data class Downloading(val bytesRead: Long, val totalBytes: Long?) : SlidesDownloadProgress
}

class ServerToolApi(private val http: MolaHttp, private val accountTokenProvider: () -> String?) {
    private val client = http.accountOkHttp.newBuilder().readTimeout(2, TimeUnit.MINUTES).callTimeout(2, TimeUnit.MINUTES).build()
    private val slidesEndpoint = MolaEndpoints.absolute(MolaEndpoints.SLIDES).toHttpUrl()
    private val streamRunsEndpoint = MolaEndpoints.absolute(MolaEndpoints.STREAM_RUNS).toHttpUrl()

    /** 原生演示文稿编辑器使用的文稿接口。 */
    val slides = SlidesApi(http, accountTokenProvider)

    suspend fun queryStreamRuns(payload: JsonObject): JsonObject {
        val request = slidesRequest().url(streamRunsEndpoint)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                val raw = response.body?.string().orEmpty()
                val body: JsonElement = raw.takeIf { it.isNotBlank() }?.let {
                    runCatching { http.json.parseToJsonElement(it) }.getOrNull()
                } ?: JsonNull
                buildJsonObject {
                    put("status", response.code)
                    put("body", body)
                    if (!response.isSuccessful) {
                        val msg = molaServerErrorMessage(response.code, raw)
                            ?: "无法获取对话状态（${response.code}）"
                        put("message", msg)
                    }
                }
            }
        }
    }

    suspend fun downloadSlides(
        id: String,
        revision: Int?,
        onProgress: ((SlidesDownloadProgress) -> Unit)? = null,
        destination: () -> OutputStream,
    ) {
        require(isPresentationId(id))
        val url = slidesEndpoint.newBuilder().addQueryParameter("action", "download").addQueryParameter("id", id)
        if (revision != null) url.addQueryParameter("revision", revision.toString())
        val request = slidesRequest().url(url.build()).build()
        onProgress?.invoke(SlidesDownloadProgress.Preparing)
        withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                if (!response.isSuccessful) {
                    val raw = response.body!!.string()
                    val message = runCatching {
                        http.json.parseToJsonElement(raw).jsonObject["message"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IOException(message ?: "下载失败（${response.code}）")
                }
                val body = response.body ?: throw IOException("服务端未返回演示文稿文件")
                val total = body.contentLength().takeIf { it > 0L }
                onProgress?.invoke(SlidesDownloadProgress.Downloading(0L, total))
                destination().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(65536)
                        var written = 0L
                        var lastReport = System.nanoTime()
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            written += read
                            val now = System.nanoTime()
                            if (now - lastReport >= 80_000_000L || (total != null && written >= total)) {
                                lastReport = now
                                onProgress?.invoke(SlidesDownloadProgress.Downloading(written, total))
                            }
                        }
                        output.flush()
                        onProgress?.invoke(SlidesDownloadProgress.Downloading(written, total))
                    }
                }
            }
        }
    }

    private fun slidesRequest() = Request.Builder().header("Authorization",
        "Bearer " + (accountTokenProvider()?.takeIf { it.isNotBlank() } ?: throw MolaAuthExpiredException()))

    companion object {
        private val presentationIdPattern = Regex("p_[0-9a-f]{16}")
        fun isPresentationId(id: String) = presentationIdPattern.matches(id)
    }

    private fun post(path: String, body: JsonObject): Request {
        val token = accountTokenProvider()?.takeIf { it.isNotBlank() } ?: throw MolaAuthExpiredException()
        return Request.Builder().url(MolaEndpoints.absolute(path))
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
    }

    private fun request(ticket: String, action: String): Request =
        post("api/auth/tool_retry.php", buildJsonObject { put("ticket", ticket); put("action", action) })

    /** 撤销对话里的一次“记住”或“忘记”，返回撤销后的卡片。 */
    suspend fun undoMemory(tool: MessageFragment.ToolCall, undoId: String): MessageFragment.ToolCall {
        val request = post("api/auth/memory_undo.php", buildJsonObject { put("undo_id", undoId) })
        return withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                val body = http.json.parseToJsonElement(response.body!!.string()).jsonObject
                if (!response.isSuccessful) throw IOException(body["message"]?.jsonPrimitive?.contentOrNull ?: "请求失败（${response.code}）")
                tool.copy(
                    label = body["title"]!!.jsonPrimitive.content,
                    serverTool = tool.serverTool?.copy(metadata = body["detail"]!!.jsonPrimitive.content, undoId = null),
                )
            }
        }
    }

    suspend fun retry(ticket: String): MessageFragment.ToolCall {
        val request = request(ticket, "retry")
        return withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                val body = http.json.parseToJsonElement(response.body!!.string()).jsonObject
                if (!response.isSuccessful) throw IOException(body["message"]?.jsonPrimitive?.contentOrNull ?: "请求失败（${response.code}）")
                val html = body["html"]!!.jsonPrimitive.content
                val tool = WebToolArtifactSplitter().feed(html).filterIsInstance<WebToolArtifact.Tool>().single()
                MessageFragment.ToolCall("tool_${tool.id}", tool.name, tool.status, label = tool.label,
                    resultPreview = tool.preview, provider = tool.provider, serverTool = tool.serverTool)
            }
        }
    }

    suspend fun download(ticket: String, destination: OutputStream) {
        val request = request(ticket, "file")
        withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                if (!response.isSuccessful) {
                    val body = http.json.parseToJsonElement(response.body!!.string()).jsonObject
                    throw IOException(body["message"]?.jsonPrimitive?.contentOrNull ?: "下载失败（${response.code}）")
                }
                response.body!!.byteStream().use { it.copyTo(destination) }
            }
        }
    }
}
