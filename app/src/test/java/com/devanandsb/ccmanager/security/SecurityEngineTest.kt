package com.devanandsb.ccmanager.security

import com.devanandsb.ccmanager.data.CardSecret
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class SecurityEngineTest {

    private class InMemoryVaultBackend : Vault.CryptoBackend {
        private val keys = HashMap<String, SecretKey>()

        override fun getOrCreate(
            alias: String,
            requireAuth: Boolean,
            preferStrongBox: Boolean,
            unlockedDeviceRequired: Boolean,
        ): SecretKey = keys.getOrPut(alias) {
            val material = ByteArray(32) { idx -> ((alias.hashCode() + idx * 17) and 0xFF).toByte() }
            SecretKeySpec(material, "AES")
        }

        override fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?): ByteArray =
            Keys.encryptWithRawKey(key.encoded, plain, aad)

        override fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray =
            Keys.decryptWithRawKey(key.encoded, blob, aad)

        override fun delete(alias: String) {
            keys.remove(alias)
        }

        override fun isInvalidated(e: Throwable): Boolean = false
    }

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
    fun `vault binds cardId in gcm aad and rejects cross-card ciphertext swap`() {
        val originalBackend = Vault.backend
        Vault.backend = InMemoryVaultBackend()
        try {
            val draft = SecretDraft("4111111111111111", "12/29", "742", "DEV ANAND")
            val encV4 = Vault.encrypt(cardId = 101L, d = draft, requireAuth = true)
            val secretCard101 = CardSecret(101L, encV4.number, encV4.expiry, encV4.cvv, encV4.holder)

            val decrypted = Vault.decryptSensitive(cardId = 101L, s = secretCard101, deviceSecure = true)
            try {
                assertEquals("4111111111111111", String(decrypted.number))
                assertEquals("12/29", String(decrypted.expiry))
                assertEquals("742", String(decrypted.cvv))
                assertEquals("DEV ANAND", String(decrypted.holder))
            } finally {
                decrypted.wipe()
            }
            assertTrue(decrypted.number.all { it == '\u0000' })
            assertTrue(decrypted.cvv.all { it == '\u0000' })

            // Swapping Card 101's ciphertexts into Card 202 must fail GCM AAD verification.
            val swappedNumberSecret = CardSecret(202L, encV4.number, null, null, null)
            val ex = assertThrows(Vault.KeyLost::class.java) {
                Vault.decrypt(cardId = 202L, s = swappedNumberSecret, deviceSecure = true)
            }
            assertTrue(ex.cause is AEADBadTagException)

            val swappedCvvSecret = CardSecret(202L, null, null, encV4.cvv, null)
            assertThrows(Vault.KeyLost::class.java) {
                Vault.decrypt(cardId = 202L, s = swappedCvvSecret, deviceSecure = true)
            }

            // V2 unauthenticated blobs also bind cardId in AAD.
            val encV2 = Vault.encrypt(cardId = 101L, d = draft, requireAuth = false)
            val swappedV2 = CardSecret(202L, encV2.number, null, null, null)
            assertThrows(Vault.KeyLost::class.java) {
                Vault.decrypt(cardId = 202L, s = swappedV2, deviceSecure = false)
            }
        } finally {
            Vault.backend = originalBackend
        }
    }

    @Test
    fun `vault rejects unauthenticated downgrade on secure device unless migrating`() {
        val originalBackend = Vault.backend
        Vault.backend = InMemoryVaultBackend()
        try {
            val draft = SecretDraft("4111111111111111", "08/30", "123", "")
            val encV2 = Vault.encrypt(cardId = 7L, d = draft, requireAuth = false)
            val downgradedSecret = CardSecret(7L, encV2.number, encV2.expiry, encV2.cvv, encV2.holder)

            // On a secure device, decrypt without explicit migration must reject V2 blob.
            assertThrows(SecurityException::class.java) {
                Vault.decrypt(cardId = 7L, s = downgradedSecret, deviceSecure = true, allowLegacyMigration = false)
            }

            // Explicit migration path decrypts and re-seals into cardId-bound V4.
            val migratedDraft = Vault.decryptSensitive(
                cardId = 7L,
                s = downgradedSecret,
                deviceSecure = true,
                allowLegacyMigration = true,
            )
            try {
                val upgraded = Vault.upgradeIfNeeded(7L, downgradedSecret, migratedDraft, deviceSecure = true)
                assertNotNull(upgraded)
                val upgradedSecret = CardSecret(7L, upgraded!!.number, upgraded.expiry, upgraded.cvv, upgraded.holder)
                val reopened = Vault.decrypt(cardId = 7L, s = upgradedSecret, deviceSecure = true, allowLegacyMigration = false)
                assertEquals("4111111111111111", reopened.number)
                assertEquals("123", reopened.cvv)
            } finally {
                migratedDraft.wipe()
            }
        } finally {
            Vault.backend = originalBackend
        }
    }

    @Test
    fun `security guard detects magisk ksu apatch and system overlay mounts`() {
        assertTrue(SecurityGuard.isSuspiciousMountInfoLine("123 45 0:12 / /system rw,relatime - overlay overlay rw,lowerdir=/system"))
        assertTrue(SecurityGuard.isSuspiciousMountInfoLine("124 45 0:13 / /vendor/bin rw - tmpfs magisk rw"))
        assertTrue(SecurityGuard.isSuspiciousMountInfoLine("125 45 0:14 / /data/adb/ksu rw - ext4 /dev/block/ksu rw"))
        assertTrue(SecurityGuard.isSuspiciousMountInfoLine("126 45 0:15 / /data/adb/ap rw - ext4 /dev/block/apatch rw"))
        assertFalse(SecurityGuard.isSuspiciousMountInfoLine("101 1 253:0 / /system ro,relatime - ext4 /dev/block/dm-0 ro"))
        assertFalse(SecurityGuard.isSuspiciousMountInfoLine("102 1 253:1 / /data/user/0 rw - f2fs /dev/block/dm-1 rw"))
    }

    @Test
    fun `security report requires unlockedDeviceRequired for fullyProtected`() {
        val profile = DeviceSecurity.classify(ProtectionLevel.HARDWARE_CHIP, manufacturer = "Google", unlockedDeviceRequiredSupported = false)
        assertFalse(profile.unlockedDeviceRequiredSupported)
        val reportWithoutUnlockedReq = SecurityReport(
            deviceLockEnabled = true,
            appLockEnabled = true,
            instantLock = true,
            offlineMode = true,
            completeDataLockdown = false,
            strongBiometricReady = true,
            hardwareBacked = true,
            unlockedDeviceRequired = false,
            integrityWarning = null,
            runtimeIntegrity = RuntimeIntegrityReport(false, false, false, false, false, emptyList()),
            deviceSecurity = profile,
        )
        assertFalse(reportWithoutUnlockedReq.fullyProtected)
        assertTrue(reportWithoutUnlockedReq.copy(unlockedDeviceRequired = true).fullyProtected)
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
