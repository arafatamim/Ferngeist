package com.tamimarafat.ferngeist.acp.bridge.connection.catchup

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.SessionNotification
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.MethodName
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpSessionUpdateMapper
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.HistoryCursor
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import com.tamimarafat.ferngeist.acp.bridge.session.abandonHydration
import com.tamimarafat.ferngeist.acp.bridge.session.prependHistory
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// The gateway's tail-loading wire contract: ferngeist-acp-gateway docs/api.md, "Tail loading".
private const val TAIL_KEY = "ferngeist/tail"
private const val HISTORY_KEY = "ferngeist/history"
internal const val HISTORY_METHOD = "_ferngeist/history"
private const val TAIL_TURNS = 20

/** `session/load` params `_meta` asking for the newest turns first; a direct agent or older gateway ignores it. */
internal fun tailLoadMeta(): JsonObject = buildJsonObject { putJsonObject(TAIL_KEY) { put("turns", TAIL_TURNS) } }

/** Where the transcript a load reply's `_meta` describes starts; null when it holds the full history. */
internal fun replyHistoryCursor(meta: JsonElement?): HistoryCursor? {
    val history = (meta as? JsonObject)?.get(HISTORY_KEY) as? JsonObject ?: return null
    val before = history["before"]?.jsonPrimitive?.longOrNull
    val epoch = catchUpBlock(meta)?.get("epoch")?.jsonPrimitive?.contentOrNull
    val hasMore = history["hasMore"]?.jsonPrimitive?.booleanOrNull == true
    return if (hasMore && before != null && epoch != null) HistoryCursor(epoch, before) else null
}

/**
 * Puts the turns before [bridge]'s transcript above it. A gateway that no longer holds them gets a
 * full load instead.
 */
internal suspend fun Client.loadOlderTurns(
    bridge: SessionBridge,
    parameters: SessionCreationParameters,
) {
    val cursor = bridge.runtime.historyCursor ?: return
    val older = protocol.olderTurns(bridge.sessionId, cursor)
    if (older == null) {
        reload(bridge, parameters)
    } else {
        bridge.runtime.prependHistory(cursor, older.events, older.next)
    }
}

private class OlderTurns(
    val events: List<AppSessionEvent>,
    val next: HistoryCursor?,
)

/**
 * Reads pages back from [cursor] until one opens a turn, so that no message or tool call is left
 * split at the top of the transcript; null on a gap.
 */
private suspend fun Protocol.olderTurns(
    sessionId: String,
    cursor: HistoryCursor,
): OlderTurns? {
    val pages = ArrayDeque<List<SessionUpdate>>()
    var before = cursor.before
    var more: Boolean
    do {
        val page = historyPage(sessionId, cursor.epoch, before)
        if (page["gap"]?.jsonPrimitive?.booleanOrNull == true) return null
        val updates =
            page["updates"]?.jsonArray.orEmpty().map {
                ACPJson.decodeFromJsonElement(SessionNotification.serializer(), it).update
            }
        pages.addFirst(updates)
        val next = page["before"]?.jsonPrimitive?.longOrNull
        // A cursor that does not move would read the same page forever.
        more = page["hasMore"]?.jsonPrimitive?.booleanOrNull == true && next != null && next < before
        if (next != null) before = next
    } while (more && !updates.opensTurn())
    return OlderTurns(
        events = pages.flatten().mapNotNull(AcpSessionUpdateMapper::mapSessionUpdateToEvent),
        next = HistoryCursor(cursor.epoch, before).takeIf { more },
    )
}

private suspend fun Protocol.historyPage(
    sessionId: String,
    epoch: String,
    before: Long,
): JsonObject {
    val params =
        buildJsonObject {
            put("sessionId", sessionId)
            put("epoch", epoch)
            put("before", before)
            put("turns", TAIL_TURNS)
        }
    return sendRequestRaw(MethodName(HISTORY_METHOD), params).jsonObject
}

@OptIn(UnstableApi::class)
private fun List<SessionUpdate>.opensTurn(): Boolean =
    firstOrNull {
        it !is SessionUpdate.AvailableCommandsUpdate &&
            it !is SessionUpdate.CurrentModeUpdate &&
            it !is SessionUpdate.ConfigOptionUpdate &&
            it !is SessionUpdate.UsageUpdate &&
            it !is SessionUpdate.SessionInfoUpdate &&
            it !is SessionUpdate.PlanUpdate
    } is SessionUpdate.UserMessageChunk

/** The full load a gap calls for; a failed one keeps the transcript as it was. */
private suspend fun Client.reload(
    bridge: SessionBridge,
    parameters: SessionCreationParameters,
) {
    var loaded = false
    try {
        loadInto(bridge, parameters, turnRunning = bridge.snapshot.value.isStreaming)
        loaded = true
    } finally {
        if (!loaded) withContext(NonCancellable) { bridge.runtime.abandonHydration() }
    }
}
