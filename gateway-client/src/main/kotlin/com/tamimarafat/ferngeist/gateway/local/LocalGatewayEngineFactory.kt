package com.tamimarafat.ferngeist.gateway.local

import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_HOST
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.utils.io.InternalAPI
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Interceptor
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

// Porthole allows 16 open streams per workspace. The gateway allows 7 sessions per device and
// the app keeps one turn stream, so REST stays under the 8 left.
private const val MAX_LOCAL_REQUESTS = 4
private const val MAX_IDLE_LOCAL_CONNECTIONS = 2
private const val IDLE_LOCAL_CONNECTION_SECONDS = 30L

/**
 * OkHttp, with requests to [LOCAL_GATEWAY_HOST] sent through [localSockets]. A second OkHttp
 * client carries them, so sockets to remote gateways are exactly what they were without it.
 */
internal class LocalGatewayEngineFactory(
    private val localSockets: SocketFactory,
) : HttpClientEngineFactory<OkHttpConfig> {
    override fun create(block: OkHttpConfig.() -> Unit): HttpClientEngine {
        val pool = ConnectionPool(MAX_IDLE_LOCAL_CONNECTIONS, IDLE_LOCAL_CONNECTION_SECONDS, TimeUnit.SECONDS)
        val requests = Dispatcher().apply { maxRequestsPerHost = MAX_LOCAL_REQUESTS }
        val local =
            OkHttp.create {
                block()
                config {
                    socketFactory(localSockets)
                    connectionPool(pool)
                    dispatcher(requests)
                    dns(unresolvedDns)
                    proxy(Proxy.NO_PROXY)
                    addInterceptor(loopbackHostInterceptor)
                }
            }
        return LocalGatewayEngine(OkHttp.create(block), local)
    }
}

/** The socket factory only needs the port; OkHttp insists on an address, so give it loopback. */
private val unresolvedDns = Dns { listOf(InetAddress.getByAddress(it, byteArrayOf(127, 0, 0, 1))) }

/** The gateway's admin API answers only a loopback Host, its guard against DNS rebinding. */
private val loopbackHostInterceptor =
    Interceptor { chain ->
        val request = chain.request()
        chain.proceed(request.newBuilder().header("Host", "127.0.0.1:${request.url.port}").build())
    }

@OptIn(InternalAPI::class)
private class LocalGatewayEngine(
    private val remote: HttpClientEngine,
    private val local: HttpClientEngine,
) : HttpClientEngineBase("ferngeist-gateway") {
    override val config = remote.config
    override val supportedCapabilities = remote.supportedCapabilities

    override suspend fun execute(data: HttpRequestData): HttpResponseData =
        (if (data.url.host == LOCAL_GATEWAY_HOST) local else remote).execute(data)

    override fun close() {
        super.close()
        remote.close()
        local.close()
    }
}
