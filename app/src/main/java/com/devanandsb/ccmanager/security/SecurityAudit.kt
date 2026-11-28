package com.devanandsb.ccmanager.security

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Debug
import androidx.biometric.BiometricManager
import com.devanandsb.ccmanager.data.Prefs
import java.io.File

/**
 * 100% offline security posture check for Settings UI.
 * Never transmits anything and exposes only plain-language guidance without technical jargon.
 */
data class SecurityReport(
    val deviceLockEnabled: Boolean,
    val appLockEnabled: Boolean,
    val instantLock: Boolean,
    val offlineMode: Boolean,
    val strongBiometricReady: Boolean,
    val hardwareBacked: Boolean,
    val integrityWarning: String?,
) {
    val fullyProtected: Boolean
        get() = deviceLockEnabled && appLockEnabled && hardwareBacked && integrityWarning == null
}

object SecurityAudit {
    private val SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/system/app/Superuser.apk",
        "/data/local/xbin/su",
        "/data/local/bin/su",
    )

    fun inspect(context: Context, prefs: Prefs, connectedMailCount: Int): SecurityReport {
        val deviceLock = Auth.deviceSecure(context)
        val strongBio = runCatching {
            BiometricManager.from(context)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
        val hw = Keys.isInsideSecureHardware(DbKey.ALIAS)
        val integrity = detectIntegrityWarning(context)

        return SecurityReport(
            deviceLockEnabled = deviceLock,
            appLockEnabled = prefs.appLockEnabled,
            instantLock = prefs.lockTimeoutSec == 0,
            offlineMode = prefs.offlineOnlyMode || connectedMailCount == 0,
            strongBiometricReady = strongBio,
            hardwareBacked = hw,
            integrityWarning = integrity,
        )
    }

    private fun detectIntegrityWarning(context: Context): String? {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) {
            return "A debugger is attached to this app."
        }
        val isDebuggableBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val hasSu = SU_PATHS.any { runCatching { File(it).exists() }.getOrDefault(false) }
        if (hasSu) {
            return "This phone appears to have elevated system access (root), which weakens app isolation."
        }
        if (!isDebuggableBuild && Build.TAGS?.contains("test-keys") == true) {
            return "This phone is running an unofficial system build."
        }
        return null
    }
}
