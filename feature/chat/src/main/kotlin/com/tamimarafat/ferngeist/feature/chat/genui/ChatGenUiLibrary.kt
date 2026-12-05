package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.genui.GenUiLibrary

/**
 * The component catalogue a `openui` fence is validated against (`spec/prompt.md` §2).
 *
 * One file is the single source for validation and, later, for the guide sent to the agent, so a
 * component the model is told about is exactly one this module can draw. The test suite asserts it
 * parses and that its components match [renderedComponents].
 */
internal object ChatGenUiLibrary {
    private const val RESOURCE = "/genui/library.json"

    /**
     * Loaded once per process: the catalogue is immutable, and parsing it per bubble would parse the
     * same few KB on every recomposition.
     *
     * A catalogue that fails to load is a build defect the tests catch, but a transcript must not
     * crash over one. The fallback declares no components, so every block renders as unrenderable
     * instead of throwing.
     */
    val library: GenUiLibrary by lazy {
        val text = runCatching { read() }.getOrNull()
        text?.let { runCatching { GenUiLibrary.fromJson(it) }.getOrNull() }
            ?: GenUiLibrary.fromJson("""{"id":"empty"}""")
    }

    private fun read(): String =
        checkNotNull(ChatGenUiLibrary::class.java.getResourceAsStream(RESOURCE)) {
            "$RESOURCE is missing from the module's resources"
        }.bufferedReader().use { it.readText() }
}
