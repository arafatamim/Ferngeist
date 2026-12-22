package com.tamimarafat.ferngeist.feature.chat.genui.map

import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shape and limits the catalogue cannot express. A map that breaks a rule draws nothing:
 * silently dropping the offending node or edge would draw a map that is subtly wrong.
 */
class ArchMapDataTest {
    @Test
    fun parse_aValidMap_keepsNodeAndEdgeOrder() {
        val result =
            parse(
                nodes =
                    listOf(
                        node("app", "app", "hosts the checkout", "app/build.gradle.kts"),
                        node("chat", "feature/chat", "owns the sheet"),
                    ),
                edges = listOf(edge("app", "chat", "hosts")),
            )

        val expected =
            ArchMapData(
                title = "Checkout change",
                nodes =
                    listOf(
                        ArchNode("app", "app", "hosts the checkout", "app/build.gradle.kts"),
                        ArchNode("chat", "feature/chat", "owns the sheet", null),
                    ),
                edges = listOf(ArchEdge("app", "chat", "hosts")),
            )
        assertEquals(ArchMapParse.Valid(expected), result)
    }

    @Test
    fun parse_aMapWithoutEdges_isValid() {
        val result = parse(nodes = listOf(node("app")), edges = emptyList()) as ArchMapParse.Valid

        assertEquals(emptyList<ArchEdge>(), result.map.edges)
    }

    @Test
    fun parse_everyLimitReached_isValid() {
        val ids = (0 until MAX_MAP_NODES).map { "n$it".padEnd(MAX_MAP_ID_CHARS, 'x') }
        val nodes =
            ids.mapIndexed { index, id ->
                node(
                    id = id,
                    label = "l$index".padEnd(MAX_MAP_LABEL_CHARS, 'x'),
                    note = "n$index".padEnd(MAX_MAP_NOTE_CHARS, 'x'),
                    path = "a.kt".padEnd(MAX_MAP_PATH_CHARS, 'b'),
                )
            }
        val edges =
            (0 until MAX_MAP_EDGES).map { index ->
                edge(
                    ids[index % ids.size],
                    ids[(index + 1) % ids.size],
                    "e$index".padEnd(MAX_MAP_EDGE_LABEL_CHARS, 'y'),
                )
            }

        assertTrue(parse(title = "t".repeat(MAX_MAP_TITLE_CHARS), nodes = nodes, edges = edges) is ArchMapParse.Valid)
    }

    @Test
    fun parse_noNodes_failsAsEmpty() {
        assertInvalid(ArchMapFailure.EMPTY, parse(nodes = emptyList()))
    }

    @Test
    fun parse_moreNodesThanTheLimit_failsAsTooManyNodes() {
        val nodes = (0..MAX_MAP_NODES).map { node("n$it") }

        assertInvalid(ArchMapFailure.TOO_MANY_NODES, parse(nodes = nodes))
    }

    @Test
    fun parse_moreEdgesThanTheLimit_failsAsTooManyEdges() {
        val edges = (0..MAX_MAP_EDGES).map { edge("app", "chat") }

        assertInvalid(ArchMapFailure.TOO_MANY_EDGES, parse(nodes = listOf(node("app"), node("chat")), edges = edges))
    }

    @Test
    fun parse_titleOverItsLimit_failsAsFieldTooLong() {
        assertInvalid(
            ArchMapFailure.FIELD_TOO_LONG,
            parse(title = "t".repeat(MAX_MAP_TITLE_CHARS + 1), nodes = listOf(node("app"))),
        )
    }

    @Test
    fun parse_nodeFieldOverItsLimit_failsAsFieldTooLong() {
        assertInvalid(ArchMapFailure.FIELD_TOO_LONG, parse(nodes = listOf(node(id = "i".repeat(MAX_MAP_ID_CHARS + 1)))))
        assertInvalid(
            ArchMapFailure.FIELD_TOO_LONG,
            parse(
                nodes =
                    listOf(
                        node(
                            label =
                                "l".repeat(
                                    MAX_MAP_LABEL_CHARS + 1,
                                ),
                        ),
                    ),
            ),
        )
        assertInvalid(
            ArchMapFailure.FIELD_TOO_LONG,
            parse(nodes = listOf(node(note = "n".repeat(MAX_MAP_NOTE_CHARS + 1)))),
        )
    }

    @Test
    fun parse_edgeLabelOverItsLimit_failsAsFieldTooLong() {
        val edges = listOf(edge("app", "chat", "l".repeat(MAX_MAP_EDGE_LABEL_CHARS + 1)))

        assertInvalid(ArchMapFailure.FIELD_TOO_LONG, parse(nodes = listOf(node("app"), node("chat")), edges = edges))
    }

    @Test
    fun parse_nodeMissingOrBlankOrNonStringField_failsAsMalformed() {
        assertInvalid(ArchMapFailure.MALFORMED, parse(nodes = listOf(node(id = null))))
        assertInvalid(ArchMapFailure.MALFORMED, parse(nodes = listOf(node(label = " "))))
        assertInvalid(ArchMapFailure.MALFORMED, parse(nodes = listOf(node(note = 7))))
        assertInvalid(ArchMapFailure.MALFORMED, parse(nodes = listOf(OpenUIValue.of("app"))))
    }

    @Test
    fun parse_edgeMissingOrBlankEndpoint_failsAsMalformed() {
        assertInvalid(ArchMapFailure.MALFORMED, parse(edges = listOf(edge(from = null))))
        assertInvalid(ArchMapFailure.MALFORMED, parse(edges = listOf(edge(to = " ")), nodes = listOf(node("app"))))
    }

    @Test
    fun parse_duplicateNodeId_failsAsDuplicateId() {
        assertInvalid(ArchMapFailure.DUPLICATE_ID, parse(nodes = listOf(node("app"), node("app", "other"))))
    }

    @Test
    fun parse_edgeToAnUndeclaredNode_rejectsTheWholeMap() {
        val edges = listOf(edge("app", "missing"))

        assertInvalid(ArchMapFailure.UNKNOWN_ENDPOINT, parse(nodes = listOf(node("app")), edges = edges))
    }

    @Test
    fun parse_selfLoop_dropsThatEdgeOnly() {
        val edges = listOf(edge("app", "app"), edge("app", "chat", "hosts"))
        val result = parse(nodes = listOf(node("app"), node("chat")), edges = edges) as ArchMapParse.Valid

        assertEquals(listOf(ArchEdge("app", "chat", "hosts")), result.map.edges)
    }

    @Test
    fun parse_duplicateEdge_keepsTheFirst() {
        val edges = listOf(edge("app", "chat", "hosts"), edge("app", "chat", "hosts"), edge("app", "chat", "calls"))
        val result = parse(nodes = listOf(node("app"), node("chat")), edges = edges) as ArchMapParse.Valid

        assertEquals(listOf(ArchEdge("app", "chat", "hosts"), ArchEdge("app", "chat", "calls")), result.map.edges)
    }

    @Test
    fun parse_repoRelativePath_keepsIt() {
        val result = parse(nodes = listOf(node(path = "feature/chat/src/App.kt"))) as ArchMapParse.Valid

        assertEquals(
            "feature/chat/src/App.kt",
            result.map.nodes
                .single()
                .path,
        )
    }

    @Test
    fun parse_pathThatCouldEscapeOrIsNotAFile_dropsOnlyThePath() {
        val rejected =
            listOf(
                "/etc/passwd",
                "~/notes",
                "C:/Windows",
                "https://example.com/x",
                "src/../secret",
                "src\\main",
                "app/build.gradle.kts?raw",
                "app#fragment",
                " ",
                "a".repeat(MAX_MAP_PATH_CHARS + 1),
            )

        rejected.forEach { path ->
            val result = parse(nodes = listOf(node(path = path))) as ArchMapParse.Valid
            assertEquals("path kept: $path", 1, result.map.nodes.size)
            assertNull(
                "path kept: $path",
                result.map.nodes
                    .single()
                    .path,
            )
        }
    }

    @Test
    fun parse_logOutcome_namesTheMapLogEvent() {
        assertEquals("archmap_ok", parse(nodes = listOf(node("app"))).logOutcome)
        assertEquals("archmap_invalid: malformed", parse(nodes = listOf(node(id = null))).logOutcome)
    }

    private fun assertInvalid(
        failure: ArchMapFailure,
        result: ArchMapParse,
    ) {
        assertEquals(ArchMapParse.Invalid(failure), result)
    }

    /** The same path the component takes: raw props in, the shape result out. */
    private fun parse(
        title: String = "Checkout change",
        nodes: List<OpenUIValue> = listOf(node("app")),
        edges: List<OpenUIValue> = emptyList(),
    ): ArchMapParse = parseArchMap(title, nodes, edges)

    /** A node object; a null field is omitted, a non-string field keeps its JSON type. */
    private fun node(
        id: Any? = "app",
        label: Any? = "app",
        note: Any? = "why it matters",
        path: Any? = null,
    ): OpenUIValue = objectOf("id" to id, "label" to label, "note" to note, "path" to path)

    private fun edge(
        from: Any? = "app",
        to: Any? = "chat",
        label: Any? = null,
    ): OpenUIValue = objectOf("from" to from, "to" to to, "label" to label)

    private fun objectOf(vararg fields: Pair<String, Any?>): OpenUIValue =
        OpenUIObject(
            fields.mapNotNull { (key, value) ->
                value?.let { key to valueOf(it) }
            },
        )

    private fun valueOf(value: Any): OpenUIValue =
        when (value) {
            is String -> OpenUIValue.of(value)
            is Int -> OpenUIValue.of(value)
            else -> error("unsupported test value: $value")
        }
}
