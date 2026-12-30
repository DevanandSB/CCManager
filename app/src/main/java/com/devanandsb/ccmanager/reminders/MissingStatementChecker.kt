package com.devanandsb.ccmanager.reminders

import android.content.Context
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.ImportLog
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.domain.Billing
import com.devanandsb.ccmanager.domain.Issuers
import com.devanandsb.ccmanager.ingest.Text
import com.devanandsb.ccmanager.security.EncryptedStateStore
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class MissingStatementAlert(
    val card: Card,
    val statementDate: LocalDate,
    val gmailConnected: Boolean,
)

object MissingStatementChecker {
    private const val PREF_NAME = "missing_stmt_reminders"
    private const val KEY_PREFIX = "sent_"
    private const val PRUNE_DAYS = 60L
    private val PENDING_EMAIL_OUTCOMES = setOf("locked", "unmatched")
    private val EMAIL_MASK_LAST4_RX = Regex("(?<![A-Za-z0-9])[xX*•×]{2,}\\s*(\\d{4})(?!\\d)")
    private val EMAIL_ENDING_LAST4_RX = Regex("(?i)\\b(?:ending(?:\\s+(?:in|with))?|last\\s*4(?:\\s+digits)?|card\\s+no\\.?)[\\s:*-]*(\\d{4})(?!\\d)")

    internal fun emailLast4s(text: String): Set<String> {
        val out = LinkedHashSet<String>()
        out.addAll(Text.allLast4s(text))
        EMAIL_MASK_LAST4_RX.findAll(text).forEach { out.add(it.groupValues[1]) }
        EMAIL_ENDING_LAST4_RX.findAll(text).forEach { out.add(it.groupValues[1]) }
        return out
    }

    /** Most recent statement date for [card] that is on or before [today]. */
    fun latestStatementDate(card: Card, today: LocalDate): LocalDate {
        val ym = YearMonth.from(today)
        val curr = Billing.statementDate(ym, card.statementDay)
        return if (curr.isAfter(today)) {
            Billing.statementDate(ym.minusMonths(1), card.statementDay)
        } else {
            curr
        }
    }

    /**
     * Returns true when [card]'s billing cycle anchored at [stmtDate] already has either a saved
     * statement or a fetched email statement waiting to be unlocked/assigned in [importLog].
     */
    fun isCycleCovered(
        card: Card,
        stmtDate: LocalDate,
        statements: List<Statement>,
        importLog: List<ImportLog> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val cycleStartDay = stmtDate.minusDays(10).toEpochDay()
        val hasSavedStatement = statements.any { s ->
            s.cardId == card.id && s.statementEpochDay >= cycleStartDay
        }
        if (hasSavedStatement) return true

        if (importLog.isEmpty()) return false
        val emailCutoff = stmtDate.minusDays(5)
        return importLog.any { entry ->
            if (entry.outcome !in PENDING_EMAIL_OUTCOMES) return@any false
            if (entry.key.startsWith("file:")) return@any false
            val receivedDate = Instant.ofEpochMilli(entry.receivedAt).atZone(zoneId).toLocalDate()
            if (receivedDate.isBefore(emailCutoff)) return@any false
            val detectedIssuer = Issuers.bySender(entry.sender)
                ?: Issuers.detect("${entry.subject} ${entry.detail}")?.let { Issuers.byName(it) }
                ?: return@any false
            if (!Issuers.sameIssuer(card.issuer, detectedIssuer.name)) return@any false
            val mentionedLast4s = emailLast4s("${entry.subject} ${entry.detail}")
            mentionedLast4s.isEmpty() || card.last4 in mentionedLast4s
        }
    }

    /**
     * Returns cards that are >= 2 days past their latest statement date without a fetched/uploaded
     * statement for the current billing cycle and have not already been notified for that cycle.
     */
    fun findDueAlerts(
        cards: List<Card>,
        statements: List<Statement>,
        gmailConnected: Boolean,
        alreadyNotifiedKeys: Set<String>,
        today: LocalDate = LocalDate.now(),
        importLog: List<ImportLog> = emptyList(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<MissingStatementAlert> {
        return cards.mapNotNull { card ->
            if (!card.isCredit || card.archivedAt != null || !card.billingSet) return@mapNotNull null
            val stmtDate = latestStatementDate(card, today)
            if (today.isBefore(stmtDate.plusDays(2))) return@mapNotNull null

            if (isCycleCovered(card, stmtDate, statements, importLog, zoneId)) return@mapNotNull null

            val key = dedupeKey(card.id, stmtDate.toEpochDay())
            if (key in alreadyNotifiedKeys) return@mapNotNull null

            MissingStatementAlert(
                card = card,
                statementDate = stmtDate,
                gmailConnected = gmailConnected,
            )
        }
    }

    fun dedupeKey(cardId: Long, statementEpochDay: Long): String = "${cardId}_$statementEpochDay"

    private fun store(context: Context) =
        EncryptedStateStore.get(context, "missing_stmt", legacyPrefsName = PREF_NAME)

    fun loadNotifiedKeys(context: Context): Set<String> {
        return store(context).allKeys()
            .asSequence()
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .toSet()
    }

    fun markNotified(
        context: Context,
        cardId: Long,
        statementEpochDay: Long,
        today: LocalDate = LocalDate.now(),
    ) {
        val prefs = store(context)
        val cutoff = today.toEpochDay() - PRUNE_DAYS
        val entries = prefs.allEntries()
        prefs.edit {
            for ((k, v) in entries) {
                if (k.startsWith(KEY_PREFIX) && ((v as? Number)?.toLong() ?: 0L) < cutoff) {
                    remove(k)
                }
            }
            putLong("$KEY_PREFIX${dedupeKey(cardId, statementEpochDay)}", statementEpochDay)
        }
    }

    fun clearHistory(context: Context) {
        store(context).edit { clear() }
    }
}
