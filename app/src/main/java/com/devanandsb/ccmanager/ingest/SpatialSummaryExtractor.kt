package com.devanandsb.ccmanager.ingest

import com.devanandsb.ccmanager.statementparser.domain.model.ColorSemantics
import com.devanandsb.ccmanager.statementparser.domain.model.CvTableGrid
import com.devanandsb.ccmanager.statementparser.domain.model.RegionBox
import java.time.LocalDate
import kotlin.math.abs

/** A single positioned text cell/chunk extracted from a PDF page (coordinates in PDF points, top-left origin). */
data class TextSpan(
    val page: Int,
    val x: Float,
    val endX: Float,
    val y: Float,
    val text: String,
    val boxId: Int? = null,
    val height: Float = 0f,
    val textColorRgb: Int? = null,
    val bgColorRgb: Int? = null,
    val isBold: Boolean = false,
    val fontSizePt: Float = 0f,
)

/** All positioned text spans and CV/vector layout regions for a single PDF page. */
data class PageLayout(
    val page: Int,
    val width: Float,
    val height: Float,
    val spans: List<TextSpan>,
    val boxes: List<RegionBox> = emptyList(),
    val tables: List<CvTableGrid> = emptyList(),
    val hasEmbeddedImages: Boolean = false,
)

/** Raw positioned glyph used by both Android PdfBox and JVM PdfBox to build clean [TextSpan] cells. */
data class GlyphBox(
    val x: Float,
    val endX: Float,
    val y: Float,
    val spaceWidth: Float,
    val text: String,
    val height: Float = 0f,
    val textColorRgb: Int? = null,
    val isBold: Boolean = false,
    val fontSizePt: Float = 0f,
)

object PageLayoutBuilder {
    private val DECIMAL_TAIL_ONLY_RX = Regex("^\\.\\d{1,2}$")
    private val INT_AMOUNT_TAIL_RX = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*$", RegexOption.IGNORE_CASE)

    fun buildSpans(pageNo: Int, glyphs: List<GlyphBox>): List<TextSpan> {
        if (glyphs.isEmpty()) return emptyList()
        val sorted = glyphs.sortedWith(compareBy<GlyphBox> { it.y }.thenBy { it.x })
        val rows = mutableListOf<MutableList<GlyphBox>>()
        for (g in sorted) {
            val lastRow = rows.lastOrNull()
            if (lastRow != null && abs(lastRow[0].y - g.y) <= 2.0f) {
                lastRow.add(g)
            } else {
                rows.add(mutableListOf(g))
            }
        }
        val spans = mutableListOf<TextSpan>()
        for (row in rows) {
            row.sortBy { it.x }
            // Collapse faux-bold duplicate glyphs drawn at nearly identical (x, y)
            val deduped = mutableListOf<GlyphBox>()
            for (g in row) {
                val isDup = deduped.asReversed().take(4).any { prev ->
                    g.text == prev.text && abs(g.x - prev.x) <= 2.2f && abs(g.y - prev.y) <= 1.2f
                }
                if (isDup) continue
                deduped.add(g)
            }
            if (deduped.isEmpty()) continue
            val rowY = deduped.map { it.y }.average().toFloat()
            val segments = mutableListOf<MutableList<GlyphBox>>()
            for (g in deduped) {
                val prevSeg = segments.lastOrNull()
                if (prevSeg == null) {
                    segments.add(mutableListOf(g))
                } else {
                    val prev = prevSeg.last()
                    val gap = g.x - prev.endX
                    val gapLimit = maxOf(prev.spaceWidth * 1.25f, 4.8f)
                    if (gap <= gapLimit) {
                        prevSeg.add(g)
                    } else {
                        segments.add(mutableListOf(g))
                    }
                }
            }
            val rowSpans = mutableListOf<TextSpan>()
            for (seg in segments) {
                val startX = seg.minOf { it.x }
                val endX = seg.maxOf { it.endX }
                val tb = StringBuilder()
                var prevEnd = seg.first().x
                var segColor: Int? = null
                var segBold = false
                var segFontSize = 0f
                for ((idx, g) in seg.withIndex()) {
                    if (idx > 0) {
                        val gap = g.x - prevEnd
                        val spaceThreshold = maxOf(g.spaceWidth * 0.42f, 1.4f)
                        if (gap > spaceThreshold && !tb.endsWith(' ') && !g.text.startsWith(' ')) {
                            tb.append(' ')
                        }
                    }
                    tb.append(g.text)
                    segColor = ColorSemantics.mergeAmountTextColor(segColor, g.textColorRgb)
                    if (g.isBold) segBold = true
                    if (g.fontSizePt > segFontSize) segFontSize = g.fontSizePt
                    prevEnd = g.endX
                }
                val clean = Text.collapseFauxBold(
                    tb.toString().replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim(),
                )
                val segHeight = seg.map { it.height }.filter { it > 0f }.maxOrNull() ?: segFontSize
                if (clean.isNotEmpty()) {
                    rowSpans += TextSpan(
                        page = pageNo,
                        x = startX,
                        endX = endX,
                        y = rowY,
                        text = clean,
                        height = segHeight,
                        textColorRgb = segColor,
                        isBold = segBold,
                        fontSizePt = segFontSize,
                    )
                }
            }
            spans += mergeAtomicAmountSpans(rowSpans)
        }
        return mergeSubscriptDecimalSpans(spans)
    }

    /**
     * Merges lowered smaller-font decimal tails (e.g. fintech hero amounts like `₹4,952` at 18pt
     * followed immediately by `.00` at 12pt shifted 3..8pt lower in baseline Y).
     */
    internal fun mergeSubscriptDecimalSpans(spans: List<TextSpan>): List<TextSpan> {
        if (spans.size < 2) return spans
        val consumed = BooleanArray(spans.size)
        val out = ArrayList<TextSpan>(spans.size)
        for (i in spans.indices) {
            if (consumed[i]) continue
            var cur = spans[i]
            val ct = cur.text.trim()
            if (INT_AMOUNT_TAIL_RX.matches(ct)) {
                for (j in (i + 1) until spans.size) {
                    if (consumed[j]) continue
                    val cand = spans[j]
                    val dy = cand.y - cur.y
                    if (dy > 9f) break
                    if (dy < 1.5f) continue
                    val nt = cand.text.trim()
                    val gap = cand.x - cur.endX
                    val smallerFont = cur.fontSizePt <= 0f || cand.fontSizePt <= 0f || cand.fontSizePt <= cur.fontSizePt * 0.92f
                    if (DECIMAL_TAIL_ONLY_RX.matches(nt) && gap in -3f..8f && smallerFont) {
                        cur = cur.copy(
                            endX = maxOf(cur.endX, cand.endX),
                            text = "$ct$nt",
                            textColorRgb = ColorSemantics.mergeAmountTextColor(cur.textColorRgb, cand.textColorRgb),
                        )
                        consumed[j] = true
                        break
                    }
                }
            }
            out += cur
        }
        return out
    }

    /**
     * Reassembles currency prefixes (`₹`, `Rs.`, `INR`, `` ` ``, `-`), split decimal fragments (`.00`),
     * and trailing `CR`/`DR`/`C`/`D` flags that PDF kerning/alignment split into separate sibling spans.
     * Prevents e.g. `12,345.00` + `CR` from losing its credit sign and becoming `+12,345.00`.
     * Preserves semantic credit-green text color when e.g. `₹` is green and the digits are black (slice).
     */
    fun mergeAtomicAmountSpans(rowSpans: List<TextSpan>): List<TextSpan> {
        if (rowSpans.size < 2) return rowSpans
        val curPrefixRx = Regex("^(?:[+\\-−–]|₹|Rs\\.?|INR|USD|EUR|GBP|\\$|€|£|`|\uFFFD)$", RegexOption.IGNORE_CASE)
        val numericStartRx = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?$", RegexOption.IGNORE_CASE)
        val decimalTailRx = Regex("^\\.\\d{1,2}$")
        val pureIntRx = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*$", RegexOption.IGNORE_CASE)
        val crDrSuffixRx = Regex("^\\(?\\s*(?:Cr|Dr)\\.?\\s*\\)?$", RegexOption.IGNORE_CASE)
        val singleFlagRx = Regex("^[CD]$")
        val hasCurPrefixRx = Regex("^(?:[₹$`€£]|Rs\\.?|INR)", RegexOption.IGNORE_CASE)

        val out = ArrayList<TextSpan>(rowSpans.size)
        var i = 0
        while (i < rowSpans.size) {
            var cur = rowSpans[i]
            while (i + 1 < rowSpans.size) {
                val next = rowSpans[i + 1]
                // Never merge across distinct enclosing boxes
                if (cur.boxId != null && next.boxId != null && cur.boxId != next.boxId) break
                val gap = next.x - cur.endX
                val ct = cur.text.trim()
                val nt = next.text.trim()
                val mergeCurrency = curPrefixRx.matches(ct) && numericStartRx.matches(nt) && gap in -3f..22f
                val mergeDecimal = pureIntRx.matches(ct) && decimalTailRx.matches(nt) && gap in -3f..8f
                val mergeCrDr = numericStartRx.matches(ct) && crDrSuffixRx.matches(nt) && gap in -3f..28f
                val mergeSingleFlag = numericStartRx.matches(ct) &&
                    (ct.contains('.') || hasCurPrefixRx.containsMatchIn(ct)) &&
                    singleFlagRx.matches(nt) && gap in -3f..22f
                if (mergeCurrency || mergeDecimal || mergeCrDr || mergeSingleFlag) {
                    val sep = if (mergeDecimal || (ct.length == 1 && ct in setOf("₹", "`", "$", "€", "£", "-", "+", "−", "–"))) "" else " "
                    cur = cur.copy(
                        endX = maxOf(cur.endX, next.endX),
                        text = "$ct$sep$nt",
                        boxId = cur.boxId ?: next.boxId,
                        height = maxOf(cur.height, next.height),
                        textColorRgb = ColorSemantics.mergeAmountTextColor(cur.textColorRgb, next.textColorRgb),
                        bgColorRgb = cur.bgColorRgb ?: next.bgColorRgb,
                        isBold = cur.isBold || next.isBold,
                        fontSizePt = maxOf(cur.fontSizePt, next.fontSizePt),
                    )
                    i++
                } else {
                    break
                }
            }
            out += cur
            i++
        }
        return out
    }
}

data class SpatialSummary(
    val statementDate: LocalDate? = null,
    val periodStart: LocalDate? = null,
    val periodEnd: LocalDate? = null,
    val dueDate: LocalDate? = null,
    val totalDuePaise: Long? = null,
    val labeledTotalCandidates: List<Long> = emptyList(),
    val minDuePaise: Long? = null,
    val labeledMinCandidates: List<Long> = emptyList(),
    val openingPaise: Long? = null,
    val purchasesPaise: Long? = null,
    val cashAdvancesPaise: Long? = null,
    val chargesPaise: Long? = null,
    val paymentsPaise: Long? = null,
    val creditLimitPaise: Long? = null,
    val creditLimitCandidatesPaise: List<Long> = emptyList(),
    val availableCreditPaise: Long? = null,
    val cashLimitPaise: Long? = null,
    val availableCashPaise: Long? = null,
    val page1NumericCandidates: List<Long> = emptyList(),
    val pointsEarned: Long? = null,
    val pointsBalance: Long? = null,
    val excludedRewardsOpeningValues: Set<Long> = emptySet(),
    val explicitNonNumericDue: Boolean = false,
)

/**
 * 2D spatial-cone and bounded same-row summary extractor.
 * Isolates summary labels (Total Amount Due, Minimum Amount Due, Payment Due Date, Statement Date,
 * Opening Balance, Credit Limit) strictly to their vertical column X-cone or bounded same-row slot,
 * preventing neighboring summary boxes (e.g. ICICI Credit Summary, Yes Bank Cash Limit, AU illustrations)
 * from bleeding into statement due figures.
 */
object SpatialSummaryExtractor {

    private val BLACKLIST_LABELS = (
        GlobalStatementOntology.TRAP_EXCLUSION_LABELS + listOf(
            "credit limit", "available credit", "cash limit", "available cash",
            "reward points", "points earned", "bonus points", "points redeemed", "points expired",
            "closing reward points", "total reward points", "overlimit", "spend limit",
            "sanctioned credit limit", "sanctioned limit", "maximum credit limit", "card limit",
        )
        ).distinct()

    private val ILLUSTRATION_MARKERS = GlobalStatementOntology.ILLUSTRATION_MARKERS

    private val NOISE_TOKENS = setOf(
        "=", "+", "-", "_", ":", "(in ₹)", "(in rs.)", "(in `)", "(including cash)",
        "amount in rs.", "amount in inr", "reversals)", "& other charges :",
        "rs", "rs.", "inr", "₹", "`", "$", "€", "£",
    )

    private val PROSE_MARKERS = listOf(
        "will be charged", "making only minimum", "making only the minimum", "to avoid late",
        "interest will be", "for example", "illustrative", "assuming", "stretching over",
        "late payment warning", "minimum payment warning", "late fee of up to",
        "if we do not receive", "you may have to pay", "you will pay more",
    )

    private val CALENDAR_NUM_RX = Regex("^\\d{1,2}$")

    private fun isCalendarRow(row: List<TextSpan>): Boolean =
        row.count { s ->
            val t = s.text.trim()
            CALENDAR_NUM_RX.matches(t) && t.toIntOrNull()?.let { it in 1..31 } == true
        } >= 4

    fun extract(
        pages: List<PageLayout>,
        totalLabels: List<String>,
        minLabels: List<String>,
        dueLabels: List<String>,
        stmtDateLabels: List<String>,
        openingLabels: List<String>,
        received: LocalDate? = null,
        preferredAliases: Map<String, String> = emptyMap(),
    ): SpatialSummary {
        if (pages.isEmpty()) return SpatialSummary()

        val illusPoint = findIllustrationStart(pages)
        fun isBeforeIllustration(s: TextSpan): Boolean =
            illusPoint == null || s.page < illusPoint.first || (s.page == illusPoint.first && s.y < illusPoint.second - 1f)

        val p1 = pages.firstOrNull { it.page == 1 } ?: pages.first()
        val p1Spans = p1.spans.filter(::isBeforeIllustration)
        val p1Rows = fuseWrappedHeaderRows(groupRows(p1Spans))

        // All non-blacklisted numeric amounts on Page 1 (for StatementReconciler fallback on unseen layouts)
        val p1NumericCandidates = extractPage1NumericCandidates(p1Spans, p1Rows)

        // Detect document-level numeric date order (MM/DD vs DD/MM) from unambiguous dates on Page 1+
        val preferMonthFirst = Text.detectMonthFirstOrder(
            pages.joinToString(" ") { pg -> pg.spans.joinToString(" ") { it.text } },
        ) ?: false

        // Extract Period first so yearless period dates & closing date ranges can anchor Page 1
        val periodLabels = GlobalStatementOntology.PERIOD_LABELS
        val periodHit = extractDatePair(p1Spans, p1Rows, periodLabels, received?.year, preferMonthFirst)
        val periodStart = periodHit?.first
        val periodEnd = periodHit?.second

        // Exclude "opening/closing date" from single-date stmt lookup because it's a range whose closing date is periodEnd
        val singleStmtLabels = stmtDateLabels.filterNot { it.startsWith("opening/closing") || it.startsWith("opening / closing") }
        val explicitStmtDates = extractFieldDates(p1Spans, p1Rows, singleStmtLabels, null, preferMonthFirst)
        val explicitYearHint = explicitStmtDates.firstOrNull()?.year ?: periodEnd?.year ?: received?.year
        val fallbackStmtDates = if (explicitStmtDates.isEmpty()) extractFieldDates(p1Spans, p1Rows, singleStmtLabels, explicitYearHint, preferMonthFirst) else emptyList()
        val allStmtDates = (explicitStmtDates + fallbackStmtDates + listOfNotNull(periodEnd)).distinct()
        val resolvedStmtDate = explicitStmtDates.firstOrNull()
            ?: periodEnd
            ?: allStmtDates.firstOrNull()

        val dueYear = (resolvedStmtDate ?: periodEnd ?: received ?: LocalDate.now()).year
        val explicitDueDates = extractFieldDates(p1Spans, p1Rows, dueLabels, null, preferMonthFirst)
        val dueDates = if (explicitDueDates.isNotEmpty()) explicitDueDates else {
            val base = extractFieldDates(p1Spans, p1Rows, dueLabels, dueYear, preferMonthFirst)
            if (resolvedStmtDate != null && resolvedStmtDate.monthValue >= 11) {
                base.map { if (it.isBefore(resolvedStmtDate)) it.plusYears(1) else it }
            } else base
        }

        // Limits across Page 1 and non-illustration Limit Summary pages (e.g. Slice Page 10, IndusInd Page 2)
        val nonIllusSpans = pages.flatMap { it.spans }.filter(::isBeforeIllustration)
        val nonIllusByPage = nonIllusSpans.groupBy { it.page }.values.map { fuseWrappedHeaderRows(groupRows(it)) }
        val limitLabels = GlobalStatementOntology.CREDIT_LIMIT_LABELS
        val availCreditLabels = GlobalStatementOntology.AVAILABLE_CREDIT_LABELS
        val cashLimitLabels = GlobalStatementOntology.CASH_LIMIT_LABELS
        val availCashLabels = listOf("available cash (including cash)", "available cash limit", "available cash", "available for cash")

        // Offline zero-hallucination ML Span-Role Classifier predictions (if model asset is loaded)
        val modelPredsP1 = if (SpanRoleModel.isLoaded) SpanRoleModel.scorePage(p1, p1Rows, minConfidence = 0.62f) else emptyList()
        val modelPredsOther = if (SpanRoleModel.isLoaded) {
            pages.filter { it.page != p1.page }.flatMap { pg ->
                val pgSpans = pg.spans.filter(::isBeforeIllustration)
                val pgRows = fuseWrappedHeaderRows(groupRows(pgSpans))
                SpanRoleModel.scorePage(pg, pgRows, minConfidence = 0.72f)
            }
        } else emptyList()
        val allModelPreds = modelPredsP1 + modelPredsOther

        fun modelMatches(role: Int, onlyP1: Boolean = false): List<LabeledMatch<Long>> =
            (if (onlyP1) modelPredsP1 else allModelPreds)
                .filter { it.role == role }
                .map { pred ->
                    LabeledMatch(
                        value = pred.valuePaise,
                        matchedLabel = pred.labelMatched.lowercase(),
                        rawLow = pred.labelMatched.lowercase(),
                        fromTable = false,
                        sameBox = pred.span.boxId != null,
                        page = pred.span.page,
                        fromModel = true,
                        modelConfidence = pred.confidence,
                    )
                }

        // 2D Table-Driven Summary Extraction (color-agnostic: matches cells by table row/column geometry)
        val p1Tables = p1.tables
        val tableSummary = extractFromSummaryTables(
            spans = p1Spans,
            tables = p1Tables,
            totalLabels = totalLabels,
            minLabels = minLabels,
            dueLabels = dueLabels,
            stmtDateLabels = stmtDateLabels,
            openingLabels = openingLabels,
            limitLabels = limitLabels,
            fallbackYear = explicitYearHint,
        )
        // Also scan Limit Summary tables on secondary non-illustration pages (e.g. Slice Page 10, IndusInd Page 2)
        val extraTableLimits = pages
            .filter { it.page != p1.page && it.tables.isNotEmpty() }
            .flatMap { pg ->
                val pgSpans = pg.spans.filter(::isBeforeIllustration)
                extractFromSummaryTables(
                    spans = pgSpans,
                    tables = pg.tables,
                    totalLabels = emptyList(),
                    minLabels = emptyList(),
                    dueLabels = emptyList(),
                    stmtDateLabels = emptyList(),
                    openingLabels = emptyList(),
                    limitLabels = limitLabels,
                    fallbackYear = explicitYearHint,
                ).limitMatches
            }

        val spatialLimitMatches = nonIllusByPage.flatMap { rows ->
            val pg = rows.firstOrNull()?.firstOrNull()?.page ?: 1
            extractLabeledAmounts(rows.flatten(), rows, limitLabels, allowLimitLabels = true, rejectCreditLimitTraps = true)
                .filter { it.value >= 100_000L }
                .map { it.copy(page = pg) }
        }
        val modelLimitMatches = modelMatches(SpanRoleModel.ROLE_CREDIT_LIMIT)
            .filter { it.value >= 100_000L }
        val allLimitMatches = (tableSummary.limitMatches + extraTableLimits + spatialLimitMatches + modelLimitMatches)
            .filter { it.value >= 100_000L }
        val creditLimitCandidates = allLimitMatches
            .sortedByDescending { limitMatchScore(it) }
            .map { it.value }
            .distinct()
        val availCredit = extractFieldAmounts(p1Spans, p1Rows, availCreditLabels, allowLimitLabels = true).firstOrNull()
            ?: modelMatches(SpanRoleModel.ROLE_AVAILABLE_CREDIT, onlyP1 = true)
                .maxByOrNull { it.modelConfidence }?.value
        val cashLimit = extractFieldAmounts(p1Spans, p1Rows, cashLimitLabels, allowLimitLabels = true).firstOrNull()
            ?: modelMatches(SpanRoleModel.ROLE_CASH_LIMIT, onlyP1 = true)
                .maxByOrNull { it.modelConfidence }?.value
        val availCash = extractFieldAmounts(p1Spans, p1Rows, availCashLabels, allowLimitLabels = true).firstOrNull()

        // Equation / summary breakdown row on Page 1 (e.g. Axis, ICICI, Amex horizontal equation strip)
        val eq = extractFormulaRow(p1Rows)
        // Amex payment prose fallback ("We would appreciate receiving your payment of Rs. <MAD> by <DD/MM/YYYY>")
        val amexProse = extractPaymentProse(nonIllusSpans, explicitYearHint)

        val rewardsHeaderYs = mutableListOf<Float>()
        for (rIdx in p1Rows.indices) {
            val low = p1Rows[rIdx].joinToString(" ") { it.text }.lowercase()
            if (low.contains("rewards summary") || low.contains("reward summary") || low.contains("points summary")) {
                rewardsHeaderYs += p1Rows[rIdx].first().y
            } else {
                // Detect 2-line wrapped "REWARDS" / "SUMMARY" headings (even with interleaved shadow/column rows)
                val r1 = p1Rows[rIdx]
                val rw = r1.firstOrNull { s ->
                    val t = s.text.trim().lowercase()
                    t == "rewards" || t == "reward" || t == "points"
                }
                if (rw != null) {
                    val rwCenter = (rw.x + rw.endX) / 2f
                    val matched = (1..4).any { off ->
                        val r2 = p1Rows.getOrNull(rIdx + off) ?: return@any false
                        val dy = r2.first().y - r1.first().y
                        dy in 1f..28f && r2.any { s ->
                            s.text.trim().lowercase() == "summary" &&
                                abs(((s.x + s.endX) / 2f) - rwCenter) <= 45f
                        }
                    }
                    if (matched) rewardsHeaderYs += r1.first().y
                }
            }
        }

        fun isInsideRewardsSummary(y: Float): Boolean =
            rewardsHeaderYs.any { hy -> y in (hy - 12f)..(hy + 90f) }

        val nonRewardsOpeningMatches = extractLabeledAmounts(p1Spans, p1Rows, openingLabels)
            .filterNot { m ->
                val low = m.rawLow
                low.contains("reward") || low.contains("points")
            }
        val rejectedRewardsOpeningValues = mutableSetOf<Long>()
        val spatialOpeningCands = nonRewardsOpeningMatches
            .filterNot { m ->
                // Reject opening balance values sitting inside a REWARDS SUMMARY heading block
                val matchesValue: (TextSpan) -> Boolean = { s ->
                    val amts = Text.signedHeaderAmounts(s.text)
                    val matchedAmt = amts.any { Text.paise(it)?.let { p -> abs(p) == abs(m.value) } == true }
                    val matchedBare = smallWholeAmount(s.text)?.let { Text.paise(it)?.let { p -> abs(p) == abs(m.value) } == true } ?: false
                    matchedAmt || matchedBare
                }
                val hasInside = p1Spans.any { s -> isInsideRewardsSummary(s.y) && matchesValue(s) }
                val hasOutside = p1Spans.any { s -> !isInsideRewardsSummary(s.y) && matchesValue(s) }
                val reject = hasInside && !hasOutside
                if (reject) rejectedRewardsOpeningValues += m.value
                reject
            }
            .sortedByDescending { m ->
                // Prefer user-hinted alias, then currency-prefixed/decimal opening balances over bare integers
                val hint = preferredAliases["opening"]?.lowercase()
                val hintBoost = if (hint != null && m.rawLow.contains(hint)) 50 else 0
                val hasRichSpan = p1Spans.any { s ->
                    !isInsideRewardsSummary(s.y) &&
                        Text.signedHeaderAmounts(s.text).any { Text.paise(it) == m.value } &&
                        (s.text.contains('.') || s.text.any { it in setOf('₹', '$', '€', '£', '`', 'r', 'R') })
                }
                hintBoost + (if (hasRichSpan) 1 else 0)
            }
            .map { it.value }

        val modelOpeningCands = modelMatches(SpanRoleModel.ROLE_OPENING_BALANCE, onlyP1 = true)
            .filterNot { m ->
                val spanY = p1Spans.firstOrNull { s ->
                    Text.signedHeaderAmounts(s.text).any { Text.paise(it) == m.value }
                }?.y
                spanY != null && isInsideRewardsSummary(spanY)
            }
            .sortedByDescending { it.modelConfidence }
            .map { it.value }

        val openingCands = (
            tableSummary.openings +
                listOfNotNull(eq?.openingPaise) +
                spatialOpeningCands +
                modelOpeningCands
            ).distinct()
        val purchasesCands = extractFieldAmounts(
            p1Spans, p1Rows,
            listOf(
                "purchases / other charges", "purchases & other charges", "purchases / charges",
                "purchases/ charges", "purchases/charges", "purchases & charges", "purchases / debits",
                "current purchases / cash advance", "current purchases", "new debits", "new charges",
                "total spends", "spends", "purchases",
            ),
        )
        val cashAdvCands = extractFieldAmounts(p1Spans, p1Rows, listOf("cash advances", "cash advance"))
        val chargesCands = extractFieldAmounts(
            p1Spans, p1Rows,
            listOf("other debits & charges", "other debit&charges", "finance charges", "fee & charges", "fees & charges", "interest", "surcharge"),
        )
        val paymentsCands = extractFieldAmounts(
            p1Spans, p1Rows,
            listOf(
                "payments / credits", "payments/ credits", "payments/credits", "payments & credits",
                "payment & credits received", "payments & refunds", "refunds & repayments",
                "new credits", "payments", "repayments",
            ),
        )

        val tadHint = preferredAliases["tad"]?.lowercase()
        val madHint = preferredAliases["mad"]?.lowercase()
        val limitHint = preferredAliases["limit"]?.lowercase()

        val hasExplicitNonNumericDueSpan = p1Spans.any { s ->
            val low = GlobalStatementOntology.normalizeLabel(s.text)
            val matched = totalLabels.sortedByDescending { it.length }.firstOrNull { low.contains(it) } ?: return@any false
            val rest = stripFollowingLabel(GlobalStatementOntology.sliceAfterLabel(s.text, matched))
            GlobalStatementOntology.isExplicitNonNumericAmountLiteral(rest)
        }
        val nonModelTotalMatches = tableSummary.totalMatches + extractLabeledAmounts(p1Spans, p1Rows, totalLabels)
        val explicitNonNumericDue = hasExplicitNonNumericDueSpan && nonModelTotalMatches.isEmpty()

        val totalMatches = (
            nonModelTotalMatches +
                (if (explicitNonNumericDue) emptyList() else modelMatches(SpanRoleModel.ROLE_TOTAL_DUE, onlyP1 = true))
            )
            .sortedByDescending { m ->
                totalMatchScore(m) + (if (tadHint != null && m.rawLow.contains(tadHint)) 50 else 0)
            }

        val minMatches = (
            tableSummary.minMatches +
                extractLabeledAmounts(p1Spans, p1Rows, minLabels) +
                modelMatches(SpanRoleModel.ROLE_MIN_DUE, onlyP1 = true)
            )
            .filter { it.value >= 0L }
            .sortedByDescending { m ->
                minMatchScore(m) + (if (madHint != null && m.rawLow.contains(madHint)) 50 else 0)
            }

        val hintedLimitMatches = if (limitHint == null) allLimitMatches else {
            allLimitMatches.sortedByDescending { m ->
                limitMatchScore(m) + (if (m.rawLow.contains(limitHint)) 50 else 0)
            }
        }

        // Joint cross-field constraint solver across (Total Amount Due, Minimum Amount Due, Credit Limit)
        // using balance-sheet proofs, limit roundness, MAD/TAD ratio priors, and spatial confidence.
        val (jointTotal, jointMin, jointLimit) = jointlyResolveSummary(
            totalMatches = totalMatches,
            eqTotal = eq?.totalPaise,
            minMatches = minMatches,
            eqMin = eq?.minDuePaise,
            proseMin = amexProse.first,
            limitMatches = hintedLimitMatches,
            tableLimitCandidates = (tableSummary.limitMatches + extraTableLimits).map { it.value }.distinct(),
            availCredit = availCredit,
            cashLimit = cashLimit,
            tadHint = tadHint,
            madHint = madHint,
            limitHint = limitHint,
        )

        val labeledTotals = (listOfNotNull(jointTotal) + totalMatches.map { it.value } + listOfNotNull(eq?.totalPaise))
            .distinct()
        val labeledMins = (listOfNotNull(jointMin) + minMatches.map { it.value } + listOfNotNull(eq?.minDuePaise, amexProse.first))
            .filter { it >= 0L }
            .distinct()

        val finalStmtDate = tableSummary.stmtDates.firstOrNull() ?: resolvedStmtDate
        val finalDueDate = run {
            val allDues = (tableSummary.dueDates + dueDates + listOfNotNull(amexProse.second)).distinct()
            if (finalStmtDate != null) {
                allDues.firstOrNull { !it.isBefore(finalStmtDate) && it <= finalStmtDate.plusDays(60) } ?: allDues.firstOrNull()
            } else allDues.firstOrNull()
        }

        val finalPurchases = purchasesCands.firstOrNull()?.let(::abs) ?: eq?.purchasesPaise
        val finalCashAdv = cashAdvCands.firstOrNull()?.let(::abs) ?: eq?.cashAdvPaise
        val finalCharges = chargesCands.firstOrNull()?.let(::abs) ?: eq?.chargesPaise
        val finalPayments = paymentsCands.firstOrNull()?.let(::abs) ?: eq?.paymentsPaise

        // 6-field cross-consistency check: pick the Opening Balance candidate that proves
        // Opening + Purchases + CashAdv + Charges - Payments ≈ TotalDue (±₹2) when available!
        val resolvedOpening = if (jointTotal != null && openingCands.size > 1 &&
            (finalPurchases != null || finalCharges != null || finalPayments != null)
        ) {
            val delta = (finalPurchases ?: 0L) + (finalCashAdv ?: 0L) + (finalCharges ?: 0L) - (finalPayments ?: 0L)
            openingCands.firstOrNull { open -> abs((open + delta) - jointTotal) <= 200L }
                ?: eq?.openingPaise
                ?: openingCands.firstOrNull()
        } else {
            openingCands.firstOrNull() ?: eq?.openingPaise
        }

        // Repairs OCR leading-rupee misreads (e.g. "₹1,38,400.74" -> "81,38,400.74", "₹14,000" -> "814,000")
        // strictly using the accounting invariant 0 <= value <= creditLimit.
        val repairedAvailCredit = sanitizeOcrLimitPaise(availCredit, jointLimit, jointTotal, isAvailableCredit = true)
        val repairedCashLimit = sanitizeOcrLimitPaise(cashLimit, jointLimit, totalDue = null, isAvailableCredit = false)
        val repairedAvailCash = sanitizeOcrLimitPaise(availCash, repairedCashLimit ?: jointLimit, totalDue = null, isAvailableCredit = false)

        // Rewards on non-illustration pages (e.g. AU Page 3, ICICI Page 1 EARNINGS, Slice Page 9 monies)
        val (ptsEarned, ptsBalance) = extractRewardsSpatial(nonIllusByPage)

        return SpatialSummary(
            statementDate = finalStmtDate,
            periodStart = periodStart,
            periodEnd = periodEnd,
            dueDate = finalDueDate,
            totalDuePaise = jointTotal,
            labeledTotalCandidates = labeledTotals,
            minDuePaise = jointMin,
            labeledMinCandidates = labeledMins,
            openingPaise = resolvedOpening,
            purchasesPaise = finalPurchases,
            cashAdvancesPaise = finalCashAdv,
            chargesPaise = finalCharges,
            paymentsPaise = finalPayments,
            creditLimitPaise = jointLimit,
            creditLimitCandidatesPaise = creditLimitCandidates,
            availableCreditPaise = repairedAvailCredit,
            cashLimitPaise = repairedCashLimit,
            availableCashPaise = repairedAvailCash,
            page1NumericCandidates = p1NumericCandidates,
            pointsEarned = ptsEarned,
            pointsBalance = ptsBalance,
            excludedRewardsOpeningValues = rejectedRewardsOpeningValues,
            explicitNonNumericDue = explicitNonNumericDue,
        )
    }

    internal fun sanitizeOcrLimitPaise(
        valuePaise: Long?,
        creditLimitPaise: Long?,
        totalDue: Long?,
        isAvailableCredit: Boolean,
    ): Long? {
        if (valuePaise == null || creditLimitPaise == null || creditLimitPaise <= 0L) return valuePaise
        if (valuePaise <= creditLimitPaise) return valuePaise
        val rupeesStr = java.math.BigDecimal.valueOf(valuePaise).movePointLeft(2).toPlainString()
        if (rupeesStr.length < 4 || rupeesStr[0] !in charArrayOf('8', '7', '3', '2', '5')) return valuePaise
        val stripped = rupeesStr.substring(1).toBigDecimalOrNull() ?: return valuePaise
        val strippedPaise = runCatching { stripped.movePointRight(2).longValueExact() }.getOrNull() ?: return valuePaise
        if (strippedPaise < 0L || strippedPaise > creditLimitPaise) return valuePaise
        if (isAvailableCredit && totalDue != null && totalDue >= 0L) {
            val expected = (creditLimitPaise - totalDue).coerceAtLeast(0L)
            return if (abs(strippedPaise - expected) <= 500L) strippedPaise else valuePaise
        }
        return strippedPaise
    }

    private data class LabeledMatch<T>(
        val value: T,
        val matchedLabel: String,
        val rawLow: String,
        val fromTable: Boolean = false,
        val sameBox: Boolean = false,
        val page: Int = 1,
        val fromModel: Boolean = false,
        val modelConfidence: Float = 0f,
    )

    private fun totalMatchScore(m: LabeledMatch<Long>): Int =
        (if (m.fromModel) (62 + (m.modelConfidence * 34f).toInt()) else GlobalStatementOntology.totalDueLabelPriority(m.matchedLabel, m.rawLow)) +
            (if (m.fromTable) 18 else 0) +
            (if (m.sameBox) 10 else 0)

    private fun minMatchScore(m: LabeledMatch<Long>): Int =
        (if (m.fromModel) (62 + (m.modelConfidence * 34f).toInt()) else GlobalStatementOntology.minDueLabelPriority(m.matchedLabel)) +
            (if (m.fromTable) 18 else 0) +
            (if (m.sameBox) 10 else 0)

    private fun limitMatchScore(m: LabeledMatch<Long>): Int =
        (if (m.fromModel) (62 + (m.modelConfidence * 34f).toInt()) else GlobalStatementOntology.creditLimitLabelPriority(m.rawLow)) +
            (if (m.fromTable) 22 else 0) +
            (if (m.sameBox) 10 else 0) +
            (if (m.page == 1) 10 else 0) +
            GlobalStatementOntology.limitRoundnessScore(m.value)

    private data class FormulaSummary(
        val openingPaise: Long?,
        val totalPaise: Long?,
        val purchasesPaise: Long?,
        val cashAdvPaise: Long?,
        val chargesPaise: Long?,
        val paymentsPaise: Long?,
        val minDuePaise: Long? = null,
    )

    private fun extractFormulaRow(rows: List<List<TextSpan>>): FormulaSummary? {
        for ((idx, row) in rows.withIndex()) {
            val joined = row.joinToString(" ") { it.text }.lowercase()
            if (!joined.contains("=")) continue
            if (joined.contains("limit")) continue
            val isAxisFormula = joined.contains("previous balance") && joined.contains("payments") && joined.contains("credits") && joined.contains("purchase")
            val isIciciFormula = joined.contains("total amount") && joined.contains("previous balance")
            val isAmexFormula = joined.contains("opening balance") && joined.contains("new credits") &&
                joined.contains("new debits") && joined.contains("closing balance")
            if (!isAxisFormula && !isIciciFormula && !isAmexFormula) continue

            // Values sit on the next 1..2 rows
            val valRow = (1..2).firstNotNullOfOrNull { off ->
                val r = rows.getOrNull(idx + off) ?: return@firstNotNullOfOrNull null
                val amts = r.flatMap { Text.signedHeaderAmounts(it.text) }.mapNotNull { Text.paise(it) }
                amts.takeIf { it.size >= 4 }
            } ?: continue

            if (isAxisFormula && valRow.size >= 7) {
                // Previous Balance - Payments - Credits + Purchase + Cash Advance + Other Debit&Charges =Total Payment Due
                return FormulaSummary(
                    openingPaise = valRow[0],
                    paymentsPaise = abs(valRow[1]) + abs(valRow[2]),
                    purchasesPaise = abs(valRow[3]),
                    cashAdvPaise = abs(valRow[4]),
                    chargesPaise = abs(valRow[5]),
                    totalPaise = valRow[6],
                )
            }
            if (isAmexFormula && valRow.size >= 4) {
                // Opening Balance Rs - New Credits Rs + New Debits Rs = Closing Balance Rs [Min Payment Due Rs]
                return FormulaSummary(
                    openingPaise = valRow[0],
                    paymentsPaise = abs(valRow[1]),
                    purchasesPaise = abs(valRow[2]),
                    cashAdvPaise = 0L,
                    chargesPaise = 0L,
                    totalPaise = valRow[3],
                    minDuePaise = valRow.getOrNull(4)?.takeIf { it >= 0L },
                )
            }
            if (isIciciFormula && valRow.size >= 5) {
                return FormulaSummary(
                    openingPaise = valRow[1],
                    purchasesPaise = abs(valRow[2]),
                    cashAdvPaise = abs(valRow[3]),
                    chargesPaise = 0L,
                    paymentsPaise = abs(valRow[4]),
                    totalPaise = valRow[0],
                )
            }
        }
        return null
    }

    /**
     * Parses Amex/issuer prose payment reminders like:
     *   "We would appreciate receiving your payment of Rs. 1,234.00 by 15/01/2026"
     */
    private fun extractPaymentProse(spans: List<TextSpan>, fallbackYear: Int?): Pair<Long?, LocalDate?> {
        val rx = Regex(
            "(?:receiving\\s+your\\s+payment|please\\s+pay\\s+at\\s+least)\\s+of\\s+(?:rs\\.?|inr|₹|`)?\\s*([\\d,]+\\.\\d{2})(?:\\s+(?:by|on\\s+or\\s+before)\\s+(\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}|\\d{1,2}\\s+[A-Za-z]{3,9}(?:\\s+\\d{2,4})?))?",
            RegexOption.IGNORE_CASE,
        )
        for (row in groupRows(spans)) {
            val line = row.joinToString(" ") { it.text }
            val m = rx.find(line) ?: continue
            val minAmt = Text.paise(m.groupValues[1])?.takeIf { it >= 0L }
            val due = m.groupValues[2].takeIf { it.isNotBlank() }?.let { Text.date(it, fallbackYear) }
            if (minAmt != null || due != null) return minAmt to due
        }
        return null to null
    }

    private data class TableSummary(
        val totalMatches: List<LabeledMatch<Long>> = emptyList(),
        val minMatches: List<LabeledMatch<Long>> = emptyList(),
        val dueDates: List<LocalDate> = emptyList(),
        val stmtDates: List<LocalDate> = emptyList(),
        val openings: List<Long> = emptyList(),
        val limitMatches: List<LabeledMatch<Long>> = emptyList(),
    )

    /**
     * Color-agnostic 2D table-driven summary extractor.
     * Reads summary fields directly from ruled or borderless table cells (CvTableGrid rowBands & columnBounds),
     * handling both:
     *   - Multi-column header-over-value tables (e.g. ICICI / HDFC / Axis / SBI / Kotak / IndusInd Credit Summary)
     *   - 2-column key-value summary tables (label in col 0, value in col 1)
     */
    private fun extractFromSummaryTables(
        spans: List<TextSpan>,
        tables: List<CvTableGrid>,
        totalLabels: List<String>,
        minLabels: List<String>,
        dueLabels: List<String>,
        stmtDateLabels: List<String>,
        openingLabels: List<String>,
        limitLabels: List<String>,
        fallbackYear: Int?,
    ): TableSummary {
        if (spans.isEmpty() || tables.isEmpty()) return TableSummary()
        val totals = mutableListOf<LabeledMatch<Long>>()
        val mins = mutableListOf<LabeledMatch<Long>>()
        val dues = mutableListOf<LocalDate>()
        val stmts = mutableListOf<LocalDate>()
        val openings = mutableListOf<Long>()
        val limits = mutableListOf<LabeledMatch<Long>>()

        fun parseAmt(text: String): Long? {
            val amts = Text.signedHeaderAmounts(text)
            if (amts.isNotEmpty()) return amts.firstNotNullOfOrNull { Text.paise(it) }
            return smallWholeAmount(text)?.let { Text.paise(it) }
        }

        fun parseDt(text: String): LocalDate? {
            val tok = Text.dateTokens(text).firstOrNull() ?: return null
            return Text.date(tok, fallbackYear)
        }

        fun matchLabel(low: String, labels: List<String>, rejectLimitTrap: Boolean = false): String? {
            if (labels.isEmpty() || isProse(low)) return null
            if (rejectLimitTrap && GlobalStatementOntology.isCreditLimitTrapText(low)) return null
            val norm = GlobalStatementOntology.normalizeLabel(low)
            return labels.sortedByDescending { it.length }.firstOrNull { lab ->
                val idx = norm.indexOf(lab)
                if (idx < 0) return@firstOrNull false
                val longerOther = ALL_KNOWN_LABELS.any { known ->
                    known.length > lab.length &&
                        norm.contains(known) &&
                        norm.indexOf(known) <= idx &&
                        norm.indexOf(known) + known.length >= idx + lab.length &&
                        known !in labels
                }
                !longerOther
            }
        }

        val pageNo = spans.firstOrNull()?.page ?: 1

        for (table in tables) {
            if (table.rowBands.isEmpty()) continue
            val inTable = spans.filter { s ->
                val cx = (s.x + s.endX) / 2f
                cx >= table.xStart - 8 && cx <= table.xEnd + 8 &&
                    s.y >= table.yStart - 8 && s.y <= table.yEnd + 8
            }
            if (inTable.size < 2) continue

            // Build 2D cell grid: rows -> cols -> merged cell text
            val cols = table.columnBounds
            if (cols.size >= 2) {
                val rowCells: List<List<String>> = table.rowBands.map { band ->
                    cols.map { col ->
                        inTable.filter { s ->
                            val cx = (s.x + s.endX) / 2f
                            s.y >= band.first - 3 && s.y <= band.last + 3 &&
                                cx >= col.first - 6 && cx <= col.last + 6
                        }.sortedBy { it.x }.joinToString(" ") { it.text }.trim()
                    }
                }

                // Pattern A: 2-column key-value summary table
                if (cols.size == 2) {
                    for (row in rowCells) {
                        val k = row[0].lowercase()
                        val v = row[1]
                        if (k.isEmpty() || v.isEmpty()) continue
                        val limLab = matchLabel(k, limitLabels, rejectLimitTrap = true)
                        val totLab = if (!isBlacklistedText(k)) matchLabel(k, totalLabels) else null
                        val minLab = if (!isBlacklistedText(k)) matchLabel(k, minLabels) else null
                        when {
                            limLab != null ->
                                parseAmt(v)?.takeIf { it >= 100_000L }?.let { limits += LabeledMatch(it, limLab, k, fromTable = true, page = pageNo) }
                            totLab != null ->
                                parseAmt(v)?.let { totals += LabeledMatch(it, totLab, k, fromTable = true, page = pageNo) }
                            minLab != null ->
                                parseAmt(v)?.takeIf { it >= 0L }?.let { mins += LabeledMatch(it, minLab, k, fromTable = true, page = pageNo) }
                            !isBlacklistedText(k) && matchLabel(k, openingLabels) != null ->
                                parseAmt(v)?.let(openings::add)
                            matchLabel(k, dueLabels) != null -> parseDt(v)?.let(dues::add)
                            matchLabel(k, stmtDateLabels) != null -> parseDt(v)?.let(stmts::add)
                        }
                    }
                }

                // Pattern B: Header-over-value multi-column summary table (skipping unit rows like "(in ₹)" / "(Including cash)")
                for (rIdx in rowCells.indices) {
                    val headerRow = rowCells[rIdx]
                    val nextValueRow = ((rIdx + 1)..minOf(rIdx + 2, rowCells.lastIndex)).firstOrNull { vr ->
                        val cells = rowCells[vr]
                        cells.any { c -> parseAmt(c) != null || parseDt(c) != null }
                    } ?: continue
                    val valRow = rowCells[nextValueRow]
                    for (cIdx in headerRow.indices) {
                        val hl = headerRow[cIdx].lowercase()
                        val vt = valRow.getOrNull(cIdx).orEmpty()
                        if (hl.isEmpty() || vt.isEmpty()) continue
                        val limLab = matchLabel(hl, limitLabels, rejectLimitTrap = true)
                        val totLab = if (!isBlacklistedText(hl)) matchLabel(hl, totalLabels) else null
                        val minLab = if (!isBlacklistedText(hl)) matchLabel(hl, minLabels) else null
                        when {
                            limLab != null ->
                                parseAmt(vt)?.takeIf { it >= 100_000L }?.let { limits += LabeledMatch(it, limLab, hl, fromTable = true, page = pageNo) }
                            totLab != null ->
                                parseAmt(vt)?.let { totals += LabeledMatch(it, totLab, hl, fromTable = true, page = pageNo) }
                            minLab != null ->
                                parseAmt(vt)?.takeIf { it >= 0L }?.let { mins += LabeledMatch(it, minLab, hl, fromTable = true, page = pageNo) }
                            !isBlacklistedText(hl) && matchLabel(hl, openingLabels) != null ->
                                parseAmt(vt)?.let(openings::add)
                            matchLabel(hl, dueLabels) != null -> parseDt(vt)?.let(dues::add)
                            matchLabel(hl, stmtDateLabels) != null -> parseDt(vt)?.let(stmts::add)
                        }
                    }
                }
            }
        }

        return TableSummary(
            totalMatches = totals,
            minMatches = mins,
            dueDates = dues.distinct(),
            stmtDates = stmts.distinct(),
            openings = openings.distinct(),
            limitMatches = limits,
        )
    }

    /**
     * Joint cross-field constraint solver optimizing `(Total Amount Due, Minimum Amount Due, Credit Limit)`
     * simultaneously instead of greedily picking each field in isolation.
     *
     * Key accounting & Indian-issuer priors:
     * - Balance-sheet proof: `CreditLimit - AvailableCredit ≈ TotalDue` (±₹5 exact, or soft `>=` with unbilled EMIs)
     * - Limit sanity & roundness: `CreditLimit >= TotalDue`, `CreditLimit >= AvailableCredit`, `CreditLimit >= CashLimit`,
     *   multiples of ₹10,000/₹5,000/₹1,000 strongly beat odd numbers
     * - Minimum due plausibility: `0 <= MAD <= TAD`, 5% standard / 2% BOBCARD / ₹100–₹200 floor
     */
    private fun jointlyResolveSummary(
        totalMatches: List<LabeledMatch<Long>>,
        eqTotal: Long?,
        minMatches: List<LabeledMatch<Long>>,
        eqMin: Long?,
        proseMin: Long?,
        limitMatches: List<LabeledMatch<Long>>,
        tableLimitCandidates: List<Long>,
        availCredit: Long?,
        cashLimit: Long?,
        tadHint: String? = null,
        madHint: String? = null,
        limitHint: String? = null,
    ): Triple<Long?, Long?, Long?> {
        val totalBase = linkedMapOf<Long, Int>()
        for (m in totalMatches) {
            val s = totalMatchScore(m) + (if (tadHint != null && m.rawLow.contains(tadHint)) 50 else 0)
            totalBase[m.value] = maxOf(totalBase[m.value] ?: Int.MIN_VALUE, s)
        }
        if (eqTotal != null) {
            totalBase[eqTotal] = maxOf(totalBase[eqTotal] ?: Int.MIN_VALUE, 95)
        }

        val limitBase = linkedMapOf<Long, Int>()
        for (m in limitMatches) {
            val s = limitMatchScore(m) + (if (limitHint != null && m.rawLow.contains(limitHint)) 50 else 0)
            limitBase[m.value] = maxOf(limitBase[m.value] ?: Int.MIN_VALUE, s)
        }

        val minBase = linkedMapOf<Long, Int>()
        for (m in minMatches) {
            val s = minMatchScore(m) + (if (madHint != null && m.rawLow.contains(madHint)) 50 else 0)
            minBase[m.value] = maxOf(minBase[m.value] ?: Int.MIN_VALUE, s)
        }
        if (eqMin != null && eqMin >= 0L) minBase[eqMin] = maxOf(minBase[eqMin] ?: Int.MIN_VALUE, 90)
        if (proseMin != null && proseMin >= 0L) minBase[proseMin] = maxOf(minBase[proseMin] ?: Int.MIN_VALUE, 85)

        // Pick best (total, limit) pair jointly when multiple candidates exist
        val totalPool = totalBase.entries.sortedByDescending { it.value }.take(6)
        val limitPool = limitBase.entries.sortedByDescending { it.value }.take(6)

        val resolvedTotal: Long?
        val resolvedLimit: Long?

        if (totalPool.size <= 1 && limitPool.size <= 1) {
            resolvedTotal = totalPool.firstOrNull()?.key
            resolvedLimit = limitPool.firstOrNull()?.key
        } else if (totalPool.isNotEmpty() && limitPool.isNotEmpty()) {
            var bestPair: Pair<Long, Long>? = null
            var bestScore = Int.MIN_VALUE
            for ((tVal, tScore) in totalPool) {
                for ((lVal, lScore) in limitPool) {
                    var score = tScore + lScore
                    // Avoid picking Credit Limit as Total Due unless single candidate and clearly huge spend
                    if (tVal == lVal && tVal >= 1_000_000L && totalPool.size > 1) score -= 45
                    if (availCredit != null && availCredit > 0L && tVal == availCredit && lVal > availCredit && totalPool.size > 1) score -= 40
                    if (cashLimit != null && cashLimit > 0L && tVal == cashLimit && totalPool.size > 1) score -= 30

                    // Limit invariants
                    if (tVal > 0L && lVal < tVal) score -= 35
                    if (availCredit != null && availCredit > 0L && lVal < availCredit) score -= 35
                    if (cashLimit != null && cashLimit > 0L && lVal < cashLimit) score -= 25

                    // Balance-sheet proofs
                    if (availCredit != null && tVal >= 0L) {
                        val expectedLimit = availCredit + tVal
                        if (abs(lVal - expectedLimit) <= 500L) {
                            score += 55 // Exact balance-sheet proof!
                        } else if (tVal > 0L && lVal in expectedLimit..(expectedLimit + maxOf(tVal * 2L, 500_000L))) {
                            score += 18 // Consistent with unbilled EMIs / pending spends
                        }
                    }
                    if (tableLimitCandidates.size == 1 && lVal == tableLimitCandidates.single()) score += 8

                    if (score > bestScore) {
                        bestScore = score
                        bestPair = tVal to lVal
                    }
                }
            }
            resolvedTotal = bestPair?.first ?: totalPool.first().key
            resolvedLimit = bestPair?.second ?: limitPool.first().key
        } else {
            resolvedTotal = totalPool.firstOrNull()?.key
            resolvedLimit = resolveCreditLimit(
                matches = limitMatches,
                tableCandidates = tableLimitCandidates,
                availCredit = availCredit,
                cashLimit = cashLimit,
                totalDue = resolvedTotal,
            )
        }

        // Now pick best MAD scored jointly against resolvedTotal & limit/cash/avail traps
        val resolvedMin = if (minBase.isEmpty()) {
            null
        } else {
            minBase.entries
                .filter { (mv, _) ->
                    mv >= 0L &&
                        (resolvedLimit == null || mv != resolvedLimit || resolvedTotal == resolvedLimit) &&
                        (availCredit == null || mv != availCredit || resolvedTotal == availCredit) &&
                        (cashLimit == null || mv != cashLimit || resolvedTotal == cashLimit)
                }
                .maxByOrNull { (mv, baseScore) ->
                    baseScore + GlobalStatementOntology.minDuePlausibilityScore(mv, resolvedTotal)
                }
                ?.key
                ?: minBase.entries.maxByOrNull { it.value }?.key
        }

        return Triple(resolvedTotal, resolvedMin, resolvedLimit)
    }

    /**
     * Resolves Credit Limit cleanly without letting promo/utilization/self-set noise win over the true total limit.
     * Priority:
     *   1. Exact balance-sheet proof (`limit - available ≈ totalDue` within ±₹5)
     *   2. Plausible candidates (`>= totalDue`, `>= cashLimit`, `>= availCredit`) ranked by label specificity + roundness + table + page-1
     *   3. Soft accounting proof (`avail <= limit <= avail + totalDue*2` when unbilled EMIs push utilization above billed due)
     */
    private fun resolveCreditLimit(
        matches: List<LabeledMatch<Long>>,
        tableCandidates: List<Long>,
        availCredit: Long?,
        cashLimit: Long?,
        totalDue: Long?,
    ): Long? {
        if (matches.isEmpty()) return null
        val scored = matches
            .groupBy { it.value }
            .map { (amt, hits) -> amt to hits.maxOf(::limitMatchScore) }
            .sortedByDescending { it.second }
        if (scored.size == 1) return scored.single().first

        // 1. Exact accounting proof: CreditLimit - AvailableCredit ≈ TotalDue
        if (availCredit != null && totalDue != null && totalDue >= 0L) {
            val expected = availCredit + totalDue
            scored.firstOrNull { abs(it.first - expected) <= 500L }?.let { return it.first }
        }
        // 2. Hard card-limit invariants filter out cash limits, self-set sub-limits, and stray figures
        val plausible = scored.filter { (cand, _) ->
            (totalDue == null || totalDue <= 0L || cand >= totalDue) &&
                (cashLimit == null || cashLimit <= 0L || cand >= cashLimit) &&
                (availCredit == null || availCredit <= 0L || cand >= availCredit)
        }
        // 3. Soft accounting check: prefer plausible limit >= avail + totalDue when unbilled EMIs/spends may exist
        if (availCredit != null && totalDue != null && totalDue > 0L && plausible.size > 1) {
            val minNeeded = availCredit + totalDue
            plausible.firstOrNull { (cand, _) -> cand in minNeeded..(minNeeded + maxOf(totalDue * 2L, 500_000L)) }
                ?.let { return it.first }
        }
        if (plausible.isNotEmpty()) {
            val topScore = plausible.first().second
            val topTied = plausible.filter { it.second == topScore }
            if (topTied.size == 1) return topTied.single().first
            if (tableCandidates.size == 1 && topTied.any { it.first == tableCandidates.single() }) {
                return tableCandidates.single()
            }
            return topTied.first().first
        }
        return tableCandidates.firstOrNull() ?: scored.firstOrNull()?.first
    }

    private fun findIllustrationStart(pages: List<PageLayout>): Pair<Int, Float>? {
        for (page in pages.sortedBy { it.page }) {
            for (s in page.spans) {
                val low = s.text.lowercase()
                if (ILLUSTRATION_MARKERS.any { low.contains(it) }) {
                    return page.page to s.y
                }
                val isSecondaryStop = GlobalStatementOntology.SECONDARY_STOP_MARKERS.any { marker ->
                    low.startsWith(marker) || (page.page >= 2 && low.contains(marker))
                }
                if (isSecondaryStop && (page.page >= 2 || s.y >= page.height * 0.68f)) {
                    return page.page to s.y
                }
            }
        }
        return null
    }

    internal fun groupRows(spans: List<TextSpan>, yTol: Float = 4.2f): List<List<TextSpan>> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedWith(compareBy<TextSpan> { it.y }.thenBy { it.x })
        val rows = mutableListOf<MutableList<TextSpan>>()
        for (s in sorted) {
            val last = rows.lastOrNull()
            if (last != null && abs(last[0].y - s.y) <= yTol) {
                last.add(s)
            } else {
                rows.add(mutableListOf(s))
            }
        }
        rows.forEach { r -> r.sortBy { it.x } }
        return rows
    }

    /**
     * Fuses vertically aligned 2-line and 3-line wrapped summary labels such as:
     *   Row i:   "Total"   | "Minimum" | "Total"
     *   Row i+1: "Amount"  | "Amount"  | "Credit"
     *   Row i+2: "Due"     | "Due"     | "Limit"
     * Preserves `boxId` so downstream same-box isolation stays intact!
     */
    internal fun fuseWrappedHeaderRows(rows: List<List<TextSpan>>): List<List<TextSpan>> {
        if (rows.size < 2) return rows
        // Two passes: pass 1 merges 2-line headers (e.g. "Total" + "Amount" -> "Total Amount"),
        // pass 2 extends them into 3-line headers ("Total Amount" + "Due" -> "Total Amount Due").
        val current = rows.map { it.toMutableList() }.toMutableList()
        repeat(2) { pass ->
            val snapshot = current.map { it.toList() }
            for (i in 0 until snapshot.lastIndex) {
                val topRow = snapshot[i]
                val topFirst = topRow.firstOrNull() ?: continue

                for (topSpan in topRow) {
                    val topTrim = topSpan.text.trim()
                    val topLow = topTrim.lowercase()
                    val topIsUnextendable = ALL_KNOWN_LABELS.any { it == topLow } &&
                        ALL_KNOWN_LABELS.none { it.startsWith("$topLow ") }
                    if (topLow.length > 36 || topLow.contains(":") ||
                        topTrim.endsWith(".") ||
                        isNoiseSpan(topLow) ||
                        Text.signedHeaderAmounts(topSpan.text).isNotEmpty() ||
                        Text.dateTokens(topSpan.text).isNotEmpty() ||
                        smallWholeAmount(topSpan.text) != null ||
                        topIsUnextendable
                    ) continue

                    val topCenter = (topSpan.x + topSpan.endX) / 2f
                    // Scan up to 4 rows below (within 18pt) so vertically centered neighbor labels
                    // (e.g. HDFC "Total Dues" between "Opening" & "Balance") or interleaved rows
                    // (e.g. IDFC "r758.92 CR" between "Opening" & "Balance") never block header fusion,
                    // while distinct separate rows (e.g. BoA "New Balance Total" -> "Credit Limit", 24pt) never merge.
                    var targetRowIdx = -1
                    var alignedBottom: TextSpan? = null
                    for (j in (i + 1)..minOf(snapshot.lastIndex, i + 4)) {
                        val candidateRow = snapshot[j]
                        val botFirst = candidateRow.firstOrNull() ?: continue
                        if (topFirst.page != botFirst.page) break
                        val yGap = botFirst.y - topFirst.y
                        if (yGap > 18f) break
                        if (yGap < 1f) continue

                        val hit = candidateRow.firstOrNull { b ->
                            if (topSpan.boxId != null && b.boxId != null && topSpan.boxId != b.boxId) return@firstOrNull false
                            val overlap = minOf(topSpan.endX, b.endX) - maxOf(topSpan.x, b.x)
                            val bCenter = (b.x + b.endX) / 2f
                            overlap >= 2f || abs(topCenter - bCenter) <= 22f
                        } ?: continue

                        // Stop if an amount/date/prose/unrelated-label span occupies the same column between lines
                        val bTrim = hit.text.trim()
                        val bLow = bTrim.lowercase()
                        val combinedCandidate = "$topLow $bLow".replace(Regex("\\s+"), " ").trim()
                        val extendsKnown = ALL_KNOWN_LABELS.any {
                            it.length > bLow.length && (combinedCandidate == it || combinedCandidate.contains(it))
                        }
                        if (bLow.length > 36 || bLow.contains(":") ||
                            bTrim.endsWith(".") ||
                            isNoiseSpan(bLow) ||
                            Text.signedHeaderAmounts(hit.text).isNotEmpty() ||
                            Text.dateTokens(hit.text).isNotEmpty() ||
                            smallWholeAmount(hit.text) != null ||
                            (!extendsKnown && ALL_KNOWN_LABELS.any { it == bLow && it.split(' ').size >= 2 })
                        ) break

                        targetRowIdx = j
                        alignedBottom = hit
                        break
                    }
                    val bottomSpan = alignedBottom ?: continue

                    val combinedText = "${topTrim} ${bottomSpan.text.trim()}"
                        .replace(Regex("\\s+"), " ").trim()
                    val combinedLow = combinedText.lowercase()
                    val bLow = bottomSpan.text.trim().lowercase()
                    val bestCombined = ALL_KNOWN_LABELS.firstOrNull { combinedLow == it || combinedLow.contains(it) }
                    val bestSingleLen = ALL_KNOWN_LABELS.filter { topLow == it || bLow == it }.maxOfOrNull { it.length } ?: 0
                    val isKnownPrefix = pass == 0 && ALL_KNOWN_LABELS.any { it.startsWith("$combinedLow ") }
                    val shouldMerge = (bestCombined != null && bestCombined.length > bestSingleLen &&
                        ALL_KNOWN_LABELS.none { it == bLow && bestCombined.length == bLow.length }) ||
                        (isKnownPrefix && bestSingleLen == 0)
                    if (shouldMerge) {
                        val minX = minOf(topSpan.x, bottomSpan.x)
                        val maxX = maxOf(topSpan.endX, bottomSpan.endX)
                        current[targetRowIdx].removeAll { it === bottomSpan }
                        current[targetRowIdx].add(
                            TextSpan(
                                page = bottomSpan.page,
                                x = minX,
                                endX = maxX,
                                y = bottomSpan.y,
                                text = combinedText,
                                boxId = bottomSpan.boxId ?: topSpan.boxId,
                                height = maxOf(topSpan.height, bottomSpan.height),
                            ),
                        )
                        current[targetRowIdx].sortBy { it.x }
                    }
                }
            }
        }
        return current
    }

    private fun isBlacklistedText(low: String): Boolean =
        BLACKLIST_LABELS.any { low.contains(it) }

    private fun isProse(low: String): Boolean =
        low.length > 78 || PROSE_MARKERS.any { low.contains(it) }

    private fun isNoiseSpan(low: String): Boolean {
        if (low in NOISE_TOKENS) return true
        if (low.startsWith("(") && low.endsWith(")")) return true
        // Handle compound SBI parenthetical qualifier/unit siblings like "( ` )(including cash)" or "(as part of credit limit)"
        if (low.startsWith("(") && low.endsWith(")") && !low.any(Char::isDigit)) return true
        val strippedParens = low.replace(Regex("\\([^)]*\\)"), "").trim()
        if (strippedParens.isEmpty() && low.contains("(")) return true
        return low == "& other charges :" ||
            low == "reversals)" ||
            (low.isNotEmpty() && low.all { it in '\u0900'..'\u097F' || it == ' ' || it == '/' || it == ':' })
    }

    private fun extractFieldAmounts(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        allowLimitLabels: Boolean = false,
        rejectCreditLimitTraps: Boolean = false,
    ): List<Long> = extractLabeledAmounts(spans, rows, labels, allowLimitLabels, rejectCreditLimitTraps)
        .map { it.value }
        .distinct()

    private fun extractLabeledAmounts(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        allowLimitLabels: Boolean = false,
        rejectCreditLimitTraps: Boolean = false,
    ): List<LabeledMatch<Long>> {
        return findSpatialLabeledMatches(spans, rows, labels, allowLimitLabels, rejectCreditLimitTraps) { text ->
            val amts = Text.signedHeaderAmounts(text)
            if (amts.isNotEmpty()) amts.firstNotNullOfOrNull { Text.paise(it) }
            else smallWholeAmount(text)?.let { Text.paise(it) }
        }
    }

    private fun extractFieldDates(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        fallbackYear: Int?,
        preferMonthFirst: Boolean = false,
    ): List<LocalDate> {
        return findSpatialMatches(spans, rows, labels, allowLimitLabels = false, rejectCreditLimitTraps = false) { text ->
            val tok = Text.dateTokens(text).firstOrNull() ?: return@findSpatialMatches null
            Text.date(tok, fallbackYear, preferMonthFirst)
        }.distinct()
    }

    private fun extractDatePair(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        defaultYear: Int?,
        preferMonthFirst: Boolean = false,
    ): Pair<LocalDate, LocalDate>? {
        val hits = findSpatialMatches(spans, rows, labels, allowLimitLabels = false, rejectCreditLimitTraps = false) { text ->
            val toks = Text.dateTokens(text)
            if (toks.size < 2) return@findSpatialMatches null
            val explicit = toks.mapNotNull { Text.date(it, null, preferMonthFirst) }
            val y = explicit.lastOrNull()?.year ?: defaultYear ?: return@findSpatialMatches null
            val d1 = Text.date(toks[0], y, preferMonthFirst) ?: return@findSpatialMatches null
            val d2 = Text.date(toks[1], y, preferMonthFirst) ?: return@findSpatialMatches null
            val fixedD1 = if (d1.isAfter(d2) && Text.date(toks[0], null, preferMonthFirst) == null) d1.minusYears(1) else d1
            val fixedD2 = if (fixedD1.isAfter(d2) && Text.date(toks[1], null, preferMonthFirst) == null) d2.plusYears(1) else d2
            fixedD1 to fixedD2
        }
        return hits.firstOrNull()
    }

    private fun <T> findSpatialMatches(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        allowLimitLabels: Boolean,
        rejectCreditLimitTraps: Boolean = false,
        parseValue: (String) -> T?,
    ): List<T> = findSpatialLabeledMatches(spans, rows, labels, allowLimitLabels, rejectCreditLimitTraps, parseValue)
        .map { it.value }

    private fun <T> findSpatialLabeledMatches(
        spans: List<TextSpan>,
        rows: List<List<TextSpan>>,
        labels: List<String>,
        allowLimitLabels: Boolean,
        rejectCreditLimitTraps: Boolean = false,
        parseValue: (String) -> T?,
    ): List<LabeledMatch<T>> {
        val out = mutableListOf<LabeledMatch<T>>()
        val sortedLabels = labels.sortedByDescending { it.length }

        for ((rowIdx, row) in rows.withIndex()) {
            val rowLabelsCount = row.count { b ->
                val l = GlobalStatementOntology.normalizeLabel(b.text)
                ALL_KNOWN_LABELS.any { l.contains(it) }
            }
            val rowLow = row.joinToString(" ") { it.text }.lowercase()
            val isInterleavedMultiCol = rowLow.contains("paid via points") || rowLow.contains("reward points")
            for ((colIdx, span) in row.withIndex()) {
                val rawLow = span.text.lowercase()
                val low = GlobalStatementOntology.normalizeLabel(span.text)
                if (isProse(low) || rawLow.contains("=")) continue
                if (rejectCreditLimitTraps && GlobalStatementOntology.isCreditLimitTrapText(rawLow)) continue

                val matchedLabel = sortedLabels.firstOrNull { lab ->
                    val idx = low.indexOf(lab)
                    if (idx < 0) return@firstOrNull false
                    if (!allowLimitLabels && lab == "credit limit" && low.contains("available credit limit")) return@firstOrNull false
                    // Only block when the matched label itself overlaps a blacklisted/different known label
                    val longerKnown = ALL_KNOWN_LABELS.firstOrNull { known ->
                        known.length > lab.length && low.contains(known) &&
                            low.indexOf(known) <= idx && low.indexOf(known) + known.length >= idx + lab.length &&
                            known !in sortedLabels
                    }
                    longerKnown == null
                } ?: continue
                if (!allowLimitLabels && isBlacklistedText(matchedLabel)) continue

                // 1) Inline inside the same span after the label (safe against leading footnotes & `(₹)` / `(INR)` hints)
                val inlineRaw = GlobalStatementOntology.sliceAfterLabel(span.text, matchedLabel)
                val inlineRest = stripFollowingLabel(inlineRaw)
                parseValue(inlineRest)?.let {
                    out += LabeledMatch(it, matchedLabel, rawLow, fromTable = false, page = span.page)
                    continue
                }
                if (GlobalStatementOntology.isExplicitNonNumericAmountLiteral(inlineRest)) {
                    continue
                }

                val preferVertical = rowLabelsCount >= 2 || isInterleavedMultiCol

                // 2) Same-Box Isolation: when label resides inside a CV/vector box, search strictly inside that box first.
                val boxHit = if (span.boxId != null) {
                    if (preferVertical) {
                        findVerticalConeValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = true, parseValue)
                            ?: findRightSiblingValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = true, parseValue)
                    } else {
                        findRightSiblingValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = true, parseValue)
                            ?: findVerticalConeValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = true, parseValue)
                    }
                } else null
                if (boxHit != null) {
                    out += LabeledMatch(boxHit, matchedLabel, rawLow, fromTable = false, sameBox = true, page = span.page)
                    continue
                }

                // 3) Spatial fallback (preventing right-sibling bleed into a different non-null boxId).
                val hit = if (preferVertical) {
                    findVerticalConeValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = false, parseValue)
                        ?: findRightSiblingValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = false, parseValue)
                } else {
                    findRightSiblingValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = false, parseValue)
                        ?: findVerticalConeValue(rows, rowIdx, row, colIdx, span, allowLimitLabels, requireSameBox = false, parseValue)
                }
                if (hit != null) {
                    out += LabeledMatch(hit, matchedLabel, rawLow, fromTable = false, sameBox = false, page = span.page)
                }
            }
        }
        return out
    }

    private fun <T> findRightSiblingValue(
        rows: List<List<TextSpan>>,
        rowIdx: Int,
        row: List<TextSpan>,
        colIdx: Int,
        span: TextSpan,
        allowLimitLabels: Boolean,
        requireSameBox: Boolean = false,
        parseValue: (String) -> T?,
    ): T? {
        val nextRightLabel = row.drop(colIdx + 1).firstOrNull { rightSpan ->
            val rl = rightSpan.text.lowercase()
            if (isNoiseSpan(rl)) return@firstOrNull false
            ALL_KNOWN_LABELS.any { rl.contains(it) } || rl.contains("limit") || rl.contains("summary")
        }
        val rowIsCal = isCalendarRow(row)
        val rightBoundX = nextRightLabel?.x ?: (span.endX + 480f)
        val rightCandidates = row.drop(colIdx + 1).filter { it.x < rightBoundX - 1f && (it.x - span.endX) <= 480f }
        for (rc in rightCandidates) {
            if (span.boxId != null) {
                if (requireSameBox && rc.boxId != span.boxId) continue
                if (!requireSameBox && rc.boxId != null && rc.boxId != span.boxId) continue
            }
            val rcl = rc.text.lowercase()
            if (!allowLimitLabels && isBlacklistedText(rcl)) break
            if (isNoiseSpan(rcl)) continue
            if (rowIsCal && CALENDAR_NUM_RX.matches(rcl.trim())) continue
            if (hasDifferentHeaderAbove(rows, rowIdx, rc, span)) continue
            val parsed = parseValue(rc.text)
            if (parsed != null) return parsed
        }
        return null
    }

    private fun <T> findVerticalConeValue(
        rows: List<List<TextSpan>>,
        rowIdx: Int,
        row: List<TextSpan>,
        colIdx: Int,
        span: TextSpan,
        allowLimitLabels: Boolean,
        requireSameBox: Boolean = false,
        parseValue: (String) -> T?,
    ): T? {
        // Skip parenthetical qualifier/unit siblings (e.g. SBI's `( ` )(including cash)` right after `***Credit Limit`)
        // so they don't choke the vertical X-cone width!
        val leftNeighbor = row.take(colIdx).lastOrNull { !isNoiseSpan(it.text.lowercase()) }
        val rightNeighbor = row.drop(colIdx + 1).firstOrNull { !isNoiseSpan(it.text.lowercase()) }
        val coneMinX = if (leftNeighbor != null) (leftNeighbor.endX + span.x) / 2f else maxOf(0f, span.x - 44f)
        // Gently tolerate left-aligned headers positioned over right-aligned wide value columns
        val coneMaxX = if (rightNeighbor != null) {
            maxOf((span.endX + rightNeighbor.x) / 2f, rightNeighbor.x - 10f)
        } else {
            span.endX + 125f
        }
        val spanCenter = (span.x + span.endX) / 2f

        val maxDy = 105f
        for (rIdx in (rowIdx + 1) until minOf(rows.size, rowIdx + 6)) {
            val candidateRow = rows[rIdx]
            val rowY = candidateRow.first().y
            if (rowY - span.y > maxDy) break
            val rowIsCal = isCalendarRow(candidateRow)

            val inCone = candidateRow.filter { cs ->
                if (span.boxId != null) {
                    if (requireSameBox && cs.boxId != span.boxId) return@filter false
                    if (!requireSameBox && cs.boxId != null && cs.boxId != span.boxId) return@filter false
                }
                val cx = (cs.x + cs.endX) / 2f
                val overlapsSpan = cs.endX >= span.x - 16f && cs.x <= span.endX + 16f
                val insideWideRight = rightNeighbor != null && cs.x >= span.x - 12f && cs.endX <= rightNeighbor.x - 4f
                (cx in coneMinX..coneMaxX) || insideWideRight || (overlapsSpan && cs.x >= coneMinX - 6f && cs.endX <= coneMaxX + 6f)
            }.sortedWith(
                compareByDescending<TextSpan> { cs ->
                    // Prefer strong horizontal overlap with the header column
                    minOf(cs.endX, span.endX) - maxOf(cs.x, span.x) >= -4f
                }.thenBy { cs ->
                    abs(((cs.x + cs.endX) / 2f) - spanCenter)
                },
            )
            if (inCone.isEmpty()) continue

            for (cs in inCone) {
                val cl = cs.text.lowercase()
                if (isNoiseSpan(cl)) continue
                if (rowIsCal && CALENDAR_NUM_RX.matches(cl.trim())) continue
                if (ALL_KNOWN_LABELS.any { cl.contains(it) } || (!allowLimitLabels && isBlacklistedText(cl))) {
                    return null
                }
                val v = parseValue(cs.text)
                if (v != null) return v
            }
        }
        return null
    }

    private fun hasDifferentHeaderAbove(rows: List<List<TextSpan>>, rowIdx: Int, cell: TextSpan, labelSpan: TextSpan): Boolean {
        val cellCenter = (cell.x + cell.endX) / 2f
        for (i in (rowIdx - 1) downTo maxOf(0, rowIdx - 2)) {
            for (above in rows[i]) {
                if (abs(above.x - labelSpan.x) < 10f) continue
                if (cellCenter in (above.x - 10f)..(above.endX + 10f)) {
                    val al = above.text.lowercase()
                    if (ALL_KNOWN_LABELS.any { al.contains(it) }) return true
                }
            }
        }
        return false
    }

    private fun stripFollowingLabel(rest: String): String {
        val low = rest.lowercase()
        val cut = ALL_KNOWN_LABELS.mapNotNull { lab -> low.indexOf(lab).takeIf { it > 0 } }.minOrNull() ?: return rest
        return rest.substring(0, cut)
    }

    private fun smallWholeAmount(raw: String): String? {
        val m = Regex("^[-+]?\\s*(\\d{1,7})(?:\\s*\\(?\\s*(Cr|CR|cr|Dr|DR|dr)\\s*\\)?|\\s+([CD]))?$")
            .matchEntire(raw.trim().removePrefix(":").trim()) ?: return null
        val n = m.groupValues[1]
        val isCr = m.groupValues[2].equals("cr", ignoreCase = true) || m.groupValues[3] == "C"
        return if (isCr) "-$n" else n
    }

    private fun extractPage1NumericCandidates(p1Spans: List<TextSpan>, p1Rows: List<List<TextSpan>>): List<Long> {
        val out = mutableListOf<Long>()
        for ((rIdx, row) in p1Rows.withIndex()) {
            val rowText = row.joinToString(" ") { it.text }.lowercase()
            // Stop collecting Page 1 summary candidates once transaction table starts
            if (rowText.contains("date") && (rowText.contains("transaction") || rowText.contains("description") || rowText.contains("particulars"))) {
                break
            }
            if (rowText == "your transactions" || rowText == "statement details" || rowText == "spends") break

            for ((cIdx, span) in row.withIndex()) {
                val sl = span.text.lowercase()
                if (isBlacklistedText(sl) || isProse(sl)) continue
                val leftText = row.getOrNull(cIdx - 1)?.text?.lowercase().orEmpty()
                if (isBlacklistedText(leftText)) continue
                // Check if header directly above this span is blacklisted (e.g. Credit Limit / Cash Limit)
                val headerAbove = (1..2).mapNotNull { off -> rowsAboveHeader(p1Rows, rIdx - off, span) }.firstOrNull()
                if (headerAbove != null && isBlacklistedText(headerAbove.lowercase())) continue

                for (tok in Text.signedHeaderAmounts(span.text)) {
                    Text.paise(tok)?.let { out += it }
                }
            }
        }
        return out.distinct()
    }

    private fun rowsAboveHeader(rows: List<List<TextSpan>>, idx: Int, cell: TextSpan): String? {
        val r = rows.getOrNull(idx) ?: return null
        val cx = (cell.x + cell.endX) / 2f
        return r.firstOrNull { cx in (it.x - 16f)..(it.endX + 16f) }?.text
    }

    private fun extractRewardsSpatial(pageRowsList: List<List<List<TextSpan>>>): Pair<Long?, Long?> {
        var earned: Long? = null
        var balance: Long? = null
        for (rows in pageRowsList) {
            for ((idx, row) in rows.withIndex()) {
                val joined = row.joinToString(" ") { it.text }.lowercase()
                // AU Page 3: "Reward Points you have earned this month" / "Earned + 132" / "Total reward points 83"
                if (joined == "earned" && earned == null) {
                    val num = row.lastOrNull()?.text?.replace("+", "")?.replace(",", "")?.trim()?.toLongOrNull()
                    if (num != null) earned = num
                }
                if (joined.startsWith("earned +") && earned == null) {
                    Regex("\\+?\\s*(\\d[\\d,]*)").find(joined)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()?.let { earned = it }
                }
                if ((joined.startsWith("total reward points") || joined.startsWith("closing reward points")) && balance == null) {
                    Regex("(\\d[\\d,]*)\\s*$").find(joined)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()?.let { balance = it }
                }
                // ICICI Page 1 EARNINGS box: "Earned" at Y=681.55 -> "166" below at Y=702.95 inside X cone
                if (row.any { it.text.equals("Earned", ignoreCase = true) } && earned == null) {
                    val eSpan = row.first { it.text.equals("Earned", ignoreCase = true) }
                    for (rOff in 1..3) {
                        val nr = rows.getOrNull(idx + rOff) ?: break
                        val hit = nr.firstOrNull { abs(it.x - eSpan.x) <= 25f && Regex("^\\d[\\d,]*$").matches(it.text.trim()) }
                        if (hit != null) {
                            earned = hit.text.replace(",", "").toLongOrNull()
                            break
                        }
                    }
                }
                // Slice "monies" -> "Earned 5,013"
                if (joined.startsWith("monies") && earned == null) {
                    val nr = rows.getOrNull(idx + 1)
                    if (nr != null && nr.any { it.text.equals("Earned", ignoreCase = true) }) {
                        nr.lastOrNull()?.text?.replace(",", "")?.trim()?.toLongOrNull()?.let { earned = it }
                    }
                }
            }
        }
        return earned to balance
    }

    private val ALL_KNOWN_LABELS = GlobalStatementOntology.ALL_SUMMARY_LABELS
}
