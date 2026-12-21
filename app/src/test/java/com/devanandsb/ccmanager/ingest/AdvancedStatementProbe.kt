package com.devanandsb.ccmanager.ingest

import com.devanandsb.ccmanager.statementparser.data.extractor.PdfBoxCoordinateExtractor
import com.devanandsb.ccmanager.statementparser.data.parser.BankPluginRegistry
import com.devanandsb.ccmanager.statementparser.data.parser.DynamicColumnDetector
import com.devanandsb.ccmanager.statementparser.data.parser.SummaryAndMathVerifier
import com.devanandsb.ccmanager.statementparser.data.parser.TransactionRowParser
import com.devanandsb.ccmanager.statementparser.domain.model.TextBlock
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Diagnostic tool to inspect the EXACT extracted text, block geometries, rows, and field evidence
 * for a failing statement, avoiding the guesswork of blindly changing parsing rules.
 *
 * Set environment variables or update `.env`:
 * STMT_PROBE = "Issuer|path.pdf|PASSWORD"
 * STMT_OUT = "output_directory"
 */
class AdvancedStatementProbe {

    private val detector = DynamicColumnDetector()
    private val rowParser = TransactionRowParser(detector)
    private val registry = BankPluginRegistry()
    private val verifier = SummaryAndMathVerifier()

    @Test
    fun probeAllDesktopStatements() {
        val out = File("/Users/devanand/Desktop/statement_debug").apply { mkdirs() }
        val desktop = File("/Users/devanand/Desktop")
        val pdfs = desktop.listFiles { f -> f.extension.lowercase() == "pdf" } ?: return
        
        for (file in pdfs) {
            val base = file.nameWithoutExtension.filter { it.isLetterOrDigit() }.take(24)
            println("Probing $base...")

            // 1. Extract raw blocks and rows (mimicking PdfBoxCoordinateExtractor)
            val captured = mutableListOf<TextBlock>()
            var rawText = ""
            var pwToUse = "deva1403" // try default password
            try {
                PDDocument.load(file, pwToUse).use { doc ->
                    val stripper = object : PDFTextStripper() {
                        private val pagePositions = mutableListOf<TextPosition>()
                        init { sortByPosition = true }

                        override fun startPage(page: PDPage) {
                            super.startPage(page)
                            pagePositions.clear()
                        }

                        override fun processTextPosition(text: TextPosition) {
                            super.processTextPosition(text)
                            val ch = text.unicode ?: return
                            if (ch.isEmpty()) return
                            pagePositions += text
                        }

                        override fun endPage(page: PDPage) {
                            super.endPage(page)
                            val sortedByY = pagePositions.sortedWith(compareBy<TextPosition> { it.yDirAdj }.thenBy { it.xDirAdj })
                            val yRows = mutableListOf<MutableList<TextPosition>>()
                            for (pos in sortedByY) {
                                val lastRow = yRows.lastOrNull()
                                if (lastRow != null && abs(lastRow[0].yDirAdj - pos.yDirAdj) <= 2.0f) {
                                    lastRow += pos
                                } else {
                                    yRows += mutableListOf(pos)
                                }
                            }
                            for (yRow in yRows) {
                                val sorted = yRow.sortedWith(compareBy<TextPosition> { it.xDirAdj }.thenBy { it.yDirAdj })
                                val deduped = ArrayList<TextPosition>(sorted.size)
                                for (pos in sorted) {
                                    val ch = pos.unicode ?: continue
                                    if (ch.isEmpty()) continue
                                    val dup = deduped.asReversed().take(4).any { prev ->
                                        prev.unicode == ch &&
                                            abs(prev.xDirAdj - pos.xDirAdj) <= 1.8f &&
                                            abs(prev.yDirAdj - pos.yDirAdj) <= 1.8f
                                    }
                                    if (!dup) deduped += pos
                                }
                                val chunks = mutableListOf<MutableList<TextPosition>>()
                                for (pos in deduped) {
                                    val cur = chunks.lastOrNull()
                                    if (cur == null) {
                                        chunks += mutableListOf(pos)
                                    } else {
                                        val prev = cur.last()
                                        val gap = pos.xDirAdj - (prev.xDirAdj + prev.widthDirAdj)
                                        val sw = prev.widthOfSpace.takeIf { it > 0f } ?: 3.5f
                                        if (gap <= maxOf(sw * 1.35f, 5.5f)) cur += pos else chunks += mutableListOf(pos)
                                    }
                                }
                                for (chunk in chunks) {
                                    val sb = StringBuilder()
                                    var prevEndX = chunk.first().xDirAdj
                                    for ((idx, pos) in chunk.withIndex()) {
                                        val ch = pos.unicode ?: continue
                                        if (idx > 0) {
                                            val gap = pos.xDirAdj - prevEndX
                                            val spaceWidth = pos.widthOfSpace.takeIf { it > 0f } ?: 3.5f
                                            if (gap > maxOf(spaceWidth * 0.42f, 1.4f) && !sb.endsWith(' ') && !ch.startsWith(' ')) {
                                                sb.append(' ')
                                            }
                                        }
                                        sb.append(ch)
                                        prevEndX = pos.xDirAdj + pos.widthDirAdj
                                    }
                                    val clean = PdfBoxCoordinateExtractor.cleanFauxBoldText(
                                        sb.toString().replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim()
                                    )
                                    if (clean.isBlank()) continue
                                    val first = chunk.first()
                                    val last = chunk.last()
                                    val startX = first.xDirAdj
                                    val endX = maxOf(last.xDirAdj + last.widthDirAdj, startX + 1f)
                                    val avgY = chunk.map { it.yDirAdj }.average().roundToInt()
                                    captured += TextBlock(
                                        text = clean,
                                        x = startX.roundToInt(),
                                        y = avgY,
                                        width = (endX - startX).roundToInt().coerceAtLeast(1),
                                        page = currentPageNo
                                    )
                                }
                            }
                        }
                    }
                    rawText = stripper.getText(doc)
                }
            } catch (e: Exception) {
                println("Skipping $base: ${e.message}")
                continue
            }

            val blocks = PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(captured)
            val rows = PdfBoxCoordinateExtractor.groupBlocksIntoRows(blocks)

            // 2. Extract Summary Evidence
            val page1Rows = rows.filter { it.firstOrNull()?.page == 1 }
            val initialSummary = verifier.extractSummary(page1Rows, rawText, rows)

            // 3. Extract Transactions & Verify
            val inferredYear = initialSummary.statementDate?.take(4)?.toIntOrNull()
                ?: initialSummary.paymentDueDate?.take(4)?.toIntOrNull()

            val layout = detector.detect(rows)
            val tabularTxns = if (layout != null) rowParser.parseRows(rows, layout, inferredYear) else emptyList()
            val txns = tabularTxns.ifEmpty { registry.parseFallback(rawText, rows) }
            val (reconciledSummary, math) = verifier.reconcileAndVerify(initialSummary, txns, page1Rows)
            
            // Check garbled matches
            val obfuscationRegex = Regex("(?:[`']*[A-Z0-9]+,)+[A-Z0-9]+\\.[A-Z0-9]+")
            val allMatches = obfuscationRegex.findAll(rawText).toList()
            val validMatches = allMatches.filter { match -> match.value.count { it.isLetter() } > 2 }

            // Dump Field Evidence and Math
            val parseDump = buildString {
                appendLine("=== SUMMARY EXTRACTION ===")
                appendLine("Bank Name: ${reconciledSummary.bankName}")
                appendLine("Card Last4: ${reconciledSummary.cardLast4Digits}")
                appendLine("Statement Date: ${reconciledSummary.statementDate}")
                appendLine("Due Date: ${reconciledSummary.paymentDueDate}")
                appendLine("Credit Limit: ${reconciledSummary.creditLimit}")
                appendLine("Opening Balance: ${reconciledSummary.openingBalance}")
                appendLine("Min Due: ${reconciledSummary.minimumAmountDue}")
                appendLine("Total Due: ${reconciledSummary.totalAmountDue}")
                
                appendLine("\n=== GARBLED DETECTION ===")
                appendLine("Total potential matches: ${allMatches.size}")
                appendLine("Valid obfuscated matches (>2 letters): ${validMatches.size}")
                validMatches.take(10).forEach { 
                    appendLine("Match: ${it.value}")
                }

                appendLine("\n=== MATH VERIFICATION ===")
                appendLine("Total Debits: ${math.totalDebits}")
                appendLine("Total Credits: ${math.totalCredits}")
                appendLine("Math Verified: ${math.isMathVerified}")
                if (!math.isMathVerified) {
                    appendLine("Discrepancy: ${math.discrepancyAmount}")
                }
                appendLine("\n=== TRANSACTIONS (${txns.size}) ===")
                txns.forEach { t ->
                    appendLine("${t.date} | ${t.type} | ${t.amount} | Page ${t.page} | ${t.description}")
                }
            }
            File(out, "$base.txt").writeText(parseDump)
        }
    }
}
