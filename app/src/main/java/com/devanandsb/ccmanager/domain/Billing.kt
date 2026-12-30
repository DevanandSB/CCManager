package com.devanandsb.ccmanager.domain

import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.Payment
import com.devanandsb.ccmanager.data.Repo
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.data.Txn
import com.devanandsb.ccmanager.data.isCredit
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.min

/** Payment status derived from the bank-standard minimum amount due and total cycle bill. */
enum class BillPaymentStatus {
    NO_DUE,
    PAID,
    MINIMUM_DUE_PAID,
    PARTIALLY_PAID,
    UNPAID,
}

data class CyclePaymentSummary(
    val totalBillPaise: Long,
    val paidPaise: Long,
    val pendingPaise: Long,
    val minDuePaise: Long,
    val status: BillPaymentStatus,
) {
    val isPaid: Boolean get() = status == BillPaymentStatus.PAID || status == BillPaymentStatus.NO_DUE
    val isMinimumDuePaid: Boolean get() = status == BillPaymentStatus.MINIMUM_DUE_PAID
    val isPartiallyPaid: Boolean get() = status == BillPaymentStatus.PARTIALLY_PAID

    val label: String?
        get() = when (status) {
            BillPaymentStatus.PAID, BillPaymentStatus.NO_DUE -> "Paid"
            BillPaymentStatus.MINIMUM_DUE_PAID -> "Minimum Due paid"
            BillPaymentStatus.PARTIALLY_PAID -> "Part paid"
            BillPaymentStatus.UNPAID -> null
        }
}

/**
 * The cycle a card is currently in.
 * [dueDate] is the next date the user has to act on: the latest statement's due date, or, once
 * that has been marked paid, the next cycle's.
 */
data class DueInfo(
    val statementDate: LocalDate,
    val dueDate: LocalDate,
    val daysLeft: Long,
    val overdue: Boolean,
    /** The most recent generated statement is settled (we are now showing the next cycle). */
    val lastCyclePaid: Boolean,
)

data class CardWithDue(
    val card: Card,
    val due: DueInfo,
    val postSpendPaise: Long = 0L,
    val postRefundSurplusPaise: Long = 0L,
    val paymentSummary: CyclePaymentSummary? = null,
) {
    /** Total limit used = Pending bill due + New spends after statement date (less any post-statement refund surplus). */
    val totalUsedPaise: Long
        get() = if (!card.isCredit) 0L
        else (card.outstandingPaise.coerceAtLeast(0L) + postSpendPaise.coerceAtLeast(0L) - postRefundSurplusPaise.coerceAtLeast(0L)).coerceAtLeast(0L)

    /** Available credit limit = Credit limit - (Pending amount + New spends after statement date). */
    val availableLimitPaise: Long
        get() = if (!card.isCredit || card.limitPaise <= 0L) 0L else (card.limitPaise - totalUsedPaise).coerceAtLeast(0L)

    val utilization: Float
        get() = if (!card.isCredit || card.limitPaise <= 0L) 0f
        else (totalUsedPaise.toDouble() / card.limitPaise.toDouble()).toFloat().coerceIn(0f, 1f)
}

object Billing {
    fun statementDate(ym: YearMonth, day: Int): LocalDate = ym.atDay(min(day.coerceAtLeast(1), ym.lengthOfMonth()))

    /**
     * Due date source of truth: the latest parsed statement for the current cycle when there is
     * one, else statement day + offset from the card settings.
     */
    fun dueInfo(card: Card, payments: List<Payment>, today: LocalDate = LocalDate.now(), statements: List<Statement> = emptyList()): DueInfo {
        var ym = YearMonth.from(today)
        var stmt = statementDate(ym, card.statementDay)
        if (stmt.isAfter(today)) {
            ym = ym.minusMonths(1)
            stmt = statementDate(ym, card.statementDay)
        }
        var due = stmt.plusDays(card.dueOffsetDays.toLong())
        var cycleYm = ym
        var cycleStmtDay = card.statementDay
        var cycleDueOffset = card.dueOffsetDays

        val parsed = statements.asSequence()
            .filter { it.cardId == card.id }
            .maxWithOrNull(compareBy<Statement> { it.statementEpochDay }.thenBy { it.id })
        // A statement in credit ("Cr", total ≤ 0) has nothing to pay this cycle.
        var nothingDue = false
        var hasActiveParsedStatement = false
        if (parsed != null) {
            val pStmt = LocalDate.ofEpochDay(parsed.statementEpochDay)
            val stmtDiff = kotlin.math.abs(ChronoUnit.DAYS.between(stmt, pStmt))
            val nextMonthStmt = statementDate(ym.plusMonths(1), card.statementDay)
            val nextStmtDiff = kotlin.math.abs(ChronoUnit.DAYS.between(nextMonthStmt, pStmt))
            val matchesCurrent = stmtDiff <= 5L
            val matchesNextEarly = card.billingSet && !matchesCurrent && nextStmtDiff <= 5L
            val windowOk = if (card.billingSet) (matchesCurrent || matchesNextEarly) else !pStmt.isBefore(stmt.minusDays(10))
            if (!pStmt.isAfter(today) && windowOk) {
                if (matchesNextEarly) cycleYm = ym.plusMonths(1)
                val pDue = parsed.dueEpochDay?.let { LocalDate.ofEpochDay(it) }
                val dueGap = pDue?.let { ChronoUnit.DAYS.between(pStmt, it) }
                if (pDue != null && dueGap != null && dueGap in 0..60) {
                    stmt = pStmt
                    due = pDue
                } else {
                    stmt = pStmt
                    due = pStmt.plusDays(card.dueOffsetDays.toLong())
                }
                if (!card.billingSet) {
                    cycleYm = YearMonth.from(pStmt)
                    cycleStmtDay = pStmt.dayOfMonth
                    if (dueGap != null && dueGap in 0..60) cycleDueOffset = dueGap.toInt()
                }
                val effectiveDue = Repo.effectiveStatementDuePaise(parsed, card.limitPaise)
                nothingDue = effectiveDue != null && effectiveDue <= 0L && card.outstandingPaise <= 0L
                hasActiveParsedStatement = (effectiveDue ?: 0L) > 0L || card.outstandingPaise > 0L
            }
        }
        val created = Instant.ofEpochMilli(card.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
        // A partial payment (or an unapplied payment row while balance > 0) must NEVER mark a due date settled
        // and jump to next month while outstandingPaise > 0.
        val paidDueDays = if (card.outstandingPaise <= 0L) {
            payments.asSequence().filter { it.cardId == card.id }.map { it.dueEpochDay }.toList()
        } else {
            emptyList()
        }
        val dueEpoch = due.toEpochDay()
        val duePaid = paidDueDays.any { kotlin.math.abs(it - dueEpoch) <= 10L }

        // A freshly added card without an unpaid statement treats a past cycle as settled;
        // if an uploaded unpaid statement still has pending due (outstanding > 0), keep it visible!
        // Conversely, if SMS/manual payments reduced outstanding down to 0, mark the active cycle settled.
        val beforeCreatedSettled = due.isBefore(created) && (!hasActiveParsedStatement || card.outstandingPaise <= 0L)
        val settled = duePaid || beforeCreatedSettled || nothingDue || (hasActiveParsedStatement && card.outstandingPaise <= 0L)
        if (!settled) {
            val days = ChronoUnit.DAYS.between(today, due)
            return DueInfo(stmt, due, days, overdue = days < 0, lastCyclePaid = false)
        }
        var nextYm = cycleYm.plusMonths(1)
        var nextStmt = statementDate(nextYm, cycleStmtDay)
        var nextDue = nextStmt.plusDays(cycleDueOffset.toLong())
        while (nextDue.isBefore(today)) {
            nextYm = nextYm.plusMonths(1)
            nextStmt = statementDate(nextYm, cycleStmtDay)
            nextDue = nextStmt.plusDays(cycleDueOffset.toLong())
        }
        val cyclePaid = duePaid || nothingDue || (card.outstandingPaise <= 0L)
        return DueInfo(nextStmt, nextDue, ChronoUnit.DAYS.between(today, nextDue), overdue = false, lastCyclePaid = cyclePaid)
    }

    fun parseLeads(s: String): List<Int> =
        s.split(',', ' ').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0..60 }.distinct().sortedDescending()

    /**
     * Exact bank-style Minimum Amount Due estimation used when a statement or manual card does not
     * provide an explicit MAD:
     * - Most Indian banks (HDFC, ICICI, Axis, SBI, Kotak, etc.): 5% of Total Amount Due, floor ₹200.
     * - BOBCARD (Bank of Baroda): 2% of Total Amount Due, floor ₹100.
     * - Rounded up to the next ₹10 and capped at [totalDuePaise].
     */
    fun estimatedMinimumDuePaise(totalDuePaise: Long, issuer: String = ""): Long {
        if (totalDuePaise <= 0L) return 0L
        val isBob = issuer.contains("bob", ignoreCase = true) || issuer.contains("baroda", ignoreCase = true)
        val pct = if (isBob) 0.02 else 0.05
        val floorPaise = if (isBob) 10_000L else 20_000L
        val raw = ceil(totalDuePaise * pct).toLong()
        val roundedUpTo10Rs = ((raw + 999L) / 1000L) * 1000L
        return maxOf(floorPaise, roundedUpTo10Rs).coerceAtMost(totalDuePaise)
    }

    /** Prefers the parsed statement minimum due when valid; otherwise computes the bank formula. */
    fun effectiveMinimumDuePaise(
        totalDuePaise: Long,
        statementMinDuePaise: Long?,
        issuer: String = "",
    ): Long {
        if (totalDuePaise <= 0L) return 0L
        if (statementMinDuePaise != null && statementMinDuePaise in 1L..totalDuePaise) {
            return statementMinDuePaise
        }
        return estimatedMinimumDuePaise(totalDuePaise, issuer)
    }

    /**
     * Evaluates payment status strictly against the card/statement total bill and minimum due:
     * - ₹0 total bill or ₹0 pending -> [BillPaymentStatus.PAID] / [BillPaymentStatus.NO_DUE]
     * - Partially paid with paid amount >= Minimum Amount Due (> 0) -> [BillPaymentStatus.MINIMUM_DUE_PAID]
     * - Partially paid below Minimum Amount Due -> [BillPaymentStatus.PARTIALLY_PAID]
     * - Unpaid -> [BillPaymentStatus.UNPAID]
     */
    fun evaluatePayment(
        totalBillPaise: Long,
        paidPaise: Long,
        statementMinDuePaise: Long?,
        issuer: String = "",
        explicitPendingPaise: Long? = null,
    ): CyclePaymentSummary {
        val cleanTotal = totalBillPaise.coerceAtLeast(0L)
        val cleanPaid = paidPaise.coerceAtLeast(0L)
        val pending = (explicitPendingPaise ?: (cleanTotal - cleanPaid)).coerceAtLeast(0L)
        val effTotal = maxOf(cleanTotal, pending + cleanPaid)
        val minDue = effectiveMinimumDuePaise(effTotal, statementMinDuePaise, issuer)
        val status = when {
            effTotal <= 0L && pending <= 0L -> BillPaymentStatus.NO_DUE
            pending <= 0L -> BillPaymentStatus.PAID
            cleanPaid > 0L && minDue > 0L && cleanPaid >= minDue -> BillPaymentStatus.MINIMUM_DUE_PAID
            cleanPaid > 0L -> BillPaymentStatus.PARTIALLY_PAID
            else -> BillPaymentStatus.UNPAID
        }
        return CyclePaymentSummary(
            totalBillPaise = effTotal,
            paidPaise = cleanPaid,
            pendingPaise = pending,
            minDuePaise = minDue,
            status = status,
        )
    }

    /** Builds the active cycle's payment summary for [card] using its latest statement & payments. */
    fun cyclePaymentSummary(
        card: Card,
        due: DueInfo,
        payments: List<Payment>,
        statements: List<Statement>,
        liveTxns: List<Txn> = emptyList(),
    ): CyclePaymentSummary {
        val cardStatements = statements.filter { it.cardId == card.id }
        val latest = cardStatements
            .filter { it.totalDuePaise != null || it.debitsPaise > 0L || it.creditsPaise > 0L || it.dueEpochDay != null }
            .maxWithOrNull(compareBy<Statement> { it.statementEpochDay }.thenBy { it.id })
            ?: cardStatements.maxWithOrNull(compareBy<Statement> { it.statementEpochDay }.thenBy { it.id })
        val cardPayments = payments.filter { it.cardId == card.id }
        val dueDay = due.dueDate.toEpochDay()
        val manualForDue = cardPayments.filter {
            it.dueEpochDay > 0L && kotlin.math.abs(it.dueEpochDay - dueDay) <= 10L
        }.sumOf { it.amountPaise }
        val latestMatchesDue = latest != null && run {
            val stDue = latest.dueEpochDay ?: (latest.statementEpochDay + card.dueOffsetDays.toLong())
            kotlin.math.abs(stDue - dueDay) <= 10L
        }
        val pending = card.outstandingPaise.coerceAtLeast(0L)
        return if (latest != null && latestMatchesDue) {
            val bd = Repo.computePostStatementBreakdown(latest, cardPayments, liveTxns, emptyList())
            val stmtDue = Repo.effectiveStatementDuePaise(latest, card.limitPaise) ?: (pending + bd.paidPaise)
            val inferredPaid = if (stmtDue > pending) stmtDue - pending else 0L
            val totalPaid = maxOf(bd.paidPaise, manualForDue, inferredPaid)
            evaluatePayment(
                totalBillPaise = stmtDue,
                paidPaise = totalPaid,
                statementMinDuePaise = latest.minDuePaise,
                issuer = card.issuer,
                explicitPendingPaise = pending,
            )
        } else {
            evaluatePayment(
                totalBillPaise = pending + manualForDue,
                paidPaise = manualForDue,
                statementMinDuePaise = null,
                issuer = card.issuer,
                explicitPendingPaise = pending,
            )
        }
    }
}
