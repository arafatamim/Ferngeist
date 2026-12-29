package com.tamimarafat.ferngeist.core.model

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.PlanEntry
import com.agentclientprotocol.model.ToolCallContent
import com.agentclientprotocol.model.ToolCallLocation
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.core.model.content.chatAudio
import com.tamimarafat.ferngeist.core.model.content.chatFile
import com.tamimarafat.ferngeist.core.model.content.chatImage
import com.tamimarafat.ferngeist.core.model.content.chatPromptResourceLink
import com.tamimarafat.ferngeist.core.model.content.chatResourceLink
import com.tamimarafat.ferngeist.core.model.serialization.PersistentListSerializer
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.util.UUID

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role = Role.USER,
    val contentBlocks: List<ContentBlock> = emptyList(),
    @Serializable(with = PersistentListSerializer::class)
    val segments: PersistentList<AssistantSegment> = persistentListOf(),
    val isStreaming: Boolean = false,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val status: MessageDeliveryStatus = MessageDeliveryStatus.SENT,
    val clientId: String? = null,
    /**
     * Proof this prompt reached the agent: its turn's reply, or the gateway's numbered echo of it.
     * A local copy carries [clientId] too, so the id alone proves nothing.
     */
    val deliveryConfirmed: Boolean = false,
    /** Delivery can be acknowledged before its echo begins, so echo ownership is tracked separately. */
    val echoStarted: Boolean = false,
    /** When the turn this reply answers was sent and finished; on a reply once it closes. */
    val turn: TurnTiming? = null,
    val cancelled: Boolean = false,
    /** ACP message id that identifies which streamed message this bubble belongs to. */
    val messageId: String? = null,
    /** Set on a [Role.SYSTEM] entry that marks a context compaction. */
    val compaction: ChatCompaction? = null,
    /** Set on a [Role.SYSTEM] entry that marks where an agent notice arrived. */
    val notice: ChatNotice? = null,
) {
    enum class Role {
        USER,
        ASSISTANT,
        SYSTEM,
    }
}

/** Wall-clock times a turn ran between: its prompt sent, its reply closed. */
@Serializable
data class TurnTiming(
    val startedAt: Long,
    val finishedAt: Long,
    val cancelled: Boolean = false,
)

/**
 * A turn's place in its session: the nth prompt, and a hash of that prompt's text. Replayed
 * history carries new message ids, so a turn is found again by position, and the hash keeps a
 * replay that numbers its prompts differently from claiming another turn's time.
 */
@Serializable
data class TurnKey(
    val index: Int,
    val promptHash: Int,
)

@Serializable
data class AssistantSegment(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind = Kind.MESSAGE,
    val contentBlock: ContentBlock? = null,
    val cachedBlob: CachedBlob? = null,
    val toolCall: ToolCallDisplay? = null,
    val planEntries: List<PlanEntry>? = null,
    /** `elapsedRealtime` the segment arrived at; null for hydrated history. */
    val receivedAtMs: Long? = null,
) {
    enum class Kind {
        MESSAGE,
        THOUGHT,
        TOOL_CALL,
        PLAN,
        RESOURCE_LINK,

        /** Any other block (image, audio, embedded resource, web link); its type picks the renderer. */
        CONTENT,
    }
}

@Serializable
data class CachedBlob(
    val key: String?,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long?,
)

/**
 * A host file an ACP `resource_link` names, at its absolute [path], with what the agent said of it.
 * [mimeType] and [size] are the agent's word and may be stale; the host's own stat replaces them.
 */
@Serializable
data class ChatResourceLink(
    val path: String,
    val name: String,
    val mimeType: String? = null,
    val size: Long? = null,
)

@Serializable
data class ToolCallDisplay(
    val toolCallId: String? = null,
    val title: String = "",
    val kind: ToolKind? = null,
    val status: ToolCallStatus? = null,
    val content: List<ToolCallContent>? = null,
    val rawInput: JsonElement? = null,
    val rawOutput: JsonElement? = null,
    val permissionOptions: List<AcpPermissionOption>? = null,
    val permissionRequestId: String? = null,
    /** Files the agent says the call touches, and the line within each (ACP `locations`). */
    val locations: List<ToolCallLocation>? = null,
)

@Serializable
data class AcpPermissionOption(
    val id: String,
    val label: String,
    val kind: String,
)

@Serializable
data class ChatImageData(
    val base64: String,
    val mimeType: String = "image/jpeg",
)

@Serializable
data class ChatFileData(
    val name: String,
    val base64: String,
    val mimeType: String,
    val sizeBytes: Long,
)

/** One audio prompt attachment, carried inline as ACP audio content. */
@Serializable
data class ChatAudioData(
    val base64: String,
    val mimeType: String,
    val name: String = "audio",
    val sizeBytes: Long = 0L,
)

/**
 * A host resource the user names in a prompt. Unlike an embedded file, the agent is only told
 * where to find it; resource links need no prompt capability.
 */
data class PromptExtras(
    val audios: List<ChatAudioData> = emptyList(),
    val resourceLinks: List<ChatPromptResourceLink> = emptyList(),
)

@Serializable
data class ChatPromptResourceLink(
    val name: String,
    val uri: String,
    val mimeType: String? = null,
    val description: String? = null,
    val size: Long? = null,
)

/** A marker across the transcript rather than a message of the conversation. */
val ChatMessage.isSeam: Boolean
    get() = compaction != null || notice != null

/** Plain text for copying and prompt matching; attachment payloads never enter this view. */
val ChatMessage.content: String
    get() =
        if (role == ChatMessage.Role.ASSISTANT) {
            segments.filter { it.kind == AssistantSegment.Kind.MESSAGE }.joinToString("") { it.text }
        } else {
            contentBlocks.filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }
        }

val ChatMessage.images: List<ChatImageData>
    get() = contentBlocks.mapNotNull { it.chatImage() }

val ChatMessage.files: List<ChatFileData>
    get() = contentBlocks.mapNotNull { it.chatFile() }

val ChatMessage.audios: List<ChatAudioData>
    get() = contentBlocks.mapNotNull { it.chatAudio() }

val ChatMessage.links: List<ChatResourceLink>
    get() = contentBlocks.mapNotNull { it.chatResourceLink() }

/** Resource links this user prompt sent, as opposed to file links the agent mentioned. */
val ChatMessage.promptResourceLinks: List<ChatPromptResourceLink>
    get() = contentBlocks.mapNotNull { it.chatPromptResourceLink() }

val AssistantSegment.text: String
    get() = (contentBlock as? ContentBlock.Text)?.text.orEmpty()

val AssistantSegment.resourceLink: ChatResourceLink?
    get() = contentBlock?.chatResourceLink()
