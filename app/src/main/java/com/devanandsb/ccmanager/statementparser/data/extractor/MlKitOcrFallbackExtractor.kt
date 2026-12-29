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
    suspend fun extract(
        uri: Uri,
        password: String? = null,
        pagesToOcr: Set<Int>? = null,
    ): PdfExtractionOutput =
        withContext(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use {
                    SecurityGuard.readBytesBounded(it, 20_000_000, "PDF")
                }
            }.getOrNull() ?: return@withContext PdfExtractionOutput.Error("Unable to open this PDF file.")

            try {
                extractFromBytes(
                    bytes = bytes,
                    passwordCandidates = listOf(password.orEmpty()),
                    hadExplicitAttempt = !password.isNullOrEmpty(),
                    pagesToOcr = pagesToOcr,
                )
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
                                // Narrow mobile pages (e.g. 270x607) stay under 1M px even at 3.2x scale.
                                val effMaxScale = if (maxDim <= 650) budget.maxScale.coerceAtLeast(3.2f) else budget.maxScale
                                val scale = (budget.targetLongEdgePx / maxDim.toFloat())
                                    .coerceIn(budget.minScale, effMaxScale)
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
                                        val pageHPts = geo.pageHeightPts.takeIf { it > 100f } ?: page.height.toFloat()
                                        val recovered = if (geo.boxes.isNotEmpty()) {
                                            reOcrSparseSummaryBoxes(
                                                recognizer = recognizer,
                                                bitmap = deskewed,
                                                scale = scale,
                                                pageHeightPts = pageHPts,
                                                boxes = geo.boxes,
                                                existingBlocks = taggedBlocks,
                                                upscaleFactor = budget.reOcrUpscale,
                                                maxBoxes = budget.maxReOcrBoxes,
                                            )
                                        } else emptyList()
                                        if (recovered.isNotEmpty()) {
                                            taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(
                                                mergeOcrEnhancementBlocks(taggedBlocks, recovered),
                                                geo.boxes,
                                            )
                                        }
                                        // Fallback: if colored top summary banner dropped bank header, Credit Limit, Due, Minimum, or Bill Date,
                                        // run polarity-normalized pass on top 55% of Page 1.
                                        val topLimitY = (pageHPts * 0.56f).roundToInt()
                                        val topText = taggedBlocks.filter { it.y <= topLimitY }.joinToString(" ") { it.text }.lowercase()
                                        val hasBrandOrDoc = topText.contains("bank") || topText.contains("card") ||
                                            topText.contains("statement") || topText.contains("bill")
                                        val hasTopAmount = taggedBlocks.any { it.y <= topLimitY && AMOUNT_OR_DATE_HINT_RX.containsMatchIn(it.text) }
                                        val missingTopSummary = !topText.contains("limit") ||
                                            !topText.contains("total") ||
                                            (!topText.contains("minimum") && !topText.contains("min.")) ||
                                            !hasBrandOrDoc ||
                                            !hasTopAmount
                                        if (missingTopSummary) {
                                            val bannerHits = reOcrTopSummaryBanner(
                                                recognizer = recognizer,
                                                bitmap = deskewed,
                                                scale = scale,
                                                upscaleFactor = budget.reOcrUpscale.coerceAtMost(1.5f),
                                                forceInvert = false,
                                            )
                                            if (bannerHits.isNotEmpty()) {
                                                taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(
                                                    mergeOcrEnhancementBlocks(taggedBlocks, bannerHits),
                                                    geo.boxes,
                                                )
                                            }
                                            // If still missing summary values AND the banner contains dark hero cards/pills
                                            // sitting inside a white page margin, run one inverted pass to recover white-on-dark text.
                                            val postTopText = taggedBlocks.filter { it.y <= topLimitY }.joinToString(" ") { it.text }.lowercase()
                                            val stillMissing = !postTopText.contains("limit") ||
                                                !postTopText.contains("total") ||
                                                (!postTopText.contains("minimum") && !postTopText.contains("min.")) ||
                                                taggedBlocks.none { it.y <= topLimitY && Regex("\\d+(?:,\\d+)*\\.\\d{2}").containsMatchIn(it.text) }
                                            if (stillMissing) {
                                                val invHits = reOcrTopSummaryBanner(
                                                    recognizer = recognizer,
                                                    bitmap = deskewed,
                                                    scale = scale,
                                                    upscaleFactor = budget.reOcrUpscale.coerceAtMost(1.5f),
                                                    forceInvert = true,
                                                )
                                                if (invHits.isNotEmpty()) {
                                                    taggedBlocks = TinyCvTableDetector.assignBlocksToBoxes(
                                                        mergeOcrEnhancementBlocks(taggedBlocks, invHits),
                                                        geo.boxes,
                                                    )
                                                }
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
        pageHeightPts: Float,
        boxes: List<RegionBox>,
        existingBlocks: List<TextBlock>,
        upscaleFactor: Float = 2.0f,
        maxBoxes: Int = 8,
    ): List<TextBlock> {
        val byBox = existingBlocks.groupBy { it.boxId }
        val extra = mutableListOf<TextBlock>()
        var reOcrCount = 0
        val maxSummaryY = (pageHeightPts * 0.60f).roundToInt().coerceAtLeast(460)

        for (box in boxes) {
            if (reOcrCount >= maxBoxes) break
            if (box.y > maxSummaryY || box.width < 40 || box.height < 18) continue
            val inside = byBox[box.id].orEmpty()
            if (inside.isEmpty()) continue
            val joined = inside.joinToString(" ") { it.text }.lowercase()
            val hasSummaryKeyword = SUMMARY_BOX_KEYWORDS.any { joined.contains(it) }
            if (!hasSummaryKeyword) continue
            val hasAmountOrDate = inside.any { AMOUNT_OR_DATE_HINT_RX.containsMatchIn(it.text) }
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
        forceInvert: Boolean = false,
    ): List<TextBlock> {
        val cropH = (bitmap.height * 0.55f).roundToInt().coerceIn(2, bitmap.height)
        val cropW = bitmap.width.coerceAtLeast(2)
        var rawCrop: Bitmap? = null
        var upscaled: Bitmap? = null
        var enhanced: Bitmap? = null
        return try {
            rawCrop = Bitmap.createBitmap(bitmap, 0, 0, cropW, cropH)
            if (forceInvert && TinyCvTableDetector.darkPixelFraction(rawCrop) < 0.08f) {
                rawCrop.recycle()
                rawCrop = null
                return emptyList()
            }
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
            enhanced = TinyCvTableDetector.enhanceCropContrast(targetBmp, forceInvert = if (forceInvert) true else null)
            targetBmp.recycle()
            if (targetBmp === upscaled) upscaled = null else rawCrop = null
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
        val pageW = geometry.pageWidthPts.takeIf { it > 100f } ?: 595f
        // Collect meaningful interior vertical boundaries from CV table columns and non-page-frame boxes
        val splitBoundaries = (
            geometry.tables.flatMap { t -> t.columnBounds.flatMap { listOf(it.first, it.last) } } +
                geometry.boxes
                    .filter { it.width < pageW * 0.85f }
                    .flatMap { b -> listOf(b.x, b.xEnd) }
            ).distinct().sorted()

        fun crossesBoundary(leftPdf: Int, rightPdf: Int): Boolean {
            if (rightPdf <= leftPdf) return false
            // Small margin avoids splitting a single word/amount that slightly wobbles over a card edge.
            return splitBoundaries.any { bx -> bx in (leftPdf + 4)..(rightPdf - 4) }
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
                        val prevEl = current.last()
                        val prevRect = prevEl.boundingBox!!
                        val gap = rect.left - prevRect.right
                        // Scale-aware char width avoids over-splitting after narrow glyphs like '1', '.', or '₹'.
                        val heightBased = (maxOf(prevRect.height(), rect.height()) * 0.42f)
                        val widthBased = prevRect.width().toFloat() / prevEl.text.length.coerceAtLeast(1)
                        val avgCharWidth = maxOf(heightBased, widthBased, 3.5f * scale)
                        val prevCenterPdf = ((prevRect.left + prevRect.right) / (2f * scale)).roundToInt()
                        val curCenterPdf = ((rect.left + rect.right) / (2f * scale)).roundToInt()
                        val isAtomicTail = ATOMIC_OCR_TAIL_RX.matches(el.text.trim()) ||
                            ATOMIC_OCR_PREFIX_RX.matches(prevEl.text.trim())
                        if ((gap <= avgCharWidth * 2.0f || (isAtomicTail && gap <= avgCharWidth * 2.6f)) &&
                            !crossesBoundary(prevCenterPdf, curCenterPdf)
                        ) {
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
                    val rawChunkText = joinOcrElements(chunk.map { it.text.trim() }.filter { it.isNotEmpty() })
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
                    val temp = File.createTempFile("cc_ocr_", ".pdf", dir)
                    if (!doc.isEncrypted) {
                        // Avoid unnecessary PdfBox-Android re-serialization on unencrypted PDFs
                        // (faster, lower RAM, and immune to CFF/subset font save failures).
                        temp.writeBytes(bytes)
                    } else {
                        doc.isAllSecurityToBeRemoved = true
                        doc.save(temp)
                    }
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
            // Never discard crisp vector pages when none of them needed OCR replacement.
            if (replacedPages.isEmpty()) return if (vector.blocks.isNotEmpty()) vector else ocr

            val ocrTextByPage = ocr.blocks.groupBy { it.page }
            val successfullyReplacedPages = replacedPages.filterTo(mutableSetOf()) { !ocrTextByPage[it].isNullOrEmpty() }

            if (successfullyReplacedPages.size == vector.pageCount && ocr.blocks.isNotEmpty()) {
                return ocr
            }
            if (successfullyReplacedPages.isEmpty()) return vector

            val ocrGeometryByPage = ocr.pageGeometries.associateBy { it.page }
            val vectorGeometryByPage = vector.pageGeometries.associateBy { it.page }
            val mergedGeometry = (vectorGeometryByPage.keys + successfullyReplacedPages)
                .sorted()
                .mapNotNull { pageNo ->
                    if (pageNo in successfullyReplacedPages) {
                        val vGeo = vectorGeometryByPage[pageNo]
                        val oGeo = ocrGeometryByPage[pageNo]
                        when {
                            vGeo != null && oGeo != null -> PageGeometry(
                                page = pageNo,
                                boxes = vGeo.boxes.ifEmpty { oGeo.boxes },
                                tables = vGeo.tables.ifEmpty { oGeo.tables },
                                hasEmbeddedImages = vGeo.hasEmbeddedImages || oGeo.hasEmbeddedImages,
                                pageWidthPts = vGeo.pageWidthPts.takeIf { it > 50f } ?: oGeo.pageWidthPts,
                                pageHeightPts = vGeo.pageHeightPts.takeIf { it > 50f } ?: oGeo.pageHeightPts,
                            )
                            oGeo != null -> oGeo.copy(hasEmbeddedImages = vGeo?.hasEmbeddedImages ?: oGeo.hasEmbeddedImages)
                            else -> vGeo
                        }
                    } else {
                        vectorGeometryByPage[pageNo]
                    }
                }
            val mergedGeoByPage = mergedGeometry.associateBy { it.page }
            val retaggedOcrBlocks = successfullyReplacedPages.flatMap { pageNo ->
                val oPage = ocrTextByPage[pageNo].orEmpty()
                val vPage = vectorTextByPage[pageNo].orEmpty()
                val vText = vPage.joinToString(" ") { it.text }
                val isOutlinedLabelP1 = pageNo == 1 &&
                    vPage.any { it.text.any(Char::isDigit) } &&
                    !isTextGarbled(vText) &&
                    hasMissingBillingLabels(vText, true)
                if (isOutlinedLabelP1) {
                    fuseVectorBlocksWithOcrBlocks(vPage, oPage)
                } else {
                    oPage
                }
            }.let { blks ->
                val boxes = mergedGeoByPage.values.flatMap { it.boxes }
                if (boxes.isNotEmpty()) TinyCvTableDetector.assignBlocksToBoxes(blks, boxes) else blks
            }
            val mergedBlocks = PdfBoxCoordinateExtractor.deduplicateOverlappingBlocks(
                vector.blocks.filterNot { it.page in successfullyReplacedPages } + retaggedOcrBlocks,
            )
            val mergedRows = PdfBoxCoordinateExtractor.groupBlocksIntoRows(
                mergedBlocks,
                yTolerance = OCR_Y_TOLERANCE,
            )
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

        /**
         * Returns the subset of pages that genuinely need OCR (sparse embedded-image pages,
         * garbled-CMap pages, or Page 1 with missing/outlined summary labels) so hybrid PDFs
         * never waste time or RAM rasterizing clean vector pages.
         */
        fun identifyPagesNeedingOcr(vector: PdfExtractionOutput.Blocks): Set<Int> {
            val byPage = vector.blocks.groupBy { it.page }
            val p1Text = byPage[1].orEmpty().joinToString(" ") { it.text }
            val p1HasData = AMOUNT_OR_DATE_HINT_RX.containsMatchIn(p1Text)
            val pages = mutableSetOf<Int>()
            for (geo in vector.pageGeometries) {
                val pageText = byPage[geo.page].orEmpty().joinToString(" ") { it.text }
                val isSparseImage = geo.hasEmbeddedImages && pageText.length < HYBRID_PAGE_VECTOR_TEXT_LIMIT
                val isGarbled = isTextGarbled(pageText)
                val p1Missing = geo.page == 1 && (!p1HasData || hasMissingBillingLabels(pageText, p1HasData))
                if (isSparseImage || isGarbled || p1Missing) {
                    pages += geo.page
                }
            }
            if (pages.isEmpty() && vector.blocks.isNotEmpty() && !p1HasData) {
                pages += 1
            }
            return pages
        }

        /**
         * Merges secondary re-OCR enhancement blocks (summary box / top banner passes) into [base]
         * without creating near-duplicate stacked blocks when the two passes differ by a single
         * OCR character (e.g. `"{1,40,000.00"` vs `"₹1,40,000.00"`).
         */
        internal fun mergeOcrEnhancementBlocks(
            base: List<TextBlock>,
            extra: List<TextBlock>,
        ): List<TextBlock> {
            if (extra.isEmpty()) return base
            if (base.isEmpty()) return extra
            val out = base.toMutableList()
            for (cand in extra) {
                val overlapIdx = out.indexOfFirst { existing ->
                    existing.page == cand.page && blocksSignificantlyOverlap(existing, cand)
                }
                if (overlapIdx < 0) {
                    out += cand
                } else {
                    val existing = out[overlapIdx]
                    if (ocrBlockQualityScore(cand.text) > ocrBlockQualityScore(existing.text)) {
                        out[overlapIdx] = cand.copy(
                            boxId = cand.boxId ?: existing.boxId,
                            bgColorRgb = cand.bgColorRgb ?: existing.bgColorRgb,
                        )
                    }
                }
            }
            return out
        }

        private fun blocksSignificantlyOverlap(a: TextBlock, b: TextBlock): Boolean {
            val ah = a.height.coerceAtLeast(8)
            val bh = b.height.coerceAtLeast(8)
            val interX = (minOf(a.xEnd, b.xEnd) - maxOf(a.x, b.x)).coerceAtLeast(0)
            val interY = (minOf(a.y + ah, b.y + bh) - maxOf(a.y, b.y)).coerceAtLeast(0)
            if (interX <= 0 || interY <= 0) return false
            val interArea = interX.toLong() * interY.toLong()
            val minArea = minOf(a.width.coerceAtLeast(1).toLong() * ah, b.width.coerceAtLeast(1).toLong() * bh)
            val yRatio = interY.toFloat() / minOf(ah, bh).toFloat()
            return yRatio >= 0.45f && interArea.toFloat() / minArea.toFloat() >= 0.45f
        }

        private fun ocrBlockQualityScore(text: String): Int {
            val t = text.trim()
            var score = t.count { it.isLetterOrDigit() }
            if (t.contains('₹') || t.contains("Rs.", ignoreCase = true)) score += 6
            if (Regex("\\d+(?:,\\d+)*\\.\\d{2}").containsMatchIn(t)) score += 8
            if (Regex("\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}").containsMatchIn(t)) score += 6
            score -= t.count { it in setOf('{', '}', '|', '~', '§', '?', '\uFFFD') } * 5
            return score
        }

        internal fun joinOcrElements(tokens: List<String>): String {
            if (tokens.isEmpty()) return ""
            val sb = StringBuilder(tokens.first())
            for (i in 1 until tokens.size) {
                val prev = tokens[i - 1]
                val cur = tokens[i]
                val glue = ATOMIC_OCR_PREFIX_RX.matches(prev) ||
                    ATOMIC_OCR_TAIL_RX.matches(cur) ||
                    (prev.endsWith(",") && cur.firstOrNull()?.isDigit() == true) ||
                    (prev.endsWith(".") && cur.all(Char::isDigit) && cur.length <= 2)
                if (!glue) sb.append(' ')
                sb.append(cur)
            }
            return sb.toString().replace(Regex("\\s+"), " ").trim()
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

        private fun fuseVectorBlocksWithOcrBlocks(
            vectorBlocks: List<TextBlock>,
            ocrBlocks: List<TextBlock>,
        ): List<TextBlock> {
            if (vectorBlocks.isEmpty()) return ocrBlocks
            if (ocrBlocks.isEmpty()) return vectorBlocks
            val keptOcr = ocrBlocks.filterNot { o ->
                vectorBlocks.any { v -> v.text.any(Char::isDigit) && blocksSignificantlyOverlap(v, o) }
            }
            return vectorBlocks + keptOcr
        }

        private val SUMMARY_BOX_KEYWORDS = listOf(
            "total", "minimum", "min.", "due", "limit", "available", "credit", "opening", "previous",
            "statement", "bill", "summary", "ending",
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
            // Example: `B,8K3K3K.K3K3 CR` or `BB,EK,KKK.KK` (require digit or 2-char decimal tail to avoid prose like "USD,EUR.GBP").
            val obfuscationRegex = Regex("(?:[`']*[A-Z0-9]+,)+[A-Z0-9]+\\.[A-Z0-9]{2,4}\\b")
            val obfuscatedMatches = obfuscationRegex.findAll(rawText).count { match ->
                val v = match.value
                val letters = v.count { it.isLetter() }
                val digits = v.count { it.isDigit() }
                val tail = v.substringAfterLast('.')
                letters > 2 && (digits > 0 || tail.length == 2)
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

        private val ATOMIC_OCR_PREFIX_RX = Regex("^(?:[₹$€£?{}|~§+\\-−–]|Rs\\.?|INR)$", RegexOption.IGNORE_CASE)
        private val ATOMIC_OCR_TAIL_RX = Regex("^(?:\\.\\d{1,2}|,\\d{2,3}(?:\\.\\d{1,2})?|CR|DR)$", RegexOption.IGNORE_CASE)
        private val OCR_AMOUNT_O_RX = Regex("(?<=[₹.,\\d])[Oo]+(?=$|[\\s\\d,.])")
        private val OCR_AMOUNT_ONE_RX = Regex("(?<=\\d)[lI|](?=$|[\\s\\d,.])|(?<=[₹.,])[lI|](?=\\d)|(?<=^|\\s)[lI|](?=,\\d{2,3}[,.]\\d{2}|\\d{1,3}\\.\\d{2}\\b)")
        private val OCR_DATE_FUZZY_RX = Regex("(?<=^|[\\s:(\\[])([Oo0-3lI|][Oo0-9lI|])\\s*([/.\\-])\\s*([Oo01lI|][Oo0-9lI|])\\s*\\2\\s*(2[Oo0-9]{3}|[Oo0-9]{2,4})\\b")

        internal fun normalizeOcrChunk(raw: String): String {
            var s = raw.replace('\u00A0', ' ').replace(Regex("[ \t]+"), " ").trim()
            if (s.isEmpty()) return s
            // Fix dates FIRST so leading '|' in dates like "|2.05.2O26" becomes "12.05.2026" instead of "₹2.05.2026".
            s = OCR_DATE_FUZZY_RX.replace(s) { m ->
                val d = m.groupValues[1].replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1').replace('|', '1')
                val sep = m.groupValues[2]
                val mo = m.groupValues[3].replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1').replace('|', '1')
                val y = m.groupValues[4].replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1').replace('|', '1')
                "$d$sep$mo$sep$y"
            }
            // Fix common OCR misreads for '₹' before digits (e.g., "?1,250.50", "{ 1,599.26", "Limit:{1,40,000.00" -> "₹...")
            s = s.replace(Regex("(^|[\\s:(\\[])[?{}|~§¿¬¢](?=\\s*\\d)"), "$1₹")
            // Insert space when currency symbol is glued directly after a word (e.g. "Due₹1,234.00" -> "Due ₹1,234.00")
            s = s.replace(Regex("([A-Za-z])([₹$€£])(?=\\s*\\d)"), "$1 $2")
            // Collapse spaces between currency symbol and digits (e.g., "₹ 950.00" -> "₹950.00")
            s = s.replace(Regex("([₹$€£])\\s+(?=\\d)"), "$1")
            // Normalize Unicode minus dashes in numeric contexts
            s = s.replace(Regex("[\u2212\u2013](?=\\s*[₹$€£\\d])"), "-")
            // Collapse stray spaces around commas inside numbers (e.g., "1, 40,000.00" -> "1,40,000.00")
            s = s.replace(Regex("(?<=\\d)\\s*,\\s*(?=\\d{2,3}(?:[,\\s]|\\.|\\b))"), ",")
            // Collapse spaces around decimal points (e.g., "950 . 00" -> "950.00")
            s = s.replace(Regex("(?<=\\d)\\s*\\.\\s*(?=[\\dOo]{2}\\b)"), ".")
            // Fix O -> 0 (including repeated OO decimals like ".OO") and l/I/| -> 1 strictly inside numeric tokens
            s = OCR_AMOUNT_O_RX.replace(s) { m -> "0".repeat(m.value.length) }
            s = OCR_AMOUNT_ONE_RX.replace(s, "1")
            // Normalize "Rs,1,500.00", "Rs : 1,500.00", "Rs.1,500.00" -> "Rs. 1,500.00"
            s = s.replace(Regex("(?i)\\bRs\\s*[.,:]?\\s*(?=[\\d₹])"), "Rs. ")
            // Collapse spaced CR/DR flags directly after amounts (e.g., "1,250.00 C R" -> "1,250.00 CR")
            s = s.replace(Regex("(?i)(?<=\\d)\\s+(C)\\s+(R)\\b"), " $1$2")
            s = s.replace(Regex("(?i)(?<=\\d)\\s+(D)\\s+(R)\\b"), " $1$2")
            return s
        }
    }
}
