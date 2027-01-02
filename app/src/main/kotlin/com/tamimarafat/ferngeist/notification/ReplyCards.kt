package com.tamimarafat.ferngeist.notification

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.tamimarafat.ferngeist.R
import com.tamimarafat.ferngeist.service.FerngeistForegroundService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

private const val REPLY_TEXT_KEY = "com.tamimarafat.ferngeist.notification.REPLY_TEXT"

/** Text typed on the card tagged [cardTag], for [target]'s agent. */
internal data class NotificationReply(
    val target: ChatDeepLinkTarget,
    val cardTag: String,
    val text: String,
)

/** The Reply action of a card whose turn is over, or null when the card cannot take a reply. */
internal fun replyAction(
    context: Context,
    card: CardChange.Post,
): NotificationCompat.Action? {
    // Older versions cannot demand an unlock, and a reply instructs an agent that can run commands.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
    val target = card.target?.takeIf { card.key.purpose.isTerminal && it.cwd.isNotBlank() } ?: return null
    val intent =
        Intent(context, FerngeistForegroundService::class.java).apply {
            action = FerngeistForegroundService.ACTION_REPLY
            // PendingIntent matching ignores extras; the service also reads the card's tag back from here.
            identifier = card.key.tag
            putChatTarget(target)
        }
    val pendingIntent =
        PendingIntent.getForegroundService(
            context,
            0,
            intent,
            // Mutable: the system adds the typed text.
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val label = context.getString(R.string.notification_action_reply)
    return NotificationCompat.Action
        .Builder(0, label, pendingIntent)
        .addRemoteInput(RemoteInput.Builder(REPLY_TEXT_KEY).setLabel(label).build())
        .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
        .setShowsUserInterface(false)
        .setAuthenticationRequired(true)
        .build()
}

/** The reply a [replyAction] intent carries; null when it holds no text. */
internal fun notificationReply(intent: Intent): NotificationReply? {
    val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REPLY_TEXT_KEY)?.toString()
    if (text.isNullOrBlank()) return null
    return NotificationReply(
        target = resolveChatDeepLink(intent) ?: return null,
        cardTag = intent.identifier ?: return null,
        text = text,
    )
}

/** What the drawer shows about a reply: its text on the card it was typed on, and its failure. */
internal class ReplyCards
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val manager = context.getSystemService(NotificationManager::class.java)

        /** Shows the text on its card. Until the card is posted again, its reply field keeps a spinner. */
        fun acknowledge(reply: NotificationReply) {
            val card =
                manager.activeNotifications.firstOrNull { it.id == CHAT_CARD_ID && it.tag == reply.cardTag } ?: return
            val updated =
                NotificationCompat
                    .Builder(context, card.notification)
                    .setRemoteInputHistory(arrayOf(reply.text))
                    .setSilent(true)
                    .build()
            manager.notify(card.tag, card.id, updated)
        }

        /** Alerts that a reply failed. Each reply has its own card, so no typed text is overwritten. */
        fun fail(
            reply: NotificationReply,
            clientId: String,
            @StringRes title: Int,
        ) {
            val tag = "reply:$clientId"
            val card =
                NotificationCompat
                    .Builder(context, ALERTS_CHANNEL_ID)
                    .setContentTitle(context.getString(title))
                    .setContentText(reply.text)
                    .setSubText(reply.target.title.ifBlank { null })
                    .setStyle(NotificationCompat.BigTextStyle().bigText(reply.text))
                    .setSmallIcon(R.drawable.ic_notification)
                    .setAutoCancel(true)
                    .setContentIntent(chatPendingIntent(context, reply.target, tag))
                    // Opening the chat cancels its cards by this id.
                    .addExtras(Bundle().apply { putString(CHAT_ID_EXTRA, reply.target.chatId) })
                    .build()
            manager.notify(tag, CHAT_CARD_ID, card)
        }
    }
