package com.molagpt.app.core.network

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** 仅排序系统 DNS 返回的官方地址。所有客户端仍按原域名进行 TLS 和鉴权。 */
internal object MolaDns : Dns {
    const val HOST = "chatgpt.wljay.cn"
    private val uri = URI("https://$HOST/")
    @Volatile var connectivity: ConnectivityManager? = null
    private data class Choice(val network: Long, val address: InetAddress?, val expires: Long)
    private var cached: Choice? = null
    private val penalties = mutableMapOf<Pair<Long, InetAddress>, Long>()
    private val lock = Any()

    fun directNetwork(): Long? {
        val manager = connectivity ?: return null
        val active = manager.activeNetwork ?: return null
        val caps = manager.getNetworkCapabilities(active) ?: return null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
            ProxySelector.getDefault()?.select(uri)?.any { it.type() != Proxy.Type.DIRECT } == true) return null
        return active.networkHandle
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (hostname != HOST || addresses.size < 2) return addresses
        val id = directNetwork() ?: return addresses
        synchronized(lock) {
            val now = System.nanoTime()
            penalties.entries.removeAll { it.value <= now }
            val (available, delayed) = addresses.partition { (id to it) !in penalties }
            if (available.isEmpty()) return addresses
            val hit = cached?.takeIf { it.network == id && it.expires > now &&
                (it.address == null || it.address in available) }
            val best = if (hit != null) hit.address else {
                val selected = if (available.size == 1) available.first() else race(available.take(4))
                val ttl = if (selected == null) 5L else 300L
                cached = Choice(id, selected, now + TimeUnit.SECONDS.toNanos(ttl))
                selected
            }
            return if (best == null) available + delayed else listOf(best) + available.filterNot { it == best } + delayed
        }
    }

    private fun race(addresses: List<InetAddress>): InetAddress? {
        val sockets = addresses.map { Socket(Proxy.NO_PROXY) }
        val winner = AtomicReference<InetAddress>()
        val remaining = AtomicInteger(sockets.size)
        val done = CountDownLatch(1)
        try {
            sockets.forEachIndexed { index, socket ->
                thread(name = "Mola TCP", isDaemon = true) {
                    try {
                        val address = addresses[index]
                        socket.connect(InetSocketAddress(address, 443), 1200)
                        if (winner.compareAndSet(null, address)) done.countDown()
                    } catch (_: IOException) {
                        // 其他地址已胜出时，关闭 socket 也会中断 connect。
                    } finally {
                        if (remaining.decrementAndGet() == 0) done.countDown()
                    }
                }
            }
            done.await(1200, TimeUnit.MILLISECONDS)
            return winner.get()
        } finally {
            sockets.forEach { it.close() }
        }
    }

    fun failed(id: Long?, address: InetAddress?) {
        if (id == null || address == null || id != directNetwork()) return
        synchronized(lock) {
            penalties[id to address] = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
            if (cached?.address == address) cached = null
        }
    }

    // HTTP 只对实际直连地址的建连或传输失败降权，不处理业务状态码和主动取消。
    val events = EventListener.Factory { call ->
        if (call.request().url.host != HOST) EventListener.NONE else object : EventListener() {
            private val network = directNetwork()
            private var peer: InetAddress? = null

            override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy,
                protocol: okhttp3.Protocol?, ioe: IOException) {
                if (!call.isCanceled() && proxy.type() == Proxy.Type.DIRECT) failed(network, inetSocketAddress.address)
            }

            override fun connectionAcquired(call: Call, connection: Connection) {
                val route = connection.route()
                peer = route.socketAddress.address.takeIf { route.proxy.type() == Proxy.Type.DIRECT && route.address.url.host == HOST }
            }

            override fun responseFailed(call: Call, ioe: IOException) {
                if (!call.isCanceled() && ioe !is java.net.SocketTimeoutException) failed(network, peer)
            }
        }
    }
}

/** 公开信息和图片下载不继承账号、Cookie 或认证拦截器。调用方使用 IO 调度器。 */
object MolaPublicHttp {
    private val client = OkHttpClient.Builder().dns(MolaDns).eventListenerFactory(MolaDns.events).build()

    fun get(url: String, timeoutSeconds: Long = 8, clientMarker: Boolean = false): String {
        val request = Request.Builder().url(url).header("User-Agent", UserAgentProvider.FIXED_UA)
        if (clientMarker) request.header("X-MolaGPT-Client", UserAgentProvider.CLIENT_MARKER)
        return client.newBuilder().connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS).build().newCall(request.build()).execute().use {
                if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                it.body!!.string().trimStart(Char(0xFEFF))
            }
    }

    fun image(url: String): ByteArray = client.newBuilder().connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS).build().newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body!!.bytes()
        }
}
