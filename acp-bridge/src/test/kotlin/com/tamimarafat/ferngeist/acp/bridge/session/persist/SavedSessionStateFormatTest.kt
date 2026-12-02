package com.tamimarafat.ferngeist.acp.bridge.session.persist

import com.tamimarafat.ferngeist.acp.bridge.session.CatchUpCursor
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.content
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The saved state is persisted data: a file written by a released app must still read back in
 * the next one. A failure here means [SavedSessionState] or a type it reaches changed what it
 * writes. An incompatible change bumps [SAVED_STATE_FORMAT_VERSION] with a fixture of its own; an
 * added field with a default keeps the version, so its key joins this fixture and a file without
 * it must still read.
 */
class SavedSessionStateFormatTest {
    @Test
    fun `the current state file reads back and saves unchanged`() =
        runTest {
            val fixture = "/saved-state/v$SAVED_STATE_FORMAT_VERSION.json"
            val golden = checkNotNull(javaClass.getResource(fixture)).readText()
            val runtime = SessionRuntime("ses_golden")

            runtime.restore(golden)

            val snapshot = runtime.snapshot.value
            assertEquals(listOf("go", "done"), snapshot.messages.map { it.content })
            assertEquals("Golden chat", snapshot.title)
            assertEquals(TurnStatus.FINISHED, snapshot.turnStatus)
            assertEquals(CatchUpCursor("ep-1", afterSeq = 10), runtime.catchUpFrom("ep-1"))
            assertEquals(Json.parseToJsonElement(golden), Json.parseToJsonElement(runtime.savedState()))
        }

    @Test
    fun `a state file written before turnUnresolved existed still reads`() =
        runTest {
            val golden =
                checkNotNull(
                    javaClass.getResource("/saved-state/v$SAVED_STATE_FORMAT_VERSION.json"),
                ).readText()
            val released = JsonObject(Json.parseToJsonElement(golden).jsonObject - "turnUnresolved").toString()
            val runtime = SessionRuntime("ses_golden")

            runtime.restore(released)

            assertEquals(
                listOf("go", "done"),
                runtime.snapshot.value.messages
                    .map { it.content },
            )
            assertFalse(runtime.snapshot.value.turnUnresolved)
        }
}
