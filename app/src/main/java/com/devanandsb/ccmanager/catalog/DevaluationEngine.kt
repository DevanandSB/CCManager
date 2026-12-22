package com.devanandsb.ccmanager.catalog

import android.content.Context
import android.net.Uri
import com.devanandsb.ccmanager.security.SecurityGuard
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * On-device AI/NLP Devaluation Engine.
 * Reads uploaded MITC/KFS PDFs (PDFBox) or devaluation email screenshots (ML Kit OCR),
 * extracts structural devaluation changes (rate cuts, dynamic base multipliers, partner replacements,
 * minimum order values, lounge cuts, spend gates, exclusions), and applies them to the internal encrypted DB.
 */
object DevaluationEngine {

    private val KNOWN_MERCHANTS = listOf(
        "Airtel Thanks", "Zomato", "Blinkit", "District Movies", "Swiggy", "BigBasket",
        "Amazon", "Flipkart", "Myntra", "BookMyShow", "Uber", "SmartBuy", "IndiGo", "PhonePe",
    )

    private val CATEGORY_KEYWORDS = listOf(
        "TELECOM" to listOf("airtel mobile", "broadband", "wifi", "dth", "telecom", "recharge"),
        "UTILITY" to listOf("utility", "utilities", "electricity", "gas", "water"),
        "FOOD_DELIVERY" to listOf("swiggy", "zomato", "blinkit", "bigbasket", "district", "food delivery"),
        "GROCERY" to listOf("grocery", "supermarket", "dmart"),
        "TRAVEL_FLIGHTS" to listOf("flight", "airline", "indigo", "air india", "travel edge"),
        "TRAVEL_HOTELS" to listOf("hotel", "stay", "makemytrip"),
        "FUEL" to listOf("fuel", "petrol", "diesel", "indianoil", "hpcl", "bpcl"),
        "UPI" to listOf("upi", "scan & pay", "super.money"),
        "ONLINE" to listOf("online", "e-commerce", "ecom", "amazon", "flipkart", "myntra"),
        "DINING" to listOf("dining", "restaurant", "eazydiner"),
        "PARTNER_MERCHANTS" to listOf("preferred partner", "partner", "smartbuy"),
        "BASE_ALL_OTHER" to listOf("all other", "other eligible", "base cashback", "retail spend"),
    )

    suspend fun extractTextFromPdfUri(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bytes = SecurityGuard.readBytesBounded(stream, 20_000_000, "PDF")
            try {
                PDDocument.load(bytes).use { doc ->
                    PDFTextStripper().getText(doc).trim()
                }
            } finally {
                bytes.fill(0)
            }
        } ?: ""
    }

    suspend fun extractTextFromScreenshotUri(context: Context, uri: Uri): String {
        val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            recognizer.process(image).await().text.trim()
        } finally {
            recognizer.close()
        }
    }

    fun splitLogicalClauses(text: String): List<String> {
        val clauses = mutableListOf<String>()
        val cur = mutableListOf<String>()
        val itemStart = Regex("""^(?:\d+[.)]|[•\-\*]|\(?[a-z]\))\s+""", RegexOption.IGNORE_CASE)
        for (raw in text.lines()) {
            val s = raw.trim().replace(Regex("""\s+"""), " ")
            if (s.isEmpty()) {
                if (cur.isNotEmpty()) {
                    clauses += cur.joinToString(" ")
                    cur.clear()
                }
                continue
            }
            if (itemStart.containsMatchIn(s) && cur.isNotEmpty()) {
                clauses += cur.joinToString(" ")
                cur.clear()
                cur += s
            } else {
                cur += s
                if (s.endsWith(".")) {
                    clauses += cur.joinToString(" ")
                    cur.clear()
                }
            }
        }
        if (cur.isNotEmpty()) clauses += cur.joinToString(" ")
        return clauses
    }

    fun parseAndApply(baseCard: CatalogCard, documentText: String): Pair<CatalogCard, String> {
        val text = documentText.trim()
        val lowAll = text.lowercase()
        val notes = mutableListOf<String>()

        var updatedLounge = baseCard.loungeAccess
        val loungeDiscontinued = Regex(
            """(?:complimentary\s+)?(?:domestic\s+)?(?:airport\s+)?lounge\s+access[^\n.]{0,60}?(?:discontinued|withdrawn|removed|0\s+visits)""",
            RegexOption.IGNORE_CASE,
        )
        val loungeGateRegexA = Regex(
            """(?:spend|spending)\s+(?:of\s+)?(?:rs\.?|inr|₹)?\s*([\d,]+)\s*(?:or\s+more\s+)?(?:in\s+(?:the\s+)?(?:previous|preceding|each|per)\s+(?:calendar\s+)?(quarter|month))[^\n]{0,80}?lounge""",
            RegexOption.IGNORE_CASE,
        )
        val loungeGateRegexB = Regex(
            """lounge[^\n]{0,80}?(?:spend|spending)\s+(?:of\s+)?(?:rs\.?|inr|₹)?\s*([\d,]+)\s*(?:in\s+(?:the\s+)?(?:previous|preceding|each|per)\s+(?:calendar\s+)?(quarter|month))""",
            RegexOption.IGNORE_CASE,
        )
        if (loungeDiscontinued.containsMatchIn(text)) {
            updatedLounge = CatalogLoungeAccess()
            notes += "Lounge discontinued"
        } else {
            (loungeGateRegexA.find(text) ?: loungeGateRegexB.find(text))?.let { m ->
                val gateAmt = m.groupValues[1].replace(",", "").toDoubleOrNull()
                if (gateAmt != null && gateAmt >= 1000.0) {
                    val isMonth = m.groupValues[2].lowercase().contains("month")
                    updatedLounge = updatedLounge.copy(
                        spendGateRequired = true,
                        minSpendGateInr = gateAmt,
                        spendGateWindow = if (isMonth) "PREVIOUS_CALENDAR_MONTH" else "PREVIOUS_CALENDAR_QUARTER",
                    )
                    notes += "Lounge gate ₹${gateAmt.toInt()}"
                }
            }
        }

        val pctRegex = Regex("""(\d+(?:\.\d+)?)\s*%\s*(?:[a-z]+\s+){0,2}?(?:cash\s*back|value\s*back|reward|back)""", RegexOption.IGNORE_CASE)
        val dynRegex = Regex("""(\d+(?:\.\d+)?)\s*x\s+(?:of\s+)?(?:the\s+)?(?:\d+(?:\.\d+)?%\s*)?base\s+cashback""", RegexOption.IGNORE_CASE)
        val capRegex = Regex("""(?:capped\s+at|cap\s+of|up\s*to)\s*(?:rs\.?|inr|₹)\s*([\d,]+)""", RegexOption.IGNORE_CASE)
        val minRegex = Regex("""min(?:imum)?\s*(?:order|txn|transaction)(?:\s+value)?\s*(?:of\s*)?(?:rs\.?|inr|₹)\s*([\d,]+)""", RegexOption.IGNORE_CASE)

        val newRules = mutableListOf<CatalogRewardRule>()
        val seenCats = mutableSetOf<String>()

        for (clause in splitLogicalClauses(text)) {
            val low = clause.lowercase()
            if ((low.contains("old rule") || low.contains("previously") || low.contains("replaced")) && !low.contains("replaced with")) {
                continue
            }
            val pm = pctRegex.find(clause) ?: continue
            val pct = pm.groupValues[1].toDoubleOrNull() ?: continue
            if (pct <= 0.0 || pct > 35.0) continue

            val cat = CATEGORY_KEYWORDS.firstOrNull { (_, kws) -> kws.any { low.contains(it) } }?.first ?: "BASE_ALL_OTHER"
            if (!seenCats.add(cat)) continue

            val merchSrc = if (low.contains("replaced with")) clause.substringAfter("replaced with") else clause
            val merchants = KNOWN_MERCHANTS.filter { merchSrc.lowercase().contains(it.lowercase()) }
            val dynMult = dynRegex.find(low)?.groupValues?.get(1)?.toDoubleOrNull()
            val capInr = if (dynMult == null) capRegex.find(clause)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() else null
            val minTxn = minRegex.find(clause)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: 0.0
            val uncapped = low.contains("uncapped") || (cat == "BASE_ALL_OTHER" && capInr == null && dynMult == null)
            val cyc = when {
                low.contains("quarter") -> "QUARTERLY"
                low.contains("calendar month") -> "CALENDAR_MONTH"
                else -> "STATEMENT_CYCLE"
            }

            newRules += CatalogRewardRule(
                ruleId = "local_deval_${cat.lowercase()}_${newRules.size + 1}",
                category = cat,
                partnerMerchants = merchants,
                effectiveCashbackPercent = pct,
                minSingleTxnInr = minTxn,
                maxCapInr = capInr,
                dynamicCapBaseMultiplier = dynMult,
                capNote = if (dynMult != null || minTxn > 0.0) clause.take(140) else null,
                capScope = if (uncapped) "UNCAPPED" else "PER_RULE_BUCKET",
                capResetCycle = cyc,
            )
            notes += "$cat: $pct%" + when {
                dynMult != null -> " (${dynMult}x base)"
                capInr != null -> " (cap ₹${capInr.toInt()})"
                else -> ""
            }
        }

        val updatedRules = if (newRules.isNotEmpty()) newRules else baseCard.rewardAndCashbackRules
        val updatedUnit = if (newRules.isNotEmpty() && lowAll.contains("cashback") && newRules.all { it.rawPointsEarned == null }) {
            "Cashback"
        } else {
            baseCard.rewardUnitName
        }
        val updatedRatio = if (updatedUnit == "Cashback") 1.0 else baseCard.pointToInrRatio

        val patchedCard = baseCard.copy(
            rewardUnitName = updatedUnit,
            pointToInrRatio = updatedRatio,
            rewardAndCashbackRules = updatedRules,
            loungeAccess = updatedLounge,
            metadata = baseCard.metadata.copy(extractionStatus = "COMPLETE"),
        )
        return patchedCard to (if (notes.isEmpty()) "Rules updated from document" else notes.take(4).joinToString("; "))
    }
}
