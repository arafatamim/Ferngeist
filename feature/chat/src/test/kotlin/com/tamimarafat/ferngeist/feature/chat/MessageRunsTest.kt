package com.tamimarafat.ferngeist.feature.chat

import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatMessage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageRunsTest {
    @Test
    fun adjacentMessageChunksJoinIntoOneRun() {
        val runs = chunks("Hello", " ", "world").messageRuns()

        assertEquals(1, runs.size)
        assertEquals("Hello world", runs.single().text)
    }

    @Test
    fun aRunKeysOnItsFirstSegmentSoTheKeySurvivesGrowth() {
        // The whole point: chunk 2 must not change the run's identity, or Compose recreates the
        // node and the streaming text resets every chunk.
        val runs = chunks("a", "b", "c").messageRuns()

        assertEquals("s0", runs.single().key)
    }

    @Test
    fun adjacentThoughtChunksJoinIntoOneRun() {
        val segments =
            persistentListOf(
                segment("t0", AssistantSegment.Kind.THOUGHT, "let me "),
                segment("t1", AssistantSegment.Kind.THOUGHT, "look"),
            )
        val runs = segments.thoughtRuns()

        assertEquals(1, runs.size)
        assertEquals("let me look", runs.single().text)
        assertEquals(AssistantSegment.Kind.THOUGHT, runs.single().kind)
    }

    @Test
    fun messageRunsIgnoreThoughtSegmentsSoReasoningIsNotAbsorbedIntoProse() {
        val segments =
            persistentListOf(
                segment("m0", AssistantSegment.Kind.MESSAGE, "before"),
                segment("t0", AssistantSegment.Kind.THOUGHT, "thinking"),
                segment("m1", AssistantSegment.Kind.MESSAGE, "after"),
            )
        val runs = segments.messageRuns()

        assertEquals(2, runs.size)
        assertEquals("before", runs[0].text)
        assertEquals("after", runs[1].text)
    }

    @Test
    fun displayBlocksKeepReasoningProseAndToolCallsInEmittedOrder() {
        val segments =
            listOf(
                segment("m0", AssistantSegment.Kind.MESSAGE, "before"),
                segment("t0", AssistantSegment.Kind.THOUGHT, "think"),
                segment("c0", AssistantSegment.Kind.TOOL_CALL, "call"),
                segment("m1", AssistantSegment.Kind.MESSAGE, "after"),
            )
        val blocks = segments.displayBlocks()

        // Grouping must not reorder: collecting thoughts and prose in separate passes would hoist
        // the reasoning bubble above the prose that preceded it.
        assertEquals(listOf("m0", "t0", "m1"), blocks.map { it.key })
    }

    @Test
    fun reasoningNextToToolCallsJoinsTheirGroup() {
        val segments =
            listOf(
                segment("m0", AssistantSegment.Kind.MESSAGE, "one "),
                segment("m1", AssistantSegment.Kind.MESSAGE, "two"),
                segment("t0", AssistantSegment.Kind.THOUGHT, "why"),
                segment("c0", AssistantSegment.Kind.TOOL_CALL, "call"),
            )
        val blocks = segments.displayBlocks()

        assertEquals(2, blocks.size)
        assertEquals("one two", (blocks[0] as SegmentBlock.Run).text)
        val items = (blocks[1] as SegmentBlock.Group).items
        assertEquals(AssistantSegment.Kind.THOUGHT, (items[0] as SegmentBlock.Run).kind)
        assertTrue(items[1] is SegmentBlock.Single)
    }

    @Test
    fun reasoningAloneStaysAThoughtRun() {
        val blocks = listOf(segment("t0", AssistantSegment.Kind.THOUGHT, "why")).displayBlocks()

        assertEquals(AssistantSegment.Kind.THOUGHT, (blocks.single() as SegmentBlock.Run).kind)
    }

    @Test
    fun thoughtChunksInsideAGroupStillJoinAndStillResolveAsThoughtRuns() {
        val segments =
            listOf(
                segment("t0", AssistantSegment.Kind.THOUGHT, "let me "),
                segment("t1", AssistantSegment.Kind.THOUGHT, "look"),
            ) + calls("c0") + segment("t2", AssistantSegment.Kind.THOUGHT, "now edit") + calls("c1")
        val group = segments.displayBlocks().single() as SegmentBlock.Group

        assertEquals(listOf("t0", "c0", "t2", "c1"), group.items.map { it.key })
        // The reasoning sheet resolves through thoughtRuns(); a thought in a group must stay reachable.
        assertEquals(listOf("let me look", "now edit"), segments.thoughtRuns().map { it.text })
    }

    @Test
    fun adjacentToolCallsFoldIntoOneGroupKeyedOnTheFirstCall() {
        // The key must survive a new call, or the group's fold and reveal state reset mid-stream.
        val first = calls("c0").displayBlocks().single() as SegmentBlock.Group
        val third = calls("c0", "c1", "c2").displayBlocks().single() as SegmentBlock.Group

        assertEquals(first.key, third.key)
        assertEquals(listOf("c0", "c1", "c2"), third.items.map { it.key })
    }

    @Test
    fun proseBetweenToolCallsSplitsThemIntoSeparateGroups() {
        val segments =
            calls("c0") +
                segment("m0", AssistantSegment.Kind.MESSAGE, "now the next one") +
                calls("c1", "c2")
        val blocks = segments.displayBlocks()

        assertEquals(listOf("c0", "m0", "c1"), blocks.map { it.key })
        assertEquals(2, (blocks[2] as SegmentBlock.Group).items.size)
    }

    @Test
    fun plansStayOnTheirOwnBetweenToolCalls() {
        val segments = calls("c0") + segment("p0", AssistantSegment.Kind.PLAN, "") + calls("c1")
        val blocks = segments.displayBlocks()

        assertEquals(listOf("c0", "p0", "c1"), blocks.map { it.key })
        assertTrue(blocks[1] is SegmentBlock.Single)
    }

    @Test
    fun onlyTheNewestPlanAcrossRepliesIsCurrent() {
        fun reply(vararg ids: String) =
            ChatMessage(
                role = ChatMessage.Role.ASSISTANT,
                segments = ids.map { segment(it, AssistantSegment.Kind.PLAN, "") }.toPersistentList(),
            )
        val messages = listOf(reply("old"), reply("new"), ChatMessage(role = ChatMessage.Role.USER))

        assertEquals("new", messages.latestPlanSegmentId())
    }

    private fun calls(vararg ids: String) = ids.map { segment(it, AssistantSegment.Kind.TOOL_CALL, "") }

    private fun chunks(vararg texts: String) =
        texts.mapIndexed { index, text -> segment("s$index", AssistantSegment.Kind.MESSAGE, text) }

    private fun segment(
        id: String,
        kind: AssistantSegment.Kind,
        text: String,
    ) = AssistantSegment(id = id, kind = kind, contentBlock = ContentBlock.Text(text))

    @Test
    fun adjacentMediaStaysBetweenTheTextRunsItSeparates() {
        val audio = ContentBlock.Audio(data = "YXVkaW8=", mimeType = "audio/wav")
        val resource = ContentBlock.ResourceLink(name = "spec", uri = "https://example.com/spec")
        val segments =
            listOf(
                segment("before", AssistantSegment.Kind.MESSAGE, "before"),
                AssistantSegment(id = "audio", kind = AssistantSegment.Kind.CONTENT, contentBlock = audio),
                AssistantSegment(id = "resource", kind = AssistantSegment.Kind.CONTENT, contentBlock = resource),
                segment("after", AssistantSegment.Kind.MESSAGE, "after"),
            )

        val blocks = segments.displayBlocks()

        assertEquals(listOf("before", "audio", "resource", "after"), blocks.map { it.key })
        assertEquals(listOf("before", "after"), segments.messageRuns().map { it.text })
    }

    @Test
    fun adjacentLinksFormOneRowAndImagesStandAlone() {
        fun link(id: String) =
            AssistantSegment(
                id = id,
                kind = AssistantSegment.Kind.RESOURCE_LINK,
                contentBlock = ContentBlock.ResourceLink(id, "file:///$id"),
            )
        val image = ChatImageData(base64 = "AA==", mimeType = "image/png")
        val segments =
            listOf(
                segment("m0", AssistantSegment.Kind.MESSAGE, "**Documents**"),
                link("a.pdf"),
                link("b.csv"),
                AssistantSegment(
                    id = "i0",
                    kind = AssistantSegment.Kind.CONTENT,
                    contentBlock = ContentBlock.Image(data = image.base64, mimeType = image.mimeType),
                ),
                AssistantSegment(
                    id = "i1",
                    kind = AssistantSegment.Kind.CONTENT,
                    contentBlock = ContentBlock.Image(data = image.base64, mimeType = image.mimeType),
                ),
            )

        val blocks = segments.displayBlocks()

        assertEquals(listOf("m0", "a.pdf", "i0", "i1"), blocks.map { it.key })
        assertEquals(listOf("/a.pdf", "/b.csv"), (blocks[1] as SegmentBlock.LinkRow).links.map { it.path })
        assertTrue(blocks[2] is SegmentBlock.Single && blocks[3] is SegmentBlock.Single)
    }
}
