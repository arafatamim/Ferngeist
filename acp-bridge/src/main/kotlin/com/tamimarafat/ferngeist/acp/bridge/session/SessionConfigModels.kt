package com.tamimarafat.ferngeist.acp.bridge.session

import kotlinx.serialization.Serializable

@Serializable
sealed interface SessionConfigCategory {
    val rawValue: String

    @Serializable
    data object Mode : SessionConfigCategory {
        override val rawValue: String = "mode"
    }

    @Serializable
    data object Model : SessionConfigCategory {
        override val rawValue: String = "model"
    }

    /** ACP's reserved category for reasoning effort. */
    @Serializable
    data object ThoughtLevel : SessionConfigCategory {
        override val rawValue: String = "thought_level"
    }

    @Serializable
    data class Custom(
        override val rawValue: String,
    ) : SessionConfigCategory
}

@Serializable
sealed interface SessionConfigOrigin {
    @Serializable
    data object NativeConfigOption : SessionConfigOrigin

    @Serializable
    data object LegacyMode : SessionConfigOrigin

    @Serializable
    data object LegacyModel : SessionConfigOrigin
}

@Serializable
sealed interface SessionConfigValue {
    @Serializable
    data class StringValue(
        val value: String,
    ) : SessionConfigValue

    @Serializable
    data class BoolValue(
        val value: Boolean,
    ) : SessionConfigValue

    @Serializable
    data class UnknownValue(
        val debugValue: String? = null,
    ) : SessionConfigValue
}

@Serializable
data class SessionConfigChoice(
    val id: String,
    val label: String,
    val value: String,
    val description: String? = null,
)

@Serializable
data class SessionConfigChoiceGroup(
    val id: String,
    val label: String? = null,
    val choices: List<SessionConfigChoice>,
)

@Serializable
sealed interface SessionConfigOption {
    val id: String
    val name: String
    val description: String?
    val category: SessionConfigCategory?
    val origin: SessionConfigOrigin

    @Serializable
    data class Select(
        override val id: String,
        override val name: String,
        override val description: String? = null,
        override val category: SessionConfigCategory? = null,
        override val origin: SessionConfigOrigin = SessionConfigOrigin.NativeConfigOption,
        val currentValue: String? = null,
        val choices: List<SessionConfigChoice> = emptyList(),
        val groups: List<SessionConfigChoiceGroup> = emptyList(),
    ) : SessionConfigOption

    @Serializable
    data class BooleanOption(
        override val id: String,
        override val name: String,
        override val description: String? = null,
        override val category: SessionConfigCategory? = null,
        override val origin: SessionConfigOrigin = SessionConfigOrigin.NativeConfigOption,
        val currentValue: Boolean,
    ) : SessionConfigOption

    @Serializable
    data class Unknown(
        override val id: String,
        override val name: String,
        override val description: String? = null,
        override val category: SessionConfigCategory? = null,
        override val origin: SessionConfigOrigin = SessionConfigOrigin.NativeConfigOption,
        val kind: String? = null,
        val currentValue: SessionConfigValue? = null,
    ) : SessionConfigOption
}

fun SessionConfigOption.Select.allChoices(): List<SessionConfigChoice> =
    if (groups.isEmpty()) {
        choices
    } else {
        groups.flatMap {
            it.choices
        }
    }

fun SessionConfigOption.Select.selectedChoice(): SessionConfigChoice? {
    val value = currentValue ?: return null
    return allChoices().firstOrNull { it.value == value }
}

fun SessionConfigOption.displayValueLabel(): String? =
    when (this) {
        is SessionConfigOption.Select -> {
            selectedChoice()?.label ?: currentValue
        }

        is SessionConfigOption.BooleanOption -> {
            currentValue.toString()
        }

        is SessionConfigOption.Unknown -> {
            when (val value = currentValue) {
                is SessionConfigValue.StringValue -> value.value
                is SessionConfigValue.BoolValue -> value.value.toString()
                is SessionConfigValue.UnknownValue -> value.debugValue
                null -> null
            }
        }
    }

@Serializable
internal data class LegacyModeState(
    val modes: List<SessionMode> = emptyList(),
    val currentModeId: String? = null,
)

@Serializable
internal data class LegacyModelState(
    val choices: List<SessionConfigChoice> = emptyList(),
    val currentModelId: String? = null,
)
