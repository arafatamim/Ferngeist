package com.tamimarafat.ferngeist.feature.serverlist

import app.cash.turbine.test
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.gateway.porthole.LocalGatewayHost
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayListViewModelTest {
    private var gatewayRunning = true
    private var stopWorks = true
    private var removed = false
    private val host =
        mockk<LocalGatewayHost> {
            coEvery { stopGateway() } answers {
                if (stopWorks) gatewayRunning = false
                stopWorks
            }
        }
    private val gateways =
        mockk<GatewaySourceRepository>(relaxed = true) {
            coEvery { deleteGateway("gw") } answers { removed = true }
        }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun delete(authority: String) =
        GatewayListViewModel(gateways, host).apply {
            deleteGateway(GatewaySource(id = "gw", name = "gateway", host = authority, gatewayCredential = "token"))
        }

    @Test
    fun `removing the gateway on this phone stops it`() {
        delete("porthole.invalid:5788")
        assertFalse(gatewayRunning)
        assertTrue(removed)
    }

    @Test
    fun `a gateway on this phone that did not stop stays in the list and says so`() =
        runTest {
            stopWorks = false
            delete("porthole.invalid:5788").localStopFailures.test { awaitItem() }
            assertFalse(removed)
        }

    @Test
    fun `removing a remote gateway leaves the one on this phone running`() {
        delete("192.168.1.5:5788")
        assertTrue(gatewayRunning)
        assertTrue(removed)
    }
}
