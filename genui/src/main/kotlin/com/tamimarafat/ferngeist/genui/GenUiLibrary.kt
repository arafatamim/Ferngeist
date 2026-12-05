package com.tamimarafat.ferngeist.genui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The component catalogue a program is validated against (`spec/prompt.md` §2).
 *
 * Loading is deliberate rather than reflective: prop order comes from the schema's key order, so
 * positional arguments map to props exactly as the prompt generator describes them.
 */
class GenUiLibrary internal constructor(
    val id: String?,
    val version: String?,
    /** The component name that makes a statement an entry when there is no `root` statement. */
    val rootComponent: String?,
    internal val components: Map<String, GenUiComponent>,
    /** Every name a `@` call may use without reporting `unknown-function`: builtins, custom functions and actions. */
    internal val functionNames: Set<String>,
) {
    /** The component names the catalogue declares; the renderer's table is checked against these. */
    val componentNames: Set<String>
        get() = components.keys

    /** A component's prop names in positional order, or null when the catalogue has no such component. */
    fun propNames(component: String): Set<String>? = components[component]?.props?.map { it.name }?.toSet()

    companion object {
        private val builtins =
            setOf(
                "Count",
                "First",
                "Last",
                "Sum",
                "Avg",
                "Min",
                "Max",
                "Filter",
                "Sort",
                "Round",
                "Abs",
                "Floor",
                "Ceil",
                "Each",
            )

        private val builtinActions = setOf("Set", "Reset", "Run", "ToAssistant", "OpenUrl")

        fun fromJson(json: String): GenUiLibrary = fromJson(Json.parseToJsonElement(json))

        internal fun fromJson(element: JsonElement): GenUiLibrary {
            val document = element.obj("LibrarySpec")
            val schema = document.objOrNull("schema") ?: JsonObject(emptyMap())
            val definitions = schema.objOrNull("\$defs") ?: JsonObject(emptyMap())
            val componentNames =
                schema
                    .objOrNull("properties")
                    ?.keys
                    .orEmpty()
                    .toList()
            val actionNames = schema.objOrNull("actions")?.keys.orEmpty() + builtinActions

            val components =
                componentNames.associateWith { name ->
                    val definition = definitions.objOrNull(name)
                    GenUiComponent(
                        name = name,
                        props = readProps(definition, componentNames, actionNames),
                        requiredProps = readRequired(definition),
                    )
                }

            return GenUiLibrary(
                id = document.stringOrNull("id"),
                version = document.stringOrNull("version"),
                rootComponent = document.stringOrNull("root")?.takeIf { it in components },
                components = components,
                functionNames = builtins + schema.objOrNull("functions")?.keys.orEmpty() + actionNames,
            )
        }

        internal fun readRequired(definition: JsonObject?): Set<String> =
            definition
                ?.arrOrNull("required")
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
                ?.toSet()
                .orEmpty()

        internal fun readProps(
            definition: JsonObject?,
            componentNames: List<String>,
            actionNames: Set<String>,
        ): List<GenUiProp> {
            val properties = definition?.objOrNull("properties") ?: return emptyList()
            val required = readRequired(definition)
            return properties.map { (name, schema) ->
                GenUiProp(
                    name = name,
                    kind = readKind(schema, componentNames, actionNames),
                    allowedValues = readEnum(schema),
                    required = name in required,
                    default = (schema as? JsonObject)?.get("default")?.let(::readDefault),
                )
            }
        }

        internal fun readKind(
            schema: JsonElement,
            componentNames: List<String>,
            actionNames: Set<String>,
        ): GenUiPropKind {
            val obj = schema as? JsonObject ?: return GenUiPropKind.Any
            return kindForType(obj, componentNames, actionNames) ?: kindForRefs(obj, componentNames, actionNames)
        }

        /** The five JSON Schema types the language gives meaning to; null leaves `$ref`/`anyOf` to decide. */
        private fun kindForType(
            obj: JsonObject,
            componentNames: List<String>,
            actionNames: Set<String>,
        ): GenUiPropKind? =
            when (obj.stringOrNull("type")) {
                "string" -> GenUiPropKind.Text
                "number", "integer" -> GenUiPropKind.Number
                "boolean" -> GenUiPropKind.Boolean
                "object" -> GenUiPropKind.Map
                "array" ->
                    GenUiPropKind.Collection(
                        obj.objOrNull("items")?.let { readKind(it, componentNames, actionNames) },
                    )
                else -> null
            }

        private fun kindForRefs(
            obj: JsonObject,
            componentNames: List<String>,
            actionNames: Set<String>,
        ): GenUiPropKind {
            val reference = obj.stringOrNull("\$ref")?.substringAfterLast('/')
            if (reference != null) return referenceKind(reference, componentNames, actionNames)
            val refs =
                obj
                    .arrOrNull("anyOf")
                    .orEmpty()
                    .mapNotNull { option -> (option as? JsonObject)?.stringOrNull("\$ref")?.substringAfterLast('/') }
            return when {
                refs.isEmpty() -> GenUiPropKind.Any
                refs.all { it in componentNames } -> GenUiPropKind.ComponentSlot
                refs.all { it in actionNames } -> GenUiPropKind.ActionSlot
                else -> GenUiPropKind.Any
            }
        }

        private fun referenceKind(
            name: String,
            componentNames: List<String>,
            actionNames: Set<String>,
        ): GenUiPropKind =
            when {
                name in componentNames -> GenUiPropKind.ComponentSlot
                name in actionNames -> GenUiPropKind.ActionSlot
                else -> GenUiPropKind.Any
            }

        internal fun readEnum(schema: JsonElement): Set<String>? =
            (schema as? JsonObject)
                ?.arrOrNull("enum")
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
                ?.toSet()

        internal fun readDefault(element: JsonElement): GenUiValue =
            when (element) {
                is JsonObject -> GenUiValue.Obj(element.mapValues { readDefault(it.value) })
                is JsonArray -> GenUiValue.Arr(element.map(::readDefault))
                is JsonPrimitive ->
                    when {
                        element.isString -> GenUiValue.Str(element.content)
                        element.booleanOrNull != null -> GenUiValue.Bool(element.booleanOrNull == true)
                        element.doubleOrNull != null -> GenUiValue.Num(element.doubleOrNull ?: 0.0)
                        else -> GenUiValue.Null
                    }
            }
    }
}

/** One schema entry: its props in positional order and the ones a program must supply. */
internal class GenUiComponent internal constructor(
    val name: String,
    val props: List<GenUiProp>,
    val requiredProps: Set<String>,
)

internal class GenUiProp internal constructor(
    val name: String,
    val kind: GenUiPropKind,
    val allowedValues: Set<String>? = null,
    val required: Boolean = false,
    val default: GenUiValue? = null,
)

/** What a prop accepts, derived once from the schema so parsing and validation cannot disagree. */
internal sealed interface GenUiPropKind {
    data object Text : GenUiPropKind

    data object Number : GenUiPropKind

    data object Boolean : GenUiPropKind

    data object Map : GenUiPropKind

    /** A list; [element] is null when the schema leaves `items` open. */
    data class Collection(
        val element: GenUiPropKind?,
    ) : GenUiPropKind

    /** A single component. */
    data object ComponentSlot : GenUiPropKind

    /** An action or action list; actions are not evaluated yet, so the value is passed through. */
    data object ActionSlot : GenUiPropKind

    data object Any : GenUiPropKind
}

internal fun JsonElement.obj(what: String): JsonObject =
    this as? JsonObject ?: error("Expected a JSON object for $what")

internal fun JsonObject.objOrNull(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arrOrNull(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
