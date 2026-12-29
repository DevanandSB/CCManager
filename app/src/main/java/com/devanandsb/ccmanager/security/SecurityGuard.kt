package com.devanandsb.ccmanager.security

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Debug
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.Display
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import com.devanandsb.ccmanager.data.Prefs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

data class RuntimeIntegrityReport(
    val debuggerDetected: Boolean,
    val emulatorDetected: Boolean,
    val rootDetected: Boolean,
    val hookingDetected: Boolean,
    val unofficialBuild: Boolean,
    val findings: List<String>,
    val screenMirroringActive: Boolean = false,
    val adbEnabled: Boolean = false,
    val activeAccessibilityCount: Int = 0,
    val activeAccessibilityPackages: List<String> = emptyList(),
) {
    val isClean: Boolean
        get() = !debuggerDetected && !rootDetected && !hookingDetected && !unofficialBuild && !screenMirroringActive

    val primaryWarning: String?
        get() = findings.firstOrNull()
}

sealed interface IntegrityTokenResult {
    data class Token(val token: String) : IntegrityTokenResult
    data class BlockedByLockdown(val reason: String) : IntegrityTokenResult
    data class Unavailable(val message: String) : IntegrityTokenResult
}

/**
 * Runtime Device Integrity & Anti-Tamper Hardening (PCI-DSS v4.0 / RBI Controls).
 *
 * - Enforces FLAG_SECURE, Recents screenshot protection, Android 12+ overlay hiding
 *   (`setHideOverlayWindows(true)`), and tapjacking touch filtering (`filterTouchesWhenObscured`).
 * - Detects debuggers, emulators, root indicators, dynamic hooking (Frida/Xposed),
 *   active screen-mirroring/virtual displays, USB debugging (ADB), and active accessibility services.
 * - Provides bounded stream reading to prevent unbounded OOM DoS on untrusted PDFs/backups.
 * - Requests Google Play Integrity tokens before sensitive server-verified operations (while
 *   strictly respecting Complete Data Lockdown / Offline-only network blocks).
 */
object SecurityGuard {

    private val ROOT_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/su/bin/su",
        "/vendor/bin/su",
        "/system/app/Superuser.apk",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/data/adb/magisk",
        "/data/adb/ksu",
        "/data/adb/ap",
    )

    private val HOOKING_LIBS = listOf("frida", "xposed", "lsposed", "edxposed", "substrate")
    private val HOOKING_CLASSES = listOf(
        "de.robv.android.xposed.XposedBridge",
        "de.robv.android.xposed.XposedHelpers",
        "com.saurik.substrate.MS",
    )

    /** Reads at most [maxBytes] from [input]; throws [SecurityException] immediately if exceeded. */
    fun readBytesBounded(input: InputStream, maxBytes: Int, label: String = "File"): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        val buf = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        return try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) {
                    throw SecurityException("$label exceeds maximum allowed size (${maxBytes / 1_048_576} MB).")
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            buf.fill(0)
        }
    }

    /**
     * Blocks or allows screenshots, screen recording, and task-switcher previews on sensitive screens.
     * Always enforces Android 12+ anti-overlay hiding and tapjacking touch filtering.
     */
    fun enforceScreenProtection(activity: Activity, allowScreenshots: Boolean = false) {
        enforceWindowProtection(activity.window, allowScreenshots)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(allowScreenshots)
        }
    }

    /**
     * Enforces FLAG_SECURE (unless [allowScreenshots] is true), plus unconditional anti-tapjacking
     * overlay hiding (`setHideOverlayWindows(true)`) and obscured-touch rejection on [window].
     */
    fun enforceWindowProtection(window: Window?, allowScreenshots: Boolean) {
        window ?: return
        if (allowScreenshots) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        }
        // Always block non-system floating overlays (tapjacking / fake PIN overlays) on Android 12+.
        try {
            window.setHideOverlayWindows(true)
        } catch (_: SecurityException) {
            // Gracefully degrade only if a custom ROM strips HIDE_OVERLAY_WINDOWS.
        }
        // Reject touch events that pass through another app's obscured window.
        try {
            window.decorView.filterTouchesWhenObscured = true
            window.decorView.findViewById<android.view.View>(android.R.id.content)?.filterTouchesWhenObscured = true
        } catch (_: Exception) {
        }
    }

    /**
     * Detects whether the user is currently in an active cellular or VoIP phone call without
     * requesting invasive phone permissions (uses AudioManager mode, with API < 31 Telephony fallback).
     */
    fun isInActivePhoneCall(context: Context): Boolean {
        val appContext = context.applicationContext
        val am = runCatching { appContext.getSystemService(AudioManager::class.java) }.getOrNull()
        val mode = am?.mode ?: AudioManager.MODE_NORMAL
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION) {
            return true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val tm = runCatching { appContext.getSystemService(TelephonyManager::class.java) }.getOrNull()
            @Suppress("DEPRECATION")
            if (tm != null && runCatching { tm.callState == TelephonyManager.CALL_STATE_OFFHOOK }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }

    /** Detects active secondary/virtual/presentation displays (screen casting, scrcpy, remote control). */
    fun hasActiveScreenMirroring(context: Context): Boolean = runCatching {
        val dm = context.applicationContext.getSystemService(DisplayManager::class.java) ?: return false
        dm.displays.any { d ->
            d.displayId != Display.DEFAULT_DISPLAY &&
                (d.flags and Display.FLAG_PRESENTATION != 0 || d.state == Display.STATE_ON)
        }
    }.getOrDefault(false)

    /** Detects whether USB debugging (ADB) is enabled in global settings. */
    fun isAdbEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0
    }.getOrDefault(false)

    /** Lists enabled Accessibility Services (which can read on-screen card details even when this app is offline). */
    fun enabledAccessibilityPackages(context: Context): List<String> = runCatching {
        val am = context.applicationContext.getSystemService(AccessibilityManager::class.java) ?: return emptyList()
        if (!am.isEnabled) return emptyList()
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .mapNotNull { it.resolveInfo?.serviceInfo?.packageName }
            .filter { it != context.packageName }
            .distinct()
    }.getOrDefault(emptyList())

    fun inspectRuntime(context: Context): RuntimeIntegrityReport {
        val findings = mutableListOf<String>()
        val isDebuggableBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        val debugger = isDebuggerAttached()
        if (debugger) {
            findings += "A debugger is attached to this app."
        }

        val root = hasRootIndicators()
        if (root) {
            findings += "This phone appears to have elevated system access (root), which weakens app isolation."
        }

        val hooking = hasHookingIndicators()
        if (hooking) {
            findings += "Runtime instrumentation or hooking activity was detected."
        }

        val unofficial = !isDebuggableBuild && Build.TAGS?.contains("test-keys") == true
        if (unofficial) {
            findings += "This phone is running an unofficial system build."
        }

        val mirroring = hasActiveScreenMirroring(context)
        if (mirroring) {
            findings += "An external or virtual display is active (possible screen mirroring or casting)."
        }

        val adb = isAdbEnabled(context)
        if (adb && !isDebuggableBuild) {
            findings += "USB debugging (ADB) is enabled, which widens local attack surface."
        }

        val a11yPkgs = enabledAccessibilityPackages(context)
        if (a11yPkgs.isNotEmpty()) {
            findings += "${a11yPkgs.size} accessibility service${if (a11yPkgs.size == 1) " is" else "s are"} active and may be able to read on-screen text."
        }

        val emulator = isRunningOnEmulator()
        if (emulator && !isDebuggableBuild) {
            findings += "Running inside an emulated environment."
        }

        return RuntimeIntegrityReport(
            debuggerDetected = debugger,
            emulatorDetected = emulator,
            rootDetected = root,
            hookingDetected = hooking,
            unofficialBuild = unofficial,
            findings = findings,
            screenMirroringActive = mirroring,
            adbEnabled = adb,
            activeAccessibilityCount = a11yPkgs.size,
            activeAccessibilityPackages = a11yPkgs,
        )
    }

    fun isDebuggerAttached(): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        return runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("TracerPid:") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull()
                    ?.let { it > 0 } ?: false
            }
        }.getOrDefault(false)
    }

    fun hasRootIndicators(): Boolean {
        if (ROOT_PATHS.any { runCatching { File(it).exists() }.getOrDefault(false) }) return true
        if (systemProperty("ro.debuggable") == "1") return true
        if (systemProperty("ro.boot.flash.locked") == "0") return true
        if (systemProperty("ro.boot.vbmeta.device_state").equals("unlocked", ignoreCase = true)) return true
        val suspiciousMount = runCatching {
            File("/proc/self/mountinfo").useLines { lines ->
                lines.any { isSuspiciousMountInfoLine(it) }
            }
        }.getOrDefault(false)
        return suspiciousMount
    }

    internal fun isSuspiciousMountInfoLine(line: String): Boolean {
        val lower = line.lowercase()
        if ("magisk" in lower || "ksu" in lower || "apatch" in lower) return true
        val parts = lower.split(' ')
        if (parts.size >= 5) {
            val mountPoint = parts[4]
            val separatorIdx = parts.indexOf("-")
            val fsType = if (separatorIdx >= 0 && separatorIdx + 1 < parts.size) parts[separatorIdx + 1] else ""
            val onSystemOrVendor = mountPoint == "/system" ||
                mountPoint.startsWith("/system/") ||
                mountPoint == "/vendor" ||
                mountPoint.startsWith("/vendor/")
            if (onSystemOrVendor && ("overlay" in fsType || "overlay" in lower)) {
                return true
            }
        }
        return false
    }

    private fun systemProperty(key: String): String = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        (cls.getMethod("get", String::class.java, String::class.java)
            .invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")

    /**
     * Blocks sensitive card/CVV decryption and backup export when a debugger or dynamic hooking
     * framework is active on non-debuggable builds.
     */
    fun assertSafeForSecretReveal(context: Context) {
        val isDebuggableBuild = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggableBuild) return
        if (isDebuggerAttached() || hasHookingIndicators()) {
            throw SecurityException("Secret access blocked: debugger or runtime instrumentation detected.")
        }
    }

    fun hasHookingIndicators(): Boolean {
        val classFound = HOOKING_CLASSES.any { cls ->
            runCatching { Class.forName(cls) }.isSuccess
        }
        if (classFound) return true

        val stackHit = Thread.currentThread().stackTrace.any { frame ->
            val name = frame.className.lowercase()
            HOOKING_LIBS.any { it in name }
        }
        if (stackHit) return true

        return runCatching {
            File("/proc/self/maps").useLines { lines ->
                lines.any { line ->
                    val lower = line.lowercase()
                    HOOKING_LIBS.any { it in lower }
                }
            }
        }.getOrDefault(false)
    }

    fun isRunningOnEmulator(): Boolean {
        val fp = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val mfg = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        val device = Build.DEVICE.lowercase()
        val product = Build.PRODUCT.lowercase()
        val hardware = Build.HARDWARE.lowercase()
        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            mfg.contains("genymotion") ||
            (brand.startsWith("generic") && device.startsWith("generic")) ||
            product == "google_sdk" ||
            product == "sdk_gphone64_arm64" ||
            product == "sdk_gphone_x86_64" ||
            hardware.contains("goldfish") ||
            hardware.contains("ranchu")
    }

    /**
     * Requests a Google Play Integrity token before sensitive operations (card CVV/PAN reveal,
     * PIN reset, backend login). Honors Complete Data Lockdown & Offline-only mode by refusing
     * outbound network calls when lockdown is active.
     */
    suspend fun requestIntegrityToken(
        context: Context,
        nonceBase64Url: String,
        cloudProjectNumber: Long = 0L,
    ): IntegrityTokenResult {
        val appContext = context.applicationContext
        val prefs = runCatching { Prefs(appContext) }.getOrNull()
        if (prefs?.completeDataLockdown == true) {
            return IntegrityTokenResult.BlockedByLockdown("Blocked by Complete Data Lockdown")
        }
        if (prefs?.offlineOnlyMode == true) {
            return IntegrityTokenResult.BlockedByLockdown("Blocked by Offline-only mode")
        }
        if (!PlayIntegrityBackend.isAvailable) {
            return IntegrityTokenResult.BlockedByLockdown("Play Integrity is compiled out in the Offline build.")
        }
        return PlayIntegrityBackend.requestIntegrityToken(appContext, nonceBase64Url, cloudProjectNumber)
    }
}
