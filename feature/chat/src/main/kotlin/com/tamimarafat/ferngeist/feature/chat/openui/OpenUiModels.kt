package com.tamimarafat.ferngeist.feature.chat.openui

/** Chart presentation supported by the inline `openui` block. */
internal enum class OpenUiChartKind {
    LINE,
    BAR,
}

/** One native component parsed from an assistant reply's `openui` fenced JSON block. */
internal sealed interface OpenUiComponent {
    data class Chart(
        val title: String?,
        val kind: OpenUiChartKind,
        val series: List<OpenUiSeries>,
        val unit: String? = null,
    ) : OpenUiComponent

    data class Architecture(
        val title: String?,
        val modules: List<OpenUiModule>,
        val relations: List<OpenUiRelation>,
    ) : OpenUiComponent

    data class SuggestedReplies(
        val replies: List<String>,
    ) : OpenUiComponent
}

internal data class OpenUiSeries(
    val name: String,
    val points: List<OpenUiPoint>,
)

internal data class OpenUiPoint(
    val label: String,
    val value: Double,
)

internal data class OpenUiModule(
    val id: String,
    val name: String,
    val file: String? = null,
    val why: String? = null,
    val line: Int? = null,
)

internal data class OpenUiRelation(
    val from: String,
    val to: String,
    val label: String? = null,
)
