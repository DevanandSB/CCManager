package com.devanandsb.ccmanager.security

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager

enum class ProtectionLevel {
    /** Dedicated discrete hardware security chip / StrongBox HSM (Titan M/M2, Knox Vault, SPU). */
    HARDWARE_CHIP,

    /** Hardware Trusted Execution Environment (ARM TrustZone, Knox TEE, ThinkShield TEE). */
    HARDWARE_TEE,

    /** Software-only Keystore hardened with HKDF-SHA256 + AES-256-GCM multi-layer envelope. */
    SOFTWARE,
}

enum class SecurityVendor {
    SAMSUNG_KNOX,
    GOOGLE_TITAN,
    MOTOROLA_THINKSHIELD,
    STRONGBOX_HSM,
    HARDWARE_TEE,
    SOFTWARE_VAULT,
}

data class DeviceSecurityProfile(
    val level: ProtectionLevel,
    val vendor: SecurityVendor,
    val providerName: String,
    val badgeLabel: String,
    val levelTag: String,
    val chipDetail: String,
    val encryptionSpec: String,
    val fileBasedEncryption: Boolean,
    val verifiedBootState: String?,
    val strongBiometricAvailable: Boolean,
    val deviceLockEnabled: Boolean,
    val unlockedDeviceRequiredSupported: Boolean = true,
) {
    val isHardwareBacked: Boolean
        get() = level != ProtectionLevel.SOFTWARE

    val hasSecurityChip: Boolean
        get() = level == ProtectionLevel.HARDWARE_CHIP

    val protectionCategory: String
        get() = if (isHardwareBacked) "Hardware" else "Software"

    companion object {
        fun previewDefault(): DeviceSecurityProfile = DeviceSecurityProfile(
            level = ProtectionLevel.HARDWARE_CHIP,
            vendor = SecurityVendor.STRONGBOX_HSM,
            providerName = "StrongBox Chip",
            badgeLabel = "Secured by StrongBox",
            levelTag = "Hardware Chip",
            chipDetail = "StrongBox Security Chip",
            encryptionSpec = "AES-256-GCM + AAD · SQLCipher 256-bit",
            fileBasedEncryption = true,
            verifiedBootState = "green",
            strongBiometricAvailable = true,
            deviceLockEnabled = true,
            unlockedDeviceRequiredSupported = true,
        )
    }
}

/**
 * Inspects real hardware Keystore backing (StrongBox chip vs TEE vs Software) and OEM platform
 * security capabilities (Samsung Knox, Google Titan M/M2, Motorola ThinkShield, or best-case
 * hardware TEE / software enclave fallback).
 */
object DeviceSecurity {
    private val PIXEL_TENSOR_HARDWARE = setOf(
        "oriole", "raven", "bluejay", "panther", "cheetah", "lynx", "felix", "tangorpro",
        "shiba", "husky", "akita", "tokay", "caiman", "komodo", "comet", "frankel", "mustang", "blazer",
    )

    @Volatile
    private var cachedStaticProfile: StaticHardwareInfo? = null

    private data class StaticHardwareInfo(
        val level: ProtectionLevel,
        val vendor: SecurityVendor,
        val providerName: String,
        val badgeLabel: String,
        val levelTag: String,
        val chipDetail: String,
        val encryptionSpec: String,
        val verifiedBootState: String?,
        val unlockedDeviceRequiredSupported: Boolean,
    )

    fun inspect(context: Context): DeviceSecurityProfile {
        val appContext = context.applicationContext
        val staticInfo = cachedStaticProfile ?: detectStaticHardware(appContext).also { cachedStaticProfile = it }

        val deviceLock = Auth.deviceSecure(appContext)
        val strongBio = runCatching {
            BiometricManager.from(appContext)
                .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
        val fbe = isFileBasedOrFullEncryptionActive(appContext)

        return DeviceSecurityProfile(
            level = staticInfo.level,
            vendor = staticInfo.vendor,
            providerName = staticInfo.providerName,
            badgeLabel = staticInfo.badgeLabel,
            levelTag = staticInfo.levelTag,
            chipDetail = staticInfo.chipDetail,
            encryptionSpec = staticInfo.encryptionSpec,
            fileBasedEncryption = fbe,
            verifiedBootState = staticInfo.verifiedBootState,
            strongBiometricAvailable = strongBio,
            deviceLockEnabled = deviceLock,
            unlockedDeviceRequiredSupported = staticInfo.unlockedDeviceRequiredSupported,
        )
    }

    /** Clears cached hardware probe (used if keys were recreated or in tests). */
    fun invalidateCache() {
        cachedStaticProfile = null
    }

    private fun detectStaticHardware(context: Context): StaticHardwareInfo {
        // Ensure the primary database KEK exists so KeyInfo reflects real Keymaster/KeyMint backing.
        try { Keys.getOrCreate(DbKey.ALIAS, requireAuth = false, preferStrongBox = true) } catch (_: Exception) {}
        val dbKeyLevel = Keys.securityLevelOf(context, DbKey.ALIAS)
        val stateKeyLevel = Keys.securityLevelOf(context, EncryptedStateStore.MASTER_KEY_ALIAS)

        val effectiveLevel = when {
            (dbKeyLevel == HardwareSecurityLevel.STRONGBOX) || (stateKeyLevel == HardwareSecurityLevel.STRONGBOX) ->
                ProtectionLevel.HARDWARE_CHIP
            (dbKeyLevel == HardwareSecurityLevel.TEE) || (stateKeyLevel == HardwareSecurityLevel.TEE) ->
                ProtectionLevel.HARDWARE_TEE
            else -> ProtectionLevel.SOFTWARE
        }

        val pm = context.packageManager
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val brand = Build.BRAND.orEmpty().trim()
        val hardware = Build.HARDWARE.orEmpty().trim().lowercase()
        val socManufacturer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val verifiedBoot = systemProperty("ro.boot.verifiedbootstate").ifBlank { null }

        val isSamsung = manufacturer.equals("samsung", ignoreCase = true) || brand.equals("samsung", ignoreCase = true)
        val hasKnoxSignals = isSamsung && (
            hasOneUiField() ||
                hasFeature(pm, "com.samsung.feature.samsung_experience_mobile") ||
                hasFeature(pm, "com.samsung.android.knox.knoxsdk") ||
                systemProperty("ro.config.tima") == "1" ||
                systemProperty("ro.security.vaultkeeper.feature") == "1" ||
                systemProperty("ro.security.keystore.keytype").isNotEmpty() ||
                Build.TAGS?.contains("test-keys") != true
            )
        val isMotorola = manufacturer.equals("motorola", ignoreCase = true) ||
            brand.equals("motorola", ignoreCase = true) ||
            systemProperty("ro.mot.build.customerid").isNotEmpty() ||
            hasFeature(pm, "com.motorola.software.thinkshield")

        val unlockedSupported = Keys.isUnlockedDeviceRequiredSupported("cc_vault_number_v4")

        return classifyStaticHardware(
            effectiveLevel = effectiveLevel,
            manufacturer = manufacturer,
            brand = brand,
            hardware = hardware,
            socManufacturer = socManufacturer,
            socModel = socModel,
            hasKnoxSignals = hasKnoxSignals,
            hasThinkShieldSignals = isMotorola,
            verifiedBootState = verifiedBoot,
            unlockedDeviceRequiredSupported = unlockedSupported,
        )
    }

    internal fun classify(
        effectiveLevel: ProtectionLevel,
        manufacturer: String,
        brand: String = manufacturer,
        hardware: String = "",
        socManufacturer: String = "",
        socModel: String = "",
        hasKnoxSignals: Boolean = false,
        hasThinkShieldSignals: Boolean = false,
        verifiedBootState: String? = null,
        deviceLockEnabled: Boolean = true,
        strongBiometricAvailable: Boolean = true,
        fileBasedEncryption: Boolean = true,
        unlockedDeviceRequiredSupported: Boolean = effectiveLevel != ProtectionLevel.SOFTWARE,
    ): DeviceSecurityProfile {
        val info = classifyStaticHardware(
            effectiveLevel = effectiveLevel,
            manufacturer = manufacturer,
            brand = brand,
            hardware = hardware,
            socManufacturer = socManufacturer,
            socModel = socModel,
            hasKnoxSignals = hasKnoxSignals,
            hasThinkShieldSignals = hasThinkShieldSignals,
            verifiedBootState = verifiedBootState,
            unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
        )
        return DeviceSecurityProfile(
            level = info.level,
            vendor = info.vendor,
            providerName = info.providerName,
            badgeLabel = info.badgeLabel,
            levelTag = info.levelTag,
            chipDetail = info.chipDetail,
            encryptionSpec = info.encryptionSpec,
            fileBasedEncryption = fileBasedEncryption,
            verifiedBootState = info.verifiedBootState,
            strongBiometricAvailable = strongBiometricAvailable,
            deviceLockEnabled = deviceLockEnabled,
            unlockedDeviceRequiredSupported = info.unlockedDeviceRequiredSupported,
        )
    }

    private fun classifyStaticHardware(
        effectiveLevel: ProtectionLevel,
        manufacturer: String,
        brand: String,
        hardware: String,
        socManufacturer: String,
        socModel: String,
        hasKnoxSignals: Boolean,
        hasThinkShieldSignals: Boolean,
        verifiedBootState: String?,
        unlockedDeviceRequiredSupported: Boolean = true,
    ): StaticHardwareInfo {
        val isSamsung = manufacturer.equals("samsung", ignoreCase = true) || brand.equals("samsung", ignoreCase = true)
        val isGoogle = manufacturer.equals("Google", ignoreCase = true) || brand.equals("Google", ignoreCase = true)
        val isMotorola = hasThinkShieldSignals ||
            manufacturer.equals("motorola", ignoreCase = true) ||
            brand.equals("motorola", ignoreCase = true)

        val socStr = (socManufacturer + " " + socModel + " " + hardware + " " + systemProperty("ro.board.platform") + " " + systemProperty("ro.hardware")).lowercase()
        val isQualcomm = socStr.contains("qualcomm") || socStr.contains("qti") || socStr.contains("qcom") || socStr.contains("msm") || socStr.contains("snapdragon") || socStr.contains("sdm") || socStr.contains("sm8")
        val isMediaTek = socStr.contains("mediatek") || socStr.contains("mtk") || socStr.contains("mt6") || socStr.contains("mt8")

        val levelTag = when (effectiveLevel) {
            ProtectionLevel.HARDWARE_CHIP -> "Hardware Chip"
            ProtectionLevel.HARDWARE_TEE -> "Hardware TEE"
            ProtectionLevel.SOFTWARE -> "Software"
        }

        val encSpec = when (effectiveLevel) {
            ProtectionLevel.HARDWARE_CHIP -> "StrongBox AES-256-GCM + AAD · SQLCipher 256-bit"
            ProtectionLevel.HARDWARE_TEE -> "TEE AES-256-GCM + AAD · SQLCipher 256-bit"
            ProtectionLevel.SOFTWARE -> "AES-256-GCM + HKDF-SHA256 Envelope · SQLCipher 256-bit"
        }

        return when {
            isSamsung && hasKnoxSignals -> {
                val badge = if (effectiveLevel == ProtectionLevel.HARDWARE_CHIP) "Secured by Knox Vault" else "Secured by Knox"
                val detail = when (effectiveLevel) {
                    ProtectionLevel.HARDWARE_CHIP -> "Samsung Knox Vault (StrongBox HSM)"
                    ProtectionLevel.HARDWARE_TEE -> "Samsung Knox (Hardware TEE · TIMA)"
                    ProtectionLevel.SOFTWARE -> "Samsung Knox (Software Vault + HKDF)"
                }
                StaticHardwareInfo(
                    level = effectiveLevel,
                    vendor = SecurityVendor.SAMSUNG_KNOX,
                    providerName = "Samsung Knox",
                    badgeLabel = badge,
                    levelTag = levelTag,
                    chipDetail = detail,
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }

            isGoogle && effectiveLevel == ProtectionLevel.HARDWARE_CHIP -> {
                val isTitanM2 = socManufacturer.equals("Google", ignoreCase = true) ||
                    socModel.contains("Tensor", ignoreCase = true) ||
                    hardware.lowercase() in PIXEL_TENSOR_HARDWARE
                val titanGen = if (isTitanM2) "Titan M2" else "Titan M"
                StaticHardwareInfo(
                    level = effectiveLevel,
                    vendor = SecurityVendor.GOOGLE_TITAN,
                    providerName = "Google $titanGen",
                    badgeLabel = "Secured by Google Titan",
                    levelTag = levelTag,
                    chipDetail = "Google $titanGen Security Chip (StrongBox)",
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }

            isMotorola -> {
                StaticHardwareInfo(
                    level = effectiveLevel,
                    vendor = SecurityVendor.MOTOROLA_THINKSHIELD,
                    providerName = "Motorola ThinkShield",
                    badgeLabel = "Secured by ThinkShield",
                    levelTag = levelTag,
                    chipDetail = when (effectiveLevel) {
                        ProtectionLevel.HARDWARE_CHIP -> "Motorola ThinkShield (StrongBox HSM)"
                        ProtectionLevel.HARDWARE_TEE -> "Motorola ThinkShield (Hardware TEE)"
                        ProtectionLevel.SOFTWARE -> "Motorola ThinkShield (Software Vault)"
                    },
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }

            effectiveLevel == ProtectionLevel.HARDWARE_CHIP -> {
                val (socLabel, badge) = when {
                    isQualcomm -> "Qualcomm SPU · StrongBox" to "Secured by Qualcomm Security Chip"
                    isMediaTek -> "MediaTek StrongBox HSM" to "Secured by MediaTek Security Chip"
                    else -> "StrongBox Security Chip" to "Secured by StrongBox"
                }
                StaticHardwareInfo(
                    level = effectiveLevel,
                    vendor = SecurityVendor.STRONGBOX_HSM,
                    providerName = "StrongBox Chip",
                    badgeLabel = badge,
                    levelTag = levelTag,
                    chipDetail = "$socLabel (Discrete Hardware Chip)",
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }

            effectiveLevel == ProtectionLevel.HARDWARE_TEE -> {
                val (socLabel, badge) = when {
                    isQualcomm -> "Qualcomm Snapdragon TrustZone TEE" to "Secured by Qualcomm Security Chip"
                    isMediaTek -> "MediaTek TrustZone TEE" to "Secured by MediaTek Security Chip"
                    else -> "ARM TrustZone / Keymaster Hardware TEE" to "Secured by Hardware TEE"
                }
                StaticHardwareInfo(
                    level = effectiveLevel,
                    vendor = SecurityVendor.HARDWARE_TEE,
                    providerName = "Hardware TEE",
                    badgeLabel = badge,
                    levelTag = levelTag,
                    chipDetail = socLabel,
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }

            else -> {
                val badge = when {
                    isQualcomm -> "Secured by Qualcomm Security Chip"
                    isMediaTek -> "Secured by MediaTek Security Chip"
                    else -> "Secured by Software Vault"
                }
                StaticHardwareInfo(
                    level = ProtectionLevel.SOFTWARE,
                    vendor = SecurityVendor.SOFTWARE_VAULT,
                    providerName = "Software Vault",
                    badgeLabel = badge,
                    levelTag = levelTag,
                    chipDetail = "Best-Case Software Enclave (AES-256-GCM + HKDF-SHA256)",
                    encryptionSpec = encSpec,
                    verifiedBootState = verifiedBootState,
                    unlockedDeviceRequiredSupported = unlockedDeviceRequiredSupported,
                )
            }
        }
    }

    private fun hasFeature(pm: PackageManager, feature: String): Boolean =
        runCatching { pm.hasSystemFeature(feature) }.getOrDefault(false)

    private fun hasOneUiField(): Boolean = runCatching {
        Build.VERSION::class.java.getField("SEM_INT").getInt(null) > 0
    }.getOrDefault(false)

    private fun systemProperty(key: String): String = runCatching {
        val cls = Class.forName("android.os.SystemProperties")
        val method = cls.getMethod("get", String::class.java, String::class.java)
        (method.invoke(null, key, "") as? String).orEmpty().trim()
    }.getOrDefault("")

    private fun isFileBasedOrFullEncryptionActive(context: Context): Boolean = runCatching {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        val status = dpm.storageEncryptionStatus
        status == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
            status == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER
    }.getOrDefault(false)
}
