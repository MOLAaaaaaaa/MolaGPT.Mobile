package com.molagpt.app.core.network

import com.molagpt.app.core.network.dto.LoginRequest
import com.molagpt.app.core.network.dto.LoginResponse
import com.molagpt.app.core.network.dto.OAuthExchangeRequest
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException

/** 鉴权相关低层调用（Ktor）。编排（存 token、UA hash 校验）在 feature:auth 的 MolaGptAuthService。 */
class AuthApi(private val http: MolaHttp) {

    suspend fun accountSecurityLink(jwt: String): String = withTimeoutOrNull(20_000L) {
        val response = http.accountClient.post(MolaEndpoints.absolute("api/auth/risk_appeal.php")) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer $jwt")
            setBody(buildJsonObject { put("operation", kotlinx.serialization.json.JsonPrimitive("handoff")) })
        }
        if (response.status.value == 401) throw MolaAuthExpiredException()
        if (!response.status.isSuccess()) {
            throw MolaApiException(response.status.value, "暂时无法打开账户安全，请稍后重试。")
        }
        val path = http.json.parseToJsonElement(response.bodyAsText()).jsonObject["path"]?.jsonPrimitive?.contentOrNull
        val prefix = "/v2/api/auth/risk_appeal.php?handoff="
        if (path == null || !path.startsWith(prefix)) throw MolaApiException(null, "账户安全入口无效。")
        "https://chatgpt.wljay.cn" + path
    } ?: throw MolaApiException(null, "打开账户安全超时，请重试。")

    /**
     * Web API 密钥页的一次性登录交接。密钥管理要求完整登录会话，票据由服务端换取；
     * 后端未部署该端点时调用方回退到裸页面 URL（网页自行引导登录），不视为错误。
     */
    suspend fun apiKeysLink(jwt: String): String = withTimeoutOrNull(20_000L) {
        val response = http.accountClient.post(MolaEndpoints.absolute("api/auth/api_keys.php")) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer $jwt")
            setBody(buildJsonObject { put("operation", kotlinx.serialization.json.JsonPrimitive("handoff")) })
        }
        if (response.status.value == 401) throw MolaAuthExpiredException()
        if (!response.status.isSuccess()) {
            throw MolaApiException(response.status.value, "暂时无法打开 API 密钥管理，请稍后重试。")
        }
        val path = http.json.parseToJsonElement(response.bodyAsText()).jsonObject["path"]?.jsonPrimitive?.contentOrNull
        val prefix = "/v2/api/auth/api_keys.php?handoff="
        if (path == null || !path.startsWith(prefix)) throw MolaApiException(null, "API 密钥入口无效。")
        "https://chatgpt.wljay.cn" + path
    } ?: throw MolaApiException(null, "打开 API 密钥管理超时，请重试。")

    /** 资料库页的一次性登录交接：票据两分钟内有效、只能打开这一页。 */
    suspend fun libraryLink(jwt: String): String = withTimeoutOrNull(20_000L) {
        val response = http.accountClient.post(MolaEndpoints.absolute("api/auth/library.php")) {
            contentType(ContentType.Application.Json)
            header(HttpHeaders.Authorization, "Bearer $jwt")
            setBody(buildJsonObject { put("operation", kotlinx.serialization.json.JsonPrimitive("handoff")) })
        }
        if (response.status.value == 401) throw MolaAuthExpiredException()
        if (!response.status.isSuccess()) {
            throw MolaApiException(response.status.value, "暂时无法打开资料库，请稍后重试。")
        }
        val path = http.json.parseToJsonElement(response.bodyAsText()).jsonObject["path"]?.jsonPrimitive?.contentOrNull
        val prefix = "/v2/api/auth/library.php?handoff="
        if (path == null || !path.startsWith(prefix)) throw MolaApiException(null, "资料库入口无效。")
        "https://chatgpt.wljay.cn" + path
    } ?: throw MolaApiException(null, "打开资料库超时，请重试。")

    /**
     * 给 BYOK 服务填入账户的 MolaGPT API 密钥。名为 [keyName] 的密钥服务端还能取回时直接复用，
     * 同一台设备反复填写不会越积越多；否则新建一把。账户不能使用 API 时抛出服务端给的原因。
     */
    suspend fun molaApiKey(jwt: String, keyName: String): MolaApiKeyGrant = withTimeoutOrNull(30_000L) {
        val console = apiKeysRequest(jwt, null)
        val access = console["access"] as? JsonObject
        if (access?.string("state") != "enabled") {
            throw MolaApiException(403, access?.string("reason") ?: "当前账户暂不可使用 API。")
        }
        val models = (console["models"] as? JsonArray).orEmpty().mapNotNull { item ->
            val model = item as? JsonObject ?: return@mapNotNull null
            val id = model.string("id") ?: return@mapNotNull null
            MolaApiModel(
                id = id,
                name = model.string("name") ?: id,
                contextWindow = (model["context_window"] as? JsonPrimitive)?.intOrNull,
                vision = (model["vision"] as? JsonPrimitive)?.booleanOrNull == true,
                reasoning = (model["reasoning"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
        val own = (console["keys"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .firstOrNull { it.string("name") == keyName && it.string("status") in setOf("active", "suspended") }
        if (own != null && (own["can_reveal"] as? JsonPrimitive)?.booleanOrNull == true) {
            try {
                val revealed = apiKeysRequest(jwt, buildJsonObject {
                    put("operation", JsonPrimitive("reveal"))
                    put("key_id", JsonPrimitive(own.string("id")))
                })
                revealed.string("secret")?.let { return@withTimeoutOrNull MolaApiKeyGrant(it, keyName, created = false, models) }
            } catch (_: MolaApiException) {
                // 原密钥已不能用（例如改过密码），下面新建一把。
            }
        }
        val name = if (own != null) "$keyName ${java.text.SimpleDateFormat("MMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date())}" else keyName
        val created = apiKeysRequest(jwt, buildJsonObject {
            put("operation", JsonPrimitive("create"))
            put("name", JsonPrimitive(name))
        })
        val secret = created.string("secret") ?: throw MolaApiException(null, "服务器没有返回密钥，请稍后重试。")
        MolaApiKeyGrant(secret, name, created = true, models)
    } ?: throw MolaApiException(null, "获取 MolaGPT API 密钥超时，请重试。")

    /** 无请求体时 GET，有则 POST；失败时用服务端自己的提示。 */
    private suspend fun apiKeysRequest(jwt: String, body: JsonObject?): JsonObject {
        val url = MolaEndpoints.absolute("api/auth/api_keys.php")
        val response = if (body == null) {
            http.accountClient.get(url) { header(HttpHeaders.Authorization, "Bearer $jwt") }
        } else {
            http.accountClient.post(url) {
                contentType(ContentType.Application.Json)
                header(HttpHeaders.Authorization, "Bearer $jwt")
                setBody(body)
            }
        }
        if (response.status.value == 401) throw MolaAuthExpiredException()
        val json = runCatching { http.json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
        if (response.status.isSuccess() && json != null) return json
        throw MolaApiException(response.status.value, json?.string("message") ?: "暂时无法获取 MolaGPT API 密钥，请稍后重试。")
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    suspend fun logout(jwt: String): Boolean {
        val resp = http.accountClient.post(MolaEndpoints.absolute(MolaEndpoints.LOGOUT)) {
            header(HttpHeaders.Authorization, "Bearer $jwt")
        }
        if (!resp.status.isSuccess()) return false
        return runCatching {
            http.json.parseToJsonElement(resp.bodyAsText()).jsonObject["success"]?.jsonPrimitive?.booleanOrNull == true
        }.getOrDefault(false)
    }

    /** 用户名 + sha256(密码) 登录。 */
    suspend fun login(username: String, passwordSha256: String): LoginResponse = withTimeoutOrNull(20_000L) {
        val resp = http.accountClient.post(MolaEndpoints.absolute(MolaEndpoints.LOGIN)) {
            contentType(ContentType.Application.Json)
            header("Origin", "https://chatgpt.wljay.cn")
            header("Referer", "https://chatgpt.wljay.cn/v2/")
            header("X-MolaGPT-Client", UserAgentProvider.CLIENT_MARKER)
            setBody(LoginRequest(username, passwordSha256))
        }
        if (!resp.status.isSuccess()) {
            // 登录限频（429）、账号服务不可用（503）都带 message，只显示那一句
            val body = resp.bodyAsText()
            if (resp.status.value == 403) {
                val limited = runCatching { http.json.decodeFromString<LoginResponse>(body) }.getOrNull()
                if (limited?.appealOnly == true) return@withTimeoutOrNull limited
            }
            return@withTimeoutOrNull LoginResponse(
                success = false,
                message = molaServerErrorMessage(resp.status.value, body)
                    ?: "HTTP ${resp.status.value}: ${body.take(200)}",
            )
        }
        try { resp.body<LoginResponse>() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { LoginResponse(success = false, message = "登录响应解析失败") }
    } ?: LoginResponse(success = false, message = "登录超时，请重试")

    /** 拉账号状态。返回原始 JsonObject（含 user.logged_in / usage / limits / model_status）。401 抛 [MolaAuthExpiredException]。 */
    suspend fun status(jwt: String? = null): JsonObject? = withTimeoutOrNull(20_000L) {
        val resp = http.accountClient.get(MolaEndpoints.absolute(MolaEndpoints.STATUS)) {
            jwt?.takeIf { it.isNotBlank() }?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
        if (resp.status.value == 401) throw MolaAuthExpiredException()
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            throw MolaApiException(
                resp.status.value,
                molaServerErrorMessage(resp.status.value, body)
                    ?: "读取账号状态失败：HTTP ${resp.status.value}",
            )
        }
        runCatching { http.json.parseToJsonElement(body).jsonObject }
            .getOrElse { throw MolaApiException(null, "账号状态响应解析失败") }
    } ?: throw MolaApiException(null, "读取账号状态超时，请重试")

    /** 便捷判定：当前 JWT 是否仍登录。 */
    suspend fun isLoggedIn(jwt: String): Boolean = runCatching {
        status(jwt)?.get("user")?.jsonObject?.get("logged_in")?.jsonPrimitive?.content == "true"
    }.getOrDefault(false)

    /** 用 OAuth 一次性 code 兑换会话 JWT（oauth_exchange.php）。返回 {success, token, userInfo:{username}}。 */
    suspend fun oauthExchange(code: String, verifier: String): LoginResponse = withTimeoutOrNull(20_000L) {
        val resp = http.accountClient.post(MolaEndpoints.absolute(MolaEndpoints.OAUTH_EXCHANGE)) {
            contentType(ContentType.Application.Json)
            header("Origin", "https://chatgpt.wljay.cn")
            header("X-MolaGPT-Client", UserAgentProvider.CLIENT_MARKER)
            setBody(OAuthExchangeRequest(code, verifier))
        }
        if (!resp.status.isSuccess()) {
            val body = resp.bodyAsText()
            if (resp.status.value == 403) {
                val limited = runCatching { http.json.decodeFromString<LoginResponse>(body) }.getOrNull()
                if (limited?.appealOnly == true) return@withTimeoutOrNull limited
            }
            return@withTimeoutOrNull LoginResponse(
                success = false,
                message = molaServerErrorMessage(resp.status.value, body)
                    ?: "HTTP ${resp.status.value}: ${body.take(200)}",
            )
        }
        try { resp.body<LoginResponse>() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { LoginResponse(success = false, message = "OAuth 兑换响应解析失败") }
    } ?: LoginResponse(success = false, message = "登录超时，请重新发起")
    /** 取得一次性支持页面入口；访问令牌始终留在 Authorization 请求头。 */
    suspend fun membershipPortal(jwt: String, productKey: String? = null): String = withTimeoutOrNull(20_000L) {
        val response = http.accountClient.post(MolaEndpoints.absolute(MolaEndpoints.MEMBERSHIP_PORTAL)) {
            header(HttpHeaders.Authorization, "Bearer $jwt")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {})
        }
        val text = response.bodyAsText()
        if (response.status.value == 401) throw MolaAuthExpiredException(
            molaServerErrorMessage(response.status.value, text) ?: "登录状态已失效，请重新登录",
        )
        if (!response.status.isSuccess()) throw MolaApiException(
            response.status.value,
            molaServerErrorMessage(response.status.value, text)
                ?: "打开支持页面失败：HTTP ${response.status.value}",
        )
        val body = http.json.parseToJsonElement(text).jsonObject
        if (body["success"]?.jsonPrimitive?.booleanOrNull != true)
            throw MolaApiException(null, molaServerErrorMessage(response.status.value, text) ?: "暂时无法打开支持页面")
        val raw = body["url"]?.jsonPrimitive?.contentOrNull
            ?: throw MolaApiException(null, "支持入口响应无效")
        val url = MolaEndpoints.absolute(raw).toHttpUrl()
        if (url.encodedPath != "/v2/membership" || url.query != null ||
            url.fragment?.startsWith("ticket=") != true || url.fragment!!.length <= 7)
            throw MolaApiException(null, "支持入口响应无效")
        if (productKey == null) url.toString()
        else url.newBuilder().addQueryParameter("product_key", productKey).build().toString()
    } ?: throw MolaApiException(null, "打开支持页面超时，请重试")

}

/** 填入 BYOK 服务的 MolaGPT API 密钥，以及账户可调用的模型。 */
data class MolaApiKeyGrant(
    val secret: String,
    val keyName: String,
    val created: Boolean,
    val models: List<MolaApiModel>,
)

/** 账户 API 模型目录（api_keys.php）里的一项。 */
data class MolaApiModel(
    val id: String,
    val name: String,
    val contextWindow: Int?,
    val vision: Boolean,
    val reasoning: Boolean,
)
