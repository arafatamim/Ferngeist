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
        assertEquals(listOf("SuggestedReplies"), library.componentNames)
    }

    @Test
    fun `every component keeps its positional prop order`() {
        assertEquals(listOf("options"), checkNotNull(library.component("SuggestedReplies")).props)
    }

    @Test
    fun `the hint names every component it teaches`() {
        val hint = GenUiHintProvider().hint

        library.componentNames.forEach { name ->
            assertTrue("the hint does not name $name", "$name(" in hint)
        }
    }
}
