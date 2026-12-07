package com.devanandsb.ccmanager.security

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.Signature
import kotlin.coroutines.resume

data class SigningChallenge(
    val challengeNonce: String,
    val payloadHash: String,
    val title: String,
    val subtitle: String? = null,
    val negativeButtonText: String = "Cancel",
) {
    fun canonicalBytes(): ByteArray = "$challengeNonce|$payloadHash".toByteArray(Charsets.UTF_8)
}

data class SignedPayload(
    val challengeNonce: String,
    val payloadHash: String,
    val signatureBase64: String,
    val publicKeySpkiBase64: String,
    val keyAlias: String,
    val securityTier: HardwareSecurityTier,
    val signedAtEpochMs: Long,
)

sealed interface SignerResult {
    data class Success(val payload: SignedPayload) : SignerResult
    data object Cancelled : SignerResult
    data object BiometricNotEnrolled : SignerResult
    data class KeyInvalidated(val reason: String) : SignerResult
    data class HardwareUnavailable(val reason: String) : SignerResult
    data class Error(val message: String) : SignerResult
}

/**
 * Biometric Transaction & Card-View Signer.
 *
 * Wraps a StrongBox / hardware-TEE EC P-256 [Signature] inside [BiometricPrompt.CryptoObject],
 * guaranteeing hardware-verified `BIOMETRIC_STRONG` user presence for every sensitive action.
 */
object TransactionSigner {

    fun isStrongBiometricAvailable(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    suspend fun signChallenge(
        activity: FragmentActivity,
        challenge: SigningChallenge,
        keyAlias: String = HardwareKeyManager.DEFAULT_SIGNING_ALIAS,
    ): SignerResult {
        if (!isStrongBiometricAvailable(activity)) {
            return SignerResult.BiometricNotEnrolled
        }

        val (signature, tier) = try {
            HardwareKeyManager.createSignatureForSigning(keyAlias)
        } catch (e: KeyPermanentlyInvalidatedException) {
            HardwareKeyManager.deleteKey(keyAlias)
            return SignerResult.KeyInvalidated(
                e.message ?: "Biometric enrollment changed; hardware signing key was invalidated.",
            )
        } catch (e: HardwareSecurityException) {
            return SignerResult.HardwareUnavailable(
                e.message ?: "Hardware StrongBox/TEE security module is unavailable on this device.",
            )
        } catch (t: Throwable) {
            return SignerResult.Error(t.message ?: "Failed to initialize hardware signing key.")
        }

        val publicKeySpki = HardwareKeyManager.getPublicKeySpkiBase64(keyAlias)
            ?: return SignerResult.Error("Hardware public key certificate missing for $keyAlias.")

        return promptAndSign(
            activity = activity,
            signature = signature,
            tier = tier,
            keyAlias = keyAlias,
            publicKeySpki = publicKeySpki,
            challenge = challenge,
        )
    }

    private suspend fun promptAndSign(
        activity: FragmentActivity,
        signature: Signature,
        tier: HardwareSecurityTier,
        keyAlias: String,
        publicKeySpki: String,
        challenge: SigningChallenge,
    ): SignerResult = suspendCancellableCoroutine { cont ->
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val unlockedSig = result.cryptoObject?.signature
                    if (unlockedSig == null) {
                        if (cont.isActive) cont.resume(SignerResult.Error("Missing CryptoObject signature after authentication."))
                        return
                    }
                    try {
                        unlockedSig.update(challenge.canonicalBytes())
                        val signedBytes = unlockedSig.sign()
                        val payload = SignedPayload(
                            challengeNonce = challenge.challengeNonce,
                            payloadHash = challenge.payloadHash,
                            signatureBase64 = Base64.encodeToString(signedBytes, Base64.NO_WRAP),
                            publicKeySpkiBase64 = publicKeySpki,
                            keyAlias = keyAlias,
                            securityTier = tier,
                            signedAtEpochMs = System.currentTimeMillis(),
                        )
                        if (cont.isActive) cont.resume(SignerResult.Success(payload))
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resume(SignerResult.Error(t.message ?: "ECDSA signing failed."))
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!cont.isActive) return
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (cancelled) {
                        cont.resume(SignerResult.Cancelled)
                    } else {
                        cont.resume(SignerResult.Error(errString.toString()))
                    }
                }
            },
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(challenge.title)
            .apply { if (!challenge.subtitle.isNullOrBlank()) setSubtitle(challenge.subtitle) }
            .setNegativeButtonText(challenge.negativeButtonText)
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setConfirmationRequired(true)
            .build()

        cont.invokeOnCancellation {
            if (!activity.isChangingConfigurations) {
                prompt.cancelAuthentication()
            }
        }

        prompt.authenticate(info, BiometricPrompt.CryptoObject(signature))
    }
}
