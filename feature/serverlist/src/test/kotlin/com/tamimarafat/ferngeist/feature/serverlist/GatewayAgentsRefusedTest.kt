package com.tamimarafat.ferngeist.feature.serverlist

import androidx.lifecycle.SavedStateHandle
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.gateway.GatewayCredentialExpiredException
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayAgentsRefusedTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun stateOnceRefused(gateway: GatewaySource): GatewayAgentsUiState {
        val sources =
            mockk<GatewaySourceRepository>(relaxed = true) { coEvery { getGateway(gateway.id) } returns gateway }
        val remote =
            mockk<GatewayRepository>(relaxed = true) {
                coEvery { refreshCredential(any(), any(), any()) } throws GatewayCredentialExpiredException("refresh")
            }
        val handle = SavedStateHandle(mapOf("serverId" to gateway.id))
        return GatewayAgentsViewModel(mockk(relaxed = true), handle, sources, mockk(relaxed = true), remote)
            .uiState.value
    }

    @Test
    fun `a refused credential offers a repair only for the gateway on this phone`() {
        val remote =
            GatewaySource(name = "PC", host = "pc:5788", gatewayCredential = "dead", gatewayCredentialExpiresAt = 0)
        val local = remote.copy(host = "porthole.invalid:5788")

        with(stateOnceRefused(local)) {
            assertEquals(local, gateway)
            assertTrue(needsRepair)
            assertNotNull(loadError)
        }
        with(stateOnceRefused(remote)) {
            assertEquals("its entry is gone", null, gateway)
            assertFalse(needsRepair)
            assertNotNull(loadError)
        }
    }
}
