package com.devanandsb.ccmanager.security

import android.content.Context
import android.util.Base64
import com.devanandsb.ccmanager.data.CardSecret
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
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
 * Field-level per-card envelope encryption for card secrets.
 *
 * V5 blobs (`CCV5\0\0\0\1` auth-bound, `CCV5\0\0\0\2` open/no-screen-lock):
 * - Format: `TAG(8) || TIER(1) || IV(12) || AES-256-GCM(ciphertext + 128-bit tag)`.
 * - Every card gets its own unique random 256-bit Data Encryption Key (DEK), wrapped under the
 *   device's highest-priority hardware Key-Encryption Key (KEK):
 *     1. Priority 1 (`0x01`): Discrete physical security chip (StrongBox HSM — Titan M/M2, Knox Vault, SPU).
 *     2. Priority 2 (`0x02`): Hardware / OEM TEE (Knox TEE, ThinkShield TEE, ARM TrustZone).
 *     3. Priority 3 (`0x03`): Software Keystore hardened with double-layer HKDF-SHA256 envelope.
 * - Wrapping per-card DEKs avoids StrongBox hardware key-slot exhaustion while giving every card
 *   its own isolated cryptographic key and instant crypto-shredding via [shredCardKey] on delete.
 * - Each field (`number`, `expiry`, `cvv`, `holder`) uses a distinct HKDF-SHA256 subkey bound to
 *   `(cardId, field, tier)`, and GCM AAD binds `(mode, cardId, field, tier)` to block card-swap,
 *   field-swap, and tier-downgrade attacks.
 *
 * V6 blobs (`CCV6\0\0\0\1` auth-bound, `CCV6\0\0\0\2` open/no-screen-lock) add a post-quantum
 * hybrid envelope (FIPS 203 `ML-KEM-768`) on top of the V5 hardware-backed per-card DEK:
 * - Format: `TAG(8) || TIER(1) || IV(12) || AES-256-GCM(ciphertext + 128-bit tag)`.
 * - StrongBox/TEE remains mandatory as the root Key-Encryption Key wrapping the 32-byte `hwDek`.
 * - Each card also owns a Keystore-protected `ML-KEM-768` encapsulation envelope whose shared secret
 *   is combined with `hwDek` via `HKDF-SHA256(hwDek || pqSharedSecret)` before deriving per-field
 *   AES-256-GCM subkeys.
 * - V5 blobs remain 100% readable and upgrade seamlessly to V6 via [upgradeIfNeeded].
 *
 * Legacy V1/V2/V3/V4 blobs remain readable only during explicit migration
 * (`allowLegacyMigration = true`) and are re-sealed into V6 hybrid envelopes by [upgradeIfNeeded].
 */
object Vault {
    const val MASTER_KEK_V5_ALIAS = "cc_vault_master_kek_v5"
    const val OPEN_KEK_V5_ALIAS = "cc_vault_open_kek_v5"

    /** The vault keys died (screen lock removed or changed): what was stored with them is unreadable for good. */
    open class KeyLost(
        message: String = "Stored card details can't be read after the screen lock was changed. Re-enter them or restore a backup.",
        cause: Throwable? = null,
    ) : Exception(message, cause)

    /** GCM authentication tag verification failed (tampering, cross-card swap, or corrupted ciphertext). */
    class IntegrityViolation(cause: Throwable? = null) :
        KeyLost("Stored card data failed integrity verification and may have been altered.", cause)

    internal interface CryptoBackend {
        fun getOrCreateWithTier(
            alias: String,
            requireAuth: Boolean,
            preferStrongBox: Boolean,
            unlockedDeviceRequired: Boolean,
        ): Pair<SecretKey, HardwareSecurityLevel>

        fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?): ByteArray
        fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray
        fun delete(alias: String)
        fun isInvalidated(e: Throwable): Boolean
    }

    internal interface CardDekStore {
        fun get(key: String): ByteArray?
        fun put(key: String, value: ByteArray)
        fun remove(key: String)
        fun clear()
    }

    private object AndroidCryptoBackend : CryptoBackend {
        override fun getOrCreateWithTier(
            alias: String,
            requireAuth: Boolean,
            preferStrongBox: Boolean,
            unlockedDeviceRequired: Boolean,
        ): Pair<SecretKey, HardwareSecurityLevel> =
            Keys.getOrCreateWithTier(alias, requireAuth, preferStrongBox, unlockedDeviceRequired)

        override fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?): ByteArray =
            Keys.encrypt(key, plain, aad)

        override fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray =
            Keys.decrypt(key, blob, aad)

        override fun delete(alias: String) = Keys.delete(alias)

        override fun isInvalidated(e: Throwable): Boolean = Keys.isInvalidated(e)
    }

    internal class InMemoryCardDekStore : CardDekStore {
        private val map = ConcurrentHashMap<String, ByteArray>()
        override fun get(key: String): ByteArray? = map[key]?.copyOf()
        override fun put(key: String, value: ByteArray) {
            map[key] = value.copyOf()
        }
        override fun remove(key: String) {
            map.remove(key)?.fill(0)
        }
        override fun clear() {
            map.values.forEach { it.fill(0) }
            map.clear()
        }
    }

    private class AndroidCardDekStore(context: Context) : CardDekStore {
        private val store = EncryptedStateStore.get(context.applicationContext, DEK_STORE_NAME)

        override fun get(key: String): ByteArray? =
            store.getString(key, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }

        override fun put(key: String, value: ByteArray) {
            store.edit { putString(key, Base64.encodeToString(value, Base64.NO_WRAP)) }
        }

        override fun remove(key: String) {
            store.edit { remove(key) }
        }

        override fun clear() {
            store.secureClear()
        }
    }

    private const val DEK_STORE_NAME = "vault_card_deks"
    private const val DEK_LEN = 32
    private const val V5_MODE_AUTH = "auth"
    private const val V5_MODE_OPEN = "open"

    @Volatile
    internal var backend: CryptoBackend = AndroidCryptoBackend

    @Volatile
    internal var dekStore: CardDekStore = InMemoryCardDekStore()

    @Volatile
    private var initialized = false

    private val dekLock = Any()

    /** Binds the persistent encrypted per-card DEK store. Safe to call repeatedly from Application.onCreate. */
    fun init(context: Context) {
        if (initialized) return
        synchronized(dekLock) {
            if (!initialized) {
                dekStore = AndroidCardDekStore(context.applicationContext)
                initialized = true
            }
        }
    }

    private val V2_LEGACY_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte(), 0, 0, 0, 1)
    private val V2_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '2'.code.toByte(), 0, 0, 0, 2)
    private val V3_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '3'.code.toByte(), 0, 0, 0, 1)
    private val V4_LEGACY_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte(), 0, 0, 0, 1)
    private val V4_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte(), 0, 0, 0, 2)
    private val V5_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '5'.code.toByte(), 0, 0, 0, 1)
    private val V5_OPEN_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '5'.code.toByte(), 0, 0, 0, 2)
    private val V6_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '6'.code.toByte(), 0, 0, 0, 1)
    private val V6_OPEN_TAG = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'V'.code.toByte(), '6'.code.toByte(), 0, 0, 0, 2)
    private val FIELDS = listOf("number", "expiry", "cvv", "holder")

    private fun v1Alias(field: String) = "duely_vault_${field}_v1"
    private fun v2Alias(field: String) = "cc_vault_${field}_v2"
    private fun v3Alias(field: String) = "cc_vault_${field}_v3"
    private fun v4Alias(field: String) = "cc_vault_${field}_v4"

    private fun v2Aad(cardId: Long, field: String) = "CCManager:vault:$cardId:$field:v2".toByteArray(Charsets.UTF_8)
    private fun v4Aad(cardId: Long, field: String) = "CCManager:vault:$cardId:$field:v4".toByteArray(Charsets.UTF_8)
    private fun legacyV4Aad(field: String) = "CCManager:vault:$field:v4".toByteArray(Charsets.UTF_8)
    private fun v5Aad(mode: String, cardId: Long, field: String, tierByte: Byte) =
        "CCManager:vault:v5:$mode:$cardId:$field:$tierByte".toByteArray(Charsets.UTF_8)
    private fun v6Aad(mode: String, cardId: Long, field: String, tierByte: Byte) =
        "CCManager:vault:v6:$mode:$cardId:$field:$tierByte".toByteArray(Charsets.UTF_8)
    private fun dekAad(mode: String, cardId: Long) =
        "CCManager:dek:v5:$mode:$cardId".toByteArray(Charsets.UTF_8)
    private fun pqcStoreKey(mode: String, cardId: Long) = "$mode:pqc:$cardId"
    private fun pqcWrapAad(mode: String, cardId: Long) =
        "CCManager:pqc:v6:$mode:$cardId".toByteArray(Charsets.UTF_8)
    private fun pqcWrapKey(hwDek: ByteArray, mode: String, cardId: Long): ByteArray =
        Keys.hkdfSha256(
            ikm = hwDek,
            salt = "CCManager:card:$cardId".toByteArray(Charsets.UTF_8),
            info = "CCManager:pqc:wrap:v6:$mode".toByteArray(Charsets.UTF_8),
            length = 32,
        )

    private fun v1Key(field: String) = backend.getOrCreateWithTier(v1Alias(field), requireAuth = true, preferStrongBox = false, unlockedDeviceRequired = false).first
    private fun v2Key(field: String) = backend.getOrCreateWithTier(v2Alias(field), requireAuth = false, preferStrongBox = true, unlockedDeviceRequired = false).first
    private fun v3Key(field: String) = backend.getOrCreateWithTier(v3Alias(field), requireAuth = true, preferStrongBox = true, unlockedDeviceRequired = false).first
    private fun v4Key(field: String) = backend.getOrCreateWithTier(v4Alias(field), requireAuth = true, preferStrongBox = true, unlockedDeviceRequired = true).first

    private fun v5Kek(requireAuth: Boolean): Pair<SecretKey, HardwareSecurityLevel> =
        if (requireAuth) {
            backend.getOrCreateWithTier(
                MASTER_KEK_V5_ALIAS,
                requireAuth = true,
                preferStrongBox = true,
                unlockedDeviceRequired = true,
            )
        } else {
            backend.getOrCreateWithTier(
                OPEN_KEK_V5_ALIAS,
                requireAuth = false,
                preferStrongBox = true,
                unlockedDeviceRequired = false,
            )
        }

    /** Runs [op] with an auth-bound key. A dead key is deleted (so the next use makes a fresh one) and reported as [KeyLost]. */
    private fun <T> withAuthKey(alias: String, keyProvider: () -> SecretKey, op: (SecretKey) -> T): T =
        try {
            op(keyProvider())
        } catch (e: Exception) {
            if (!backend.isInvalidated(e)) throw e
            backend.delete(alias)
            throw KeyLost(cause = e)
        }

    private fun deriveFieldSubkey(cardDek: ByteArray, cardId: Long, field: String, tierByte: Byte): ByteArray =
        Keys.hkdfSha256(
            ikm = cardDek,
            salt = "CCManager:card:$cardId".toByteArray(Charsets.UTF_8),
            info = "CCManager:v5:$field:$tierByte".toByteArray(Charsets.UTF_8),
            length = 32,
        )

    private fun deriveV6FieldSubkey(hybridKey: ByteArray, cardId: Long, field: String, tierByte: Byte): ByteArray =
        Keys.hkdfSha256(
            ikm = hybridKey,
            salt = "CCManager:card:$cardId".toByteArray(Charsets.UTF_8),
            info = "CCManager:v6:$field:$tierByte".toByteArray(Charsets.UTF_8),
            length = 32,
        )

    private fun hasTag(blob: ByteArray, tag: ByteArray): Boolean {
        if (blob.size <= tag.size) return false
        for (i in tag.indices) if (blob[i] != tag[i]) return false
        return true
    }

    private fun isAuthV6(blob: ByteArray): Boolean = hasTag(blob, V6_TAG)
    private fun isAuthProtected(blob: ByteArray): Boolean =
        hasTag(blob, V6_TAG) || hasTag(blob, V5_TAG) || hasTag(blob, V4_TAG) || hasTag(blob, V4_LEGACY_TAG)

    private fun getOrCreateCardDek(cardId: Long, requireAuth: Boolean): Pair<ByteArray, HardwareSecurityLevel> {
        val mode = if (requireAuth) V5_MODE_AUTH else V5_MODE_OPEN
        val storeKey = "$mode:$cardId"
        val kekAlias = if (requireAuth) MASTER_KEK_V5_ALIAS else OPEN_KEK_V5_ALIAS
        val aad = dekAad(mode, cardId)
        synchronized(dekLock) {
            val (kek, tier) = v5Kek(requireAuth)
            val existing = dekStore.get(storeKey)
            if (existing != null) {
                return try {
                    val unwrapped = backend.decrypt(kek, existing, aad)
                    existing.fill(0)
                    unwrapped to tier
                } catch (e: Exception) {
                    existing.fill(0)
                    if (backend.isInvalidated(e)) {
                        // Lock screen was removed & re-enabled; recreate KEK, card DEK, and PQC envelope for fresh writes.
                        backend.delete(kekAlias)
                        dekStore.remove(storeKey)
                        dekStore.remove(pqcStoreKey(mode, cardId))
                        val (newKek, newTier) = v5Kek(requireAuth)
                        val freshDek = ByteArray(DEK_LEN).also { SecureRandom().nextBytes(it) }
                        val wrapped = backend.encrypt(newKek, freshDek, aad)
                        try {
                            dekStore.put(storeKey, wrapped)
                        } finally {
                            wrapped.fill(0)
                        }
                        freshDek to newTier
                    } else if (e is AEADBadTagException) {
                        throw IntegrityViolation(e)
                    } else {
                        throw e
                    }
                }
            }
            val freshDek = ByteArray(DEK_LEN).also { SecureRandom().nextBytes(it) }
            val wrapped = try {
                backend.encrypt(kek, freshDek, aad)
            } catch (e: Exception) {
                freshDek.fill(0)
                if (!backend.isInvalidated(e)) throw e
                backend.delete(kekAlias)
                val (newKek, newTier) = v5Kek(requireAuth)
                val retryDek = ByteArray(DEK_LEN).also { SecureRandom().nextBytes(it) }
                val retryWrapped = backend.encrypt(newKek, retryDek, aad)
                try {
                    dekStore.put(storeKey, retryWrapped)
                } finally {
                    retryWrapped.fill(0)
                }
                return retryDek to newTier
            }
            try {
                dekStore.put(storeKey, wrapped)
            } finally {
                wrapped.fill(0)
            }
            return freshDek to tier
        }
    }

    private fun unwrapCardDek(cardId: Long, requireAuth: Boolean): ByteArray {
        val mode = if (requireAuth) V5_MODE_AUTH else V5_MODE_OPEN
        val storeKey = "$mode:$cardId"
        val kekAlias = if (requireAuth) MASTER_KEK_V5_ALIAS else OPEN_KEK_V5_ALIAS
        val aad = dekAad(mode, cardId)
        val wrapped = dekStore.get(storeKey) ?: throw KeyLost("Card encryption key missing. Re-enter details or restore a backup.")
        return try {
            withAuthKey(kekAlias, { v5Kek(requireAuth).first }) { kek ->
                backend.decrypt(kek, wrapped, aad)
            }
        } catch (e: AEADBadTagException) {
            throw IntegrityViolation(e)
        } finally {
            wrapped.fill(0)
        }
    }

    private fun getOrCreateCardHybridKey(cardId: Long, requireAuth: Boolean): Pair<ByteArray, HardwareSecurityLevel> {
        val mode = if (requireAuth) V5_MODE_AUTH else V5_MODE_OPEN
        val pqcKey = pqcStoreKey(mode, cardId)
        val wrapAad = pqcWrapAad(mode, cardId)
        val info = "CCManager:hybrid:mlkem768:v6:$mode:$cardId".toByteArray(Charsets.UTF_8)
        val salt = "CCManager:card:$cardId".toByteArray(Charsets.UTF_8)
        synchronized(dekLock) {
            val (hwDek, tier) = getOrCreateCardDek(cardId, requireAuth)
            val wrapKey = pqcWrapKey(hwDek, mode, cardId)
            val existing = dekStore.get(pqcKey)
            return try {
                if (existing != null) {
                    val packed = try {
                        Keys.decryptWithRawKey(wrapKey, existing, wrapAad)
                    } catch (e: AEADBadTagException) {
                        throw IntegrityViolation(e)
                    }
                    val (priv, ct) = try {
                        PqcEnvelope.unpackMlKemEnvelope(packed)
                    } catch (e: IllegalArgumentException) {
                        throw IntegrityViolation(e)
                    } finally {
                        packed.fill(0)
                    }
                    val pqSecret = try {
                        PqcEnvelope.decapsulateMlKem768(priv, ct)
                    } finally {
                        priv.fill(0)
                        ct.fill(0)
                    }
                    try {
                        PqcEnvelope.combineHybridKey(hwDek, pqSecret, salt = salt, info = info) to tier
                    } finally {
                        pqSecret.fill(0)
                    }
                } else {
                    val kp = PqcEnvelope.generateMlKem768KeyPair()
                    val encap = try {
                        PqcEnvelope.encapsulateMlKem768(kp.publicKey)
                    } catch (t: Throwable) {
                        kp.wipe()
                        throw t
                    }
                    val packed = PqcEnvelope.packMlKemEnvelope(kp.privateKey, encap.ciphertext)
                    try {
                        val wrapped = Keys.encryptWithRawKey(wrapKey, packed, wrapAad)
                        try {
                            dekStore.put(pqcKey, wrapped)
                        } finally {
                            wrapped.fill(0)
                        }
                        PqcEnvelope.combineHybridKey(hwDek, encap.sharedSecret, salt = salt, info = info) to tier
                    } finally {
                        packed.fill(0)
                        kp.wipe()
                        encap.wipe()
                    }
                }
            } finally {
                existing?.fill(0)
                wrapKey.fill(0)
                hwDek.fill(0)
            }
        }
    }

    private fun unwrapCardHybridKey(cardId: Long, requireAuth: Boolean): ByteArray {
        val mode = if (requireAuth) V5_MODE_AUTH else V5_MODE_OPEN
        val pqcKey = pqcStoreKey(mode, cardId)
        val wrapAad = pqcWrapAad(mode, cardId)
        val info = "CCManager:hybrid:mlkem768:v6:$mode:$cardId".toByteArray(Charsets.UTF_8)
        val salt = "CCManager:card:$cardId".toByteArray(Charsets.UTF_8)
        val hwDek = unwrapCardDek(cardId, requireAuth)
        val wrapKey = pqcWrapKey(hwDek, mode, cardId)
        val existing = dekStore.get(pqcKey)
        if (existing == null) {
            wrapKey.fill(0)
            hwDek.fill(0)
            throw KeyLost("Card post-quantum key missing. Re-enter details or restore a backup.")
        }
        return try {
            val packed = try {
                Keys.decryptWithRawKey(wrapKey, existing, wrapAad)
            } catch (e: AEADBadTagException) {
                throw IntegrityViolation(e)
            }
            val (priv, ct) = try {
                PqcEnvelope.unpackMlKemEnvelope(packed)
            } catch (e: IllegalArgumentException) {
                throw IntegrityViolation(e)
            } finally {
                packed.fill(0)
            }
            val pqSecret = try {
                PqcEnvelope.decapsulateMlKem768(priv, ct)
            } finally {
                priv.fill(0)
                ct.fill(0)
            }
            try {
                PqcEnvelope.combineHybridKey(hwDek, pqSecret, salt = salt, info = info)
            } finally {
                pqSecret.fill(0)
            }
        } finally {
            existing.fill(0)
            wrapKey.fill(0)
            hwDek.fill(0)
        }
    }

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
        val mode = if (requireAuth) V5_MODE_AUTH else V5_MODE_OPEN
        val tag = if (requireAuth) V6_TAG else V6_OPEN_TAG
        val (hybridKey, tier) = try {
            getOrCreateCardHybridKey(cardId, requireAuth)
        } catch (t: Throwable) {
            plain.fill(0)
            throw t
        }
        val tierByte = tier.tierByte
        val subkey = deriveV6FieldSubkey(hybridKey, cardId, field, tierByte)
        return try {
            val cipherBlob = Keys.encryptWithRawKey(subkey, plain, v6Aad(mode, cardId, field, tierByte))
            val out = ByteArray(tag.size + 1 + cipherBlob.size)
            System.arraycopy(tag, 0, out, 0, tag.size)
            out[tag.size] = tierByte
            System.arraycopy(cipherBlob, 0, out, tag.size + 1, cipherBlob.size)
            cipherBlob.fill(0)
            out
        } finally {
            plain.fill(0)
            subkey.fill(0)
            hybridKey.fill(0)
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
        if (deviceSecure && !isAuthProtected(blob) && !allowLegacyMigration) {
            throw SecurityException("Unauthenticated vault blob requires explicit migration via Vault.upgradeIfNeeded")
        }
        val plain = when {
            hasTag(blob, V6_TAG) -> decryptV6(V5_MODE_AUTH, V6_TAG, cardId, field, blob, requireAuth = true)
            hasTag(blob, V6_OPEN_TAG) -> decryptV6(V5_MODE_OPEN, V6_OPEN_TAG, cardId, field, blob, requireAuth = false)
            hasTag(blob, V5_TAG) -> decryptV5(V5_MODE_AUTH, V5_TAG, cardId, field, blob, requireAuth = true)
            hasTag(blob, V5_OPEN_TAG) -> decryptV5(V5_MODE_OPEN, V5_OPEN_TAG, cardId, field, blob, requireAuth = false)
            hasTag(blob, V4_TAG) -> {
                val payload = blob.copyOfRange(V4_TAG.size, blob.size)
                try {
                    withAuthKey(v4Alias(field), { v4Key(field) }) { backend.decrypt(it, payload, v4Aad(cardId, field)) }
                } catch (e: AEADBadTagException) {
                    throw IntegrityViolation(e)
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
                    throw IntegrityViolation(e)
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
                    throw IntegrityViolation(e)
                } finally {
                    payload.fill(0)
                }
            }
            hasTag(blob, V2_TAG) -> {
                val payload = blob.copyOfRange(V2_TAG.size, blob.size)
                try {
                    backend.decrypt(v2Key(field), payload, v2Aad(cardId, field))
                } catch (e: AEADBadTagException) {
                    throw IntegrityViolation(e)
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
                    throw IntegrityViolation(e)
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
                    throw IntegrityViolation(e)
                }
            }
        }
        return try {
            decodeUtf8ToChars(plain)
        } finally {
            plain.fill(0)
        }
    }

    private fun decryptV5(
        mode: String,
        tag: ByteArray,
        cardId: Long,
        field: String,
        blob: ByteArray,
        requireAuth: Boolean,
    ): ByteArray {
        val headerLen = tag.size + 1
        if (blob.size <= headerLen) throw IntegrityViolation()
        val tierByte = blob[tag.size]
        val cardDek = unwrapCardDek(cardId, requireAuth)
        val subkey = deriveFieldSubkey(cardDek, cardId, field, tierByte)
        val payload = blob.copyOfRange(headerLen, blob.size)
        return try {
            Keys.decryptWithRawKey(subkey, payload, v5Aad(mode, cardId, field, tierByte))
        } catch (e: AEADBadTagException) {
            throw IntegrityViolation(e)
        } finally {
            payload.fill(0)
            subkey.fill(0)
            cardDek.fill(0)
        }
    }

    private fun decryptV6(
        mode: String,
        tag: ByteArray,
        cardId: Long,
        field: String,
        blob: ByteArray,
        requireAuth: Boolean,
    ): ByteArray {
        val headerLen = tag.size + 1
        if (blob.size <= headerLen) throw IntegrityViolation()
        val tierByte = blob[tag.size]
        val hybridKey = unwrapCardHybridKey(cardId, requireAuth)
        val subkey = deriveV6FieldSubkey(hybridKey, cardId, field, tierByte)
        val payload = blob.copyOfRange(headerLen, blob.size)
        return try {
            Keys.decryptWithRawKey(subkey, payload, v6Aad(mode, cardId, field, tierByte))
        } catch (e: AEADBadTagException) {
            throw IntegrityViolation(e)
        } finally {
            payload.fill(0)
            subkey.fill(0)
            hybridKey.fill(0)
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
            blobs.any { !isAuthV6(it) }
        } else {
            blobs.any { !hasTag(it, V6_OPEN_TAG) && !isAuthV6(it) }
        }
    }

    /** Re-seals legacy V1/V2/V3/V4/V5 blobs into V6 hybrid (hardware + ML-KEM-768) envelopes while authenticated. */
    fun upgradeIfNeeded(cardId: Long, s: CardSecret, draft: SensitiveDraft, deviceSecure: Boolean): EncryptedDraft? {
        if (!needsAuthUpgrade(s, deviceSecure) || draft.isEmpty) return null
        return encrypt(cardId, draft, requireAuth = deviceSecure)
    }

    /** Re-seals legacy V1/V2/V3/V4/V5 blobs into V6 hybrid (hardware + ML-KEM-768) envelopes while authenticated. */
    fun upgradeIfNeeded(cardId: Long, s: CardSecret, draft: SecretDraft, deviceSecure: Boolean): EncryptedDraft? {
        if (!needsAuthUpgrade(s, deviceSecure) || draft.isEmpty) return null
        return encrypt(cardId, draft, requireAuth = deviceSecure)
    }

    /** Cryptographically shreds a single card's hardware DEK and post-quantum ML-KEM envelope upon deletion. */
    fun shredCardKey(cardId: Long) {
        synchronized(dekLock) {
            dekStore.remove("$V5_MODE_AUTH:$cardId")
            dekStore.remove("$V5_MODE_OPEN:$cardId")
            dekStore.remove(pqcStoreKey(V5_MODE_AUTH, cardId))
            dekStore.remove(pqcStoreKey(V5_MODE_OPEN, cardId))
        }
    }

    /** Cryptographically destroys all vault keys (V1-V5), wrapped card DEKs, session keys, and probes. */
    fun destroyAllKeys() {
        synchronized(dekLock) {
            dekStore.clear()
        }
        for (f in FIELDS) {
            backend.delete(v1Alias(f))
            backend.delete(v2Alias(f))
            backend.delete(v3Alias(f))
            backend.delete(v4Alias(f))
        }
        backend.delete(MASTER_KEK_V5_ALIAS)
        backend.delete(OPEN_KEK_V5_ALIAS)
        backend.delete(EncryptedStateStore.SESSION_BUNDLE_ALIAS)
        Keys.deleteInternalProbes()
    }
}
