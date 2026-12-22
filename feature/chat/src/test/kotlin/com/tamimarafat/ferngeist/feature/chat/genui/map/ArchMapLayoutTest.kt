package com.tamimarafat.ferngeist.feature.chat.genui.map

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The layering the outline draws. A cycle must terminate, every node must land on exactly one
 * layer, and equal input must always layer the same way — a drifting order is a map that reads
 * differently on every scroll.
 */
class ArchMapLayoutTest {
    @Test
    fun layout_chain_putsEachNodeOnItsOwnLayer() {
        val layout = layout(listOf(node("a"), node("b"), node("c")), listOf(edge("a", "b"), edge("b", "c")))

        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c")), layout.layerIds())
    }

    @Test
    fun layout_diamond_putsTheJoinOnTheLastLayer() {
        val nodes = listOf(node("a"), node("b"), node("c"), node("d"))
        val edges = listOf(edge("a", "b"), edge("a", "c"), edge("b", "d"), edge("c", "d"))

        assertEquals(listOf(listOf("a"), listOf("b", "c"), listOf("d")), layout(nodes, edges).layerIds())
    }

    @Test
    fun layout_disconnectedComponents_startOnLayerZero() {
        val nodes = listOf(node("a"), node("b"), node("c"), node("d"))
        val edges = listOf(edge("a", "b"), edge("c", "d"))

        assertEquals(listOf(listOf("a", "c"), listOf("b", "d")), layout(nodes, edges).layerIds())
    }

    @Test
    fun layout_twoNodeCycle_terminatesAndKeepsBothBackEdges() {
        val result = layout(listOf(node("a"), node("b")), listOf(edge("a", "b"), edge("b", "a")))

        assertEquals(listOf(listOf("a"), listOf("b")), result.layerIds())
        assertEquals(listOf("b"), result.outgoing.getValue("a").map { it.to })
        assertEquals(listOf("a"), result.incoming.getValue("b").map { it.from })
    }

    @Test
    fun layout_sameInput_layersTheSameWay() {
        val nodes = listOf(node("a"), node("b"), node("c"), node("d"))
        val edges = listOf(edge("a", "c"), edge("b", "c"), edge("c", "d"), edge("d", "a"))

        assertEquals(layout(nodes, edges).layerIds(), layout(nodes, edges).layerIds())
    }

    @Test
    fun layout_inputOrderBreaksTiesWithinALayer() {
        val nodes = listOf(node("c"), node("a"), node("b"))

        assertEquals(listOf(listOf("c", "a"), listOf("b")), layout(nodes, listOf(edge("a", "b"))).layerIds())
    }

    @Test
    fun layout_cycleOverAChain_drawsEveryNodeExactlyOnce() {
        val nodes = (0 until 8).map { node("n$it") }
        val edges = (0 until 7).map { edge("n$it", "n${it + 1}") } + edge("n7", "n0")

        val ids = layout(nodes, edges).layers.flatten().map { it.id }

        assertEquals(nodes.map { it.id }.toSet(), ids.toSet())
        assertEquals(ids.size, ids.distinct().size)
    }

    @Test
    fun relationText_namesTheTargetLabelAndTheEdgeLabel() {
        val labels = mapOf("chat" to "feature/chat")

        assertEquals("→ feature/chat (hosts)", edge("app", "chat", "hosts").relationText("app", labels))
        assertEquals("→ chat", edge("app", "chat").relationText("app", emptyMap()))
    }

    private fun layout(
        nodes: List<ArchNode>,
        edges: List<ArchEdge>,
    ): ArchMapLayout = layoutArchMap(nodes, edges)

    private fun ArchMapLayout.layerIds(): List<List<String>> = layers.map { layer -> layer.map { it.id } }

    private fun node(
        id: String,
        label: String = id,
    ): ArchNode = ArchNode(id, label, "note $id", null)

    private fun edge(
        from: String,
        to: String,
        label: String? = null,
    ): ArchEdge = ArchEdge(from, to, label)
}
