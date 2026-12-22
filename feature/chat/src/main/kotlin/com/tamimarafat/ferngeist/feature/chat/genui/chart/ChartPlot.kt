package com.tamimarafat.ferngeist.feature.chat.genui.chart

/** One visible series positioned on the shared category axis; [slot] keeps its chart-wide colour. */
internal data class PlottedSeries(
    val slot: Int,
    val name: String,
    val x: List<Int>,
    val y: List<Double>,
)

internal data class ChartPlot(
    val categories: List<String>,
    val series: List<PlottedSeries>,
)

/** Every series on, before the reader toggles anything. */
internal val ChartData.initialMask: Int
    get() = (1 shl series.size) - 1

internal fun Int.isSeriesVisible(index: Int): Boolean = this and (1 shl index) != 0

internal fun Int.toggleSeries(index: Int): Int = this xor (1 shl index)

/** The series a legend mask leaves visible; empty hides the plot and its Values sheet. */
internal fun ChartData.visibleSeries(mask: Int): List<ChartSeries> =
    series.filterIndexed { index, _ -> mask.isSeriesVisible(index) }

/** The category identity: a label plus its occurrence within one series, so repeated labels stay apart. */
private data class CategoryKey(
    val label: String,
    val occurrence: Int,
)

/**
 * Maps the chart onto one category axis shared by every series, showing only the masked series.
 * The axis itself comes from all series, so hiding one never moves another series' points.
 */
internal fun ChartData.plot(mask: Int): ChartPlot {
    val keysBySeries = series.map { line -> line.points.mapKeys() }
    val axis = mutableListOf<CategoryKey>()
    val positions = mutableMapOf<CategoryKey, Int>()
    keysBySeries.forEach { keys -> mergeKeys(axis, positions, keys) }
    val plotted =
        series.indices
            .filter { mask.isSeriesVisible(it) }
            .map { slot ->
                val line = series[slot]
                val pairs =
                    keysBySeries[slot]
                        .mapIndexed { index, key -> positions.getValue(key) to line.points[index].value }
                        .sortedBy { it.first }
                PlottedSeries(
                    slot = slot,
                    name = line.name,
                    x = pairs.map { it.first },
                    y = pairs.map { it.second },
                )
            }
    return ChartPlot(axis.map { it.label }, plotted)
}

private fun List<ChartPoint>.mapKeys(): List<CategoryKey> {
    val occurrences = mutableMapOf<String, Int>()
    return map { point ->
        val occurrence = occurrences.getOrDefault(point.label, 0)
        occurrences[point.label] = occurrence + 1
        CategoryKey(point.label, occurrence)
    }
}

private fun mergeKeys(
    axis: MutableList<CategoryKey>,
    positions: MutableMap<CategoryKey, Int>,
    keys: List<CategoryKey>,
) {
    keys.forEachIndexed { index, key ->
        if (key in positions) return@forEachIndexed
        val insertAt =
            if (index > 0) {
                positions.getValue(keys[index - 1]) + 1
            } else {
                keys.drop(1).firstOrNull { it in positions }?.let(positions::getValue) ?: axis.size
            }
        axis.add(insertAt, key)
        for (position in insertAt until axis.size) positions[axis[position]] = position
    }
}
