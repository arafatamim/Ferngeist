package com.tamimarafat.ferngeist.acp.bridge.catalog.turns

import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalog
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalogFixture
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.acp.bridge.hub.newHub
import com.tamimarafat.ferngeist.acp.bridge.hub.registerChat
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.launchConsentKey
import com.tamimarafat.ferngeist.gateway.turns.GatewayTurnStream
import com.tamimarafat.ferngeist.gateway.turns.GatewayTurnStreamFrame
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.writeStringUtf8
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectTurnStatusTest : ProjectCatalogFixture() {
    @Test
    fun `a local prompt promotes an older chat before the gateway sends a frame`() =
        runTest {
            var now = 100_000L
            val hub = newHub(clock = { now })
            val runtime = SessionRuntime(sessionId = "1")
            hub.registerChat(serverId = claude.id, sessionId = "1", snapshot = runtime.snapshot)
            val listing = ByteChannel(autoFlush = true)
            store().write(gateway.id, previous.copy(agents = emptyMap()))
            val (catalog, _) = streaming(MockEngine { respond(listing, HttpStatusCode.OK) }, hub)
            (1..6).forEach {
                catalog.chatCreated(claude.id, SessionSummary(id = "$it", cwd = repo, updatedAt = it.toLong()))
            }
            val refreshing = catalog.refresh()
            runCurrent()
            assertEquals(listOf("6", "5", "4", "3", "2"), catalog.homeSessions.first().map { it.summary.id })

            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runCurrent()

            val running = catalog.homeSessions.first()
            assertEquals(listOf("1", "6", "5", "4", "3"), running.map { it.summary.id })
            assertEquals(TurnStatus.WORKING, running.first().activity.status)
            val started = requireNotNull(running.first().summary.updatedAt)
            assertTrue(started > 6L)
            val project =
                catalog.state.value.projects
                    .single()
            assertEquals(started, project.updatedAt)
            assertEquals(
                TurnStatus.WORKING,
                project.chats
                    .first()
                    .activity.status,
            )

            now += 5_000L

            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            runCurrent()
            val completed = catalog.homeSessions.first()
            assertEquals(listOf("1", "6", "5", "4", "3"), completed.map { it.summary.id })
            assertEquals(TurnStatus.UNKNOWN, completed.first().activity.status)
            assertTrue(requireNotNull(completed.first().summary.updatedAt) > started)
            assertEquals(
                completed.first().summary.updatedAt,
                catalog.state.value.projects
                    .single()
                    .updatedAt,
            )
            listing.close()
            refreshing.join()
        }

    @Test
    fun `a local turn keeps its recency when it starts waiting for attention`() =
        runTest {
            var now = 100_000L
            val hub = newHub(clock = { now })
            val runtime = SessionRuntime(sessionId = "prompt")
            hub.registerChat(serverId = claude.id, sessionId = "prompt", snapshot = runtime.snapshot)
            val (catalog, _) = streaming(hub = hub)
            catalog.chatCreated(claude.id, SessionSummary(id = "prompt", cwd = repo))

            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runCurrent()
            val started =
                catalog.homeSessions
                    .first()
                    .single()
                    .summary.updatedAt
            now += 5_000L
            runtime.onEvent(AppSessionEvent.ToolPermissionRequested("call", "request", "tool", emptyList()))
            runCurrent()

            val waiting = catalog.homeSessions.first().single()
            assertEquals(TurnStatus.NEEDS_ATTENTION, waiting.activity.status)
            assertEquals(started, waiting.summary.updatedAt)
        }

    @Test
    fun `confirmed failure and cancellation advance recency while an unconfirmed end preserves it`() =
        runTest {
            var now = 100_000L
            val hub = newHub(clock = { now })
            val runtime = SessionRuntime(sessionId = "prompt")
            hub.registerChat(serverId = claude.id, sessionId = "prompt", snapshot = runtime.snapshot)
            val (catalog, _) = streaming(hub = hub)
            catalog.chatCreated(claude.id, SessionSummary(id = "prompt", cwd = repo))

            listOf(
                AppSessionEvent.TurnComplete("refusal"),
                AppSessionEvent.TurnComplete("cancelled"),
                AppSessionEvent.TurnComplete("cancelled", confirmed = false),
            ).forEach { outcome ->
                runtime.onLocalPromptStarted("go", emptyList(), emptyList())
                runCurrent()
                val started =
                    requireNotNull(
                        catalog.homeSessions
                            .first()
                            .single()
                            .summary.updatedAt,
                    )
                now += 5_000L

                runtime.onEvent(outcome, closesPrompt = true)
                runCurrent()

                val settled =
                    requireNotNull(
                        catalog.homeSessions
                            .first()
                            .single()
                            .summary.updatedAt,
                    )
                assertEquals(outcome.confirmed, settled > started)
                now += 5_000L
            }
        }

    @Test
    fun `local completion advances recency while a gateway observation keeps the badge working`() =
        runTest {
            var now = System.currentTimeMillis() - 2_000L
            val hub = newHub(clock = { now })
            val runtime = SessionRuntime(sessionId = "prompt")
            hub.registerChat(serverId = claude.id, sessionId = "prompt", snapshot = runtime.snapshot)
            val (catalog, frames) = streaming(hub = hub)
            catalog.chatCreated(claude.id, SessionSummary(id = "prompt", cwd = repo))
            val remote = gatewayTurn("claude", "prompt", "running").copy(startedAt = "2026-10-27T09:29:00Z")
            frames.send(snapshotFrame(remote))
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runCurrent()
            val started =
                requireNotNull(
                    catalog.homeSessions
                        .first()
                        .single()
                        .summary.updatedAt,
                )

            now += 1_000L
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            runCurrent()

            val row = catalog.homeSessions.first().single()
            assertTrue(requireNotNull(row.summary.updatedAt) > started)
            assertEquals(TurnStatus.WORKING, row.activity.status)
        }

    @Test
    fun `a chat's own running turn is not reported back to it as the gateway's`() =
        runTest {
            val hub = newHub()
            val runtime = SessionRuntime(sessionId = "prompt")
            hub.registerChat(serverId = claude.id, sessionId = "prompt", snapshot = runtime.snapshot)
            val (catalog, frames) = streaming(hub = hub)
            val key = chatIdFor(claude.id, "prompt")

            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runCurrent()
            assertEquals(TurnStatus.WORKING, catalog.turnStatuses.value[key]?.status)
            assertNull("only the gateway's stream speaks for the gateway", catalog.gatewayTurnStatuses.value[key])

            frames.send(snapshotFrame(gatewayTurn("claude", "prompt", "running")))
            runCurrent()
            assertEquals(TurnStatus.WORKING, catalog.gatewayTurnStatuses.value[key]?.status)
        }

    @Test
    fun `a remote running chat can appear before discovery lists it`() =
        runTest {
            discoveryConsent = MutableStateFlow(setOf(claude.binding.launchConsentKey))
            val listing = ByteChannel(autoFlush = true)
            val engine = MockEngine { respond(listing, HttpStatusCode.OK) }
            val (catalog, frames) = streaming(engine)
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "running"),
                    gatewayTurn("codex", "unconsented", "running"),
                ),
            )
            runCurrent()

            val hero = catalog.homeSessions.first().single()
            assertEquals("same", hero.summary.id)
            assertEquals(claude.id, hero.target.id)
            assertEquals(TurnStatus.WORKING, hero.activity.status)
            assertTrue(!hero.canResume)

            frames.send(changesFrame(upsert = gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            val completed = catalog.homeSessions.first().single()
            assertEquals("same", completed.summary.id)
            assertEquals(TurnStatus.FINISHED, completed.activity.status)

            listing.writeStringUtf8(timestampLine("2026-10-27T09:30:00Z"))
            listing.close()
            val listed = catalog.homeSessions.first { chats -> chats.any { it.canResume } }.single()
            assertEquals("same", listed.summary.id)
            assertEquals(repo, listed.summary.cwd)
            assertTrue(listed.canResume)
        }

    @Test
    fun `completion keeps the hero current while discovery still has the old timestamp`() =
        runTest {
            val listing = ByteChannel(autoFlush = true)
            val (catalog, frames) = streaming(MockEngine { respond(listing, HttpStatusCode.OK) })
            catalog.chatCreated(claude.id, SessionSummary(id = "older", updatedAt = 1))
            catalog.chatCreated(claude.id, SessionSummary(id = "newer", updatedAt = 2))
            val refreshing = catalog.refresh()
            frames.send(snapshotFrame(gatewayTurn("claude", "older", "running")))
            runCurrent()

            frames.send(changesFrame(upsert = gatewayTurn("claude", "older", "succeeded")))
            runCurrent()

            val hero = catalog.homeSessions.first().first()
            assertEquals("older", hero.summary.id)
            assertEquals(TurnStatus.FINISHED, hero.activity.status)

            frames.close()
            runCurrent()
            assertEquals(
                "older",
                catalog.homeSessions
                    .first()
                    .first()
                    .summary.id,
            )
            listing.close()
            refreshing.join()
        }

    @Test
    fun `late gateway activity and listings cannot revive a deleted chat after discovery confirms its removal`() =
        runTest {
            store().write(gateway.id, previous)
            val engine = MockEngine { respond(agentLine("claude", "ok", null), HttpStatusCode.OK) }
            val (catalog, frames) = streaming(engine)
            val late = gatewayTurn("claude", "old-claude", "running")
            frames.send(snapshotFrame(late))
            runCurrent()
            assertTrue(catalog.observeSessionActivity().first().any { it.summary.id == late.sessionId })

            catalog.deleteSession(claude.id, late.sessionId)
            catalog.refresh(force = true).join()
            catalog.recordListing(claude.id, emptyList())
            frames.send(changesFrame(upsert = late))
            catalog.recordListing(claude.id, listOf(SessionSummary(late.sessionId, cwd = repo)))
            runCurrent()

            assertTrue(catalog.observeSessionActivity().first().none { it.summary.id == late.sessionId })
        }

    @Test
    fun `turn status for an agent without launch consent stays hidden`() =
        runTest {
            discoveryConsent = MutableStateFlow(setOf(claude.binding.launchConsentKey))
            val (catalog, frames) = streaming()
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "running"),
                    gatewayTurn("codex", "other", "running"),
                ),
            )
            runCurrent()

            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.value)
            val codexKeyed = catalog.turnStatuses.value.keys
            assertTrue(codexKeyed.none { it.startsWith("b-codex/") })
        }

    @Test
    fun `consenting to another gateway leaves the current gateway active`() =
        runTest {
            val second = gateway.copy(id = "second", host = "second:5788")
            val secondTarget =
                codex.copy(gatewaySource = second, binding = codex.binding.copy(gatewaySourceId = second.id))
            val allowed = MutableStateFlow(listOf(claude))
            var firstSnapshotSent = false
            val stream =
                mockk<GatewayTurnStream> {
                    every { frames(any(), gateway.host, any()) } returns
                        flow {
                            if (!firstSnapshotSent) {
                                firstSnapshotSent = true
                                emit(snapshotFrame(gatewayTurn("claude", "first-chat", "running")))
                            }
                            awaitCancellation()
                        }
                    every { frames(any(), second.host, any()) } returns
                        flow {
                            emit(snapshotFrame(gatewayTurn("codex", "second-chat", "running")))
                            awaitCancellation()
                        }
                }
            val turns = TurnStatusCatalog(stream, allowed, backgroundScope, newHub())
            backgroundScope.launch { turns.stream(flowOf(listOf(gateway, second))) }
            runCurrent()
            assertEquals(setOf("b-claude/first-chat"), turns.activeChatKeys.value)

            allowed.value = listOf(claude, secondTarget)
            runCurrent()

            assertEquals(setOf("b-claude/first-chat", "b-codex/second-chat"), turns.activeChatKeys.value)
        }

    @Test
    fun `opening a chat acknowledges its finished turn but not a later one`() =
        runTest {
            val hub = newHub()
            val (catalog, frames) = streaming(hub = hub)
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "succeeded"),
                    gatewayTurn("claude", "other", "succeeded"),
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)

            hub.chatScreenOpened(claude.id, "same", "")
            runCurrent()
            assertTrue(catalog.turnStatuses.value["b-claude/same"]?.status != TurnStatus.FINISHED)
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/other"]?.status)
            hub.chatScreenClosed(claude.id, "same")
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)

            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "succeeded", changedAt = "2026-10-27T09:45:00Z"),
                    observedAt = "2026-10-27T09:45:00Z",
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)
        }

    @Test
    fun `opening a chat acknowledges its failed turn but not a later one`() =
        runTest {
            val hub = newHub()
            val (catalog, frames) = streaming(hub = hub)
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "failed")))
            runCurrent()
            assertEquals(TurnStatus.ERROR, catalog.turnStatuses.value["b-claude/same"]?.status)

            hub.chatScreenOpened(claude.id, "same", "")
            runCurrent()
            assertTrue(catalog.turnStatuses.value["b-claude/same"]?.status != TurnStatus.ERROR)
            hub.chatScreenClosed(claude.id, "same")
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "failed")))
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)

            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "failed", changedAt = "2026-10-27T09:45:00Z"),
                    observedAt = "2026-10-27T09:45:00Z",
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.ERROR, catalog.turnStatuses.value["b-claude/same"]?.status)
        }

    @Test
    fun `a finish streamed while its chat is open stays seen after closing`() =
        runTest {
            val hub = newHub()
            val (catalog, frames) = streaming(hub = hub)
            hub.chatScreenOpened(claude.id, "same", "")
            hub.chatScreenOpened(codex.id, "another pane", "")
            runCurrent()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            hub.chatScreenClosed(claude.id, "same")
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)
        }

    @Test
    fun `acknowledgement survives a dropped socket`() =
        runTest {
            var connections = 0
            val drop = Channel<Unit>(Channel.CONFLATED)
            val emitted =
                flow {
                    emit(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
                    if (connections++ == 0) {
                        drop.receive()
                        throw IOException("dropped")
                    }
                    awaitCancellation()
                }
            val hub = newHub()
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.OK) }, hub = hub, stream = streamOf(emitted))
            hub.chatScreenOpened(claude.id, "same", "")
            backgroundScope.launch { catalog.streamTurns() }
            runCurrent()
            assertEquals(
                TurnStatus.UNKNOWN,
                catalog.turnStatuses.first { it.isNotEmpty() }["b-claude/same"]?.status,
            )

            hub.chatScreenClosed(claude.id, "same")
            drop.send(Unit)
            advanceUntilIdle()
            assertEquals(
                TurnStatus.UNKNOWN,
                catalog.turnStatuses.first { it.isNotEmpty() }["b-claude/same"]?.status,
            )
        }

    @Test
    fun `a gateway restart forgets acknowledgement`() =
        runTest {
            val hub = newHub()
            val (catalog, frames) = streaming(hub = hub)
            hub.chatScreenOpened(claude.id, "same", "")
            runCurrent()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)

            hub.chatScreenClosed(claude.id, "same")
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "succeeded"),
                    gatewayStartedAt = "2026-10-27T09:15:00Z",
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)
        }

    @Test
    fun `outcomes expire at their respective deadlines without another snapshot`() =
        runTest {
            val (catalog, frames) = streaming()
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "succeeded"),
                    gatewayTurn("claude", "working", "running"),
                    gatewayTurn("claude", "failed", "failed"),
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)

            advanceTimeBy(299_999)
            runCurrent()
            assertEquals(TurnStatus.ERROR, catalog.turnStatuses.value["b-claude/failed"]?.status)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/failed"]?.status)
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)
            advanceTimeBy(299_999)
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)

            advanceTimeBy(1)
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)
            assertEquals(TurnStatus.WORKING, catalog.turnStatuses.value["b-claude/working"]?.status)
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/failed"]?.status)
        }

    @Test
    fun `stale or unreadable success after streaming cannot claim finish`() =
        runTest {
            val (catalog, frames) = streaming()
            val observed = "2026-10-27T10:00:00Z"
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "stale", "succeeded", changedAt = "2026-10-27T09:49:59Z"),
                    gatewayTurn("claude", "malformed", "succeeded", changedAt = "not-a-time"),
                    gatewayTurn("claude", "future", "succeeded", changedAt = "2026-10-27T10:02:00Z"),
                    gatewayTurn("claude", "running", "running", changedAt = "not-a-time"),
                    gatewayTurn("claude", "failed", "failed", changedAt = "not-a-time"),
                    observedAt = observed,
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/stale"]?.status)

            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "stale", "succeeded", changedAt = "2026-10-27T09:49:59Z"),
                    gatewayTurn("claude", "malformed", "succeeded", changedAt = "not-a-time"),
                    gatewayTurn("claude", "future", "succeeded", changedAt = "2026-10-27T10:02:00Z"),
                    gatewayTurn("claude", "running", "running", changedAt = "not-a-time"),
                    gatewayTurn("claude", "failed", "failed", changedAt = "not-a-time"),
                    observedAt = "2026-10-27T10:01:00Z",
                ),
            )
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/stale"]?.status)
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/malformed"]?.status)
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/future"]?.status)
            assertEquals(TurnStatus.WORKING, catalog.turnStatuses.value["b-claude/running"]?.status)
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/failed"]?.status)
        }

    @Test
    fun `an authoritative snapshot removing the session forgets its acknowledgement`() =
        runTest {
            val hub = newHub()
            val (catalog, frames) = streaming(hub = hub)
            hub.chatScreenOpened(claude.id, "same", "")
            runCurrent()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            hub.chatScreenClosed(claude.id, "same")
            runCurrent()
            assertEquals(TurnStatus.UNKNOWN, catalog.turnStatuses.value["b-claude/same"]?.status)

            frames.send(snapshotFrame())
            runCurrent()
            assertTrue(catalog.turnStatuses.value.isEmpty())

            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            assertEquals(TurnStatus.FINISHED, catalog.turnStatuses.value["b-claude/same"]?.status)
        }

    @Test
    fun `a running turn marks a chat the listing never reported`() =
        runTest {
            val projects = """{"type":"agent","agentId":"claude","status":"unsupported"}""" + "\n"
            val (catalog, frames) = streaming(MockEngine { respond(projects, HttpStatusCode.OK) })
            catalog.refresh().join()
            frames.send(snapshotFrame(gatewayTurn("claude", "unlisted", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/unlisted"), catalog.inProgressChatKeys.first { it.isNotEmpty() })
            assertEquals(
                TurnStatus.WORKING,
                catalog.turnStatuses.first { it.isNotEmpty() }["b-claude/unlisted"]?.status,
            )
        }

    @Test
    fun `status reaches only the agents bound on this phone, under their target ids`() =
        runTest {
            val (catalog, frames) = streaming()
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "running"),
                    gatewayTurn("gemini", "other", "running"),
                ),
            )
            runCurrent()
            assertEquals(
                mapOf("b-claude/same" to TurnStatus.WORKING),
                catalog.turnStatuses.first { it.isNotEmpty() }.mapValues { it.value.status },
            )
        }

    @Test
    fun `a cold start knows no status until a snapshot arrives`() =
        runTest {
            val (catalog, frames) = streaming()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.first { it.isNotEmpty() })

            val restored = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()
            assertTrue(restored.turnStatuses.first().isEmpty())
            assertTrue(restored.inProgressChatKeys.first().isEmpty())
        }

    @Test
    fun `a later snapshot drops a status the gateway no longer reports`() =
        runTest {
            val (catalog, frames) = streaming()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.first { it.isNotEmpty() })

            frames.send(snapshotFrame(gatewayTurn("claude", "same", "succeeded")))
            runCurrent()
            assertEquals(
                mapOf("b-claude/same" to TurnStatus.FINISHED),
                catalog.turnStatuses.first { it.isNotEmpty() }.mapValues { it.value.status },
            )
            assertTrue(catalog.inProgressChatKeys.first().isEmpty())

            frames.send(snapshotFrame())
            runCurrent()
            assertTrue(catalog.turnStatuses.first { it.isEmpty() }.isEmpty())
        }

    @Test
    fun `a dropped stream clears the statuses and leaves the listing alone`() =
        runTest {
            val projects = agentLine("claude", "ok", "same")
            val (catalog, frames) = streaming(MockEngine { respond(projects, HttpStatusCode.OK) })
            catalog.refresh().join()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.first { it.isNotEmpty() })

            frames.close()
            runCurrent()
            assertTrue(catalog.turnStatuses.first { it.isEmpty() }.isEmpty())
            assertEquals(setOf("same"), catalog.state.first().chatIds())
        }

    @Test
    fun `a slow listing does not hold up the stream`() =
        runTest {
            val listing = ByteChannel(autoFlush = true)
            val (catalog, frames) = streaming(MockEngine { respond(listing, HttpStatusCode.OK) })
            val refreshing = catalog.refresh()
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.first { it.isNotEmpty() })
            listing.close()
            refreshing.join()
        }

    @Test
    fun `attaching an idle chat keeps its listing recency without marking it active`() =
        runTest {
            store().write(gateway.id, previous)
            val hub = newHub()
            val engine = MockEngine { respond(agentLine("claude", "unsupported", null), HttpStatusCode.OK) }
            val (catalog, frames) = streaming(engine, hub = hub)
            catalog.refresh().join()
            frames.send(snapshotFrame(gatewayTurn("claude", "old-claude", "running")))
            runCurrent()
            val before = catalog.observeSessionActivity().first().single { it.summary.id == "old-codex" }
            val key = hub.registerChat(serverId = codex.id, sessionId = "old-codex")
            runCurrent()
            assertEquals(before, catalog.observeSessionActivity().first().single { it.summary.id == "old-codex" })
            assertEquals(setOf("b-claude/old-claude"), catalog.inProgressChatKeys.value)
            hub.close(key)
            runCurrent()
            assertEquals(before, catalog.observeSessionActivity().first().single { it.summary.id == "old-codex" })
        }

    /** A catalog whose turn status comes from [frames], already streaming under discovery consent. */
    private fun TestScope.streaming(
        engine: MockEngine = MockEngine { respond("", HttpStatusCode.OK) },
        hub: ChatConnectionHub = newHub(),
    ): Pair<ProjectCatalog, Channel<GatewayTurnStreamFrame>> {
        val frames = fakeStream()
        val catalog = catalog(engine, hub = hub, stream = turnStream(frames))
        backgroundScope.launch { catalog.streamTurns() }
        runCurrent()
        return catalog to frames
    }

    private fun streamOf(emitted: Flow<GatewayTurnStreamFrame>): GatewayTurnStream =
        mockk { every { frames(any(), any(), any()) } returns emitted }
}
