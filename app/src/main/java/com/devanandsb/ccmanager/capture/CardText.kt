package com.devanandsb.ccmanager.capture

import com.devanandsb.ccmanager.domain.CardNumbers
import com.devanandsb.ccmanager.domain.Issuers

/** What the camera saw on a card. Pure text parsing, so it's unit-tested without a camera. */
data class ScannedCard(val number: String?, val expiry: String?, val issuer: String? = null)

/** Lightweight line box used to reconstruct spatial row order from ML Kit OCR blocks. */
data class SpatialLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerY: Float get() = (top + bottom) / 2f
}

object CardText {
    // 4-4-4-4 (Visa/MC/RuPay), 4-6-5 (Amex), 4-6-4 (Diners), or a plain run; OCR may mix spaces, hyphens, or dots.
    private val numberRun = Regex("(?<!\\d)(\\d[\\d \\u00A0\\-·•.]{12,28}\\d)(?!\\d)")
    private val digitGroupLineRx = Regex("^[\\dOoDQIl|iSsGBbTgqZz\\[\\] \\u00A0\\-·•]{3,10}$")
    private val expiryRe = Regex("(?<![/\\-\\d])(0[1-9]|1[0-2])\\s?[/\\-]\\s?(\\d{2}|20\\d{2})(?![/\\-\\d])")
    private val ocrExpiryTokenRe = Regex("(?<![/\\-A-Za-z0-9])([0-9OoDQIl|][0-9OoDQIl|SBZ])\\s?[/\\-]\\s?([0-9OoDQIl|SBZ]{2}|2[0OoDQ][0-9OoDQIl|SBZ]{2})(?![/\\-A-Za-z0-9])")
    private val expiryCueRx = Regex("\\b(?:valid\\s*thru|good\\s*thru|valid\\s*to|expir(?:y|es)?|exp\\.?|thru|upto)\\b", RegexOption.IGNORE_CASE)
    private val issueCueRx = Regex("\\b(?:valid\\s*from|member\\s*since|since|issued|from)\\b", RegexOption.IGNORE_CASE)

    /** Common OCR slips on embossed/metallic digits. Only applied inside digit-looking runs. */
    private fun normalize(line: String) = buildString(line.length) {
        for (ch in line) {
            append(
                when (ch) {
                    'O', 'o', 'D', 'Q' -> '0'
                    'I', 'l', '|', 'i', '[', ']' -> '1'
                    'Z', 'z' -> '2'
                    'S', 's' -> '5'
                    'G', 'b' -> '6'
                    'T' -> '7'
                    'B' -> '8'
                    'g', 'q' -> '9'
                    '·', '•' -> ' '
                    else -> ch
                },
            )
        }
    }

    /**
     * Reconstructs visual reading order (top-to-bottom rows, left-to-right within each row)
     * from ML Kit [SpatialLine] boxes so split horizontal groups like `4111`, `2222`, `3333`, `4444`
     * merge cleanly even when ML Kit emits text blocks out of order.
     */
    fun reconstructRows(spatialLines: List<SpatialLine>): List<String> {
        if (spatialLines.isEmpty()) return emptyList()
        val sorted = spatialLines
            .filter { it.text.isNotBlank() }
            .sortedWith(compareBy<SpatialLine> { it.centerY }.thenBy { it.left })
        val rows = mutableListOf<MutableList<SpatialLine>>()
        for (line in sorted) {
            val lastRow = rows.lastOrNull()
            if (lastRow != null) {
                val rowAvgY = lastRow.map { it.centerY }.average().toFloat()
                val tol = maxOf(lastRow.maxOf { it.height }, line.height) * 0.55f
                if (kotlin.math.abs(line.centerY - rowAvgY) <= tol) {
                    lastRow += line
                    continue
                }
            }
            rows += mutableListOf(line)
        }
        return rows.map { row ->
            row.sortedBy { it.left }.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim()
        }.filter { it.isNotEmpty() }
    }

    fun parse(text: String): ScannedCard {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return parseLines(lines, fullText = text)
    }

    fun parseSpatial(spatialLines: List<SpatialLine>): ScannedCard {
        val rows = reconstructRows(spatialLines)
        val rawIndividualLines = spatialLines
            .sortedWith(compareBy<SpatialLine> { it.top }.thenBy { it.left })
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
        val combinedText = rows.joinToString("\n")
        val number = findCardNumber(rows) ?: findCardNumber(rawIndividualLines)
        val expiry = latestExpiry(combinedText) ?: latestExpiry(rawIndividualLines.joinToString("\n"))
        return ScannedCard(number, expiry, Issuers.detect(combinedText))
    }

    internal fun parseLines(lines: List<String>, fullText: String = lines.joinToString("\n")): ScannedCard {
        val number = findCardNumber(lines)
        val expiry = latestExpiry(fullText)
        return ScannedCard(number, expiry, Issuers.detect(fullText))
    }

    private fun findCardNumber(lines: List<String>): String? {
        if (lines.isEmpty()) return null
        // 1. Single visual row (standard horizontal cards: Visa/MC/RuPay 4-4-4-4, Amex 4-6-5, Diners 4-6-4)
        for (l in lines) {
            pickBestValid(extractValidFromLine(l))?.let { return it }
        }
        // 2. Vertical stacked cards (common in India: OneCard, Slice, Jupiter Edge+, Tata Neu, Axis Airtel, IDFC)
        //    e.g. 4 consecutive lines of 4 digits, or 3 consecutive lines of 4-6-5 / 4-6-4.
        val groupLines = lines.map { line ->
            val trimmed = line.trim()
            if (digitGroupLineRx.matches(trimmed)) {
                normalize(trimmed).filter(Char::isDigit).takeIf { it.length in 3..8 }
            } else {
                null
            }
        }
        for (start in groupLines.indices) {
            if (groupLines[start] == null) continue
            val buf = StringBuilder()
            for (end in start until minOf(start + 5, groupLines.size)) {
                val part = groupLines[end] ?: break
                buf.append(part)
                if (buf.length in 14..19) {
                    val candidate = buf.toString()
                    if (CardNumbers.luhnValid(candidate) && CardNumbers.detectNetwork(candidate) != null) {
                        return candidate
                    }
                } else if (buf.length > 19) {
                    break
                }
            }
        }
        // 3. Fallback: consecutive pair/triplet of rows joined with space (handles line-wrapped numbers)
        for (i in lines.indices) {
            val joined2 = lines.subList(i, minOf(i + 2, lines.size)).joinToString(" ")
            pickBestValid(extractValidFromLine(joined2))?.let { return it }
            if (i + 3 <= lines.size) {
                val joined3 = lines.subList(i, i + 3).joinToString(" ")
                pickBestValid(extractValidFromLine(joined3))?.let { return it }
            }
        }
        // 4. Last-resort full-frame join (handles fragmented single-block OCR)
        return pickBestValid(extractValidFromLine(lines.joinToString(" ")))
    }

    private fun extractValidFromLine(line: String): List<String> {
        val cleaned = line.replace('·', ' ').replace('•', ' ')
        val raw = numberRun.findAll(cleaned).map { it.value.filter(Char::isDigit) }.toList()
        val norm = numberRun.findAll(normalize(line)).map { it.value.filter(Char::isDigit) }.toList()
        return (raw + norm).distinct().filter { it.length in 14..19 && CardNumbers.luhnValid(it) }
    }

    private fun pickBestValid(valid: List<String>): String? {
        if (valid.isEmpty()) return null
        return valid.firstOrNull { isExpectedNetworkLength(it) }
            ?: valid.firstOrNull { CardNumbers.detectNetwork(it) != null }
            ?: valid.first()
    }

    private fun isExpectedNetworkLength(digits: String): Boolean = when (CardNumbers.detectNetwork(digits)) {
        "Amex" -> digits.length == 15
        "Diners" -> digits.length == 14 || digits.length == 16
        "Mastercard" -> digits.length == 16
        "Visa", "RuPay" -> digits.length == 16 || digits.length == 19
        else -> false
    }

    /** Cards show "valid from" and "valid thru"; prefers labeled expiry, ignores "valid from"/"member since", returns "MM/YY". */
    private fun latestExpiry(text: String): String? {
        data class ExpHit(val year: Int, val month: Int, val formatted: String, val isExpiryLabeled: Boolean, val isIssueLabeled: Boolean)

        val rawMatches = expiryRe.findAll(text).map { it.range to it.groupValues[1] + "/" + it.groupValues[2].takeLast(2) }.toList()
        val rawRanges = rawMatches.map { it.first }
        val ocrMatches = ocrExpiryTokenRe.findAll(text).mapNotNull { m ->
            if (rawRanges.any { r -> m.range.first <= r.last && m.range.last >= r.first }) return@mapNotNull null
            val normTok = normalize(m.groupValues[1]) + "/" + normalize(m.groupValues[2]).takeLast(2)
            val parsed = expiryRe.matchEntire(normTok) ?: return@mapNotNull null
            m.range to "${parsed.groupValues[1]}/${parsed.groupValues[2].takeLast(2)}"
        }.toList()

        val hits = (rawMatches + ocrMatches).mapNotNull { (range, mmYy) ->
            val mm = mmYy.substring(0, 2).toInt()
            val yy2 = mmYy.substring(3, 5).toInt()
            val fullYear = if (yy2 >= 80) 1900 + yy2 else 2000 + yy2
            if (fullYear !in 2015..2050) return@mapNotNull null
            val ctx = text.substring((range.first - 24).coerceAtLeast(0), range.first)
            val expMatch = expiryCueRx.findAll(ctx).lastOrNull()
            val issMatch = issueCueRx.findAll(ctx).lastOrNull()
            val isExp = expMatch != null && (issMatch == null || expMatch.range.last > issMatch.range.last)
            val isIss = issMatch != null && (expMatch == null || issMatch.range.last > expMatch.range.last)
            ExpHit(fullYear, mm, mmYy, isExp, isIss)
        }
        val pool = hits.filter { it.isExpiryLabeled }.ifEmpty { hits.filterNot { it.isIssueLabeled } }
        return pool.maxWithOrNull(compareBy({ it.year }, { it.month }))?.formatted
    }
}
