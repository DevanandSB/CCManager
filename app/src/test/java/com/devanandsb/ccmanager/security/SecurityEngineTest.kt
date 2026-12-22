package com.devanandsb.ccmanager.security

import com.devanandsb.ccmanager.catalog.CndbCrypto
import com.devanandsb.ccmanager.data.CardSecret
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

class SecurityEngineTest {

    private class InMemoryVaultBackend(
        private val tier: HardwareSecurityLevel = HardwareSecurityLevel.STRONGBOX,
    ) : Vault.CryptoBackend {
        private val keys = HashMap<String, SecretKey>()

        override fun getOrCreateWithTier(
            alias: String,
            requireAuth: Boolean,
            preferStrongBox: Boolean,
            unlockedDeviceRequired: Boolean,
        ): Pair<SecretKey, HardwareSecurityLevel> {
            val key = keys.getOrPut(alias) {
                val material = ByteArray(32) { idx -> ((alias.hashCode() + idx * 17) and 0xFF).toByte() }
                SecretKeySpec(material, "AES")
            }
            return key to tier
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

    private fun withInMemoryVault(
        tier: HardwareSecurityLevel = HardwareSecurityLevel.STRONGBOX,
        block: () -> Unit,
    ) {
        val originalBackend = Vault.backend
        val originalStore = Vault.dekStore
        Vault.backend = InMemoryVaultBackend(tier)
        Vault.dekStore = Vault.InMemoryCardDekStore()
        try {
            block()
        } finally {
            Vault.backend = originalBackend
            Vault.dekStore = originalStore
        }
    }

    @Test
    fun `samsung knox detected for hardware chip, tee, and software`() {
        val chip = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.HARDWARE_CHIP,
            manufacturer = "samsung",
            hasKnoxSignals = true,
        )
        assertEquals("Secured by Knox Vault", chip.badgeLabel)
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
    fun `generic oem fallback reports strongbox, tee, or honest software vault`() {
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
            socManufacturer = "Qualcomm",
        )
        assertEquals("Secured by Hardware TEE", tee.badgeLabel)
        assertEquals("Hardware TEE", tee.levelTag)
        assertTrue(tee.chipDetail.contains("Priority 2"))

        val software = DeviceSecurity.classify(
            effectiveLevel = ProtectionLevel.SOFTWARE,
            manufacturer = "Generic",
            socManufacturer = "Qualcomm",
        )
        assertEquals("Secured by Software Vault", software.badgeLabel)
        assertEquals("Software", software.levelTag)
        assertFalse(software.isHardwareBacked)
        assertTrue(software.chipDetail.contains("Priority 3"))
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
    fun `vault v5 uses per-card dek, binds cardId and tier, and rejects swaps`() = withInMemoryVault {
        val draft = SecretDraft("4111111111111111", "12/29", "742", "DEV ANAND")
        val encCard101 = Vault.encrypt(cardId = 101L, d = draft, requireAuth = true)
        val encCard202 = Vault.encrypt(cardId = 202L, d = draft, requireAuth = true)
        val secretCard101 = CardSecret(101L, encCard101.number, encCard101.expiry, encCard101.cvv, encCard101.holder)
        val secretCard202 = CardSecret(202L, encCard202.number, encCard202.expiry, encCard202.cvv, encCard202.holder)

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

        // Card 101 and Card 202 ciphertexts must be distinct under per-card DEKs.
        assertFalse(encCard101.number.contentEquals(encCard202.number))

        // Swapping Card 101's ciphertexts into Card 202 must fail GCM AAD / DEK verification.
        val swappedNumberSecret = CardSecret(202L, encCard101.number, null, null, null)
        val ex = assertThrows(Vault.IntegrityViolation::class.java) {
            Vault.decrypt(cardId = 202L, s = swappedNumberSecret, deviceSecure = true)
        }
        assertTrue(ex.cause is AEADBadTagException)

        // Swapping CVV ciphertext into number field must fail field-specific HKDF + AAD.
        val swappedFieldSecret = CardSecret(101L, encCard101.cvv, null, null, null)
        assertThrows(Vault.IntegrityViolation::class.java) {
            Vault.decrypt(cardId = 101L, s = swappedFieldSecret, deviceSecure = true)
        }

        // Tampering with the tier header byte (STRONGBOX -> SOFTWARE) must fail authentication.
        val downgradedTier = encCard101.number!!.copyOf()
        downgradedTier[8] = HardwareSecurityLevel.SOFTWARE.tierByte
        assertThrows(Vault.IntegrityViolation::class.java) {
            Vault.decrypt(cardId = 101L, s = CardSecret(101L, downgradedTier, null, null, null), deviceSecure = true)
        }

        // Crypto-shredding Card 101 permanently destroys Card 101 while Card 202 remains intact.
        Vault.shredCardKey(101L)
        assertThrows(Vault.KeyLost::class.java) {
            Vault.decrypt(cardId = 101L, s = secretCard101, deviceSecure = true)
        }
        val stillReadable = Vault.decrypt(cardId = 202L, s = secretCard202, deviceSecure = true)
        assertEquals("4111111111111111", stillReadable.number)
    }

    @Test
    fun `vault rejects unauthenticated downgrade on secure device unless migrating`() = withInMemoryVault {
        val draft = SecretDraft("4111111111111111", "08/30", "123", "")
        val encOpen = Vault.encrypt(cardId = 7L, d = draft, requireAuth = false)
        val downgradedSecret = CardSecret(7L, encOpen.number, encOpen.expiry, encOpen.cvv, encOpen.holder)

        // On a secure device, decrypt without explicit migration must reject open V5 blob.
        assertThrows(SecurityException::class.java) {
            Vault.decrypt(cardId = 7L, s = downgradedSecret, deviceSecure = true, allowLegacyMigration = false)
        }

        // Explicit migration path decrypts and re-seals into auth-bound V5 envelope.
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
            assertFalse(Vault.needsAuthUpgrade(upgradedSecret, deviceSecure = true))
            val reopened = Vault.decrypt(cardId = 7L, s = upgradedSecret, deviceSecure = true, allowLegacyMigration = false)
            assertEquals("4111111111111111", reopened.number)
            assertEquals("123", reopened.cvv)
        } finally {
            migratedDraft.wipe()
        }
    }

    @Test
    fun `db key hex encoding produces exact lowercase ascii without string allocation`() {
        val sample = byteArrayOf(0x00, 0x0A, 0x5F.toByte(), 0xFF.toByte())
        val hex = DbKey.toAsciiHexBytes(sample)
        assertArrayEquals("000a5fff".toByteArray(Charsets.US_ASCII), hex)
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
    fun `security report requires unlockedDeviceRequired and clean state store`() {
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
        assertFalse(reportWithoutUnlockedReq.copy(unlockedDeviceRequired = true, stateCorruptionDetected = true).fullyProtected)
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

    @Test
    fun `readBytesBounded enforces strict byte cap`() {
        val ok = SecurityGuard.readBytesBounded(ByteArrayInputStream(ByteArray(16) { 0x2A }), maxBytes = 16, label = "Test")
        assertEquals(16, ok.size)

        assertThrows(SecurityException::class.java) {
            SecurityGuard.readBytesBounded(ByteArrayInputStream(ByteArray(17) { 0x2A }), maxBytes = 16, label = "Test")
        }
    }

    @Test
    fun `cndb inflateZlib rejects decompression bombs`() {
        val raw = ByteArray(10_000) { 'A'.code.toByte() }
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val buf = ByteArray(1024)
        val compressedLen = deflater.deflate(buf)
        deflater.end()
        val compressed = buf.copyOf(compressedLen)

        assertArrayEquals(raw, CndbCrypto.inflateZlib(compressed, maxBytes = 10_000))
        assertThrows(SecurityException::class.java) {
            CndbCrypto.inflateZlib(compressed, maxBytes = 1024)
        }
    }

    @Test
    fun `cndb checkHeaderAndMac rejects negative or overflowing indexCtLen`() {
        fun buildHeader(docCount: Int, blockCount: Int, indexCtLen: Int): ByteArray {
            val total = 52 + 64 + 32
            val raw = ByteArray(total)
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            bb.put(byteArrayOf('C'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte()))
            bb.putShort(2) // version
            bb.putShort(1) // flags = FLAG_KEYFILE
            bb.putInt(docCount)
            bb.putInt(blockCount)
            bb.putInt(indexCtLen)
            return raw
        }

        val key = ByteArray(32) { 1 }
        assertThrows(SecurityException::class.java) {
            CndbCrypto.checkHeaderAndMac(buildHeader(1, 1, -5), key)
        }
        assertThrows(SecurityException::class.java) {
            CndbCrypto.checkHeaderAndMac(buildHeader(1, 1, Int.MAX_VALUE), key)
        }
        assertThrows(SecurityException::class.java) {
            CndbCrypto.checkHeaderAndMac(buildHeader(-1, 1, 16), key)
        }
    }
}
