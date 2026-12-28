package com.tamimarafat.ferngeist.gateway.local

import com.tamimarafat.ferngeist.gateway.GatewayRepositoryImpl
import com.tamimarafat.ferngeist.gateway.GatewayRequestException
import com.tamimarafat.ferngeist.gateway.gatewayHttpClient
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlin.concurrent.thread

private const val TIMEOUT_MS = 15_000L

/** Stands in for Porthole: a stream to any workspace port ends at [gateway]. */
class LocalGatewayTransportTest {
    private val gateway = ServerSocket(0)
    private val requests = ConcurrentLinkedQueue<String>()
    private val streamPorts = ConcurrentLinkedQueue<Int>()
    private val openStreams = AtomicInteger()
    private val mostOpenStreams = AtomicInteger()
    private val client = gatewayHttpClient(PortholeStreams())
    private var reply = listOf("HTTP/1.1 200 OK", "Content-Length: 2", "", "ok").joinToString("\r\n")

    @After
    fun tearDown() {
        client.close()
        gateway.close()
    }

    @Test
    fun `REST and WebSocket calls to this phone go through Porthole streams`() {
        serve()
        run {
            assertEquals("ok", client.get("http://porthole.invalid:5788/v1/status").bodyAsText())
            // The server is no WebSocket peer; reaching it at all is the point.
            runCatching { client.webSocketSession("ws://porthole.invalid:5788/v1/acp/rt") }
        }
        assertEquals(listOf("GET /v1/status HTTP/1.1", "GET /v1/acp/rt HTTP/1.1"), requests.toList())
        assertEquals(setOf(5788), streamPorts.toSet())
    }

    @Test
    fun `a remote gateway never touches Porthole`() {
        serve()
        run { assertEquals("ok", client.get("http://127.0.0.1:${gateway.localPort}/v1/status").bodyAsText()) }
        assertTrue(streamPorts.isEmpty())
    }

    @Test
    fun `a burst of calls stays inside Porthole's stream limit`() {
        serve(delayMs = 100)
        run { List(20) { async { client.get("http://porthole.invalid:5788/v1/files/$it") } }.awaitAll() }
        // 16 streams, less the gateway's 7 sessions per device and the turn stream.
        assertTrue("opened ${mostOpenStreams.get()} at once", mostOpenStreams.get() <= 8)
    }

    @Test
    fun `why a stream could not open reaches the caller unchanged`() {
        val lost = gatewayHttpClient(PortholeStreams(IOException("Ferngeist lost access to its workspace.")))
        val error =
            assertThrows(IOException::class.java) { run { lost.get("http://porthole.invalid:5788/v1/status") } }
        lost.close()
        assertEquals("Ferngeist lost access to its workspace.", error.message)
    }

    @Test
    fun `provisioning authenticates on the admin port and binds the credential to a proof key`() {
        val body = """{"deviceId":"d1","deviceName":"Pixel","token":"tok","expiresAt":"2027-01-01T00:00:00Z"}"""
        reply = listOf("HTTP/1.1 200 OK", "Content-Length: ${body.length}", "", "$body").joinToString("\r\n")
        val headers = ConcurrentLinkedQueue<String>()
        serve(headers = headers)
        val repository = GatewayRepositoryImpl(client, Json { ignoreUnknownKeys = true })
        val pairing = run { repository.provisionDevice("http", "porthole.invalid:5789", "admin-token", "Pixel") }

        assertEquals(listOf("POST /admin/v1/devices/provision HTTP/1.1"), requests.toList())
        assertEquals(setOf(5789), streamPorts.toSet())
        assertTrue("Authorization: Bearer admin-token" in headers)
        assertTrue("the admin API refuses any other Host", "Host: 127.0.0.1:5789" in headers)
        assertTrue(pairing.gatewayCredential.startsWith("ferngeist-gateway-auth-v1:"))
    }

    @Test
    fun `a refused provisioning reports the gateway's status code`() {
        reply = listOf("HTTP/1.1 403 Forbidden", "Content-Length: 0", "", "").joinToString("\r\n")
        serve()
        val repository = GatewayRepositoryImpl(client, Json)
        val error =
            assertThrows(GatewayRequestException::class.java) {
                run { repository.provisionDevice("http", "porthole.invalid:5789", "admin-token", "Pixel") }
            }
        assertEquals(403, error.statusCode)
    }

    private fun <T> run(block: suspend kotlinx.coroutines.CoroutineScope.() -> T): T =
        runBlocking { withTimeout(TIMEOUT_MS, block) }

    private fun serve(
        delayMs: Long = 0,
        headers: MutableCollection<String> = mutableListOf(),
    ) {
        thread(isDaemon = true) {
            while (!gateway.isClosed) {
                val socket = runCatching { gateway.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { val _ = runCatching { socket.use { answer(it, delayMs, headers) } } }
            }
        }
    }

    private fun answer(
        socket: Socket,
        delayMs: Long,
        headers: MutableCollection<String>,
    ) {
        val reader = socket.getInputStream().bufferedReader()
        while (true) {
            val head = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            requests += head.firstOrNull() ?: return
            headers += head
            val length = head.firstOrNull { it.startsWith("Content-Length: ") }?.substringAfter(": ")?.toInt() ?: 0
            repeat(length) { reader.read() }
            Thread.sleep(delayMs)
            socket.getOutputStream().write(reply.toByteArray())
        }
    }

    private inner class PortholeStreams(
        private val failure: IOException? = null,
    ) : SocketFactory() {
        override fun createSocket(): Socket =
            object : Socket() {
                private var counted = false

                override fun connect(
                    endpoint: SocketAddress,
                    timeout: Int,
                ) {
                    failure?.let { throw it }
                    streamPorts += (endpoint as InetSocketAddress).port
                    super.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), gateway.localPort), timeout)
                    counted = true
                    val open = openStreams.incrementAndGet()
                    mostOpenStreams.accumulateAndGet(open, ::maxOf)
                }

                override fun close() {
                    super.close()
                    if (counted) openStreams.decrementAndGet()
                    counted = false
                }
            }

        override fun createSocket(
            host: String?,
            port: Int,
        ) = throw UnsupportedOperationException()

        override fun createSocket(
            host: String?,
            port: Int,
            localHost: InetAddress?,
            localPort: Int,
        ) = throw UnsupportedOperationException()

        override fun createSocket(
            host: InetAddress?,
            port: Int,
        ) = throw UnsupportedOperationException()

        override fun createSocket(
            address: InetAddress?,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int,
        ) = throw UnsupportedOperationException()
    }
}
