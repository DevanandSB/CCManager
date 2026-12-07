package com.devanandsb.ccmanager.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class SecurityEngineTest {

    @Test
    fun `samsung knox detected for hardware chip, tee, and software`() {
        val chip = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_CHIP,
            manufacturer = "samsung",
            hasKnoxSignals = true,
        )
        assertEquals("Secured by Knox", chip.badgeLabel)
        assertEquals("Hardware Chip", chip.levelTag)
        assertEquals(SecurityVendor.SAMSUNG_KNOX, chip.vendor)
        assertTrue(chip.isHardwareBacked)
        assertTrue(chip.hasSecurityChip)

        val tee = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_TEE,
            manufacturer = "samsung",
            hasKnoxSignals = true,
        )
        assertEquals("Secured by Knox", tee.badgeLabel)
        assertEquals("Hardware TEE", tee.levelTag)
        assertTrue(tee.isHardwareBacked)
        assertFalse(tee.hasSecurityChip)
    }

    @Test
    fun `google titan m2 and titan m detected on pixel strongbox`() {
        val titanM2 = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_CHIP,
            manufacturer = "Google",
            hardware = "husky",
            socManufacturer = "Google",
            socModel = "Tensor G3",
        )
        assertEquals("Secured by Google Titan", titanM2.badgeLabel)
        assertEquals("Google Titan M2", titanM2.providerName)
        assertEquals("Hardware Chip", titanM2.levelTag)
        assertTrue(titanM2.chipDetail.contains("Titan M2"))

        val titanM = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_CHIP,
            manufacturer = "Google",
            hardware = "sunfish",
            socManufacturer = "QTI",
            socModel = "SM7150",
        )
        assertEquals("Secured by Google Titan", titanM.badgeLabel)
        assertEquals("Google Titan M", titanM.providerName)
        assertTrue(titanM.chipDetail.contains("Titan M"))
    }

    @Test
    fun `motorola thinkshield protects tee and software devices`() {
        val motoTee = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_TEE,
            manufacturer = "motorola",
            hasThinkShieldSignals = true,
        )
        assertEquals("Secured by ThinkShield", motoTee.badgeLabel)
        assertEquals("Hardware TEE", motoTee.levelTag)
        assertTrue(motoTee.isHardwareBacked)

        val motoSoft = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.SOFTWARE,
            manufacturer = "motorola",
            hasThinkShieldSignals = true,
        )
        assertEquals("Secured by ThinkShield", motoSoft.badgeLabel)
        assertEquals("Software", motoSoft.levelTag)
        assertFalse(motoSoft.isHardwareBacked)
    }

    @Test
    fun `generic oem fallback picks strongbox, tee, or software vault`() {
        val strongBox = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_CHIP,
            manufacturer = "OnePlus",
            socManufacturer = "Qualcomm",
        )
        assertEquals("Secured by StrongBox", strongBox.badgeLabel)
        assertEquals("Hardware Chip", strongBox.levelTag)
        assertTrue(strongBox.chipDetail.contains("Qualcomm SPU"))

        val tee = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_TEE,
            manufacturer = "Xiaomi",
        )
        assertEquals("Secured by Hardware TEE", tee.badgeLabel)
        assertEquals("Hardware TEE", tee.levelTag)

        val software = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.SOFTWARE,
            manufacturer = "Generic",
        )
        assertEquals("Secured by Software Vault", software.badgeLabel)
        assertEquals("Software", software.levelTag)
        assertFalse(software.isHardwareBacked)
    }

    @Test
    fun `hkdf and raw aes-gcm envelope bind aad and reject tampering`() {
        val ikm = ByteArray(32) { (it + 7).toByte() }
        val salt = "com.devanandsb.ccmanager|sig".toByteArray()
        val k1 = Keys.hkdfSha256(ikm, salt, "CCManager:state:prefs:v1".toByteArray(), 32)
        val k2 = Keys.hkdfSha256(ikm, salt, "CCManager:state:ui_state:v1".toByteArray(), 32)
        assertEquals(32, k1.size)
        assertNotEquals(k1.toList(), k2.toList())

        val aad = "CCManager:state:prefs:v1".toByteArray()
        val plain = """{"app_lock_enabled":true}""".toByteArray()
        val sealed = Keys.encryptWithRawKey(k1, plain, aad)
        val opened = Keys.decryptWithRawKey(k1, sealed, aad)
        assertArrayEquals(plain, opened)

        // Wrong AAD (ciphertext transplanted to another store) must fail authentication.
        assertThrows(AEADBadTagException::class.java) {
            Keys.decryptWithRawKey(k1, sealed, "CCManager:state:other:v1".toByteArray())
        }

        // Single-bit ciphertext modification must fail authentication.
        val tampered = sealed.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0x01).toByte()
        assertThrows(AEADBadTagException::class.java) {
            Keys.decryptWithRawKey(k1, tampered, aad)
        }
    }

    @Test
    fun `signing challenge produces deterministic canonical payload`() {
        val c = SigningChallenge(
            challengeNonce = "nonce_abc123",
            payloadHash = "deadbeef",
            title = "Verify card reveal",
        )
        assertEquals("nonce_abc123|deadbeef", c.canonicalBytes().toString(Charsets.UTF_8))
    }

    @Test
    fun `memory backed card secret wipes buffers cleanly`() {
        val pan = "4111111111111111".toCharArray()
        val cvv = "999".toCharArray()
        val expiry = "12/29".toCharArray()
        val tok = "tok_12345".toCharArray()
        val secret = com.devanandsb.ccmanager.ui.MemoryBackedCardSecret(pan, cvv, expiry, tok)
        assertEquals("4111111111111111", secret.panString())
        assertEquals("999", secret.cvvString())
        assertEquals("12/29", secret.expiryString())
        assertEquals("tok_12345", secret.tokenReferenceString())

        secret.wipe()
        assertEquals("", secret.panString())
        assertEquals("", secret.cvvString())
        assertEquals("", secret.expiryString())
        assertEquals("", secret.tokenReferenceString())
    }

    @Test
    fun `runtime integrity report reports clean vs compromised states`() {
        val clean = RuntimeIntegrityReport(
            debuggerDetected = false,
            emulatorDetected = false,
            rootDetected = false,
            hookingDetected = false,
            unofficialBuild = false,
            findings = emptyList(),
        )
        assertTrue(clean.isClean)

        val hooked = RuntimeIntegrityReport(
            debuggerDetected = false,
            emulatorDetected = false,
            rootDetected = false,
            hookingDetected = true,
            unofficialBuild = false,
            findings = listOf("Runtime instrumentation or hooking activity was detected."),
        )
        assertFalse(hooked.isClean)
        assertEquals("Runtime instrumentation or hooking activity was detected.", hooked.primaryWarning)
    }
}
