package com.tamimarafat.ferngeist.genui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The properties the fixtures cannot state directly, asserted through the one public seam.
 *
 * §4.7 requires a finished stream to equal a batch parse; the `streaming` cases only pin the final
 * snapshot, so the equality is asserted here on text whose boundaries land mid-statement.
 */
class GenUiInterpreterTest {
    private val library = GenUiLibrary.fromJson(read("library.json"))

    @Test
    fun streamedOutput_equalsBatchParse() {
        val program =
            """
            ${'$'}dark = false
            root = Stack([page, note])
            page = ${'$'}dark
              ? Card("Dark")
              : Card("Light")
            note = Text("${'$'}dark")
            """.trimIndent()

        val batch = GenUiInterpreter(library).update(program, finished = true)
        val interpreter = GenUiInterpreter(library)
        program.indices.forEach { index ->
            interpreter.update(program.substring(0, index + 1), finished = false)
        }

        assertEquals(batch, interpreter.update(program, finished = true))
        assertEquals("Light", cardTitle(batch))
    }

    @Test
    fun textThatIsNotAnExtension_replacesThePreviousProgram() {
        val interpreter = GenUiInterpreter(library)
        val first = interpreter.update("""root = Stack([Text("Old")])""", finished = true)
        assertEquals("Stack", first.root?.type)
        assertEquals(1, childCount(first))

        val truncated = interpreter.update("root = Card(", finished = true)

        assertNull("truncated text must not keep the previous tree", truncated.root)
        assertEquals(
            listOf(GenUiErrorCode.MISSING_REQUIRED, GenUiErrorCode.NO_ROOT),
            truncated.errors.map { it.code },
        )
    }

    @Test
    fun laterUnfinishedCall_reopensTheSameText() {
        val interpreter = GenUiInterpreter(library)
        val partial = """title = Text("Orders""""

        val ended = interpreter.update(partial, finished = true)
        assertEquals(listOf(GenUiErrorCode.NO_ROOT), ended.errors.map { it.code })

        val reopened = interpreter.update(partial, finished = false)
        assertTrue("a later unfinished call is not final", reopened.errors.isEmpty())
        assertTrue(reopened.incomplete)
    }

    @Test
    fun anImplicitlyClosedTail_isRereadWhenMoreTextArrives() {
        val interpreter = GenUiInterpreter(library)
        val partial = """root = Text("one""""
        assertEquals("Text", interpreter.update(partial, finished = false).root?.type)

        val extended = """root = Text("one")""" + "\n" + """root = Stack([Text("two")])""" + "\n"
        val grown = interpreter.update(extended, finished = false)

        assertEquals("Stack", grown.root?.type)
        assertEquals(GenUiInterpreter(library).update(extended, finished = false), grown)
    }

    @Test
    fun unresolvedArrayElement_isLeftOutRatherThanRenderedAsHole() {
        val snapshot =
            GenUiInterpreter(library).update("""root = Stack([Text("a"), missing])""", finished = true)

        assertEquals(listOf("missing"), snapshot.unresolved)
        assertEquals(1, childCount(snapshot))
        assertTrue(snapshot.errors.isEmpty())
    }

    @Test
    fun noRoot_waitsForTheStreamToEnd() {
        val interpreter = GenUiInterpreter(library)
        val partial = """title = Text("Orders""""

        val streaming = interpreter.update(partial, finished = false)

        assertTrue("a missing entry is not an error while streaming", streaming.errors.isEmpty())
        assertTrue(streaming.incomplete)
        assertNull(streaming.root)

        val finished = interpreter.update(partial, finished = true)
        assertEquals(listOf(GenUiErrorCode.NO_ROOT), finished.errors.map { it.code })
    }

    @Test
    fun unknownComponent_isDroppedAndReported() {
        val snapshot = GenUiInterpreter(library).update("""root = Stack([Sparkle("x")])""", finished = true)

        assertEquals(listOf(GenUiErrorCode.UNKNOWN_COMPONENT), snapshot.errors.map { it.code })
        assertEquals(0, childCount(snapshot))
    }

    @Test
    fun everyCharacterOfAProgram_producesASnapshot() {
        val program = """root = Stack([Metric("Open", @Count(@Filter(tickets.rows, "status", "==", "open")))])"""
        val interpreter = GenUiInterpreter(library)

        program.indices.forEach { index ->
            val snapshot = interpreter.update(program.substring(0, index + 1), finished = false)
            assertTrue("chunk $index", snapshot.errors.none { it.code == GenUiErrorCode.PARSE_FAILED })
        }

        val finished = interpreter.update(program, finished = true)
        // `tickets` is never declared, so the filter sees nothing and the metric counts 0.
        assertEquals(listOf("tickets"), finished.unresolved)
        assertEquals(0.0, requireNotNull(metricValue(finished)), 0.0)
    }

    private fun childCount(snapshot: GenUiSnapshot): Int =
        (snapshot.root?.props?.get("children") as? GenUiValue.Arr)?.items?.size ?: 0

    private fun cardTitle(snapshot: GenUiSnapshot): String? {
        val children = (snapshot.root?.props?.get("children") as? GenUiValue.Arr)?.items.orEmpty()
        val card = children.firstOrNull() as? GenUiValue.Component ?: return null
        return (card.props["title"] as? GenUiValue.Str)?.value
    }

    private fun metricValue(snapshot: GenUiSnapshot): Double? {
        val children = (snapshot.root?.props?.get("children") as? GenUiValue.Arr)?.items.orEmpty()
        val metric = children.firstOrNull() as? GenUiValue.Component ?: return null
        return (metric.props["value"] as? GenUiValue.Num)?.value
    }

    private fun read(name: String): String {
        val url =
            checkNotNull(javaClass.classLoader?.getResource("openui/1.0/$name")) {
                "openui/1.0/$name is missing from the test resources"
            }
        return File(url.toURI()).readText()
    }
}
