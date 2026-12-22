package com.devanandsb.ccmanager.security

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

/**
 * SQLCipher passphrase: 32 random bytes (ASCII hex-encoded directly into a wipeable [ByteArray]
 * without creating immutable JVM [String] copies), wrapped by the highest-priority hardware
 * Keystore key (StrongBox chip / Knox Vault / Titan -> TEE / ThinkShield -> Software + HKDF).
 */
object DbKey {
    const val ALIAS = "duely_db_v1"
    private const val STORE_NAME = "db_key"
    private const val LEGACY_PREFS = "duely_keys"
    private const val PREF_WRAPPED = "db_wrapped"
    private const val PREF_WRAPPED_V2 = "db_wrapped_v2"
    private val V2_AAD = "CCManager:db:passphrase:v2".toByteArray(Charsets.UTF_8)
    private val HEX_BYTES = "0123456789abcdef".toByteArray(Charsets.US_ASCII)

    fun passphrase(context: Context): ByteArray {
        val store = EncryptedStateStore.get(context, STORE_NAME, legacyPrefsName = LEGACY_PREFS)
        val key = Keys.getOrCreate(ALIAS, requireAuth = false, preferStrongBox = true)

        store.getString(PREF_WRAPPED_V2, null)?.let { encoded ->
            val blob = Base64.decode(encoded, Base64.NO_WRAP)
            return try {
                Keys.decrypt(key, blob, V2_AAD)
            } finally {
                blob.fill(0)
            }
        }

        store.getString(PREF_WRAPPED, null)?.let { legacyEncoded ->
            val legacyBlob = Base64.decode(legacyEncoded, Base64.NO_WRAP)
            val hex = try {
                Keys.decrypt(key, legacyBlob)
            } finally {
                legacyBlob.fill(0)
            }
            // Upgrade wrapped blob in-place to AAD-bound V2 format without changing the DB passphrase.
            val v2Wrapped = Keys.encrypt(key, hex, V2_AAD)
            try {
                store.edit {
                    putString(PREF_WRAPPED_V2, Base64.encodeToString(v2Wrapped, Base64.NO_WRAP))
                    remove(PREF_WRAPPED)
                }
            } finally {
                v2Wrapped.fill(0)
            }
            return hex
        }

        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = try {
            toAsciiHexBytes(raw)
        } finally {
            raw.fill(0)
        }
        val wrapped = Keys.encrypt(key, hex, V2_AAD)
        try {
            store.edit { putString(PREF_WRAPPED_V2, Base64.encodeToString(wrapped, Base64.NO_WRAP)) }
        } finally {
            wrapped.fill(0)
        }
        return hex
    }

    internal fun toAsciiHexBytes(raw: ByteArray): ByteArray {
        val out = ByteArray(raw.size * 2)
        for (i in raw.indices) {
            val v = raw[i].toInt() and 0xFF
            out[i * 2] = HEX_BYTES[v ushr 4]
            out[i * 2 + 1] = HEX_BYTES[v and 0x0F]
        }
        return out
    }
}
