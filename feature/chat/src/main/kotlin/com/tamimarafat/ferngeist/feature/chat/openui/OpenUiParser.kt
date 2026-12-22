package com.tamimarafat.ferngeist.feature.chat.openui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

private const val MAX_SERIES = 12
private const val MAX_POINTS = 200
private const val MAX_REPLIES = 8
private const val KEY_TITLE = "title"
private const val KEY_NAME = "name"
private const val KEY_LABEL = "label"

/** True when a fenced code block's info string names the inline UI language. */
internal fun isOpenUiFence(info: String?): Boolean =
    info?.trim()?.substringBefore(' ')?.equals("openui", ignoreCase = true) == true

/** Parses one fenced `openui` body into every supported component, or an empty list on bad input. */
internal fun parseOpenUi(raw: String): List<OpenUiComponent> {
    val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
    return when (root) {
        is JsonArray -> root.mapNotNull(::parseComponent)
        is JsonObject -> parseRootObject(root)
        else -> emptyList()
    }
}

private fun parseRootObject(root: JsonObject): List<OpenUiComponent> {
    val nested = root.arrayValue("components", "blocks") ?: root.directComponentArray()
    if (nested != null) return nested.mapNotNull(::parseComponent)
    return listOfNotNull(parseComponent(root))
}

/** `items` is only a component list when its entries actually identify components. */
private fun JsonObject.directComponentArray(): JsonArray? {
    val items = arrayValue("items") ?: return null
    val allTyped =
        items.all { item ->
            item is JsonObject && item.stringValue("type", "component") != null
        }
    return items.takeIf { allTyped }
}

private fun parseComponent(element: JsonElement): OpenUiComponent? {
    val obj = element as? JsonObject ?: return null
    val type = obj.stringValue("type", "component")?.lowercase()
    val chartType = obj.stringValue("chart", "chartType", "chart_type")?.lowercase()
    return when {
        type?.contains("arch") == true ||
            type?.contains("map") == true ||
            obj.arrayValue("modules", "nodes") != null -> parseArchitecture(obj)

        type?.contains("suggest") == true ||
            type?.contains("repl") == true ||
            obj.arrayValue("replies", "suggestions", "actions") != null -> parseSuggestedReplies(obj)

        type?.contains("chart") == true ||
            type == "line" ||
            type == "bar" ||
            chartType != null ||
            obj.arrayValue("series", "values", "data") != null -> parseChart(obj, type)

        else -> null
    }
}

private fun parseChart(
    obj: JsonObject,
    type: String?,
): OpenUiComponent.Chart? {
    val labels = obj.chartLabels()
    val rawSeries = obj.arrayValue("series")
    val series =
        if (rawSeries != null) {
            rawSeries.mapIndexedNotNull { index, element ->
                parseSeries(element, "Series ${index + 1}", labels)
            }
        } else {
            listOfNotNull(parseFlatSeries(obj, labels))
        }
    if (series.isEmpty()) return null
    return OpenUiComponent.Chart(
        title = obj.stringValue(KEY_TITLE, KEY_NAME),
        kind = chartKind(obj, type),
        series = series.take(MAX_SERIES),
        unit = obj.stringValue("unit", "units", "yUnit", "y_unit"),
    )
}

private fun chartKind(
    obj: JsonObject,
    type: String?,
): OpenUiChartKind {
    val raw = obj.stringValue("chart", "chartType", "chart_type", "kind") ?: type
    return if (raw?.contains("bar", ignoreCase = true) == true) OpenUiChartKind.BAR else OpenUiChartKind.LINE
}

private fun JsonObject.chartLabels(): List<String>? =
    arrayValue("labels")?.mapIndexed { index, element -> element.asLabel(indexLabel(index)) }

private fun parseFlatSeries(
    obj: JsonObject,
    labels: List<String>?,
): OpenUiSeries? {
    val name = obj.stringValue(KEY_TITLE, KEY_NAME) ?: "Series 1"
    val pointsElement = obj["values"] ?: obj["data"] ?: return null
    val points = parsePoints(obj, pointsElement, labels)
    return points.takeIf { it.isNotEmpty() }?.let { OpenUiSeries(name, it) }
}

private fun parseSeries(
    element: JsonElement,
    defaultName: String,
    labels: List<String>?,
): OpenUiSeries? {
    if (element is JsonArray) {
        val points = parsePoints(null, element, labels)
        return points.takeIf { it.isNotEmpty() }?.let { OpenUiSeries(defaultName, it) }
    }
    val obj = element as? JsonObject ?: return null
    val name = obj.stringValue(KEY_NAME, KEY_LABEL, KEY_TITLE, "id") ?: defaultName
    val seriesLabels = obj.chartLabels() ?: labels
    val pointsElement =
        obj["points"] ?: obj["values"] ?: obj["data"] ?: obj["y"] ?: return null
    val points = parsePoints(obj, pointsElement, seriesLabels)
    return points.takeIf { it.isNotEmpty() }?.let { OpenUiSeries(name, it) }
}

private fun parsePoints(
    series: JsonObject?,
    pointsElement: JsonElement,
    labels: List<String>?,
): List<OpenUiPoint> {
    if (pointsElement !is JsonArray) return emptyList()
    // `x` and `y` arrays are a common compact shape for one series.
    val xs = series?.arrayValue("x")
    if (xs != null) {
        return pointsElement
            .mapIndexedNotNull { index, value ->
                val numeric = value.asDoubleOrNull() ?: return@mapIndexedNotNull null
                val label =
                    xs.getOrNull(index)?.asLabel(indexLabel(index)) ?: labels?.getOrNull(index) ?: indexLabel(index)
                OpenUiPoint(label, numeric)
            }.take(MAX_POINTS)
    }
    return pointsElement
        .mapIndexedNotNull { index, element ->
            parsePoint(element, index, labels)
        }.take(MAX_POINTS)
}

private fun parsePoint(
    element: JsonElement,
    index: Int,
    labels: List<String>?,
): OpenUiPoint? =
    when (element) {
        is JsonObject -> {
            val label =
                element.stringValue(KEY_LABEL, "x", KEY_NAME, "category", "time")
                    ?: labels?.getOrNull(index)
                    ?: indexLabel(index)
            element.doubleValue("value", "y", "v", "amount")?.let { OpenUiPoint(label, it) }
        }

        is JsonArray ->
            element.takeIf { it.size >= 2 }?.let { pair ->
                pair[1].asDoubleOrNull()?.let { value ->
                    OpenUiPoint(pair[0].asTextOrNull() ?: labels?.getOrNull(index) ?: indexLabel(index), value)
                }
            }

        else -> element.asDoubleOrNull()?.let { OpenUiPoint(labels?.getOrNull(index) ?: indexLabel(index), it) }
    }

private fun indexLabel(index: Int): String = "${index + 1}"

private fun parseSuggestedReplies(obj: JsonObject): OpenUiComponent.SuggestedReplies? {
    val raw = obj.arrayValue("replies", "suggestions", "actions", "chips") ?: return null
    val replies =
        raw
            .mapNotNull { element ->
                val text =
                    if (element is JsonObject) {
                        element.stringValue("text", "label", "value", "title")
                    } else {
                        element.asTextOrNull()
                    }
                text?.trim()?.takeIf(String::isNotEmpty)
            }.distinct()
            .take(MAX_REPLIES)
    return replies.takeIf { it.isNotEmpty() }?.let(OpenUiComponent::SuggestedReplies)
}
