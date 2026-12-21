package com.tamimarafat.ferngeist.acp.bridge.connection.transport

import com.agentclientprotocol.rpc.JsonRpcRequest
import com.agentclientprotocol.rpc.TransportFrame
import com.tamimarafat.ferngeist.acp.bridge.connection.ScriptedTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundProbeTransportTest {
    @Test
    fun `gateway success and direct agent method errors keep the socket usable`() =
        runTest {
            val responses =
                listOf(
                    """{"jsonrpc":"2.0","id":${'$'}ID,"result":{}}""",
                    """{"jsonrpc":"2.0","id":${'$'}ID,"error":{"code":-32601,"message":"Unknown method"}}""",
                )
            for (response in responses) {
                val wire = ScriptedTransport(mapOf("_ferngeist/ping" to listOf(response)))
                val transport = ForegroundProbeTransport(wire, this) { error("healthy peer timed out") }
                transport.onFrame { error("probe response reached the SDK") }
                transport.probe()
                advanceUntilIdle()
                transport.probe()
                advanceUntilIdle()
                assertEquals(listOf("_ferngeist/ping", "_ferngeist/ping"), wire.sentMethods)
            }
        }

    @Test
    fun `repeated foreground signals share the original two second deadline`() =
        runTest {
            val wire = ScriptedTransport(emptyMap())
            val recoveries = mutableListOf<Long>()
            val transport = ForegroundProbeTransport(wire, this) { recoveries += testScheduler.currentTime }
            transport.probe()
            advanceTimeBy(1_500)
            transport.probe()
            advanceUntilIdle()
            assertEquals(listOf(2_000L), recoveries)
            assertEquals(1, wire.sentMessages.size)
        }

    @Test
    fun `replay reaches the SDK once and its late ping reply cannot rescue the next probe`() =
        runTest {
            val wire = ScriptedTransport(emptyMap())
            val received = mutableListOf<TransportFrame>()
            var recoveries = 0
            val transport = ForegroundProbeTransport(wire, this) { recoveries++ }
            transport.onFrame { received += it }
            transport.probe()
            val first = wire.sentMessages.single() as JsonRpcRequest
            wire.receive("""{"jsonrpc":"2.0","method":"session/update","params":{}}""")
            advanceUntilIdle()
            assertEquals(0, recoveries)
            transport.probe()
            wire.receive("""{"jsonrpc":"2.0","id":"${first.id}","result":{}}""")
            advanceUntilIdle()
            assertEquals(1, received.size)
            assertEquals(1, recoveries)
        }

    @Test
    fun `retiring a silent connection cancels its recovery`() =
        runTest {
            val wire = ScriptedTransport(emptyMap())
            val transport = ForegroundProbeTransport(wire, this) { error("retired socket timed out") }
            transport.probe()
            transport.retire()
            advanceUntilIdle()
            assertEquals(1, wire.sentMessages.size)
        }
}
