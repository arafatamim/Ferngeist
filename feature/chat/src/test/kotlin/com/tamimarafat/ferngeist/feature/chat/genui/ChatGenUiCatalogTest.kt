package com.tamimarafat.ferngeist.feature.chat.genui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The generated catalogue and the hint must describe the same components: a prop the hint teaches
 * but the library does not declare would make every fence that uses it draw nothing.
 */
class ChatGenUiCatalogTest {
    private val library = ChatGenUiLibrary.library

    @Test
    fun `the catalogue declares the components in prompt order`() {
        assertEquals(listOf("Card", "Text", "Chart", "ArchMap", "SuggestedReplies"), library.componentNames)
    }

    @Test
    fun `every component keeps its positional prop order`() {
        assertEquals(listOf("title", "children"), checkNotNull(library.component("Card")).props)
        assertEquals(listOf("text", "variant"), checkNotNull(library.component("Text")).props)
        assertEquals(listOf("kind", "title", "series", "unit"), checkNotNull(library.component("Chart")).props)
        assertEquals(listOf("title", "nodes", "edges"), checkNotNull(library.component("ArchMap")).props)
        assertEquals(listOf("options"), checkNotNull(library.component("SuggestedReplies")).props)
    }

    @Test
    fun `the fallback entry is the card the hint wraps charts in`() {
        assertEquals("Card", library.root)
    }

    @Test
    fun `the chart kinds keep the wire values the hint teaches`() {
        val spec = library.specJson

        assertTrue("the spec must offer line", "\"line\"" in spec)
        assertTrue("the spec must offer bar", "\"bar\"" in spec)
    }

    @Test
    fun `the hint names every component it teaches`() {
        val hint =
            checkNotNull(javaClass.getResourceAsStream("/genui/genui_hint.md")) {
                "/genui/genui_hint.md is missing from the module's resources"
            }.bufferedReader().use { it.readText() }

        listOf("Card", "Chart", "ArchMap", "SuggestedReplies").forEach { name ->
            assertTrue("the hint does not name $name", "$name(" in hint)
        }
        assertNotNull(library.component("Text"))
    }
}
