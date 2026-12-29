package com.tamimarafat.ferngeist.acp.bridge.connection.callbacks

import com.agentclientprotocol.model.RequestPermissionOutcome
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class PermissionFlowTest {
    @Test
    fun `PermissionFlow cancelForSession cancels only matching session pendings`() {
        val flow = PermissionFlow()
        val deferred1 = CompletableDeferred<RequestPermissionOutcome>()
        val deferred2 = CompletableDeferred<RequestPermissionOutcome>()

        flow.addPending("tool-1", "session-1", deferred1)
        flow.addPending("tool-2", "session-2", deferred2)

        flow.cancelForSession("session-1")

        assertTrue(deferred1.isCancelled)
        assertNull(flow.takePending("session-1", "tool-1"))
        assertNotNull(flow.takePending("session-2", "tool-2"))
    }

    @Test
    fun `PermissionFlow cancelAll cleans up all pending requests`() {
        val flow = PermissionFlow()
        val deferred = CompletableDeferred<RequestPermissionOutcome>()
        flow.addPending("tool-a", "session-x", deferred)

        flow.cancelAll()

        assertTrue(deferred.isCancelled)
        assertNull(flow.takePending("session-x", "tool-a"))
    }
}
