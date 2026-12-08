package com.devanandsb.ccmanager.ui

import android.app.Application
import android.util.Base64
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.devanandsb.ccmanager.data.Prefs
import com.devanandsb.ccmanager.security.HardwareSecurityTier
import com.devanandsb.ccmanager.security.IntegrityTokenResult
import com.devanandsb.ccmanager.security.RuntimeIntegrityReport
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.security.SignedPayload
import com.devanandsb.ccmanager.security.SignerResult
import com.devanandsb.ccmanager.security.SigningChallenge
import com.devanandsb.ccmanager.security.TransactionSigner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays

/**
 * Ephemeral in-memory tokenized card buffer (zero disk/Room/SavedState persistence).
 * Call [wipe] as soon as the UI leaves composition or auto-lock triggers.
 */
class MemoryBackedCardSecret(
    pan: CharArray,
    cvv: CharArray,
    expiry: CharArray,
    tokenReference: CharArray,
) {
    private val panBuf: CharArray = pan.copyOf()
    private val cvvBuf: CharArray = cvv.copyOf()
    private val expiryBuf: CharArray = expiry.copyOf()
    private val tokenRefBuf: CharArray = tokenReference.copyOf()

    @Volatile
    private var wiped = false

    fun panString(): String = if (wiped) "" else String(panBuf)
    fun cvvString(): String = if (wiped) "" else String(cvvBuf)
    fun expiryString(): String = if (wiped) "" else String(expiryBuf)
    fun tokenReferenceString(): String = if (wiped) "" else String(tokenRefBuf)

    fun wipe() {
        wiped = true
        Arrays.fill(panBuf, '\u0000')
        Arrays.fill(cvvBuf, '\u0000')
        Arrays.fill(expiryBuf, '\u0000')
        Arrays.fill(tokenRefBuf, '\u0000')
    }
}

sealed interface SecureCardUiState {
    data object Locked : SecureCardUiState
    data object Authenticating : SecureCardUiState
    data class Unlocked(
        val pan: String,
        val cvv: String,
        val expiry: String,
        val tokenReference: String,
        val securityTier: HardwareSecurityTier,
        val integrityTokenPresent: Boolean,
        val secondsRemaining: Int,
    ) : SecureCardUiState

    data class Blocked(val reason: String) : SecureCardUiState
}

/**
 * PCI-DSS v4.0 Tokenized Card UI Pattern:
 * - Zero local persistence (never stores tokenized PAN/CVV in Room, SharedPreferences, or SavedState).
 * - Requires runtime integrity verification ([SecurityGuard]) + `BIOMETRIC_STRONG` hardware ECDSA
 *   challenge signing ([TransactionSigner]) before loading a short-lived tokenized payload.
 * - Wipes all `CharArray` buffers in memory on expiry, screen disposal, or `onCleared()`.
 */
class SecureCardViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow<SecureCardUiState>(SecureCardUiState.Locked)
    val uiState: StateFlow<SecureCardUiState> = _uiState.asStateFlow()

    private var activeSecret: MemoryBackedCardSecret? = null
    private var countdownJob: Job? = null

    /**
     * Authenticates the user with hardware-backed `BIOMETRIC_STRONG` [TransactionSigner],
     * optionally verifies Play Integrity (when not in Complete Data Lockdown), and executes
     * [fetchTokenizedPayload] only after signing succeeds.
     */
    fun unlockTokenizedCard(
        activity: FragmentActivity,
        cardId: Long,
        cloudProjectNumber: Long = 0L,
        ttlSeconds: Int = DEFAULT_TTL_SECONDS,
        fetchTokenizedPayload: suspend (signed: SignedPayload, integrityToken: String?) -> MemoryBackedCardSecret,
    ) {
        viewModelScope.launch {
            wipeSensitiveState()
            _uiState.value = SecureCardUiState.Authenticating

            val appContext = getApplication<Application>()
            try {
                SecurityGuard.assertSafeForSecretReveal(appContext)
            } catch (sec: SecurityException) {
                _uiState.value = SecureCardUiState.Blocked(
                    sec.message ?: "Device runtime integrity check failed.",
                )
                return@launch
            }
            val runtime: RuntimeIntegrityReport = SecurityGuard.inspectRuntime(appContext)
            if (runtime.debuggerDetected || runtime.hookingDetected || runtime.rootDetected) {
                _uiState.value = SecureCardUiState.Blocked(
                    runtime.primaryWarning ?: "Device runtime integrity check failed.",
                )
                return@launch
            }

            val prefs = Prefs(appContext)
            val nonceBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            val nonce = Base64.encodeToString(nonceBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val payloadHash = sha256Hex("card_reveal:$cardId:${System.currentTimeMillis()}")

            val integrityToken: String? = if (prefs.completeDataLockdown || prefs.offlineOnlyMode) {
                null
            } else {
                when (val res = SecurityGuard.requestIntegrityToken(appContext, nonce, cloudProjectNumber)) {
                    is IntegrityTokenResult.Token -> res.token
                    is IntegrityTokenResult.BlockedByLockdown -> null
                    is IntegrityTokenResult.Unavailable -> null
                }
            }

            val challenge = SigningChallenge(
                challengeNonce = nonce,
                payloadHash = payloadHash,
                title = "Verify identity to view card",
                subtitle = "Hardware-backed biometric signature required",
            )

            when (val signed = TransactionSigner.signChallenge(activity, challenge)) {
                is SignerResult.Success -> {
                    val secret = try {
                        fetchTokenizedPayload(signed.payload, integrityToken)
                    } catch (t: Throwable) {
                        _uiState.value = SecureCardUiState.Blocked(
                            t.message ?: "Unable to fetch tokenized card payload.",
                        )
                        return@launch
                    }
                    activeSecret = secret
                    try {
                        startAutoWipeTimer(
                            secret = secret,
                            tier = signed.payload.securityTier,
                            integrityPresent = integrityToken != null,
                            ttlSeconds = ttlSeconds,
                        )
                    } catch (t: Throwable) {
                        secret.wipe()
                        throw t
                    }
                }
                is SignerResult.Cancelled -> _uiState.value = SecureCardUiState.Locked
                is SignerResult.BiometricNotEnrolled -> _uiState.value = SecureCardUiState.Blocked(
                    "Strong biometric authentication must be enrolled to sign card access.",
                )
                is SignerResult.KeyInvalidated -> _uiState.value = SecureCardUiState.Blocked(signed.reason)
                is SignerResult.HardwareUnavailable -> _uiState.value = SecureCardUiState.Blocked(signed.reason)
                is SignerResult.Error -> _uiState.value = SecureCardUiState.Blocked(signed.message)
            }
        }
    }

    private fun startAutoWipeTimer(
        secret: MemoryBackedCardSecret,
        tier: HardwareSecurityTier,
        integrityPresent: Boolean,
        ttlSeconds: Int,
    ) {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            try {
                for (remaining in ttlSeconds downTo 1) {
                    _uiState.value = SecureCardUiState.Unlocked(
                        pan = secret.panString(),
                        cvv = secret.cvvString(),
                        expiry = secret.expiryString(),
                        tokenReference = secret.tokenReferenceString(),
                        securityTier = tier,
                        integrityTokenPresent = integrityPresent,
                        secondsRemaining = remaining,
                    )
                    delay(1_000L)
                }
            } finally {
                secret.wipe()
                if (activeSecret === secret) {
                    activeSecret = null
                }
                if (_uiState.value is SecureCardUiState.Unlocked) {
                    _uiState.value = SecureCardUiState.Locked
                }
            }
        }
    }

    /** Immediately zeroes all in-memory card buffers and reverts UI state to [SecureCardUiState.Locked]. */
    fun wipeSensitiveState() {
        countdownJob?.cancel()
        countdownJob = null
        activeSecret?.wipe()
        activeSecret = null
        _uiState.value = SecureCardUiState.Locked
    }

    override fun onCleared() {
        wipeSensitiveState()
        super.onCleared()
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DEFAULT_TTL_SECONDS = 30
    }
}

/** Ensures sensitive tokenized card buffers are wiped immediately when the composable leaves composition. */
@Composable
fun RememberSecureCardAutoWipe(viewModel: SecureCardViewModel) {
    DisposableEffect(viewModel) {
        onDispose { viewModel.wipeSensitiveState() }
    }
}
