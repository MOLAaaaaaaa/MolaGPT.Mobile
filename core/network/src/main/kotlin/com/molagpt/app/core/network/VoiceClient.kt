package com.molagpt.app.core.network

import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.UUID
import java.util.concurrent.TimeUnit

const val VOICE_MAX_MS = 120_000
const val VOICE_BYTES_PER_MS = 32
const val VOICE_PACKET_MS = 100
private const val DOUBAO_URL = "wss://openspeech.bytedance.com/api/v3/speech-to-text/realtime"
private const val RELAY_URL = "wss://chatgpt.wljay.cn/v2/voice/stream"

// 避免 data class 的 toString 展开凭据。
sealed class VoiceAccess {
    // 官方通道依次完成签票、移动端 WSS 握手和豆包建会，不能共用直连的时间预算。
    val startupMs: Long get() = if (this is Official) 12_000L else 5_000L
    val bufferPackets: Int get() = (startupMs / VOICE_PACKET_MS).toInt() + 1
    class Custom(val apiKey: String) : VoiceAccess()
    class Official internal constructor() : VoiceAccess() {
        internal val channel = OfficialChannel()
        val retryable get() = channel.retryable
        internal var preparing: Job? = null
        internal val lock = Mutex()
        val state: kotlinx.coroutines.flow.StateFlow<VoiceConnection> get() = channel.state

        fun backlog() = channel.disconnect("audio_backlog")

        fun discard() {
            channel.disconnect("released")
            preparing?.cancel()
        }
    }
}

enum class VoiceConnection { CONNECTING, READY, CLOSED }

// OkHttp 4 的 WebSocket 不回调 EventListener。记录当前握手实际使用的 TCP 连接。
internal class VoicePeer(private val delegate: javax.net.SocketFactory) : javax.net.SocketFactory() {
    private val network = MolaDns.directNetwork()
    @Volatile private var socket: java.net.Socket? = null

    fun failed() = MolaDns.failed(network, socket?.inetAddress)
    override fun createSocket() = delegate.createSocket().also { socket = it }
    override fun createSocket(host: String, port: Int) = delegate.createSocket(host, port)
    override fun createSocket(host: java.net.InetAddress, port: Int) = delegate.createSocket(host, port)
    override fun createSocket(host: String, port: Int, local: java.net.InetAddress, localPort: Int) =
        delegate.createSocket(host, port, local, localPort)
    override fun createSocket(host: java.net.InetAddress, port: Int, local: java.net.InetAddress, localPort: Int) =
        delegate.createSocket(host, port, local, localPort)
}

internal class OfficialChannel : WebSocketListener() {
    var log: (String) -> Unit = {}
    var peer: VoicePeer? = null
    @Volatile var retryable = false
    override fun onOpen(webSocket: WebSocket, response: Response) = log("open")

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = disconnect("protocol_error")
    val state = MutableStateFlow(VoiceConnection.CONNECTING)
    val connected = CompletableDeferred<WebSocket>()
    @Volatile var socket: WebSocket? = null
    @Volatile var active: VoiceListener? = null

    override fun onMessage(webSocket: WebSocket, text: String) {
        val packet = try { voicePacket(text) } catch (_: Exception) {
            disconnect("protocol_error")
            return
        }
        val type = packet.field("type")
        val round = packet.field("round")
        if (type == "error" && round == null) {
            disconnect(packet.field("code") ?: "protocol_error")
            return
        }
        if (type == "standby") {
            log("standby")
            if (state.compareAndSet(VoiceConnection.CONNECTING, VoiceConnection.READY)) connected.complete(webSocket)
            return
        }
        if (state.value == VoiceConnection.CONNECTING || round == null) {
            disconnect("protocol_error")
            return
        }
        val listener = active ?: return
        if (round == listener.round) listener.receive(packet)
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (response == null && state.value != VoiceConnection.CLOSED && t is java.io.IOException) peer?.failed()
        log("failure type=${t.javaClass.simpleName} http=${response?.code}")
        disconnect(when (response?.code) {
            401 -> "auth_expired"
            403 -> "not_eligible"
            429 -> "rate_limited"
            else -> "network_error"
        })
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
        disconnect(if (code == 1000) "idle" else "network_error")

    @Synchronized fun disconnect(code: String) {
        if (state.value == VoiceConnection.CLOSED) return
        if (code == "connect_timeout" && state.value == VoiceConnection.CONNECTING) peer?.failed()
        retryable = code in setOf("network_error", "connect_timeout", "finalize_timeout", "audio_backlog")
        log("closed reason=" + if (retryable || code in setOf("idle", "protocol_error", "released")) code else "rejected")
        state.value = VoiceConnection.CLOSED
        connected.completeExceptionally(VoiceException(code))
        active?.fail(code)
        socket?.cancel()
    }
}

internal class VoiceTicket(val sessionId: String, val ticket: String, val maxMs: Int)

private suspend fun issueVoiceTicket(http: MolaHttp, token: String): VoiceTicket {
    val response = http.accountClient.post(MolaEndpoints.absolute("api/auth/voice_session.php")) {
        header(HttpHeaders.Authorization, "Bearer $token")
    }
    if (response.status.value == 401) throw VoiceException("auth_expired")
    if (response.status.value == 404) throw VoiceException("disabled")
    val json = voicePacket(response.bodyAsText())
    if (!response.status.isSuccess()) throw VoiceException(json.field("code") ?: "busy")
    val max = (json["max_record_ms"] as? JsonPrimitive)?.intOrNull
    if (max == null || max <= 0 || json.field("url") != RELAY_URL) throw VoiceException("protocol_error")
    return VoiceTicket(
        json.field("session_id") ?: throw VoiceException("protocol_error"),
        json.field("ticket") ?: throw VoiceException("protocol_error"),
        max.coerceAtMost(VOICE_MAX_MS),
    )
}

/** 只在签票请求上使用账户拦截器。两种 WSS 均不继承 Cookie、续期、重定向或日志。 */
class VoiceClient internal constructor(
    private val ticketFor: suspend (String) -> VoiceTicket,
    private val sockets: WebSocket.Factory,
) {
    private var report: (String) -> Unit = {}

    constructor(http: MolaHttp, log: (String) -> Unit = {}) : this(
        { issueVoiceTicket(http, it) },
        OkHttpClient.Builder()
            .dns(MolaDns)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build(),
    ) {
        report = log
    }

    private fun relayRequest(ticket: VoiceTicket) = Request.Builder().url(RELAY_URL)
        .header("User-Agent", UserAgentProvider.FIXED_UA)
        .header("Authorization", "Bearer " + ticket.ticket)

    fun prepareOfficial(scope: CoroutineScope, token: String): VoiceAccess.Official {
        val access = VoiceAccess.Official()
        val channel = access.channel
        val started = System.nanoTime()
        channel.log = { stage -> report("$stage elapsedMs=${(System.nanoTime() - started) / 1_000_000}") }
        access.preparing = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                withTimeoutOrNull(access.startupMs) {
                    channel.log("request")
                    val ticket = ticketFor(token)
                    channel.log("ticket")
                    val request = relayRequest(ticket).header("X-Voice-Standby", "2").build()
                    val factory = if (sockets is OkHttpClient && MolaDns.directNetwork() != null) {
                        val peer = VoicePeer(sockets.socketFactory)
                        channel.peer = peer
                        sockets.newBuilder().socketFactory(peer).build()
                    } else sockets
                    channel.socket = factory.newWebSocket(request, channel)
                    if (channel.state.value == VoiceConnection.CLOSED) channel.socket?.cancel()
                    channel.connected.await()
                } ?: channel.disconnect("connect_timeout")
            } catch (e: CancellationException) {
                channel.disconnect("network_error")
                throw e
            } catch (e: Exception) {
                channel.disconnect((e as? VoiceException)?.code ?: "network_error")
            }
        }
        return access
    }

    suspend fun verify(apiKey: String) {
        runSession(VoiceAccess.Custom(apiKey), null, {}, {})
    }

    suspend fun transcribe(
        access: VoiceAccess,
        frames: ReceiveChannel<ByteArray>,
        onReady: (Int) -> Unit,
        onPartial: (String) -> Unit,
    ): String = if (access is VoiceAccess.Official) {
        access.lock.withLock { runSession(access, frames, onReady, onPartial) }
    } else runSession(access, frames, onReady, onPartial)

    private suspend fun runSession(
        access: VoiceAccess,
        frames: ReceiveChannel<ByteArray>?,
        onReady: (Int) -> Unit,
        onPartial: (String) -> Unit,
    ): String {
        var socket: WebSocket? = null
        val started = System.nanoTime()
        fun stage(name: String) = report("$name elapsedMs=${(System.nanoTime() - started) / 1_000_000}")
        var normal = false
        try {
            val listener = withTimeoutOrNull(access.startupMs) {
                val listener = when (access) {
                    is VoiceAccess.Official -> {
                        val channel = access.channel
                        val ws = channel.connected.await()
                        val round = UUID.randomUUID().toString()
                        val handler = VoiceListener(round, false, onPartial)
                        stage("start")
                        channel.active = handler
                        socket = ws
                        if (channel.state.value != VoiceConnection.READY ||
                            !ws.send("""{"type":"start","round":"$round"}""")) throw VoiceException("network_error")
                        handler
                    }
                    is VoiceAccess.Custom -> {
                        if (access.apiKey.isBlank() || access.apiKey.any { it.code !in 33..126 }) {
                            throw VoiceException("invalid_key")
                        }
                        val request = Request.Builder().url(DOUBAO_URL).header("X-Api-Key", access.apiKey).build()
                        val handler = VoiceListener(null, frames == null, onPartial)
                        socket = sockets.newWebSocket(request, handler)
                        handler
                    }
                }
                listener.ready.await()
                listener
            } ?: throw VoiceException("connect_timeout")

            val ws = checkNotNull(socket)
            val maxMs = listener.maxMs
            stage("ready")
            onReady(maxMs)
            var sent = 0
            if (frames != null) {
                while (true) {
                    val frame = select<ByteArray?> {
                        listener.final.onAwait { throw VoiceException("protocol_error") }
                        frames.onReceiveCatching { result ->
                            result.exceptionOrNull()?.let { throw it }
                            result.getOrNull()
                        }
                    } ?: break
                    val count = minOf(frame.size, maxMs * VOICE_BYTES_PER_MS - sent)
                    if (count <= 0) continue // 限额可能在建连前的采集缓冲中已到达。
                    val pcm = frame.toByteString(0, count)
                    if (ws.queueSize() > 90_000) throw VoiceException("network_error")
                    val accepted = if (listener.round != null) ws.send(pcm)
                    else ws.send("""{"type":"input_audio_buffer.append","event_id":"${listener.eventId()}","audio":"${pcm.base64()}"}""")
                    if (!accepted) throw VoiceException("network_error")
                    sent += count
                    // 官方中继允许 2 秒突发，先发 1 秒，给网络抖动留余量。随后按两倍速追赶。
                    if ((listener.round == null || sent >= 1000 * VOICE_BYTES_PER_MS) &&
                        count == VOICE_PACKET_MS * VOICE_BYTES_PER_MS) delay(VOICE_PACKET_MS / 2L)
                }
            }
            stage("finish")
            listener.finishing = true
            val finish = if (listener.round != null) """{"type":"finish"}"""
                else """{"type":"session.close","event_id":"${listener.eventId()}"}"""
            if (!ws.send(finish)) throw VoiceException("network_error")
            val text = withTimeoutOrNull(8_000L) { listener.final.await() }
                ?: throw VoiceException("finalize_timeout")
            stage("final")
            normal = true
            if (frames != null && text.isBlank()) throw VoiceException("no_speech")
            return text.trim()
        } catch (e: VoiceException) {
            if (e.code == "no_speech" && access is VoiceAccess.Official) normal = true
            if (access is VoiceAccess.Official && e.code in setOf(
                    "network_error", "connect_timeout", "finalize_timeout", "protocol_error", "audio_backlog"
                )) access.channel.disconnect(e.code)
            throw e
        } finally {
            if (access is VoiceAccess.Official) {
                access.channel.active = null
                if (!normal && socket != null && access.state.value == VoiceConnection.READY) {
                    // 已积压的音频不能在取消后继续上送。
                    val ws = checkNotNull(socket)
                    if (ws.queueSize() > 0 || !ws.send("""{"type":"cancel"}""")) access.discard()
                }
            } else if (normal) socket?.close(1000, null) else socket?.cancel()
        }
    }
}

internal class VoiceListener(
    val round: String?,
    private val probe: Boolean,
    private val onPartial: (String) -> Unit,
) : WebSocketListener() {
    private val transcript = DoubaoTranscript()
    private val id = UUID.randomUUID().toString()
    private var sequence = 0
    val ready = CompletableDeferred<Unit>()
    val final = CompletableDeferred<String>()
    @Volatile var finishing = false
    var maxMs = VOICE_MAX_MS
        private set

    fun eventId() = "$id-${sequence++}"

    override fun onOpen(webSocket: WebSocket, response: Response) {
        if (round == null && !webSocket.send(
                """{"type":"session.create","event_id":"${eventId()}","session":{"type":"transcription","audio":{"input":{"format":{"type":"pcm","rate":16000},"transcription":{"model":"seed-asr-realtime-2.0","delay":"medium"},"turn_detection":null}}}}""",
            )
        ) fail("network_error")
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        try {
            receive(voicePacket(text))
        } catch (_: IllegalArgumentException) {
            fail("protocol_error")
        }
    }

    fun receive(packet: kotlinx.serialization.json.JsonObject) {
        if (final.isCompleted) return
        try {
            if (round != null && packet.field("type") == "ready") {
                maxMs = (packet["max_record_ms"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..VOICE_MAX_MS }
                    ?: throw VoiceException("protocol_error")
            }
            val event = if (round != null) relayEvent(packet, round) else transcript.accept(packet)
            when (event) {
                VoiceEvent.Ready -> if (!ready.complete(Unit)) fail("protocol_error")
                is VoiceEvent.Partial -> if (ready.isCompleted) onPartial(event.text) else fail("protocol_error")
                is VoiceEvent.Final -> if (finishing) final.complete(event.text) else fail("protocol_error")
                null -> Unit
            }
        } catch (e: VoiceException) {
            if (probe && finishing && e.code == "no_speech") final.complete("") else fail(e.code)
        } catch (_: IllegalArgumentException) {
            fail("protocol_error")
        }
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = fail("protocol_error")

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        fail(when (response?.code) {
            401 -> "invalid_key"
            403 -> "service_not_enabled"
            429 -> "rate_limited"
            else -> "network_error"
        })
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = fail("network_error")

    fun fail(code: String) {
        val failure = VoiceException(code)
        ready.completeExceptionally(failure)
        final.completeExceptionally(failure)
    }
}
