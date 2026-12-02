package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.ChatCommand
import com.tamimarafat.ferngeist.core.model.ChatConfigValue

typealias RecentSelectionStore = com.tamimarafat.ferngeist.core.model.store.RecentSelectionStore

internal const val COMMAND_RECENTS_MIN_COUNT = 10

// The trailing colon delimits the target ID for retention.
internal fun commandRecentsKey(serverId: String): String = "commands:$serverId:"

internal fun List<ChatCommand>.recentCommands(names: List<String>): List<ChatCommand> =
    if (size >= COMMAND_RECENTS_MIN_COUNT) names.mapNotNull { name -> find { it.name == name } } else emptyList()

/**
 * Where one config option's recent picks live. The trailing-colon server segment is what lets
 * deleting a server clear all its config-option recents together.
 */
internal fun configOptionRecentsKey(
    serverId: String,
    optionId: String,
): String = "config_option:$serverId:$optionId"

/** Every select pick, from any picker, feeds that option's recents; toggles have none. */
internal suspend fun RecentSelectionStore.recordConfigPick(
    serverId: String,
    optionId: String,
    value: ChatConfigValue,
) {
    if (value is ChatConfigValue.StringValue) addSelection(configOptionRecentsKey(serverId, optionId), value.value)
}
