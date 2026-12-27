package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.core.model.SessionHintProvider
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
                    "MAX_REPLY_OPTIONS" to MAX_REPLY_OPTIONS,
                    "MAX_REPLY_CHARS" to MAX_REPLY_CHARS,
                    "MAX_GENUI_SOURCE_KB" to MAX_GENUI_SOURCE_BYTES / 1024,
                )
        }
    }
