package com.devanandsb.ccmanager.ingest

import android.content.Context
import com.devanandsb.ccmanager.statementparser.data.cv.PdfVectorGeometryExtractor
import com.devanandsb.ccmanager.statementparser.data.cv.TinyCvTableDetector
import com.devanandsb.ccmanager.statementparser.data.extractor.MlKitOcrFallbackExtractor
import com.devanandsb.ccmanager.statementparser.data.extractor.PdfExtractionOutput
import com.devanandsb.ccmanager.statementparser.domain.model.ColorSemantics
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.security.MessageDigest

object Pdf {
    @Volatile private var ready = false

    fun init(context: Context) {
        if (!ready) synchronized(this) {
            if (!ready) {
                PDFBoxResourceLoader.init(context.applicationContext)
                SpanRoleModel.ensureLoaded(context.applicationContext)
                ready = true
            }
        }
    }

    sealed interface Result {
        data class Text(val text: String, val pages: List<PageLayout> = emptyList()) : Result
        data object Locked : Result
        data class Failed(val reason: String) : Result
    }

    /** Tries no password, then each candidate, in memory. The PDF is never written to disk. */
    fun extract(bytes: ByteArray, candidates: List<String>): Result {
        for (pw in (listOf("") + candidates).distinct()) {
            try {
                PDDocument.load(bytes, pw).use { doc ->
                    val pages = mutableListOf<PageLayout>()
                    val stripper = object : PDFTextStripper() {
                        private val pageGlyphs = mutableListOf<GlyphBox>()

                        init {
                            sortByPosition = true
                            // PDFTextStripper does not register color operators by default;
                            // without these, graphicsState.nonStrokingColor stays black (#000000).
                            addOperator(SetNonStrokingColorSpace())
                            addOperator(SetNonStrokingColor())
                            addOperator(SetNonStrokingColorN())
                            addOperator(SetNonStrokingDeviceGrayColor())
                            addOperator(SetNonStrokingDeviceRGBColor())
                            addOperator(SetNonStrokingDeviceCMYKColor())
                        }

                        override fun startPage(page: PDPage) {
                            super.startPage(page)
                            pageGlyphs.clear()
                        }

                        override fun processTextPosition(text: TextPosition) {
                            super.processTextPosition(text)
                            val ch = text.unicode ?: return
                            if (ch.isEmpty()) return
                            val x = text.xDirAdj
                            val w = text.widthDirAdj
                            val y = text.yDirAdj
                            val sw = text.widthOfSpace.takeIf { it > 0f } ?: 3.5f
                            val h = text.heightDir.takeIf { it > 0f } ?: 0f
                            val fontSizePt = text.fontSizeInPt.takeIf { it > 0f } ?: h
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
                            pageGlyphs.add(
                                GlyphBox(
                                    x = x,
                                    endX = x + w,
                                    y = y,
                                    spaceWidth = sw,
                                    text = ch,
                                    height = h,
                                    textColorRgb = colorRgb,
                                    isBold = isBold,
                                    fontSizePt = fontSizePt,
                                ),
                            )
                        }

                        override fun endPage(page: PDPage) {
                            super.endPage(page)
                            val box = page.cropBox ?: page.mediaBox
                            val rotation = ((page.rotation % 360) + 360) % 360
                            val rawW = box?.width ?: 595f
                            val rawH = box?.height ?: 842f
                            val pageW = if (rotation == 90 || rotation == 270) rawH else rawW
                            val pageH = if (rotation == 90 || rotation == 270) rawW else rawH
                            val geo = PdfVectorGeometryExtractor.extractPageGeometry(page, currentPageNo)
                            val rawSpans = PageLayoutBuilder.buildSpans(currentPageNo, pageGlyphs)
                            val taggedSpans = TinyCvTableDetector.assignSpansToBoxes(rawSpans, geo.boxes)
                            val enrichedTables = geo.tables.map { table ->
                                if (table.hasRuledLines && table.columnBounds.isEmpty()) {
                                    TinyCvTableDetector.inferColumnsFromSpans(table, taggedSpans)
                                } else table
                            }
                            pages += PageLayout(
                                page = currentPageNo,
                                width = pageW,
                                height = pageH,
                                spans = taggedSpans,
                                boxes = geo.boxes,
                                tables = enrichedTables,
                                hasEmbeddedImages = geo.hasEmbeddedImages,
                            )
                        }
                    }
                    val text = stripper.getText(doc)
                    return Result.Text(text, pages)
                }
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: Exception) {
                return Result.Failed("Couldn't read the PDF file")
            } catch (_: OutOfMemoryError) {
                return Result.Failed("PDF too large")
            }
        }
        return Result.Locked
    }

    /**
     * Extracts vector text + vector/CV coordinates via PDFBox and automatically falls back to
     * offline CV + ML Kit OCR when a PDF is scanned, rasterized, sparse, garbled-CMap, or hybrid
     * (e.g. Page 1 vector text + Page 2+ scanned transaction images).
     *
     * On hybrid PDFs, only the sparse/image pages are rendered and OCR'd to stay fast and
     * memory-safe on 2GB RAM devices.
     */
    suspend fun extractWithOcrFallback(
        context: Context,
        bytes: ByteArray,
        candidates: List<String>,
        hasExplicitAttempt: Boolean = false,
    ): Result {
        val vectorResult = extract(bytes, candidates)
        if (vectorResult !is Result.Text) return vectorResult

        val p1 = vectorResult.pages.firstOrNull { it.page == 1 } ?: vectorResult.pages.firstOrNull()
        val p1Text = p1?.spans?.joinToString(" ") { it.text }.orEmpty()
        val p1HasData = p1 != null && p1.spans.any { s ->
            s.text.any(Char::isDigit) &&
                (Text.signedHeaderAmounts(s.text).isNotEmpty() || Text.dateTokens(s.text).isNotEmpty())
        }
        val p1MissingLabels = p1 != null && MlKitOcrFallbackExtractor.hasMissingBillingLabels(p1Text, p1HasData)
        val garbledPages = vectorResult.pages.asSequence()
            .filter { page ->
                val txt = page.spans.joinToString(" ") { it.text }
                MlKitOcrFallbackExtractor.isTextGarbled(txt)
            }
            .map { it.page }
            .toSet()

        val spanCount = vectorResult.pages.sumOf { it.spans.size }
        val baseFullOcrNeeded = spanCount == 0 ||
            vectorResult.text.count { it.isLetterOrDigit() } < 120 ||
            (!p1HasData && garbledPages.isEmpty())
        val hybridImagePages = detectHybridImagePagesWithoutText(vectorResult.pages, p1HasData)
        val targetedSet = buildSet {
            addAll(hybridImagePages)
            addAll(garbledPages)
            if (p1MissingLabels) add(1)
        }
        val fullOcrNeeded = baseFullOcrNeeded ||
            (targetedSet.size >= vectorResult.pages.size && vectorResult.pages.isNotEmpty()) ||
            (garbledPages.isEmpty() && MlKitOcrFallbackExtractor.isTextGarbled(vectorResult.text))

        if (!fullOcrNeeded && targetedSet.isEmpty()) {
            return vectorResult
        }

        // Only rasterize the exact pages that need OCR on hybrid/garbled/vector-outline PDFs (fast & 2GB-RAM safe).
        val targetedPages = if (!fullOcrNeeded) targetedSet else null
        val ocrOut = MlKitOcrFallbackExtractor(context.applicationContext)
            .extractFromBytes(
                bytes = bytes,
                passwordCandidates = candidates,
                hadExplicitAttempt = hasExplicitAttempt,
                pagesToOcr = targetedPages,
            )
        return when (ocrOut) {
            is PdfExtractionOutput.Blocks -> {
                val vecAlnum = vectorResult.text.count { it.isLetterOrDigit() }
                val ocrAlnum = ocrOut.rawText.count { it.isLetterOrDigit() }
                if (ocrOut.blocks.isNotEmpty() && (targetedPages != null || ocrAlnum > vecAlnum || !p1HasData || p1MissingLabels || MlKitOcrFallbackExtractor.isTextGarbled(vectorResult.text))) {
                    val ocrPages = MlKitOcrFallbackExtractor.toPageLayouts(ocrOut)
                    if (targetedPages != null) {
                        mergeHybridOcrPages(vectorResult, ocrPages, targetedPages)
                    } else {
                        Result.Text(ocrOut.rawText, ocrPages)
                    }
                } else {
                    vectorResult
                }
            }
            is PdfExtractionOutput.PasswordRequired -> if (vectorResult.text.isBlank()) Result.Locked else vectorResult
            is PdfExtractionOutput.Error -> vectorResult
        }
    }

    private fun detectHybridImagePagesWithoutText(
        pages: List<PageLayout>,
        p1HasData: Boolean,
    ): Set<Int> = pages.asSequence()
        .filter { page ->
            val textLen = page.spans.sumOf { span -> span.text.length }
            val isSparseLaterImage = page.page > 1 &&
                page.hasEmbeddedImages &&
                textLen < MlKitOcrFallbackExtractor.HYBRID_PAGE_VECTOR_TEXT_LIMIT
            val isEmptyPage1Image = page.page == 1 && page.hasEmbeddedImages && !p1HasData
            isSparseLaterImage || isEmptyPage1Image
        }
        .map { it.page }
        .toSet()

    private fun mergeHybridOcrPages(
        vectorResult: Result.Text,
        ocrPages: List<PageLayout>,
        hybridImagePages: Set<Int>,
    ): Result.Text {
        val ocrByPage = ocrPages.associateBy { it.page }
        val replacedActually = mutableSetOf<Int>()
        val mergedPages = vectorResult.pages.map { vectorPage ->
            val ocrPage = ocrByPage[vectorPage.page]
            if (vectorPage.page in hybridImagePages && ocrPage != null && ocrPage.spans.isNotEmpty()) {
                replacedActually += vectorPage.page
                // Keep real PDF vector boxes/tables if bitmap OCR didn't emit richer geometry,
                // and re-tag OCR spans against those exact vector boxes.
                val mergedBoxes = ocrPage.boxes.ifEmpty { vectorPage.boxes }
                val mergedTables = ocrPage.tables.ifEmpty { vectorPage.tables }
                val taggedSpans = if (mergedBoxes.isNotEmpty()) {
                    TinyCvTableDetector.assignSpansToBoxes(ocrPage.spans, mergedBoxes)
                } else {
                    ocrPage.spans
                }
                ocrPage.copy(
                    spans = taggedSpans,
                    boxes = mergedBoxes,
                    tables = mergedTables,
                    hasEmbeddedImages = vectorPage.hasEmbeddedImages,
                )
            } else {
                vectorPage
            }
        }
        if (replacedActually.isEmpty()) return vectorResult
        // Rebuild full text from merged pages so replaced garbled/label-less vector pages never linger in rawText.
        val combinedText = buildTextFromPages(mergedPages)
        return Result.Text(combinedText, mergedPages)
    }

    private fun buildTextFromPages(pages: List<PageLayout>): String = buildString {
        for (page in pages.sortedBy { it.page }) {
            val rows = page.spans.sortedWith(compareBy<TextSpan> { it.y }.thenBy { it.x })
                .fold(mutableListOf<MutableList<TextSpan>>()) { acc, span ->
                    val last = acc.lastOrNull()
                    if (last != null && kotlin.math.abs(last[0].y - span.y) <= 4.5f) {
                        last += span
                    } else {
                        acc += mutableListOf(span)
                    }
                    acc
                }
            for (row in rows) {
                row.sortBy { it.x }
                appendLine(row.joinToString(" ") { it.text })
            }
        }
    }

    /**
     * Secondary recovery pass invoked only when vector parsing produced zero transactions despite
     * a positive Total Amount Due (or failed accounting math) on a PDF containing embedded images.
     * Rasterizes ONLY [pagesToOcr] so it stays fast and memory-safe on 2GB RAM devices.
     */
    suspend fun recoverImagePagesWithOcr(
        context: Context,
        bytes: ByteArray,
        candidates: List<String>,
        baseText: String,
        basePages: List<PageLayout>,
        pagesToOcr: Set<Int>,
        hasExplicitAttempt: Boolean = false,
    ): Result.Text? {
        if (pagesToOcr.isEmpty()) return null
        val ocrOut = MlKitOcrFallbackExtractor(context.applicationContext)
            .extractFromBytes(
                bytes = bytes,
                passwordCandidates = candidates,
                hadExplicitAttempt = hasExplicitAttempt,
                pagesToOcr = pagesToOcr,
            )
        if (ocrOut !is PdfExtractionOutput.Blocks || ocrOut.blocks.isEmpty()) return null
        val ocrPages = MlKitOcrFallbackExtractor.toPageLayouts(ocrOut)
        return mergeHybridOcrPages(
            vectorResult = Result.Text(baseText, basePages),
            ocrPages = ocrPages,
            hybridImagePages = pagesToOcr,
        )
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
