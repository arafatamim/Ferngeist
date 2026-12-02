package com.tamimarafat.ferngeist.cleanup

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AgentCapabilities
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.repository.ChatCatalog
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import com.tamimarafat.ferngeist.di.SessionCatalogModule
import com.tamimarafat.ferngeist.di.SessionCatalogStores
import com.tamimarafat.ferngeist.feature.chat.ChatScrollSnapshot
import com.tamimarafat.ferngeist.feature.chat.ChatScrollStateStore
import com.tamimarafat.ferngeist.feature.chat.DataStoreChatScrollStateStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SessionScrollCleanupTest {
    @Test
    fun agentDeletionWithTransientScrollError_removesListingAndRetriesOnlyScroll() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val app = ApplicationProvider.getApplicationContext<Application>()
                val scope = CoroutineScope(Job() + dispatcher)
                val access = TargetDataAccess(TargetDataLock(), { it == SERVER }, { false })
                val scroll = DataStoreChatScrollStateStore(app, dispatcher, access)
                scroll.save(SERVER, REMOVED, SNAPSHOT)
                scroll.save(SERVER, KEPT, SNAPSHOT)
                try {
                    val listing = MutableStateFlow<SessionSummary?>(SessionSummary(id = REMOVED))
                    val catalog =
                        SessionCatalogModule.provideSessionCatalog(
                            deletionHub(),
                            LaunchRepositories(mockk(), mockk(), mockk<LaunchableTargetRepository>(relaxed = true)),
                            SessionCatalogStores(localCatalog(listing), mockk(), FailFirstClear(scroll)),
                            scope,
                        )

                    assertTrue(catalog.deleteSession(SERVER, REMOVED))
                    assertNull(listing.value)
                    withTimeout(TIMEOUT_MS) {
                        while (scroll.restore(SERVER, REMOVED) != null) delay(10)
                    }
                    scroll.save(SERVER, REMOVED, SNAPSHOT)
                    assertNull(scroll.restore(SERVER, REMOVED))
                    assertEquals(SNAPSHOT, scroll.restore(SERVER, KEPT))
                } finally {
                    scope.coroutineContext[Job]?.cancelAndJoin()
                }
            }
        }

    @OptIn(UnstableApi::class)
    private fun deletionHub(): ChatConnectionHub {
        val capabilities = mockk<AgentCapabilities>()
        every { capabilities.sessionCapabilities.delete } returns mockk()
        val connection = mockk<AcpConnection>()
        every { connection.agentCapabilities } returns MutableStateFlow(capabilities)
        coEvery { connection.deleteSession(REMOVED) } returnsMany listOf(true, false)
        return mockk<ChatConnectionHub>(relaxed = true) { every { warmManagerFor(SERVER) } returns connection }
    }

    private fun localCatalog(listing: MutableStateFlow<SessionSummary?>): ChatCatalog =
        mockk {
            coEvery { getSession(SERVER, REMOVED) } answers { listing.value }
            coEvery { deleteSession(SERVER, REMOVED) } answers { listing.value = null }
        }

    private class FailFirstClear(
        private val scroll: ChatScrollStateStore,
    ) : ChatScrollStateStore by scroll {
        private var firstClear = true

        override suspend fun clear(
            serverId: String,
            sessionId: String,
        ) {
            if (firstClear) {
                firstClear = false
                throw IOException("Temporary scroll write failure")
            }
            scroll.clear(serverId, sessionId)
        }
    }

    private companion object {
        const val SERVER = "scroll-server"
        const val REMOVED = "session"
        const val KEPT = "session.sibling"
        const val TIMEOUT_MS = 10_000L
        val SNAPSHOT = ChatScrollSnapshot("anchor", 1, 12, false, 123)
    }
}
