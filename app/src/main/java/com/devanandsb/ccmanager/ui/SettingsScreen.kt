package com.devanandsb.ccmanager.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.room.withTransaction
import com.devanandsb.ccmanager.BuildConfig
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.catalog.CatalogSyncWorker
import com.devanandsb.ccmanager.data.MailCrypt
import com.devanandsb.ccmanager.data.MailSource
import com.devanandsb.ccmanager.data.Prefs
import com.devanandsb.ccmanager.data.ProfileCrypt
import com.devanandsb.ccmanager.domain.Billing
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.ReminderTime
import com.devanandsb.ccmanager.ingest.SyncWorker
import com.devanandsb.ccmanager.reminders.MissingStatementChecker
import com.devanandsb.ccmanager.reminders.Notifications
import com.devanandsb.ccmanager.reminders.Reminders
import com.devanandsb.ccmanager.security.Auth
import com.devanandsb.ccmanager.security.HardwareKeyManager
import com.devanandsb.ccmanager.security.SecurityAudit
import com.devanandsb.ccmanager.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
enum class SettingsTab(val icon: ImageVector, val label: String) {
    Security(Icons.Outlined.Shield, "Security"),
    Sync(Icons.Outlined.Notifications, "Sync"),
    Backup(Icons.Outlined.CloudUpload, "Backup"),
}

@Composable
fun SettingsScreen(
    prefs: Prefs,
    mailAccounts: List<MailSource> = emptyList(),
    mailSyncRunning: Boolean = false,
    onSyncMail: () -> Unit = {},
    onMail: () -> Unit,
    onPasswords: () -> Unit = {},
    onBillReminders: () -> Unit = {},
    onStatementParser: () -> Unit = {},
    onBack: () -> Unit,
    onArchived: () -> Unit = {},
    archivedCount: Int = 0,
    onLockdownChanged: (Boolean) -> Unit = {},
    onAllowScreenshotsChanged: (Boolean) -> Unit = {},
    onDataWiped: () -> Unit = {},
) {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val activity = context as? FragmentActivity
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf(SettingsTab.Security) }
    var fingerprintLock by remember { mutableStateOf(prefs.appLockEnabled) }
    var timeout by remember { mutableIntStateOf(prefs.lockTimeoutSec) }
    var allowScreenshots by remember { mutableStateOf(prefs.allowScreenshots) }
    var offlineOnly by remember { mutableStateOf(prefs.offlineOnlyMode) }
    var completeLockdown by remember { mutableStateOf(prefs.completeDataLockdown) }
    var leads by remember { mutableStateOf(prefs.defaultLeads) }
    var reminderHour by remember { mutableIntStateOf(prefs.defaultReminderHour) }
    var reminderMinute by remember { mutableIntStateOf(prefs.defaultReminderMinute) }
    var reminderConfigured by remember { mutableStateOf(prefs.reminderTimeConfigured) }
    var lastBackup by remember { mutableLongStateOf(prefs.lastBackupAt) }
    var confirmWipe by remember { mutableStateOf(false) }
    var wiping by remember { mutableStateOf(false) }
    var showLockdownDialog by remember { mutableStateOf(false) }
    var showReminderTimeDialog by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        tick++
        fingerprintLock = prefs.appLockEnabled
        allowScreenshots = prefs.allowScreenshots
        offlineOnly = prefs.offlineOnlyMode
        completeLockdown = prefs.completeDataLockdown
    }
    val deviceSecure = remember(tick, inspection) { inspection || Auth.deviceSecure(context) }

    val exportBackup = rememberExportBackup { lastBackup = prefs.lastBackupAt }
    val restoreBackup = rememberRestoreBackup { lastBackup = prefs.lastBackupAt }

    val replaySplash = LocalReplaySplash.current
    val personalizeOwner = LocalPersonalizeOwner.current
    val ownerName = LocalOwnerName.current
    val ownerInitials = remember(ownerName) {
        val parts = ownerName.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        when {
            parts.size >= 2 -> "${parts.first().first().uppercaseChar()}${parts.last().first().uppercaseChar()}"
            parts.size == 1 -> parts.first().take(2).uppercase()
            else -> "CC"
        }
    }
    val connectedAccounts = remember(mailAccounts) {
        mailAccounts.filter { it.user.isNotBlank() }
    }

    if (showReminderTimeDialog) {
        ReminderTimeDialog(
            initialHour = reminderHour,
            initialMinute = reminderMinute,
            initialSelected = reminderConfigured,
            onDismiss = { showReminderTimeDialog = false },
            onSave = { h, m ->
                reminderHour = h
                reminderMinute = m
                reminderConfigured = true
                prefs.defaultReminderHour = h
                prefs.defaultReminderMinute = m
                prefs.reminderTimeConfigured = true
                if (!inspection) {
                    val customIds = prefs.customReminderCardIds.mapNotNull { it.toLongOrNull() }.toSet()
                    scope.launch(Dispatchers.IO) {
                        CardsApp.from(context).repo.applyReminderTimeToDefaults(h, m, customIds)
                    }
                }
                showReminderTimeDialog = false
            },
            onResetAll = { h, m ->
                reminderHour = h
                reminderMinute = m
                reminderConfigured = true
                prefs.defaultReminderHour = h
                prefs.defaultReminderMinute = m
                prefs.reminderTimeConfigured = true
                prefs.customReminderCardIds = emptySet()
                if (!inspection) {
                    scope.launch(Dispatchers.IO) {
                        CardsApp.from(context).repo.applyReminderTimeToAll(h, m)
                    }
                }
                Toast.makeText(
                    context,
                    "Applied ${ReminderTime.format(h, m)} to all cards",
                    Toast.LENGTH_SHORT,
                ).show()
                showReminderTimeDialog = false
            },
        )
    }

    if (confirmWipe) {
        ConfirmDialog(
            title = "Delete all data on phone?",
            body = "This removes all saved cards, card numbers, statements, transactions, saved PDF passwords, and Gmail settings from this phone. This can't be undone.",
            confirmLabel = if (wiping) "Deleting…" else "Delete everything",
            destructive = true,
            onDismiss = { if (!wiping) confirmWipe = false },
            onConfirm = {
                if (wiping || inspection) return@ConfirmDialog
                scope.launch {
                    wiping = true
                    val verified = if (deviceSecure && activity != null) {
                        Auth.unlockVault(
                            activity,
                            "Delete all data on phone",
                            "Confirm screen lock to delete everything",
                        ) { true } ?: false
                    } else {
                        true
                    }
                    if (!verified) {
                        wiping = false
                        confirmWipe = false
                        Toast.makeText(context, "Delete cancelled", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val app = CardsApp.from(context)
                    SyncWorker.disable(context)
                    val cardIds = withContext(Dispatchers.IO) { app.db.backup().cards().map { it.id } }
                    cardIds.forEach { Reminders.cancel(context, it) }
                    withContext(Dispatchers.IO) {
                        app.db.withTransaction {
                            val b = app.db.backup()
                            b.clearSenderCards()
                            b.clearPendingPdfs()
                            b.clearImportLog()
                            b.clearTxns()
                            b.clearStatements()
                            b.clearPayments()
                            b.clearSecrets()
                            b.clearCards()
                            b.clearRules()
                            b.clearCategories()
                            b.clearMailSource()
                            app.db.dao().clearHolderNames()
                        }
                        try { app.db.openHelper.writableDatabase.execSQL("VACUUM") } catch (_: Exception) {}
                        Vault.destroyAllKeys()
                        HardwareKeyManager.deleteKey()
                        MailCrypt.destroyKey()
                        ProfileCrypt.destroyKeys()
                    }
                    clearAllUiState(context)
                    Reminders.clearHistory(context)
                    MissingStatementChecker.clearHistory(context)
                    prefs.lastBackupAt = 0L
                    prefs.offlineOnlyMode = false
                    prefs.completeDataLockdown = false
                    prefs.allowScreenshots = false
                    lastBackup = 0L
                    offlineOnly = false
                    completeLockdown = false
                    allowScreenshots = false
                    onAllowScreenshotsChanged(false)
                    wiping = false
                    confirmWipe = false
                    Toast.makeText(context, "All data deleted on this phone", Toast.LENGTH_LONG).show()
                    onDataWiped()
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VaultTopAppBar(
                title = "Settings",
                onBack = onBack,
            )
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Gutter)
                .padding(top = 14.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. Vault Identity Card
            VaultCardContainer(
                onClick = { personalizeOwner?.invoke() },
                contentPadding = PaddingValues(16.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            ownerInitials,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            ownerName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Stored only on your phone · Tap to edit",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = "Edit name",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // 2. Common App Theme Slider
            Panel { AppearanceSection(prefs) }

            // 3. Smooth Sliding Subcategory Navigation Slider (Security, Sync, Backup)
            SegmentedPillBar(
                items = SettingsTab.entries,
                selected = activeTab,
                label = { it.label },
                icon = { it.icon },
                onSelect = { activeTab = it },
                modifier = Modifier.fillMaxWidth(),
            )

            when (activeTab) {
                SettingsTab.Security -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("VAULT PROTECTION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (deviceSecure) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Good.copy(alpha = 0.2f))
                                        .padding(horizontal = 10.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Filled.VerifiedUser, null, tint = Good, modifier = Modifier.size(12.dp))
                                    Text("Device verified", style = MaterialTheme.typography.labelSmall, color = Good)
                                }
                            }
                        }
                        Panel(padded = false) {
                            val toggleFingerprint: (Boolean) -> Unit = { checked ->
                                if (checked) {
                                    fingerprintLock = true
                                    prefs.appLockEnabled = true
                                } else if (activity != null) {
                                    scope.launch {
                                        val ok = Auth.authenticate(
                                            activity,
                                            "Turn off fingerprint lock",
                                            "Confirm your screen lock to turn this off",
                                        )
                                        if (ok) {
                                            fingerprintLock = false
                                            prefs.appLockEnabled = false
                                        }
                                    }
                                } else {
                                    fingerprintLock = false
                                    prefs.appLockEnabled = false
                                }
                            }
                            SettingsSwitchRow(
                                icon = Icons.Outlined.Fingerprint,
                                title = "Fingerprint lock",
                                subtitle = if (deviceSecure) "Require biometric or PIN to view cards"
                                else "Set a screen lock in phone settings to enable",
                                iconTint = MaterialTheme.colorScheme.primary,
                                checked = fingerprintLock && deviceSecure,
                                enabled = deviceSecure,
                                onCheckedChange = toggleFingerprint,
                            )
                            if (fingerprintLock && deviceSecure) {
                                RowDivider(inset = true)
                                LockTimeoutRow(timeout) { timeout = it; prefs.lockTimeoutSec = it }
                            }

                            RowDivider(inset = true)
                            val toggleScreenshots: (Boolean) -> Unit = { checked ->
                                if (!checked) {
                                    allowScreenshots = false
                                    prefs.allowScreenshots = false
                                    onAllowScreenshotsChanged(false)
                                    Toast.makeText(context, "Screenshots & recording blocked", Toast.LENGTH_SHORT).show()
                                } else if (deviceSecure && activity != null) {
                                    scope.launch {
                                        val ok = Auth.authenticate(
                                            activity,
                                            "Allow screenshots & screen recording",
                                            "Confirm your screen lock to allow capturing sensitive screens",
                                        )
                                        if (ok) {
                                            allowScreenshots = true
                                            prefs.allowScreenshots = true
                                            onAllowScreenshotsChanged(true)
                                            Toast.makeText(context, "Screenshots & recording allowed", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    allowScreenshots = true
                                    prefs.allowScreenshots = true
                                    onAllowScreenshotsChanged(true)
                                }
                            }
                            SettingsSwitchRow(
                                icon = Icons.Outlined.Screenshot,
                                title = "Allow screenshots & recording",
                                subtitle = if (allowScreenshots) "Allowed · Screens can be captured or recorded"
                                else "Blocked on all screens",
                                subtitleColor = if (allowScreenshots) Amber else null,
                                iconTint = if (allowScreenshots) Amber else MaterialTheme.colorScheme.primary,
                                checked = allowScreenshots,
                                enabled = true,
                                onCheckedChange = toggleScreenshots,
                            )

                            RowDivider(inset = true)
                            val applyCompleteLockdown: (Boolean) -> Unit = { enable ->
                                completeLockdown = enable
                                prefs.completeDataLockdown = enable
                                onLockdownChanged(enable)
                                if (enable) {
                                    prefs.permanentlyDisabledInfoIds = prefs.permanentlyDisabledInfoIds - "lockdown"
                                    SyncWorker.disable(context)
                                    CatalogSyncWorker.disable(context)
                                    Notifications.cancelAll(context)
                                } else {
                                    if (!offlineOnly && connectedAccounts.isNotEmpty()) SyncWorker.enable(context)
                                }
                            }
                            val toggleCompleteLockdown: (Boolean) -> Unit = { enable ->
                                if (enable) {
                                    showLockdownDialog = true
                                } else if (!deviceSecure || activity == null) {
                                    applyCompleteLockdown(false)
                                } else {
                                    scope.launch {
                                        val ok = Auth.authenticate(
                                            activity,
                                            "Turn off Complete Data Lockdown",
                                            "Confirm your screen lock to allow backups, copy, autofill, camera/NFC & alerts",
                                        )
                                        if (ok) applyCompleteLockdown(false)
                                    }
                                }
                            }
                            if (showLockdownDialog) {
                                CompleteDataLockdownDialog(
                                    onDismiss = { showLockdownDialog = false },
                                    onConfirm = {
                                        showLockdownDialog = false
                                        applyCompleteLockdown(true)
                                    },
                                )
                            }
                            SettingsSwitchRow(
                                icon = Icons.Outlined.Shield,
                                title = "Complete Data Lockdown",
                                subtitle = if (completeLockdown) "Active · Statement import allowed · Other data blocked"
                                else "Off · Blocks backups, copy, autofill, camera/NFC & alerts",
                                titleColor = if (completeLockdown) Amber else null,
                                subtitleColor = if (completeLockdown) Amber else null,
                                iconTint = if (completeLockdown) Amber else MaterialTheme.colorScheme.primary,
                                checked = completeLockdown,
                                enabled = true,
                                onCheckedChange = toggleCompleteLockdown,
                            )

                            val securityReport = remember(tick, fingerprintLock, timeout, offlineOnly, completeLockdown, connectedAccounts.size, inspection) {
                                if (inspection) null else SecurityAudit.inspect(context, prefs, connectedAccounts.size)
                            }
                            if (securityReport != null && !securityReport.fullyProtected) {
                                RowDivider(inset = true)
                                val sec = securityReport.deviceSecurity
                                val healthColor = when {
                                    securityReport.integrityWarning != null || !securityReport.deviceLockEnabled -> Amber
                                    else -> MaterialTheme.colorScheme.primary
                                }
                                val healthTitle = when {
                                    !securityReport.deviceLockEnabled -> "Phone screen lock is off"
                                    securityReport.integrityWarning != null -> "Device integrity notice"
                                    else -> "${sec.badgeLabel} · ${sec.levelTag}"
                                }
                                val healthSub = when {
                                    !securityReport.deviceLockEnabled -> "Set a PIN, pattern, or biometric lock in phone settings"
                                    securityReport.integrityWarning != null -> securityReport.integrityWarning
                                    else -> sec.chipDetail
                                }
                                ListRow(
                                    icon = Icons.Filled.Warning,
                                    title = healthTitle,
                                    subtitle = healthSub,
                                    iconTint = healthColor,
                                    chevron = replaySplash != null,
                                    onClick = replaySplash,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "CARD & PDF TOOLS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                        )
                        Panel(padded = false) {
                            ListRow(
                                icon = Icons.Outlined.Key,
                                title = "Saved PDF passwords",
                                subtitle = "Manage details used to unlock bank PDFs",
                                iconTint = MaterialTheme.colorScheme.primary,
                                chevron = true,
                                onClick = onPasswords,
                            )
                            RowDivider(inset = true)
                            ListRow(
                                icon = Icons.Outlined.Description,
                                title = "PDF statement reader",
                                subtitle = "Parse and verify any bank PDF on your phone",
                                iconTint = MaterialTheme.colorScheme.primary,
                                chevron = true,
                                onClick = onStatementParser,
                            )
                            RowDivider(inset = true)
                            AutofillRow()
                        }
                    }
                }
                SettingsTab.Sync -> {
                    if (!BuildConfig.OFFLINE_BUILD) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "STATEMENT SYNC",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (connectedAccounts.isNotEmpty()) {
                                if (mailSyncRunning) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    TextButton(
                                        onClick = onSyncMail,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(26.dp),
                                    ) {
                                        Text("Sync now", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                        if (connectedAccounts.isEmpty()) {
                            VaultCardContainer(contentPadding = PaddingValues(18.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Mail,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            "Connect Gmail",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            "Auto-fetch monthly statements or import PDFs anytime",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Button(
                                        onClick = onMail,
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        Text("Connect", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                        Panel(padded = false) {
                            SettingsSwitchRow(
                                icon = Icons.Outlined.WifiOff,
                                title = "100% offline mode",
                                subtitle = when {
                                    completeLockdown -> "Enforced by Complete Data Lockdown"
                                    offlineOnly -> "Everything works offline except Gmail sync"
                                    else -> "Everything works offline except Gmail sync"
                                },
                                iconTint = MaterialTheme.colorScheme.primary,
                                checked = offlineOnly || completeLockdown,
                                enabled = !completeLockdown,
                                onCheckedChange = { checked ->
                                    offlineOnly = checked
                                    prefs.offlineOnlyMode = checked
                                    if (checked || completeLockdown) SyncWorker.disable(context)
                                    else if (connectedAccounts.isNotEmpty()) SyncWorker.enable(context)
                                },
                            )
                            if (connectedAccounts.isNotEmpty()) {
                                RowDivider(inset = true)
                                val isDark = LocalIsDark.current
                                val mailCircleBg = if (isDark) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                                }
                                connectedAccounts.forEachIndexed { idx, account ->
                                    if (idx > 0) RowDivider(inset = true)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = onMail)
                                            .heightIn(min = 60.dp)
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(mailCircleBg),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                Icons.Outlined.Mail,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                account.user.trim(),
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "Connected · ${formatMailSyncSubtitle(account.lastSyncAt)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Good,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        TextButton(
                                            onClick = onMail,
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                            modifier = Modifier.height(30.dp),
                                        ) {
                                            Text(
                                                "Manage",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                                RowDivider(inset = false)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = onMail)
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Outlined.AddCircleOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Add another Gmail account",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "BILL REMINDERS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                        )
                        Panel(padded = false) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "Default reminder days",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        when {
                                            !reminderConfigured -> "Set a universal notification time below"
                                            else -> "Default time: ${ReminderTime.format(reminderHour, reminderMinute)} (cards can override)"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val chosen = remember(leads) { Billing.parseLeads(leads) }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf(7, 5, 3, 2, 1, 0).forEach { day ->
                                        val selected = day in chosen
                                        VaultFilterChip(
                                            label = reminderLeadLabel(day),
                                            selected = selected,
                                            leadingIcon = if (selected) Icons.Filled.Check else null,
                                            onClick = {
                                                val next = if (selected) chosen - day else chosen + day
                                                leads = next.sortedDescending().joinToString(",")
                                                prefs.defaultLeads = leads
                                            },
                                        )
                                    }
                                }
                            }
                            RowDivider(inset = false)
                            ListRow(
                                icon = Icons.Outlined.Schedule,
                                title = "Default notification time",
                                subtitle = if (reminderConfigured) {
                                    "${ReminderTime.format(reminderHour, reminderMinute)} · Used by cards without a custom time"
                                } else {
                                    "Not set · Tap to choose a time"
                                },
                                iconTint = MaterialTheme.colorScheme.primary,
                                chevron = true,
                                onClick = { showReminderTimeDialog = true },
                            )
                            RowDivider(inset = false)
                            ListRow(
                                icon = Icons.Outlined.NotificationsActive,
                                title = "Preview bill reminder",
                                subtitle = "See how due-date notifications look",
                                iconTint = MaterialTheme.colorScheme.primary,
                                chevron = true,
                                onClick = onBillReminders,
                            )
                            RowDivider(inset = true)
                            ReminderHealthRows(tick)
                        }
                    }
                }
                SettingsTab.Backup -> {
                    Panel(padded = false) {
                        ListRow(
                            icon = Icons.Outlined.CloudUpload,
                            title = "Save encrypted backup",
                            subtitle = when {
                                completeLockdown -> "Blocked by Complete Data Lockdown · Turn off in Security"
                                lastBackup == 0L -> "Save a password-protected copy of your vault"
                                else -> "Last saved ${Dates.long(Instant.ofEpochMilli(lastBackup).atZone(ZoneId.systemDefault()).toLocalDate())}"
                            },
                            iconTint = if (completeLockdown) Amber else MaterialTheme.colorScheme.primary,
                            chevron = !completeLockdown,
                            onClick = exportBackup,
                        )
                        RowDivider(inset = true)
                        ListRow(
                            icon = Icons.Outlined.CloudDownload,
                            title = "Restore from backup",
                            subtitle = if (completeLockdown) "Blocked by Complete Data Lockdown · Turn off in Security"
                            else "Replaces everything saved on this phone",
                            iconTint = if (completeLockdown) Amber else MaterialTheme.colorScheme.primary,
                            chevron = !completeLockdown,
                            onClick = restoreBackup,
                        )
                        RowDivider(inset = true)
                        ListRow(
                            icon = Icons.Outlined.Archive,
                            title = "Archived cards",
                            subtitle = if (archivedCount == 0) "No archived cards" else "$archivedCount archived",
                            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                            chevron = true,
                            onClick = onArchived,
                        )
                        RowDivider(inset = true)
                        ListRow(
                            icon = Icons.Outlined.DeleteOutline,
                            title = "Delete all data on phone",
                            subtitle = "Permanently wipe cards, statements, and keys",
                            iconTint = MaterialTheme.colorScheme.error,
                            onClick = { confirmWipe = true },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    titleColor: Color? = null,
    subtitleColor: Color? = null,
) {
    val isDark = LocalIsDark.current
    val badgeBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .heightIn(min = 62.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = titleColor ?: MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

private fun formatMailSyncSubtitle(lastSyncAt: Long): String {
    if (lastSyncAt <= 0L) return "Inbox, Spam & Bin"
    val now = System.currentTimeMillis()
    val diffMs = (now - lastSyncAt).coerceAtLeast(0L)
    val mins = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    if (mins < 2) return "Synced just now"
    if (mins < 60) return "Synced ${mins}m ago"
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val syncDate = Instant.ofEpochMilli(lastSyncAt).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when {
        hours < 12 -> "Synced ${hours}h ago"
        syncDate == today -> "Synced today"
        else -> "Synced ${Dates.short(syncDate)}"
    }
}

internal fun openSystemSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .recoverCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
        }
        .onFailure { try { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {} }
}

@Composable
private fun ReminderHealthRows(tick: Int) {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val notif = remember(tick, inspection) { inspection || Notifications.enabled(context) }
    val exact = remember(tick, inspection) { inspection || Reminders.canExact(context) }
    if (notif && exact) {
        ListRow(
            icon = Icons.Filled.CheckCircle,
            title = "Notifications & exact alarms ready",
            subtitle = "Reminders will arrive on time",
            iconTint = Good,
        )
        return
    }
    if (!notif) {
        ListRow(
            icon = Icons.Filled.Warning,
            title = "Notifications blocked",
            subtitle = "Tap to allow notifications so reminders appear",
            iconTint = Amber,
            chevron = true,
            onClick = {
                openSystemSettings(
                    context,
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
        )
    }
    if (!exact) {
        if (!notif) RowDivider(inset = true)
        ListRow(
            icon = Icons.Filled.Warning,
            title = "Exact alarms not allowed",
            subtitle = "Tap to allow so reminders aren't delayed",
            iconTint = Amber,
            chevron = true,
            onClick = {
                if (Build.VERSION.SDK_INT >= 31) {
                    openSystemSettings(
                        context,
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri()),
                    )
                }
            },
        )
    }
}

private val LockChoices = listOf(
    -1 to "Only when app is closed",
    300 to "After 5 minutes",
    60 to "After 1 minute",
    30 to "After 30 seconds",
    15 to "After 15 seconds",
    0 to "Immediately",
)

@Composable
private fun LockTimeoutRow(timeout: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListRow(
            Icons.Outlined.Lock,
            "Lock after leaving the app",
            LockChoices.firstOrNull { it.first == timeout }?.second ?: "After $timeout seconds",
            iconTint = MaterialTheme.colorScheme.primary,
            chevron = true,
            onClick = { open = true },
        )
        DropdownMenu(open, onDismissRequest = { open = false }, offset = DpOffset(56.dp, 0.dp)) {
            LockChoices.forEach { (sec, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { onChange(sec); open = false },
                    trailingIcon = { if (sec == timeout) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) },
                )
            }
        }
    }
}

@Composable
private fun AutofillRow() {
    val context = LocalContext.current
    val inspection = LocalInspectionMode.current
    val app = if (inspection) null else CardsApp.from(context)
    val lockdown = app?.prefs?.completeDataLockdown == true
    val manager = remember(inspection) { if (inspection) null else context.getSystemService(android.view.autofill.AutofillManager::class.java) }
    var on by remember { mutableStateOf(manager?.hasEnabledAutofillServices() == true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!inspection) on = manager?.hasEnabledAutofillServices() == true }
    ListRow(
        Icons.Outlined.CreditCard,
        if (lockdown) "Fill cards at checkout (Blocked)" else if (on) "Card autofill is on" else "Fill cards at checkout",
        if (lockdown) "Blocked by Complete Data Lockdown"
        else if (on) "Only full-number cards are suggested · Every fill asks for lock"
        else "Suggest saved full-number cards at checkout (requires lock)",
        iconTint = if (lockdown) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
        chevron = !lockdown,
        onClick = {
            if (lockdown) {
                Toast.makeText(context, "Card autofill at checkout is blocked by Complete Data Lockdown.", Toast.LENGTH_LONG).show()
                return@ListRow
            }
            val intent = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, "package:${context.packageName}".toUri())
            runCatching { context.startActivity(intent) }
                .onFailure { try { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {} }
        },
    )
}

@Composable
private fun ReminderTimeDialog(
    initialHour: Int,
    initialMinute: Int,
    initialSelected: Boolean,
    onDismiss: () -> Unit,
    onSave: (hour24: Int, minute: Int) -> Unit,
    onResetAll: (hour24: Int, minute: Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var draftHour by remember { mutableIntStateOf(initialHour) }
    var draftMinute by remember { mutableIntStateOf(initialMinute) }
    var draftSelected by remember { mutableStateOf(initialSelected) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SecureDialogWindow()
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = cs.surfaceContainerLow,
            tonalElevation = 4.dp,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                cs.outlineVariant.copy(alpha = 0.45f),
            ),
            shadowElevation = 18.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VaultReminderClock(
                    hour24 = draftHour,
                    minute = draftMinute,
                    isSelected = draftSelected,
                    onTimeChange = { h, m ->
                        draftHour = h
                        draftMinute = m
                        draftSelected = true
                    },
                    title = "Default notification time",
                    subtitle = "Used by every card unless overridden in Alerts",
                )
                if (draftSelected) {
                    TextButton(
                        onClick = { onResetAll(draftHour, draftMinute) },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(
                            "Apply ${ReminderTime.format(draftHour, draftMinute)} to all cards",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onSave(draftHour, draftMinute) },
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }
}

@Composable
private fun CompleteDataLockdownDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val isDark = LocalIsDark.current
    val cs = MaterialTheme.colorScheme
    val amber = Amber
    val good = Good
    val status = VaultStatus

    val blockedItems = remember {
        listOf(
            Triple(Icons.Outlined.CloudOff, "Backups & Restore", "Encrypted backup export and restore"),
            Triple(Icons.Outlined.ContentCopy, "Clipboard Copy", "Copying card numbers, CVVs & details"),
            Triple(Icons.Outlined.CreditCard, "Card Autofill", "Filling saved cards at checkout"),
            Triple(Icons.Outlined.PhotoCamera, "Camera Scan & NFC", "Optical card scan and NFC card tap"),
            Triple(Icons.Outlined.NotificationsOff, "Reminders & Alerts", "Scheduled payment notifications"),
            Triple(Icons.Outlined.WifiOff, "External Sync & Checks", "Email sync, account picker & integrity"),
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SecureDialogWindow()
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(28.dp),
            color = cs.surfaceContainerLow,
            tonalElevation = if (isDark) 6.dp else 2.dp,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                amber.copy(alpha = if (isDark) 0.32f else 0.24f),
            ),
            shadowElevation = 18.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(amber.copy(alpha = if (isDark) 0.18f else 0.12f), Color.Transparent),
                                center = Offset(size.width * 0.5f, 0f),
                                radius = size.width * 0.85f,
                            ),
                            center = Offset(size.width * 0.5f, 0f),
                            radius = size.width * 0.85f,
                        )
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Glowing Shield Badge
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    amber.copy(alpha = if (isDark) 0.28f else 0.20f),
                                    cs.primary.copy(alpha = if (isDark) 0.22f else 0.14f),
                                ),
                            ),
                        )
                        .border(1.dp, amber.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = amber,
                        modifier = Modifier.size(30.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))

                Surface(
                    shape = CircleShape,
                    color = status.warnContainer.copy(alpha = if (isDark) 0.55f else 0.9f),
                ) {
                    Text(
                        text = "MAXIMUM VAULT ISOLATION",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = status.onWarnContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "Turn on Complete Data Lockdown?",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = "The following features will be blocked until you turn Lockdown off with your screen lock:",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(14.dp))

                // Blocked items list
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = if (isDark) cs.surfaceContainerHigh.copy(alpha = 0.72f) else cs.surface,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        cs.outlineVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 8.dp, horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        blockedItems.forEachIndexed { idx, (icon, title, desc) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(amber.copy(alpha = if (isDark) 0.16f else 0.12f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = amber,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface,
                                    )
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = "Blocked",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = amber,
                                )
                            }
                            if (idx < blockedItems.lastIndex) {
                                RowDivider(inset = false)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Allowed exception highlight card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = status.goodContainer.copy(alpha = if (isDark) 0.35f else 0.72f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        good.copy(alpha = if (isDark) 0.45f else 0.35f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(good.copy(alpha = if (isDark) 0.22f else 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Description,
                                contentDescription = null,
                                tint = good,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Exception: Importing Statements",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = status.onGoodContainer,
                            )
                            Text(
                                text = "100% offline statement PDF importing and parsing stays enabled.",
                                style = MaterialTheme.typography.labelSmall,
                                color = status.onGoodContainer.copy(alpha = 0.88f),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                    }
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier
                            .weight(1.25f)
                            .heightIn(min = 48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = amber,
                            contentColor = Color(0xFF2B1600),
                        ),
                    ) {
                        Text(
                            "Enable Lockdown",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CompleteDataLockdownDialogPreview() {
    CardsTheme {
        CompleteDataLockdownDialog(onDismiss = {}, onConfirm = {})
    }
}

@Preview(showBackground = true)
@Composable
fun SettingsScreenPreview() {
    CardsTheme {
        val context = LocalContext.current
        SettingsScreen(
            prefs = Prefs(context),
            mailAccounts = listOf(
                MailSource(id = 1, user = "user@example.com", lastSyncAt = System.currentTimeMillis() - 60_000L),
                MailSource(id = 2, user = "billing@example.com", lastSyncAt = System.currentTimeMillis() - 7_200_000L),
            ),
            onMail = {},
            onBack = {},
        )
    }
}
