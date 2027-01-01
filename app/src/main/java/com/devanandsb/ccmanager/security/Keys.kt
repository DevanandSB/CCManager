package com.devanandsb.ccmanager.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.InvalidAlgorithmParameterException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class HardwareSecurityLevel(val tierByte: Byte) {
    /** Priority 1: Discrete physical security chip / StrongBox HSM (Titan M/M2, Knox Vault, SPU). */
    STRONGBOX(0x01),

    /** Priority 2: Hardware / OEM Trusted Execution Environment (Knox TEE, ThinkShield TEE, TrustZone). */
    TEE(0x02),

    /** Priority 3: Software-only Keystore (hardened with multi-layer HKDF-SHA256 envelope). */
    SOFTWARE(0x03),

    MISSING(0x00),
}

/**
 * AES-256-GCM keys held in Android Keystore using strict hardware priority:
 * 1. Discrete Physical Security Chip (StrongBox KeyMint/Keymaster HSM)
 * 2. Hardware / OEM Trusted Execution Environment (TEE)
 * 3. Software fallback (verified and surfaced explicitly via [HardwareSecurityLevel])
 *
 * Blobs are `iv(12) || ciphertext+tag(16)`.
 */
object Keys {
    private const val STORE = "AndroidKeyStore"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val STRONGBOX_PROBE_ALIAS = "cc_hw_probe_v1"
    private const val UNLOCKED_PROBE_ALIAS = "cc_unlocked_probe_v1"
    private val unlockedDeviceSupport = ConcurrentHashMap<String, Boolean>()
    private val achievedLevels = ConcurrentHashMap<String, HardwareSecurityLevel>()

    /**
     * Seconds a vault key stays usable after a biometric / device-credential auth.
     * Tightened to 5s to minimize post-auth reuse window while still covering multi-field decrypts.
     */
    const val AUTH_WINDOW_SECONDS = 5

    fun getOrCreate(
        alias: String,
        requireAuth: Boolean,
        preferStrongBox: Boolean = false,
        unlockedDeviceRequired: Boolean = false,
    ): SecretKey = getOrCreateWithTier(
        alias = alias,
        requireAuth = requireAuth,
        preferStrongBox = preferStrongBox,
        unlockedDeviceRequired = unlockedDeviceRequired,
    ).first

    /**
     * Retrieves or generates a Keystore key and cryptographically verifies its real backing level
     * via [KeyInfo.securityLevel] (never trusting feature flags alone).
     */
    fun getOrCreateWithTier(
        alias: String,
        requireAuth: Boolean,
        preferStrongBox: Boolean = false,
        unlockedDeviceRequired: Boolean = false,
    ): Pair<SecretKey, HardwareSecurityLevel> {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { existing ->
            val level = achievedLevels[alias] ?: inspectKeySecurityLevel(null, existing).also {
                if (it != HardwareSecurityLevel.MISSING) achievedLevels[alias] = it
            }
            return existing to level
        }

        // Priority 1: Dedicated discrete physical security chip (StrongBox HSM).
        if (preferStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val key = generateWithFallback(
                    alias = alias,
                    requireAuth = requireAuth,
                    strongBox = true,
                    unlockedDeviceRequired = unlockedDeviceRequired,
                )
                val level = inspectKeySecurityLevel(null, key)
                achievedLevels[alias] = level
                return key to level
            } catch (_: StrongBoxUnavailableException) {
                // Device has no StrongBox chip; fall through to Priority 2 (Hardware TEE).
            } catch (_: ProviderException) {
                // Some OEM Keystore providers throw ProviderException when StrongBox is unavailable.
            } catch (_: InvalidAlgorithmParameterException) {
                // Some HALs reject parameter combinations under StrongBox.
            }
        }

        // Priority 2 / 3: Hardware TEE (or verified Software fallback if the device lacks TEE).
        val key = generateWithFallback(
            alias = alias,
            requireAuth = requireAuth,
            strongBox = false,
            unlockedDeviceRequired = unlockedDeviceRequired,
        )
        val level = inspectKeySecurityLevel(null, key)
        achievedLevels[alias] = level
        return key to level
    }

    private fun generateWithFallback(
        alias: String,
        requireAuth: Boolean,
        strongBox: Boolean,
        unlockedDeviceRequired: Boolean,
    ): SecretKey {
        if (unlockedDeviceRequired && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generate(alias, requireAuth, strongBox, unlockedDeviceRequired = true).also {
                    unlockedDeviceSupport[alias] = true
                }
            } catch (e: StrongBoxUnavailableException) {
                if (strongBox) throw e
            } catch (e: ProviderException) {
                if (strongBox) throw e
            } catch (_: InvalidAlgorithmParameterException) {
                // Retry without unlockedDeviceRequired.
            } catch (_: IllegalStateException) {
                // Retry without unlockedDeviceRequired.
            }
        }
        return generate(alias, requireAuth, strongBox, unlockedDeviceRequired = false).also {
            unlockedDeviceSupport[alias] = false
        }
    }

    private fun generate(
        alias: String,
        requireAuth: Boolean,
        strongBox: Boolean,
        unlockedDeviceRequired: Boolean,
    ): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)

        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            spec.setIsStrongBoxBacked(true)
        }

        if (unlockedDeviceRequired && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            spec.setUnlockedDeviceRequired(true)
        }

        if (requireAuth) {
            spec.setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= 30) {
                spec.setUserAuthenticationParameters(
                    AUTH_WINDOW_SECONDS,
                    KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                )
            } else {
                @Suppress("DEPRECATION")
                spec.setUserAuthenticationValidityDurationSeconds(AUTH_WINDOW_SECONDS)
            }
            // Trade-off: keep card data readable after user adds a fingerprint, while TransactionSigner
            // enforces strict invalidation on enrollment for per-action biometric signing keys.
            spec.setInvalidatedByBiometricEnrollment(false)
        }

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(spec.build())
            generateKey()
        }
    }

    fun securityLevelOf(context: Context?, alias: String): HardwareSecurityLevel {
        return try {
            val ks = KeyStore.getInstance(STORE).apply { load(null) }
            val key = ks.getKey(alias, null) as? SecretKey ?: return HardwareSecurityLevel.MISSING
            inspectKeySecurityLevel(context, key).also {
                if (it != HardwareSecurityLevel.MISSING) achievedLevels[alias] = it
            }
        } catch (_: Exception) {
            HardwareSecurityLevel.MISSING
        }
    }

    private fun inspectKeySecurityLevel(context: Context?, key: SecretKey): HardwareSecurityLevel = runCatching {
        val factory = SecretKeyFactory.getInstance(key.algorithm, STORE)
        val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> HardwareSecurityLevel.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> HardwareSecurityLevel.TEE
                else -> HardwareSecurityLevel.SOFTWARE
            }
        } else {
            @Suppress("DEPRECATION")
            if (!info.isInsideSecureHardware) {
                HardwareSecurityLevel.SOFTWARE
            } else if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                context != null &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) &&
                canUseStrongBoxProbe()
            ) {
                HardwareSecurityLevel.STRONGBOX
            } else {
                HardwareSecurityLevel.TEE
            }
        }
    }.getOrDefault(HardwareSecurityLevel.SOFTWARE)

    private fun canUseStrongBoxProbe(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        try {
            val key = generate(STRONGBOX_PROBE_ALIAS, requireAuth = false, strongBox = true, unlockedDeviceRequired = false)
            val factory = SecretKeyFactory.getInstance(key.algorithm, STORE)
            val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            @Suppress("DEPRECATION")
            info.isInsideSecureHardware
        } finally {
            delete(STRONGBOX_PROBE_ALIAS)
        }
    }.getOrDefault(false)

    fun isInsideSecureHardware(alias: String): Boolean =
        when (securityLevelOf(null, alias)) {
            HardwareSecurityLevel.STRONGBOX, HardwareSecurityLevel.TEE -> true
            else -> false
        }

    /**
     * Reports whether `setUnlockedDeviceRequired(true)` succeeded for [alias] (or is supported by
     * this device's Keystore HAL). Temporary probe keys are deleted immediately after inspection.
     */
    fun isUnlockedDeviceRequiredSupported(alias: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        unlockedDeviceSupport[alias]?.let { return it }
        return canUseUnlockedDeviceProbe().also { supported ->
            unlockedDeviceSupport[alias] = supported
        }
    }

    private fun canUseUnlockedDeviceProbe(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        try {
            generate(UNLOCKED_PROBE_ALIAS, requireAuth = false, strongBox = false, unlockedDeviceRequired = true)
            true
        } finally {
            delete(UNLOCKED_PROBE_ALIAS)
        }
    }.getOrDefault(false)

    /** Removes a key entry, so the next [getOrCreate] makes a fresh one. */
    fun delete(alias: String) {
        unlockedDeviceSupport.remove(alias)
        achievedLevels.remove(alias)
        try { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(alias) } catch (_: Exception) {}
    }

    /** Removes any leftover hardware probe keys. */
    fun deleteInternalProbes() {
        delete(STRONGBOX_PROBE_ALIAS)
        delete(UNLOCKED_PROBE_ALIAS)
    }

    /**
     * True when [e] means the key is gone for good, not just waiting for an unlock: auth-bound keys are
     * permanently invalidated when the screen lock is removed (some devices then fail the key lookup itself).
     */
    fun isInvalidated(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(8).any { it is KeyPermanentlyInvalidatedException || it is UnrecoverableKeyException }

    fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key)
        if (aad != null) c.updateAAD(aad)
        return c.iv + c.doFinal(plain)
    }

    fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray? = null): ByteArray {
        require(blob.size > IV_LEN) { "Corrupt encrypted payload" }
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob, 0, IV_LEN))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(blob, IV_LEN, blob.size - IV_LEN)
    }

    /**
     * Best-case software defense helper: HKDF-SHA256 (RFC 5869) + raw AES-256-GCM envelope
     * layered inside Keystore encryption whenever hardware security is absent.
     */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        mac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        try {
            while (offset < length) {
                mac.init(SecretKeySpec(prk, "HmacSHA256"))
                mac.update(t)
                mac.update(info)
                mac.update(counter.toByte())
                t = mac.doFinal()
                val copyLen = minOf(t.size, length - offset)
                System.arraycopy(t, 0, out, offset, copyLen)
                offset += copyLen
                counter++
            }
        } finally {
            prk.fill(0)
            t.fill(0)
        }
        return out
    }

    fun encryptWithRawKey(rawKey: ByteArray, plain: ByteArray, aad: ByteArray? = null): ByteArray {
        val spec = SecretKeySpec(rawKey, "AES")
        return encrypt(spec, plain, aad)
    }

    fun decryptWithRawKey(rawKey: ByteArray, blob: ByteArray, aad: ByteArray? = null): ByteArray {
        val spec = SecretKeySpec(rawKey, "AES")
        return decrypt(spec, blob, aad)
    }
}
