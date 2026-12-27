package com.tamimarafat.ferngeist.feature.chat.genui

import org.junit.Assert.assertEquals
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
        assertEquals(listOf("Card", "Text", "ArchMap", "SuggestedReplies"), library.componentNames)
    }

    @Test
    fun `every component keeps its positional prop order`() {
        assertEquals(listOf("title", "children"), checkNotNull(library.component("Card")).props)
        assertEquals(listOf("text", "variant"), checkNotNull(library.component("Text")).props)
        assertEquals(listOf("title", "nodes", "edges"), checkNotNull(library.component("ArchMap")).props)
        assertEquals(listOf("options"), checkNotNull(library.component("SuggestedReplies")).props)
    }

    @Test
    fun `the fallback entry is the card`() {
        assertEquals("Card", library.root)
    }

    @Test
    fun `the hint names every component it teaches`() {
        val hint = GenUiHintProvider().hint

        listOf("ArchMap", "SuggestedReplies").forEach { name ->
            assertTrue("the hint does not name $name", "$name(" in hint)
        }
    }
}
