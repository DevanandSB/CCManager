package com.devanandsb.ccmanager.statementparser.data.extractor

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import com.devanandsb.ccmanager.ingest.PageLayout
import com.devanandsb.ccmanager.ingest.TextSpan
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.statementparser.data.cv.TinyCvTableDetector
import com.devanandsb.ccmanager.statementparser.domain.model.PageGeometry
import com.devanandsb.ccmanager.statementparser.domain.model.RegionBox
import com.devanandsb.ccmanager.statementparser.domain.model.TextBlock
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 100% offline hybrid CV + ML Kit OCR fallback used automatically when PDFBox finds zero,
 * sparse, glyph-garbled, or image-only pages:
 * 1. Renders PDF pages via [PdfRenderer] on an opaque white canvas.
 * 2. Deskews tilted scans via [TinyCvTableDetector.deskewBitmapIfNeeded].
 * 3. Extracts CV summary boxes & table grids via [TinyCvTableDetector.detectFromBitmap].
 * 4. Runs Google ML Kit Text Recognition, splits lines at CV table/box boundaries, and
 *    re-OCRs sparse Page 1 summary boxes at 2x upscaled contrast-stretched resolution.
 */
class MlKitOcrFallbackExtractor(
    private val context: Context,
) {
    suspend fun extract(uri: Uri, password: String? = null): PdfExtractionOutput =
        withContext(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    SecurityGuard.readBytesBounded(it, 20_000_000, "PDF")
                }
            }.getOrNull() ?: return@withContext PdfExtractionOutput.Error("Unable to open this PDF file.")

            try {
                extractFromBytes(bytes, listOf(password.orEmpty()), hadExplicitAttempt = !password.isNullOrEmpty())
            } finally {
                bytes.fill(0)
            }
        }

    private data class OcrBudget(
        val targetLongEdgePx: Float,
        val minScale: Float,
        val maxScale: Float,
        val cvMaxDim: Int,
        val deskewMaxDim: Int,
        val reOcrUpscale: Float,
        val maxReOcrBoxes: Int,
    )

    private fun resolveOcrBudget(): OcrBudget {
        val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        val totalRamBytes = runCatching {
            am?.getMemoryInfo(memInfo)
            memInfo.totalMem
        }.getOrDefault(0L)
        val maxHeap = Runtime.getRuntime().maxMemory()
        val isLowRam = am?.isLowRamDevice == true || maxHeap <= 256L * 1024L * 1024L || totalRamBytes in 1L..(2_600L * 1024L * 1024L)
        val isMidRam3Gb = !isLowRam && (maxHeap <= 384L * 1024L * 1024L || totalRamBytes in 1L..(4_200L * 1024L * 1024L))
        return when {
            isLowRam -> OcrBudget(
                targetLongEdgePx = 1550f,
                minScale = 1.5f,
                maxScale = 2.2f,
                cvMaxDim = 800,
                deskewMaxDim = 520,
                reOcrUpscale = 1.5f,
                maxReOcrBoxes = 4,
            )
            isMidRam3Gb -> OcrBudget(
                targetLongEdgePx = 1800f,
                minScale = 1.65f,
                maxScale = 2.4f,
                cvMaxDim = 960,
                deskewMaxDim = 600,
                reOcrUpscale = 1.75f,
                maxReOcrBoxes = 6,
            )
            else -> OcrBudget(
                targetLongEdgePx = 2050f,
                minScale = 1.8f,
                maxScale = 2.6f,
                cvMaxDim = 1050,
                deskewMaxDim = 650,
                reOcrUpscale = 2.0f,
                maxReOcrBoxes = 10,
            )
        }
    }

    suspend fun extractFromBytes(
        bytes: ByteArray,
        passwordCandidates: List<String> = listOf(""),
        hadExplicitAttempt: Boolean = false,
        pagesToOcr: Set<Int>? = null,
    ): PdfExtractionOutput =
        withContext(Dispatchers.IO) {
            var tempPdfFile: File? = null
            var pfd: ParcelFileDescriptor? = null

            try {
                when (val prepared = prepareDecryptedTempFile(bytes, passwordCandidates)) {
                    is PrepResult.Locked -> {
                        return@withContext PdfExtractionOutput.PasswordRequired(incorrectAttempt = hadExplicitAttempt)
                    }
                    is PrepResult.Failed -> {
                        return@withContext PdfExtractionOutput.Error(prepared.reason)
                    }
                    is PrepResult.Ready -> {
                        tempPdfFile = prepared.file
                    }
                }

                pfd = ParcelFileDescriptor.open(tempPdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                val budget = resolveOcrBudget()

                val allBlocks = mutableListOf<TextBlock>()
                val pageGeometries = mutableListOf<PageGeometry>()
                val rawTextBuilder = StringBuilder()
                val pageCount: Int

                try {
                    renderer.use { pdfRenderer ->
                        pageCount = pdfRenderer.pageCount
                        for (pageIndex in 0 until pageCount) {
                            val pageNo = pageIndex + 1
                            if (pagesToOcr != null && pageNo !in pagesToOcr) continue

                            pdfRenderer.openPage(pageIndex).use { page ->
                                val maxDim = maxOf(page.width, page.height).coerceAtLeast(1)
                                val scale = (budget.targetLongEdgePx / maxDim.toFloat())
                                    .coerceIn(budget.minScale, budget.maxScale)
                                val targetWidth = (page.width * scale).roundToInt().coerceAtLeast(1)
                                val targetHeight = (page.height * scale).roundToInt().coerceAtLeast(1)
                                var rawBitmap: Bitmap? = createBitmap(targetWidth, targetHeight)
                                var workingBitmap: Bitmap? = rawBitmap
                                try {
                                    // Opaque white background ensures transparent bank PDFs render crisply for OCR.
                                    val initialBmp = rawBitmap!!
                                    Canvas(initialBmp).drawColor(Color.WHITE)
                                    page.render(initialBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                                    val deskewed = TinyCvTableDetector.deskewBitmapIfNeeded(
                                        initialBmp,
                                        targetMaxDim = budget.deskewMaxDim,
                                    )
                                    if (deskewed !== initialBmp) {
                                        // Release pre-deskew bitmap immediately to keep peak RAM low on 2GB devices.
                                        initialBmp.recycle()
                                        rawBitmap = null
                                    }
                                    workingBitmap = deskewed

                                    val geo = TinyCvTableDetector.detectFromBitmap(
                                        deskewed,
                                        pageNo,
                                        scale,
                                        targetMaxDim = budget.cvMaxDim,
                                    )
                                    pageGeometries += geo

                                    val image = InputImage.fromBitmap(deskewed, 0)
                                    val visionText = recognizer.process(image).await()
                                    val initialBlocks = extractBlocksFromVisionText(
                                        visionText = visionText,
                                        pageNo = pageNo,
                                        scale = scale,
                                        geometry = geo,
                                    )
                                    var taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(initialBlocks, geo.boxes)

                                    // Targeted color-agnostic + polarity-inverted re-OCR on Page 1 summary boxes / top banner.
                                    if (pageNo == 1) {
                                        val recovered = if (geo.boxes.isNotEmpty()) {
                                            reOcrSparseSummaryBoxes(
                                                recognizer = recognizer,
                                                bitmap = deskewed,
                                                scale = scale,
                                                boxes = geo.boxes,
                                                existingBlocks = taggedBlocks,
                                                upscaleFactor = budget.reOcrUpscale,
                                                maxBoxes = budget.maxReOcrBoxes,
                                            )
                                        } else emptyList()
                                        if (recovered.isNotEmpty()) {
                                            taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(
                                                PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(
                                                    taggedBlocks + recovered,
                                                ),
                                                geo.boxes,
                                            )
                                        }
                                        // Fallback: if colored top summary banner dropped Credit Limit/Due/Bill Date, run one polarity-normalized pass on top 38%.
                                        val topText = taggedBlocks.filter { it.y <= 340 }.joinToString(" ") { it.text }.lowercase()
                                        val missingTopSummary = (!topText.contains("limit") && !topText.contains("total")) ||
                                            taggedBlocks.none { it.y <= 340 && Regex("\\d+(?:,\\d+)*\\.\\d{2}").containsMatchIn(it.text) }
                                        if (missingTopSummary) {
                                            val bannerHits = reOcrTopSummaryBanner(
                                                recognizer = recognizer,
                                                bitmap = deskewed,
                                                scale = scale,
                                                upscaleFactor = budget.reOcrUpscale.coerceAtMost(1.5f),
                                            )
                                            if (bannerHits.isNotEmpty()) {
                                                taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(
                                                    PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(
                                                        taggedBlocks + bannerHits,
                                                    ),
                                                    geo.boxes,
                                                )
                                            }
                                        }
                                    }

                                    // Deduplicate per page so memory stays bounded on long multi-page statements.
                                    val pageDeduped = PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(taggedBlocks)
                                    allBlocks += pageDeduped
                                    val pageRows = PdfBoxCoordinateExtractor.groupBlocksIntoRows(
                                        pageDeduped,
                                        yTolerance = OCR_Y_TOLERANCE,
                                    )
                                    for (row in pageRows) {
                                        rawTextBuilder.appendLine(row.joinToString(" ") { it.text })
                                    }
                                } finally {
                                    workingBitmap?.let { if (!it.isRecycled) it.recycle() }
                                    rawBitmap?.let { if (!it.isRecycled) it.recycle() }
                                }
                            }
                        }
                    }
                } finally {
                    recognizer.close()
                }

                val rows = PdfBoxCoordinateExtractor.groupBlocksIntoRows(allBlocks, yTolerance = OCR_Y_TOLERANCE)
                PdfExtractionOutput.Blocks(
                    blocks = allBlocks,
                    rows = rows,
                    rawText = rawTextBuilder.toString(),
                    pageCount = pageCount,
                    pageGeometries = pageGeometries,
                )
            } catch (_: OutOfMemoryError) {
                PdfExtractionOutput.Error("Scanned PDF resolution exceeded available device memory.")
            } catch (_: Exception) {
                PdfExtractionOutput.Error("Couldn't read this scanned PDF.")
            } finally {
                try { pfd?.close() } catch (_: Exception) {}
                tempPdfFile?.let { com.devanandsb.ccmanager.security.EncryptedStateStore.secureDeleteFile(it) }
            }
        }

    /**
     * Re-OCRs Page 1 CV-detected summary boxes at 2x upscaled contrast-stretched resolution
     * when full-page OCR captured a summary label inside a box without recovering any numeric/date value.
     */
    private suspend fun reOcrSparseSummaryBoxes(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
        scale: Float,
        boxes: List<RegionBox>,
        existingBlocks: List<TextBlock>,
        upscaleFactor: Float = 2.0f,
        maxBoxes: Int = 8,
    ): List<TextBlock> {
        val byBox = existingBlocks.groupBy { it.boxId }
        val extra = mutableListOf<TextBlock>()
        var reOcrCount = 0

        for (box in boxes) {
            if (reOcrCount >= maxBoxes) break
            if (box.y > 460 || box.width < 50 || box.height < 20) continue
            val inside = byBox[box.id].orEmpty()
            if (inside.isEmpty()) continue
            val joined = inside.joinToString(" ") { it.text }.lowercase()
            val hasSummaryKeyword = SUMMARY_BOX_KEYWORDS.any { joined.contains(it) }
            if (!hasSummaryKeyword) continue
            val hasAmountOrDate = inside.any {
                Regex("\\d+(?:,\\d+)*\\.\\d{2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}").containsMatchIn(it.text)
            }
            if (hasAmountOrDate) continue

            val padPx = 6
            val cropX = ((box.x * scale).roundToInt() - padPx).coerceIn(0, bitmap.width - 2)
            val cropY = ((box.y * scale).roundToInt() - padPx).coerceIn(0, bitmap.height - 2)
            val cropW = ((box.width * scale).roundToInt() + padPx * 2).coerceIn(2, bitmap.width - cropX)
            val cropH = ((box.height * scale).roundToInt() + padPx * 2).coerceIn(2, bitmap.height - cropY)
            if (cropW < 40 || cropH < 20) continue

            var rawCrop: Bitmap? = null
            var upscaled: Bitmap? = null
            var enhanced: Bitmap? = null
            try {
                rawCrop = Bitmap.createBitmap(bitmap, cropX, cropY, cropW, cropH)
                val upW = (cropW * upscaleFactor).roundToInt().coerceAtLeast(2)
                val upH = (cropH * upscaleFactor).roundToInt().coerceAtLeast(2)
                upscaled = Bitmap.createScaledBitmap(rawCrop, upW, upH, true)
                rawCrop.recycle()
                rawCrop = null
                enhanced = TinyCvTableDetector.enhanceCropContrast(upscaled)
                upscaled.recycle()
                upscaled = null
                reOcrCount++
                val vision = recognizer.process(InputImage.fromBitmap(enhanced, 0)).await()
                val cropScale = scale * upscaleFactor
                for (tb in vision.textBlocks) {
                    for (line in tb.lines) {
                        val rect = line.boundingBox ?: continue
                        val text = normalizeOcrChunk(line.text)
                        if (text.isEmpty()) continue
                        extra += TextBlock(
                            text = text,
                            x = ((cropX * upscaleFactor + rect.left) / cropScale).roundToInt(),
                            y = ((cropY * upscaleFactor + rect.top) / cropScale).roundToInt(),
                            width = (rect.width() / cropScale).roundToInt().coerceAtLeast(1),
                            page = box.page,
                            boxId = box.id,
                            height = (rect.height() / cropScale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            } catch (_: OutOfMemoryError) {
                // Skip remaining crop re-OCR safely on constrained devices; keep full-page OCR result.
                break
            } finally {
                enhanced?.let { if (!it.isRecycled) it.recycle() }
                upscaled?.let { if (!it.isRecycled) it.recycle() }
                rawCrop?.let { if (!it.isRecycled) it.recycle() }
            }
        }
        return extra
    }

    /**
     * Runs ONE lightweight color-stripped & polarity-normalized ML Kit OCR pass over the top 38%
     * of Page 1 when colored summary banners (e.g. white text on dark blue/burgundy/purple card)
     * caused full-page OCR to drop Credit Limit, Total Due, Minimum Due, or Bill Date.
     */
    private suspend fun reOcrTopSummaryBanner(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
        scale: Float,
        upscaleFactor: Float,
    ): List<TextBlock> {
        val cropH = (bitmap.height * 0.38f).roundToInt().coerceIn(2, bitmap.height)
        val cropW = bitmap.width.coerceAtLeast(2)
        var rawCrop: Bitmap? = null
        var upscaled: Bitmap? = null
        var enhanced: Bitmap? = null
        return try {
            rawCrop = Bitmap.createBitmap(bitmap, 0, 0, cropW, cropH)
            val targetBmp = if (upscaleFactor > 1.05f && cropW * upscaleFactor <= 2600f) {
                upscaled = Bitmap.createScaledBitmap(
                    rawCrop,
                    (cropW * upscaleFactor).roundToInt().coerceAtLeast(2),
                    (cropH * upscaleFactor).roundToInt().coerceAtLeast(2),
                    true,
                )
                rawCrop.recycle()
                rawCrop = null
                upscaled
            } else rawCrop
            enhanced = TinyCvTableDetector.enhanceCropContrast(targetBmp)
            if (targetBmp !== rawCrop) {
                targetBmp.recycle()
                upscaled = null
            } else {
                targetBmp.recycle()
                rawCrop = null
            }
            val vision = recognizer.process(InputImage.fromBitmap(enhanced, 0)).await()
            val cropScale = (enhanced.width.toFloat() / cropW.toFloat()) * scale
            val out = mutableListOf<TextBlock>()
            for (tb in vision.textBlocks) {
                for (line in tb.lines) {
                    val rect = line.boundingBox ?: continue
                    val clean = normalizeOcrChunk(line.text)
                    if (clean.isEmpty()) continue
                    out += TextBlock(
                        text = clean,
                        x = (rect.left / cropScale).roundToInt(),
                        y = (rect.top / cropScale).roundToInt(),
                        width = (rect.width() / cropScale).roundToInt().coerceAtLeast(1),
                        page = 1,
                        height = (rect.height() / cropScale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            out
        } catch (_: OutOfMemoryError) {
            emptyList()
        } finally {
            enhanced?.let { if (!it.isRecycled) it.recycle() }
            upscaled?.let { if (!it.isRecycled) it.recycle() }
            rawCrop?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun extractBlocksFromVisionText(
        visionText: Text,
        pageNo: Int,
        scale: Float,
        geometry: PageGeometry,
    ): List<TextBlock> {
        val out = mutableListOf<TextBlock>()
        // Collect vertical boundary X positions from CV table columns and summary boxes on this page
        val splitBoundaries = (
            geometry.tables.flatMap { t -> t.columnBounds.flatMap { listOf(it.first, it.last) } } +
                geometry.boxes.flatMap { b -> listOf(b.x, b.xEnd) }
            ).distinct().sorted()

        fun crossesBoundary(leftPdf: Int, rightPdf: Int): Boolean {
            if (rightPdf <= leftPdf) return false
            return splitBoundaries.any { bx -> bx in (leftPdf + 2)..(rightPdf - 2) }
        }

        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val elements = line.elements
                if (elements.isEmpty()) {
                    val rect = line.boundingBox ?: continue
                    val clean = normalizeOcrChunk(line.text)
                    if (clean.isNotEmpty()) {
                        out += TextBlock(
                            text = clean,
                            x = (rect.left / scale).roundToInt(),
                            y = (rect.top / scale).roundToInt(),
                            width = (rect.width() / scale).roundToInt().coerceAtLeast(1),
                            page = pageNo,
                            height = (rect.height() / scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                    continue
                }

                // Split a vision line into distinct column chunks when element gaps are wide OR cross a CV grid/box line.
                val sortedElements = elements.filter { it.boundingBox != null }
                    .sortedBy { it.boundingBox!!.left }
                val chunks = mutableListOf<MutableList<Text.Element>>()
                for (el in sortedElements) {
                    val rect = el.boundingBox ?: continue
                    val current = chunks.lastOrNull()
                    if (current == null) {
                        chunks += mutableListOf(el)
                    } else {
                        val prevRect = current.last().boundingBox!!
                        val gap = rect.left - prevRect.right
                        val avgCharWidth = (prevRect.width().toFloat() / current.last().text.length.coerceAtLeast(1))
                            .coerceAtLeast(5.5f)
                        val prevCenterPdf = ((prevRect.left + prevRect.right) / (2f * scale)).roundToInt()
                        val curCenterPdf = ((rect.left + rect.right) / (2f * scale)).roundToInt()
                        if (gap <= avgCharWidth * 2.0f && !crossesBoundary(prevCenterPdf, curCenterPdf)) {
                            current += el
                        } else {
                            chunks += mutableListOf(el)
                        }
                    }
                }

                for (chunk in chunks) {
                    val rects = chunk.mapNotNull { it.boundingBox }
                    if (rects.isEmpty()) continue
                    val left = rects.minOf { it.left }
                    val top = rects.minOf { it.top }
                    val right = rects.maxOf { it.right }
                    val bottom = rects.maxOf { it.bottom }
                    val rawChunkText = chunk.joinToString(" ") { it.text.trim() }
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    val chunkText = normalizeOcrChunk(rawChunkText)
                    if (chunkText.isNotEmpty()) {
                        out += TextBlock(
                            text = chunkText,
                            x = (left / scale).roundToInt(),
                            y = (top / scale).roundToInt(),
                            width = ((right - left) / scale).roundToInt().coerceAtLeast(1),
                            page = pageNo,
                            height = ((bottom - top) / scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            }
        }
        return out
    }

    private sealed interface PrepResult {
        data class Ready(val file: File) : PrepResult
        data object Locked : PrepResult
        data class Failed(val reason: String) : PrepResult
    }

    private fun prepareDecryptedTempFile(bytes: ByteArray, candidates: List<String>): PrepResult {
        PdfBoxInitializer.ensureInitialized(context)
        val dir = File(context.cacheDir, OCR_TMP_DIR).apply { mkdirs() }
        val pwList = (listOf("") + candidates).distinct()
        for (pw in pwList) {
            try {
                PDDocument.load(bytes, pw).use { doc ->
                    doc.isAllSecurityToBeRemoved = true
                    val temp = File.createTempFile("cc_ocr_", ".pdf", dir)
                    doc.save(temp)
                    return PrepResult.Ready(temp)
                }
            } catch (_: InvalidPasswordException) {
                continue
            } catch (_: OutOfMemoryError) {
                return PrepResult.Failed("Scanned PDF exceeded available device memory.")
            } catch (_: Exception) {
                return PrepResult.Failed("Unable to open this scanned PDF.")
            }
        }
        return PrepResult.Locked
    }

    companion object {
        private const val OCR_TMP_DIR = "ocr_tmp"
        private const val OCR_Y_TOLERANCE = 7
        internal const val HYBRID_PAGE_VECTOR_TEXT_LIMIT = 180

        /**
         * Replaces sparse embedded-image pages with their OCR blocks while retaining vector text
         * from the rest of the statement, especially the often-vectorized summary on page 1.
         */
        fun mergeHybridPages(
            vector: PdfExtractionOutput.Blocks,
            ocr: PdfExtractionOutput.Blocks,
        ): PdfExtractionOutput.Blocks {
            val vectorTextByPage = vector.blocks.groupBy { it.page }
            val replacedPages = vector.pageGeometries.asSequence()
                .filter { pageGeo ->
                    val pageText = vectorTextByPage[pageGeo.page].orEmpty().joinToString(" ") { it.text }
                    val isSparseImage = pageGeo.hasEmbeddedImages && pageText.length < HYBRID_PAGE_VECTOR_TEXT_LIMIT
                    val isGarbled = isTextGarbled(pageText)
                    val p1HasDigits = pageText.any { it.isDigit() }
                    val p1MissingLabels = pageGeo.page == 1 && hasMissingBillingLabels(pageText, p1HasDigits)
                    isSparseImage || isGarbled || (pageGeo.page == 1 && (!p1HasDigits || p1MissingLabels))
                }
                .map { it.page }
                .toSet()

            // If ALL pages are replaced, just return the raw OCR block entirely to avoid vector bleed
            if (replacedPages.size == vector.pageCount && ocr.blocks.isNotEmpty()) {
                return ocr
            }
            if (replacedPages.isEmpty()) return ocr

            val ocrTextByPage = ocr.blocks.groupBy { it.page }
            val successfullyReplacedPages = replacedPages.filterTo(mutableSetOf()) { !ocrTextByPage[it].isNullOrEmpty() }
            
            if (successfullyReplacedPages.size == vector.pageCount && ocr.blocks.isNotEmpty()) {
                return ocr
            }
            if (successfullyReplacedPages.isEmpty()) return vector

            val mergedBlocks = PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(
                vector.blocks.filterNot { it.page in successfullyReplacedPages } +
                    ocr.blocks.filter { it.page in successfullyReplacedPages },
            )
            val mergedRows = PdfBoxCoordinateExtractor.groupBlocksIntoRows(
                mergedBlocks,
                yTolerance = OCR_Y_TOLERANCE,
            )
            val ocrGeometryByPage = ocr.pageGeometries.associateBy { it.page }
            val vectorGeometryByPage = vector.pageGeometries.associateBy { it.page }
            val mergedGeometry = (vectorGeometryByPage.keys + successfullyReplacedPages)
                .sorted()
                .mapNotNull { pageNo ->
                    if (pageNo in successfullyReplacedPages) {
                        ocrGeometryByPage[pageNo]?.copy(
                            hasEmbeddedImages = vectorGeometryByPage[pageNo]?.hasEmbeddedImages ?: true,
                        ) ?: vectorGeometryByPage[pageNo]
                    } else {
                        vectorGeometryByPage[pageNo]
                    }
                }
            val mergedRawText = mergedRows.joinToString("\n") { row ->
                row.joinToString(" ") { it.text }
            }

            return PdfExtractionOutput.Blocks(
                blocks = mergedBlocks,
                rows = mergedRows,
                rawText = mergedRawText,
                pageCount = maxOf(vector.pageCount, ocr.pageCount),
                pageGeometries = mergedGeometry,
            )
        }

        fun purgeOrphanedTempFiles(context: Context) {
            try {
                File(context.cacheDir, OCR_TMP_DIR).listFiles()?.forEach {
                    com.devanandsb.ccmanager.security.EncryptedStateStore.secureDeleteFile(it)
                }
                context.cacheDir.listFiles { f -> f.name.startsWith("cc_ocr_") && f.name.endsWith(".pdf") }?.forEach {
                    com.devanandsb.ccmanager.security.EncryptedStateStore.secureDeleteFile(it)
                }
            } catch (_: Exception) {}
        }

        private val SUMMARY_BOX_KEYWORDS = listOf(
            "total", "minimum", "min.", "due", "limit", "opening", "previous", "statement", "bill",
        )

        /**
         * Checks if the text has broken character encodings (DRM/Font Obfuscation or PUA garbage).
         */
        fun isTextGarbled(rawText: String): Boolean {
            if (rawText.isBlank()) return false
            val alnum = rawText.count { it.isLetterOrDigit() }

            val replacementCount = rawText.count { it == '\uFFFD' }
            if (replacementCount >= 5) return true

            // Detect DRM Font Obfuscation (ICICI / SBI): Numbers map to letters.
            // Example: `B,8K3K3K.K3K3 CR` or `BB,EK,KKK.KK`
            val obfuscationRegex = Regex("(?:[`']*[A-Z0-9]+,)+[A-Z0-9]+\\.[A-Z0-9]+")
            val obfuscatedMatches = obfuscationRegex.findAll(rawText).count { match ->
                match.value.count { it.isLetter() } > 2
            }
            if (obfuscatedMatches >= 2) return true

            // Ignore standalone PUA glyphs used as currency symbol '₹' right before digits.
            var nonPrintableGarbage = 0
            for (i in rawText.indices) {
                val ch = rawText[i]
                val isControl = ch.isISOControl() && ch != '\n' && ch != '\r' && ch != '\t'
                val isPua = ch.code in 0xE000..0xF8FE
                if (isPua) {
                    val nextDigit = rawText.getOrNull(i + 1)?.isDigit() == true ||
                        (rawText.getOrNull(i + 1) == ' ' && rawText.getOrNull(i + 2)?.isDigit() == true)
                    if (!nextDigit) nonPrintableGarbage++
                } else if (isControl) {
                    nonPrintableGarbage++
                }
            }
            if (nonPrintableGarbage > maxOf(alnum / 5, 25)) return true

            return false
        }

        private val BILLING_LABEL_KEYWORDS = listOf(
            "total", "minimum", "min.", "due", "limit", "balance", "summary",
            "statement", "payment", "previous", "opening", "bill", "spends",
            "purchases", "credits", "repayment", "available", "card",
        )

        private val AMOUNT_OR_DATE_HINT_RX = Regex(
            "(?:rs\\.?|inr|₹|`|\\$|€|£)\\s*\\d|\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+\\.\\d{2}|\\b\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}\\b|\\b\\d{1,2}\\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Generic, bank-agnostic detector for PDFs whose billing labels (e.g., "Total Amount Due",
         * "Payment Due Date", "Credit Limit", "Previous Balance") were converted into vector Bezier
         * outline curves or embedded images while numeric values remained plain PDF text (e.g. CSB Jupiter).
         */
        fun hasMissingBillingLabels(
            page1Text: String,
            page1HasAmountsOrDates: Boolean = true,
        ): Boolean {
            if (!page1HasAmountsOrDates || page1Text.isBlank()) return false
            val low = page1Text.lowercase()
            val valueHits = AMOUNT_OR_DATE_HINT_RX.findAll(page1Text).count()
            if (valueHits < 2) return false
            val distinctKeywords = BILLING_LABEL_KEYWORDS.count { kw ->
                Regex("(^|[^a-z])${Regex.escape(kw)}([^a-z]|$)").containsMatchIn(low)
            }
            return distinctKeywords < 2
        }

        /**
         * Determines whether PDFBox vector text should trigger ML Kit offline OCR fallback.
         */
        fun needsOcrFallback(
            rawText: String,
            blockCount: Int,
            page1HasAmountsOrDates: Boolean = true,
            page1Text: String = "",
        ): Boolean {
            if (blockCount == 0 || rawText.isBlank()) return true
            if (rawText.count { it.isLetterOrDigit() } < 120) return true
            if (!page1HasAmountsOrDates) return true
            if (isTextGarbled(rawText)) return true
            if (page1Text.isNotBlank() && hasMissingBillingLabels(page1Text, page1HasAmountsOrDates)) return true
            return false
        }

        fun toPageLayouts(output: PdfExtractionOutput.Blocks): List<PageLayout> {
            val byPage = output.blocks.groupBy { it.page }.toSortedMap()
            val geoByPage = output.pageGeometries.associateBy { it.page }
            return byPage.map { (pageNo, blocks) ->
                val geo = geoByPage[pageNo]
                val spans = blocks.map { b ->
                    TextSpan(
                        page = b.page,
                        x = b.x.toFloat(),
                        endX = b.xEnd.toFloat(),
                        y = b.y.toFloat(),
                        text = b.text,
                        boxId = b.boxId,
                        height = b.height.toFloat(),
                        textColorRgb = b.textColorRgb,
                        bgColorRgb = b.bgColorRgb,
                        isBold = b.isBold,
                        fontSizePt = b.fontSizePt,
                    )
                }
                PageLayout(
                    page = pageNo,
                    width = geo?.pageWidthPts?.takeIf { it > 50f } ?: 595f,
                    height = geo?.pageHeightPts?.takeIf { it > 50f } ?: 842f,
                    spans = spans,
                    boxes = geo?.boxes.orEmpty(),
                    tables = geo?.tables.orEmpty(),
                    hasEmbeddedImages = geo?.hasEmbeddedImages ?: false,
                )
            }
        }

        private val OCR_AMOUNT_O_RX = Regex("(?<=[₹.,\\d])[Oo]+(?=$|[\\s\\d,.])")
        private val OCR_AMOUNT_ONE_RX = Regex("(?<=\\d)[lI|](?=[\\d,.])|(?<=[₹.,])[lI|](?=\\d)|(?<=^|\\s)[lI|](?=,\\d{2,3}[,.]\\d{2}|\\d{1,3}\\.\\d{2}\\b)")
        private val OCR_DATE_FUZZY_RX = Regex("\\b([Oo0-3lI][Oo0-9lI])[/\\-]([Oo01lI][Oo0-9lI])[/\\-](2[Oo0-9]{3}|[Oo0-9]{2,4})\\b")

        internal fun normalizeOcrChunk(raw: String): String {
            var s = raw.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim()
            if (s.isEmpty()) return s
            // Fix common OCR misreads for '₹' before digits (e.g., "?1,250.50", "{ 1,599.26", "}400.00" -> "₹...")
            s = s.replace(Regex("(^|\\s)[?{}|~§](?=\\s*\\d)"), "$1₹")
            // Collapse spaces between currency symbol and digits (e.g., "₹ 950.00" -> "₹950.00")
            s = s.replace(Regex("([₹$€£])\\s+(?=\\d)"), "$1")
            // Normalize Unicode minus dashes in numeric contexts
            s = s.replace(Regex("[\u2212\u2013](?=\\s*[₹$€£\\d])"), "-")
            // Collapse spaces around decimal points (e.g., "950 . 00" -> "950.00")
            s = s.replace(Regex("(?<=\\d)\\s*\\.\\s*(?=[\\dOo]{2}\\b)"), ".")
            // Fix O -> 0 (including repeated OO decimals like ".OO") and l/I/| -> 1 strictly inside numeric tokens
            s = OCR_AMOUNT_O_RX.replace(s) { m -> "0".repeat(m.value.length) }
            s = OCR_AMOUNT_ONE_RX.replace(s, "1")
            s = OCR_DATE_FUZZY_RX.replace(s) { m ->
                m.value
                    .replace('O', '0').replace('o', '0')
                    .replace('l', '1').replace('I', '1')
            }
            s = s.replace(Regex("(?i)\\bRs\\s*\\.\\s*"), "Rs. ")
            return s
        }
    }
}
