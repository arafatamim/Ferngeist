package com.tamimarafat.ferngeist.feature.chat.markdown

import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.genui.replies.isRepliesFence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reveal cursor's arithmetic: rate, word cut, fade and rendered length. */
class MarkdownRevealTest {
    @Test
    fun `file links retain their label and show the destination`() {
        val paragraph =
            MarkdownEngine(MarkdownDialect.GfmCompat)
                .append("[the route registrations](internal/api/server.go:321)")
                .snapshot.document.blocks
                .single() as BlockNode.Paragraph
        val chips =
            InlineChips(
                find = { emptyList() },
                content = { _, _ -> error("unused") },
                link = { "internal/api/server.go" to ":321" },
            )

        val rendered = paragraph.children.toAnnotatedString(chips = chips)

        assertEquals("the route registrations (internal/api/server.go:321)", rendered.text)
        assertTrue(rendered.getLinkAnnotations(0, rendered.length).isEmpty())
    }

    @Test
    fun `a burst closes most of the gap within the catch-up time constant`() {
        var shown = 0f
        repeat(21) { shown = revealStep(shown, target = 5_000, dtSeconds = 1f / 60) } // ~0.35s

        assertTrue("a 5,000-char burst must not leave the reveal seconds behind", shown >= 5_000 * 0.6f)
    }

    @Test
    fun `cursor never passes the target`() {
        assertEquals(10f, revealStep(9.9f, target = 10, dtSeconds = 1f), 0f)
        assertEquals(10f, revealStep(10f, target = 10, dtSeconds = 1f), 0f)
    }

    @Test
    fun `cut rounds up to the end of the current word`() {
        assertEquals("Hello ".length, revealCut("Hello world", local = 2f, byLine = false))
        assertEquals("Hello world".length, revealCut("Hello world", local = 7f, byLine = false))
        assertEquals(0, revealCut("Hello world", local = 0f, byLine = false))
    }

    @Test
    fun `code cuts at the end of the current line`() {
        val code = "val a = 1\nval b = 2"
        assertEquals("val a = 1\n".length, revealCut(code, local = 3f, byLine = true))
    }

    @Test
    fun `revealed characters fade from invisible to solid and the run then settles`() {
        val run = RunReveal(startHidden = true).apply { target = 4 }

        run.advance(frameMs = 1_000, dtSeconds = 1f)
        assertEquals(0f, run.alphaAt(0), 0f)
        assertTrue(run.isFading)
        assertFalse(run.isSettled)

        run.advance(frameMs = 1_000 + REVEAL_FADE_MS / 2, dtSeconds = 0f)
        assertEquals(0.5f, run.alphaAt(0), 0.01f)

        run.advance(frameMs = 1_000 + REVEAL_FADE_MS, dtSeconds = 0f)
        assertEquals(1f, run.alphaAt(0), 0f)
        assertTrue(run.isSettled)
    }

    @Test
    fun `a revealed tail paragraph ends only once text follows it or its run closes`() {
        val run = RunReveal(startHidden = true).apply { target = 10 }
        val paragraph = BlockReveal(run, offset = 0)
        run.snapToTarget()

        assertFalse("the stream may still extend it", paragraph.hasEnded(length = 10))

        run.target = 15
        assertTrue("text after it has arrived", paragraph.hasEnded(length = 10))
        run.snapToTarget()

        val tail = BlockReveal(run, offset = 10)
        assertFalse(tail.hasEnded(length = 5))
        run.isOpen = false
        assertTrue(tail.hasEnded(length = 5))
    }

    @Test
    fun `a run composed for settled text starts fully shown`() {
        val run = RunReveal(startHidden = false).apply { target = 100 }

        assertTrue(run.isSettled)
        assertEquals(1f, run.alphaAt(99), 0f)
    }

    @Test
    fun `a replies fence costs one step because its chips are drawn whole`() {
        val blocks =
            parse(
                """
            |```replies
            |- Show the diff
            |```
            |
                """.trimMargin(),
            )

        assertEquals(1, blocks.sumOf { it.revealLength() })
    }

    @Test
    fun `a chart fence costs one step because its table is drawn whole`() {
        val blocks =
            parse(
                """
            |```chart bar
            || a | b |
            || - | - |
            || x | 10 |
            |```
            |
                """.trimMargin(),
            )

        assertEquals(1, blocks.sumOf { it.revealLength() })
    }

    @Test
    fun `a findings fence costs one step because its list is drawn whole`() {
        val blocks =
            parse(
                """
            |```findings
            |- [low] Unused (a.kt:3)
            |```
            |
                """.trimMargin(),
            )

        assertEquals(1, blocks.sumOf { it.revealLength() })
    }

    @Test
    fun `an ordinary fence still costs its source length`() {
        val fence =
            parse(
                """
            |```kotlin
            |val a = 1
            |```
            |
                """.trimMargin(),
            ).filterIsInstance<BlockNode.FencedCodeBlock>().single()

        assertEquals(fence.literal.length, fence.revealLength())
    }

    @Test
    fun `a replies fence is recognised in any case and other fences are not`() {
        val fences =
            parse(
                """
                |```replies
                |- a
                |```
                |
                |```  Replies  
                |- b
                |```
                |
                |```reply
                |- c
                |```
                |
                |```kotlin
                |val a = 1
                |```
                |
                """.trimMargin(),
            ).filterIsInstance<BlockNode.FencedCodeBlock>()

        assertEquals(listOf(true, true, false, false), fences.map { it.isRepliesFence })
    }

    @Test
    fun `reveal length counts the characters the renderer draws, not markdown source`() {
        val blocks =
            MarkdownEngine(MarkdownDialect.GfmCompat)
                .append(
                    """
                    |**Bold** and `code`
                    |
                    |- one
                    |- two
                    |
                    """.trimMargin(),
                ).snapshot.document.blocks

        assertEquals("Bold and code".length + "one".length + "two".length, blocks.sumOf { it.revealLength() })
    }

    @Test
    fun `image without alt text occupies a reveal position`() {
        val blocks =
            MarkdownEngine(MarkdownDialect.GfmCompat)
                .append("before ![](https://example.com/image.png) after")
                .snapshot.document.blocks

        assertEquals("before  after".length + 1, blocks.sumOf { it.revealLength() })
    }

    @Test
    fun `a paragraph splits around its images in source order, keeping the text's formatting`() {
        val paragraph =
            MarkdownEngine(MarkdownDialect.GfmCompat)
                .append("**Bold** [link](https://example.com)\n![one](one.png)\n*mid* ![](two.png) end")
                .snapshot.document.blocks
                .single() as BlockNode.Paragraph

        val segments = paragraph.children.imageSegments()

        assertEquals(
            listOf("Bold link", "image one.png", "mid ", "image two.png", " end"),
            segments.map { segment ->
                when (segment) {
                    is InlineSegment.Text -> segment.nodes.toAnnotatedString().text
                    is InlineSegment.Image -> "image ${segment.node.destination}"
                }
            },
        )
        val lead = (segments.first() as InlineSegment.Text).nodes.toAnnotatedString()
        assertEquals(1, lead.getLinkAnnotations(0, lead.length).size)
        assertEquals("Bold link".length + "one".length + "mid ".length + 1 + " end".length, paragraph.revealLength())
    }

    private fun parse(text: String): List<BlockNode> =
        MarkdownEngine(MarkdownDialect.GfmCompat)
            .append(text)
            .snapshot
            .document
            .blocks
}
