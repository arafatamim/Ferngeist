package com.tamimarafat.ferngeist.acp.bridge.catalog.project

import com.tamimarafat.ferngeist.acp.bridge.hub.newHub
import com.tamimarafat.ferngeist.acp.bridge.hub.registerChat
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.ServerConfig
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.launchConsentKey
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectRepo
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectWorktree
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectCatalogTest : ProjectCatalogFixture() {
    @Test
    fun `a project chat titled with the session hint has no title`() {
        val leaked = chat("s1").copy(title = SessionHint.wrap("charts are available").take(30))

        assertNull(
            leaked
                .toProjectChat(claude)
                .second.summary.title,
        )
    }

    @Test
    fun `project refresh waits for consent before requesting projects`() =
        runTest {
            var requests = 0
            val consent = MutableStateFlow(emptySet<String>())
            discoveryConsent = consent
            val engine =
                MockEngine {
                    requests++
                    respond("", HttpStatusCode.OK)
                }
            val catalog = catalog(engine)
            runCurrent()

            catalog.refresh(force = true).join()
            assertEquals(0, requests)

            consent.value = setOf(claude.binding.launchConsentKey)
            catalog.refresh(force = true).join()
            assertEquals(1, requests)
        }

    @Test
    fun `project request names only agents with launch consent`() =
        runTest {
            var requestedAgents: List<String>? = null
            discoveryConsent = MutableStateFlow(setOf(claude.binding.launchConsentKey))
            val engine =
                MockEngine { request ->
                    requestedAgents = request.url.parameters["agents"]?.split(",")
                    respond(agentLine("claude", "ok", "new-claude"), HttpStatusCode.OK)
                }
            val catalog = catalog(engine)
            runCurrent()

            catalog.refresh(force = true).join()
            runCurrent()

            assertEquals(listOf("claude"), requestedAgents)
            assertEquals(setOf("new-claude"), catalog.state.first { it.isReady }.chatIds())
        }

    @Test
    fun `sessions for an agent stay hidden until its own consent`() =
        runTest {
            store().write(gateway.id, previous)
            val consent = MutableStateFlow(setOf(claude.binding.launchConsentKey))
            discoveryConsent = consent
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()

            assertEquals(listOf("old-claude"), catalog.getSessions(claude.id).first().map { it.id })
            assertTrue(catalog.getSessions(codex.id).first().isEmpty())
            assertEquals(listOf("old-claude"), catalog.observeSessionActivity().first().map { it.summary.id })

            consent.value = setOf(claude.binding.launchConsentKey, codex.binding.launchConsentKey)
            runCurrent()

            assertEquals(listOf("old-codex"), catalog.getSessions(codex.id).first().map { it.id })
        }

    @Test
    fun `streamed agent line without its consent stays out of the snapshot`() =
        runTest {
            discoveryConsent = MutableStateFlow(setOf(claude.binding.launchConsentKey))
            val engine =
                MockEngine {
                    respond(
                        agentLine("claude", "ok", "new-claude") + agentLine("codex", "ok", "new-codex"),
                        HttpStatusCode.OK,
                    )
                }
            val catalog = catalog(engine)
            runCurrent()

            catalog.refresh(force = true).join()
            runCurrent()

            assertEquals(setOf("new-claude"), catalog.state.first { it.isReady }.chatIds())
            val snapshot = store().readAll().getValue(gateway.id)
            assertTrue(snapshot.agents["codex"].isNullOrEmpty())
        }

    @Test
    fun `stream cut before checkouts keeps received lines, failed agents' cache and old checkouts`() =
        runTest {
            store().write(gateway.id, previous)
            val body = ByteChannel(autoFlush = true)
            val catalog = catalog(MockEngine { respond(body, HttpStatusCode.OK) })
            runCurrent()

            catalog.refresh()
            runCurrent()
            body.writeStringUtf8(agentLine("claude", "ok", "new-claude") + agentLine("codex", "authRequired", null))
            val expected = setOf("new-claude", "old-codex")
            catalog.state.first { it.chatIds() == expected }
            body.close(IOException("connection reset"))
            runCurrent()

            val restored = store().readAll().getValue(gateway.id)
            assertEquals(
                expected,
                restored.agents.values
                    .flatten()
                    .map { it.sessionId }
                    .toSet(),
            )
            assertEquals("main", restored.checkouts?.single()?.branch)
        }

    @Test
    fun `404 hides the gateway's projects and forgets its snapshot`() =
        runTest {
            store().write(gateway.id, previous)
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.NotFound) })
            runCurrent()
            assertEquals(setOf("old-claude", "old-codex"), catalog.state.value.chatIds())

            catalog.refresh()

            catalog.state.first { it.projects.isEmpty() }
            assertTrue(store().readAll().isEmpty())
        }

    @Test
    fun `a hidden project leaves the home surfaces but stays in the agent's listing`() =
        runTest {
            store().write(gateway.id, previous)
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()

            catalog.setProjectHidden(gateway.id, repo, true)
            runCurrent()

            val state = catalog.state.value
            assertTrue(state.projects.isEmpty())
            assertEquals(listOf(repo), state.hiddenProjects.map { it.repo })
            assertTrue(state.agentActivities.isEmpty())
            assertTrue(catalog.homeSessions.first().isEmpty())
            assertEquals(listOf("old-claude"), catalog.getSessions(claude.id).first().map { it.id })
        }

    @Test
    fun `a hidden project stays hidden through a refresh and a restart until shown`() =
        runTest {
            store().write(gateway.id, previous)
            val catalog = catalog(MockEngine { respond(agentLine("claude", "ok", "new-claude"), HttpStatusCode.OK) })
            runCurrent()
            catalog.setProjectHidden(gateway.id, repo, true)
            catalog.refresh(force = true).join()
            runCurrent()

            assertTrue(
                catalog.state.value.projects
                    .isEmpty(),
            )
            val restarted = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()
            assertTrue(
                restarted.state.value.projects
                    .isEmpty(),
            )

            restarted.setProjectHidden(gateway.id, repo, false)
            runCurrent()
            assertEquals(
                listOf(repo),
                restarted.state.value.projects
                    .map { it.repo },
            )
            assertTrue(
                restarted.state.value.hiddenProjects
                    .isEmpty(),
            )
        }

    @Test
    fun `a 404 keeps which projects are hidden`() =
        runTest {
            store().write(gateway.id, previous.copy(hiddenRepos = setOf(repo)))
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.NotFound) })
            runCurrent()

            catalog.refresh(force = true).join()
            runCurrent()

            assertEquals(setOf(repo), store().readAll()[gateway.id]?.hiddenRepos)
        }

    @Test
    fun `chats of agents not bound on this phone are dropped`() {
        val snapshot = previous.copy(agents = previous.agents + ("gemini" to listOf(chat("unbound"))))

        val projects = projectsOf(gateway, snapshot, listOf(claude))

        assertEquals(listOf("old-claude"), projects.single().chats.map { it.summary.id })
        assertEquals(
            "b-claude",
            projects
                .single()
                .chats
                .single()
                .summary.serverId,
        )
    }

    @Test
    fun `a created chat joins the worktree its cwd sits in until the snapshot lists it`() {
        val worktree = "$repo/.worktrees/email"
        val snapshot =
            previous.copy(
                checkouts =
                    listOf(
                        GatewayProjectRepo(repo, "main", listOf(GatewayProjectWorktree(id = "wt", path = worktree))),
                    ),
            )
        val created =
            mapOf(
                "b-codex" to
                    listOf(
                        SessionSummary(id = "new", cwd = worktree),
                        SessionSummary(id = "old-codex", cwd = repo),
                        SessionSummary(id = "elsewhere", cwd = "/h/Other"),
                    ),
            )

        val chats = projectsOf(gateway, snapshot, listOf(claude, codex), created).single().chats

        assertEquals(setOf("old-claude", "old-codex", "new"), chats.map { it.summary.id }.toSet())
        assertEquals(worktree, chats.single { it.summary.id == "new" }.worktree)
    }

    @Test
    fun `home adds project and worktree details when discovery returns them`() =
        runTest {
            val tree = "/external/tree"
            val listing = """{"type":"checkouts","repos":[{"repo":"$repo","worktrees":[{"id":"wt","path":"$tree"}]}]}"""
            val catalog = catalog(MockEngine { respond("$listing\n", HttpStatusCode.OK) })
            catalog.chatCreated(claude.id, SessionSummary(id = "chat", cwd = "$tree/src"))
            runCurrent()

            val beforeDiscovery = catalog.homeSessions.first().single()
            assertEquals(null, beforeDiscovery.projectPath)
            catalog.refresh().join()
            runCurrent()

            val row = catalog.homeSessions.first().single()
            assertEquals(repo, row.projectPath)
            assertEquals(tree, row.worktreePath)
        }

    @Test
    fun `session activity takes gateway agents from the snapshot and direct agents from stored rows`() =
        runTest {
            val direct = LaunchableTarget.Manual(ServerConfig(id = "direct", name = "Local", host = "h"))
            val stored =
                mapOf(
                    claude.id to
                        listOf(SessionSummary(id = "stale-claude", updatedAt = Long.MAX_VALUE, serverId = claude.id)),
                    direct.id to listOf(SessionSummary(id = "local", updatedAt = 1, serverId = direct.id)),
                )
            store().write(gateway.id, previous.copy(listings = stored))
            val catalog =
                catalog(MockEngine { respond("", HttpStatusCode.OK) }, targets = listOf(claude, codex, direct))
            catalog.chatCreated(codex.id, SessionSummary(id = "fresh", updatedAt = Long.MAX_VALUE))

            val rows = catalog.observeSessionActivity().first()
            assertEquals(listOf("fresh", "old-claude", "old-codex", "local"), rows.map { it.summary.id })
            assertEquals(codex.id, rows.first().target.id)
        }

    @Test
    fun `duplicate gateway bindings share the session but retain their scoped routes`() =
        runTest {
            val duplicate = agent("other-claude", "Claude alias", "claude")
            store().write(gateway.id, previous)
            val catalog =
                catalog(MockEngine { respond("", HttpStatusCode.OK) }, targets = listOf(claude, duplicate, codex))

            val aliases = catalog.observeSessionActivity().first().filter { it.summary.id == "old-claude" }
            assertEquals(setOf(claude.id, duplicate.id), aliases.map { it.target.id }.toSet())
            assertTrue(aliases.all { it.canResume && it.projectPath == repo })
            val homeOwner =
                catalog.homeSessions
                    .first()
                    .single { it.summary.id == "old-claude" }
                    .target.id
            assertEquals(claude.id, homeOwner)
            val projectOwner =
                catalog.state.value.projects
                    .single()
                    .chats
                    .single { it.summary.id == "old-claude" }
            assertEquals(homeOwner, projectOwner.target.id)
        }

    @Test
    fun `confirmed project resolves a cwd-less chat when another checkout is missing`() =
        runTest {
            val missing = "/h/missing"
            store().write(
                gateway.id,
                previous.copy(
                    agents = mapOf("claude" to listOf(chat("confirmed").copy(cwd = null))),
                    missingPaths = mapOf(missing to listOf(missing)),
                ),
            )
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            catalog.recordListing(
                claude.id,
                listOf(SessionSummary("unresolved"), SessionSummary("missing", cwd = missing)),
            )
            runCurrent()

            val row = catalog.observeSessionActivity().first().single()
            assertEquals("confirmed", row.summary.id)
            assertEquals(repo, row.projectPath)
            assertEquals(setOf("confirmed"), catalog.state.value.chatIds())
        }

    @Test
    fun `confirmed missing repos prune failed agent cache too`() {
        val next =
            previous.merge(
                com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
                    .Checkouts(missingRepos = listOf(repo)),
            )
        assertTrue(
            next.agents.values
                .flatten()
                .isEmpty(),
        )
        assertTrue(next.checkouts.orEmpty().isEmpty())
    }

    @Test
    fun `deletion survives stale listing and restart without hiding another agents same id`() =
        runTest {
            store().write(
                gateway.id,
                previous.copy(
                    agents =
                        mapOf(
                            "claude" to listOf(chat("same")),
                            "codex" to listOf(chat("same")),
                        ),
                ),
            )
            val catalog = catalog(MockEngine { respond(agentLine("claude", "ok", "same"), HttpStatusCode.OK) })
            runCurrent()
            catalog.deleteSession(claude.id, "same")
            catalog.refresh(force = true).join()
            runCurrent()
            assertTrue(catalog.getSessions(claude.id).first().isEmpty())
            assertEquals(listOf("same"), catalog.getSessions(codex.id).first().map { it.id })
            val restored = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()
            assertTrue(restored.getSessions(claude.id).first().isEmpty())
            assertEquals(listOf("same"), restored.getSessions(codex.id).first().map { it.id })
        }

    @Test
    fun `deleting one gateway chat keeps its siblings when the agent has no fallback listing`() =
        runTest {
            store().write(gateway.id, previous.copy(agents = mapOf("claude" to listOf(chat("keep"), chat("gone")))))
            val catalog = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()
            catalog.deleteSession(claude.id, "gone")
            assertEquals(listOf("keep"), catalog.getSessions(claude.id).first().map { it.id })
        }

    @Test
    fun `direct listing hydrates after restart but a newly created chat does not`() =
        runTest {
            val direct = LaunchableTarget.Manual(ServerConfig(id = "direct", name = "Local", scheme = "ws", host = "h"))
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val first = catalog(engine, listOf(direct))
            runCurrent()
            first.recordListing(direct.id, listOf(SessionSummary("listed", updatedAt = 1)))
            first.chatCreated(direct.id, SessionSummary("memory", updatedAt = 2))
            assertEquals(listOf("memory", "listed"), first.getSessions(direct.id).first().map { it.id })
            val restored = catalog(engine, listOf(direct))
            runCurrent()
            assertEquals(listOf("listed"), restored.getSessions(direct.id).first().map { it.id })
            assertEquals(listOf("listed"), restored.observeSessionActivity().first().map { it.summary.id })
        }

    @Test
    fun `successful omission retires suppression while failed listing retains it`() {
        val line =
            com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
                .Agent("claude", "ok")
        val hidden = previous.copy(suppressed = mapOf("claude" to setOf("old-claude")))
        assertEquals(setOf("old-claude"), hidden.merge(line.copy(status = "failed")).suppressed["claude"])
        assertTrue(
            hidden
                .merge(line)
                .suppressed["claude"]
                .orEmpty()
                .isEmpty(),
        )
    }

    @Test
    fun `binding removal hides its memory and disk listings from every derived list`() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val first = catalog(engine)
            runCurrent()
            first.recordListing(claude.id, listOf(SessionSummary("listed")))
            first.chatCreated(claude.id, SessionSummary("memory", cwd = repo))
            val removed = catalog(engine, emptyList())
            runCurrent()
            assertTrue(removed.getSessions(claude.id).first().isEmpty())
            assertTrue(removed.observeSessionActivity().first().isEmpty())
            assertTrue(
                removed.state.value.projects
                    .flatMap { it.chats }
                    .isEmpty(),
            )
        }

    @Test
    fun `failed checkout discovery retains unconfirmed roots`() {
        val next =
            previous.merge(
                com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
                    .Checkouts(),
            )
        assertEquals(previous.checkouts, next.checkouts)
    }

    @Test
    fun `oldest binding owns listed chats independent of name order with id tie break`() {
        val older = claude.copy(binding = claude.binding.copy(id = "a-old", name = "Zulu", createdAt = 1))
        val tied = claude.copy(binding = claude.binding.copy(id = "b-old", name = "Alpha", createdAt = 1))
        val newer = claude.copy(binding = claude.binding.copy(id = "new", name = "Aardvark", createdAt = 2))
        val projects = projectsOf(gateway, previous, listOf(newer, tied, older))
        assertEquals(
            older.id,
            projects
                .single()
                .chats
                .single()
                .target.id,
        )
    }

    @Test
    fun `gateway suppression covers stale fallback listings and duplicate bindings`() =
        runTest {
            store().write(gateway.id, previous)
            val duplicate = claude.copy(binding = claude.binding.copy(id = "duplicate"))
            val catalog =
                catalog(
                    MockEngine { respond(agentLine("claude", "ok", "old-claude"), HttpStatusCode.OK) },
                    listOf(claude, duplicate, codex),
                )
            runCurrent()
            catalog.recordListing(duplicate.id, listOf(SessionSummary("old-claude", cwd = repo)))
            catalog.deleteSession(claude.id, "old-claude")
            catalog.refresh(force = true).join()
            runCurrent()
            catalog.recordListing(duplicate.id, listOf(SessionSummary("old-claude", cwd = repo)))
            assertTrue(catalog.getSessions(claude.id).first().isEmpty())
            assertTrue(catalog.getSessions(duplicate.id).first().isEmpty())
            assertEquals(listOf("old-codex"), catalog.observeSessionActivity().first().map { it.summary.id })
            assertEquals(setOf("old-codex"), catalog.state.value.chatIds())
        }

    @Test
    fun `confirmed missing root removes retained fallback and memory chats across restart`() =
        runTest {
            store().write(gateway.id, previous)
            val body = """{"type":"checkouts","repos":[],"missingRepos":["$repo"]}""" + "\n"
            val catalog = catalog(MockEngine { respond(body, HttpStatusCode.OK) })
            runCurrent()
            catalog.recordListing(claude.id, listOf(SessionSummary("old-claude", cwd = repo)))
            catalog.chatCreated(codex.id, SessionSummary("memory", cwd = repo))
            catalog.refresh(force = true).join()
            runCurrent()
            assertTrue(catalog.observeSessionActivity().first().isEmpty())
            assertTrue(
                catalog.state.value.projects
                    .isEmpty(),
            )
            assertTrue(
                store()
                    .readAll()
                    .values
                    .flatMap { it.listings.values.flatten() }
                    .isEmpty(),
            )
            catalog.recordListing(claude.id, listOf(SessionSummary("old-claude", cwd = repo)))
            assertTrue(catalog.getSessions(claude.id).first().isEmpty())
            val restored = catalog(MockEngine { respond("", HttpStatusCode.OK) })
            runCurrent()
            assertTrue(restored.observeSessionActivity().first().isEmpty())
            assertTrue(
                restored.state.value.projects
                    .isEmpty(),
            )
        }

    @Test
    fun `activity uses refreshed gateway timestamps and ignores missing or malformed values`() =
        runTest {
            var timestamp = "2026-10-25T00:00:00Z"
            val catalog =
                catalog(
                    MockEngine {
                        respond(
                            """{"type":"agent","agentId":"claude","status":"ok","chats":[
                    {"sessionId":"recent","cwd":"$repo","repo":"$repo","updatedAt":"$timestamp"},
                    {"sessionId":"missing","cwd":"$repo","repo":"$repo"},
                    {"sessionId":"invalid","cwd":"$repo","repo":"$repo","updatedAt":"bad"}
                ]}""".replace("\n", "") + "\n",
                            HttpStatusCode.OK,
                        )
                    },
                )
            runCurrent()
            catalog.refresh().join()
            runCurrent()
            assertEquals(
                1_792_886_400_000L,
                catalog
                    .observeSessionActivity()
                    .first()
                    .single { it.summary.id == "recent" }
                    .summary.updatedAt,
            )
            assertTrue(catalog.inProgressChatKeys.value.isEmpty())
            timestamp = "2026-10-25T00:00:30Z"
            catalog.refresh(force = true).join()
            runCurrent()
            assertEquals(
                1_792_886_430_000L,
                catalog
                    .observeSessionActivity()
                    .first()
                    .single { it.summary.id == "recent" }
                    .summary.updatedAt,
            )
        }

    @Test
    fun `remote turn completion refreshes the recorded listing within the fetch throttle`() =
        runTest {
            val hub = newHub()
            val frames = fakeStream()
            var timestamp = "2026-10-25T00:00:00Z"
            val catalog =
                catalog(
                    MockEngine(
                        MockEngineConfig().apply {
                            dispatcher = StandardTestDispatcher(testScheduler)
                            addHandler { respond(timestampLine(timestamp), HttpStatusCode.OK) }
                        },
                    ),
                    hub = hub,
                    stream = turnStream(frames),
                )
            runCurrent()
            catalog.refresh().join()
            runCurrent()
            hub.registerChat(serverId = claude.id, sessionId = "same")
            backgroundScope.launch { catalog.streamTurns() }
            frames.send(snapshotFrame(gatewayTurn("claude", "same", "running")))
            runCurrent()
            assertEquals(setOf("b-claude/same"), catalog.inProgressChatKeys.value)
            timestamp = "2026-10-25T00:00:30Z"
            assertEquals(
                1_792_886_400_000L,
                catalog
                    .getSessions(claude.id)
                    .first()
                    .single()
                    .updatedAt,
            )

            frames.send(changesFrame(upsert = gatewayTurn("claude", "same", "succeeded")))
            runCurrent()

            assertEquals(
                1_792_886_430_000L,
                catalog
                    .getSessions(claude.id)
                    .first()
                    .single()
                    .updatedAt,
            )
        }

    @Test
    fun `completions sharing a gateway refresh the recorded listing after an older fetch finishes`() =
        runTest {
            val hub = newHub()
            val frames = fakeStream()
            val body = ByteChannel(autoFlush = true)
            var requests = 0
            val catalog =
                catalog(
                    MockEngine(
                        MockEngineConfig().apply {
                            dispatcher = StandardTestDispatcher(testScheduler)
                            addHandler {
                                requests++
                                if (requests == 1) {
                                    respond(body, HttpStatusCode.OK)
                                } else {
                                    respond(timestampLine("2026-10-25T00:00:30Z"), HttpStatusCode.OK)
                                }
                            }
                        },
                    ),
                    hub = hub,
                    stream = turnStream(frames),
                )
            runCurrent()
            val recorded = catalog.getSessions(claude.id)
            val chats = listOf(claude, codex).map { hub.registerChat(serverId = it.id, sessionId = "same") }
            backgroundScope.launch { catalog.streamTurns() }
            frames.send(
                snapshotFrame(
                    gatewayTurn("claude", "same", "running"),
                    gatewayTurn("codex", "same", "running"),
                ),
            )
            runCurrent()
            assertEquals(chats.toSet(), catalog.inProgressChatKeys.value)
            catalog.refresh()
            runCurrent()
            body.writeStringUtf8(timestampLine("2026-10-25T00:00:00Z"))
            runCurrent()
            frames.send(changesFrame(upsert = gatewayTurn("claude", "same", "succeeded")))
            frames.send(changesFrame(upsert = gatewayTurn("codex", "same", "succeeded")))
            runCurrent()
            assertEquals(1_792_886_400_000L, recorded.first().single().updatedAt)

            body.close()
            runCurrent()

            assertEquals(1_792_886_430_000L, recorded.first().single().updatedAt)
            assertEquals(2, requests)
        }
}
