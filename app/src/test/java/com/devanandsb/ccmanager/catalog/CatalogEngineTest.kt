package com.devanandsb.ccmanager.catalog

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CatalogEngineTest {

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun pipelineDir(): File? {
        val candidates = listOf(
            File("scripts/mitc_pipeline"),
            File("../scripts/mitc_pipeline"),
        )
        return candidates.firstOrNull { it.exists() }
    }

    @Test
    fun `kotlin decrypts python CNDB v2 and verifies HMAC plus tamper detection`() {
        val dir = pipelineDir()
        assumeTrue("scripts/mitc_pipeline fixtures not present", dir != null)
        val cndbFile = File(dir!!, "catalog.cndb")
        val keyFile = File(dir, "catalog_master.key")
        assumeTrue("catalog.cndb fixture not present", cndbFile.exists() && keyFile.exists())

        val raw = cndbFile.readBytes()
        val masterKey = hexToBytes(keyFile.readText())
        val reader = CndbCatalogReader(raw, masterKey)

        assertTrue(reader.totalCards >= 600)
        val millennia = reader.get("hdfc_millennia_credit_card")
        assertNotNull(millennia)
        assertEquals("Cashback", millennia!!.rewardUnitName)
        assertTrue(millennia.rewardAndCashbackRules.any { it.category == "ONLINE" && it.maxCapInr == 1000.0 })

        val hdfcSearch = reader.search("Regalia Gold", bankId = "HDFC")
        assertTrue(hdfcSearch.any { it.cardId == "hdfc_regalia_gold_hdfc_bank_credit_card" })

        // Verify 1-bit tamper rejection across body
        val tampered = raw.copyOf()
        tampered[tampered.size / 2] = (tampered[tampered.size / 2].toInt() xor 0x01).toByte()
        try {
            CndbCatalogReader(tampered, masterKey)
            fail("Expected SecurityException on tampered CNDB")
        } catch (_: SecurityException) {
            // expected
        }
    }

    @Test
    fun `kotlin verifies python ECDSA P-256 signed OTA patch and applies delta`() {
        val dir = pipelineDir()
        assumeTrue("scripts/mitc_pipeline fixtures not present", dir != null)
        val manifestFile = File(dir!!, "ota_patches/manifest.json")
        assumeTrue("OTA manifest fixture not present", manifestFile.exists())

        val manifest = CatalogJson.decodeFromString(OtaManifest.serializer(), manifestFile.readText())
        val latest = manifest.latestPatch!!
        val patchBytes = File(dir, "ota_patches/${latest.file}").readBytes()

        val delta = CndbCrypto.verifyAndDecodePatch(
            blob = patchBytes,
            expectedSha256Hex = latest.patchSha256,
            publicKeySpkiB64 = manifest.publicKeySpkiB64,
        )
        assertEquals(latest.version, delta.patchVersion)
        assertTrue(delta.cards.isNotEmpty())

        val airtel = delta.cards.first { it.cardId == "axis_airtel_axis_bank_credit_card" }
        assertTrue(airtel.rewardAndCashbackRules.any { it.category == "TELECOM" && it.dynamicCapBaseMultiplier == 2.0 })
        assertTrue(airtel.rewardAndCashbackRules.any { it.category == "FOOD_DELIVERY" && it.minSingleTxnInr == 499.0 })
        assertEquals(0, airtel.loungeAccess.domesticVisitsPerYear)

        // Verify 1-bit tamper on signed patch fails ECDSA verification
        val badPatch = patchBytes.copyOf()
        badPatch[badPatch.size - 5] = (badPatch[badPatch.size - 5].toInt() xor 0x01).toByte()
        try {
            CndbCrypto.verifyAndDecodePatch(badPatch, null, manifest.publicKeySpkiB64)
            fail("Expected SecurityException on tampered OTA patch")
        } catch (_: SecurityException) {
            // expected
        }
    }

    @Test
    fun `on-device devaluation engine parses complex circular rules`() {
        val base = CatalogCard(
            cardId = "test_card",
            bankId = "HDFC",
            cardName = "HDFC Bank Test Card",
        )
        val circular = """
            Revision effective July 1, 2026:
            1. 10% Cashback on Swiggy & Zomato capped at Rs 500 per month with minimum order value of Rs 299.
            2. Complimentary domestic airport lounge access requires spend of Rs 75,000 in the previous calendar quarter.
            3. 1% Cashback on all other eligible spends uncapped.
        """.trimIndent()

        val (patched, summary) = DevaluationEngine.parseAndApply(base, circular)
        assertEquals("Cashback", patched.rewardUnitName)
        assertEquals(1.0, patched.pointToInrRatio, 0.001)
        assertTrue(patched.loungeAccess.spendGateRequired)
        assertEquals(75000.0, patched.loungeAccess.minSpendGateInr, 0.001)
        assertEquals("PREVIOUS_CALENDAR_QUARTER", patched.loungeAccess.spendGateWindow)
        assertTrue(patched.rewardAndCashbackRules.any {
            it.category == "FOOD_DELIVERY" && it.maxCapInr == 500.0 && it.minSingleTxnInr == 299.0
        })
        assertTrue(patched.rewardAndCashbackRules.any {
            it.category == "BASE_ALL_OTHER" && it.effectiveCashbackPercent == 1.0 && it.capScope == "UNCAPPED"
        })
        assertTrue(summary.isNotBlank())
    }
}
