package com.devanandsb.ccmanager.data

import android.content.Context
import com.devanandsb.ccmanager.security.EncryptedStateStore

class Prefs(context: Context) {
    private val sp = EncryptedStateStore.get(context, "prefs", legacyPrefsName = "duely_settings")

    /** Seconds in background before the app locks again. -1 = only when closed, 0 = immediately. */
    var lockTimeoutSec: Int
        get() = sp.getInt("lock_timeout", 300)
        set(v) = sp.edit { putInt("lock_timeout", v) }

    /** Whether fingerprint / device lock is required when opening the app. */
    var appLockEnabled: Boolean
        get() = sp.getBoolean("app_lock_enabled", true)
        set(v) = sp.edit { putBoolean("app_lock_enabled", v) }

    /** Strict offline mode: disables all email/network connections and background sync workers. */
    var offlineOnlyMode: Boolean
        get() = sp.getBoolean("offline_only_mode", false)
        set(v) = sp.edit { putBoolean("offline_only_mode", v) }

    /**
     * Complete Data Lockdown (off by default): blocks external data entering or leaving the app
     * (network sync, Play Integrity requests, OTA updates, backups, clipboard copy, autofill,
     * camera/NFC card capture, and alerts). Exception: 100% offline statement PDF import & parsing.
     */
    var completeDataLockdown: Boolean
        get() = sp.getBoolean("complete_data_lockdown", false)
        set(v) = sp.edit { putBoolean("complete_data_lockdown", v) }

    /** True when any network egress/ingress is prohibited. */
    val isNetworkBlocked: Boolean
        get() = completeDataLockdown || offlineOnlyMode

    /**
     * Allow screenshots and screen recording across app windows.
     * Off by default so sensitive card numbers and statements remain protected.
     */
    var allowScreenshots: Boolean
        get() = sp.getBoolean("allow_screenshots", false)
        set(v) = sp.edit { putBoolean("allow_screenshots", v) }

    var defaultLeads: String
        get() = sp.getString("default_leads", "5,2,0") ?: "5,2,0"
        set(v) = sp.edit { putString("default_leads", v) }

    /** Default reminder hour (0..23) chosen by the user. */
    var defaultReminderHour: Int
        get() = sp.getInt("default_reminder_hour", 9).coerceIn(0, 23)
        set(v) = sp.edit { putInt("default_reminder_hour", v.coerceIn(0, 23)) }

    /** Default reminder minute (0..59) chosen by the user. */
    var defaultReminderMinute: Int
        get() = sp.getInt("default_reminder_minute", 0).coerceIn(0, 59)
        set(v) = sp.edit { putInt("default_reminder_minute", v.coerceIn(0, 59)) }

    /** True once the user explicitly selected their own notification time. */
    var reminderTimeConfigured: Boolean
        get() = sp.getBoolean("reminder_time_configured", false)
        set(v) = sp.edit { putBoolean("reminder_time_configured", v) }

    /** When true, the global reminder time applies to all cards. */
    var sameReminderTimeForAll: Boolean
        get() = sp.getBoolean("same_reminder_time_all", false)
        set(v) = sp.edit { putBoolean("same_reminder_time_all", v) }

    /** Card IDs (as strings) that override the universal default notification time. */
    var customReminderCardIds: Set<String>
        get() = sp.getStringSet("custom_reminder_card_ids", emptySet()).toSet()
        set(v) = sp.edit { putStringSet("custom_reminder_card_ids", v.toSet()) }

    /** Parser generation the stored statements were last refreshed with (see Ledger.PARSER_VERSION). */
    var parserVersion: Int
        get() = sp.getInt("parser_version", 1)
        set(v) = sp.edit { putInt("parser_version", v) }

    /** The first-run screens were finished or skipped (or the app already had cards). */
    var onboarded: Boolean
        get() = sp.getBoolean("onboarded", false)
        set(v) = sp.edit { putBoolean("onboarded", v) }

    /** Whether [onboarded] was ever written (it wasn't on installs from before onboarding existed). */
    val onboardedKnown: Boolean get() = sp.contains("onboarded")

    var askedNotifications: Boolean
        get() = sp.getBoolean("asked_notif", false)
        set(v) = sp.edit { putBoolean("asked_notif", v) }

    /** Colour palette id (see com.devanandsb.ccmanager.ui.Palettes). */
    var palette: String
        get() = sp.getString("palette", "indigo") ?: "indigo"
        set(v) = sp.edit { putString("palette", v) }

    /** "system", "light" or "dark". */
    var themeMode: String
        get() = sp.getString("theme_mode", "system") ?: "system"
        set(v) = sp.edit { putString("theme_mode", v) }

    /** When the last backup file was saved (0 = never). */
    var lastBackupAt: Long
        get() = sp.getLong("last_backup_at", 0L)
        set(v) = sp.edit { putLong("last_backup_at", v) }

    /** Set of info item IDs permanently disabled by the user. */
    var permanentlyDisabledInfoIds: Set<String>
        get() = sp.getStringSet("disabled_info_ids", emptySet())
        set(v) = sp.edit { putStringSet("disabled_info_ids", v) }

    /**
     * Normalized signatures (`issuer|last4|variant`) of newly discovered cards from Gmail/statements
     * that the user explicitly declined to add, so they are never prompted again in future months.
     */
    var ignoredDiscoveredCards: Set<String>
        get() = sp.getStringSet("ignored_discovered_cards", emptySet()).toSet()
        set(v) = sp.edit { putStringSet("ignored_discovered_cards", v.toSet()) }
}
