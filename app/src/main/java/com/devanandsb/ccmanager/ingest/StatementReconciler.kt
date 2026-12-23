package com.devanandsb.ccmanager.ingest

import kotlin.math.abs

/**
 * Accounting-identity self-reconciler for Indian credit card statements:
 *   OpeningBalance - TotalCredits + TotalDebits == TotalAmountDue   (within ±₹2.00 = ±200 paise)
 *   0 <= MinimumAmountDue <= TotalAmountDue
 *
 * When a primary Total Amount Due or Minimum Amount Due candidate fails reconciliation (or matches a
 * Credit Limit / Available Credit / Cash Limit / Reward Points trap), selects a Page 1 candidate
 * that satisfies the accounting equation so both known and unseen bank layouts parse accurately.
 */
object StatementReconciler {

    private const val TOLERANCE_PAISE = 200L

    data class Context(
        val labeledTotalCandidates: List<Long> = emptyList(),
        val labeledMinCandidates: List<Long> = emptyList(),
        val page1NumericCandidates: List<Long> = emptyList(),
        val limitPaise: Long? = null,
        val availableCreditPaise: Long? = null,
        val cashLimitPaise: Long? = null,
        val availableCashPaise: Long? = null,
        val summaryTotalPaise: Long? = null,
        val equationTotalPaise: Long? = null,
        val explicitNonNumericDue: Boolean = false,
    )

    fun reconcile(parsed: ParsedStatement, ctx: Context): ParsedStatement {
        val debits = parsed.debits
        val credits = parsed.credits
        val opening = parsed.openingPaise
        val limit = ctx.limitPaise ?: parsed.creditLimitPaise
        // Reject OCR-corrupted available credit values that exceed the credit limit (e.g. ₹ glyph read as '8').
        val avail = ctx.availableCreditPaise?.takeIf { limit == null || limit <= 0L || it in 0L..limit }
        val cashLimit = ctx.cashLimitPaise
        val availCash = ctx.availableCashPaise

        // Only compute transaction-based identity when at least one transaction line was actually parsed;
        // otherwise `opening - 0 + 0` equals Opening Balance and would overwrite Total Due with Opening Balance!
        val txnIdentity = if (opening != null && parsed.lines.isNotEmpty()) opening - credits + debits else null
        val zeroOpeningIdentity = if (opening == null && parsed.lines.isNotEmpty()) debits - credits else null
        val limitDiff = if (limit != null && avail != null && limit > 0L && avail in 1 until limit) limit - avail else null
        val summaryConsistentWithTxns = ctx.summaryTotalPaise != null &&
            (txnIdentity == null || abs(ctx.summaryTotalPaise - txnIdentity) <= TOLERANCE_PAISE)

        fun confirmsValue(amt: Long): Boolean {
            if (txnIdentity != null && abs(amt - txnIdentity) <= TOLERANCE_PAISE) return true
            if (summaryConsistentWithTxns && abs(amt - ctx.summaryTotalPaise) <= TOLERANCE_PAISE) return true
            if (ctx.equationTotalPaise != null && abs(amt - ctx.equationTotalPaise) <= TOLERANCE_PAISE) return true
            return false
        }

        fun isBlacklistedLimit(amt: Long): Boolean {
            if (confirmsValue(amt)) return false
            if (limit != null && limit > 0L && amt == limit && (debits < limit || (txnIdentity != null && txnIdentity < limit - TOLERANCE_PAISE))) {
                return true
            }
            if (cashLimit != null && cashLimit > 0L && amt == cashLimit) return true
            if (availCash != null && availCash > 0L && amt == availCash) return true
            if (avail != null && limit != null && avail in 1 until limit && amt == avail && amt != limitDiff && debits < amt) {
                return true
            }
            return false
        }

        val allTotalCandidates = (
            listOfNotNull(parsed.totalDuePaise) +
                ctx.labeledTotalCandidates +
                listOfNotNull(ctx.summaryTotalPaise, ctx.equationTotalPaise) +
                ctx.page1NumericCandidates
            ).distinct()

        val validLabeled = (listOfNotNull(parsed.totalDuePaise) + ctx.labeledTotalCandidates)
            .distinct()
            .filterNot(::isBlacklistedLimit)

        val resolvedTotal: Long? = when {
            // 1. Primary parsed total satisfies the accounting identity and isn't a blacklisted limit
            parsed.totalDuePaise != null &&
                txnIdentity != null &&
                abs(parsed.totalDuePaise - txnIdentity) <= TOLERANCE_PAISE &&
                !isBlacklistedLimit(parsed.totalDuePaise) -> parsed.totalDuePaise

            // 1b. Preserve explicit Total Amount Due = 0.00 when the card is in net credit (overpayment)
            // so e.g. SBI's "**Total Amount Due = 0.00" isn't replaced by "Total Outstanding = 10,079.00 CR".
            parsed.totalDuePaise == 0L && txnIdentity != null && txnIdentity < 0L -> 0L

            // 2. Any labeled candidate satisfies the accounting identity
            txnIdentity != null && validLabeled.any { abs(it - txnIdentity) <= TOLERANCE_PAISE } ->
                validLabeled.filter { abs(it - txnIdentity) <= TOLERANCE_PAISE }
                    .minBy { abs(it - txnIdentity) }

            // 3. Any Page 1 numeric candidate satisfies the accounting identity (heals unseen layouts)
            txnIdentity != null && allTotalCandidates.any { !isBlacklistedLimit(it) && abs(it - txnIdentity) <= TOLERANCE_PAISE } ->
                allTotalCandidates.filter { !isBlacklistedLimit(it) && abs(it - txnIdentity) <= TOLERANCE_PAISE }
                    .minBy { abs(it - txnIdentity) }

            // 4. Summary/Equation total confirms a candidate (only when not contradicted by transaction identity)
            summaryConsistentWithTxns &&
                !isBlacklistedLimit(ctx.summaryTotalPaise) &&
                validLabeled.any { abs(it - ctx.summaryTotalPaise) <= TOLERANCE_PAISE } ->
                validLabeled.first { abs(it - ctx.summaryTotalPaise) <= TOLERANCE_PAISE }

            ctx.equationTotalPaise != null && !isBlacklistedLimit(ctx.equationTotalPaise) &&
                validLabeled.any { abs(it - ctx.equationTotalPaise) <= TOLERANCE_PAISE } ->
                validLabeled.first { abs(it - ctx.equationTotalPaise) <= TOLERANCE_PAISE }

            // 5. Available credit complement check (Credit Limit - Available Credit)
            // Only heal missing/blacklisted totals — never let `limit - avail` (which equals Total Outstanding
            // on SBI/Kotak/IndusInd cards with unbilled EMIs) override an explicit Total Amount Due label!
            limitDiff != null &&
                (parsed.totalDuePaise == null || isBlacklistedLimit(parsed.totalDuePaise)) &&
                validLabeled.any { abs(it - limitDiff) <= TOLERANCE_PAISE } ->
                validLabeled.first { abs(it - limitDiff) <= TOLERANCE_PAISE }

            // 6. Zero-opening identity fallback (only when debits >= credits, lines aren't clearly incomplete,
            // and the statement did not explicitly declare Total Amount Due as NIL / N/A).
            !ctx.explicitNonNumericDue &&
                zeroOpeningIdentity != null &&
                zeroOpeningIdentity >= 0L &&
                parsed.lines.size >= 1 &&
                (parsed.totalDuePaise == null || isBlacklistedLimit(parsed.totalDuePaise)) &&
                allTotalCandidates.any { !isBlacklistedLimit(it) && abs(it - zeroOpeningIdentity) <= TOLERANCE_PAISE } ->
                allTotalCandidates.filter { !isBlacklistedLimit(it) && abs(it - zeroOpeningIdentity) <= TOLERANCE_PAISE }
                    .minBy { abs(it - zeroOpeningIdentity) }

            !ctx.explicitNonNumericDue &&
                zeroOpeningIdentity != null &&
                zeroOpeningIdentity >= 0L &&
                validLabeled.size > 1 &&
                (parsed.totalDuePaise == null || !confirmsValue(parsed.totalDuePaise)) &&
                validLabeled.any { abs(it - zeroOpeningIdentity) <= TOLERANCE_PAISE } ->
                validLabeled.filter { abs(it - zeroOpeningIdentity) <= TOLERANCE_PAISE }
                    .minBy { abs(it - zeroOpeningIdentity) }

            // 7. Fallback to primary if not blacklisted, or first non-blacklisted labeled candidate
            parsed.totalDuePaise != null && !isBlacklistedLimit(parsed.totalDuePaise) -> parsed.totalDuePaise
            validLabeled.isNotEmpty() -> validLabeled.first()
            ctx.summaryTotalPaise != null && !isBlacklistedLimit(ctx.summaryTotalPaise) -> ctx.summaryTotalPaise
            ctx.equationTotalPaise != null && !isBlacklistedLimit(ctx.equationTotalPaise) -> ctx.equationTotalPaise
            else -> parsed.totalDuePaise
        }

        // Enforce 0 <= MinimumAmountDue <= TotalAmountDue (and exclude limit / available credit values)
        val rawMinCandidates = (listOfNotNull(parsed.minDuePaise) + ctx.labeledMinCandidates)
            .distinct()
            .filter { it >= 0L }
            .filterNot { minVal ->
                isBlacklistedLimit(minVal) ||
                    (avail != null && avail != resolvedTotal && minVal == avail)
            }

        val resolvedMin: Long? = when {
            resolvedTotal == null -> rawMinCandidates.firstOrNull()
            resolvedTotal < 0L -> if (0L in rawMinCandidates) 0L else null
            resolvedTotal == 0L -> {
                if (0L in rawMinCandidates) 0L
                else if (rawMinCandidates.size == 1 && opening == null) rawMinCandidates.first()
                else 0L
            }
            else -> {
                val bounded = rawMinCandidates.filter { it in 0L..resolvedTotal }
                val strictlyLess = bounded.filter { it < resolvedTotal }
                // When Total Due is substantial (> ₹200), avoid accidentally picking Total Due as Min Due if a valid smaller Min Due exists.
                val chosen = if (resolvedTotal > 20_000L && strictlyLess.isNotEmpty()) {
                    strictlyLess.first()
                } else {
                    bounded.firstOrNull()
                }
                chosen
                    ?: if (rawMinCandidates.isEmpty()) {
                        ctx.page1NumericCandidates
                            .filter { it in 1L until resolvedTotal && !isBlacklistedLimit(it) && it != opening }
                            .firstOrNull { minCand ->
                                val pct = minCand * 100.0 / resolvedTotal.toDouble()
                                // Standard Indian issuers: ~5% (HDFC/ICICI/SBI/Axis/Kotak/IDFC) or ~2% (BOBCARD), or ₹100/₹200 floor.
                                pct in 4.0..6.0 || pct in 1.8..2.2 || minCand == 10_000L || minCand == 20_000L
                            }
                    } else null
            }
        }

        val finalLimit = parsed.creditLimitPaise ?: limit
        val mathVerifiedTotal = resolvedTotal != null && (
            (txnIdentity != null && abs(resolvedTotal - txnIdentity) <= TOLERANCE_PAISE) ||
                (limitDiff != null && abs(resolvedTotal - limitDiff) <= TOLERANCE_PAISE) ||
                (resolvedTotal == 0L && txnIdentity != null && txnIdentity < 0L) ||
                (ctx.summaryTotalPaise != null && abs(resolvedTotal - ctx.summaryTotalPaise) <= TOLERANCE_PAISE &&
                    ctx.equationTotalPaise != null && abs(resolvedTotal - ctx.equationTotalPaise) <= TOLERANCE_PAISE)
            )
        val totalConf = when {
            resolvedTotal == null -> FieldConfidence.NONE
            mathVerifiedTotal -> FieldConfidence.VERIFIED
            validLabeled.isNotEmpty() && validLabeled.first() == resolvedTotal && !isBlacklistedLimit(resolvedTotal) -> FieldConfidence.HIGH
            else -> FieldConfidence.CHECK
        }
        val minConf = when {
            resolvedMin == null -> FieldConfidence.NONE
            resolvedTotal != null && resolvedMin in 0L..maxOf(0L, resolvedTotal) && resolvedMin in rawMinCandidates ->
                if (totalConf == FieldConfidence.VERIFIED) FieldConfidence.VERIFIED else FieldConfidence.HIGH
            resolvedMin in rawMinCandidates -> FieldConfidence.HIGH
            else -> FieldConfidence.CHECK
        }
        val limitConf = when {
            finalLimit == null -> FieldConfidence.NONE
            avail != null && resolvedTotal != null && resolvedTotal >= 0L && abs(finalLimit - (avail + resolvedTotal)) <= 500L -> FieldConfidence.VERIFIED
            finalLimit > 0L && (resolvedTotal == null || finalLimit >= resolvedTotal) -> FieldConfidence.HIGH
            else -> FieldConfidence.CHECK
        }
        val openConf = when {
            parsed.openingPaise == null -> FieldConfidence.NONE
            resolvedTotal != null && txnIdentity != null && abs(resolvedTotal - txnIdentity) <= TOLERANCE_PAISE -> FieldConfidence.VERIFIED
            else -> FieldConfidence.HIGH
        }
        val dueConf = when {
            parsed.dueDate == null -> FieldConfidence.NONE
            parsed.statementDate != null && !parsed.dueDate.isBefore(parsed.statementDate) && parsed.dueDate <= parsed.statementDate.plusDays(60) -> FieldConfidence.HIGH
            else -> FieldConfidence.CHECK
        }

        return parsed.copy(
            totalDuePaise = resolvedTotal,
            minDuePaise = resolvedMin,
            creditLimitPaise = finalLimit,
            confidence = SummaryConfidence(
                totalDue = totalConf,
                minDue = minConf,
                creditLimit = limitConf,
                opening = openConf,
                dueDate = dueConf,
            ),
        )
    }
}
