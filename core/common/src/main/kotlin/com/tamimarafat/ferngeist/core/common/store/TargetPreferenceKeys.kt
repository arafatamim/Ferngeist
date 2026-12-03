package com.tamimarafat.ferngeist.core.common.store

import androidx.datastore.preferences.core.MutablePreferences

/** Removes every key whose name matches [predicate]. */
fun MutablePreferences.removeKeys(predicate: (String) -> Boolean) {
    asMap().keys.filter { predicate(it.name) }.forEach { remove(it) }
}

/**
 * Removes every key under [prefix] whose target id is not in [ids]. [targetOf] reads the id from
 * the name after [prefix]; a null id marks a key that belongs to no target and stays.
 */
fun MutablePreferences.retainTargetKeys(
    prefix: String,
    ids: Set<String>,
    targetOf: (String) -> String? = { it },
) = removeKeys { name ->
    name.startsWith(prefix) && targetOf(name.removePrefix(prefix)).let { it != null && it !in ids }
}
