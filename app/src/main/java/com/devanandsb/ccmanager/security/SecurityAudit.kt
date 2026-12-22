package com.devanandsb.ccmanager.security

import android.content.Context
import com.devanandsb.ccmanager.data.Prefs

/**
 * 100% offline security posture check for Settings UI.
 * Never transmits anything and exposes only plain-language guidance without technical jargon.
 */
data class SecurityReport(
    val deviceLockEnabled: Boolean,
    val appLockEnabled: Boolean,
    val instantLock: Boolean,
    val offlineMode: Boolean,
    val completeDataLockdown: Boolean,
    val strongBiometricReady: Boolean,
    val hardwareBacked: Boolean,
    val unlockedDeviceRequired: Boolean,
    val integrityWarning: String?,
    val runtimeIntegrity: RuntimeIntegrityReport,
    val deviceSecurity: DeviceSecurityProfile,
    val stateCorruptionDetected: Boolean = false,
) {
    val fullyProtected: Boolean
        get() = deviceLockEnabled &&
            appLockEnabled &&
            hardwareBacked &&
            unlockedDeviceRequired &&
            integrityWarning == null &&
            !stateCorruptionDetected
}

object SecurityAudit {
    fun inspect(context: Context, prefs: Prefs, connectedMailCount: Int): SecurityReport {
        val profile = DeviceSecurity.inspect(context)
        val runtime = SecurityGuard.inspectRuntime(context)
        val stateCorrupted = EncryptedStateStore.anyCorruptionDetected
        val warning = runtime.primaryWarning ?: if (stateCorrupted) {
            "Encrypted app settings failed integrity verification and may have been altered."
        } else null

        return SecurityReport(
            deviceLockEnabled = profile.deviceLockEnabled,
            appLockEnabled = prefs.appLockEnabled,
            instantLock = prefs.lockTimeoutSec == 0,
            offlineMode = prefs.isNetworkBlocked || connectedMailCount == 0,
            completeDataLockdown = prefs.completeDataLockdown,
            strongBiometricReady = profile.strongBiometricAvailable,
            hardwareBacked = profile.isHardwareBacked,
            unlockedDeviceRequired = profile.unlockedDeviceRequiredSupported,
            integrityWarning = warning,
            runtimeIntegrity = runtime,
            deviceSecurity = profile,
            stateCorruptionDetected = stateCorrupted,
        )
    }
}
