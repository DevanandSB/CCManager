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
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRenderingMode
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDSimpleFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1CFont
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.font.PDVectorFont
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.security.MessageDigest

object Pdf {
    @Volatile private var ready = false

    fun init(context: Context) {
        if (ready) {
            SpanRoleModel.ensureLoaded(context.applicationContext)
            DigitGlyphDecoder.ensureLoaded(context.applicationContext)
            return
        }
        synchronized(this) {
            if (!ready) {
                PDFBoxResourceLoader.init(context.applicationContext)
                SpanRoleModel.ensureLoaded(context.applicationContext)
                DigitGlyphDecoder.ensureLoaded(context.applicationContext)
                ready = true
            }
        }
    }

    sealed interface Result {
        data class Text(
            val text: String,
            val pages: List<PageLayout> = emptyList(),
            val usedPassword: String = "",
        ) : Result
        data object Locked : Result
        data class Failed(val reason: String) : Result
    }

    /**
     * Returns true only when [bytes] is encrypted and cannot be opened without a user password.
     * Unencrypted PDFs (or owner-permission-only PDFs readable with an empty password) return false.
     */
    fun isPasswordProtected(bytes: ByteArray): Boolean = try {
        PDDocument.load(bytes, "").use { false }
    } catch (_: InvalidPasswordException) {
        true
    } catch (_: Throwable) {
        false
    }

    /**
     * Returns unlocked (security-stripped) PDF bytes so saved statement PDFs open directly in the
     * in-app viewer without re-prompting for a password. Returns [bytes] directly if unencrypted.
     */
    fun decryptPdfBytes(bytes: ByteArray, password: String): ByteArray = try {
        PDDocument.load(bytes, password).use { doc ->
            if (!doc.isEncrypted) return bytes
            doc.isAllSecurityToBeRemoved = true
            java.io.ByteArrayOutputStream().use { out ->
                doc.save(out)
                out.toByteArray()
            }
        }
    } catch (_: Throwable) {
        bytes
    }

    /** Tries no password, then each candidate, in memory. The PDF is never written to disk. */
    fun extract(bytes: ByteArray, candidates: List<String>): Result {
        for (pw in (listOf("") + candidates).distinct()) {
            try {
                PDDocument.load(bytes, pw).use { doc ->
                    val pages = mutableListOf<PageLayout>()
                    var droppedInvisible = false
                    var decodedCipher = false
                    val stripper = object : PDFTextStripper() {
                        private val visibleGlyphs = mutableListOf<Triple<GlyphBox, PDFont?, Int>>()
                        private val invisibleGlyphs = mutableListOf<Triple<GlyphBox, PDFont?, Int>>()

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
                            visibleGlyphs.clear()
                            invisibleGlyphs.clear()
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
                            val glyph = GlyphBox(
                                x = x,
                                endX = x + w,
                                y = y,
                                spaceWidth = sw,
                                text = ch,
                                height = h,
                                textColorRgb = colorRgb,
                                isBold = isBold,
                                fontSizePt = fontSizePt,
                            )
                            val code = text.characterCodes.firstOrNull() ?: -1
                            val isInvisible = runCatching {
                                graphicsState.textState.renderingMode == RenderingMode.NEITHER
                            }.getOrDefault(false)
                            if (isInvisible) {
                                invisibleGlyphs.add(Triple(glyph, text.font, code))
                            } else {
                                visibleGlyphs.add(Triple(glyph, text.font, code))
                            }
                        }

                        override fun endPage(page: PDPage) {
                            super.endPage(page)
                            val box = page.cropBox ?: page.mediaBox
                            val rotation = ((page.rotation % 360) + 360) % 360
                            val rawW = box?.width ?: 595f
                            val rawH = box?.height ?: 842f
                            val pageW = if (rotation == 90 || rotation == 270) rawH else rawW
                            val pageH = if (rotation == 90 || rotation == 270) rawW else rawH
                            val activeEntries = if (visibleGlyphs.isNotEmpty()) {
                                if (invisibleGlyphs.isNotEmpty()) droppedInvisible = true
                                visibleGlyphs
                            } else {
                                invisibleGlyphs
                            }
                            val decodedPair = decodeCipherFontsOnAndroid(activeEntries)
                            if (decodedPair.second) decodedCipher = true
                            val pageGlyphs = decodedPair.first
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
                    val strippedText = stripper.getText(doc)
                    val finalText = if (droppedInvisible || decodedCipher) buildTextFromPages(pages) else strippedText
                    return Result.Text(finalText, pages, usedPassword = pw)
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
                passwordCandidates = listOf(vectorResult.usedPassword),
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
                        Result.Text(ocrOut.rawText, ocrPages, usedPassword = vectorResult.usedPassword)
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
                // and re-tag spans against those exact vector boxes.
                val mergedBoxes = ocrPage.boxes.ifEmpty { vectorPage.boxes }
                val mergedTables = ocrPage.tables.ifEmpty { vectorPage.tables }
                val vecText = vectorPage.spans.joinToString(" ") { it.text }
                val vecHasData = vectorPage.spans.any { s ->
                    s.text.any(Char::isDigit) &&
                        (Text.signedHeaderAmounts(s.text).isNotEmpty() || Text.dateTokens(s.text).isNotEmpty())
                }
                val isOutlinedLabelPage = vectorPage.page == 1 &&
                    vecHasData &&
                    !MlKitOcrFallbackExtractor.isTextGarbled(vecText) &&
                    MlKitOcrFallbackExtractor.hasMissingBillingLabels(vecText, true)
                // Smart fusion: preserve exact vector digits/dates while filling in OCR labels,
                // bank logos, card variants, and masked card numbers around them.
                val combinedSpans = if (isOutlinedLabelPage) {
                    fuseVectorSpansWithOcrSpans(vectorPage.spans, ocrPage.spans)
                } else {
                    ocrPage.spans
                }
                val taggedSpans = if (mergedBoxes.isNotEmpty()) {
                    TinyCvTableDetector.assignSpansToBoxes(combinedSpans, mergedBoxes)
                } else {
                    combinedSpans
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
        return Result.Text(combinedText, mergedPages, usedPassword = vectorResult.usedPassword)
    }

    internal fun fuseVectorSpansWithOcrSpans(
        vectorSpans: List<TextSpan>,
        ocrSpans: List<TextSpan>,
    ): List<TextSpan> {
        if (vectorSpans.isEmpty()) return ocrSpans
        if (ocrSpans.isEmpty()) return vectorSpans
        fun overlaps(a: TextSpan, b: TextSpan): Boolean {
            val ah = a.height.coerceAtLeast(8f)
            val bh = b.height.coerceAtLeast(8f)
            val interX = (minOf(a.endX, b.endX) - maxOf(a.x, b.x)).coerceAtLeast(0f)
            val interY = (minOf(a.y + ah, b.y + bh) - maxOf(a.y, b.y)).coerceAtLeast(0f)
            if (interX <= 0f || interY <= 0f) return false
            val interArea = interX * interY
            val aArea = (a.endX - a.x).coerceAtLeast(1f) * ah
            val bArea = (b.endX - b.x).coerceAtLeast(1f) * bh
            return interArea / minOf(aArea, bArea) >= 0.35f
        }
        val keptOcr = ocrSpans.filterNot { o ->
            vectorSpans.any { v -> v.text.any(Char::isDigit) && overlaps(v, o) }
        }
        return (vectorSpans + keptOcr).sortedWith(compareBy<TextSpan> { it.y }.thenBy { it.x })
    }

    private fun buildTextFromPages(pages: List<PageLayout>): String = buildString {
        for (page in pages.sortedBy { it.page }) {
            val rows = page.spans.sortedWith(compareBy<TextSpan> { it.y }.thenBy { it.x })
                .fold(mutableListOf<MutableList<TextSpan>>()) { acc, span ->
                    val last = acc.lastOrNull()
                    if (last != null && kotlin.math.abs(last[0].y - span.y) <= 6.5f) {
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

    internal fun decodeCipherFontsOnAndroid(
        entries: List<Triple<GlyphBox, PDFont?, Int>>,
    ): Pair<List<GlyphBox>, Boolean> {
        if (entries.isEmpty() || !DigitGlyphDecoder.isLoaded()) return entries.map { it.first } to false
        val byFont = entries
            .filter { (it.second is PDVectorFont || it.second is PDSimpleFont) && it.third >= 0 }
            .groupBy { it.second!! }
        val fontMaps = HashMap<PDFont, Map<Char, Char>>()
        for ((font, fontEntries) in byFont) {
            val uniqueChars = fontEntries.flatMap { it.first.text.toList() }.toSet()
            // Reconstruct contiguous runs on same baseline Y for token-shape check.
            val sampleTokens = buildFontTokens(fontEntries)
            if (!DigitGlyphDecoder.isCandidateSubstitutionFont(font.name, uniqueChars, sampleTokens)) continue
            val charCodes = HashMap<Char, Int>()
            for ((g, _, code) in fontEntries) {
                if (g.text.length == 1 && g.text[0].isLetter() && code >= 0) {
                    charCodes.putIfAbsent(g.text[0], code)
                }
            }
            if (charCodes.isEmpty() || charCodes.size > 10) continue
            val paths = HashMap<Char, android.graphics.Path>(charCodes.size)
            var ok = true
            for ((ch, code) in charCodes) {
                val p = extractFontGlyphPath(font, ch, code)
                if (p == null) { ok = false; break }
                paths[ch] = p
            }
            if (!ok) continue
            val decoded = DigitGlyphDecoder.decodeAndroidPaths(paths) ?: continue
            fontMaps[font] = decoded
        }
        if (fontMaps.isEmpty()) return entries.map { it.first } to false
        val out = entries.map { (g, f, _) ->
            val map = if (f != null) fontMaps[f] else null
            if (map != null && g.text.length == 1) {
                val d = map[g.text[0]]
                if (d != null) g.copy(text = d.toString()) else g
            } else g
        }
        return out to true
    }

    /**
     * Extracts a non-empty glyph outline [android.graphics.Path] across BOTH vector fonts
     * (`PDType0Font`, `PDTrueTypeFont`, `PDCIDFont`) AND simple/CFF Type1 fonts
     * (`PDType1CFont` such as `VartaSet*`, `PDType1Font`), which do not implement `PDVectorFont`
     * in PdfBox-Android 2.0.27.
     */
    private fun extractFontGlyphPath(font: PDFont, ch: Char, code: Int): android.graphics.Path? {
        if (font is PDVectorFont) {
            return runCatching { font.getPath(code) }.getOrNull()?.takeUnless { it.isEmpty }
        }
        if (font is PDSimpleFont) {
            val candidates = buildList {
                when (font) {
                    is PDType1CFont -> runCatching { font.codeToName(code) }.getOrNull()?.let(::add)
                    is PDType1Font -> runCatching { font.codeToName(code) }.getOrNull()?.let(::add)
                }
                runCatching { font.encoding?.getName(code) }.getOrNull()?.let(::add)
                add(ch.toString())
            }.distinct().filter { it.isNotBlank() && it != ".notdef" }
            for (name in candidates) {
                val p = runCatching { font.getPath(name) }.getOrNull()
                if (p != null && !p.isEmpty) return p
            }
        }
        return null
    }

    private fun buildFontTokens(fontEntries: List<Triple<GlyphBox, PDFont?, Int>>): List<String> {
        val sorted = fontEntries.map { it.first }.sortedWith(compareBy<GlyphBox> { it.y }.thenBy { it.x })
        val tokens = mutableListOf<String>()
        val sb = StringBuilder()
        var prev: GlyphBox? = null
        for (g in sorted) {
            if (prev == null) {
                sb.append(g.text)
            } else {
                val sameLine = kotlin.math.abs(g.y - prev.y) <= 2.5f
                val gap = g.x - prev.endX
                if (sameLine && gap <= maxOf(prev.spaceWidth * 1.1f, 3.5f)) {
                    sb.append(g.text)
                } else {
                    if (sb.isNotEmpty()) tokens += sb.toString()
                    sb.setLength(0)
                    sb.append(g.text)
                }
            }
            prev = g
        }
        if (sb.isNotEmpty()) tokens += sb.toString()
        return tokens
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
