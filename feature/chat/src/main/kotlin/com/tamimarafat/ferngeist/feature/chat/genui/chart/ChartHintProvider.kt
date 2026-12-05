package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import javax.inject.Inject

/**
 * The hint body sent with the first prompt; `SessionHint` adds the tags that frame it.
 * Loaded once per process: the text is immutable.
 */
class ChartHintProvider
    @Inject
    constructor() : SessionHintProvider {
        override val hint: String = read()

        private fun read(): String =
            checkNotNull(ChartHintProvider::class.java.getResourceAsStream(RESOURCE)) {
                "$RESOURCE is missing from the module's resources"
            }.bufferedReader().use { it.readText() }

        private companion object {
            const val RESOURCE = "/genui/chart_hint.md"
        }
    }
