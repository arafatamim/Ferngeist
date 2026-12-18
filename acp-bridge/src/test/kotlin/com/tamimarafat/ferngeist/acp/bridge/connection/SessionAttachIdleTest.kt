package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.JsonRpcRequest
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The attach deadline measures silence, not total time. Both tests run on the wall clock
 * (`runBlocking`, not `runTest`): the deadline is real time by design, so virtual time
 * cannot stand in for it.
 */
class SessionAttachIdleTest {
    private fun registry(gateway: SessionGateway) = gatewayField(gateway, "sessionRegistry") as AcpSessionRegistry

    @Test
    fun `a load with nothing arriving fails after 10s and clears the session`() =
        runBlocking {
            val gateway = newGateway()
            val bridge = SessionBridge("s1", null).also { registry(gateway).storeBridge("s1", it) }
            // No script for session/load: the agent never answers and replays nothing.
            val silent = clientOver(countedBy(gateway, ScriptedTransport(emptyMap())))
            installSdkClient(gateway, silent.also { it.protocol.start() })

            val started = TimeSource.Monotonic.markNow()
            val result = runCatching { gateway.attachSession(SessionAttachRpc.LOAD, "s1", "/w") }

            assertTrue(result.exceptionOrNull() is AcpAttachStalledException)
            val waited = started.elapsedNow()
            assertTrue("the load fails once 10s pass in silence, after $waited", waited in 10.seconds..<20.seconds)
            assertNull("a stalled load must not stay registered and HYDRATING", registry(gateway).getBridge("s1"))
            assertEquals(SessionLoadState.FAILED, bridge.snapshot.value.loadState)
        }

    @Test
    fun `a load keeps going past 10s for as long as frames keep arriving`() =
        runBlocking {
            val gateway = newGateway()
            val transport = ScriptedTransport(emptyMap())
            installSdkClient(gateway, clientOver(countedBy(gateway, transport)).also { it.protocol.start() })

            val started = TimeSource.Monotonic.markNow()
            val attach = async { gateway.attachSession(SessionAttachRpc.LOAD, "s1", "/w") }
            // A long replay over a slow link: a frame every 6s, 12s in all, no gap reaching 10s.
            repeat(2) { i ->
                delay(6.seconds)
                transport.receive(
                    """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1",""" +
                        """"update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"$i "}}}}""",
                )
            }
            val load =
                transport.sentMessages
                    .filterIsInstance<JsonRpcRequest>()
                    .single { it.method.name == "session/load" }
            transport.receive("""{"jsonrpc":"2.0","id":${ACPJson.encodeToJsonElement(load.id)},"result":{}}""")

            val bridge = attach.await() as SessionBridge
            assertEquals(SessionLoadState.READY, bridge.snapshot.value.loadState)
            assertTrue("the load outlived one idle window", started.elapsedNow() > 10.seconds)
        }
}
