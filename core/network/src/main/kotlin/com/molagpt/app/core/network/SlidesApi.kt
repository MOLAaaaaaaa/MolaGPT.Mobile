package com.molagpt.app.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** 演示文稿接口返回的错误；[status] 为 null 表示没有连上服务器。 */
open class SlidesHttpException(val status: Int?, message: String, cause: Throwable? = null) : IOException(message, cause)

/** 云端已有比本次保存所依据的更新版本。 */
class SlidesRevisionConflictException(message: String) : SlidesHttpException(409, message)

/** 原生编辑器读写云端文稿：与 Desktop 的 SlidesEditorService 使用同一组 slides.php 接口。 */
class SlidesApi(private val http: MolaHttp, private val accountTokenProvider: () -> String?) {
    val client: OkHttpClient = http.accountOkHttp.newBuilder()
        .readTimeout(2, TimeUnit.MINUTES).callTimeout(2, TimeUnit.MINUTES).build()
    private val endpoint = MolaEndpoints.absolute(MolaEndpoints.SLIDES).toHttpUrl()

    suspend fun get(id: String, revision: Int? = null): JsonObject {
        val url = query(id, "get").apply { if (revision != null) addQueryParameter("revision", revision.toString()) }.build()
        return readObject(authorized().url(url).build())
    }

    suspend fun versions(id: String): JsonArray =
        readObject(authorized().url(query(id, "revisions").build()).build())["items"] as? JsonArray
            ?: throw SlidesHttpException(200, "服务器没有返回版本记录")

    suspend fun asset(id: String, sha: String, revision: Int): ByteArray {
        val url = query(id, "asset").addQueryParameter("sha", sha).addQueryParameter("revision", revision.toString()).build()
        return send(authorized().url(url).build()) { it.body!!.bytes() }
    }

    /** 上传一张图片，返回服务端登记的素材（sha256、mime、width、height）。 */
    suspend fun upload(id: String, bytes: ByteArray, mime: String): JsonObject {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("action", "upload_image")
            .addFormDataPart("id", id)
            .addFormDataPart("file", if (mime == "image/jpeg") "image.jpg" else "image.png", bytes.toRequestBody(mime.toMediaType()))
            .build()
        return readObject(authorized().url(endpoint).post(body).build())["asset"] as? JsonObject
            ?: throw SlidesHttpException(200, "服务器没有返回图片信息")
    }

    suspend fun save(id: String, baseRevision: Int, ops: JsonArray): Int = post(buildJsonObject {
        put("action", "save"); put("id", id); put("base_revision", baseRevision); put("ops", ops)
    })

    /** 把指定版本另存为最新版本。 */
    suspend fun restore(id: String, revision: Int): Int = post(buildJsonObject {
        put("action", "restore"); put("id", id); put("revision", revision)
    })

    /** 下载文件到 [destination]，超过 [maxBytes] 时中止；每读一块回调一次已读字节数。 */
    suspend fun download(url: String, maxBytes: Long, destination: OutputStream, onRead: (Int) -> Unit) {
        val request = Request.Builder().url(url).build()
        withContext(Dispatchers.IO) {
            client.newCall(request).useCancellable { response ->
                if (!response.isSuccessful) throw SlidesHttpException(response.code, "服务器暂时不可用（${response.code}）")
                response.body!!.byteStream().use { input ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw IOException("文件大小不符")
                        destination.write(buffer, 0, n)
                        onRead(n)
                    }
                }
            }
        }
    }

    private suspend fun post(body: JsonObject): Int {
        val request = authorized().url(endpoint)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return readObject(request)["revision"]?.jsonPrimitive?.intOrNull
            ?: throw SlidesHttpException(200, "服务器没有返回版本号")
    }

    private fun query(id: String, action: String) = endpoint.newBuilder()
        .addQueryParameter("action", action).addQueryParameter("id", requireId(id))

    private fun requireId(id: String): String {
        require(ServerToolApi.isPresentationId(id)) { "无效的演示文稿" }
        return id
    }

    private fun authorized() = Request.Builder().header(
        "Authorization",
        "Bearer " + (accountTokenProvider()?.takeIf { it.isNotBlank() } ?: throw MolaAuthExpiredException()),
    )

    private suspend fun readObject(request: Request): JsonObject = send(request) { response ->
        runCatching { http.json.parseToJsonElement(response.body!!.string()).jsonObject }.getOrNull()
            ?: throw SlidesHttpException(response.code, "服务器没有返回文稿数据")
    }

    private suspend fun <T> send(request: Request, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).useCancellable { response ->
                if (response.isSuccessful) return@useCancellable read(response)
                val text = response.body?.string().orEmpty()
                val message = molaServerErrorMessage(response.code, text)
                if (response.code == 409 && text.contains("\"revision_conflict\"")) {
                    throw SlidesRevisionConflictException(message ?: "演示文稿已在其他位置更新")
                }
                throw SlidesHttpException(response.code, message ?: "演示文稿请求失败（${response.code}）")
            }
        } catch (error: SlidesHttpException) {
            throw error
        } catch (error: MolaAuthExpiredException) {
            throw error
        } catch (error: IOException) {
            throw SlidesHttpException(null, "无法连接 MolaGPT", error)
        }
    }
}
