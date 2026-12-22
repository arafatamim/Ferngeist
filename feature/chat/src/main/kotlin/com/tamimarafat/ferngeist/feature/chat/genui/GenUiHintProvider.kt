package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_POINTS
import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_SERIES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_EDGES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_EDGE_LABEL_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_ID_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_LABEL_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_NODES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_NOTE_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_PATH_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_TITLE_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_OPTIONS
import javax.inject.Inject

/**
 * The hint body sent with the first prompt; `SessionHint` adds the tags that frame it.
 * Loaded once per process: the text is immutable.
 */
class GenUiHintProvider
    @Inject
    constructor() : SessionHintProvider {
        override val hint: String = read()

        private fun read(): String {
            val text =
                checkNotNull(GenUiHintProvider::class.java.getResourceAsStream(RESOURCE)) {
                    "$RESOURCE is missing from the module's resources"
                }.bufferedReader().use { it.readText() }
            return LIMITS.entries.fold(text) { hint, (name, value) ->
                hint.replace("%$name%", value.toString())
            }
        }

        private companion object {
            const val RESOURCE = "/genui/genui_hint.md"

            val LIMITS =
                mapOf(
                    "MAX_CHART_SERIES" to MAX_CHART_SERIES,
                    "MAX_CHART_POINTS" to MAX_CHART_POINTS,
                    "MAX_REPLY_OPTIONS" to MAX_REPLY_OPTIONS,
                    "MAX_REPLY_CHARS" to MAX_REPLY_CHARS,
                    "MAX_MAP_NODES" to MAX_MAP_NODES,
                    "MAX_MAP_EDGES" to MAX_MAP_EDGES,
                    "MAX_MAP_TITLE_CHARS" to MAX_MAP_TITLE_CHARS,
                    "MAX_MAP_ID_CHARS" to MAX_MAP_ID_CHARS,
                    "MAX_MAP_LABEL_CHARS" to MAX_MAP_LABEL_CHARS,
                    "MAX_MAP_NOTE_CHARS" to MAX_MAP_NOTE_CHARS,
                    "MAX_MAP_EDGE_LABEL_CHARS" to MAX_MAP_EDGE_LABEL_CHARS,
                    "MAX_MAP_PATH_CHARS" to MAX_MAP_PATH_CHARS,
                    "MAX_GENUI_SOURCE_KB" to MAX_GENUI_SOURCE_BYTES / 1024,
                )
        }
    }
