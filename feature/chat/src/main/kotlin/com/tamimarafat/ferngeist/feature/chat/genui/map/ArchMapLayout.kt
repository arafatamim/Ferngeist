package com.tamimarafat.ferngeist.feature.chat.genui.map

import java.util.PriorityQueue

/**
 * What the outline draws: [layers] top to bottom, each in input order, plus every node's relations
 * by id. [labels] resolves an edge's target id to the name the chip shows.
 */
internal data class ArchMapLayout(
    val layers: List<List<ArchNode>>,
    val outgoing: Map<String, List<ArchEdge>>,
    val incoming: Map<String, List<ArchEdge>>,
    val labels: Map<String, String>,
)

/**
 * Cycle-safe longest-path layering. A back edge is excluded from the layering graph only — it still
 * shows in [ArchMapLayout.outgoing] — so a dependency cycle terminates and every node lands on
 * exactly one layer. Ties stay in input order: this is a list, not a drawing that could hide them.
 */
internal fun layoutArchMap(
    nodes: List<ArchNode>,
    edges: List<ArchEdge>,
): ArchMapLayout {
    val index = nodes.withIndex().associate { (position, node) -> node.id to position }
    val outgoingEdges = List(nodes.size) { mutableListOf<Int>() }
    edges.forEachIndexed { edge, value -> outgoingEdges[index.getValue(value.from)].add(edge) }
    val targets = IntArray(edges.size) { index.getValue(edges[it].to) }
    val back = backEdges(nodes.size, outgoingEdges, targets)
    val layer = longestPaths(nodes.size, outgoingEdges, targets, back)
    return ArchMapLayout(
        layers =
            nodes.indices.groupBy { layer[it] }.toSortedMap().values.map { positions ->
                positions.map(nodes::get)
            },
        outgoing = edges.groupBy { it.from },
        incoming = edges.groupBy { it.to },
        labels = nodes.associate { it.id to it.label },
    )
}

/** Edges that reach a node still on the DFS stack; removing them from layering leaves a DAG. */
private fun backEdges(
    count: Int,
    outgoing: List<List<Int>>,
    targets: IntArray,
): Set<Int> {
    val colour = IntArray(count)
    val back = HashSet<Int>()

    fun visit(node: Int) {
        colour[node] = GREY
        for (edge in outgoing[node]) {
            val next = targets[edge]
            when (colour[next]) {
                GREY -> back += edge
                WHITE -> visit(next)
            }
        }
        colour[node] = BLACK
    }
    for (node in 0 until count) if (colour[node] == WHITE) visit(node)
    return back
}

/**
 * Kahn's longest path over the acyclic part, sources at layer 0 and `layer(to) = max(layer(to),
 * layer(from) + 1)`. The zero-indegree queue is ordered by node index, so equal inputs give equal
 * layers whatever order the edges streamed in.
 */
private fun longestPaths(
    count: Int,
    outgoing: List<List<Int>>,
    targets: IntArray,
    back: Set<Int>,
): IntArray {
    val indegree = IntArray(count)
    outgoing.forEach { edges -> edges.forEach { edge -> if (edge !in back) indegree[targets[edge]]++ } }
    val layer = IntArray(count)
    val ready = PriorityQueue<Int>()
    for (node in 0 until count) if (indegree[node] == 0) ready.add(node)
    while (ready.isNotEmpty()) {
        val from = ready.poll() ?: break
        for (edge in outgoing[from]) {
            if (edge in back) continue
            val to = targets[edge]
            layer[to] = maxOf(layer[to], layer[from] + 1)
            if (--indegree[to] == 0) ready.add(to)
        }
    }
    return layer
}

/**
 * One relation line's text as [nodeId] sees it, e.g. `→ feature/chat (hosts)`: the far endpoint,
 * with the edge's label. The outgoing chip and both sheet directions use the same line.
 */
internal fun ArchEdge.relationText(
    nodeId: String,
    labels: Map<String, String>,
): String {
    val other = if (from == nodeId) to else from
    val target = labels[other] ?: other
    return label?.let { "→ $target ($it)" } ?: "→ $target"
}

private const val WHITE = 0
private const val GREY = 1
private const val BLACK = 2
