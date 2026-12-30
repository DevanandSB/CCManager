package com.devanandsb.ccmanager.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.data.hasDues
import com.devanandsb.ccmanager.domain.Money
import kotlinx.coroutines.launch

private fun BroadcastReceiver.runAsync(context: Context, block: suspend (CardsApp) -> Unit) {
    val pending = goAsync()
    val app = CardsApp.from(context)
    app.scope.launch {
        try {
            block(app)
        } finally {
            pending.finish()
        }
    }
}

/** Fires a due reminder if the cycle it was set for is still the open, unpaid one. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cardId = Reminders.cardIdFrom(intent) ?: return
        val dueEpoch = intent.getLongExtra(Reminders.EXTRA_DUE, -1)
        val lead = intent.getIntExtra(Reminders.EXTRA_LEAD, -1)
        runAsync(context) { app ->
            // This lead has had its turn, shown or not; a later reschedule must not catch it up again.
            if (lead >= 0 && dueEpoch >= 0) Reminders.markFired(context, cardId, dueEpoch, lead)
            val cw = app.repo.cardWithDue(cardId) ?: return@runAsync
            if (cw.card.hasDues && cw.due.dueDate.toEpochDay() == dueEpoch && !cw.due.lastCyclePaid) {
                val minDue = cw.paymentSummary?.minDuePaise?.takeIf { it > 0L }
                    ?: runCatching { app.repo.ledger.latestStatementForCard(cardId)?.minDuePaise }.getOrNull()
                Notifications.showDue(context, cw, minDuePaise = minDue)
            }
        }
    }
}

/** Notification buttons: WhatsApp/Telegram-style inline "Already paid" amount entry, and snooze. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cardId = Reminders.cardIdFrom(intent) ?: return
        val dueEpoch = intent.getLongExtra(Reminders.EXTRA_DUE, -1)
        runAsync(context) { app ->
            when (intent.action) {
                ACTION_PAID -> {
                    val replyRaw = RemoteInput.getResultsFromIntent(intent)
                        ?.getCharSequence(Notifications.KEY_PAID_AMOUNT)
                        ?.toString()
                        ?.trim()
                    if (replyRaw != null) {
                        val parsedPaise = Money.parse(replyRaw)?.takeIf { it > 0L }
                        val cwBefore = app.repo.cardWithDue(cardId) ?: return@runAsync
                        if (parsedPaise == null) {
                            Notifications.showDue(
                                context = context,
                                cw = cwBefore,
                                feedbackText = "Enter a valid amount (e.g. ${Money.toInput(cwBefore.card.outstandingPaise)})",
                            )
                            return@runAsync
                        }
                        app.repo.markPaid(cardId, dueEpoch, parsedPaise)
                        val cwAfter = app.repo.cardWithDue(cardId) ?: return@runAsync
                        val remaining = cwAfter.card.outstandingPaise.coerceAtLeast(0L)
                        val minDuePaid = cwAfter.paymentSummary?.isMinimumDuePaid == true
                        Notifications.showPaidConfirmation(
                            context = context,
                            card = cwAfter.card,
                            paidPaise = parsedPaise,
                            remainingPaise = remaining,
                            minDuePaid = minDuePaid,
                        )
                    } else {
                        // Legacy non-reply fallback: marks full pending amount paid.
                        Notifications.cancel(context, cardId)
                        val c = app.repo.cardOnce(cardId) ?: return@runAsync
                        app.repo.markPaid(cardId, dueEpoch, c.outstandingPaise)
                    }
                }
                ACTION_SNOOZE -> {
                    Notifications.cancel(context, cardId)
                    val c = app.repo.cardOnce(cardId)
                    val preferred = c?.let {
                        java.time.LocalTime.of(it.reminderHour.coerceIn(0, 23), it.reminderMinute.coerceIn(0, 59))
                    }
                    Reminders.snooze(context, cardId, dueEpoch, preferred)
                }
            }
        }
    }

    companion object {
        const val ACTION_PAID = "com.devanandsb.ccmanager.action.PAID"
        const val ACTION_SNOOZE = "com.devanandsb.ccmanager.action.SNOOZE"

        /** Immutable PendingIntent for non-RemoteInput actions (e.g. Remind later). */
        fun intent(context: Context, action: String, cardId: Long, dueEpoch: Long): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                (cardId % Int.MAX_VALUE).toInt() + if (action == ACTION_PAID) 10_000 else 20_000,
                Intent(context, ActionReceiver::class.java)
                    .setAction(action)
                    .setData("cards://action/$cardId".toUri())
                    .putExtra(Reminders.EXTRA_DUE, dueEpoch),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        /** Mutable PendingIntent required by Android 12+ so RemoteInput carries the typed paid amount. */
        fun replyIntent(context: Context, cardId: Long, dueEpoch: Long): PendingIntent {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            return PendingIntent.getBroadcast(
                context,
                (cardId % Int.MAX_VALUE).toInt() + 30_000,
                Intent(context, ActionReceiver::class.java)
                    .setAction(ACTION_PAID)
                    .setData("cards://action/reply/$cardId".toUri())
                    .putExtra(Reminders.EXTRA_DUE, dueEpoch),
                flags,
            )
        }
    }
}

/**
 * Alarms do not survive reboot or clock changes; rebuild them. Also runs when exact-alarm permission is
 * granted (AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED), so inexact alarms become exact.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in EXPECTED_ACTIONS) return
        runAsync(context) { Reminders.rescheduleAll(context) }
    }

    private companion object {
        val EXPECTED_ACTIONS = buildSet {
            add(Intent.ACTION_BOOT_COMPLETED)
            add(Intent.ACTION_MY_PACKAGE_REPLACED)
            add(Intent.ACTION_TIME_CHANGED)
            add(Intent.ACTION_TIMEZONE_CHANGED)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
            }
        }
    }
}
