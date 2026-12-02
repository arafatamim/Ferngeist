package com.tamimarafat.ferngeist.cleanup

import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.ServerConfig
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.store.AuthEnvValueStore
import com.tamimarafat.ferngeist.core.model.store.RecentCwdStore
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class TargetRegistryCleanupTest {
    @Test
    fun staleRegistryNotification_preservesDataWrittenByNewTarget() =
        runTest {
            val added =
                LaunchableTarget.Manual(
                    ServerConfig(id = "new", name = "New", scheme = "ws", host = "localhost", token = ""),
                )
            val previousSnapshot =
                flow<List<LaunchableTarget>> {
                    emit(emptyList())
                    awaitCancellation()
                }
            val targets =
                mockk<LaunchableTargetRepository> {
                    every { getTargets() } returnsMany listOf(previousSnapshot, flowOf(listOf(added)))
                }
            val recents = mutableSetOf("orphan", added.id)
            val cleanup = cleanup(targets, recentDirectories(recents))

            backgroundScope.launch { cleanup.observe() }
            runCurrent()

            assertEquals(setOf(added.id), recents)
        }

    @Test
    fun unreadableAuthStore_doesNotBlockHealthyStoreCleanup() =
        runTest {
            val targets = mockk<LaunchableTargetRepository> { every { getTargets() } returns flowOf(emptyList()) }
            val recents = mutableSetOf("removed")
            val unreadableAuth =
                mockk<AuthEnvValueStore> {
                    coEvery { retainTargets(any()) } throws IOException("Unavailable auth preferences")
                }
            val cleanup = cleanup(targets, recentDirectories(recents), unreadableAuth)

            backgroundScope.launch { cleanup.observe() }
            runCurrent()

            assertEquals(emptySet<String>(), recents)
        }

    private fun cleanup(
        targets: LaunchableTargetRepository,
        recents: RecentCwdStore,
        auth: AuthEnvValueStore = mockk(relaxed = true),
    ): TargetDataCleanup {
        val gateways = mockk<GatewaySourceRepository> { every { getGateways() } returns flowOf(emptyList()) }
        return TargetDataCleanup(
            TargetRegistry(targets, gateways, TargetDataLock()),
            hub = mockk(relaxed = true),
            catalog = mockk(relaxed = true),
            preferences =
                TargetPreferences(
                    auth,
                    mockk(relaxed = true),
                    recents,
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                ),
            settings = mockk(relaxed = true),
            timings = mockk(relaxed = true),
        )
    }

    private fun recentDirectories(idsWithStoredData: MutableSet<String>): RecentCwdStore =
        mockk {
            coEvery { retainTargets(any()) } answers { idsWithStoredData.retainAll(firstArg<Set<String>>()) }
        }
}
