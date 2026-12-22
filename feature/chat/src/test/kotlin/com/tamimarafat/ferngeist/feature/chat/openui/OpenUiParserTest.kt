package com.tamimarafat.ferngeist.feature.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiParserTest {
    @Test
    fun `chart json parses title kind unit series and points`() {
        val components =
            parseOpenUi(
                """
                {
                  "type": "chart",
                  "chart": "bar",
                  "title": "Benchmark runs",
                  "unit": "ms",
                  "series": [
                    {"name": "v1.8.4", "points": [{"label": "p50", "value": 12.5}, {"label": "p95", "value": 31}]},
                    {"name": "v1.8.5", "points": [{"label": "p50", "value": 9}, {"label": "p95", "value": 24.25}]}
                  ]
                }
                """.trimIndent(),
            )

        val chart = components.single() as OpenUiComponent.Chart
        assertEquals("Benchmark runs", chart.title)
        assertEquals(OpenUiChartKind.BAR, chart.kind)
        assertEquals("ms", chart.unit)
        assertEquals(listOf("v1.8.4", "v1.8.5"), chart.series.map { it.name })
        assertEquals(
            listOf("p50", "p95"),
            chart.series
                .first()
                .points
                .map { it.label },
        )
        assertEquals(
            12.5,
            chart.series
                .first()
                .points
                .first()
                .value,
            0.0,
        )
    }

    @Test
    fun `chart accepts compact values and x y shapes`() {
        val flat =
            parseOpenUi(
                """
                {"type":"chart","chart":"line","labels":["a","b"],"values":[1,2]}
                """.trimIndent(),
            ).single() as OpenUiComponent.Chart
        assertEquals(
            listOf("a", "b"),
            flat.series
                .single()
                .points
                .map { it.label },
        )
        assertEquals(
            listOf(1.0, 2.0),
            flat.series
                .single()
                .points
                .map { it.value },
        )

        val xAndY =
            parseOpenUi(
                """
                {"type":"chart","series":[{"name":"run","x":["x1","x2"],"y":[3,4]}]}
                """.trimIndent(),
            ).single() as OpenUiComponent.Chart
        assertEquals(
            listOf("x1", "x2"),
            xAndY.series
                .single()
                .points
                .map { it.label },
        )
        assertEquals(
            listOf(3.0, 4.0),
            xAndY.series
                .single()
                .points
                .map { it.value },
        )
    }

    @Test
    fun `architecture json parses modules relations and inferred dependencies`() {
        val components =
            parseOpenUi(
                """
                {
                  "type": "architecture",
                  "title": "Touched modules",
                  "modules": [
                    {"id": "chat", "name": "Chat UI", "file": "feature/chat/MessageBubble.kt", "why": "renders the block", "line": 42},
                    {"id": "bridge", "name": "ACP bridge", "file": "acp-bridge/SessionBridge.kt", "dependsOn": ["chat"]}
                  ],
                  "relations": [{"from": "chat", "to": "bridge", "label": "reads"}]
                }
                """.trimIndent(),
            )

        val map = components.single() as OpenUiComponent.Architecture
        assertEquals("Touched modules", map.title)
        assertEquals(listOf("Chat UI", "ACP bridge"), map.modules.map { it.name })
        assertEquals(42, map.modules.first().line)
        assertTrue(map.relations.any { it.from == "chat" && it.to == "bridge" && it.label == "reads" })
        assertTrue(map.relations.any { it.from == "bridge" && it.to == "chat" && it.label == "uses" })
    }

    @Test
    fun `suggested replies keep order and drop blanks and duplicates`() {
        val components =
            parseOpenUi(
                """
                {"type":"suggested_replies","replies":["Compare by p95","", "Show only v1.8.5", "Compare by p95"]}
                """.trimIndent(),
            )

        val replies = components.single() as OpenUiComponent.SuggestedReplies
        assertEquals(listOf("Compare by p95", "Show only v1.8.5"), replies.replies)
    }

    @Test
    fun `combined components json parses in order`() {
        val components =
            parseOpenUi(
                """
                {"components":[
                  {"type":"chart","title":"Runs","series":[{"name":"A","points":[{"label":"p50","value":10}]}]},
                  {"type":"architecture","modules":[{"id":"ui","name":"UI"}]},
                  {"type":"suggested_replies","replies":["Compare by p95"]}
                ]}
                """.trimIndent(),
            )

        assertEquals(3, components.size)
        assertTrue(components[0] is OpenUiComponent.Chart)
        assertTrue(components[1] is OpenUiComponent.Architecture)
        assertTrue(components[2] is OpenUiComponent.SuggestedReplies)
    }

    @Test
    fun `invalid json and unsupported component types render nothing`() {
        assertTrue(parseOpenUi("not json").isEmpty())
        assertTrue(parseOpenUi("""{"type":"unknown","value":1}""").isEmpty())
        assertTrue(parseOpenUi("""{"type":"chart","series":[]}""").isEmpty())
        assertTrue(parseOpenUi("""{"type":"architecture","modules":[]}""").isEmpty())
        assertTrue(parseOpenUi("""{"type":"suggested_replies","replies":[""]}""").isEmpty())
    }

    @Test
    fun `openui fence matches only the openui language token`() {
        assertTrue(isOpenUiFence("openui"))
        assertTrue(isOpenUiFence("OpenUI title=bench"))
        assertTrue(isOpenUiFence(" openui "))
        assertEquals(false, isOpenUiFence("openui2"))
        assertEquals(false, isOpenUiFence("json"))
        assertEquals(false, isOpenUiFence(null))
    }
}
