package com.tamimarafat.ferngeist.notification

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.core.app.RemoteInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReplyActionTest {
    private val context = RuntimeEnvironment.getApplication()
    private val target = ChatDeepLinkTarget("srv", "s1", "/work", "Fix login", "gw")

    private fun card(
        purpose: Purpose,
        target: ChatDeepLinkTarget? = this.target,
    ) = CardChange.Post(CardKey(ChatCardScope.Local("srv/s1"), purpose), target, silent = false)

    @Test
    fun `only the card of a finished turn takes a reply`() {
        val replyable = Purpose.entries.filter { replyAction(context, card(it)) != null }

        assertEquals(setOf(Purpose.COMPLETION, Purpose.FAILURE), replyable.toSet())
    }

    @Test
    fun `a card whose chat or directory is unknown takes no reply`() {
        assertNull(replyAction(context, card(Purpose.COMPLETION, target = null)))
        assertNull(replyAction(context, card(Purpose.COMPLETION, target.copy(cwd = ""))))
    }

    @Test
    @Config(sdk = [30])
    fun `a phone that cannot demand an unlock offers no reply`() {
        assertNull(replyAction(context, card(Purpose.COMPLETION)))
    }

    @Test
    fun `the typed text arrives with its chat and card once the phone is unlocked`() {
        val card = card(Purpose.COMPLETION)
        val action = checkNotNull(replyAction(context, card))
        assertTrue(action.isAuthenticationRequired)

        assertEquals(NotificationReply(target, card.key.tag, "ship it"), notificationReply(action.typed("ship it")))
        assertNull("blank text is no reply", notificationReply(action.typed("  ")))
    }

    @Test
    fun `each card keeps its own chat`() {
        val first = checkNotNull(replyAction(context, card(Purpose.COMPLETION)))
        val other = target.copy(sessionId = "s2")
        val second = CardChange.Post(CardKey(ChatCardScope.Local("srv/s2"), Purpose.COMPLETION), other, silent = false)
        assertNotNull(replyAction(context, second))

        assertEquals(target, notificationReply(first.typed("go"))?.target)
    }

    /** The intent the system delivers for [text]. */
    private fun androidx.core.app.NotificationCompat.Action.typed(text: String): Intent {
        val input = checkNotNull(remoteInputs).single()
        val intent = Intent(shadowOf(actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(
            arrayOf(input),
            intent,
            Bundle().apply { putCharSequence(input.resultKey, text) },
        )
        return intent
    }
}
