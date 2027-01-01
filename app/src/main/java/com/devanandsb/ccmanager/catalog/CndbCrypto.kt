package com.devanandsb.ccmanager.catalog

import android.content.Context
import com.devanandsb.ccmanager.security.Keys
import com.devanandsb.ccmanager.security.PqcEnvelope
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/**
 * Bank-grade cryptographic reader for CNDB v2 (AES-256-GCM + HKDF-SHA512 + HMAC-SHA512)
 * and ECDSA P-256 (`SHA256withECDSA`) signed OTA devaluation delta patches (`CNDP`).
 */
object CndbCrypto {
    private val CNDB_MAGIC = byteArrayOf('C'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte())
    private val CNDP_MAGIC = byteArrayOf('C'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'P'.code.toByte())
    private const val CNDB_VERSION = 2
    private const val FLAG_KEYFILE = 1
    private const val HEADER_SIZE = 52
    private const val NONCE_LEN = 12
    private const val TAG_LEN = 16
    private const val HMAC_LEN = 64

    /** Pinned ECDSA P-256 SPKI public key matching `scripts/mitc_pipeline/patch_signing_ecdsa.pub`. */
    const val DEFAULT_OTA_PUB_KEY_B64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyOC/+nsRMb/eggjSG+B9S2U9lqJdZZJqHaQNJ3otYG47KYowxeWsK9bHb1AUsUSww8q20yLzSgE8DtVDx3B/oA=="

    fun hkdfSha512(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val macExtract = Mac.getInstance("HmacSHA512").apply {
            init(SecretKeySpec(if (salt.isEmpty()) ByteArray(64) else salt, "HmacSHA512"))
        }
        val prk = macExtract.doFinal(ikm)
        val okm = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val macExpand = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(prk, "HmacSHA512")) }
            macExpand.update(t)
            macExpand.update(info)
            macExpand.update(counter.toByte())
            t = macExpand.doFinal()
            val take = minOf(t.size, length - offset)
            System.arraycopy(t, 0, okm, offset, take)
            offset += take
            counter++
        }
        prk.fill(0)
        return okm
    }

    fun hmacSha512(key: ByteArray, data: ByteArray, offset: Int = 0, len: Int = data.size): ByteArray {
        val mac = Mac.getInstance("HmacSHA512").apply { init(SecretKeySpec(key, "HmacSHA512")) }
        mac.update(data, offset, len)
        return mac.doFinal()
    }

    fun blindHash(blindKey: ByteArray, cardId: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(blindKey, "HmacSHA256")) }
        val digest = mac.doFinal(cardId.toByteArray(Charsets.UTF_8))
        return buildString(32) {
            for (i in 0 until 16) append("%02x".format(digest[i]))
        }
    }

    fun decryptAesGcm(key: ByteArray, blob: ByteArray, aad: ByteArray): ByteArray {
        require(blob.size > NONCE_LEN + TAG_LEN) { "Corrupt AES-GCM blob" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob, 0, NONCE_LEN))
        cipher.updateAAD(aad)
        return cipher.doFinal(blob, NONCE_LEN, blob.size - NONCE_LEN)
    }

    fun inflateZlib(compressed: ByteArray, maxBytes: Int = 32 * 1024 * 1024): ByteArray {
        val inflater = Inflater()
        val buf = ByteArray(8192)
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(minOf(compressed.size * 3, maxBytes).coerceAtLeast(16))
            var total = 0L
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput()) break
                    if (inflater.needsDictionary()) throw IllegalStateException("Unexpected zlib dict")
                } else {
                    total += n
                    if (total > maxBytes) {
                        throw SecurityException("Compressed catalog payload exceeds maximum uncompressed size")
                    }
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        } finally {
            buf.fill(0)
            inflater.end()
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun verifyEcdsaP256(spkiDer: ByteArray, payload: ByteArray, signature: ByteArray): Boolean = runCatching {
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spkiDer))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(pub)
            update(payload)
            verify(signature)
        }
    }.getOrDefault(false)

    /**
     * Hybrid post-quantum signature verification requiring **both** classical ECDSA P-256
     * (`SHA256withECDSA`) **and** FIPS 204 ML-DSA-65 to verify over [payload].
     */
    fun verifyHybridSignature(
        ecdsaSpkiDer: ByteArray,
        mldsaPubKeyBytes: ByteArray,
        payload: ByteArray,
        ecdsaSig: ByteArray,
        mldsaSig: ByteArray,
    ): Boolean {
        val ecdsaOk = verifyEcdsaP256(ecdsaSpkiDer, payload, ecdsaSig)
        val mldsaOk = PqcEnvelope.verifyMlDsa65(mldsaPubKeyBytes, payload, mldsaSig)
        return ecdsaOk && mldsaOk
    }

    /**
     * Verifies and decodes a signed `patch_vN.cndp` delta payload.
     *
     * - `CNDP` v2 (hybrid): `CNDP(4) | ver=2(2) | ecdsaLen(2) | mldsaLen(2) | ecdsaSig | mldsaSig | zlibPayload`.
     *   Requires **both** ECDSA P-256 and ML-DSA-65 to pass ([verifyHybridSignature]).
     * - `CNDP` v1 (legacy): `CNDP(4) | ver=1(2) | ecdsaLen(2) | ecdsaSig | zlibPayload`.
     *   Accepted **only** when [mldsaPublicKeyB64] is `null`; rejected as a downgrade when hybrid mode is required.
     */
    fun verifyAndDecodePatch(
        blob: ByteArray,
        expectedSha256Hex: String? = null,
        publicKeySpkiB64: String = DEFAULT_OTA_PUB_KEY_B64,
        mldsaPublicKeyB64: String? = null,
    ): OtaDeltaPatch {
        if (expectedSha256Hex != null && !sha256Hex(blob).equals(expectedSha256Hex, ignoreCase = true)) {
            throw SecurityException("OTA patch SHA-256 mismatch")
        }
        require(blob.size > 8) { "Truncated CNDP header" }
        for (i in 0..3) {
            if (blob[i] != CNDP_MAGIC[i]) throw SecurityException("Invalid CNDP magic")
        }
        val bb = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        val ver = bb.short.toInt() and 0xFFFF
        val spkiDer = Base64.getDecoder().decode(publicKeySpkiB64)
        val compressedPayload: ByteArray = when (ver) {
            1 -> {
                if (mldsaPublicKeyB64 != null) {
                    throw SecurityException("Hybrid ML-DSA-65 signature required; legacy CNDP v1 rejected")
                }
                val sigLen = bb.short.toInt() and 0xFFFF
                require(sigLen in 64..128 && blob.size > 8 + sigLen) { "Invalid CNDP v1 framing" }
                val sig = blob.copyOfRange(8, 8 + sigLen)
                val payload = blob.copyOfRange(8 + sigLen, blob.size)
                if (!verifyEcdsaP256(spkiDer, payload, sig)) {
                    throw SecurityException("ECDSA P-256 signature verification failed for OTA patch")
                }
                payload
            }
            2 -> {
                val mldsaKeyB64 = mldsaPublicKeyB64
                    ?: throw SecurityException("CNDP v2 hybrid patch requires a pinned ML-DSA-65 public key")
                require(blob.size > 10) { "Truncated CNDP v2 header" }
                val ecdsaLen = bb.short.toInt() and 0xFFFF
                val mldsaLen = bb.short.toInt() and 0xFFFF
                require(
                    ecdsaLen in 64..128 &&
                        mldsaLen in 3200..3400 &&
                        blob.size > 10 + ecdsaLen + mldsaLen,
                ) { "Invalid CNDP v2 framing" }
                val ecdsaSig = blob.copyOfRange(10, 10 + ecdsaLen)
                val mldsaSig = blob.copyOfRange(10 + ecdsaLen, 10 + ecdsaLen + mldsaLen)
                val payload = blob.copyOfRange(10 + ecdsaLen + mldsaLen, blob.size)
                val mldsaPub = Base64.getDecoder().decode(mldsaKeyB64)
                if (!verifyHybridSignature(spkiDer, mldsaPub, payload, ecdsaSig, mldsaSig)) {
                    throw SecurityException("Hybrid ECDSA P-256 + ML-DSA-65 signature verification failed for OTA patch")
                }
                payload
            }
            else -> throw IllegalArgumentException("Unsupported CNDP version: $ver")
        }
        val jsonText = inflateZlib(compressedPayload).toString(Charsets.UTF_8)
        return CatalogJson.decodeFromString(OtaDeltaPatch.serializer(), jsonText)
    }

    internal fun checkHeaderAndMac(raw: ByteArray, masterKey: ByteArray): ParsedCndb {
        if (raw.size < HEADER_SIZE + HMAC_LEN) throw SecurityException("Corrupt CNDB file size")
        for (i in 0..3) {
            if (raw[i] != CNDB_MAGIC[i]) throw SecurityException("Invalid CNDB magic")
        }
        val bb = ByteBuffer.wrap(raw, 0, HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        val version = bb.short.toInt() and 0xFFFF
        val flags = bb.short.toInt() and 0xFFFF
        val docCount = bb.int
        val blockCount = bb.int
        val indexCtLen = bb.int
        val salt = ByteArray(32).also { bb.get(it) }
        if (version != CNDB_VERSION || flags != FLAG_KEYFILE) {
            throw SecurityException("Unsupported CNDB version=$version flags=$flags")
        }
        val bodyLen = raw.size - HMAC_LEN
        if (docCount < 0 || blockCount < 0 || indexCtLen <= 0 || HEADER_SIZE.toLong() + indexCtLen.toLong() > bodyLen.toLong()) {
            throw SecurityException("Corrupt CNDB header bounds")
        }

        val kMac = hkdfSha512(masterKey, salt, "CNDBv2-FILE-HMAC-SHA512".toByteArray(), 64)
        val computedMac = hmacSha512(kMac, raw, 0, bodyLen)
        val storedMac = raw.copyOfRange(bodyLen, raw.size)
        if (!MessageDigest.isEqual(computedMac, storedMac)) {
            throw SecurityException("CNDB HMAC-SHA512 integrity check failed")
        }

        val kBlind = hkdfSha512(masterKey, salt, "CNDBv2-BLIND-CARD-ID".toByteArray(), 32)
        val kIdx = hkdfSha512(masterKey, salt, "CNDBv2-INDEX-AES256GCM".toByteArray(), 32)
        val aadIdx = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(CNDB_MAGIC)
            putShort(version.toShort())
            putShort(flags.toShort())
            putInt(docCount)
            putInt(blockCount)
            put(salt)
        }.array()

        val idxBlob = raw.copyOfRange(HEADER_SIZE, HEADER_SIZE + indexCtLen)
        val idxCompressed = decryptAesGcm(kIdx, idxBlob, aadIdx)
        val idxJson = inflateZlib(idxCompressed).toString(Charsets.UTF_8)
        val rows = CatalogJson.parseToJsonElement(idxJson).jsonArray
        return ParsedCndb(raw, version, flags, salt, HEADER_SIZE + indexCtLen, masterKey, kBlind, rows)
    }

    internal class ParsedCndb(
        val raw: ByteArray,
        val version: Int,
        val flags: Int,
        val salt: ByteArray,
        val blocksStart: Int,
        val masterKey: ByteArray,
        val kBlind: ByteArray,
        val rows: JsonArray,
    )
}

data class CatalogIndexHeader(
    val blindIdHex: String,
    val bankId: String,
    val cardName: String,
    val network: String,
    val variant: String,
    val status: String,
    val blockIdx: Int,
    val blkRelOff: Int,
    val blkBlobLen: Int,
    val offInBlk: Int,
    val docLen: Int,
)

/**
 * Thread-safe O(1) CNDB v2 catalog reader layered with a StrongBox/Keystore-encrypted
 * local overlay (for OTA devaluation patches and user-uploaded MITC/KFS circulars).
 */
class CndbCatalogReader(
    cndbBytes: ByteArray,
    masterKey: ByteArray,
) {
    private val parsed = CndbCrypto.checkHeaderAndMac(cndbBytes, masterKey)
    private val byBlind = HashMap<String, CatalogIndexHeader>(parsed.rows.size * 2)
    private val headers = ArrayList<CatalogIndexHeader>(parsed.rows.size)
    private val blockCache = ConcurrentHashMap<Int, ByteArray>()
    private val localOverrides = ConcurrentHashMap<String, CatalogCard>()

    init {
        for (el: JsonElement in parsed.rows) {
            val arr = el.jsonArray
            val h = CatalogIndexHeader(
                blindIdHex = arr[0].jsonPrimitive.content,
                bankId = arr[1].jsonPrimitive.content,
                cardName = arr[2].jsonPrimitive.content,
                network = arr[3].jsonPrimitive.content,
                variant = arr[4].jsonPrimitive.content,
                status = arr[5].jsonPrimitive.content,
                blockIdx = arr[6].jsonPrimitive.int,
                blkRelOff = arr[7].jsonPrimitive.int,
                blkBlobLen = arr[8].jsonPrimitive.int,
                offInBlk = arr[9].jsonPrimitive.int,
                docLen = arr[10].jsonPrimitive.int,
            )
            byBlind[h.blindIdHex] = h
            headers.add(h)
        }
    }

    val totalCards: Int get() = headers.size

    private fun readBlock(blockIdx: Int, relOff: Int, blobLen: Int): ByteArray =
        blockCache.getOrPut(blockIdx) {
            val start = parsed.blocksStart + relOff
            val blkBlob = parsed.raw.copyOfRange(start, start + blobLen)
            val plainCompLen = blobLen - 28
            val prefix = "CNDBv2-BLK-AES256GCM-".toByteArray()
            val info = ByteBuffer.allocate(prefix.size + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(prefix)
                putInt(blockIdx)
            }.array()
            val kBlk = CndbCrypto.hkdfSha512(parsed.masterKey, parsed.salt, info, 32)
            val aad = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).apply {
                put(byteArrayOf('C'.code.toByte(), 'N'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte()))
                putShort(parsed.version.toShort())
                putShort(parsed.flags.toShort())
                put(parsed.salt)
                putInt(blockIdx)
                putInt(plainCompLen)
            }.array()
            CndbCrypto.inflateZlib(CndbCrypto.decryptAesGcm(kBlk, blkBlob, aad))
        }

    fun get(cardId: String): CatalogCard? {
        localOverrides[cardId]?.let { return it }
        val h = byBlind[CndbCrypto.blindHash(parsed.kBlind, cardId)] ?: return null
        val blk = readBlock(h.blockIdx, h.blkRelOff, h.blkBlobLen)
        val docJson = String(blk, h.offInBlk, h.docLen, Charsets.UTF_8)
        return CatalogJson.decodeFromString(CatalogCard.serializer(), docJson)
    }

    fun search(query: String = "", bankId: String? = null): List<CatalogCard> {
        val q = query.trim().lowercase()
        val b = bankId?.trim()?.uppercase()
        val out = ArrayList<CatalogCard>()
        val seen = HashSet<String>()
        for (card in localOverrides.values) {
            if (b != null && card.bankId != b) continue
            if (q.isNotEmpty() && !card.cardName.lowercase().contains(q)) continue
            out.add(card)
            seen.add(card.cardId)
        }
        for (h in headers) {
            if (b != null && h.bankId != b) continue
            if (q.isNotEmpty() && !h.cardName.lowercase().contains(q)) continue
            val blk = readBlock(h.blockIdx, h.blkRelOff, h.blkBlobLen)
            val docJson = String(blk, h.offInBlk, h.docLen, Charsets.UTF_8)
            val card = CatalogJson.decodeFromString(CatalogCard.serializer(), docJson)
            if (seen.add(card.cardId)) out.add(card)
        }
        return out
    }

    fun applyOverride(card: CatalogCard) {
        localOverrides[card.cardId] = card
    }

    fun applyOtaPatch(patch: OtaDeltaPatch) {
        for (c in patch.cards) applyOverride(c)
    }
}

/** Persists user-uploaded & OTA devaluation patches encrypted under hardware-backed Android Keystore. */
object EncryptedCatalogOverlay {
    private const val KEY_ALIAS = "cc_catalog_overlay_v1"
    private const val FILE_NAME = "catalog_overlay.enc"
    private val V2_TAG = byteArrayOf('C'.code.toByte(), 'A'.code.toByte(), 'T'.code.toByte(), '2'.code.toByte())
    private val V2_AAD = "CCManager:catalog:overlay:v2".toByteArray(Charsets.UTF_8)

    fun save(context: Context, cards: List<CatalogCard>) {
        val key = Keys.getOrCreate(KEY_ALIAS, requireAuth = false, preferStrongBox = true)
        val plain = CatalogJson.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(CatalogCard.serializer()),
            cards,
        ).toByteArray(Charsets.UTF_8)
        try {
            val enc = V2_TAG + Keys.encrypt(key, plain, V2_AAD)
            val target = File(context.noBackupFilesDir, FILE_NAME)
            val tmp = File(context.noBackupFilesDir, "$FILE_NAME.tmp")
            tmp.writeBytes(enc)
            if (!tmp.renameTo(target)) target.writeBytes(enc)
            val legacy = File(context.filesDir, FILE_NAME)
            if (legacy.exists()) com.devanandsb.ccmanager.security.EncryptedStateStore.secureDeleteFile(legacy)
        } finally {
            plain.fill(0)
        }
    }

    fun load(context: Context): List<CatalogCard> {
        val primary = File(context.noBackupFilesDir, FILE_NAME)
        val legacy = File(context.filesDir, FILE_NAME)
        val target = when {
            primary.exists() -> primary
            legacy.exists() -> legacy
            else -> return emptyList()
        }
        val raw = target.readBytes()
        val key = Keys.getOrCreate(KEY_ALIAS, requireAuth = false, preferStrongBox = true)
        val isV2 = raw.size > V2_TAG.size &&
            raw[0] == V2_TAG[0] && raw[1] == V2_TAG[1] && raw[2] == V2_TAG[2] && raw[3] == V2_TAG[3]
        val plain = if (isV2) {
            Keys.decrypt(key, raw.copyOfRange(V2_TAG.size, raw.size), V2_AAD)
        } else {
            Keys.decrypt(key, raw)
        }
        return try {
            CatalogJson.decodeFromString(
                kotlinx.serialization.builtins.ListSerializer(CatalogCard.serializer()),
                plain.toString(Charsets.UTF_8),
            )
        } finally {
            plain.fill(0)
        }
    }
}
