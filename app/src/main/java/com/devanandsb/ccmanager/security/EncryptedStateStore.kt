package com.devanandsb.ccmanager.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

/**
 * Hardware-backed (StrongBox / Knox Vault / Titan / ThinkShield / TEE) encrypted key-value store
 * for all app preferences, UI state, per-card wrapped DEKs, and database wrapping metadata.
 *
 * When a device lacks hardware security (software-only Keystore), automatically layers an inner
 * HKDF-SHA256 + AES-256-GCM envelope bound to the app signing digest and an install-bound secret.
 * Also transparently migrates any legacy plaintext SharedPreferences XML and deletes it from disk.
 */
class EncryptedStateStore private constructor(
    private val context: Context,
    private val name: String,
    private val legacyPrefsName: String?,
) {
    private val lock = Any()
    private val values = LinkedHashMap<String, Any>()
    private var loaded = false

    @Volatile
    var corruptedOnLoad: Boolean = false
        private set

    private fun storeDir(): File = File(context.noBackupFilesDir, STORE_DIR).apply { mkdirs() }
    private fun storeFile(): File = File(storeDir(), "$name.enc")
    private fun aad(): ByteArray = "CCManager:state:$name:v1".toByteArray(Charsets.UTF_8)

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val file = storeFile()
            if (file.exists()) {
                try {
                    loadFromDisk(file)
                } catch (_: Exception) {
                    corruptedOnLoad = true
                    anyCorruptionDetected = true
                }
            } else if (legacyPrefsName != null) {
                migrateFromLegacy(legacyPrefsName)
            }
            if (legacyPrefsName != null) {
                deleteLegacyPrefsFiles(context, legacyPrefsName)
            }
            loaded = true
        }
    }

    private fun loadFromDisk(file: File) {
        val raw = file.readBytes()
        if (raw.size <= HEADER_LEN) throw SecurityException("Truncated encrypted state store: $name")
        for (i in MAGIC.indices) {
            if (raw[i] != MAGIC[i]) throw SecurityException("Invalid state store header: $name")
        }
        val mode = raw[MAGIC.size]
        val payload = raw.copyOfRange(HEADER_LEN, raw.size)
        val masterKey = Keys.getOrCreate(MASTER_KEY_ALIAS, requireAuth = false, preferStrongBox = true)
        val plainBytes = try {
            when (mode) {
                MODE_HARDWARE -> Keys.decrypt(masterKey, payload, aad())
                MODE_SOFTWARE_ENVELOPE -> {
                    val outerDecrypted = Keys.decrypt(masterKey, payload, aad())
                    val envKey = deriveSoftwareEnvelopeKey(context, masterKey)
                    try {
                        Keys.decryptWithRawKey(envKey, outerDecrypted, aad())
                    } finally {
                        envKey.fill(0)
                        outerDecrypted.fill(0)
                    }
                }
                else -> throw SecurityException("Unknown state store mode: $mode")
            }
        } finally {
            payload.fill(0)
        }
        try {
            val root = JSONObject(String(plainBytes, Charsets.UTF_8))
            values.clear()
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val entry = root.optJSONObject(k) ?: continue
                when (entry.optString("t")) {
                    TYPE_BOOLEAN -> values[k] = entry.getBoolean("v")
                    TYPE_INT -> values[k] = entry.getInt("v")
                    TYPE_LONG -> values[k] = entry.getLong("v")
                    TYPE_STRING -> values[k] = entry.getString("v")
                    TYPE_STRING_SET -> {
                        val arr = entry.optJSONArray("v") ?: JSONArray()
                        values[k] = LinkedHashSet<String>(arr.length()).apply {
                            for (i in 0 until arr.length()) add(arr.getString(i))
                        }
                    }
                }
            }
        } finally {
            plainBytes.fill(0)
        }
    }

    private fun migrateFromLegacy(legacyName: String) {
        val legacy = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE) ?: return
        val all = legacy.all ?: return
        if (all.isNotEmpty()) {
            for ((k, v) in all) {
                when (v) {
                    is Boolean -> values[k] = v
                    is Int -> values[k] = v
                    is Long -> values[k] = v
                    is String -> values[k] = v
                    is Set<*> -> values[k] = v.filterIsInstance<String>().toSet()
                }
            }
            persistLocked()
            legacy.edit()?.clear()?.commit()
        }
    }

    private fun persistLocked() {
        val root = JSONObject()
        for ((k, v) in values) {
            val entry = JSONObject()
            when (v) {
                is Boolean -> entry.put("t", TYPE_BOOLEAN).put("v", v)
                is Int -> entry.put("t", TYPE_INT).put("v", v)
                is Long -> entry.put("t", TYPE_LONG).put("v", v)
                is String -> entry.put("t", TYPE_STRING).put("v", v)
                is Set<*> -> {
                    val arr = JSONArray()
                    v.filterIsInstance<String>().forEach { arr.put(it) }
                    entry.put("t", TYPE_STRING_SET).put("v", arr)
                }
                else -> continue
            }
            root.put(k, entry)
        }
        val plain = root.toString().toByteArray(Charsets.UTF_8)
        val masterKey = Keys.getOrCreate(MASTER_KEY_ALIAS, requireAuth = false, preferStrongBox = true)
        val isSoftware = Keys.securityLevelOf(context, MASTER_KEY_ALIAS) == HardwareSecurityLevel.SOFTWARE
        val modeByte: Byte
        val encryptedPayload: ByteArray = try {
            if (isSoftware) {
                modeByte = MODE_SOFTWARE_ENVELOPE
                val envKey = deriveSoftwareEnvelopeKey(context, masterKey)
                val inner = try {
                    Keys.encryptWithRawKey(envKey, plain, aad())
                } finally {
                    envKey.fill(0)
                }
                try {
                    Keys.encrypt(masterKey, inner, aad())
                } finally {
                    inner.fill(0)
                }
            } else {
                modeByte = MODE_HARDWARE
                Keys.encrypt(masterKey, plain, aad())
            }
        } finally {
            plain.fill(0)
        }

        val dir = storeDir()
        val target = File(dir, "$name.enc")
        val tmp = File(dir, "$name.enc.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(MAGIC)
                out.write(byteArrayOf(modeByte))
                out.write(encryptedPayload)
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                FileOutputStream(target).use { out ->
                    out.write(MAGIC)
                    out.write(byteArrayOf(modeByte))
                    out.write(encryptedPayload)
                    out.fd.sync()
                }
            }
        } finally {
            if (tmp.exists()) secureDeleteFile(tmp)
            encryptedPayload.fill(0)
        }
    }

    /** Securely wipes all in-memory entries and deletes the backing encrypted file. */
    fun secureClear() {
        synchronized(lock) {
            values.clear()
            loaded = true
            corruptedOnLoad = false
            secureDeleteFile(storeFile())
        }
    }

    fun contains(key: String): Boolean {
        ensureLoaded()
        synchronized(lock) { return key in values }
    }

    fun allKeys(): Set<String> {
        ensureLoaded()
        synchronized(lock) { return values.keys.toSet() }
    }

    fun allEntries(): Map<String, Any> {
        ensureLoaded()
        synchronized(lock) { return LinkedHashMap(values) }
    }

    fun getBoolean(key: String, defaultValue: Boolean): Boolean {
        ensureLoaded()
        synchronized(lock) { return (values[key] as? Boolean) ?: defaultValue }
    }

    fun getInt(key: String, defaultValue: Int): Int {
        ensureLoaded()
        synchronized(lock) { return (values[key] as? Number)?.toInt() ?: defaultValue }
    }

    fun getLong(key: String, defaultValue: Long): Long {
        ensureLoaded()
        synchronized(lock) { return (values[key] as? Number)?.toLong() ?: defaultValue }
    }

    fun getString(key: String, defaultValue: String? = null): String? {
        ensureLoaded()
        synchronized(lock) { return (values[key] as? String) ?: defaultValue }
    }

    @Suppress("UNCHECKED_CAST")
    fun getStringSet(key: String, defaultValue: Set<String> = emptySet()): Set<String> {
        ensureLoaded()
        synchronized(lock) { return (values[key] as? Set<String>)?.toSet() ?: defaultValue }
    }

    fun edit(block: Editor.() -> Unit) {
        ensureLoaded()
        synchronized(lock) {
            val editor = Editor(values)
            editor.block()
            if (editor.dirty) persistLocked()
        }
    }

    class Editor internal constructor(private val map: MutableMap<String, Any>) {
        internal var dirty = false

        fun putBoolean(key: String, value: Boolean) {
            if (map[key] != value) { map[key] = value; dirty = true }
        }

        fun putInt(key: String, value: Int) {
            if (map[key] != value) { map[key] = value; dirty = true }
        }

        fun putLong(key: String, value: Long) {
            if (map[key] != value) { map[key] = value; dirty = true }
        }

        fun putString(key: String, value: String?) {
            if (value == null) {
                remove(key)
            } else if (map[key] != value) {
                map[key] = value
                dirty = true
            }
        }

        fun putStringSet(key: String, value: Set<String>?) {
            if (value == null) {
                remove(key)
            } else {
                val copy = value.toSet()
                if (map[key] != copy) {
                    map[key] = copy
                    dirty = true
                }
            }
        }

        fun remove(key: String) {
            if (map.remove(key) != null) dirty = true
        }

        fun clear() {
            if (map.isNotEmpty()) { map.clear(); dirty = true }
        }
    }

    companion object {
        const val MASTER_KEY_ALIAS = "cc_state_master_v1"
        const val SESSION_BUNDLE_ALIAS = "cc_session_state_v1"
        private const val STORE_DIR = "cc_vault_state"
        private const val ENV_SEED_FILE = "_env_seed.bin"
        private val MAGIC = byteArrayOf('C'.code.toByte(), 'C'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte(), '1'.code.toByte())
        private const val MODE_HARDWARE: Byte = 0x01
        private const val MODE_SOFTWARE_ENVELOPE: Byte = 0x02
        private val HEADER_LEN = MAGIC.size + 1

        private const val TYPE_BOOLEAN = "b"
        private const val TYPE_INT = "i"
        private const val TYPE_LONG = "l"
        private const val TYPE_STRING = "s"
        private const val TYPE_STRING_SET = "ss"

        @Volatile
        var anyCorruptionDetected: Boolean = false
            private set

        private val instances = ConcurrentHashMap<String, EncryptedStateStore>()

        fun get(context: Context, name: String, legacyPrefsName: String? = null): EncryptedStateStore {
            val appContext = context.applicationContext
            return instances.getOrPut(name) {
                EncryptedStateStore(appContext, name, legacyPrefsName)
            }
        }

        /**
         * Encrypts a UI state string (e.g. for Compose rememberSaveable) under hardware-backed
         * AES-256-GCM + AAD (or HKDF software envelope fallback) so Activity SavedState Bundles
         * never hold plaintext sensitive fields.
         */
        fun sealSessionString(context: Context, purpose: String, value: String): String {
            if (value.isEmpty()) return ""
            return runCatching {
                val appContext = context.applicationContext
                val key = Keys.getOrCreate(SESSION_BUNDLE_ALIAS, requireAuth = false, preferStrongBox = true)
                val aad = "CCManager:bundle:$purpose:v1".toByteArray(Charsets.UTF_8)
                val plain = value.toByteArray(Charsets.UTF_8)
                try {
                    val isSoftware = Keys.securityLevelOf(appContext, SESSION_BUNDLE_ALIAS) == HardwareSecurityLevel.SOFTWARE
                    val blob = if (isSoftware) {
                        val envKey = deriveSoftwareEnvelopeKey(appContext, key)
                        val inner = try {
                            Keys.encryptWithRawKey(envKey, plain, aad)
                        } finally {
                            envKey.fill(0)
                        }
                        try {
                            Keys.encrypt(key, inner, aad)
                        } finally {
                            inner.fill(0)
                        }
                    } else {
                        Keys.encrypt(key, plain, aad)
                    }
                    Base64.encodeToString(blob, Base64.NO_WRAP)
                } finally {
                    plain.fill(0)
                }
            }.getOrDefault("")
        }

        fun unsealSessionString(context: Context, purpose: String, sealed: String): String {
            if (sealed.isEmpty()) return ""
            return runCatching {
                val appContext = context.applicationContext
                val key = Keys.getOrCreate(SESSION_BUNDLE_ALIAS, requireAuth = false, preferStrongBox = true)
                val aad = "CCManager:bundle:$purpose:v1".toByteArray(Charsets.UTF_8)
                val blob = Base64.decode(sealed, Base64.NO_WRAP)
                val isSoftware = Keys.securityLevelOf(appContext, SESSION_BUNDLE_ALIAS) == HardwareSecurityLevel.SOFTWARE
                val plain = if (isSoftware) {
                    val outer = Keys.decrypt(key, blob, aad)
                    val envKey = deriveSoftwareEnvelopeKey(appContext, key)
                    try {
                        Keys.decryptWithRawKey(envKey, outer, aad)
                    } finally {
                        envKey.fill(0)
                        outer.fill(0)
                    }
                } else {
                    Keys.decrypt(key, blob, aad)
                }
                try {
                    String(plain, Charsets.UTF_8)
                } finally {
                    plain.fill(0)
                }
            }.getOrDefault("")
        }

        private fun deleteLegacyPrefsFiles(context: Context, legacyName: String) {
            val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            listOf("$legacyName.xml", "$legacyName.xml.bak").forEach { fname ->
                val f = File(prefsDir, fname)
                if (f.exists()) secureDeleteFile(f)
            }
        }

        fun secureDeleteFile(file: File) {
            try {
                if (file.isFile) {
                    val len = file.length()
                    if (len in 1L..16L * 1024L * 1024L) {
                        val zeros = ByteArray(minOf(len.toInt(), 8192))
                        FileOutputStream(file).use { out ->
                            var remaining = len
                            while (remaining > 0) {
                                val chunk = minOf(remaining, zeros.size.toLong()).toInt()
                                out.write(zeros, 0, chunk)
                                remaining -= chunk
                            }
                            out.fd.sync()
                        }
                    }
                    file.delete()
                }
            } catch (_: Exception) {}
        }

        private fun deriveSoftwareEnvelopeKey(context: Context, masterKey: SecretKey): ByteArray {
            val dir = File(context.noBackupFilesDir, STORE_DIR).apply { mkdirs() }
            val seedFile = File(dir, ENV_SEED_FILE)
            val envAad = "CCManager:env_seed:v1".toByteArray(Charsets.UTF_8)
            val seed = if (seedFile.exists()) {
                runCatching { Keys.decrypt(masterKey, seedFile.readBytes(), envAad) }.getOrNull()
            } else null
            val activeSeed = seed ?: ByteArray(32).also {
                SecureRandom().nextBytes(it)
                val wrapped = Keys.encrypt(masterKey, it, envAad)
                val tmp = File(dir, "$ENV_SEED_FILE.tmp")
                try {
                    FileOutputStream(tmp).use { out ->
                        out.write(wrapped)
                        out.fd.sync()
                    }
                    if (!tmp.renameTo(seedFile)) {
                        FileOutputStream(seedFile).use { out ->
                            out.write(wrapped)
                            out.fd.sync()
                        }
                    }
                } finally {
                    if (tmp.exists()) secureDeleteFile(tmp)
                    wrapped.fill(0)
                }
            }
            val salt = signingSalt(context)
            return try {
                Keys.hkdfSha256(
                    ikm = activeSeed,
                    salt = salt,
                    info = "CCManager:software-envelope:v1".toByteArray(Charsets.UTF_8),
                    length = 32,
                )
            } finally {
                activeSeed.fill(0)
            }
        }

        @Suppress("DEPRECATION")
        private fun signingSalt(context: Context): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(context.packageName.toByteArray(Charsets.UTF_8))
            try {
                val pm = context.packageManager
                val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    info.signingInfo?.apkContentsSigners
                } else {
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
                }
                sigs?.forEach { md.update(it.toByteArray()) }
            } catch (_: Exception) {}
            return md.digest()
        }
    }
}
