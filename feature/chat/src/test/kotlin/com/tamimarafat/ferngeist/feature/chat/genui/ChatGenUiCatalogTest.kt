package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue and the renderer's table must describe the same component set: a component the
 * catalogue declares that has no renderer draws nothing, silently, mid-reply.
 */
class ChatGenUiCatalogTest {
    private val library = ChatGenUiLibrary.library

    @Test
    fun `the catalogue declares exactly the components the renderer knows`() {
        assertEquals(renderedComponents, library.componentNames)
    }

    @Test
    fun `every prop the renderer reads is declared by the catalogue`() {
        // The renderer reads by name and draws nothing when a prop is absent, so a renamed prop
        // would silently blank a card rather than fail to compile.
        genUiRenderers.forEach { (name, renderer) ->
            val declared =
                checkNotNull(library.propNames(name)) { "$name is not declared by the catalogue" }
            assertEquals("$name declares the props its renderer reads", renderer.props, declared)
        }
    }

    @Test
    fun `the fallback entry component has a renderer`() {
        val entry = checkNotNull(library.rootComponent) { "the catalogue declares a root" }

        assertNotNull("the fallback entry must be drawable", genUiRenderers[entry])
    }

    @Test
    fun `a card renders before the fence closes`() {
        val interpreter = GenUiInterpreter(library)
        val typing = """root = Card("Orders", [Text("Open")])"""

        typing.indices.forEach { index ->
            interpreter.update(typing.substring(0, index + 1), finished = false)
        }

        val snapshot = interpreter.update(typing, finished = false)
        assertNotNull("a completed statement must draw before the host ends the stream", snapshot.root)
        assertEquals("Card", snapshot.root?.type)
    }

    @Test
    fun `a streamed fragment never reports a parse failure`() {
        val interpreter = GenUiInterpreter(library)

        val typing = """root = Card("One", [Text("one")])"""
        typing.indices.forEach { index ->
            val snapshot = interpreter.update(typing.substring(0, index + 1), finished = false)
            assertTrue(
                "a partial chunk is not a parse error",
                snapshot.errors.none { it.code.wireName == "parse-failed" },
            )
        }
    }

    @Test
    fun `an unknown component is dropped from the tree`() {
        val snapshot = GenUiInterpreter(library).update("""root = Card("x", [Sparkle("y")])""", finished = true)

        assertEquals(listOf("unknown-component"), snapshot.errors.map { it.code.wireName }.distinct())
        val children = snapshot.root?.children().orEmpty()
        assertEquals(0, children.size)
    }
}
