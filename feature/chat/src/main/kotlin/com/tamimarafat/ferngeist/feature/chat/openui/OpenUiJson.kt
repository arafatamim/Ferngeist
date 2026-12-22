package com.tamimarafat.ferngeist.feature.chat.openui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The first non-blank string among [keys], accepting only JSON strings. */
internal fun JsonObject.stringValue(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { key ->
        val primitive = this[key] as? JsonPrimitive
        primitive
            ?.takeIf { it.isString && it !is JsonNull }
            ?.content
            ?.trim()
            ?.takeIf(String::isNotEmpty)
    }

/** The first finite number among [keys], accepting numeric strings as agents often quote them. */
internal fun JsonObject.doubleValue(vararg keys: String): Double? =
    keys.firstNotNullOfOrNull { key -> (this[key] as? JsonPrimitive)?.asDoubleOrNull() }

/** The first integer among [keys], truncated from a JSON number. */
internal fun JsonObject.intValue(vararg keys: String): Int? =
    keys.firstNotNullOfOrNull { key -> doubleValue(key)?.toInt() }

/** The first JSON array among [keys]. */
internal fun JsonObject.arrayValue(vararg keys: String): JsonArray? =
    keys.firstNotNullOfOrNull { key -> this[key] as? JsonArray }

/** A primitive as display text; numbers keep their exact JSON spelling. */
internal fun JsonElement.asTextOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content.trim().takeIf(String::isNotEmpty)
}

/** A primitive as a finite number; null for words, NaN and infinities. */
internal fun JsonElement.asDoubleOrNull(): Double? =
    (this as? JsonPrimitive)
        ?.takeUnless { it is JsonNull }
        ?.content
        ?.toDoubleOrNull()
        ?.takeIf(Double::isFinite)

/** A point label, falling back to [fallback] when the element is not primitive text. */
internal fun JsonElement.asLabel(fallback: String): String = asTextOrNull() ?: fallback
