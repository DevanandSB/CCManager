package com.devanandsb.ccmanager.ingest

import org.junit.Assert.assertEquals
import org.junit.Test
import com.devanandsb.ccmanager.domain.CardNumbers
import com.devanandsb.ccmanager.statementparser.data.extractor.MlKitOcrFallbackExtractor

class RegexTest {
    @Test
    fun testRegex() {
        val rawText = "Total Amount Due Rs. 1,250.00 Payment Due Date 10/12/2026 \n amazon.com Pvt. Ltd. BANGALORE,560001.INDIA 1,200.00"
        println(MlKitOcrFallbackExtractor.isTextGarbled(rawText))
    }

    @Test
    fun testExtractCardPrefillWithFullNumberExpiryAndCvv() {
        val sampleStatementText = """
            HDFC BANK CREDIT CARD STATEMENT
            Card Number: 4532 0151 1283 0366
            Valid Thru: 05/28
            CVV: 123
            Total Amount Due: Rs. 10,500.00
            Payment Due Date: 15/06/2026
        """.trimIndent()

        val prefill = StatementSync.extractCardPrefill(sampleStatementText)

        assertEquals("HDFC Bank", prefill.issuer)
        assertEquals("4532015112830366", prefill.cardNumber)
        assertEquals("0366", prefill.last4)
        assertEquals("05/28", prefill.expiry)
        assertEquals("123", prefill.cvv)
        assertEquals("Visa", prefill.network)
    }

    @Test
    fun testExtractCardPrefillICICIWithDashesAndSecurityCode() {
        val sampleStatementText = """
            ICICI Bank Credit Card Statement
            Credit Card No: 4532-0151-1283-0366
            Expiry Date: 11/2029
            Security Code: 987
            Total Amount Due: Rs. 5,000.00
        """.trimIndent()

        val prefill = StatementSync.extractCardPrefill(sampleStatementText)

        assertEquals("ICICI Bank", prefill.issuer)
        assertEquals("4532015112830366", prefill.cardNumber)
        assertEquals("0366", prefill.last4)
        assertEquals("11/29", prefill.expiry)
        assertEquals("987", prefill.cvv)
        assertEquals("Visa", prefill.network)
    }

    @Test
    fun testOfflineNetworkDetectionForRupayDinersMastercardAmex() {
        assertEquals("RuPay", CardNumbers.detectNetwork("6071234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("6521234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("8100234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("8500234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("8900234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("5085234567890123"))
        assertEquals("RuPay", CardNumbers.detectNetwork("3560234567890123"))

        assertEquals("Diners", CardNumbers.detectNetwork("36123456789012"))
        assertEquals("Amex", CardNumbers.detectNetwork("378282246310005"))
        assertEquals("Mastercard", CardNumbers.detectNetwork("5241234567890123"))
        assertEquals("Mastercard", CardNumbers.detectNetwork("2221234567890123"))
        assertEquals("Visa", CardNumbers.detectNetwork("4532015112830366"))
        assertEquals("Discover", CardNumbers.detectNetwork("6011123456789012"))
        assertEquals("JCB", CardNumbers.detectNetwork("3528123456789012"))
        assertEquals("UnionPay", CardNumbers.detectNetwork("6200123456789012"))

        val textRupay = "Tata Neu HDFC Bank RuPay Credit Card Statement. Card Ending: XXXX-1234."
        val prefillRupay = StatementSync.extractCardPrefill(textRupay)
        assertEquals("RuPay", prefillRupay.network)

        val textDiners = "HDFC Bank Diners Club Black Credit Card Statement. Card Ending: XXXX-5678."
        val prefillDiners = StatementSync.extractCardPrefill(textDiners)
        assertEquals("Diners", prefillDiners.network)
    }
}
