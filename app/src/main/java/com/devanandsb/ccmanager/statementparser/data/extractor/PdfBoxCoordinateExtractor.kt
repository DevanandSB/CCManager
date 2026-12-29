package com.devanandsb.ccmanager.statementparser.data.extractor

import android.content.Context
import android.net.Uri
import com.devanandsb.ccmanager.ingest.DigitGlyphDecoder
import com.devanandsb.ccmanager.ingest.GlyphBox
import com.devanandsb.ccmanager.ingest.Pdf
import com.devanandsb.ccmanager.ingest.SpanRoleModel
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.statementparser.data.cv.PdfVectorGeometryExtractor
import com.devanandsb.ccmanager.statementparser.data.cv.TinyCvTableDetector
import com.devanandsb.ccmanager.statementparser.domain.model.ColorSemantics
import com.devanandsb.ccmanager.statementparser.domain.model.PageGeometry
import com.devanandsb.ccmanager.statementparser.domain.model.TextBlock
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRenderingMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Thread-safe, one-time initializer for PdfBox-Android's font/encoding resources
 * and the offline [SpanRoleModel] classifier asset.
 */
object PdfBoxInitializer {
    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context) {
        if (initialized) {
            SpanRoleModel.ensureLoaded(context.applicationContext)
            DigitGlyphDecoder.ensureLoaded(context.applicationContext)
            return
        }
        synchronized(this) {
            if (!initialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                SpanRoleModel.ensureLoaded(context.applicationContext)
                DigitGlyphDecoder.ensureLoaded(context.applicationContext)
                initialized = true
            }
        }
    }
}

sealed interface PdfExtractionOutput {
    data class Blocks(
        val blocks: List<TextBlock>,
        val rows: List<List<TextBlock>>,
        val rawText: String,
        val pageCount: Int,
        val pageGeometries: List<PageGeometry> = emptyList(),
    ) : PdfExtractionOutput

    data class PasswordRequired(val incorrectAttempt: Boolean) : PdfExtractionOutput
    data class Error(val message: String) : PdfExtractionOutput
}

class PdfBoxCoordinateExtractor(
    private val context: Context,
) {
    suspend fun extract(uri: Uri, password: String? = null): PdfExtractionOutput =
        withContext(Dispatchers.IO) {
            PdfBoxInitializer.ensureInitialized(context)

            val stream = try {
                context.contentResolver.openInputStream(uri)
            } catch (e: Exception) {
                return@withContext PdfExtractionOutput.Error(
                    e.message ?: "Unable to open selected PDF file.",
                )
            } ?: return@withContext PdfExtractionOutput.Error("Unable to open selected PDF file.")

            var bytes: ByteArray? = null
            try {
                val pdfBytes = stream.use { input ->
                    SecurityGuard.readBytesBounded(input, 20_000_000, "PDF")
                }
                bytes = pdfBytes
                PDDocument.load(pdfBytes, password.orEmpty()).use { document ->
                    val capturedBlocks = mutableListOf<TextBlock>()
                    val pageGeometries = mutableListOf<PageGeometry>()
                    var droppedInvisible = false
                    var decodedCipher = false
                    val stripper = object : PDFTextStripper() {
                        private val visiblePositions = mutableListOf<PositionedGlyph>()
                        private val invisiblePositions = mutableListOf<PositionedGlyph>()

                        init {
                            sortByPosition = true
                            // PDFTextStripper does not register color or text-rendering-mode operators by default;
                            // without these, nonStrokingColor stays black and 3 Tr invisible decoy text isn't detected.
                            addOperator(SetNonStrokingColorSpace())
                            addOperator(SetNonStrokingColor())
                            addOperator(SetNonStrokingColorN())
                            addOperator(SetNonStrokingDeviceGrayColor())
                            addOperator(SetNonStrokingDeviceRGBColor())
                            addOperator(SetNonStrokingDeviceCMYKColor())
                            addOperator(SetTextRenderingMode())
                        }

                        override fun startPage(page: PDPage) {
                            super.startPage(page)
                            visiblePositions.clear()
                            invisiblePositions.clear()
                        }

                        override fun processTextPosition(text: TextPosition) {
                            super.processTextPosition(text)
                            val ch = text.unicode ?: return
                            if (ch.isEmpty()) return
                            val colorRgb = runCatching {
                                val c = graphicsState.nonStrokingColor
                                if (!c.isPattern) c.toRGB() and 0xFFFFFF else null
                            }.getOrElse {
                                runCatching {
                                    ColorSemantics.rgbFromComponents(graphicsState.nonStrokingColor.components)
                                }.getOrNull()
                            }
                            val isBold = runCatching {
                                ColorSemantics.isBoldFontName(text.font?.name) ||
                                    (text.font?.fontDescriptor?.fontWeight ?: 0f) >= 600f
                            }.getOrDefault(false)
                            val fontSizePt = text.fontSizeInPt.takeIf { it > 0f } ?: text.heightDir.coerceAtLeast(0f)
                            val pg = PositionedGlyph(
                                pos = text,
                                textColorRgb = colorRgb,
                                isBold = isBold,
                                fontSizePt = fontSizePt,
                                unicodeOverride = ch,
                                font = text.font,
                                charCode = text.characterCodes.firstOrNull() ?: -1,
                            )
                            val isInvisible = runCatching {
                                graphicsState.textState.renderingMode == RenderingMode.NEITHER
                            }.getOrDefault(false)
                            if (isInvisible) {
                                invisiblePositions += pg
                            } else {
                                visiblePositions += pg
                            }
                        }

                        override fun endPage(page: PDPage) {
                            super.endPage(page)
                            val activePositions = if (visiblePositions.isNotEmpty()) {
                                if (invisiblePositions.isNotEmpty()) droppedInvisible = true
                                visiblePositions
                            } else {
                                invisiblePositions
                            }
                            val resolvedPositions = decodeCipherPositions(activePositions) { decodedCipher = true }
                            val geo = PdfVectorGeometryExtractor.extractPageGeometry(page, currentPageNo)
                            val rawPageBlocks = buildPageBlocks(currentPageNo, resolvedPositions)
                            val taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(rawPageBlocks, geo.boxes)
                            val enrichedTables = geo.tables.map { table ->
                                if (table.hasRuledLines && table.columnBounds.isEmpty()) {
                                    TinyCvTableDetector.inferColumnsFromBlocks(table, taggedBlocks)
                                } else table
                            }
                            pageGeometries += geo.copy(tables = enrichedTables)
                            capturedBlocks += taggedBlocks
                        }
                    }

                    val strippedRawText = stripper.getText(document)
                    val dedupedBlocks = deduplicateOverlappingBlocks(capturedBlocks)
                    val rows = groupBlocksIntoRows(dedupedBlocks)
                    val finalRawText = if (droppedInvisible || decodedCipher) {
                        rows.joinToString("\n") { row -> row.joinToString(" ") { it.text } }
                    } else strippedRawText
                    PdfExtractionOutput.Blocks(
                        blocks = dedupedBlocks,
                        rows = rows,
                        rawText = finalRawText,
                        pageCount = document.numberOfPages,
                        pageGeometries = pageGeometries,
                    )
                }
            } catch (_: InvalidPasswordException) {
                PdfExtractionOutput.PasswordRequired(incorrectAttempt = !password.isNullOrEmpty())
            } catch (_: SecurityException) {
                PdfExtractionOutput.Error("PDF file exceeds maximum supported size.")
            } catch (e: OutOfMemoryError) {
                PdfExtractionOutput.Error("PDF file is too large to process on device.")
            } catch (_: Exception) {
                PdfExtractionOutput.Error("Couldn't read this PDF file.")
            } finally {
                bytes?.fill(0)
            }
        }

    private data class PositionedGlyph(
        val pos: TextPosition,
        val textColorRgb: Int?,
        val isBold: Boolean,
        val fontSizePt: Float,
        val unicodeOverride: String,
        val font: PDFont?,
        val charCode: Int,
    )

    private fun decodeCipherPositions(
        positions: List<PositionedGlyph>,
        onDecoded: () -> Unit,
    ): List<PositionedGlyph> {
        if (positions.isEmpty() || !DigitGlyphDecoder.isLoaded()) return positions
        val entries = positions.map { pg ->
            val t = pg.pos
            val sw = t.widthOfSpace.takeIf { it > 0f } ?: 3.5f
            Triple(
                GlyphBox(
                    x = t.xDirAdj,
                    endX = t.xDirAdj + t.widthDirAdj,
                    y = t.yDirAdj,
                    spaceWidth = sw,
                    text = pg.unicodeOverride,
                    height = t.heightDir.takeIf { it > 0f } ?: 0f,
                    textColorRgb = pg.textColorRgb,
                    isBold = pg.isBold,
                    fontSizePt = pg.fontSizePt,
                ),
                pg.font,
                pg.charCode,
            )
        }
        val (decodedGlyphs, changed) = Pdf.decodeCipherFontsOnAndroid(entries)
        if (!changed) return positions
        onDecoded()
        return positions.indices.map { i -> positions[i].copy(unicodeOverride = decodedGlyphs[i].text) }
    }

    private fun buildPageBlocks(pageNo: Int, positions: List<PositionedGlyph>): List<TextBlock> {
        if (positions.isEmpty()) return emptyList()
        val sortedByY = positions.sortedWith(compareBy<PositionedGlyph> { it.pos.yDirAdj }.thenBy { it.pos.xDirAdj })
        val yRows = mutableListOf<MutableList<PositionedGlyph>>()
        for (glyph in sortedByY) {
            val lastRow = yRows.lastOrNull()
            if (lastRow != null && abs(lastRow[0].pos.yDirAdj - glyph.pos.yDirAdj) <= 2.0f) {
                lastRow += glyph
            } else {
                yRows += mutableListOf(glyph)
            }
        }
        val out = mutableListOf<TextBlock>()
        for (row in yRows) {
            val dedupedPositions = deduplicateGlyphPositions(row)
            val chunks = splitIntoVisualChunks(dedupedPositions)
            val rowBlocks = mutableListOf<TextBlock>()
            for (chunk in chunks) {
                val chunkText = cleanFauxBoldText(buildChunkString(chunk))
                if (chunkText.isBlank()) continue
                val first = chunk.first().pos
                val last = chunk.last().pos
                val startX = first.xDirAdj
                val endX = maxOf(last.xDirAdj + last.widthDirAdj, startX + 1f)
                val avgY = chunk.map { it.pos.yDirAdj }.average().roundToInt()
                var chunkColor: Int? = null
                var chunkBold = false
                var chunkFontSize = 0f
                var chunkHeight = 0f
                for (g in chunk) {
                    chunkColor = ColorSemantics.mergeAmountTextColor(chunkColor, g.textColorRgb)
                    if (g.isBold) chunkBold = true
                    if (g.fontSizePt > chunkFontSize) chunkFontSize = g.fontSizePt
                    val h = g.pos.heightDir
                    if (h > chunkHeight) chunkHeight = h
                }
                val effHeight = (if (chunkHeight > 0f) chunkHeight else chunkFontSize).roundToInt()
                rowBlocks += TextBlock(
                    text = chunkText,
                    x = startX.roundToInt(),
                    y = avgY,
                    width = (endX - startX).roundToInt().coerceAtLeast(1),
                    page = pageNo,
                    height = effHeight,
                    textColorRgb = chunkColor,
                    isBold = chunkBold,
                    fontSizePt = chunkFontSize,
                )
            }
            out += mergeAtomicAmountBlocks(rowBlocks)
        }
        return mergeSubscriptDecimalBlocks(out)
    }

    /**
     * Merges lowered smaller-font decimal tails (e.g. `₹4,952` at 18pt + `.00` at 12pt shifted 3..8pt lower).
     */
    private fun mergeSubscriptDecimalBlocks(blocks: List<TextBlock>): List<TextBlock> {
        if (blocks.size < 2) return blocks
        val decimalTailRx = Regex("^\\.\\d{1,2}$")
        val pureIntRx = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*$", RegexOption.IGNORE_CASE)
        val consumed = BooleanArray(blocks.size)
        val out = ArrayList<TextBlock>(blocks.size)
        for (i in blocks.indices) {
            if (consumed[i]) continue
            var cur = blocks[i]
            val ct = cur.text.trim()
            if (pureIntRx.matches(ct)) {
                for (j in (i + 1) until blocks.size) {
                    if (consumed[j]) continue
                    val cand = blocks[j]
                    val dy = cand.y - cur.y
                    if (dy > 9) break
                    if (dy < 2) continue
                    val nt = cand.text.trim()
                    val gap = cand.x - cur.xEnd
                    val smallerFont = cur.fontSizePt <= 0f || cand.fontSizePt <= 0f || cand.fontSizePt <= cur.fontSizePt * 0.92f
                    if (decimalTailRx.matches(nt) && gap in -3..8 && smallerFont) {
                        cur = cur.copy(
                            text = "$ct$nt",
                            width = (cand.xEnd - cur.x).coerceAtLeast(cur.width),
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
     * Reassembles currency prefixes (`₹`, `Rs.`, `INR`, `` ` ``, `-`), split decimals (`.00`),
     * and trailing `CR`/`DR`/`C`/`D` flags that PDF spacing split into sibling [TextBlock]s.
     */
    private fun mergeAtomicAmountBlocks(rowBlocks: List<TextBlock>): List<TextBlock> {
        if (rowBlocks.size < 2) return rowBlocks
        val curPrefixRx = Regex("^(?:[+\\-−–]|₹|Rs\\.?|INR|USD|EUR|GBP|\\$|€|£|`|\uFFFD)$", RegexOption.IGNORE_CASE)
        val numericStartRx = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?$", RegexOption.IGNORE_CASE)
        val decimalTailRx = Regex("^\\.\\d{1,2}$")
        val pureIntRx = Regex("^[+\\-−–]?\\s*(?:[₹$`€£]|Rs\\.?|INR)?\\s*\\d[\\d,]*$", RegexOption.IGNORE_CASE)
        val crDrSuffixRx = Regex("^\\(?\\s*(?:Cr|Dr)\\.?\\s*\\)?$", RegexOption.IGNORE_CASE)
        val singleFlagRx = Regex("^[CD]$")
        val hasDecimalOrCurRx = Regex("(?:\\.\\d{2}|[₹$`€£]|Rs\\.?|INR)\\s*$", RegexOption.IGNORE_CASE)

        val out = ArrayList<TextBlock>(rowBlocks.size)
        var i = 0
        while (i < rowBlocks.size) {
            var cur = rowBlocks[i]
            while (i + 1 < rowBlocks.size) {
                val next = rowBlocks[i + 1]
                val gap = next.x - cur.xEnd
                val ct = cur.text.trim()
                val nt = next.text.trim()
                val mergeCurrency = curPrefixRx.matches(ct) && numericStartRx.matches(nt) && gap in -3..22
                val mergeDecimal = pureIntRx.matches(ct) && decimalTailRx.matches(nt) && gap in -3..8
                val mergeCrDr = numericStartRx.matches(ct) && crDrSuffixRx.matches(nt) && gap in -3..28
                val mergeSingleFlag = numericStartRx.matches(ct) &&
                    (ct.contains('.') || hasDecimalOrCurRx.containsMatchIn(ct)) &&
                    singleFlagRx.matches(nt) && gap in -3..22
                if (mergeCurrency || mergeDecimal || mergeCrDr || mergeSingleFlag) {
                    val sep = if (mergeDecimal || (ct.length == 1 && ct in setOf("₹", "`", "$", "€", "£", "-", "+", "−", "–"))) "" else " "
                    cur = cur.copy(
                        text = "$ct$sep$nt",
                        width = (next.xEnd - cur.x).coerceAtLeast(cur.width),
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

    private fun deduplicateGlyphPositions(positions: List<PositionedGlyph>): List<PositionedGlyph> {
        if (positions.size <= 1) return positions
        val sorted = positions.sortedWith(compareBy<PositionedGlyph> { it.pos.xDirAdj }.thenBy { it.pos.yDirAdj })
        val result = ArrayList<PositionedGlyph>(sorted.size)
        for (glyph in sorted) {
            val pos = glyph.pos
            val ch = glyph.unicodeOverride
            if (ch.isEmpty()) continue
            val maxDx = minOf(2.5f, maxOf(1.8f, pos.widthDirAdj * 0.55f))
            val isDuplicate = result.asReversed().take(4).any { prev ->
                prev.unicodeOverride == ch &&
                    abs(prev.pos.xDirAdj - pos.xDirAdj) <= maxDx &&
                    abs(prev.pos.yDirAdj - pos.yDirAdj) <= 1.8f
            }
            if (!isDuplicate) result += glyph
        }
        return result
    }

    private fun splitIntoVisualChunks(positions: List<PositionedGlyph>): List<List<PositionedGlyph>> {
        if (positions.isEmpty()) return emptyList()
        val chunks = mutableListOf<MutableList<PositionedGlyph>>()
        for (glyph in positions) {
            val currentChunk = chunks.lastOrNull()
            if (currentChunk == null) {
                chunks += mutableListOf(glyph)
            } else {
                val prev = currentChunk.last().pos
                val prevEndX = prev.xDirAdj + prev.widthDirAdj
                val gap = glyph.pos.xDirAdj - prevEndX
                val spaceWidth = prev.widthOfSpace.takeIf { it > 0f } ?: 3.5f
                val columnGapThreshold = maxOf(spaceWidth * 1.35f, 5.5f)
                if (gap <= columnGapThreshold) {
                    currentChunk += glyph
                } else {
                    chunks += mutableListOf(glyph)
                }
            }
        }
        return chunks
    }

    private fun buildChunkString(chunk: List<PositionedGlyph>): String {
        val sb = StringBuilder()
        var prevEndX = chunk.first().pos.xDirAdj
        for ((index, glyph) in chunk.withIndex()) {
            val pos = glyph.pos
            val ch = glyph.unicodeOverride
            if (ch.isEmpty()) continue
            if (index > 0) {
                val gap = pos.xDirAdj - prevEndX
                val spaceWidth = pos.widthOfSpace.takeIf { it > 0f } ?: 3.5f
                if (gap > maxOf(spaceWidth * 0.42f, 1.4f) &&
                    !sb.endsWith(' ') &&
                    !ch.startsWith(' ')
                ) {
                    sb.append(' ')
                }
            }
            sb.append(ch)
            prevEndX = pos.xDirAdj + pos.widthDirAdj
        }
        return sb.toString()
            .replace('\u00A0', ' ')
            .replace(Regex("[ \t]+"), " ")
            .trim()
    }

    companion object {
        private val DOUBLED_WORD_RX = Regex("\\b[A-Za-z0-9₹.,/\\-]{4,}\\b")

        /**
         * Groups blocks on each page into visual rows where `abs(blockA.y - blockB.y) <= 4` points
         * and sorts blocks within every row left-to-right by `x`.
         */
        fun groupBlocksIntoRows(
            blocks: List<TextBlock>,
            yTolerance: Int = 3,
        ): List<List<TextBlock>> {
            if (blocks.isEmpty()) return emptyList()
            val cleanBlocks = deduplicateOverlappingBlocks(blocks)
            val allRows = mutableListOf<List<TextBlock>>()

            val byPage = cleanBlocks.groupBy { it.page }.toSortedMap()
            for ((_, pageBlocks) in byPage) {
                val sorted = pageBlocks.sortedWith(compareBy<TextBlock> { it.y }.thenBy { it.x })
                val rows = mutableListOf<MutableList<TextBlock>>()
                for (block in sorted) {
                    val lastRow = rows.lastOrNull()
                    val fitsLastRow = if (lastRow == null) false else {
                        val ref = lastRow[0]
                        if (abs(ref.y - block.y) <= yTolerance) {
                            true
                        } else {
                            // Align 2-line wrapped OCR blocks (tall bounding box whose top edge sits
                            // higher than sibling single-line date/amount cells) by vertical center.
                            val refH = ref.height.coerceAtLeast(0)
                            val blkH = block.height.coerceAtLeast(0)
                            val refCenter = ref.y + refH / 2f
                            val blkCenter = block.y + blkH / 2f
                            yTolerance >= 5 &&
                                refH > 0 && blkH > 0 &&
                                maxOf(refH, blkH) >= 16 &&
                                minOf(refH, blkH) <= 13 &&
                                abs(refCenter - blkCenter) <= yTolerance
                        }
                    }
                    if (fitsLastRow) {
                        lastRow!!.add(block)
                    } else {
                        rows += mutableListOf(block)
                    }
                }
                for (row in rows) {
                    row.sortBy { it.x }
                    allRows += row.toList()
                }
            }
            return allRows
        }

        /**
         * Removes overlapping faux-bold duplicate blocks at near-identical `(page, x, y)` coordinates
         * and cleans doubled-character runs like `"CCRREEDDIITT"` -> `"CREDIT"`.
         */
        fun deduplicateOverlappingBlocks(blocks: List<TextBlock>): List<TextBlock> {
            if (blocks.isEmpty()) return emptyList()
            val sorted = blocks.sortedWith(
                compareBy<TextBlock> { it.page }.thenBy { it.y }.thenBy { it.x },
            )
            val out = ArrayList<TextBlock>(sorted.size)
            for (raw in sorted) {
                val cleanedText = cleanFauxBoldText(raw.text)
                if (cleanedText.isBlank()) continue
                val candidate = if (cleanedText == raw.text) raw else raw.copy(text = cleanedText)
                val duplicate = out.asReversed().take(8).any { prev ->
                    prev.page == candidate.page &&
                        abs(prev.y - candidate.y) <= 2 &&
                        abs(prev.x - candidate.x) <= 2 &&
                        prev.text.equals(candidate.text, ignoreCase = false)
                }
                if (!duplicate) out += candidate
            }
            return out
        }

        /**
         * Collapses faux-bold double-rendered words such as `"CCRREEDDIITT"` -> `"CREDIT"`
         * or `"11,,224499..5500"` -> `"1,249.50"` without altering normal English double letters
         * like `"BILL"`, `"FEE"`, or `"COFFEE"`.
         */
        fun cleanFauxBoldText(input: String): String {
            val normalizedRupee = input
                .replace(Regex("[\uE000-\uF8FF](?=\\s*\\d)"), "₹")
                .replace(Regex("(^|\\s)`(?=\\s*\\d)"), "$1₹")
            if (normalizedRupee.length < 4) return normalizedRupee.trim()
            return DOUBLED_WORD_RX.replace(normalizedRupee) { match ->
                val token = match.value
                if (isEveryCharDoubled(token)) {
                    buildString(token.length / 2) {
                        var i = 0
                        while (i < token.length) {
                            append(token[i])
                            i += 2
                        }
                    }
                } else {
                    token
                }
            }.replace(Regex("[ \t]+"), " ").trim()
        }

        private fun isEveryCharDoubled(token: String): Boolean {
            if (token.length < 4 || token.length % 2 != 0) return false
            var i = 0
            while (i < token.length) {
                if (token[i] != token[i + 1]) return false
                i += 2
            }
            // Guard against legitimate symmetric numeric strings like "2002" (already fails pair check)
            // or "1100": require at least 3 distinct character transitions or alphabetic letters.
            val hasLetters = token.any { it.isLetter() }
            if (hasLetters) return true
            val collapsed = buildString {
                var j = 0
                while (j < token.length) {
                    append(token[j])
                    j += 2
                }
            }
            return collapsed.contains('.') || collapsed.contains(',') || collapsed.length >= 4
        }
    }
}
