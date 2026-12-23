package com.devanandsb.ccmanager.statementparser.data

import android.content.Context
import android.net.Uri
import com.devanandsb.ccmanager.data.LocalLayoutHintStore
import com.devanandsb.ccmanager.domain.StatementDocumentClassifier
import com.devanandsb.ccmanager.domain.StatementDocumentType
import com.devanandsb.ccmanager.ingest.Parsers
import com.devanandsb.ccmanager.ingest.SpanRoleModel
import com.devanandsb.ccmanager.statementparser.data.extractor.MlKitOcrFallbackExtractor
import com.devanandsb.ccmanager.statementparser.data.extractor.PdfBoxCoordinateExtractor
import com.devanandsb.ccmanager.statementparser.data.extractor.PdfExtractionOutput
import com.devanandsb.ccmanager.statementparser.data.parser.BankPluginRegistry
import com.devanandsb.ccmanager.statementparser.data.parser.DynamicColumnDetector
import com.devanandsb.ccmanager.statementparser.data.parser.SummaryAndMathVerifier
import com.devanandsb.ccmanager.statementparser.data.parser.TransactionRowParser
import com.devanandsb.ccmanager.statementparser.domain.model.ExtractionEngine
import com.devanandsb.ccmanager.statementparser.domain.model.ParseOutcome
import com.devanandsb.ccmanager.statementparser.domain.model.ParsedStatementResult
import com.devanandsb.ccmanager.statementparser.domain.model.StatementSummary
import com.devanandsb.ccmanager.statementparser.domain.model.StatementTransaction
import com.devanandsb.ccmanager.statementparser.domain.model.TransactionType
import com.devanandsb.ccmanager.statementparser.domain.repository.StatementParserRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode

class StatementParserRepositoryImpl(
    context: Context,
    private val pdfBoxExtractor: PdfBoxCoordinateExtractor = PdfBoxCoordinateExtractor(context.applicationContext),
    private val mlKitOcrExtractor: MlKitOcrFallbackExtractor = MlKitOcrFallbackExtractor(context.applicationContext),
    private val columnDetector: DynamicColumnDetector = DynamicColumnDetector(),
    private val rowParser: TransactionRowParser = TransactionRowParser(columnDetector),
    private val bankPluginRegistry: BankPluginRegistry = BankPluginRegistry(),
    private val summaryAndMathVerifier: SummaryAndMathVerifier = SummaryAndMathVerifier(),
    private val layoutHintStore: LocalLayoutHintStore = LocalLayoutHintStore(context.applicationContext),
) : StatementParserRepository {

    init {
        SpanRoleModel.ensureLoaded(context.applicationContext)
    }

    override suspend fun parseStatement(uri: Uri, password: String?): ParseOutcome =
        withContext(Dispatchers.IO) {
            val (engine, extracted) = when (val vectorOut = pdfBoxExtractor.extract(uri, password)) {
                is PdfExtractionOutput.PasswordRequired -> {
                    return@withContext ParseOutcome.PasswordRequired(
                        incorrectAttempt = vectorOut.incorrectAttempt,
                    )
                }

                is PdfExtractionOutput.Error -> {
                    return@withContext ParseOutcome.Failure(vectorOut.message)
                }

                is PdfExtractionOutput.Blocks -> {
                    val p1Blocks = vectorOut.blocks.filter { it.page == 1 }
                    val p1Text = p1Blocks.joinToString(" ") { it.text }
                    val p1HasDigits = p1Blocks.any { it.text.any(Char::isDigit) }
                    val p1MissingLabels = MlKitOcrFallbackExtractor.hasMissingBillingLabels(p1Text, p1HasDigits)
                    val needsOcr = MlKitOcrFallbackExtractor.needsOcrFallback(
                        rawText = vectorOut.rawText,
                        blockCount = vectorOut.blocks.size,
                        page1HasAmountsOrDates = p1HasDigits,
                        page1Text = p1Text,
                    )
                    if (!needsOcr) {
                        ExtractionEngine.PDFBOX_VECTOR to vectorOut
                    } else {
                        // Zero, sparse, garbled CMap, vector-outline labels, or hybrid rasterized PDF -> offline ML Kit OCR fallback
                        when (val ocrOut = mlKitOcrExtractor.extract(uri, password)) {
                            is PdfExtractionOutput.PasswordRequired -> {
                                return@withContext ParseOutcome.PasswordRequired(
                                    incorrectAttempt = ocrOut.incorrectAttempt,
                                )
                            }

                            is PdfExtractionOutput.Error -> {
                                if (vectorOut.blocks.isNotEmpty()) {
                                    ExtractionEngine.PDFBOX_VECTOR to vectorOut
                                } else {
                                    return@withContext ParseOutcome.Failure(ocrOut.message)
                                }
                            }

                            is PdfExtractionOutput.Blocks -> {
                                val candidate = MlKitOcrFallbackExtractor.mergeHybridPages(vectorOut, ocrOut)
                                val vectorAlnum = vectorOut.rawText.count { it.isLetterOrDigit() }
                                val ocrAlnum = candidate.rawText.count { it.isLetterOrDigit() }
                                when {
                                    candidate.blocks.isEmpty() && vectorOut.blocks.isEmpty() -> {
                                        return@withContext ParseOutcome.Failure(
                                            "No readable text was detected in this PDF.",
                                        )
                                    }
                                    ocrAlnum > vectorAlnum || !p1HasDigits || p1MissingLabels || MlKitOcrFallbackExtractor.isTextGarbled(vectorOut.rawText) -> {
                                        ExtractionEngine.MLKIT_OCR to candidate
                                    }
                                    else -> {
                                        ExtractionEngine.PDFBOX_VECTOR to vectorOut
                                    }
                                }
                            }
                        }
                    }
                }
            }

            var bestEngine = engine
            var bestExtracted = extracted
            var bestResult = runPipeline(engine, extracted)

            // Hybrid PDF recovery: Page 1 has vector summary text, while later transaction pages are raster images,
            // or vector parsing failed accounting proof with garbled/missing labels.
            if (engine == ExtractionEngine.PDFBOX_VECTOR) {
                val p1Text = extracted.blocks.filter { it.page == 1 }.joinToString(" ") { it.text }
                val p1MissingLabels = MlKitOcrFallbackExtractor.hasMissingBillingLabels(
                    p1Text,
                    p1Text.any(Char::isDigit),
                )
                val noTxnsDespiteDue = bestResult.transactions.isEmpty() &&
                    (bestResult.summary.totalAmountDue ?: BigDecimal.ZERO) > BigDecimal.ZERO
                val hasAnyEmbeddedImages = extracted.pageGeometries.any { it.hasEmbeddedImages }
                val mismatchWithSparsePages = !bestResult.isMathVerified &&
                    bestResult.discrepancyAmount > BigDecimal("2.00") &&
                    (hasSparseLaterPages(extracted) || hasEmbeddedImagePagesAfterFirst(extracted) ||
                        (hasAnyEmbeddedImages && bestResult.summary.openingBalance != null && bestResult.summary.totalAmountDue != null))
                val isGarbledFallbackNeeded = !bestResult.isMathVerified &&
                    MlKitOcrFallbackExtractor.isTextGarbled(extracted.rawText)
                val missingCoreSummary = bestResult.summary.totalAmountDue == null || bestResult.summary.paymentDueDate == null
                if (noTxnsDespiteDue || mismatchWithSparsePages || isGarbledFallbackNeeded || (p1MissingLabels && missingCoreSummary)) {
                    val ocrOut = mlKitOcrExtractor.extract(uri, password)
                    if (ocrOut is PdfExtractionOutput.Blocks && ocrOut.blocks.isNotEmpty()) {
                        val candidate = MlKitOcrFallbackExtractor.mergeHybridPages(extracted, ocrOut)
                        val ocrResult = runPipeline(ExtractionEngine.MLKIT_OCR, candidate)
                        val ocrHasTxns = ocrResult.transactions.isNotEmpty()
                        val ocrHasBetterSummary = missingCoreSummary &&
                            ocrResult.summary.totalAmountDue != null &&
                            ocrResult.summary.paymentDueDate != null
                        val vecDiscrepancy = bestResult.discrepancyAmount
                        val ocrDiscrepancy = ocrResult.discrepancyAmount
                        if ((noTxnsDespiteDue && ocrHasTxns) ||
                            (ocrHasTxns && ocrResult.isMathVerified) ||
                            (ocrHasTxns && ocrDiscrepancy < vecDiscrepancy) ||
                            ocrHasBetterSummary ||
                            isGarbledFallbackNeeded
                        ) {
                            bestEngine = ExtractionEngine.MLKIT_OCR
                            bestExtracted = candidate
                            bestResult = ocrResult
                        }
                    }
                }
            }

            val summary = bestResult.summary
            val hasParsedSummary = summary.totalAmountDue != null && (
                summary.paymentDueDate != null ||
                    summary.statementDate != null ||
                    summary.creditLimit != null ||
                    summary.minimumAmountDue != null
                )
            when (
                val docType = StatementDocumentClassifier.classify(
                    rawText = bestExtracted.rawText,
                    hasParsedSummaryFields = hasParsedSummary,
                    parsedTransactionCount = bestResult.transactions.size,
                )
            ) {
                is StatementDocumentType.BankDocumentNotStatement ->
                    return@withContext ParseOutcome.Failure(docType.message())
                StatementDocumentType.NotValidStatement ->
                    return@withContext ParseOutcome.Failure(StatementDocumentType.NotValidStatement.MESSAGE)
                StatementDocumentType.Statement ->
                    ParseOutcome.Success(bestResult.copy(extractionEngine = bestEngine))
            }
        }

    private fun runPipeline(
        engine: ExtractionEngine,
        extracted: PdfExtractionOutput.Blocks,
    ): ParsedStatementResult {
        val page1Rows = extracted.rows.filter { row -> row.firstOrNull()?.page == 1 }
        val allTables = extracted.pageGeometries.flatMap { it.tables }
        val detectedBank = com.devanandsb.ccmanager.domain.Issuers.detect(extracted.rawText).orEmpty()
        val preferredAliases = if (detectedBank.isNotBlank()) layoutHintStore.getHints(detectedBank).toAliasMap() else emptyMap()
        val initialSummary = summaryAndMathVerifier.extractSummary(
            page1Rows = page1Rows,
            rawText = extracted.rawText,
            allRows = extracted.rows,
            pageTables = allTables,
            preferredAliases = preferredAliases,
        )

        val inferredYear = initialSummary.statementDate?.take(4)?.toIntOrNull()
            ?: initialSummary.paymentDueDate?.take(4)?.toIntOrNull()

        val detectedLayout = columnDetector.detect(extracted.rows, allTables)
        val tabularTxns = if (detectedLayout != null) {
            rowParser.parseRows(
                rows = extracted.rows,
                layout = detectedLayout,
                inferredYear = inferredYear,
                tables = allTables,
            )
        } else {
            emptyList()
        }

        val transactions = tabularTxns.ifEmpty {
            bankPluginRegistry.parseFallback(
                rawText = extracted.rawText,
                rows = extracted.rows,
            )
        }

        val (reconciledSummary, math) = summaryAndMathVerifier.reconcileAndVerify(
            summary = initialSummary,
            transactions = transactions,
            page1Rows = page1Rows,
        )

        val primaryResult = ParsedStatementResult(
            summary = reconciledSummary,
            transactions = transactions,
            extractionEngine = engine,
            totalDebits = math.totalDebits,
            totalCredits = math.totalCredits,
            isMathVerified = math.isMathVerified,
            discrepancyAmount = math.discrepancyAmount,
            pageCount = extracted.pageCount,
        )

        // Cross-verify & backfill with the unified ingest engine (SpanRoleModel MLP +
        // SpatialSummaryExtractor + StatementEnsemble + StatementReconciler) whenever primary UI
        // parsing is unverified or missing ANY summary field or transactions.
        val missingAnyField = primaryResult.summary.totalAmountDue == null ||
            primaryResult.summary.minimumAmountDue == null ||
            primaryResult.summary.paymentDueDate == null ||
            primaryResult.summary.statementDate == null ||
            primaryResult.summary.creditLimit == null ||
            primaryResult.summary.availableCredit == null ||
            primaryResult.summary.openingBalance == null ||
            primaryResult.summary.cardLast4Digits == null ||
            primaryResult.summary.bankName == null ||
            primaryResult.transactions.isEmpty()
        if (!primaryResult.isMathVerified || missingAnyField) {
            val ingestResult = runIngestEnsembleFallback(engine, extracted, primaryResult.summary)
            if (ingestResult != null) {
                if (shouldPreferIngestResult(primaryResult, ingestResult)) {
                    return ingestResult
                }
                // Primary is verified / better overall, but backfill any blank summary fields from ingest.
                val enrichedSummary = primaryResult.summary.copy(
                    totalAmountDue = primaryResult.summary.totalAmountDue ?: ingestResult.summary.totalAmountDue,
                    minimumAmountDue = primaryResult.summary.minimumAmountDue ?: ingestResult.summary.minimumAmountDue,
                    creditLimit = primaryResult.summary.creditLimit ?: ingestResult.summary.creditLimit,
                    availableCredit = primaryResult.summary.availableCredit ?: ingestResult.summary.availableCredit,
                    statementDate = primaryResult.summary.statementDate ?: ingestResult.summary.statementDate,
                    paymentDueDate = primaryResult.summary.paymentDueDate ?: ingestResult.summary.paymentDueDate,
                    statementPeriod = primaryResult.summary.statementPeriod ?: ingestResult.summary.statementPeriod,
                    cardLast4Digits = primaryResult.summary.cardLast4Digits ?: ingestResult.summary.cardLast4Digits,
                    bankName = primaryResult.summary.bankName ?: ingestResult.summary.bankName,
                    openingBalance = primaryResult.summary.openingBalance ?: ingestResult.summary.openingBalance,
                    currentPurchases = primaryResult.summary.currentPurchases ?: ingestResult.summary.currentPurchases,
                )
                return primaryResult.copy(summary = enrichedSummary)
            }
        }
        return primaryResult
    }

    private fun runIngestEnsembleFallback(
        engine: ExtractionEngine,
        extracted: PdfExtractionOutput.Blocks,
        baseSummary: StatementSummary,
    ): ParsedStatementResult? = runCatching {
        val pages = MlKitOcrFallbackExtractor.toPageLayouts(extracted)
        val detectedBank = baseSummary.bankName ?: com.devanandsb.ccmanager.domain.Issuers.detect(extracted.rawText).orEmpty()
        val preferredAliases = if (detectedBank.isNotBlank()) layoutHintStore.getHints(detectedBank).toAliasMap() else emptyMap()
        val parsed = Parsers.parseWithRedesignFallback(
            issuer = detectedBank,
            text = extracted.rawText,
            received = null,
            pages = pages,
            preferredAliases = preferredAliases,
        )
        val validation = Parsers.validate(parsed)

        fun paiseToBd(p: Long?): BigDecimal? = p?.let {
            BigDecimal.valueOf(it).divide(BigDecimal(100), 2, RoundingMode.HALF_UP)
        }

        val txns = parsed.lines.map { line ->
            StatementTransaction(
                date = line.date.toString(),
                description = TransactionRowParser.maskCardNumbers(line.description),
                amount = BigDecimal.valueOf(line.amountPaise).divide(BigDecimal(100), 2, RoundingMode.HALF_UP),
                type = if (line.isCredit) TransactionType.CREDIT else TransactionType.DEBIT,
                page = 1,
            )
        }
        val debits = txns.filter { it.type == TransactionType.DEBIT }
            .fold(BigDecimal.ZERO) { acc, t -> acc + t.amount }
            .setScale(2, RoundingMode.HALF_UP)
        val credits = txns.filter { it.type == TransactionType.CREDIT }
            .fold(BigDecimal.ZERO) { acc, t -> acc + t.amount }
            .setScale(2, RoundingMode.HALF_UP)
        val openBd = paiseToBd(parsed.openingPaise) ?: baseSummary.openingBalance
        val tadBd = paiseToBd(parsed.totalDuePaise) ?: baseSummary.totalAmountDue
        val disc = if (openBd != null && tadBd != null) {
            (openBd + debits - credits - tadBd).abs().setScale(2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        }
        val mergedSummary = baseSummary.copy(
            totalAmountDue = tadBd,
            minimumAmountDue = paiseToBd(parsed.minDuePaise) ?: baseSummary.minimumAmountDue,
            statementDate = parsed.statementDate?.toString() ?: baseSummary.statementDate,
            paymentDueDate = parsed.dueDate?.toString() ?: baseSummary.paymentDueDate,
            statementPeriod = baseSummary.statementPeriod ?: if (parsed.periodStart != null && parsed.statementDate != null) {
                "${parsed.periodStart} to ${parsed.statementDate}"
            } else null,
            cardLast4Digits = parsed.last4 ?: baseSummary.cardLast4Digits,
            openingBalance = openBd,
            creditLimit = paiseToBd(parsed.creditLimitPaise) ?: baseSummary.creditLimit,
            bankName = baseSummary.bankName ?: summaryAndMathVerifier.extractSummary(emptyList(), extracted.rawText).bankName,
        )
        ParsedStatementResult(
            summary = mergedSummary,
            transactions = txns,
            extractionEngine = engine,
            totalDebits = debits,
            totalCredits = credits,
            isMathVerified = validation.ok && openBd != null && tadBd != null && disc <= BigDecimal("1.00"),
            discrepancyAmount = disc,
            pageCount = extracted.pageCount,
        )
    }.getOrNull()

    private fun shouldPreferIngestResult(
        primary: ParsedStatementResult,
        ingest: ParsedStatementResult,
    ): Boolean {
        if (ingest.isMathVerified && !primary.isMathVerified) return true
        // Never replace a math-verified result with an unverified one.
        if (primary.isMathVerified && !ingest.isMathVerified) return false
        val primaryComplete = summaryCompletenessScore(primary)
        val ingestComplete = summaryCompletenessScore(ingest)
        if (ingestComplete > primaryComplete) return true
        if (ingest.transactions.isNotEmpty() && primary.transactions.isEmpty()) return true
        return !primary.isMathVerified && ingest.discrepancyAmount < primary.discrepancyAmount
    }

    private fun summaryCompletenessScore(result: ParsedStatementResult): Int =
        (if (result.summary.totalAmountDue != null) 2 else 0) +
            (if (result.summary.paymentDueDate != null) 2 else 0) +
            (if (result.summary.creditLimit != null) 1 else 0) +
            (if (result.summary.availableCredit != null) 1 else 0) +
            (if (result.summary.minimumAmountDue != null) 1 else 0) +
            (if (result.summary.openingBalance != null) 1 else 0) +
            (if (result.summary.statementDate != null) 1 else 0) +
            (if (result.summary.cardLast4Digits != null) 1 else 0) +
            (if (result.transactions.isNotEmpty()) 2 else 0)

    private fun hasSparseLaterPages(extracted: PdfExtractionOutput.Blocks): Boolean {
        if (extracted.pageCount <= 1) return false
        val byPage = extracted.blocks.groupBy { it.page }
        return (2..extracted.pageCount).any { pageNo ->
            byPage[pageNo].orEmpty().sumOf { it.text.length } < 45
        }
    }

    private fun hasEmbeddedImagePagesAfterFirst(extracted: PdfExtractionOutput.Blocks): Boolean =
        extracted.pageGeometries.any { it.page > 1 && it.hasEmbeddedImages }
}
