package com.tamimarafat.ferngeist.genui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * A value the language can produce. Component instances are values, not a separate rendering type:
 * a program's entry is whatever its `root` expression evaluates to, and the renderer walks this tree.
 */
sealed interface GenUiValue {
    data object Null : GenUiValue

    data class Bool(
        val value: Boolean,
    ) : GenUiValue

    data class Num(
        val value: Double,
    ) : GenUiValue

    data class Str(
        val value: String,
    ) : GenUiValue

    data class Arr(
        val items: List<GenUiValue>,
    ) : GenUiValue

    data class Obj(
        val entries: Map<String, GenUiValue>,
    ) : GenUiValue

    data class Component(
        val type: String,
        val props: Map<String, GenUiValue>,
    ) : GenUiValue {
        /** The string prop [name], or null when it is absent or not a string. */
        fun text(name: String): String? = (props[name] as? Str)?.value

        fun number(name: String): Double? = (props[name] as? Num)?.value

        /** The children a container lays out, with dropped children already gone. */
        fun children(): List<GenUiValue> = array("children").orEmpty()

        /** The component props named [name]; a non-component entry in the array is skipped. */
        fun components(name: String): List<Component> = array(name).orEmpty().filterIsInstance<Component>()

        /** The list prop [name], or null when it is absent or not a list. */
        fun array(name: String): List<GenUiValue>? = (props[name] as? Arr)?.items
    }
}

/**
 * The JSON a snapshot renders to — the shape `expected.json` uses for `root`. Values inside a
 * component are already materialised, so a prop that is a component nests as `{type, props}`.
 */
internal fun GenUiValue.toJson(): JsonElement =
    when (this) {
        GenUiValue.Null -> JsonNull
        is GenUiValue.Bool -> JsonPrimitive(value)
        is GenUiValue.Num -> JsonPrimitive(value)
        is GenUiValue.Str -> JsonPrimitive(value)
        is GenUiValue.Arr -> JsonArray(items.map { it.toJson() })
        is GenUiValue.Obj -> JsonObject(entries.mapValues { (_, value) -> value.toJson() })
        is GenUiValue.Component ->
            buildJsonObject {
                put("type", JsonPrimitive(type))
                put("props", JsonObject(props.mapValues { (_, value) -> value.toJson() }))
            }
    }
