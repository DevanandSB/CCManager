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
import com.devanandsb.ccmanager.security.EncryptedStateStore
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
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
 * Respects CardKeep's air-gapped offline mode until the user connects to the internet or triggers
 * the manual "Revaluation happened" update button.
 */
object OtaCatalogSync {
    private const val PREFS = "cc_catalog_ota"
    private const val KEY_PATCH_VERSION = "patch_version"
    private const val KEY_PATCH_SUMMARY = "patch_summary"
    private const val TIMEOUT_MS = 10_000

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
     * Returns [RevaluationSyncResult.ConnectToInternetRequired] when offline so the UI can ask the user
     * to connect to the internet and then apply automatically once connected.
     */
    suspend fun checkAndApplyUpdate(
        context: Context,
        manifestUrl: String,
        allowOverridingOfflinePref: Boolean = false,
    ): RevaluationSyncResult = withContext(Dispatchers.IO) {
        val prefs = runCatching { CardsApp.from(context).prefs }.getOrNull()
        if (prefs?.completeDataLockdown == true) {
            return@withContext RevaluationSyncResult.ConnectToInternetRequired(true)
        }
        val offlinePref = prefs?.offlineOnlyMode == true
        if ((offlinePref && !allowOverridingOfflinePref) || !isNetworkConnected(context)) {
            return@withContext RevaluationSyncResult.ConnectToInternetRequired(offlinePref)
        }
        try {
            val manifestJson = fetchBytes(manifestUrl).toString(Charsets.UTF_8)
            val manifest = CatalogJson.decodeFromString(OtaManifest.serializer(), manifestJson)
            val localVer = currentPatchVersion(context)
            val latest = manifest.latestPatch
            if (latest == null || manifest.latestVersion <= localVer) {
                return@withContext RevaluationSyncResult.AlreadyUpToDate(localVer)
            }

            val baseUrl = manifestUrl.substringBeforeLast('/')
            val patchUrl = if (latest.file.startsWith("http")) latest.file else "$baseUrl/${latest.file}"
            val patchBlob = fetchBytes(patchUrl)
            val pubKey = manifest.publicKeySpkiB64.ifBlank { CndbCrypto.DEFAULT_OTA_PUB_KEY_B64 }

            val delta = CndbCrypto.verifyAndDecodePatch(
                blob = patchBlob,
                expectedSha256Hex = latest.patchSha256,
                publicKeySpkiB64 = pubKey,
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

    private fun fetchBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            conn.inputStream.use { it.readBytes() }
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
