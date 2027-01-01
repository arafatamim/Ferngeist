package com.tamimarafat.ferngeist.acp.bridge.connection.catchup

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.common.SessionCreationParameters
import com.agentclientprotocol.model.AcpWithMeta
import com.agentclientprotocol.model.MaybeUndefined
import com.agentclientprotocol.model.SessionId
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.protocol.JsonRpcException
import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.MethodName
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAttachStalledException
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.BridgeSessionOperations
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.CatchUpCursor
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import com.tamimarafat.ferngeist.acp.bridge.session.beginHydration
import com.tamimarafat.ferngeist.acp.bridge.session.completeHydration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// The gateway's catch-up wire contract: ferngeist-acp-gateway docs/api.md, "Catch-up resume"
// and "Exactly-once prompts".
private const val SEQ_KEY = "ferngeist/seq"
private const val CATCH_UP_KEY = "ferngeist/catchUp"
private const val CLIENT_ID_KEY = "ferngeist/clientId"

/** The gateway's answer to a prompt whose [CLIENT_ID_KEY] it already delivered. */
private const val PROMPT_ALREADY_DELIVERED = -32050

/** What the gateway reported after replaying the updates a catch-up resume missed. */
internal data class CatchUpReply(
    val epoch: String?,
    val turnActive: Boolean,
    val gap: Boolean,
)

/** The gateway's number for [update], or null for a frame it did not number (a direct agent). */
internal fun updateSeq(update: SessionUpdate): Long? =
    (metaOf(update) as? JsonObject)?.get(SEQ_KEY)?.jsonPrimitive?.longOrNull

/**
 * [update]'s `_meta`. The kinds that wrap a payload keep it there, and a number missed here makes
 * a catch-up drop every later update as out of order.
 */
@OptIn(UnstableApi::class)
private fun metaOf(update: SessionUpdate): JsonElement? =
    when (update) {
        is AcpWithMeta -> update._meta
        is SessionUpdate.Notice -> update.notice._meta
        is SessionUpdate.CompactionUpdate -> (update.update._meta as? MaybeUndefined.Value)?.value
        is SessionUpdate.CompactionSummaryChunk -> update.chunk._meta
        is SessionUpdate.SessionMessage -> (update._meta as? MaybeUndefined.Value)?.value
        else -> null
    }

/** The client's id for the prompt a replayed user message echoes, when the gateway tagged it. */
internal fun promptClientId(update: SessionUpdate): String? =
    ((update as? AcpWithMeta)?._meta as? JsonObject)?.get(CLIENT_ID_KEY)?.jsonPrimitive?.contentOrNull

/** `session/prompt` params `_meta` naming the prompt, so the gateway delivers it to the agent once. */
internal fun clientIdMeta(clientId: String): JsonObject = buildJsonObject { put(CLIENT_ID_KEY, clientId) }

/**
 * Ends a resend of [clientId]'s prompt the gateway already delivered quietly: its turn runs (or
 * ran) on, so [bridge] records it delivered and closes what the resend opened locally.
 */
internal fun Flow<Event>.deliveredOnce(
    bridge: SessionBridge,
    clientId: String?,
): Flow<Event> =
    catch { error ->
        if ((error as? JsonRpcException)?.code != PROMPT_ALREADY_DELIVERED) throw error
        clientId?.let { bridge.emitEvent(AppSessionEvent.PromptDelivered(it)) }
        bridge.emitEvent(AppSessionEvent.TurnEndUnheard, closesPrompt = true)
    }

/** `session/resume` params `_meta` asking the gateway for the updates after [CatchUpCursor.afterSeq]. */
internal fun CatchUpCursor.toResumeMeta(): JsonObject =
    buildJsonObject {
        putJsonObject(CATCH_UP_KEY) {
            put("epoch", epoch)
            put("afterSeq", afterSeq)
        }
    }

/** The gateway's catch-up block in an attach reply's `_meta`; null in an agent's own reply. */
internal fun catchUpBlock(meta: JsonElement?): JsonObject? = (meta as? JsonObject)?.get(CATCH_UP_KEY) as? JsonObject

/**
 * Whether the gateway still runs a turn, by a plain load or resume reply's `_meta`; null when the
 * reply has no gateway block (a direct agent, or a gateway too old to say).
 */
internal fun replyTurnActive(meta: JsonElement?): Boolean? =
    catchUpBlock(meta)?.get("turnActive")?.jsonPrimitive?.booleanOrNull

/** The catch-up block of a resume reply's `_meta`; an agent's own reply has none, which is a gap. */
private fun parseCatchUpReply(meta: JsonElement?): CatchUpReply {
    val block = catchUpBlock(meta)
    return CatchUpReply(
        epoch = block?.get("epoch")?.jsonPrimitive?.contentOrNull,
        turnActive = block?.get("turnActive")?.jsonPrimitive?.booleanOrNull == true,
        gap = block?.get("gap")?.jsonPrimitive?.booleanOrNull != false,
    )
}

/** A catch-up resume's SDK session and the gateway's report on it. */
internal class CaughtUp(
    val session: ClientSession,
    val reply: CatchUpReply,
)

/**
 * Reattaches a bridge with a `session/resume` the gateway answers itself: it replays the updates
 * numbered after the bridge's cursor before its reply, so a running turn keeps streaming on the
 * state the bridge already holds; see [settleCatchUp]. [log] records a resume that failed.
 */
internal class CatchUpAttach(
    private val operationsFor: (sessionId: String) -> BridgeSessionOperations,
    private val log: (String) -> Unit,
) {
    /**
     * Null when the resume fails, so the caller attaches the old way; a failure settling it
     * (a stalled attach included) is returned for the caller's attach-failure handling.
     */
    suspend fun Client.attach(
        bridge: SessionBridge,
        parameters: SessionCreationParameters,
        cursor: CatchUpCursor,
        canLoad: Boolean,
        register: suspend (ClientSession, BridgeSessionOperations) -> Unit,
    ): Result<SessionBridge>? {
        val operations = operationsFor(bridge.sessionId)
        val caughtUp = resumeCatchingUp(bridge.sessionId, parameters, cursor, operations, log) ?: return null
        register(caughtUp.session, operations)
        return runCatching {
            settleCatchUp(bridge, caughtUp.reply, parameters, canLoad)
            bridge
        }.onFailure { error ->
            if (error is CancellationException &&
                error !is AcpAttachStalledException
            ) {
                throw error
            }
        }
    }
}

/** The catch-up `session/resume` for [cursor]; null when it fails. */
@OptIn(UnstableApi::class)
private suspend fun Client.resumeCatchingUp(
    sessionId: String,
    parameters: SessionCreationParameters,
    cursor: CatchUpCursor,
    operations: BridgeSessionOperations,
    log: (String) -> Unit,
): CaughtUp? {
    val resume =
        SessionCreationParameters(
            cwd = parameters.cwd,
            mcpServers = parameters.mcpServers,
            systemPrompt = parameters.systemPrompt,
            _meta = cursor.toResumeMeta(),
        )
    return runCatching { resumeSession(SessionId(sessionId), resume, operations) }
        .onFailure { error ->
            if (error is CancellationException) throw error
            log("catch-up resume $sessionId failed: ${error.message}")
        }.getOrNull()
        ?.let { CaughtUp(it, parseCatchUpReply(operations.setup?._meta)) }
}

/**
 * Settles [bridge] once the gateway has replayed what it missed: follows the reply's epoch,
 * refills a gap with a load when the agent has one ([canLoad]; without it the bridge keeps its
 * state, as a plain resume would, and reports the hole) and closes a turn that is no longer running. A turn the
 * gateway still runs stays open until its own end arrives, refill or not.
 */
private suspend fun Client.settleCatchUp(
    bridge: SessionBridge,
    reply: CatchUpReply,
    parameters: SessionCreationParameters,
    canLoad: Boolean,
) {
    reply.epoch?.let { bridge.runtime.catchUpFrom(it) }
    if (reply.gap && canLoad) loadInto(bridge, parameters, turnRunning = reply.turnActive)
    // No gap: the runtime that ran this chat's prompts still holds it, ids it delivered included.
    bridge.runtime.settleAttach(
        turnRunning = reply.turnActive,
        dropsRepeatPrompts = !reply.gap,
        historyGap = reply.gap && !canLoad,
    )
}

/**
 * Replaces [bridge]'s transcript with a full `session/load`, which refills a gap. Raw, because the SDK
 * session already registered keeps routing the replay to the bridge; a second SDK attach would not.
 * The reply's word on the turn outranks [turnRunning].
 */
internal suspend fun Client.loadInto(
    bridge: SessionBridge,
    parameters: SessionCreationParameters,
    turnRunning: Boolean,
) {
    bridge.beginHydration()
    val params =
        buildJsonObject {
            put("sessionId", bridge.sessionId)
            put("cwd", parameters.cwd)
            putJsonArray("mcpServers") {}
            parameters.systemPrompt?.let { put("systemPrompt", ACPJson.encodeToJsonElement(it)) }
        }
    val reply = protocol.sendRequestRaw(MethodName("session/load"), params)
    bridge.completeHydration(replyTurnActive((reply as? JsonObject)?.get("_meta")) ?: turnRunning)
}
