package com.tamimarafat.ferngeist.gateway.porthole

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortholeGatewayHostTest {
    private val workspace = mockk<PortholeWorkspace>()
    private val packages = mockk<PackageManager>()
    private val context = mockk<Context> { every { packageManager } returns packages }

    private fun TestScope.host() = PortholeGatewayHost(context, workspace, StandardTestDispatcher(testScheduler))

    /** An install whose output arrives in [chunks], then ends with [exitCode]. */
    private fun installPrints(
        vararg chunks: String,
        exitCode: Int,
    ) {
        every { workspace.run(any(), any(), any()) } returns PortholeWorkspace.Start("install", null, null)
        val running = chunks.map { PortholeWorkspace.Output(STATE_RUNNING, 0, it.encodeToByteArray(), null, null) }
        val exited = PortholeWorkspace.Output(STATE_EXITED, 0, ByteArray(0), exitCode, null)
        every { workspace.read("install", any()) } returnsMany running + exited
    }

    @Test
    fun `install reports each part even when its marker arrives in two reads`() =
        runTest {
            installPrints(
                "ferngeist-setup:packages\nUnpacking git.deb\nferngeist-se",
                "tup:node\n",
                // One read larger than the output kept for error details.
                "ferngeist-setup:gateway\n" + "x".repeat(5_000),
                exitCode = 0,
            )
            val parts = mutableListOf<GatewayInstallPart>()

            assertEquals(LocalHostResult.Done, host().installGateway { parts += it })
            assertEquals(GatewayInstallPart.entries, parts.distinct())
        }

    @Test
    fun `a failed install explains itself without progress markers`() =
        runTest {
            installPrints("ferngeist-setup:gateway\ncurl: (6) Could not resolve host\n", exitCode = 6)

            assertEquals(
                LocalHostResult.Failed(LocalHostFailure.COMMAND_FAILED, "curl: (6) Could not resolve host"),
                host().installGateway {},
            )
        }

    @Test
    fun `a gateway Porthole lets go of is stopped`() =
        runTest {
            var kept = listOf("gateway")
            every { workspace.status() } answers { PortholeWorkspace.Status(true, emptyList(), kept) }
            every { workspace.stop("gateway") } answers { kept = emptyList() }

            assertTrue(host().stopGateway())
        }

    @Test
    fun `a gateway Porthole still keeps is not stopped`() =
        runTest {
            every { workspace.status() } returns PortholeWorkspace.Status(true, emptyList(), listOf("gateway"))
            every { workspace.stop("gateway") } returns Unit

            assertFalse(host().stopGateway())
        }

    @Test
    fun `without an answer the gateway counts as stopped only when Porthole cannot run`() =
        runTest {
            every { workspace.status() } returns null
            val porthole = ApplicationInfo()
            every { packages.getApplicationInfo(PORTHOLE_PACKAGE, 0) } returns porthole

            porthole.enabled = true
            assertFalse(host().stopGateway())
            assertEquals(null, host().isGatewayKept())

            porthole.enabled = false
            assertTrue(host().stopGateway())
            assertEquals(false, host().isGatewayKept())

            every { packages.getApplicationInfo(PORTHOLE_PACKAGE, 0) } throws PackageManager.NameNotFoundException()
            assertTrue(host().stopGateway())
        }
}
