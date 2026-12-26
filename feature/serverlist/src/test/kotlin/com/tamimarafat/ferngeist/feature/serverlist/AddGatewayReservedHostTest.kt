package com.tamimarafat.ferngeist.feature.serverlist

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddGatewayReservedHostTest {
    private val application = mockk<Application>(relaxed = true)
    private val saved = mockk<GatewaySourceRepository>(relaxed = true)

    /** Hosts the app sent anything to. */
    private val contacted = mutableListOf<String>()
    private val gateways =
        mockk<GatewayRepository>(relaxed = true) {
            coEvery { fetchStatus(any(), any()) } answers {
                contacted += secondArg<String>()
                mockk(relaxed = true)
            }
            coEvery { startPairing(any(), any()) } answers {
                contacted += secondArg<String>()
                mockk(relaxed = true)
            }
            coEvery { completePairing(any(), any(), any(), any(), any()) } answers {
                contacted += secondArg<String>()
                mockk(relaxed = true)
            }
        }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { application.resources.getString(R.string.serverlist_error_reserved_host) } returns "reserved"
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(editing: String? = null) =
        AddGatewayViewModel(application, saved, gateways, SavedStateHandle(mapOf("serverId" to editing)))

    @Test
    fun `a pairing code cannot point the app into the workspace on this phone`() =
        runTest {
            listOf(
                "http" to "porthole.invalid:22",
                "http" to "PORTHOLE.INVALID:5789",
                "http" to "x@porthole.invalid:22",
                "http://porthole.invalid:22/?" to "pc:5788",
            ).forEach { (scheme, host) ->
                val vm = viewModel()
                vm.events.test {
                    vm.updatePairingQrPayload("""{"scheme":"$scheme","host":"$host","code":"1234","challengeId":"c"}""")
                    vm.applyPairingPayload()
                    assertEquals(AddGatewayEvent.ShowError("reserved"), awaitItem())
                    vm.saveGateway()
                    assertEquals(AddGatewayEvent.ShowError("reserved"), awaitItem())
                    vm.pairAndSaveWithCode("1234")
                    assertEquals(AddGatewayEvent.ShowError("reserved"), awaitItem())
                }
            }
            assertEquals(emptyList<String>(), contacted)
        }

    @Test
    fun `the gateway on this phone can still be renamed`() =
        runTest {
            val local =
                GatewaySource(id = "local", name = "Phone", host = "porthole.invalid:5788", gatewayCredential = "token")
            var stored = local
            coEvery { saved.getGateway("local") } returns local
            coEvery { saved.updateGateway(any()) } answers { stored = firstArg() }
            val vm = viewModel(editing = "local")

            vm.updateName("Pocket")
            vm.saveGateway()

            assertEquals(local.copy(name = "Pocket"), stored)
        }
}
