package com.molagpt.app.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 演示文稿接口返回的错误；[status] 为 null 表示没有连上服务器。 */
open class SlidesHttpException(val status: Int?, message: String, cause: Throwable? = null) : IOException(message, cause)

/** 云端已有比本次保存所依据的更新版本。 */
class SlidesRevisionConflictException(message: String) : SlidesHttpException(409, message)

data class SlidesSaveResult(val revision: Int, val deck: JsonObject?)
data class SlidesAccess(val canCreate: Boolean, val canUseStyles: Boolean, val preferredModel: String?, val models: Set<String>)
data class SlidesLibraryItem(
    val id: String,
    val title: String,
    val pages: Int?,
    val updatedAt: Long? = null,
    val revision: Int = 0,
    val conversationId: String? = null,
    val conversationDeleted: Boolean = false,
)
data class SlidesStyle(
    val id: String,
    val name: String,
    val builtin: Boolean,
    val description: String? = null,
    val category: String? = null,
    val colors: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
    val sourceName: String? = null,
    val sourcePages: Int? = null,
    val status: String? = null,
    val revision: Int = 0,
    val updatedAt: Long? = null,
)

/** 原生编辑器读写云端文稿：与 Desktop 的 SlidesEditorService 使用同一组 slides.php 接口。 */
class SlidesApi(private val http: MolaHttp, private val accountTokenProvider: () -> String?) {
    private data class CachedEntry<T>(val principal: String, val value: T, val fetchedAtMs: Long)

    companion object {
        const val DEFAULT_STYLES_CACHE_TTL_MS = 5 * 60_000L
        const val DEFAULT_ACCESS_CACHE_TTL_MS = 5 * 60_000L
    }

    val client: OkHttpClient = http.accountOkHttp.newBuilder()
        .readTimeout(2, TimeUnit.MINUTES).callTimeout(2, TimeUnit.MINUTES).build()
    private val endpoint = MolaEndpoints.absolute(MolaEndpoints.SLIDES).toHttpUrl()
    private val styleThumbs = ConcurrentHashMap<String, ByteArray>()
    private val styleThumbGate = Semaphore(2)
    private val coverThumbs = ConcurrentHashMap<String, ByteArray>()
    private val coverThumbGate = Semaphore(2)
    @Volatile private var accessCache: CachedEntry<SlidesAccess>? = null
    @Volatile private var stylesCache: CachedEntry<List<SlidesStyle>>? = null
    @Volatile private var listCache: CachedEntry<List<SlidesLibraryItem>>? = null

    private fun currentPrincipal(): String? {
        val token = accountTokenProvider()?.takeIf { it.isNotBlank() } ?: return null
        return AccountPrincipal.fromToken(token) ?: "token:${token.hashCode()}"
    }

    fun cachedAccess(): SlidesAccess? = accessCache?.takeIf { it.principal == currentPrincipal() }?.value

    fun isAccessFresh(maxAgeMs: Long = DEFAULT_ACCESS_CACHE_TTL_MS): Boolean {
        val entry = accessCache ?: return false
        return entry.principal == currentPrincipal() && (System.currentTimeMillis() - entry.fetchedAtMs) < maxAgeMs
    }

    fun cachedStyles(): List<SlidesStyle>? = stylesCache?.takeIf { it.principal == currentPrincipal() }?.value

    fun isStylesFresh(maxAgeMs: Long = DEFAULT_STYLES_CACHE_TTL_MS): Boolean {
        val entry = stylesCache ?: return false
        return entry.principal == currentPrincipal() && (System.currentTimeMillis() - entry.fetchedAtMs) < maxAgeMs
    }

    fun cachedList(): List<SlidesLibraryItem>? = listCache?.takeIf { it.principal == currentPrincipal() }?.value

    fun updateCachedList(items: List<SlidesLibraryItem>) {
        val principal = currentPrincipal() ?: return
        listCache = CachedEntry(principal, items, System.currentTimeMillis())
    }

    fun styleThumbnailCacheKey(style: SlidesStyle): String? = if (style.builtin) {
        "builtin:${style.id}:${style.revision}"
    } else {
        currentPrincipal()?.let { "user:$it:${style.id}:${style.revision}" }
    }

    fun coverThumbnailCacheKey(id: String, revision: Int): String? {
        if (!ServerToolApi.isPresentationId(id)) return null
        return currentPrincipal()?.let { "cover:$it:$id:$revision" }
    }

    fun clearUserCache() {
        accessCache = null
        stylesCache = null
        listCache = null
        coverThumbs.clear()
        val keys = styleThumbs.keys.iterator()
        while (keys.hasNext()) {
            if (!keys.next().startsWith("builtin:")) keys.remove()
        }
    }

    suspend fun access(): SlidesAccess {
        val principal = currentPrincipal()
        val data = getAction("status")
        val result = SlidesAccess(
            canCreate = listOf("enabled", "can_edit", "skill_enabled").all { data[it]?.jsonPrimitive?.booleanOrNull == true },
            canUseStyles = data["styles_enabled"]?.jsonPrimitive?.booleanOrNull == true,
            preferredModel = data["preferred_creation_model"]?.jsonPrimitive?.contentOrNull,
            models = data["creation_models"].let { it as? JsonArray }.orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull }.toSet(),
        )
        if (principal != null && currentPrincipal() == principal) {
            accessCache = CachedEntry(principal, result, System.currentTimeMillis())
        }
        return result
    }

    suspend fun list(): List<SlidesLibraryItem> {
        val principal = currentPrincipal()
        val items = (getAction("list")["items"] as JsonArray).mapNotNull { raw ->
            val item = raw.jsonObject
            val id = item["id"]?.jsonPrimitive?.contentOrNull?.takeIf(ServerToolApi::isPresentationId) ?: return@mapNotNull null
            SlidesLibraryItem(
                id = id,
                title = item["title"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: "演示文稿",
                pages = item["slide_count"]?.jsonPrimitive?.intOrNull,
                updatedAt = item["updated_at"]?.jsonPrimitive?.longOrNull,
                revision = item["revision"]?.jsonPrimitive?.intOrNull ?: 0,
                conversationId = item["conversation_id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                conversationDeleted = item["conversation_deleted"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
        if (principal != null && currentPrincipal() == principal) {
            listCache = CachedEntry(principal, items, System.currentTimeMillis())
        }
        return items
    }

    /** 拉取演示文稿首张可见页的 480px PNG 封面缩略图（服务端按版本缓存）。 */
    suspend fun coverThumbnail(id: String, revision: Int): ByteArray? {
        val key = coverThumbnailCacheKey(id, revision) ?: return null
        coverThumbs[key]?.let { return it }
        val bytes = try {
            coverThumbGate.withPermit {
                coverThumbs[key]?.let { return it }
                val url = query(id, "thumbnail").apply {
                    if (revision > 0) addQueryParameter("revision", revision.toString())
                }.build()
                send(authorized().url(url).build()) { it.body?.bytes() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (bytes != null && bytes.isNotEmpty() && coverThumbnailCacheKey(id, revision) == key) {
            coverThumbs[key] = bytes
        }
        return bytes
    }

    suspend fun styles(): List<SlidesStyle> {
        val principal = currentPrincipal()
        val items = (getAction("styles")["items"] as JsonArray).map { raw ->
            val item = raw.jsonObject
            val colors = (item["colors"] as? JsonArray).orEmpty()
                .mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
                .take(6)
            SlidesStyle(
                id = item.getValue("id").jsonPrimitive.content,
                name = item.getValue("name").jsonPrimitive.content,
                builtin = item["builtin"]?.jsonPrimitive?.booleanOrNull == true,
                description = item["description"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                category = item["design_category"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                colors = colors,
                thumbnailUrl = item["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                sourceName = item["source_name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                sourcePages = item["source_pages"]?.jsonPrimitive?.intOrNull,
                status = item["status"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank),
                revision = item["revision"]?.jsonPrimitive?.intOrNull ?: 0,
                updatedAt = item["updated_at"]?.jsonPrimitive?.longOrNull,
            )
        }
        if (principal != null && currentPrincipal() == principal) {
            stylesCache = CachedEntry(principal, items, System.currentTimeMillis())
        }
        return items
    }

    /** 拉取设计风格缩略图（内置风格走公开预渲染静态图，个人风格走鉴权 style_page 接口）。 */
    suspend fun styleThumbnail(style: SlidesStyle): ByteArray? {
        val key = styleThumbnailCacheKey(style) ?: return null
        styleThumbs[key]?.let { return it }

        var bytes = try {
            val presetRel = style.thumbnailUrl?.takeIf { style.builtin && it.startsWith("/v2/slides/presets/") }
            if (presetRel != null) {
                val resolved = endpoint.resolve(presetRel)
                    ?.takeIf { it.isHttps && it.host == endpoint.host && it.port == endpoint.port }
                if (resolved != null) {
                    withContext(Dispatchers.IO) {
                        client.newCall(Request.Builder().url(resolved).build()).useCancellable { response ->
                            if (response.isSuccessful) response.body?.bytes() else null
                        }
                    }
                } else null
            } else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }

        if ((bytes == null || bytes.isEmpty()) && !accountTokenProvider().isNullOrBlank()) {
            bytes = try {
                styleThumbGate.withPermit {
                    styleThumbs[key]?.let { return it }
                    val url = endpoint.newBuilder().apply {
                        if (style.builtin) {
                            addQueryParameter("action", "style_sample")
                            addQueryParameter("id", style.id)
                            addQueryParameter("slide", "cover")
                            addQueryParameter("width", "480")
                        } else {
                            addQueryParameter("action", "style_page")
                            addQueryParameter("id", style.id)
                            addQueryParameter("page", "1")
                            addQueryParameter("width", "480")
                        }
                    }.build()
                    send(authorized().url(url).build()) { it.body?.bytes() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
        }

        if (bytes != null && bytes.isNotEmpty() && (style.builtin || styleThumbnailCacheKey(style) == key)) {
            styleThumbs[key] = bytes
        }
        return bytes
    }

    private suspend fun getAction(action: String): JsonObject =
        readObject(authorized().url(endpoint.newBuilder().addQueryParameter("action", action).build()).build())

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

    suspend fun preview(id: String, slideId: String, revision: Int): ByteArray {
        val url = query(id, "thumbnail").addQueryParameter("slide", slideId)
            .addQueryParameter("revision", revision.toString()).build()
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

    suspend fun save(id: String, baseRevision: Int, ops: JsonArray): SlidesSaveResult {
        val result = post(buildJsonObject {
            put("action", "save"); put("id", id); put("base_revision", baseRevision); put("ops", ops)
        })
        return SlidesSaveResult(revision(result), result["deck"] as? JsonObject)
    }

    /** 把指定版本另存为最新版本。 */
    suspend fun restore(id: String, revision: Int): Int = revision(post(buildJsonObject {
        put("action", "restore"); put("id", id); put("revision", revision)
    }))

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

    private suspend fun post(body: JsonObject): JsonObject {
        val request = authorized().url(endpoint)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return readObject(request)
    }

    private fun revision(result: JsonObject): Int = result["revision"]?.jsonPrimitive?.intOrNull
        ?: throw SlidesHttpException(200, "服务器没有返回版本号")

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
