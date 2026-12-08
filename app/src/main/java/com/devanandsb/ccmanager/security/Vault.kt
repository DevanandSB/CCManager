package com.devanandsb.ccmanager.security

import com.devanandsb.ccmanager.data.CardSecret
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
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

    fun toSensitiveDraft(): SensitiveDraft = SensitiveDraft(
        number = number.toCharArray(),
        expiry = expiry.toCharArray(),
        cvv = cvv.toCharArray(),
        holder = holder.toCharArray(),
    )
}

/**
 * Mutable [CharArray]-backed container for decrypted card secrets so PAN/CVV avoid immutable
 * [String] retention in heap memory. Always invoke [wipe] in a `finally` block after use.
 */
class SensitiveDraft(
    val number: CharArray = CharArray(0),
    val expiry: CharArray = CharArray(0),
    val cvv: CharArray = CharArray(0),
    val holder: CharArray = CharArray(0),
) {
    val isEmpty: Boolean
        get() = isBlankChars(number) && isBlankChars(expiry) && isBlankChars(cvv) && isBlankChars(holder)

    fun wipe() {
        number.fill('\u0000')
        expiry.fill('\u0000')
        cvv.fill('\u0000')
        holder.fill('\u0000')
    }

    fun toSecretDraft(): SecretDraft = SecretDraft(
        number = String(number),
        expiry = String(expiry),
        cvv = String(cvv),
        holder = String(holder),
    )

    companion object {
        private fun isBlankChars(chars: CharArray): Boolean = chars.all { it == '\u0000' || it.isWhitespace() }
    }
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
 * V4 blobs (`CCV4\0\0\0\2`) use hardware-backed (StrongBox chip / Knox / Titan / ThinkShield / TEE),
 * unlocked-device-required, user-authenticated keys with GCM AAD bound to both `cardId` and `field`
 * (`"CCManager:vault:$cardId:$field:v4"`). Unauthenticated V2 blobs (`CCV2\0\0\0\2`) also bind GCM AAD
 * (`"CCManager:vault:$cardId:$field:v2"`). Legacy V1/V2/V3 and unbound V4 blobs remain readable only
 * during explicit migration (`allowLegacyMigration = true`) and are re-sealed into `cardId`-bound V4
 * blobs by [upgradeIfNeeded].
 */
object Vault {
    /** The vault keys died (screen lock removed or changed): what was stored with them is unreadable for good. */
    class KeyLost(cause: Throwable? = null) :
        Exception("Stored card details can't be read after the screen lock was changed. Re-enter them or restore a backup.", cause)

    internal interface CryptoBackend {
        fun getOrCreate(alias: String, requireAuth: Boolean, preferStrongBox: Boolean, unlockedDeviceRequired: Boolean): SecretKey
        fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?): ByteArray
        fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray
        fun delete(alias: String)
        fun isInvalidated(e: Throwable): Boolean
    }

    private object AndroidCryptoBackend : CryptoBackend {
        override fun getOrCreate(alias: String, requireAuth: Boolean, preferStrongBox: Boolean, unlockedDeviceRequired: Boolean): SecretKey =
            Keys.getOrCreate(alias, requireAuth, preferStrongBox, unlockedDeviceRequired)

        override fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?): ByteArray =
            Keys.encrypt(key, plain, aad)

        override fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray =
            Keys.decrypt(key, blob, aad)

        override fun delete(alias: String) = Keys.delete(alias)

        override fun isInvalidated(e: Throwable): Boolean = Keys.isInvalidated(e)
    }

    @Volatile
    internal var backend: CryptoBackend = AndroidCryptoBackend

    private val V2_LEGACY_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte(), 0, 0, 0, 1)
    private val V2_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte(), 0, 0, 0, 2)
    private val V3_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '3'.code.toByte(), 0, 0, 0, 1)
    private val V4_LEGACY_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte(), 0, 0, 0, 1)
    private val V4_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte(), 0, 0, 0, 2)
    private val FIELDS = listOf("number", "expiry", "cvv", "holder")

    private fun v1Alias(field: String) = "duely_vault_${field}_v1"
    private fun v2Alias(field: String) = "cc_vault_${field}_v2"
    private fun v3Alias(field: String) = "cc_vault_${field}_v3"
    private fun v4Alias(field: String) = "cc_vault_${field}_v4"

    private fun v2Aad(cardId: Long, field: String) = "CCManager:vault:$cardId:$field:v2".toByteArray(Charsets.UTF_8)
    private fun v4Aad(cardId: Long, field: String) = "CCManager:vault:$cardId:$field:v4".toByteArray(Charsets.UTF_8)
    private fun legacyV4Aad(field: String) = "CCManager:vault:$field:v4".toByteArray(Charsets.UTF_8)

    private fun v1Key(field: String) = backend.getOrCreate(v1Alias(field), requireAuth = true, preferStrongBox = false, unlockedDeviceRequired = false)
    private fun v2Key(field: String) = backend.getOrCreate(v2Alias(field), requireAuth = false, preferStrongBox = true, unlockedDeviceRequired = false)
    private fun v3Key(field: String) = backend.getOrCreate(v3Alias(field), requireAuth = true, preferStrongBox = true, unlockedDeviceRequired = false)
    private fun v4Key(field: String) = backend.getOrCreate(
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
            if (!backend.isInvalidated(e)) throw e
            backend.delete(alias)
            throw KeyLost(e)
        }

    private fun hasTag(blob: ByteArray, tag: ByteArray): Boolean {
        if (blob.size <= tag.size) return false
        for (i in tag.indices) if (blob[i] != tag[i]) return false
        return true
    }

    private fun isAnyV4Tagged(blob: ByteArray): Boolean = hasTag(blob, V4_TAG) || hasTag(blob, V4_LEGACY_TAG)

    private fun encodeTrimmedCharsToUtf8(chars: CharArray, digitsOnly: Boolean): ByteArray? {
        if (chars.isEmpty()) return null
        val filtered = if (digitsOnly) {
            var count = 0
            for (c in chars) if (c.isDigit()) count++
            if (count == 0) return null
            CharArray(count).also { out ->
                var idx = 0
                for (c in chars) if (c.isDigit()) out[idx++] = c
            }
        } else {
            var start = 0
            var end = chars.size - 1
            while (start <= end && (chars[start] == '\u0000' || chars[start].isWhitespace())) start++
            while (end >= start && (chars[end] == '\u0000' || chars[end].isWhitespace())) end--
            if (start > end) return null
            chars.copyOfRange(start, end + 1)
        }
        val charBuf = CharBuffer.wrap(filtered)
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val maxBytes = (filtered.size * encoder.maxBytesPerChar()).toInt().coerceAtLeast(filtered.size)
        val byteArr = ByteArray(maxBytes)
        val byteBuf = ByteBuffer.wrap(byteArr)
        return try {
            val res = encoder.encode(charBuf, byteBuf, true)
            if (res.isError) res.throwException()
            val flushRes = encoder.flush(byteBuf)
            if (flushRes.isError) flushRes.throwException()
            byteBuf.flip()
            val exact = ByteArray(byteBuf.remaining())
            byteBuf.get(exact)
            exact
        } finally {
            filtered.fill('\u0000')
            byteArr.fill(0)
        }
    }

    private fun decodeUtf8ToChars(plain: ByteArray): CharArray {
        if (plain.isEmpty()) return CharArray(0)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val byteBuf = ByteBuffer.wrap(plain)
        val maxChars = (plain.size * decoder.maxCharsPerByte()).toInt().coerceAtLeast(plain.size)
        val charArr = CharArray(maxChars)
        val charBuf = CharBuffer.wrap(charArr)
        return try {
            val res = decoder.decode(byteBuf, charBuf, true)
            if (res.isError) res.throwException()
            val flushRes = decoder.flush(charBuf)
            if (flushRes.isError) flushRes.throwException()
            charBuf.flip()
            val exact = CharArray(charBuf.remaining())
            charBuf.get(exact)
            exact
        } finally {
            charArr.fill('\u0000')
            if (byteBuf.hasArray()) byteBuf.array().fill(0)
        }
    }

    private fun encChars(cardId: Long, field: String, chars: CharArray, digitsOnly: Boolean, requireAuth: Boolean): ByteArray? {
        val plain = encodeTrimmedCharsToUtf8(chars, digitsOnly) ?: return null
        return try {
            if (!requireAuth) {
                V2_TAG + backend.encrypt(v2Key(field), plain, v2Aad(cardId, field))
            } else {
                val alias = v4Alias(field)
                val aad = v4Aad(cardId, field)
                try {
                    V4_TAG + backend.encrypt(v4Key(field), plain, aad)
                } catch (e: Exception) {
                    if (!backend.isInvalidated(e)) throw e
                    // Previous key was invalidated (e.g. lock screen removed & re-enabled); recreate for new writes.
                    backend.delete(alias)
                    V4_TAG + backend.encrypt(v4Key(field), plain, aad)
                }
            }
        } finally {
            plain.fill(0)
        }
    }

    private fun decChars(
        cardId: Long,
        field: String,
        blob: ByteArray?,
        deviceSecure: Boolean,
        allowLegacyMigration: Boolean,
    ): CharArray? {
        if (blob == null) return null
        if (deviceSecure && !isAnyV4Tagged(blob) && !allowLegacyMigration) {
            throw SecurityException("Unauthenticated vault blob requires explicit migration via Vault.upgradeIfNeeded")
        }
        val plain = when {
            hasTag(blob, V4_TAG) -> {
                val payload = blob.copyOfRange(V4_TAG.size, blob.size)
                try {
                    withAuthKey(v4Alias(field), { v4Key(field) }) { backend.decrypt(it, payload, v4Aad(cardId, field)) }
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V4_LEGACY_TAG) -> {
                if (!allowLegacyMigration) {
                    throw SecurityException("Legacy V4 vault blob requires explicit migration via Vault.upgradeIfNeeded")
                }
                val payload = blob.copyOfRange(V4_LEGACY_TAG.size, blob.size)
                try {
                    withAuthKey(v4Alias(field), { v4Key(field) }) { backend.decrypt(it, payload, legacyV4Aad(field)) }
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V3_TAG) -> {
                if (!allowLegacyMigration) {
                    throw SecurityException("Legacy V3 vault blob requires explicit migration via Vault.upgradeIfNeeded")
                }
                val payload = blob.copyOfRange(V3_TAG.size, blob.size)
                try {
                    withAuthKey(v3Alias(field), { v3Key(field) }) { backend.decrypt(it, payload, null) }
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V2_TAG) -> {
                val payload = blob.copyOfRange(V2_TAG.size, blob.size)
                try {
                    backend.decrypt(v2Key(field), payload, v2Aad(cardId, field))
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V2_LEGACY_TAG) -> {
                if (!allowLegacyMigration) {
                    throw SecurityException("Legacy V2 vault blob requires explicit migration via Vault.upgradeIfNeeded")
                }
                val payload = blob.copyOfRange(V2_LEGACY_TAG.size, blob.size)
                try {
                    backend.decrypt(v2Key(field), payload, null)
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                } finally {
                    payload.fill(0)
                }
            }
            else -> {
                if (!allowLegacyMigration) {
                    throw SecurityException("Legacy V1 vault blob requires explicit migration via Vault.upgradeIfNeeded")
                }
                try {
                    withAuthKey(v1Alias(field), { v1Key(field) }) { backend.decrypt(it, blob, null) }
                } catch (e: AEADBadTagException) {
                    throw KeyLost(e)
                }
            }
        }
        return try {
            decodeUtf8ToChars(plain)
        } finally {
            plain.fill(0)
        }
    }

    fun encrypt(cardId: Long, d: SensitiveDraft, requireAuth: Boolean) = EncryptedDraft(
        number = encChars(cardId, "number", d.number, digitsOnly = true, requireAuth = requireAuth),
        expiry = encChars(cardId, "expiry", d.expiry, digitsOnly = false, requireAuth = requireAuth),
        cvv = encChars(cardId, "cvv", d.cvv, digitsOnly = false, requireAuth = requireAuth),
        holder = encChars(cardId, "holder", d.holder, digitsOnly = false, requireAuth = requireAuth),
    )

    fun encrypt(cardId: Long, d: SecretDraft, requireAuth: Boolean): EncryptedDraft {
        val sensitive = d.toSensitiveDraft()
        return try {
            encrypt(cardId, sensitive, requireAuth)
        } finally {
            sensitive.wipe()
        }
    }

    fun decryptSensitive(
        cardId: Long,
        s: CardSecret,
        deviceSecure: Boolean = false,
        allowLegacyMigration: Boolean = false,
    ): SensitiveDraft {
        val number = decChars(cardId, "number", s.numberEnc, deviceSecure, allowLegacyMigration) ?: CharArray(0)
        val expiry = try {
            decChars(cardId, "expiry", s.expiryEnc, deviceSecure, allowLegacyMigration) ?: CharArray(0)
        } catch (t: Throwable) {
            number.fill('\u0000')
            throw t
        }
        val cvv = try {
            decChars(cardId, "cvv", s.cvvEnc, deviceSecure, allowLegacyMigration) ?: CharArray(0)
        } catch (t: Throwable) {
            number.fill('\u0000')
            expiry.fill('\u0000')
            throw t
        }
        val holder = try {
            decChars(cardId, "holder", s.holderEnc, deviceSecure, allowLegacyMigration) ?: CharArray(0)
        } catch (t: Throwable) {
            number.fill('\u0000')
            expiry.fill('\u0000')
            cvv.fill('\u0000')
            throw t
        }
        return SensitiveDraft(number = number, expiry = expiry, cvv = cvv, holder = holder)
    }

    fun decrypt(
        cardId: Long,
        s: CardSecret,
        deviceSecure: Boolean = false,
        allowLegacyMigration: Boolean = false,
    ): SecretDraft {
        val sensitive = decryptSensitive(cardId, s, deviceSecure, allowLegacyMigration)
        return try {
            sensitive.toSecretDraft()
        } finally {
            sensitive.wipe()
        }
    }

    fun needsAuthUpgrade(s: CardSecret, deviceSecure: Boolean): Boolean {
        val blobs = listOfNotNull(s.numberEnc, s.expiryEnc, s.cvvEnc, s.holderEnc)
        if (blobs.isEmpty()) return false
        return if (deviceSecure) {
            blobs.any { !hasTag(it, V4_TAG) }
        } else {
            blobs.any { !hasTag(it, V2_TAG) && !hasTag(it, V4_TAG) }
        }
    }

    /** Re-seals legacy V1/V2/V3 or unbound V4 blobs into `cardId`-bound V4 chip-hardened auth-bound blobs while authenticated. */
    fun upgradeIfNeeded(cardId: Long, s: CardSecret, draft: SensitiveDraft, deviceSecure: Boolean): EncryptedDraft? {
        if (!needsAuthUpgrade(s, deviceSecure) || draft.isEmpty) return null
        return encrypt(cardId, draft, requireAuth = deviceSecure)
    }

    /** Re-seals legacy V1/V2/V3 or unbound V4 blobs into `cardId`-bound V4 chip-hardened auth-bound blobs while authenticated. */
    fun upgradeIfNeeded(cardId: Long, s: CardSecret, draft: SecretDraft, deviceSecure: Boolean): EncryptedDraft? {
        if (!needsAuthUpgrade(s, deviceSecure) || draft.isEmpty) return null
        return encrypt(cardId, draft, requireAuth = deviceSecure)
    }

    /** Cryptographically destroys all vault keys during full local wipe. */
    fun destroyAllKeys() {
        for (f in FIELDS) {
            backend.delete(v1Alias(f))
            backend.delete(v2Alias(f))
            backend.delete(v3Alias(f))
            backend.delete(v4Alias(f))
        }
    }
}
