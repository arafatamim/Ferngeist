package com.tamimarafat.ferngeist.feature.chat.genui.map

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue

// Provisional limits from the design's Stage 1; changed only with evidence from agent runs.
internal const val MAX_MAP_SOURCE_BYTES = 4 * 1024
internal const val MAX_MAP_NODES = 8
internal const val MAX_MAP_EDGES = 12
internal const val MAX_MAP_TITLE_CHARS = 60
internal const val MAX_MAP_ID_CHARS = 24
internal const val MAX_MAP_LABEL_CHARS = 32
internal const val MAX_MAP_NOTE_CHARS = 80
internal const val MAX_MAP_EDGE_LABEL_CHARS = 24
internal const val MAX_MAP_PATH_CHARS = 120

/** A validated node. [path] is null when the fence omitted it or it failed the shape check. */
internal data class ArchNode(
    val id: String,
    val label: String,
    val note: String,
    val path: String?,
)

/** A drawn relation, `from` calls or depends on `to`. */
internal data class ArchEdge(
    val from: String,
    val to: String,
    val label: String?,
)

internal data class ArchMapData(
    val title: String,
    val nodes: List<ArchNode>,
    val edges: List<ArchEdge>,
)

/** Why an `ArchMap` draws nothing. The catalogue sees arrays; the nested shape is checked here. */
internal enum class ArchMapFailure {
    SOURCE_TOO_LARGE,
    TOO_MANY_NODES,
    TOO_MANY_EDGES,
    FIELD_TOO_LONG,
    MALFORMED,
    DUPLICATE_ID,
    UNKNOWN_ENDPOINT,
    EMPTY,
}

internal sealed interface ArchMapParse {
    data class Valid(
        val map: ArchMapData,
    ) : ArchMapParse

    data class Invalid(
        val failure: ArchMapFailure,
    ) : ArchMapParse
}

/** The line logged once per map; the composable only writes it. */
internal val ArchMapParse.logOutcome: String
    get() =
        when (this) {
            is ArchMapParse.Valid -> "archmap_ok"
            is ArchMapParse.Invalid -> "archmap_invalid"
        }

/**
 * Applies the shape and limits a catalogue cannot express to the raw arrays the interpreter passed.
 * A broken edge rejects the whole map: drawing the rest would show a map that is subtly wrong.
 */
internal fun parseArchMap(
    title: String,
    nodes: List<OpenUIValue>,
    edges: List<OpenUIValue>,
): ArchMapParse {
    val decodedNodes = nodes.map(::decodeNode)
    val decodedEdges = edges.map(::decodeEdge)
    val keptNodes = decodedNodes.filterNotNull()
    val keptEdges = decodedEdges.filterNotNull()
    val ids = keptNodes.mapTo(HashSet()) { it.id }
    val failure =
        limitFailure(title, nodes, edges)
            ?: when {
                decodedNodes.any { it == null } -> ArchMapFailure.MALFORMED
                keptNodes.any { it.fieldsTooLong() } -> ArchMapFailure.FIELD_TOO_LONG
                ids.size != keptNodes.size -> ArchMapFailure.DUPLICATE_ID
                decodedEdges.any { it == null } -> ArchMapFailure.MALFORMED
                keptEdges.any { it.labelTooLong() } -> ArchMapFailure.FIELD_TOO_LONG
                keptEdges.any { it.from !in ids || it.to !in ids } -> ArchMapFailure.UNKNOWN_ENDPOINT
                else -> null
            }
    if (failure != null) return ArchMapParse.Invalid(failure)
    // Self-loops carry no information; a repeated edge is the same relation written twice.
    val drawn = keptEdges.filter { it.from != it.to }.distinctBy { Triple(it.from, it.to, it.label) }
    return ArchMapParse.Valid(ArchMapData(title, keptNodes, drawn))
}

/** The declared caps, checked before the nested shape: what the map as a whole may hold. */
private fun limitFailure(
    title: String,
    nodes: List<OpenUIValue>,
    edges: List<OpenUIValue>,
): ArchMapFailure? =
    when {
        nodes.isEmpty() -> ArchMapFailure.EMPTY
        nodes.size > MAX_MAP_NODES -> ArchMapFailure.TOO_MANY_NODES
        edges.size > MAX_MAP_EDGES -> ArchMapFailure.TOO_MANY_EDGES
        title.length > MAX_MAP_TITLE_CHARS -> ArchMapFailure.FIELD_TOO_LONG
        else -> null
    }

/** One node, or null for anything a fence may stream: a non-object, a missing key, a wrong type. */
private fun decodeNode(value: OpenUIValue): ArchNode? {
    val obj = value as? OpenUIObject ?: return null
    val id = obj.stringField("id")?.takeIf { it.isNotBlank() }
    val label = obj.stringField("label")?.takeIf { it.isNotBlank() }
    val note = obj.stringField("note")?.takeIf { it.isNotBlank() }
    if (id == null || label == null || note == null) return null
    return ArchNode(id, label, note, obj.stringField("path")?.let(::validPath))
}

/** One edge, or null for a missing or non-string endpoint; its label is optional. */
private fun decodeEdge(value: OpenUIValue): ArchEdge? {
    val obj = value as? OpenUIObject ?: return null
    val from = obj.stringField("from")?.takeIf { it.isNotBlank() } ?: return null
    val to = obj.stringField("to")?.takeIf { it.isNotBlank() } ?: return null
    return ArchEdge(from, to, obj.stringField("label")?.takeIf { it.isNotBlank() })
}

private fun OpenUIObject.stringField(key: String): String? = this[key]?.stringOrNull()

private fun ArchNode.fieldsTooLong(): Boolean =
    id.length > MAX_MAP_ID_CHARS || label.length > MAX_MAP_LABEL_CHARS || note.length > MAX_MAP_NOTE_CHARS

private fun ArchEdge.labelTooLong(): Boolean = (label?.length ?: 0) > MAX_MAP_EDGE_LABEL_CHARS

private val uriScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]+:")
private val driveRoot = Regex("""^[A-Za-z]:[\\/]""")

/**
 * The path a node may offer to open, or null when it could escape the workspace: a scheme, an
 * absolute path, a query, a fragment, a backslash or a `..` segment. Existence is the loader's job.
 */
private fun validPath(raw: String): String? =
    raw.takeIf {
        it.isNotBlank() &&
            it.length <= MAX_MAP_PATH_CHARS &&
            !it.startsWith('/') &&
            !it.startsWith('~') &&
            !uriScheme.containsMatchIn(it) &&
            !driveRoot.containsMatchIn(it) &&
            '\\' !in it &&
            '?' !in it &&
            '#' !in it &&
            it.split('/').none { segment -> segment == ".." }
    }
