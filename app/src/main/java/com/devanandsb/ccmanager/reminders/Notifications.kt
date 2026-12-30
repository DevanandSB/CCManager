package com.devanandsb.ccmanager.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import com.devanandsb.ccmanager.MainActivity
import com.devanandsb.ccmanager.R
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Money
import com.devanandsb.ccmanager.ui.CardArts
import java.time.LocalDate
import java.time.temporal.ChronoUnit

object Notifications {
    const val CHANNEL = "due_reminders"
    const val CHANNEL_STATEMENTS = "statements"
    const val EXTRA_OPEN_CARD = "open_card"
    const val EXTRA_OPEN_STATEMENT = "open_statement"
    const val EXTRA_OPEN_UPLOAD = "open_upload"
    const val KEY_PAID_AMOUNT = "reply_paid_amount"

    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, "Bill reminders", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "Reminders before a credit card bill is due" }
        val st = NotificationChannel(CHANNEL_STATEMENTS, "New statements", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "When a new credit card statement arrives by email" }
        try {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannels(listOf(ch, st))
        } catch (_: Throwable) {}
    }

    /** Single unified notification ID per card so one card never stacks duplicate alerts. */
    fun notificationId(cardId: Long) = (cardId % Int.MAX_VALUE).toInt() + 1000

    /** Distinct notification ID for missing-statement upload prompts so it does not overwrite due alerts. */
    fun missingStatementNotificationId(cardId: Long) = (cardId % Int.MAX_VALUE).toInt() + 500_000

    fun enabled(context: Context): Boolean = try {
        NotificationManagerCompat.from(context).areNotificationsEnabled()
    } catch (_: Throwable) {
        false
    }

    private fun isDataLockdownActive(context: Context): Boolean =
        runCatching { com.devanandsb.ccmanager.CardsApp.from(context).prefs.completeDataLockdown }.getOrDefault(false)

    private fun buildAlreadyPaidAction(
        context: Context,
        cardId: Long,
        dueEpoch: Long,
        pendingPaise: Long,
    ): NotificationCompat.Action {
        val suggested = if (pendingPaise > 0L) Money.toInput(pendingPaise) else "0"
        val remoteInput = RemoteInput.Builder(KEY_PAID_AMOUNT)
            .setLabel("Enter paid amount (e.g. $suggested)")
            .setAllowFreeFormInput(true)
            .build()
        return NotificationCompat.Action.Builder(
            0,
            "Already paid",
            ActionReceiver.replyIntent(context, cardId, dueEpoch),
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .setShowsUserInterface(false)
            .build()
    }

    fun showDue(context: Context, cw: CardWithDue, minDuePaise: Long? = null, feedbackText: String? = null) {
        if (isDataLockdownActive(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val c = cw.card
        val due = cw.due
        val dueEpoch = due.dueDate.toEpochDay()
        val summary = cw.paymentSummary
        val pendingPaise = c.outstandingPaise.coerceAtLeast(0L)
        val pendingText = if (pendingPaise > 0L) Money.inr(pendingPaise, true) else "₹0"
        val effMin = summary?.minDuePaise?.takeIf { it > 0L }
            ?: minDuePaise?.takeIf { it > 0L }
            ?: com.devanandsb.ccmanager.domain.Billing.estimatedMinimumDuePaise(pendingPaise, c.issuer)
        val minText = effMin.takeIf { it > 0L }?.let { Money.inr(it, true) }
        val minDuePaid = summary?.isMinimumDuePaid == true
        val dueLong = Dates.long(due.dueDate)
        val badgeText = when {
            minDuePaid -> "Minimum Due paid"
            due.daysLeft < 0 -> "${-due.daysLeft}d overdue"
            due.daysLeft == 0L -> "Due today"
            else -> "${due.daysLeft}d left"
        }
        val headline = when {
            !feedbackText.isNullOrBlank() -> feedbackText
            minDuePaid -> "Minimum Due paid · Pending $pendingText"
            due.daysLeft < 0 -> "Bill overdue by ${-due.daysLeft} day${if (due.daysLeft == -1L) "" else "s"}"
            due.daysLeft == 0L -> "Bill due today"
            due.daysLeft == 1L -> "Bill due tomorrow"
            else -> "Bill due in ${due.daysLeft} days"
        }

        val open = PendingIntent.getActivity(
            context, notificationId(c.id),
            Intent(context, MainActivity::class.java)
                .setData("cards://card/${c.id}".toUri())
                .putExtra(EXTRA_OPEN_CARD, c.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val banner = createBillBannerBitmap(
            card = c,
            badgeText = badgeText,
            isUrgent = !minDuePaid && due.daysLeft <= 3,
            isMinDuePaid = minDuePaid,
            dueDateText = dueLong,
            minDueText = minText,
            pendingAmountText = pendingText,
        )

        val collapsedText = buildString {
            append("Pending $pendingText · Due $dueLong")
            if (minDuePaid) append(" · Minimum Due paid")
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setLargeIcon(createSmallCardBitmap(c))
            .setColor(c.color.toInt())
            .setSubText("${c.issuer} · •• ${c.last4}")
            .setContentTitle("${c.nickname} •• ${c.last4}")
            .setContentText(collapsedText)
            .setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(banner)
                    .bigLargeIcon(null as Bitmap?)
                    .setBigContentTitle(headline)
                    .setSummaryText("•• ${c.last4} · Pending $pendingText · Due $dueLong"),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(buildAlreadyPaidAction(context, c.id, dueEpoch, pendingPaise))
            .addAction(0, "Remind later", ActionReceiver.intent(context, ActionReceiver.ACTION_SNOOZE, c.id, dueEpoch))
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(c.id), n)
    }

    /** Shows a concise confirmation update right after inline notification reply marks a bill fully paid. */
    fun showPaidConfirmation(context: Context, card: Card, paidPaise: Long, remainingPaise: Long, minDuePaid: Boolean) {
        if (isDataLockdownActive(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context, notificationId(card.id),
            Intent(context, MainActivity::class.java)
                .setData("cards://card/${card.id}".toUri())
                .putExtra(EXTRA_OPEN_CARD, card.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val paidStr = Money.inr(paidPaise, true)
        val body = when {
            remainingPaise <= 0L -> "$paidStr recorded · Paid in full"
            minDuePaid -> "$paidStr recorded · Minimum Due paid · Pending ${Money.inr(remainingPaise, true)}"
            else -> "$paidStr recorded · Pending ${Money.inr(remainingPaise, true)}"
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setLargeIcon(createSmallCardBitmap(card))
            .setColor(card.color.toInt())
            .setSubText("${card.issuer} · •• ${card.last4}")
            .setContentTitle("${card.nickname} •• ${card.last4}")
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notificationId(card.id), n)
    }

    fun showStatement(context: Context, card: Card, s: Statement) {
        cancelMissingStatement(context, card.id)
        if (isDataLockdownActive(context)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val pendingPaise = (s.totalDuePaise ?: card.outstandingPaise).coerceAtLeast(0L)
        val total = s.totalDuePaise?.let { Money.inr(it, true) } ?: "See statement"
        val effMin = com.devanandsb.ccmanager.domain.Billing.effectiveMinimumDuePaise(pendingPaise, s.minDuePaise, card.issuer)
        val min = effMin.takeIf { it > 0L }?.let { Money.inr(it, true) }
        val dueDate = s.dueEpochDay?.let { LocalDate.ofEpochDay(it) }
        val dueLong = dueDate?.let { Dates.long(it) } ?: "Check app"
        val daysLeft = dueDate?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) }
        val badgeText = when {
            pendingPaise <= 0L -> "Paid"
            daysLeft == null -> "New bill"
            daysLeft < 0 -> "${-daysLeft}d overdue"
            daysLeft == 0L -> "Due today"
            else -> "${daysLeft}d left"
        }
        val headline = when {
            pendingPaise <= 0L -> "Statement paid · ₹0 due"
            daysLeft == null -> "New statement ready"
            daysLeft < 0 -> "Bill overdue by ${-daysLeft} day${if (daysLeft == -1L) "" else "s"}"
            daysLeft == 0L -> "Bill due today"
            daysLeft == 1L -> "Bill due tomorrow"
            else -> "Bill due in $daysLeft days"
        }

        val open = PendingIntent.getActivity(
            context, notificationId(card.id),
            Intent(context, MainActivity::class.java)
                .setData("cards://statement/${s.id}".toUri())
                .putExtra(EXTRA_OPEN_STATEMENT, s.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val banner = createBillBannerBitmap(
            card = card,
            badgeText = badgeText,
            isUrgent = pendingPaise > 0L && daysLeft != null && daysLeft <= 3,
            isMinDuePaid = false,
            dueDateText = dueLong,
            minDueText = min,
            pendingAmountText = total,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_STATEMENTS)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setLargeIcon(createSmallCardBitmap(card))
            .setColor(card.color.toInt())
            .setSubText("${card.issuer} · •• ${card.last4}")
            .setContentTitle("${card.nickname} •• ${card.last4}")
            .setContentText("Pending $total · Due $dueLong")
            .setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(banner)
                    .bigLargeIcon(null as Bitmap?)
                    .setBigContentTitle(headline)
                    .setSummaryText("•• ${card.last4} · Pending $total · Due $dueLong"),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)

        if (s.dueEpochDay != null && pendingPaise > 0L) {
            builder.addAction(buildAlreadyPaidAction(context, card.id, s.dueEpochDay, pendingPaise))
            builder.addAction(0, "Remind later", ActionReceiver.intent(context, ActionReceiver.ACTION_SNOOZE, card.id, s.dueEpochDay))
        }
        NotificationManagerCompat.from(context).notify(notificationId(card.id), builder.build())
    }

    /** Sends a realistic BigPictureStyle test notification matching the redesigned card-face layout. */
    fun sendTestPreview(context: Context, sample: CardWithDue?): Boolean {
        if (isDataLockdownActive(context)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        createChannel(context)
        val previewCard = sample?.card ?: Card(
            id = 999_001L,
            nickname = "Demo Card",
            issuer = "HDFC Bank",
            network = "Visa",
            last4 = "4321",
            color = 0xFF9C6C19L,
            outstandingPaise = 339_662L,
        )
        val dueDate = sample?.due?.dueDate ?: LocalDate.of(2026, 12, 15)
        val daysLeft = sample?.due?.daysLeft ?: 2L
        val amountPaise = sample?.card?.outstandingPaise?.takeIf { it > 0L } ?: 339_662L
        val minPaise = sample?.paymentSummary?.minDuePaise?.takeIf { it > 0L }
            ?: com.devanandsb.ccmanager.domain.Billing.estimatedMinimumDuePaise(amountPaise, previewCard.issuer)
        val minDuePaid = sample?.paymentSummary?.isMinimumDuePaid == true

        val pendingText = Money.inr(amountPaise, true)
        val min = Money.inr(minPaise, true)
        val dueLong = Dates.long(dueDate)
        val badgeText = when {
            minDuePaid -> "Minimum Due paid"
            daysLeft < 0 -> "${-daysLeft}d overdue"
            daysLeft == 0L -> "Due today"
            else -> "${daysLeft}d left"
        }
        val headline = when {
            minDuePaid -> "Minimum Due paid · Pending $pendingText"
            daysLeft < 0 -> "Bill overdue by ${-daysLeft} day${if (daysLeft == -1L) "" else "s"}"
            daysLeft == 0L -> "Bill due today"
            daysLeft == 1L -> "Bill due tomorrow"
            else -> "Bill due in $daysLeft days"
        }

        val open = PendingIntent.getActivity(
            context, 999_001,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val banner = createBillBannerBitmap(
            card = previewCard,
            badgeText = badgeText,
            isUrgent = !minDuePaid && daysLeft <= 3,
            isMinDuePaid = minDuePaid,
            dueDateText = dueLong,
            minDueText = min,
            pendingAmountText = pendingText,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setLargeIcon(createSmallCardBitmap(previewCard))
            .setColor(previewCard.color.toInt())
            .setSubText("${previewCard.issuer} · Preview")
            .setContentTitle("${previewCard.nickname} •• ${previewCard.last4}")
            .setContentText("Pending $pendingText · Due $dueLong")
            .setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(banner)
                    .bigLargeIcon(null as Bitmap?)
                    .setBigContentTitle(headline)
                    .setSummaryText("•• ${previewCard.last4} · Pending $pendingText · Due $dueLong"),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(999_001, n)
        return true
    }

    /**
     * Renders a crisp wide BigPictureStyle banner featuring the actual miniature Card Face on the left
     * and Pending Amount, Due Date, Card Last 4 Digits, and Minimum Due / Minimum Due paid status on the right.
     */
    private fun createBillBannerBitmap(
        card: Card,
        badgeText: String,
        isUrgent: Boolean,
        isMinDuePaid: Boolean,
        dueDateText: String,
        minDueText: String?,
        pendingAmountText: String,
    ): Bitmap {
        val w = 1040
        val h = 440
        val bmp = createBitmap(w, h)
        val canvas = Canvas(bmp)

        // Outer Brushed Platinum dark surface container
        val outerRect = RectF(4f, 4f, w - 4f, h - 4f)
        val outerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(Color.rgb(24, 26, 32), Color.rgb(17, 18, 22)),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(outerRect, 36f, 36f, outerBg)
        canvas.drawRoundRect(
            outerRect,
            36f,
            36f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = Color.argb(42, 255, 255, 255)
            },
        )

        // Left side: physical Card Face (1.586 aspect ratio: 430 x 271)
        val cardLeft = 36f
        val cardTop = 84f
        val cardW = 420f
        val cardH = 265f
        val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)
        val art = CardArts.resolve(card)
        val isLightCard = art?.light == true
        val cardStops = when {
            art != null && art.colors.size >= 2 -> art.colors.map { it.toInt() }.toIntArray()
            else -> intArrayOf(card.color.toInt(), darken(card.color.toInt(), 0.56f))
        }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cardRect.left, cardRect.top, cardRect.right, cardRect.bottom,
                cardStops, null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(cardRect, 26f, 26f, cardPaint)
        // Subtle card sheen border
        canvas.drawRoundRect(
            cardRect,
            26f,
            26f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (isLightCard) Color.argb(40, 0, 0, 0) else Color.argb(65, 255, 255, 255)
            },
        )
        val cardInk = if (isLightCard) Color.rgb(21, 23, 28) else Color.WHITE
        val cardDim = if (isLightCard) Color.argb(175, 21, 23, 28) else Color.argb(190, 255, 255, 255)

        // Bank badge + Card Nickname inside card face
        val badgeCx = cardLeft + 44f
        val badgeCy = cardTop + 46f
        canvas.drawCircle(badgeCx, badgeCy, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isLightCard) Color.argb(26, 0, 0, 0) else Color.argb(45, 255, 255, 255)
        })
        canvas.drawText(
            card.issuer.trim().take(2).uppercase(),
            badgeCx,
            badgeCy + 6.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardInk
                textSize = 16f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            },
        )
        val nickText = if (card.nickname.length > 18) card.nickname.take(17) + "…" else card.nickname
        canvas.drawText(
            nickText,
            cardLeft + 78f,
            cardTop + 43f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardInk
                textSize = 23f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            },
        )
        canvas.drawText(
            card.issuer,
            cardLeft + 78f,
            cardTop + 67f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardDim
                textSize = 16f
            },
        )

        // Card last 4 digits prominently inside Card Face
        canvas.drawText(
            "••••  ${card.last4}",
            cardLeft + 26f,
            cardTop + cardH - 58f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardInk
                textSize = 26f
                letterSpacing = 0.08f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            },
        )

        // Network label bottom-right of Card Face
        canvas.drawText(
            card.network.uppercase(),
            cardRect.right - 26f,
            cardTop + cardH - 26f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardDim
                textSize = 18f
                textAlign = Paint.Align.RIGHT
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            },
        )
        canvas.drawText(
            "LAST 4: ${card.last4}",
            cardLeft + 26f,
            cardTop + cardH - 26f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cardDim
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            },
        )

        // Right side: Status pill + Pending Amount + Due Date + Min Due
        val rx = cardRect.right + 44f
        val rightEdge = w - 40f

        // Urgency / Minimum Due paid pill
        val (pillBg, pillInk) = when {
            isMinDuePaid -> Color.rgb(209, 247, 227) to Color.rgb(6, 78, 43)
            isUrgent -> Color.rgb(255, 218, 214) to Color.rgb(147, 0, 10)
            else -> Color.rgb(44, 48, 61) to Color.rgb(223, 226, 243)
        }
        val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pillInk
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val pillW = pillTextPaint.measureText(badgeText) + 36f
        val pillRect = RectF(rx, 46f, rx + pillW, 92f)
        canvas.drawRoundRect(pillRect, 23f, 23f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBg })
        canvas.drawText(badgeText, pillRect.left + 18f, pillRect.top + 31f, pillTextPaint)

        // Pending Amount hero
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(184, 186, 196)
            textSize = 21f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("PENDING AMOUNT", rx, 152f, labelPaint)
        canvas.drawText(
            pendingAmountText,
            rx,
            218f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(243, 244, 246)
                textSize = 58f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            },
        )

        // Hairline divider
        canvas.drawLine(rx, 256f, rightEdge, 256f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            strokeWidth = 2f
        })

        // Bottom metadata row: Due date & Minimum due
        val metaValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(243, 244, 246)
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("DUE DATE", rx, 304f, labelPaint)
        canvas.drawText(dueDateText, rx, 344f, metaValPaint)

        if (!minDueText.isNullOrBlank()) {
            val rightLabel = Paint(labelPaint).apply { textAlign = Paint.Align.RIGHT }
            val rightVal = Paint(metaValPaint).apply {
                textAlign = Paint.Align.RIGHT
                if (isMinDuePaid) color = Color.rgb(52, 211, 153)
            }
            canvas.drawText(if (isMinDuePaid) "MIN DUE PAID" else "MINIMUM DUE", rightEdge, 304f, rightLabel)
            canvas.drawText(minDueText, rightEdge, 344f, rightVal)
        }

        // Subtle footer hint on right side
        canvas.drawText(
            "Tap Already paid to enter amount",
            rx,
            396f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(145, 184, 186, 196)
                textSize = 18f
            },
        )

        return bmp
    }

    /** Crisp miniature card thumbnail for collapsed notification slot. */
    private fun createSmallCardBitmap(card: Card): Bitmap {
        val size = 192
        val bmp = createBitmap(size, size)
        val canvas = Canvas(bmp)
        val cardRect = RectF(6f, 37f, 186f, 155f)
        val art = CardArts.resolve(card)
        val stops = when {
            art != null && art.colors.size >= 2 -> art.colors.map { it.toInt() }.toIntArray()
            else -> intArrayOf(card.color.toInt(), darken(card.color.toInt(), 0.58f))
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(6f, 37f, 186f, 155f, stops, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(cardRect, 16f, 16f, bgPaint)

        val chipRect = RectF(24f, 71f, 58f, 95f)
        canvas.drawRoundRect(
            chipRect, 5f, 5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    chipRect.left, chipRect.top, chipRect.right, chipRect.bottom,
                    Color.rgb(246, 231, 180), Color.rgb(198, 158, 72), Shader.TileMode.CLAMP,
                )
            },
        )
        val inkColor = if (art?.light == true) Color.rgb(21, 23, 28) else Color.WHITE
        val last4Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("•• ${card.last4}", 24f, 137f, last4Paint)
        return bmp
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    fun showMissingStatement(
        context: Context,
        card: Card,
        statementDate: LocalDate,
        gmailConnected: Boolean,
    ): Boolean {
        if (isDataLockdownActive(context)) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        createChannel(context)

        val dateLabel = Dates.short(statementDate)
        val body = if (gmailConnected) {
            "No statement fetched yet for $dateLabel cycle. Tap to upload the PDF statement."
        } else {
            "Your $dateLabel statement should be ready. Tap to upload the PDF statement."
        }

        val notifId = missingStatementNotificationId(card.id)
        val open = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java)
                .setData("cards://card/${card.id}?upload=true".toUri())
                .putExtra(EXTRA_OPEN_CARD, card.id)
                .putExtra(EXTRA_OPEN_UPLOAD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val n = NotificationCompat.Builder(context, CHANNEL_STATEMENTS)
            .setSmallIcon(R.drawable.ic_stat_card)
            .setLargeIcon(createSmallCardBitmap(card))
            .setColor(card.color.toInt())
            .setSubText("${card.issuer} · •• ${card.last4}")
            .setContentTitle("Upload ${card.nickname} statement")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(notifId, n)
        return true
    }

    fun cancelMissingStatement(context: Context, cardId: Long) {
        NotificationManagerCompat.from(context).cancel(missingStatementNotificationId(cardId))
    }

    fun cancel(context: Context, cardId: Long) {
        val mgr = NotificationManagerCompat.from(context)
        mgr.cancel(notificationId(cardId))
        mgr.cancel(missingStatementNotificationId(cardId))
    }

    fun cancelAll(context: Context) {
        try { NotificationManagerCompat.from(context).cancelAll() } catch (_: Exception) {}
    }
}
