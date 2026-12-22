package com.tamimarafat.ferngeist.feature.chat.openui

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private const val MAX_MODULES = 40

/** Parses an architecture-map object: modules plus explicit and `dependsOn`-style relations. */
internal fun parseArchitecture(obj: JsonObject): OpenUiComponent.Architecture? {
    val rawModules = obj.arrayValue("modules", "nodes", "parts") ?: return null
    val modules = rawModules.mapIndexedNotNull { index, element -> parseModule(index, element) }.take(MAX_MODULES)
    if (modules.isEmpty()) return null
    val explicit =
        obj.arrayValue("relations", "edges", "links").orEmpty().mapNotNull { parseRelation(it, modules) }
    val inferred =
        rawModules
            .mapIndexedNotNull { index, element ->
                val moduleObj = element as? JsonObject ?: return@mapIndexedNotNull null
                val module = parseModule(index, moduleObj) ?: return@mapIndexedNotNull null
                val dependencyArray =
                    moduleObj.arrayValue("dependsOn", "depends_on", "uses", "dependencies", "deps")
                        ?: return@mapIndexedNotNull null
                dependencyArray.mapNotNull { dependency ->
                    val target = dependency.asTextOrNull() ?: return@mapNotNull null
                    OpenUiRelation(module.id, resolveModuleId(target, modules), "uses")
                }
            }.flatten()
    val relations = (explicit + inferred).distinctBy { Triple(it.from, it.to, it.label) }
    return OpenUiComponent.Architecture(
        title = obj.stringValue("title", "name"),
        modules = modules,
        relations = relations,
    )
}

private fun parseModule(
    index: Int,
    element: JsonElement,
): OpenUiModule? {
    if (element !is JsonObject) {
        val name = element.asTextOrNull() ?: return null
        return OpenUiModule(id = name, name = name)
    }
    val name = element.stringValue("name", "label", "title", "id") ?: "Module ${index + 1}"
    val id = element.stringValue("id") ?: name
    return OpenUiModule(
        id = id,
        name = name,
        file = element.stringValue("file", "path", "source"),
        why = element.stringValue("why", "reason", "summary", "description"),
        line = element.intValue("line", "lineNumber", "line_number"),
    )
}

private fun parseRelation(
    element: JsonElement,
    modules: List<OpenUiModule>,
): OpenUiRelation? {
    val obj = element as? JsonObject ?: return null
    val from = obj.stringValue("from", "source", "fromId", "from_id") ?: return null
    val to = obj.stringValue("to", "target", "toId", "to_id") ?: return null
    return OpenUiRelation(
        from = resolveModuleId(from, modules),
        to = resolveModuleId(to, modules),
        label = obj.stringValue("label", "relation", "kind", "type"),
    )
}

private fun resolveModuleId(
    raw: String,
    modules: List<OpenUiModule>,
): String {
    val value = raw.trim()
    val match =
        modules.firstOrNull { it.id.equals(value, ignoreCase = true) }
            ?: modules.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: modules.firstOrNull { it.file.equals(value, ignoreCase = true) }
            ?: modules.firstOrNull { it.file?.endsWith("/$value") == true }
    return match?.id ?: value
}
