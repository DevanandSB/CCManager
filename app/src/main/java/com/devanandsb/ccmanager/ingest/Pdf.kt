package com.devanandsb.ccmanager.ingest

import android.content.Context
import com.devanandsb.ccmanager.statementparser.data.cv.PdfVectorGeometryExtractor
import com.devanandsb.ccmanager.statementparser.data.cv.TinyCvTableDetector
import com.devanandsb.ccmanager.statementparser.data.extractor.MlKitOcrFallbackExtractor
import com.devanandsb.ccmanager.statementparser.data.extractor.PdfExtractionOutput
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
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
                            pageGlyphs.add(GlyphBox(x, x + w, y, sw, ch, h))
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
                            pages += PageLayout(
                                page = currentPageNo,
                                width = pageW,
                                height = pageH,
                                spans = taggedSpans,
                                boxes = geo.boxes,
                                tables = geo.tables,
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
        val p1HasData = p1 != null && p1.spans.any { s ->
            s.text.any(Char::isDigit) &&
                (Text.signedHeaderAmounts(s.text).isNotEmpty() || Text.dateTokens(s.text).isNotEmpty())
        }
        val spanCount = vectorResult.pages.sumOf { it.spans.size }
        val fullOcrNeeded = MlKitOcrFallbackExtractor.needsOcrFallback(vectorResult.text, spanCount, p1HasData)
        val hybridImagePages = detectHybridImagePagesWithoutText(vectorResult.pages, p1HasData)
        val hasHybridImagePages = hybridImagePages.isNotEmpty()
        if (!fullOcrNeeded && !hasHybridImagePages) {
            return vectorResult
        }

        // Only rasterize the exact pages that need OCR on hybrid PDFs (saves huge RAM & CPU on 2GB devices).
        val targetedPages = if (!fullOcrNeeded) hybridImagePages else null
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
                if (ocrOut.blocks.isNotEmpty() && (targetedPages != null || ocrAlnum > vecAlnum || !p1HasData || MlKitOcrFallbackExtractor.isTextGarbled(vectorResult.text))) {
                    val ocrPages = MlKitOcrFallbackExtractor.toPageLayouts(ocrOut)
                    if (targetedPages != null) {
                        mergeHybridOcrPages(vectorResult, ocrOut, ocrPages, targetedPages)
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
        ocrOut: PdfExtractionOutput.Blocks,
        ocrPages: List<PageLayout>,
        hybridImagePages: Set<Int>,
    ): Result.Text {
        val ocrByPage = ocrPages.associateBy { it.page }
        val mergedPages = vectorResult.pages.map { vectorPage ->
            val ocrPage = ocrByPage[vectorPage.page]
            if (vectorPage.page in hybridImagePages && ocrPage != null && ocrPage.spans.isNotEmpty()) {
                ocrPage.copy(hasEmbeddedImages = true)
            } else {
                vectorPage
            }
        }
        val recoveredText = ocrOut.blocks
            .filter { it.page in hybridImagePages }
            .groupBy { it.page }
            .toSortedMap()
            .values
            .flatten()
            .joinToString("\n") { it.text }
        val combinedText = if (recoveredText.isBlank()) {
            vectorResult.text
        } else {
            "${vectorResult.text.trimEnd()}\n$recoveredText"
        }
        return Result.Text(combinedText, mergedPages)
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
            ocrOut = ocrOut,
            ocrPages = ocrPages,
            hybridImagePages = pagesToOcr,
        )
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
