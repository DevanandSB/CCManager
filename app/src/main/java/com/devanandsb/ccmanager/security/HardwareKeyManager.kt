package com.devanandsb.ccmanager.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Base64
import java.security.InvalidAlgorithmParameterException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec

enum class HardwareSecurityTier {
    STRONGBOX,
    TEE,
}

class HardwareSecurityException(message: String, cause: Throwable? = null) : SecurityException(message, cause)

/**
 * Tiered Hardware Keystore Manager (PCI-DSS v4.0 / RBI Digital Payment Security Controls).
 *
 * Generates EC P-256 (`SHA256withECDSA`) signing keys exclusively inside dedicated hardware:
 * 1. Attempts StrongBox Keymaster/KeyMint HSM (`setIsStrongBoxBacked(true)`) on flagship devices.
 * 2. Automatically falls back to ARM TrustZone TEE (`setIsStrongBoxBacked(false)`) on budget/non-StrongBox devices.
 * 3. Inspects `KeyInfo` security level and strictly rejects & deletes any key that falls back to software.
 * 4. Requires `BIOMETRIC_STRONG` per-use authentication so every signature requires `BiometricPrompt` `CryptoObject`.
 */
object HardwareKeyManager {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
    private const val EC_CURVE = "secp256r1"
    const val DEFAULT_SIGNING_ALIAS = "cc_fintech_ec_sign_v1"

    fun getOrCreateSigningKey(alias: String = DEFAULT_SIGNING_ALIAS): Pair<PrivateKey, HardwareSecurityTier> {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(alias, null) as? KeyStore.PrivateKeyEntry
        if (existing != null) {
            val tier = verifyHardwareBacking(alias, existing.privateKey)
            return existing.privateKey to tier
        }

        val generated: KeyPair = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                generateEcKeyPair(alias, strongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                generateEcKeyPair(alias, strongBox = false)
            } catch (_: ProviderException) {
                generateEcKeyPair(alias, strongBox = false)
            } catch (_: InvalidAlgorithmParameterException) {
                generateEcKeyPair(alias, strongBox = false)
            }
        } else {
            generateEcKeyPair(alias, strongBox = false)
        }

        val tier = verifyHardwareBacking(alias, generated.private)
        return generated.private to tier
    }

    /**
     * Returns a `Signature` initialized with the hardware-backed EC private key, ready to be wrapped
     * in `BiometricPrompt.CryptoObject(signature)` for per-transaction biometric signing.
     */
    fun createSignatureForSigning(alias: String = DEFAULT_SIGNING_ALIAS): Pair<Signature, HardwareSecurityTier> {
        val (privateKey, tier) = getOrCreateSigningKey(alias)
        val signature = Signature.getInstance(SIGNATURE_ALGORITHM).apply {
            initSign(privateKey)
        }
        return signature to tier
    }

    /** Returns the X.509 SPKI-encoded EC P-256 public key as unpadded/no-wrap Base64 for backend registration. */
    fun getPublicKeySpkiBase64(alias: String = DEFAULT_SIGNING_ALIAS): String? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val cert = ks.getCertificate(alias) ?: return null
        return Base64.encodeToString(cert.publicKey.encoded, Base64.NO_WRAP)
    }

    fun securityTierOf(alias: String = DEFAULT_SIGNING_ALIAS): HardwareSecurityTier? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val entry = ks.getEntry(alias, null) as? KeyStore.PrivateKeyEntry ?: return null
        return runCatching { verifyHardwareBacking(alias, entry.privateKey) }.getOrNull()
    }

    fun deleteKey(alias: String = DEFAULT_SIGNING_ALIAS) {
        try {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }.deleteEntry(alias)
        } catch (_: Exception) {}
    }

    private fun generateEcKeyPair(alias: String, strongBox: Boolean): KeyPair {
        val builder = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec(EC_CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Timeout 0 => strictly requires BIOMETRIC_STRONG CryptoObject confirmation for every signature.
            builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        kpg.initialize(builder.build())
        return kpg.generateKeyPair()
    }

    /**
     * Strictly verifies that the private key resides in StrongBox or hardware TEE.
     * Deletes the key and throws [HardwareSecurityException] if backed only by software.
     */
    fun verifyHardwareBacking(alias: String, privateKey: PrivateKey): HardwareSecurityTier {
        val keyInfo = try {
            val factory = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
            factory.getKeySpec(privateKey, KeyInfo::class.java)
        } catch (t: Throwable) {
            deleteKey(alias)
            throw HardwareSecurityException("Unable to inspect KeyInfo hardware backing for $alias", t)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return when (keyInfo.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> HardwareSecurityTier.STRONGBOX
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT,
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> HardwareSecurityTier.TEE
                else -> {
                    deleteKey(alias)
                    throw HardwareSecurityException(
                        "Rejected software-backed key for $alias (securityLevel=${keyInfo.securityLevel}). Hardware StrongBox or TEE is required.",
                    )
                }
            }
        }

        @Suppress("DEPRECATION")
        if (!keyInfo.isInsideSecureHardware) {
            deleteKey(alias)
            throw HardwareSecurityException(
                "Rejected software-backed key for $alias (isInsideSecureHardware=false). Hardware TEE or StrongBox is required.",
            )
        }
        return HardwareSecurityTier.TEE
    }
}
