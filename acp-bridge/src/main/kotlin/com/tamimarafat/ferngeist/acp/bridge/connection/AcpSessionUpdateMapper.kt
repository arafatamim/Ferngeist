package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.PlanVariant
import com.agentclientprotocol.model.SessionInfo
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.model.StopReason
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.promptClientId
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.CommandInfo
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigCategory
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigChoice
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigChoiceGroup
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigOption
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigOrigin
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.core.model.SessionSummary
import java.time.Instant
import java.time.OffsetDateTime

internal object AcpSessionUpdateMapper {
    @OptIn(UnstableApi::class)
    fun mapSessionUpdateToEvent(update: SessionUpdate): AppSessionEvent? =
        when (update) {
            is SessionUpdate.UserMessageChunk -> {
                mapUserMessageChunk(update)
            }

            is SessionUpdate.AgentMessageChunk -> {
                mapAgentMessageChunk(update)
            }

            is SessionUpdate.AgentThoughtChunk -> {
                AppSessionEvent.AgentThought(
                    contentBlock = normalizeContent(update.content),
                )
            }

            is SessionUpdate.ToolCall -> {
                mapToolCall(update)
            }

            is SessionUpdate.ToolCallUpdate -> {
                mapToolCallUpdate(update)
            }

            is SessionUpdate.PlanUpdate, is SessionUpdate.PlanRemoved -> {
                mapPlanUpdate(update)
            }

            is SessionUpdate.AvailableCommandsUpdate -> {
                mapAvailableCommands(update)
            }

            is SessionUpdate.CurrentModeUpdate -> {
                AppSessionEvent.ModeChanged(update.currentModeId.value)
            }

            is SessionUpdate.UsageUpdate -> {
                mapUsageUpdate(update)
            }

            is SessionUpdate.ConfigOptionUpdate -> {
                mapConfigOptionUpdate(update)
            }

            is SessionUpdate.SessionInfoUpdate -> {
                mapSessionInfoUpdate(update)
            }

            is SessionUpdate.PlanUpdateV2 -> {
                mapPlanUpdateV2(update)
            }

            else -> {
                AppSessionEvent.Unknown(update.toString())
            }
        }

    @OptIn(UnstableApi::class)
    private fun mapSessionInfoUpdate(update: SessionUpdate.SessionInfoUpdate): AppSessionEvent =
        AppSessionEvent.SessionInfoUpdated(
            title = SessionHint.titleOrNull(update.title),
            updatedAt = update.updatedAt,
        )

    @OptIn(UnstableApi::class)
    private fun mapUserMessageChunk(update: SessionUpdate.UserMessageChunk): AppSessionEvent =
        AppSessionEvent.UserMessage(
            contentBlocks = userContent(update.content),
            append = true,
            messageId = update.messageId?.value,
            clientId = promptClientId(update),
        )

    @OptIn(UnstableApi::class)
    private fun mapToolCall(update: SessionUpdate.ToolCall): AppSessionEvent =
        AppSessionEvent.ToolCallStarted(
            toolCallId = update.toolCallId.value,
            title = update.title,
            kind = update.kind,
            status = update.status,
            content = update.content.takeIf { it.isNotEmpty() },
            rawInput = update.rawInput,
            locations = update.locations,
        )

    @OptIn(UnstableApi::class)
    private fun mapToolCallUpdate(update: SessionUpdate.ToolCallUpdate): AppSessionEvent =
        AppSessionEvent.ToolCallUpdated(
            toolCallId = update.toolCallId.value,
            status = update.status,
            title = update.title,
            kind = update.kind,
            content = update.content,
            rawInput = update.rawInput,
            rawOutput = update.rawOutput,
            locations = update.locations,
        )

    @OptIn(UnstableApi::class)
    private fun mapAvailableCommands(update: SessionUpdate.AvailableCommandsUpdate): AppSessionEvent =
        AppSessionEvent.CommandsUpdated(
            update.availableCommands.map { cmd ->
                CommandInfo(
                    name = cmd.name,
                    description = cmd.description,
                    inputHint =
                        (cmd.input as? com.agentclientprotocol.model.AvailableCommandInput.Unstructured)
                            ?.hint,
                )
            },
        )

    @OptIn(UnstableApi::class)
    private fun mapUsageUpdate(update: SessionUpdate.UsageUpdate): AppSessionEvent =
        AppSessionEvent.UsageUpdated(
            totalTokens = update.used,
            contextWindowTokens = update.size,
            costAmount = update.cost?.amount,
            costCurrency = update.cost?.currency,
        )

    @OptIn(UnstableApi::class)
    private fun mapConfigOptionUpdate(update: SessionUpdate.ConfigOptionUpdate): AppSessionEvent =
        AppSessionEvent.ConfigOptionsUpdated(
            update.configOptions.map { sdkOption ->
                mapSdkConfigOption(sdkOption)
            },
        )

    @OptIn(UnstableApi::class)
    private fun mapPlanUpdateV2(update: SessionUpdate.PlanUpdateV2): AppSessionEvent =
        AppSessionEvent.PlanUpdated(
            entries =
                if (update.plan is PlanVariant.Items) {
                    (update.plan as PlanVariant.Items).entries
                } else {
                    emptyList()
                },
        )

    fun mapStopReason(reason: StopReason): String =
        when (reason) {
            StopReason.END_TURN -> "end_turn"
            StopReason.MAX_TOKENS -> "max_tokens"
            StopReason.MAX_TURN_REQUESTS -> "max_turn_requests"
            StopReason.REFUSAL -> "refusal"
            StopReason.CANCELLED -> "cancelled"
        }

    private const val MILLIS_MIN_TEN_DIGITS = 1_000_000_000L
    private const val MILLIS_MAX_TEN_DIGITS = 9_999_999_999L
    private const val MILLIS_PER_SECOND = 1000L

    fun parseIsoOrMillis(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val raw = value.trim()

        raw.toLongOrNull()?.let { numeric ->
            return if (numeric in MILLIS_MIN_TEN_DIGITS..MILLIS_MAX_TEN_DIGITS) {
                numeric * MILLIS_PER_SECOND
            } else {
                numeric
            }
        }

        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
    }

    @OptIn(UnstableApi::class)
    internal fun mapSdkConfigOption(sdkOption: com.agentclientprotocol.model.SessionConfigOption): SessionConfigOption =
        when (sdkOption) {
            is com.agentclientprotocol.model.SessionConfigOption.Select -> {
                val (choices, groups) =
                    when (val opts = sdkOption.options) {
                        is com.agentclientprotocol.model.SessionConfigSelectOptions.Flat -> {
                            val mappedChoices = opts.options.map(::mapSdkSelectChoice)
                            mappedChoices to emptyList()
                        }

                        is com.agentclientprotocol.model.SessionConfigSelectOptions.Grouped -> {
                            val mappedGroups =
                                opts.groups.map { group ->
                                    SessionConfigChoiceGroup(
                                        id = group.group.value,
                                        label = group.name,
                                        choices = group.options.map(::mapSdkSelectChoice),
                                    )
                                }
                            mappedGroups.flatMap { it.choices } to mappedGroups
                        }
                    }
                SessionConfigOption.Select(
                    id = sdkOption.id.value,
                    name = sdkOption.name,
                    description = sdkOption.description,
                    category = mapSdkConfigCategory(sdkOption.category?.value),
                    origin = SessionConfigOrigin.NativeConfigOption,
                    currentValue = sdkOption.currentValue.value,
                    choices = choices,
                    groups = groups,
                )
            }

            is com.agentclientprotocol.model.SessionConfigOption.BooleanOption -> {
                SessionConfigOption.BooleanOption(
                    id = sdkOption.id.value,
                    name = sdkOption.name,
                    description = sdkOption.description,
                    category = mapSdkConfigCategory(sdkOption.category?.value),
                    origin = SessionConfigOrigin.NativeConfigOption,
                    currentValue = sdkOption.currentValue,
                )
            }
        }

    private fun mapSdkConfigCategory(raw: String?): SessionConfigCategory? =
        when (raw) {
            null -> null
            SessionConfigCategory.Mode.rawValue -> SessionConfigCategory.Mode
            SessionConfigCategory.Model.rawValue -> SessionConfigCategory.Model
            SessionConfigCategory.ThoughtLevel.rawValue -> SessionConfigCategory.ThoughtLevel
            else -> SessionConfigCategory.Custom(raw)
        }

    @OptIn(UnstableApi::class)
    private fun mapSdkSelectChoice(
        selectOpt: com.agentclientprotocol.model.SessionConfigSelectOption,
    ): SessionConfigChoice =
        SessionConfigChoice(
            id = selectOpt.value.value,
            label = selectOpt.name,
            value = selectOpt.value.value,
            description = selectOpt.description,
        )
}

@OptIn(UnstableApi::class)
private fun mapPlanUpdate(update: SessionUpdate): AppSessionEvent =
    AppSessionEvent.PlanUpdated(
        entries =
            if (update is SessionUpdate.PlanRemoved) {
                emptyList()
            } else {
                (update as SessionUpdate.PlanUpdate)
                    .entries
            },
    )

@OptIn(UnstableApi::class)
private fun mapAgentMessageChunk(update: SessionUpdate.AgentMessageChunk): AppSessionEvent =
    AppSessionEvent.AgentMessage(
        contentBlock = normalizeContent(update.content),
        messageId = update.messageId?.value,
    )

/** One row of the agent's `session/list`. */
@OptIn(UnstableApi::class)
internal fun SessionInfo.toSessionSummary(): SessionSummary =
    SessionSummary(
        id = sessionId.value,
        title = SessionHint.titleOrNull(title),
        cwd = cwd,
        updatedAt = AcpSessionUpdateMapper.parseIsoOrMillis(updatedAt),
    )
