package com.devanandsb.ccmanager.data

import androidx.room.withTransaction
import com.devanandsb.ccmanager.security.PqcEnvelope
import com.devanandsb.ccmanager.security.SensitiveDraft
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-encrypted backup of everything in the app.
 *
 * V2 (current export):
 *   "CARDSBK2" | memKiB (4) | iterations (4) | parallelism (1) | salt (16) | iv (12) | AES-256-GCM( gzip( JSON ) ).
 *   Key derived via memory-hard Argon2id (64 MiB, 3 iterations, parallelism 1) for quantum- and ASIC-resistant
 *   offline password hardening.
 *
 * V1 (legacy restore only):
 *   "CARDSBK1" | iterations (4) | salt (16) | iv (12) | AES-256-GCM( gzip( JSON ) ).
 *   Key derived via PBKDF2-HMAC-SHA256.
 *
 * In both versions, the entire header is authenticated as GCM AAD so tampering fails decryption.
 * Card secrets are inside in plain form (the file is the protection) and are re-encrypted under the
 * new phone's own Keystore + ML-KEM-768 hybrid vault keys on restore.
 * Not included: the Gmail app password (revocable; paste it again after restoring).
 */
object Backup {
    private val MAGIC_V1 = "CARDSBK1".toByteArray()
    private val MAGIC_V2 = "CARDSBK2".toByteArray()
    private const val V1_ITERATIONS = 600_000
    private const val V2_MEMORY_KIB = 65_536
    private const val V2_ITERATIONS = 3
    private const val V2_PARALLELISM = 1
    private const val FORMAT = 1
    private const val MAX_BACKUP_BYTES = 64 * 1024 * 1024
    internal const val MAX_UNCOMPRESSED_BACKUP_BYTES = 64 * 1024 * 1024
    private val PENDING_PDF_OUTCOMES = setOf("locked", "unmatched")

    class WrongPassword : Exception("Wrong password, or not a Cards backup")

    /** What a backup holds, shown before restoring. */
    data class Summary(val createdAt: Long, val cards: Int, val statements: Int, val transactions: Int)

    /** Decrypted contents, ready to restore. */
    class Contents internal constructor(internal val json: JSONObject) {
        val summary = Summary(
            json.optLong("createdAt"),
            json.optJSONArray("cards")?.length() ?: 0,
            json.optJSONArray("statements")?.length() ?: 0,
            json.optJSONArray("transactions")?.length() ?: 0,
        )
    }

    // ---------- Crypto ----------

    private fun pbkdf2Key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    private fun argon2idKey(
        password: CharArray,
        salt: ByteArray,
        memoryKiB: Int,
        iterations: Int,
        parallelism: Int,
    ): SecretKeySpec {
        val raw = PqcEnvelope.deriveArgon2idKey(
            password = password,
            salt = salt,
            memoryKiB = memoryKiB,
            iterations = iterations,
            parallelism = parallelism,
            keyLenBytes = 32,
        )
        return try {
            SecretKeySpec(raw, "AES")
        } finally {
            raw.fill(0)
        }
    }

    /** Seals a backup using V2 (`CARDSBK2`: Argon2id + AES-256-GCM). */
    fun seal(plain: ByteArray, password: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val header = MAGIC_V2 + intBytes(V2_MEMORY_KIB) + intBytes(V2_ITERATIONS) + byteArrayOf(V2_PARALLELISM.toByte()) + salt + iv
        val compressed = gzip(plain)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(
                Cipher.ENCRYPT_MODE,
                argon2idKey(password, salt, V2_MEMORY_KIB, V2_ITERATIONS, V2_PARALLELISM),
                GCMParameterSpec(128, iv),
            )
            c.updateAAD(header)
            header + c.doFinal(compressed)
        } finally {
            compressed.fill(0)
        }
    }

    /** Legacy V1 (`CARDSBK1`: PBKDF2-HMAC-SHA256) sealer kept strictly for backward-compatibility tests. */
    internal fun sealLegacyV1(plain: ByteArray, password: CharArray): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val header = MAGIC_V1 + intBytes(V1_ITERATIONS) + salt + iv
        val compressed = gzip(plain)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, pbkdf2Key(password, salt, V1_ITERATIONS), GCMParameterSpec(128, iv))
            c.updateAAD(header)
            header + c.doFinal(compressed)
        } finally {
            compressed.fill(0)
        }
    }

    /** Opens either a V2 (`CARDSBK2`, Argon2id) or legacy V1 (`CARDSBK1`, PBKDF2) backup. */
    fun open(file: ByteArray, password: CharArray): ByteArray {
        if (file.size <= MAGIC_V1.size || file.size > MAX_BACKUP_BYTES) throw WrongPassword()
        val magic = file.copyOfRange(0, MAGIC_V1.size)
        return when {
            magic.contentEquals(MAGIC_V2) -> openV2(file, password)
            magic.contentEquals(MAGIC_V1) -> openV1(file, password)
            else -> throw WrongPassword()
        }
    }

    private fun openV2(file: ByteArray, password: CharArray): ByteArray {
        val headerLen = MAGIC_V2.size + 4 + 4 + 1 + 16 + 12
        if (file.size <= headerLen) throw WrongPassword()
        val memoryKiB = readInt(file, MAGIC_V2.size)
        val iterations = readInt(file, MAGIC_V2.size + 4)
        val parallelism = file[MAGIC_V2.size + 8].toInt() and 0xFF
        if (memoryKiB !in 8_192..262_144 || iterations !in 1..16 || parallelism !in 1..8) throw WrongPassword()
        val saltStart = MAGIC_V2.size + 9
        val salt = file.copyOfRange(saltStart, saltStart + 16)
        val iv = file.copyOfRange(saltStart + 16, headerLen)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(
                Cipher.DECRYPT_MODE,
                argon2idKey(password, salt, memoryKiB, iterations, parallelism),
                GCMParameterSpec(128, iv),
            )
            c.updateAAD(file.copyOfRange(0, headerLen))
            val compressed = c.doFinal(file, headerLen, file.size - headerLen)
            try {
                gunzip(compressed)
            } finally {
                compressed.fill(0)
            }
        } catch (_: javax.crypto.AEADBadTagException) {
            throw WrongPassword()
        }
    }

    private fun openV1(file: ByteArray, password: CharArray): ByteArray {
        val headerLen = MAGIC_V1.size + 4 + 16 + 12
        if (file.size <= headerLen) throw WrongPassword()
        val iterations = readInt(file, MAGIC_V1.size)
        if (iterations !in 10_000..5_000_000) throw WrongPassword()
        val salt = file.copyOfRange(MAGIC_V1.size + 4, MAGIC_V1.size + 20)
        val iv = file.copyOfRange(MAGIC_V1.size + 20, headerLen)
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, pbkdf2Key(password, salt, iterations), GCMParameterSpec(128, iv))
            c.updateAAD(file.copyOfRange(0, headerLen))
            val compressed = c.doFinal(file, headerLen, file.size - headerLen)
            try {
                gunzip(compressed)
            } finally {
                compressed.fill(0)
            }
        } catch (_: javax.crypto.AEADBadTagException) {
            throw WrongPassword()
        }
    }

    private fun intBytes(v: Int) = byteArrayOf(
        (v ushr 24).toByte(),
        (v ushr 16).toByte(),
        (v ushr 8).toByte(),
        v.toByte(),
    )
    private fun readInt(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF shl 24) or (b[o + 1].toInt() and 0xFF shl 16) or (b[o + 2].toInt() and 0xFF shl 8) or (b[o + 3].toInt() and 0xFF)
    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun gunzip(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        return try {
            GZIPInputStream(ByteArrayInputStream(b)).use { gis ->
                while (true) {
                    val n = gis.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_UNCOMPRESSED_BACKUP_BYTES) {
                        throw SecurityException("Backup exceeds maximum uncompressed size")
                    }
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        } finally {
            buf.fill(0)
        }
    }

    // ---------- Export ----------

    /**
     * Builds the JSON and immediately wipes all [SensitiveDraft] buffers in [secrets] in a `finally` block.
     * [secrets] are the decrypted card secrets by card id (needs an unlocked vault).
     */
    suspend fun collect(db: AppDatabase, secrets: Map<Long, SensitiveDraft>, prefs: Prefs): ByteArray {
        if (prefs.completeDataLockdown) {
            secrets.values.forEach { it.wipe() }
            throw SecurityException("Backup export is blocked by Complete Data Lockdown.")
        }
        val d = db.backup()
        return try {
            val o = JSONObject()
                .put("format", FORMAT)
                .put("createdAt", System.currentTimeMillis())
                .put("cards", JSONArray(d.cards().map { c ->
                    JSONObject().put("id", c.id).put("nickname", c.nickname).put("issuer", c.issuer).put("network", c.network)
                        .put("last4", c.last4).put("limitPaise", c.limitPaise).put("outstandingPaise", c.outstandingPaise)
                        .put("statementDay", c.statementDay).put("dueOffsetDays", c.dueOffsetDays).put("color", c.color)
                        .put("reminderLeads", c.reminderLeads)
                        .put("reminderHour", c.reminderHour)
                        .put("reminderMinute", c.reminderMinute)
                        .put("notes", c.notes)
                        .put("createdAt", c.createdAt).putOpt("archivedAt", c.archivedAt).put("kind", c.kind).putOpt("art", c.art)
                        .put("billingSet", c.billingSet)
                        .apply {
                            secrets[c.id]?.let { s ->
                                put(
                                    "secret",
                                    JSONObject()
                                        .put("number", String(s.number))
                                        .put("expiry", String(s.expiry))
                                        .put("cvv", String(s.cvv))
                                        .put("holder", String(s.holder)),
                                )
                            }
                        }
                }))
                .put("payments", JSONArray(d.payments().map {
                    JSONObject().put("id", it.id).put("cardId", it.cardId).put("dueEpochDay", it.dueEpochDay)
                        .put("paidOnEpochDay", it.paidOnEpochDay).put("amountPaise", it.amountPaise)
                }))
                .put("statements", JSONArray(d.statements().map { s ->
                    JSONObject().put("id", s.id).put("cardId", s.cardId).put("statementEpochDay", s.statementEpochDay)
                        .putOpt("periodStartEpochDay", s.periodStartEpochDay).putOpt("dueEpochDay", s.dueEpochDay)
                        .putOpt("totalDuePaise", s.totalDuePaise).putOpt("minDuePaise", s.minDuePaise).putOpt("openingPaise", s.openingPaise)
                        .put("debitsPaise", s.debitsPaise).put("creditsPaise", s.creditsPaise).put("status", s.status).put("note", s.note)
                        .put("sourceMsgId", s.sourceMsgId).put("fileHash", s.fileHash).put("parser", s.parser).put("rawText", s.rawText)
                        .put("importedAt", s.importedAt).putOpt("rewardPointsBalance", s.rewardPointsBalance)
                        .putOpt("rewardPointsEarned", s.rewardPointsEarned).putOpt("cashbackPaise", s.cashbackPaise)
                        .putOpt("rewardUnit", s.rewardUnit).putOpt("creditLimitPaise", s.creditLimitPaise)
                }))
                .put("transactions", JSONArray(d.txns().map { t ->
                    JSONObject().put("id", t.id).put("cardId", t.cardId).putOpt("statementId", t.statementId).put("epochDay", t.epochDay)
                        .put("merchant", t.merchant).put("amountPaise", t.amountPaise).put("isCredit", t.isCredit)
                        .putOpt("categoryId", t.categoryId).put("reference", t.reference).put("dedupeKey", t.dedupeKey)
                        .put("kind", t.kind).put("note", t.note).put("sourceText", t.sourceText)
                }))
                .put("categories", JSONArray(d.categories().map { JSONObject().put("id", it.id).put("name", it.name).put("color", it.color) }))
                .put("rules", JSONArray(d.rules().map {
                    JSONObject().put("id", it.id).put("categoryId", it.categoryId).put("pattern", it.pattern).put("priority", it.priority)
                }))
                .put("importLog", JSONArray(d.importLog().map { l ->
                    JSONObject().put("key", l.key).put("msgId", l.msgId).put("subject", l.subject).put("sender", l.sender)
                        .put("receivedAt", l.receivedAt).put("outcome", l.outcome).put("detail", l.detail)
                        .putOpt("statementId", l.statementId).put("at", l.at)
                }))
                .put("senderCards", JSONArray(d.senderCards().map { JSONObject().put("sender", it.sender).put("cardId", it.cardId) }))
                .put("holderNames", JSONArray(db.dao().holderNames().map {
                    JSONObject().put("name", it.name).put("lastUsed", it.lastUsed).put("uses", it.uses)
                }))
                .put("prefs", JSONObject()
                    .put("lockTimeoutSec", prefs.lockTimeoutSec).put("defaultLeads", prefs.defaultLeads)
                    .put("defaultReminderHour", prefs.defaultReminderHour)
                    .put("defaultReminderMinute", prefs.defaultReminderMinute)
                    .put("sameReminderTimeForAll", prefs.sameReminderTimeForAll)
                    .put("reminderTimeConfigured", prefs.reminderTimeConfigured)
                    .put("palette", prefs.palette).put("themeMode", prefs.themeMode))
            val allMail = d.mailSources()
            val sharedProfile = allMail.firstNotNullOfOrNull { runCatching { ProfileCrypt.dec(it.profileEnc) }.getOrNull() }
            allMail.firstOrNull()?.let { m ->
                o.put("mail", JSONObject().put("host", m.host).put("port", m.port).put("user", m.user)
                    .put("extraSenders", m.extraSenders).put("lookbackDays", m.lookbackDays)
                    .putOpt("profile", sharedProfile))
            }
            val activeAccounts = allMail.filter { it.user.isNotBlank() }
            if (activeAccounts.isNotEmpty() || sharedProfile != null) {
                o.put("mailAccounts", JSONArray(activeAccounts.map { m ->
                    JSONObject().put("host", m.host).put("port", m.port).put("user", m.user)
                        .put("extraSenders", m.extraSenders).put("lookbackDays", m.lookbackDays)
                }))
                o.putOpt("profile", sharedProfile)
            }
            o.toString().toByteArray(Charsets.UTF_8)
        } finally {
            secrets.values.forEach { it.wipe() }
        }
    }

    fun parse(plain: ByteArray): Contents {
        val json = try {
            runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: throw WrongPassword()
        } finally {
            plain.fill(0)
        }
        if (json.optInt("format") > FORMAT) throw IllegalStateException("This backup is from a newer version of Cards. Update the app first.")
        return Contents(json)
    }

    // ---------- Restore ----------

    /**
     * Replaces everything with the backup. [encrypt] turns plain secrets into this phone's vault blobs
     * bound to each card's `cardId` (needs an unlocked vault). Returns the number of cards restored.
     */
    suspend fun restore(
        db: AppDatabase,
        contents: Contents,
        prefs: Prefs,
        requireProfileAuth: Boolean,
        encrypt: (cardId: Long, draft: SensitiveDraft) -> CardSecretBlobs,
    ): Int {
        if (prefs.completeDataLockdown) {
            throw SecurityException("Backup restore is blocked by Complete Data Lockdown.")
        }
        val j = contents.json
        val d = db.backup()
        fun arr(k: String) = j.optJSONArray(k) ?: JSONArray()
        fun JSONObject.lOrNull(k: String) = if (has(k) && !isNull(k)) getLong(k) else null
        fun JSONObject.sOrNull(k: String) = if (has(k) && !isNull(k)) getString(k) else null
        fun <T> map(k: String, f: (JSONObject) -> T) = (0 until arr(k).length()).map { f(arr(k).getJSONObject(it)) }

        val cards = map("cards") { c ->
            val id = c.getLong("id")
            val nickname = c.getString("nickname")
            val issuer = c.getString("issuer")
            val network = c.getString("network")
            val last4 = c.getString("last4")
            val limitPaise = c.optLong("limitPaise")
            val outstandingPaise = c.optLong("outstandingPaise")
            val statementDay = c.optInt("statementDay", 1)
            val dueOffsetDays = c.optInt("dueOffsetDays", 20)
            val notes = c.optString("notes")
            val kind = c.optString("kind", CardKind.CREDIT)
            require(id > 0L) { "Invalid card id in backup" }
            require(last4.length <= 4 && last4.all { it.isDigit() }) { "Invalid card last4 in backup" }
            require(statementDay in 1..31) { "Invalid statementDay in backup" }
            require(dueOffsetDays in 0..60) { "Invalid dueOffsetDays in backup" }
            require(limitPaise >= 0L && outstandingPaise >= 0L) { "Invalid card balance in backup" }
            require(kind in CardKind.all) { "Invalid card kind in backup" }
            require(nickname.length <= 120 && issuer.length <= 120 && network.length <= 60 && notes.length <= 10_000) {
                "Invalid card text field in backup"
            }
            val reminderHour = c.optInt("reminderHour", 9)
            val reminderMinute = c.optInt("reminderMinute", 0)
            require(reminderHour in 0..23) { "Invalid reminderHour in backup" }
            require(reminderMinute in 0..59) { "Invalid reminderMinute in backup" }
            Card(
                id = id, nickname = nickname, issuer = issuer, network = network,
                last4 = last4, limitPaise = limitPaise, outstandingPaise = outstandingPaise,
                statementDay = statementDay, dueOffsetDays = dueOffsetDays, color = c.getLong("color"),
                reminderLeads = c.optString("reminderLeads", "5,2,0"),
                reminderHour = reminderHour, reminderMinute = reminderMinute,
                notes = notes,
                createdAt = c.optLong("createdAt", System.currentTimeMillis()), archivedAt = c.lOrNull("archivedAt"),
                kind = kind,
                art = c.optString("art").ifBlank { null },
                // Older backups predate optional billing: their cycles were always set.
                billingSet = c.optBoolean("billingSet", true),
            )
        }
        // Validate restored mail settings before touching the database.
        val validatedMultiMail = if (j.has("mailAccounts")) map("mailAccounts") { m ->
            val host = m.optString("host", "imap.gmail.com").ifBlank { "imap.gmail.com" }
            val port = m.optInt("port", 993)
            val user = m.optString("user")
            val lookbackDays = m.optInt("lookbackDays", 120)
            require(port in 1..65535) { "Invalid mail port in backup" }
            require(lookbackDays in 1..3650) { "Invalid mail lookbackDays in backup" }
            require(host.length <= 255 && host.none { it.isWhitespace() || it.isISOControl() }) { "Invalid mail host in backup" }
            require(user.length <= 320 && user.none { it.isISOControl() }) { "Invalid mail user in backup" }
            MailSource(
                host = host, port = port, user = user,
                passwordEnc = null,
                extraSenders = m.optString("extraSenders"),
                profileEnc = null,
                lookbackDays = lookbackDays,
            )
        } else emptyList()
        val legacyMailObj = j.optJSONObject("mail")
        if (legacyMailObj != null) {
            val host = legacyMailObj.optString("host", "imap.gmail.com").ifBlank { "imap.gmail.com" }
            val port = legacyMailObj.optInt("port", 993)
            val user = legacyMailObj.optString("user")
            val lookbackDays = legacyMailObj.optInt("lookbackDays", 120)
            require(port in 1..65535) { "Invalid mail port in backup" }
            require(lookbackDays in 1..3650) { "Invalid mail lookbackDays in backup" }
            require(host.length <= 255 && host.none { it.isWhitespace() || it.isISOControl() }) { "Invalid mail host in backup" }
            require(user.length <= 320 && user.none { it.isISOControl() }) { "Invalid mail user in backup" }
        }
        j.optJSONObject("prefs")?.let { p ->
            val timeout = p.optInt("lockTimeoutSec", prefs.lockTimeoutSec)
            val leads = p.optString("defaultLeads", prefs.defaultLeads)
            val rHour = p.optInt("defaultReminderHour", prefs.defaultReminderHour)
            val rMinute = p.optInt("defaultReminderMinute", prefs.defaultReminderMinute)
            val pal = p.optString("palette", prefs.palette)
            val mode = p.optString("themeMode", prefs.themeMode)
            require(timeout in -1..86_400) { "Invalid lockTimeoutSec in backup" }
            require(rHour in 0..23) { "Invalid defaultReminderHour in backup" }
            require(rMinute in 0..59) { "Invalid defaultReminderMinute in backup" }
            require(mode in setOf("system", "light", "dark")) { "Invalid themeMode in backup" }
            require(pal.length in 1..64 && pal.none { it.isISOControl() }) { "Invalid palette in backup" }
            require(leads.length <= 64 && leads.none { it.isISOControl() }) { "Invalid defaultLeads in backup" }
        }

        // Encrypt before touching the database, so a failed unlock leaves everything as it was.
        val secrets = map("cards") { c ->
            val cid = c.getLong("id")
            c.optJSONObject("secret")?.let { s ->
                val draft = SensitiveDraft(
                    number = s.optString("number").toCharArray(),
                    expiry = s.optString("expiry").toCharArray(),
                    cvv = s.optString("cvv").toCharArray(),
                    holder = s.optString("holder").toCharArray(),
                )
                try {
                    if (draft.isEmpty) null else encrypt(cid, draft).let { b -> CardSecret(cid, b.number, b.expiry, b.cvv, b.holder) }
                } finally {
                    draft.wipe()
                }
            }
        }.filterNotNull()

        db.withTransaction {
            d.clearSenderCards(); d.clearPendingPdfs(); d.clearImportLog(); d.clearTxns(); d.clearStatements()
            d.clearPayments(); d.clearSecrets(); d.clearCards(); d.clearRules(); d.clearCategories()

            d.putCards(cards)
            d.putSecrets(secrets)
            d.putPayments(map("payments") { Payment(it.getLong("id"), it.getLong("cardId"), it.getLong("dueEpochDay"), it.getLong("paidOnEpochDay"), it.getLong("amountPaise")) })
            d.putCategories(map("categories") { Category(it.getLong("id"), it.getString("name"), it.getLong("color")) })
            d.putRules(map("rules") { CategoryRule(it.getLong("id"), it.getLong("categoryId"), it.getString("pattern"), it.getInt("priority")) })
            d.putStatements(map("statements") { s ->
                Statement(
                    id = s.getLong("id"), cardId = s.getLong("cardId"), statementEpochDay = s.getLong("statementEpochDay"),
                    periodStartEpochDay = s.lOrNull("periodStartEpochDay"), dueEpochDay = s.lOrNull("dueEpochDay"),
                    totalDuePaise = s.lOrNull("totalDuePaise"), minDuePaise = s.lOrNull("minDuePaise"), openingPaise = s.lOrNull("openingPaise"),
                    debitsPaise = s.optLong("debitsPaise"), creditsPaise = s.optLong("creditsPaise"), status = s.optString("status", Ledger.STATUS_OK),
                    note = s.optString("note"), sourceMsgId = s.optString("sourceMsgId"), fileHash = s.getString("fileHash"),
                    parser = s.optString("parser"), rawText = s.optString("rawText"), importedAt = s.optLong("importedAt"),
                    rewardPointsBalance = s.lOrNull("rewardPointsBalance"), rewardPointsEarned = s.lOrNull("rewardPointsEarned"),
                    cashbackPaise = s.lOrNull("cashbackPaise"), rewardUnit = s.sOrNull("rewardUnit"), creditLimitPaise = s.lOrNull("creditLimitPaise"),
                )
            })
            d.putTxns(map("transactions") { t ->
                Txn(
                    id = t.getLong("id"), cardId = t.getLong("cardId"), statementId = t.lOrNull("statementId"), epochDay = t.getLong("epochDay"),
                    merchant = t.getString("merchant"), amountPaise = t.getLong("amountPaise"), isCredit = t.getBoolean("isCredit"),
                    categoryId = t.lOrNull("categoryId"), reference = t.optString("reference"), dedupeKey = t.getString("dedupeKey"),
                    kind = t.optString("kind", "spend"), note = t.optString("note"), sourceText = t.optString("sourceText"),
                )
            })
            // Waiting PDFs aren't in the backup, so "locked" / "unmatched" rows would point at nothing. Drop them:
            // the next sync then sees those emails as new and fetches the PDFs again.
            d.putImportLog(map("importLog") { l ->
                ImportLog(
                    l.getString("key"), l.optString("msgId"), l.optString("subject"), l.optString("sender"), l.optLong("receivedAt"),
                    l.optString("outcome"), l.optString("detail"), l.lOrNull("statementId"), l.optLong("at"),
                )
            }.filter { it.outcome !in PENDING_PDF_OUTCOMES })
            d.putSenderCards(map("senderCards") { SenderCard(it.getString("sender"), it.getLong("cardId")) })

            // Saved names. Older backups have none: take them from the cards' own holder names instead.
            val names = if (j.has("holderNames")) map("holderNames") { n ->
                HolderName(HolderName.normalise(n.getString("name")), n.optLong("lastUsed"), n.optInt("uses"))
            } else map("cards") { c -> c.optJSONObject("secret")?.optString("holder").orEmpty() }
                .map { HolderName.normalise(it) }.filter { it.isNotEmpty() }
                .groupingBy { it }.eachCount().map { (n, uses) -> HolderName(n, System.currentTimeMillis(), uses) }
            db.dao().clearHolderNames()
            db.dao().putHolderNames(names.filter { it.name.isNotEmpty() }.distinctBy { it.name })

            // Email: keep this phone's saved app password for any matching account email; otherwise it must be re-entered.
            val oldAccounts = d.mailSources()
            d.clearMailSource()
            val topProfile = j.sOrNull("profile") ?: legacyMailObj?.sOrNull("profile")
            val restoredProfileEnc = topProfile?.let { ProfileCrypt.enc(it, requireAuth = requireProfileAuth) }
            val multi = validatedMultiMail.map { ms ->
                MailSource(
                    host = ms.host, port = ms.port, user = ms.user,
                    passwordEnc = oldAccounts.firstOrNull { it.user.equals(ms.user, true) }?.passwordEnc,
                    extraSenders = ms.extraSenders,
                    profileEnc = null,
                    lookbackDays = ms.lookbackDays,
                )
            }
            if (multi.isNotEmpty()) {
                val withProfile = multi.mapIndexed { idx, ms ->
                    if (idx == 0) MailSource(ms.id, ms.host, ms.port, ms.user, ms.passwordEnc, ms.extraSenders, restoredProfileEnc, ms.lookbackDays)
                    else ms
                }
                d.putMailSources(withProfile)
            } else if (legacyMailObj != null) {
                val host = legacyMailObj.optString("host", "imap.gmail.com").ifBlank { "imap.gmail.com" }
                val user = legacyMailObj.optString("user")
                d.putMailSource(
                    MailSource(
                        host = host, port = legacyMailObj.optInt("port", 993), user = user,
                        passwordEnc = oldAccounts.firstOrNull { it.user.equals(user, true) }?.passwordEnc,
                        extraSenders = legacyMailObj.optString("extraSenders"),
                        profileEnc = restoredProfileEnc,
                        lookbackDays = legacyMailObj.optInt("lookbackDays", 120),
                    ),
                )
            } else if (restoredProfileEnc != null) {
                d.putMailSource(MailSource(profileEnc = restoredProfileEnc))
            }
        }

        j.optJSONObject("prefs")?.let { p ->
            prefs.lockTimeoutSec = p.optInt("lockTimeoutSec", prefs.lockTimeoutSec)
            prefs.defaultLeads = p.optString("defaultLeads", prefs.defaultLeads)
            prefs.defaultReminderHour = p.optInt("defaultReminderHour", prefs.defaultReminderHour)
            prefs.defaultReminderMinute = p.optInt("defaultReminderMinute", prefs.defaultReminderMinute)
            prefs.sameReminderTimeForAll = p.optBoolean("sameReminderTimeForAll", prefs.sameReminderTimeForAll)
            prefs.reminderTimeConfigured = p.optBoolean("reminderTimeConfigured", prefs.reminderTimeConfigured)
            prefs.palette = p.optString("palette", prefs.palette)
            prefs.themeMode = p.optString("themeMode", prefs.themeMode)
        }
        return cards.size
    }

    /** Vault output for one card, without importing security types into the data layer. */
    class CardSecretBlobs(val number: ByteArray?, val expiry: ByteArray?, val cvv: ByteArray?, val holder: ByteArray?)
}
