package com.tamimarafat.ferngeist.feature.serverlist.local

import android.app.PendingIntent
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.gateway.GatewayPairingResult
import com.tamimarafat.ferngeist.gateway.GatewayProtocolMismatchException
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.GatewayRequestException
import com.tamimarafat.ferngeist.gateway.porthole.GatewayInstallPart
import com.tamimarafat.ferngeist.gateway.porthole.LocalGatewayHost
import com.tamimarafat.ferngeist.gateway.porthole.LocalHostFailure
import com.tamimarafat.ferngeist.gateway.porthole.LocalHostResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LocalGatewayViewModelTest {
    private val host = FakeHost()
    private val gateways = FakeSources()
    private val gatewayRepository = mockk<GatewayRepository>()
    private val approval = mockk<PendingIntent>()

    private val pairing =
        GatewayPairingResult(
            deviceId = "d1",
            deviceName = "Pixel",
            gatewayCredential = "fresh-credential",
            expiresAt = "2027-01-01T00:00:00Z",
            gatewayId = "gw-1",
        )
    private val savedBefore =
        GatewaySource(
            id = "local-1",
            name = "My phone",
            host = "porthole.invalid:5788",
            gatewayCredential = "old-credential",
            gatewayId = "gw-before-workspace-was-deleted",
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        coEvery { gatewayRepository.fetchStatus(any(), any()) } returns mockk()
        // Only the token the gateway was started with opens its admin listener.
        coEvery { gatewayRepository.provisionDevice("http", "porthole.invalid:5789", any(), any()) } answers {
            if (thirdArg<String>() != host.adminToken) throw GatewayRequestException(401, "bad token")
            pairing
        }
        coEvery { gatewayRepository.listGatewaySessions(any(), any(), any()) } throws IOException("stopped")
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() =
        LocalGatewayViewModel(host, gatewayRepository, gateways).also { it.dispatch(LocalGatewayIntent.Refresh) }

    @Test
    fun `installing Porthole while the screen is open unlocks setup on return`() =
        runTest {
            host.installed = false
            val vm = viewModel()
            advanceUntilIdle()
            assertEquals(LocalGatewayPhase.PortholeMissing, vm.state.value.phase)

            host.installed = true
            vm.dispatch(LocalGatewayIntent.Refresh)
            advanceUntilIdle()
            assertEquals(LocalGatewayPhase.Ready, vm.state.value.phase)
        }

    @Test
    fun `setup asks for access, then saves a gateway reached through Porthole`() =
        runTest {
            host.access += LocalHostResult.NeedsUser(approval)
            val vm = viewModel()
            vm.effects.test {
                vm.dispatch(LocalGatewayIntent.SetUp(" This phone "))
                assertEquals(LocalGatewayEffect.AskUser(approval), awaitItem())
                assertTrue("nothing is saved before the user allows access", gateways.saved.value.isEmpty())
                vm.dispatch(LocalGatewayIntent.UserReturned)
                val saved = awaitItem() as LocalGatewayEffect.Connected
                assertEquals(
                    gateways.saved.value
                        .single()
                        .id,
                    saved.gatewayId,
                )
            }
            with(gateways.saved.value.single()) {
                assertEquals("This phone", name)
                assertEquals("http", scheme)
                assertEquals("porthole.invalid:5788", this.host)
                assertEquals("fresh-credential", gatewayCredential)
                assertEquals(1_798_761_600_000L, gatewayCredentialExpiresAt)
                assertEquals("gw-1", gatewayId)
            }
        }

    @Test
    fun `refusing access stops setup with its own message`() =
        runTest {
            repeat(2) { host.access += LocalHostResult.NeedsUser(approval) }
            assertFailsAfterOneTrip(LocalGatewayFailure.ACCESS_REFUSED)
        }

    @Test
    fun `a permission still missing after one trip to Porthole is explained, not asked for again`() =
        runTest {
            repeat(2) { host.start += LocalHostResult.NeedsUser(approval) }
            assertFailsAfterOneTrip(LocalGatewayFailure.PERMISSION_NEEDED)
        }

    @Test
    fun `a failed install shows its output and can be tried again`() =
        runTest {
            host.install += LocalHostResult.Failed(LocalHostFailure.COMMAND_FAILED, "no space left on device")
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(
                LocalGatewayPhase.Failed(LocalGatewayFailure.INSTALL_FAILED, "no space left on device"),
                vm.state.value.phase,
            )

            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(1, gateways.saved.value.size)
        }

    @Test
    fun `a workspace removed during setup reads as lost access`() =
        runTest {
            host.install += LocalHostResult.Failed(LocalHostFailure.ACCESS_LOST)
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(LocalGatewayPhase.Failed(LocalGatewayFailure.ACCESS_LOST), vm.state.value.phase)
        }

    @Test
    fun `setup waits for a gateway that is slow to listen`() =
        runTest {
            var refusals = 5
            coEvery { gatewayRepository.fetchStatus(any(), any()) } answers {
                if (refusals-- > 0) throw IOException("nothing is listening")
                mockk()
            }
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(1, gateways.saved.value.size)
        }

    @Test
    fun `a gateway that never answers fails the start and saves nothing`() =
        runTest {
            coEvery { gatewayRepository.fetchStatus(any(), any()) } throws IOException("nothing is listening")
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, "nothing is listening"),
                vm.state.value.phase,
            )
            assertTrue(gateways.saved.value.isEmpty())
            assertEquals("no entry means no Stop in the app, so it must not keep running", false, host.kept)
        }

    @Test
    fun `leaving a first setup before it connects stops the gateway it started`() =
        runTest {
            coEvery { gatewayRepository.fetchStatus(any(), any()) } coAnswers { awaitCancellation() }
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            runCurrent()
            assertEquals(true, host.kept)

            vm.viewModelScope.cancel()
            advanceUntilIdle()
            assertEquals(false, host.kept)
        }

    @Test
    fun `leaving a first setup right after it saved keeps the gateway running`() =
        runTest {
            val vm = viewModel()
            gateways.afterAdd = { vm.viewModelScope.cancel() }
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(1, gateways.saved.value.size)
            assertEquals(true, host.kept)
        }

    @Test
    fun `a gateway newer than the app asks for an app update`() =
        runTest {
            coEvery { gatewayRepository.fetchStatus(any(), any()) } throws GatewayProtocolMismatchException("v9")
            val vm = viewModel()
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            advanceUntilIdle()
            assertEquals(LocalGatewayPhase.Failed(LocalGatewayFailure.APP_OUTDATED), vm.state.value.phase)
        }

    @Test
    fun `setting up a recreated workspace repairs the saved entry and keeps its agents`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            val vm = viewModel()
            advanceUntilIdle()
            vm.dispatch(LocalGatewayIntent.SetUp("ignored"))
            advanceUntilIdle()
            with(gateways.saved.value.single()) {
                assertEquals("local-1", id)
                assertEquals("My phone", name)
                assertEquals("fresh-credential", gatewayCredential)
                assertEquals("gw-1", gatewayId)
            }
            assertTrue("replacing the row would delete its agents", gateways.replaced.isEmpty())
        }

    @Test
    fun `setting up a gateway that still answers leaves it running`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            host.kept = true
            coEvery { gatewayRepository.listGatewaySessions(any(), any(), "old-credential") } returns emptyList()
            val vm = viewModel()
            advanceUntilIdle()
            vm.effects.test {
                vm.dispatch(LocalGatewayIntent.SetUp("ignored"))
                assertEquals(LocalGatewayEffect.Connected("local-1"), awaitItem())
            }
            assertEquals("a restart would end the chats running on it", null, host.adminToken)
        }

    @Test
    fun `a gateway stopped in Porthole starts again without reinstalling or pairing`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            coEvery { gatewayRepository.listGatewaySessions(any(), any(), "old-credential") } returns emptyList()
            // Running setup's install step would fail here.
            host.install += LocalHostResult.Failed(LocalHostFailure.COMMAND_FAILED)
            val vm = viewModel()
            advanceUntilIdle()
            assertTrue(vm.state.value.offersStart)

            vm.dispatch(LocalGatewayIntent.Start)
            advanceUntilIdle()
            assertFalse(vm.state.value.offersStart)
            assertEquals(listOf(savedBefore), gateways.saved.value)

            // Stopped a second time: the first start must not leave the screen busy.
            host.adminToken = null
            host.kept = false
            vm.dispatch(LocalGatewayIntent.Refresh)
            vm.dispatch(LocalGatewayIntent.Start)
            advanceUntilIdle()
            assertNotNull(host.adminToken)
        }

    @Test
    fun `stopping a running gateway offers to start it again`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            host.kept = true
            val vm = viewModel()
            advanceUntilIdle()
            assertTrue(vm.state.value.offersStop)

            vm.dispatch(LocalGatewayIntent.Stop)
            advanceUntilIdle()
            assertEquals(false, host.kept)
            assertFalse(vm.state.value.offersStop)
            assertTrue(vm.state.value.offersStart)
            assertEquals("the entry and its agents stay", listOf(savedBefore), gateways.saved.value)
        }

    @Test
    fun `a gateway Porthole did not stop is still shown as running`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            host.kept = true
            host.ignoresStop = true
            val vm = viewModel()
            advanceUntilIdle()
            vm.dispatch(LocalGatewayIntent.Stop)
            advanceUntilIdle()
            assertTrue(vm.state.value.offersStop)
            assertFalse(vm.state.value.offersStart)
        }

    @Test
    fun `without an answer from Porthole the gateway keeps its last known state`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            host.kept = true
            val vm = viewModel()
            advanceUntilIdle()
            host.kept = null
            vm.dispatch(LocalGatewayIntent.Refresh)
            advanceUntilIdle()
            assertFalse("a start would end the chats running on it", vm.state.value.offersStart)
        }

    @Test
    fun `a kept gateway is not offered a start`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            host.kept = true
            val vm = viewModel()
            advanceUntilIdle()
            assertFalse(vm.state.value.offersStart)
        }

    @Test
    fun `a start that no longer accepts this phone is repaired by setting up again`() =
        runTest {
            gateways.saved.value = listOf(savedBefore)
            val vm = viewModel()
            advanceUntilIdle()
            vm.dispatch(LocalGatewayIntent.Start)
            // Returning from Porthole refreshes while the command is already kept.
            host.kept = true
            vm.dispatch(LocalGatewayIntent.Refresh)
            advanceUntilIdle()
            assertEquals(
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, "stopped"),
                vm.state.value.phase,
            )
            assertTrue("the failure must stay on screen", vm.state.value.offersStart)

            vm.dispatch(LocalGatewayIntent.SetUp(savedBefore.name))
            advanceUntilIdle()
            assertEquals(
                "fresh-credential",
                gateways.saved.value
                    .single()
                    .gatewayCredential,
            )
        }

    private suspend fun kotlinx.coroutines.test.TestScope.assertFailsAfterOneTrip(expected: LocalGatewayFailure) {
        val vm = viewModel()
        vm.effects.test {
            vm.dispatch(LocalGatewayIntent.SetUp("Phone"))
            assertEquals(LocalGatewayEffect.AskUser(approval), awaitItem())
            vm.dispatch(LocalGatewayIntent.UserReturned)
            advanceUntilIdle()
            expectNoEvents()
        }
        assertEquals(LocalGatewayPhase.Failed(expected), vm.state.value.phase)
        assertTrue(gateways.saved.value.isEmpty())
    }

    /** Porthole that answers each step from its queue, then with success. */
    private class FakeHost : LocalGatewayHost {
        var installed = true
        var kept: Boolean? = false
        var adminToken: String? = null
        val access = ArrayDeque<LocalHostResult>()
        val install = ArrayDeque<LocalHostResult>()
        val start = ArrayDeque<LocalHostResult>()

        override fun isPortholeInstalled() = installed

        override suspend fun requestAccess() = access.removeFirstOrNull() ?: LocalHostResult.Done

        override suspend fun isGatewayKept() = kept

        override suspend fun installGateway(onPart: (GatewayInstallPart) -> Unit) =
            install.removeFirstOrNull() ?: LocalHostResult.Done

        override suspend fun startGateway(adminToken: String): LocalHostResult {
            this.adminToken = adminToken
            val result = start.removeFirstOrNull() ?: LocalHostResult.Done
            if (result == LocalHostResult.Done) kept = true
            return result
        }

        var ignoresStop = false

        override suspend fun stopGateway(): Boolean {
            if (!ignoresStop) kept = false
            return kept == false
        }
    }

    private class FakeSources : GatewaySourceRepository {
        val saved = MutableStateFlow(emptyList<GatewaySource>())

        /** Rows [addGateway] overwrote; the real one deletes their agent bindings. */
        val replaced = mutableListOf<GatewaySource>()
        var afterAdd = {}

        override fun getGateways(): Flow<List<GatewaySource>> = saved

        override suspend fun addGateway(gateway: GatewaySource) {
            replaced += saved.value.filter { it.id == gateway.id }
            saved.value = saved.value.filter { it.id != gateway.id } + gateway
            afterAdd()
            currentCoroutineContext().ensureActive()
        }

        override suspend fun updateGateway(gateway: GatewaySource) {
            saved.value = saved.value.map { if (it.id == gateway.id) gateway else it }
        }

        override suspend fun deleteGateway(id: String) {
            saved.value = saved.value.filter { it.id != id }
        }

        override suspend fun getGateway(id: String) = saved.value.find { it.id == id }

        override suspend fun getGatewayByGatewayId(gatewayId: String) = saved.value.find { it.gatewayId == gatewayId }
    }
}
