package com.tamimarafat.ferngeist.acp.bridge.connection.wire

import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthAccount
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthState
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthStatus
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthenticateResult
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthenticationRequiredException
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.ScriptedTransport
import com.tamimarafat.ferngeist.acp.bridge.connection.clientOver
import com.tamimarafat.ferngeist.acp.bridge.connection.installSdkClient
import com.tamimarafat.ferngeist.acp.bridge.connection.newConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.registerAuthStatusUpdates
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ACP auth status on the wire: `auth/status` and `auth/status_update`, and the gate they drive. */
class WireAuthStatusTest {
    private fun reply(result: String) = listOf("""{"jsonrpc":"2.0","id":${'$'}ID,"result":$result}""")

    private fun initialize(
        statusAdvertised: Boolean,
        authMethods: String = "",
    ): List<String> {
        val capabilities = if (statusAdvertised) """{"auth":{"status":{}}}""" else "{}"
        val methods = if (authMethods.isBlank()) "" else ""","authMethods":$authMethods"""
        return reply(
            """{"protocolVersion":1,"agentInfo":{"name":"Test Agent","version":"1"},""" +
                """"agentCapabilities":$capabilities$methods}""",
        )
    }

    private fun transport(
        statusAdvertised: Boolean,
        authMethods: String = "",
        authStatus: String? = null,
        sessionNew: Boolean = false,
    ): ScriptedTransport =
        ScriptedTransport(
            buildMap {
                put("initialize", initialize(statusAdvertised, authMethods))
                if (authStatus != null) put("auth/status", reply(authStatus))
                put("authenticate", reply("{}"))
                if (sessionNew) put("session/new", reply("""{"sessionId":"new"}"""))
            },
        )

    private suspend fun connectionTo(transport: ScriptedTransport): AcpConnection {
        val connection = newConnection()
        val client = clientOver(transport)
        client.protocol.registerAuthStatusUpdates(connection::recordAuthStatusUpdate)
        client.protocol.start()
        installSdkClient(connection.sessions, client)
        connection.initialize()
        return connection
    }

    private fun awaitReal(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!done() && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
        check(done()) { "SDK wire work did not finish in time" }
    }

    private fun awaitStatus(
        connection: AcpConnection,
        predicate: (AcpAuthStatus?) -> Boolean,
    ) {
        awaitReal { predicate(connection.authStatus.value) }
    }

    @Test
    fun `advertised status is queried and a later update replaces it`() =
        runTest {
            val transport =
                transport(
                    statusAdvertised = true,
                    authStatus =
                        """{"state":"authenticated","accounts":[{"label":"Work","description":"API key",""" +
                            """"active":true,"name":"Ada","email":"ada@example.com","organization":"Acme"}]}""",
                )
            val connection = connectionTo(transport)

            awaitStatus(connection) { it?.state == AcpAuthState.AUTHENTICATED }
            assertEquals(
                AcpAuthStatus(
                    AcpAuthState.AUTHENTICATED,
                    listOf(AcpAuthAccount(label = "Work", description = "API key", active = true)),
                ),
                connection.authStatus.value,
            )
            assertEquals(1, transport.sentMethods.count { it == "auth/status" })

            transport.receive(
                """{"jsonrpc":"2.0","method":"auth/status_update","params":{"state":"unauthenticated",""" +
                    """"accounts":[{"label":"Personal"}]}}""",
            )
            awaitStatus(connection) { it?.state == AcpAuthState.UNAUTHENTICATED }
            assertEquals(
                AcpAuthStatus(AcpAuthState.UNAUTHENTICATED, listOf(AcpAuthAccount(label = "Personal"))),
                connection.authStatus.value,
            )
        }

    @Test
    fun `an agent that does not advertise status is never asked for it`() =
        runTest {
            val transport = transport(statusAdvertised = false)
            val connection = connectionTo(transport)

            assertEquals(listOf("initialize"), transport.sentMethods)
            assertNull(connection.authStatus.value)
        }

    @Test
    fun `unauthenticated status raises the auth challenge without sending session new`() =
        runTest {
            val transport =
                transport(
                    statusAdvertised = true,
                    authMethods = """[{"id":"oauth","name":"OAuth","type":"agent"}]""",
                    authStatus = """{"state":"unauthenticated"}""",
                )
            val connection = connectionTo(transport)
            awaitStatus(connection) { it?.state == AcpAuthState.UNAUTHENTICATED }

            val failure = runCatching { connection.sessions.createSession("/w") }.exceptionOrNull()

            assertTrue(failure is AcpAuthenticationRequiredException)
            val challenge = (failure as AcpAuthenticationRequiredException).challenge
            assertEquals("Test Agent", challenge.agentInfo.name)
            assertEquals(listOf("oauth"), challenge.authMethods.map { it.id })
            assertTrue("session/new must not be sent while unauthenticated", "session/new" !in transport.sentMethods)
        }

    @Test
    fun `after successful authenticate the refreshed status lets createSession proceed`() =
        runTest {
            val transport =
                transport(
                    statusAdvertised = true,
                    authMethods = """[{"id":"oauth","name":"OAuth","type":"agent"}]""",
                    authStatus = """{"state":"unauthenticated"}""",
                    sessionNew = true,
                )
            val connection = connectionTo(transport)
            awaitStatus(connection) { it?.state == AcpAuthState.UNAUTHENTICATED }

            transport.script("auth/status", reply("""{"state":"authenticated"}"""))
            val authenticated = connection.authenticate("oauth")

            assertEquals(AcpAuthenticateResult.Success, authenticated)
            assertEquals(AcpAuthState.AUTHENTICATED, connection.authStatus.value?.state)
            assertNotNull(connection.sessions.createSession("/w"))
            assertEquals(2, transport.sentMethods.count { it == "auth/status" })
            assertTrue("session/new follows the refreshed status", "session/new" in transport.sentMethods)
        }

    @Test
    fun `status does not survive disconnect`() =
        runTest {
            val transport = transport(statusAdvertised = true, authStatus = """{"state":"authenticated"}""")
            val connection = connectionTo(transport)
            awaitStatus(connection) { it?.state == AcpAuthState.AUTHENTICATED }

            connection.disconnect()

            assertNull(connection.authStatus.value)
        }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        const val POLL_MS = 5L
    }
}
