package com.devanandsb.ccmanager.catalog

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.data.Prefs
import com.devanandsb.ccmanager.security.EncryptedStateStore
import java.io.ByteArrayOutputStream
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface RevaluationSyncResult {
    data class Applied(val version: Int, val summary: String, val updatedCount: Int) : RevaluationSyncResult
    data class AlreadyUpToDate(val version: Int) : RevaluationSyncResult
    data class ConnectToInternetRequired(val offlineModeEnabled: Boolean) : RevaluationSyncResult
    data class Error(val message: String) : RevaluationSyncResult
}

/**
 * Verifies & applies ECDSA-P256 signed OTA devaluation delta patches when the device is online.
 * Respects CardKeep's air-gapped offline mode, enforces HTTPS-only URLs with no cleartext
 * redirects, pins the OTA signing public key, and caps response sizes.
 */
object OtaCatalogSync {
    private const val PREFS = "cc_catalog_ota"
    private const val KEY_PATCH_VERSION = "patch_version"
    private const val KEY_PATCH_SUMMARY = "patch_summary"
    private const val TIMEOUT_MS = 10_000
    internal const val MAX_OTA_RESPONSE_BYTES = 5 * 1024 * 1024

    private fun store(context: Context) =
        EncryptedStateStore.get(context, "ota_catalog", legacyPrefsName = PREFS)

    fun currentPatchVersion(context: Context): Int =
        store(context).getInt(KEY_PATCH_VERSION, 0)

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Checks & applies the latest signed OTA devaluation patch if newer than [currentPatchVersion].
     * Returns [RevaluationSyncResult.ConnectToInternetRequired] when offline or network-blocked.
     */
    suspend fun checkAndApplyUpdate(
        context: Context,
        manifestUrl: String,
    ): RevaluationSyncResult = withContext(Dispatchers.IO) {
        val prefs = Prefs(context.applicationContext)
        if (prefs.isNetworkBlocked) {
            return@withContext RevaluationSyncResult.ConnectToInternetRequired(prefs.offlineOnlyMode || prefs.completeDataLockdown)
        }
        if (!isNetworkConnected(context)) {
            return@withContext RevaluationSyncResult.ConnectToInternetRequired(false)
        }
        try {
            val manifestJson = fetchBytes(context, manifestUrl).toString(Charsets.UTF_8)
            val manifest = CatalogJson.decodeFromString(OtaManifest.serializer(), manifestJson)
            if (manifest.publicKeySpkiB64.isNotBlank() && manifest.publicKeySpkiB64 != CndbCrypto.DEFAULT_OTA_PUB_KEY_B64) {
                throw SecurityException("Untrusted OTA manifest public key")
            }
            val localVer = currentPatchVersion(context)
            val latest = manifest.latestPatch
            if (latest == null || manifest.latestVersion <= localVer) {
                return@withContext RevaluationSyncResult.AlreadyUpToDate(localVer)
            }

            val baseUrl = manifestUrl.substringBeforeLast('/')
            val patchUrl = if (latest.file.contains("://")) latest.file else "$baseUrl/${latest.file}"
            val patchBlob = fetchBytes(context, patchUrl)

            val delta = CndbCrypto.verifyAndDecodePatch(
                blob = patchBlob,
                expectedSha256Hex = latest.patchSha256,
                publicKeySpkiB64 = CndbCrypto.DEFAULT_OTA_PUB_KEY_B64,
            )
            if (delta.patchVersion <= localVer) {
                return@withContext RevaluationSyncResult.AlreadyUpToDate(localVer)
            }

            val existing = EncryptedCatalogOverlay.load(context).associateBy { it.cardId }.toMutableMap()
            for (card in delta.cards) {
                existing[card.cardId] = card
            }
            EncryptedCatalogOverlay.save(context, existing.values.toList())

            store(context).edit {
                putInt(KEY_PATCH_VERSION, delta.patchVersion)
                putString(KEY_PATCH_SUMMARY, delta.summary)
            }
            RevaluationSyncResult.Applied(delta.patchVersion, delta.summary, delta.cards.size)
        } catch (e: Exception) {
            RevaluationSyncResult.Error(e.message ?: "Failed to verify/apply OTA patch")
        }
    }

    internal fun validateHttpsUrl(urlStr: String): URL {
        val url = URL(urlStr.trim())
        if (!url.protocol.equals("https", ignoreCase = true) || url.host.isNullOrBlank()) {
            throw SecurityException("OTA catalog sync requires a valid HTTPS URL")
        }
        return url
    }

    private fun fetchBytes(context: Context, urlStr: String): ByteArray {
        if (Prefs(context.applicationContext).isNetworkBlocked) {
            throw SecurityException("Network access blocked by offline or lockdown mode.")
        }
        val url = validateHttpsUrl(urlStr)
        val conn = (url.openConnection() as? HttpsURLConnection
            ?: throw SecurityException("HTTPS connection required")).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            useCaches = false
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_OTA_RESPONSE_BYTES) {
                throw SecurityException("OTA response exceeds maximum allowed size")
            }
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                val out = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_OTA_RESPONSE_BYTES) {
                        throw SecurityException("OTA response exceeds maximum allowed size")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Automatic background OTA devaluation sync worker: triggers only when internet is connected
 * (`NetworkType.CONNECTED`) and device is not in strict offline-only mode.
 */
class CatalogSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val manifestUrl = inputData.getString(KEY_MANIFEST_URL)?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        return when (OtaCatalogSync.checkAndApplyUpdate(applicationContext, manifestUrl)) {
            is RevaluationSyncResult.Error -> if (runAttemptCount < 3) Result.retry() else Result.success()
            else -> Result.success()
        }
    }

    companion object {
        private const val WORK_NAME = "catalog_revaluation_ota_sync"
        const val KEY_MANIFEST_URL = "manifest_url"

        fun schedule(context: Context, manifestUrl: String) {
            if (runCatching { CardsApp.from(context).prefs.isNetworkBlocked }.getOrDefault(false)) {
                disable(context)
                return
            }
            val data = androidx.work.Data.Builder().putString(KEY_MANIFEST_URL, manifestUrl).build()
            val req = PeriodicWorkRequestBuilder<CatalogSyncWorker>(1, TimeUnit.DAYS)
                .setInputData(data)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun disable(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}
