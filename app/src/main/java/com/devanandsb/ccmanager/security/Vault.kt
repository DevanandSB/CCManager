package com.devanandsb.ccmanager.security

import com.devanandsb.ccmanager.data.CardSecret
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey

/** Plaintext card secrets as typed by the user. Blank means "not provided / keep existing". */
data class SecretDraft(
    val number: String = "",
    val expiry: String = "",
    val cvv: String = "",
    val holder: String = "",
) {
    val isEmpty get() = number.isBlank() && expiry.isBlank() && cvv.isBlank() && holder.isBlank()
}

data class EncryptedDraft(
    val number: ByteArray?,
    val expiry: ByteArray?,
    val cvv: ByteArray?,
    val holder: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedDraft) return false
        return number.contentEquals(other.number) &&
            expiry.contentEquals(other.expiry) &&
            cvv.contentEquals(other.cvv) &&
            holder.contentEquals(other.holder)
    }

    override fun hashCode(): Int {
        var result = number?.contentHashCode() ?: 0
        result = 31 * result + (expiry?.contentHashCode() ?: 0)
        result = 31 * result + (cvv?.contentHashCode() ?: 0)
        result = 31 * result + (holder?.contentHashCode() ?: 0)
        return result
    }
}

/**
 * Field-level encryption for card secrets.
 *
 * V4 blobs (`CCV4...`) use hardware-backed (StrongBox chip / Knox / Titan / ThinkShield / TEE),
 * unlocked-device-required, user-authenticated keys with GCM AAD field binding when the device has
 * a screen lock (`requireAuth = true`). Legacy V1 (`duely_vault_*_v1`), V2 (`cc_vault_*_v2`), and
 * V3 (`cc_vault_*_v3`) blobs remain readable and are automatically upgraded to V4 when unlocked.
 */
object Vault {
    /** The vault keys died (screen lock removed or changed): what was stored with them is unreadable for good. */
    class KeyLost : Exception("Stored card details can't be read after the screen lock was changed. Re-enter them or restore a backup.")

    private val V2_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte(), 0, 0, 0, 1)
    private val V3_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '3'.code.toByte(), 0, 0, 0, 1)
    private val V4_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte(), 0, 0, 0, 1)
    private val FIELDS = listOf("number", "expiry", "cvv", "holder")

    private fun v1Alias(field: String) = "duely_vault_${field}_v1"
    private fun v2Alias(field: String) = "cc_vault_${field}_v2"
    private fun v3Alias(field: String) = "cc_vault_${field}_v3"
    private fun v4Alias(field: String) = "cc_vault_${field}_v4"
    private fun v4Aad(field: String) = "CCManager:vault:$field:v4".toByteArray(Charsets.UTF_8)

    private fun v1Key(field: String) = Keys.getOrCreate(v1Alias(field), requireAuth = true)
    private fun v2Key(field: String) = Keys.getOrCreate(v2Alias(field), requireAuth = false, preferStrongBox = true)
    private fun v3Key(field: String) = Keys.getOrCreate(v3Alias(field), requireAuth = true, preferStrongBox = true)
    private fun v4Key(field: String) = Keys.getOrCreate(
        v4Alias(field),
        requireAuth = true,
        preferStrongBox = true,
        unlockedDeviceRequired = true,
    )

    /** Runs [op] with an auth-bound key. A dead key is deleted (so the next use makes a fresh one) and reported as [KeyLost]. */
    private fun <T> withAuthKey(alias: String, keyProvider: () -> SecretKey, op: (SecretKey) -> T): T =
        try {
            op(keyProvider())
        } catch (e: Exception) {
            if (!Keys.isInvalidated(e)) throw e
            Keys.delete(alias)
            throw KeyLost()
        }

    private fun hasTag(blob: ByteArray, tag: ByteArray): Boolean {
        if (blob.size <= tag.size) return false
        for (i in tag.indices) if (blob[i] != tag[i]) return false
        return true
    }

    private fun enc(field: String, value: String, requireAuth: Boolean): ByteArray? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val plain = trimmed.toByteArray(Charsets.UTF_8)
        return try {
            if (!requireAuth) {
                V2_TAG + Keys.encrypt(v2Key(field), plain)
            } else {
                val alias = v4Alias(field)
                val aad = v4Aad(field)
                try {
                    V4_TAG + Keys.encrypt(v4Key(field), plain, aad)
                } catch (e: Exception) {
                    if (!Keys.isInvalidated(e)) throw e
                    // Previous key was invalidated (e.g. lock screen removed & re-enabled); recreate for new writes.
                    Keys.delete(alias)
                    V4_TAG + Keys.encrypt(v4Key(field), plain, aad)
                }
            }
        } finally {
            plain.fill(0)
        }
    }

    private fun dec(field: String, blob: ByteArray?): String? {
        if (blob == null) return null
        val plain = when {
            hasTag(blob, V4_TAG) -> {
                val payload = blob.copyOfRange(V4_TAG.size, blob.size)
                try {
                    withAuthKey(v4Alias(field), { v4Key(field) }) { Keys.decrypt(it, payload, v4Aad(field)) }
                } catch (_: AEADBadTagException) {
                    throw KeyLost()
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V3_TAG) -> {
                val payload = blob.copyOfRange(V3_TAG.size, blob.size)
                try {
                    withAuthKey(v3Alias(field), { v3Key(field) }) { Keys.decrypt(it, payload) }
                } catch (_: AEADBadTagException) {
                    throw KeyLost()
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V2_TAG) -> {
                val payload = blob.copyOfRange(V2_TAG.size, blob.size)
                try {
                    Keys.decrypt(v2Key(field), payload)
                } catch (_: AEADBadTagException) {
                    throw KeyLost()
                } finally {
                    payload.fill(0)
                }
            }
            else -> {
                try {
                    withAuthKey(v1Alias(field), { v1Key(field) }) { Keys.decrypt(it, blob) }
                } catch (_: AEADBadTagException) {
                    throw KeyLost()
                }
            }
        }
        return try {
            String(plain, Charsets.UTF_8)
        } finally {
            plain.fill(0)
        }
    }

    fun encrypt(d: SecretDraft, requireAuth: Boolean = false) = EncryptedDraft(
        number = enc("number", d.number.filter(Char::isDigit), requireAuth),
        expiry = enc("expiry", d.expiry, requireAuth),
        cvv = enc("cvv", d.cvv, requireAuth),
        holder = enc("holder", d.holder, requireAuth),
    )

    fun decrypt(s: CardSecret) = SecretDraft(
        number = dec("number", s.numberEnc).orEmpty(),
        expiry = dec("expiry", s.expiryEnc).orEmpty(),
        cvv = dec("cvv", s.cvvEnc).orEmpty(),
        holder = dec("holder", s.holderEnc).orEmpty(),
    )

    fun needsAuthUpgrade(s: CardSecret, deviceSecure: Boolean): Boolean {
        if (!deviceSecure) return false
        return listOf(s.numberEnc, s.expiryEnc, s.cvvEnc, s.holderEnc)
            .filterNotNull()
            .any { !hasTag(it, V4_TAG) }
    }

    /** Re-seals legacy V1/V2/V3 blobs into V4 chip-hardened auth-bound blobs while authenticated. */
    fun upgradeIfNeeded(s: CardSecret, draft: SecretDraft, deviceSecure: Boolean): EncryptedDraft? {
        if (!needsAuthUpgrade(s, deviceSecure) || draft.isEmpty) return null
        return encrypt(draft, requireAuth = true)
    }

    /** Cryptographically destroys all vault keys during full local wipe. */
    fun destroyAllKeys() {
        for (f in FIELDS) {
            Keys.delete(v1Alias(f))
            Keys.delete(v2Alias(f))
            Keys.delete(v3Alias(f))
            Keys.delete(v4Alias(f))
        }
    }
}
