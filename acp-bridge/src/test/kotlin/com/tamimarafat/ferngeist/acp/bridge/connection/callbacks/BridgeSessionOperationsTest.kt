package com.tamimarafat.ferngeist.acp.bridge.connection.callbacks

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.ToolCallId
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(UnstableApi::class, ExperimentalCoroutinesApi::class)
class BridgeSessionOperationsTest {
    @Test
    fun `permission request cancelled by the SDK removes its prompt`() =
        runTest {
            val events = mutableListOf<AppSessionEvent>()
            val operations =
                BridgeSessionOperations(
                    sessionId = "session-1",
                    permissionFlow = PermissionFlow(),
                    elicitationFlow = ElicitationFlow(),
                    attachTiming = { null },
                    // Suspends, as a bridge busy with another update does.
                    emit = { event, _ ->
                        yield()
                        events += event
                    },
                )
            val request =
                launch {
                    operations.requestPermissions(
                        toolCall = SessionUpdate.ToolCallUpdate(toolCallId = ToolCallId("tool-1")),
                        permissions = emptyList(),
                    )
                }
            advanceUntilIdle()

            request.cancel()
            advanceUntilIdle()

            assertEquals(AppSessionEvent.ToolPermissionResolved("tool-1"), events.last())
        }
}
