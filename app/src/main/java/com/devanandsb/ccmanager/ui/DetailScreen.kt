package com.devanandsb.ccmanager.ui

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.CardDao
import com.devanandsb.ccmanager.data.CardKind
import com.devanandsb.ccmanager.data.CardSecret
import com.devanandsb.ccmanager.data.Ledger
import com.devanandsb.ccmanager.data.LedgerDao
import com.devanandsb.ccmanager.data.Payment
import com.devanandsb.ccmanager.data.Repo
import com.devanandsb.ccmanager.data.Statement
import com.devanandsb.ccmanager.data.hasDues
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.domain.Billing
import com.devanandsb.ccmanager.domain.CardWithDue
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Money
import com.devanandsb.ccmanager.domain.ReminderTime
import com.devanandsb.ccmanager.security.Auth
import com.devanandsb.ccmanager.security.SecretDraft
import com.devanandsb.ccmanager.security.SecurityGuard
import com.devanandsb.ccmanager.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

private const val REVEAL_SECONDS = 15

@Composable
fun DetailScreen(
    cw: CardWithDue?,
    payments: List<Payment>,
    repo: Repo,
    statements: List<Statement> = emptyList(),
    openUpload: Boolean = false,
    onOpenStatement: (Long) -> Unit = {},
    onImport: (() -> Unit)? = null,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()

    var secret by remember { mutableStateOf<CardSecret?>(null) }
    var revealed by remember { mutableStateOf<SecretDraft?>(null) }
    var revealLeft by remember { mutableIntStateOf(0) }
    var revealDetectAfterMs by remember { mutableLongStateOf(0L) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var payDialog by remember { mutableStateOf(false) }
    var showStatementsSheet by remember { mutableStateOf(false) }
    var balanceDialog by remember { mutableStateOf(false) }
    var confirmDeletePayment by remember { mutableStateOf<Payment?>(null) }
    var tiltPromptDir by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(true) }
    val locked = LocalLocked.current

    val cardId = cw?.card?.id
    val tiltDetector = remember(cardId) { TiltDetector() }
    var uploadDeepLinkConsumed by rememberSaveable(cardId, openUpload) { mutableStateOf(false) }
    LaunchedEffect(cardId, openUpload, locked, onImport) {
        if (cardId != null && openUpload && !uploadDeepLinkConsumed && !locked && onImport != null) {
            uploadDeepLinkConsumed = true
            onImport.invoke()
        }
    }
    LaunchedEffect(cardId) { if (cardId != null) secret = repo.secret(cardId) }
    LaunchedEffect(locked) {
        if (locked) {
            tiltPromptDir = null
            revealed = null
        }
    }
    LaunchedEffect(revealed) {
        if (revealed != null) {
            // Wait 5 seconds after revealing card details before detecting flip-back tilts.
            revealDetectAfterMs = android.os.SystemClock.elapsedRealtime() + 5_000L
            revealLeft = REVEAL_SECONDS
            while (revealLeft > 0) { delay(1.seconds); revealLeft-- }
            revealed = null
        } else {
            revealDetectAfterMs = 0L
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { resumed = false; tiltPromptDir = null; revealed = null }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { revealed = null }
    DisposableEffect(Unit) {
        onDispose {
            revealed = null
            tiltPromptDir = null
        }
    }

    if (cw == null) {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { Column(Modifier.padding(it)) {} }
        return
    }
    val c = cw.card
    val d = cw.due
    val s = secret
    val hasSecrets = s != null && (s.numberEnc != null || s.expiryEnc != null || s.cvvEnc != null)
    val stmts = remember(statements, c.id) {
        statements.filter { it.cardId == c.id }
            .sortedWith(compareByDescending<Statement> { it.statementEpochDay }.thenByDescending { it.id })
    }
    val latest = stmts.firstOrNull()
    val latestMatchesCycle = latest != null && !d.lastCyclePaid && (
        latest.dueEpochDay == d.dueDate.toEpochDay() ||
            (latest.dueEpochDay == null && latest.statementEpochDay == d.statementDate.toEpochDay())
        )
    val minDue = cw.paymentSummary?.minDuePaise?.takeIf { it > 0L }
        ?: latest?.takeIf { latestMatchesCycle }?.minDuePaise?.takeIf { it > 0L }
        ?: if (c.outstandingPaise > 0L) Billing.estimatedMinimumDuePaise(c.outstandingPaise, c.issuer) else null
    val promptOpen by rememberUpdatedState(tiltPromptDir != null)
    val modalOpen by rememberUpdatedState(unlocking || menu || confirmDelete || payDialog || balanceDialog || confirmDeletePayment != null)
    val isRevealed by rememberUpdatedState(revealed != null)
    val revealDetectAfter by rememberUpdatedState(revealDetectAfterMs)
    var exiting by remember { mutableStateOf(false) }
    DisposableEffect(c.id, hasSecrets, locked, resumed, exiting) {
        val sm = if (hasSecrets && !locked && resumed && !exiting) context.getSystemService(SensorManager::class.java) else null
        val sensor = sm?.let { it.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) }
        if (sm == null || sensor == null) {
            onDispose {}
        } else {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val x = event.values.getOrNull(0) ?: return
                    val now = android.os.SystemClock.elapsedRealtime()
                    val dir = tiltDetector.onSample(
                        x = x,
                        nowMs = now,
                        blocking = promptOpen || modalOpen,
                        revealed = isRevealed,
                        revealDetectAfterMs = revealDetectAfter,
                    )
                    if (dir != null) {
                        haptic(Haptic.Tick)
                        tiltPromptDir = dir
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            onDispose { sm.unregisterListener(listener) }
        }
    }

    suspend fun unlock(title: String): SecretDraft? {
        val sec = secret ?: return null
        unlocking = true
        val secureDevice = Auth.deviceSecure(context)
        suspend fun decryptAndUpgrade(): SecretDraft = withContext(Dispatchers.IO) {
            val decrypted = Vault.decrypt(
                cardId = c.id,
                s = sec,
                deviceSecure = secureDevice,
                allowLegacyMigration = true,
            )
            Vault.upgradeIfNeeded(c.id, sec, decrypted, secureDevice)?.let { upgraded ->
                repo.upgradeSecret(c.id, upgraded)
                secret = repo.secret(c.id)
            }
            decrypted
        }
        return try {
            SecurityGuard.assertSafeForSecretReveal(context)
            if (!secureDevice) decryptAndUpgrade()
            else if (activity != null) Auth.unlockVault(activity, title, c.nickname) { decryptAndUpgrade() }
            else decryptAndUpgrade()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = if (e is Vault.KeyLost || e is SecurityException) e.message else "Couldn't open card details. Please try again."
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            null
        } finally {
            unlocking = false
        }
    }

    fun reveal() = scope.launch { unlock("Reveal card details")?.let { revealed = it } }
    fun back() {
        exiting = true
        revealed?.let { r ->
            FlipBack.start(FlipBack.Pending(c.id, r, StoredFields(s?.numberEnc != null, s?.expiryEnc != null, s?.cvvEnc != null, s?.holderEnc != null)))
        }
        revealed = null
        onBack()
    }
    BackHandler(enabled = revealed != null) { back() }
    val archived = c.archivedAt != null

    val isDark = LocalIsDark.current
    val resolvedArt = remember(c.art, c.issuer, c.nickname) { CardArts.resolve(c) }
    val ambientColor = remember(resolvedArt, c.color) {
        Color(resolvedArt?.accent?.firstOrNull() ?: resolvedArt?.colors?.firstOrNull() ?: c.color)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(300.dp)
                .background(
                    Brush.verticalGradient(
                        0f to ambientColor.copy(alpha = if (isDark) 0.18f else 0.08f),
                        0.6f to ambientColor.copy(alpha = if (isDark) 0.06f else 0.03f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                VaultTopAppBar(
                    title = c.nickname,
                    subtitle = "${c.network} · •• ${c.last4}",
                    onBack = ::back,
                    actions = {
                        VaultIconButton(
                            icon = Icons.Outlined.Edit,
                            contentDescription = "Edit card",
                            onClick = onEdit,
                        )
                        Box {
                            VaultIconButton(
                                icon = Icons.Filled.MoreVert,
                                contentDescription = "More",
                                onClick = { menu = true },
                            )
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (archived) "Restore card" else "Archive card") },
                                    leadingIcon = { Icon(if (archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, null) },
                                    onClick = {
                                        menu = false
                                        scope.launch {
                                            repo.setArchived(c.id, !archived)
                                            Toast.makeText(context, if (archived) "${c.nickname} restored" else "${c.nickname} archived", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                                if (c.isCredit) DropdownMenuItem(
                                    text = { Text("Update balance") },
                                    leadingIcon = { Icon(Icons.Outlined.CurrencyRupee, null) },
                                    onClick = { menu = false; balanceDialog = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete card", color = Danger) },
                                    leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Danger) },
                                    onClick = { menu = false; confirmDelete = true },
                                )
                            }
                        }
                    },
                )
            },
        ) { pad ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Gutter)
                    .padding(top = 16.dp, bottom = 44.dp),
            ) {
                if (archived) {
                    VaultCardContainer(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Archive, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "Archived card",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { scope.launch { repo.setArchived(c.id, false) } }) { Text("Restore") }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                // 1. Physical Card Hero (Interactive 3D FlipCard) + inline Reveal/Action Dock
                val progressState = animateFloatAsState(
                    if (revealed == null) 0f else revealLeft / REVEAL_SECONDS.toFloat(), tween(1000), label = "reveal",
                )
                FlipCard(
                    cw, revealed,
                    StoredFields(s?.numberEnc != null, s?.expiryEnc != null, s?.cvvEnc != null, s?.holderEnc != null),
                    progressProvider = { progressState.value },
                    onCopy = { label, value -> copySensitiveText(context, label, value) },
                    modifier = Modifier.sharedCard(c.id),
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (!hasSecrets) "Only last 4 digits stored"
                        else if (revealed == null) "Tilt slightly or tap Reveal to view CVV"
                        else "Auto-hides in ${revealLeft}s · slant steeply to hide",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (hasSecrets) {
                        Spacer(Modifier.width(8.dp))
                        VaultFilterChip(
                            label = if (revealed == null) "Reveal CC" else "Hide (${revealLeft}s)",
                            selected = revealed != null,
                            leadingIcon = if (revealed == null) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                            onClick = { if (revealed == null) reveal() else revealed = null },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))

                // Quick Bento Action Dock
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ActionDockTile(
                        icon = if (revealed == null) Icons.Outlined.Fingerprint else Icons.Outlined.VisibilityOff,
                        label = if (revealed == null) "Reveal" else "Hide ${revealLeft}s",
                        sub = if (!hasSecrets) "Not saved" else if (revealed == null) "Number & CVV" else "Tap to hide",
                        enabled = hasSecrets,
                        active = revealed != null,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    ) { if (revealed == null) reveal() else revealed = null }

                    if (c.isCredit) {
                        if (!archived && onImport != null) ActionDockTile(
                            icon = Icons.Outlined.UploadFile,
                            label = "Import",
                            sub = "Upload PDF",
                            enabled = true,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) { onImport() }

                        ActionDockTile(
                            icon = Icons.AutoMirrored.Outlined.ReceiptLong,
                            label = "Statements",
                            sub = if (stmts.isEmpty()) "None yet" else "${stmts.size} saved",
                            enabled = true,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) { showStatementsSheet = true }
                    }
                }
                Spacer(Modifier.height(14.dp))

                if (!hasSecrets) {
                    VaultCardContainer {
                        Text(
                            "Only the last four digits are saved. Add the full number, expiry and CVV (stored safely on this phone) to reveal and copy them from the card.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        VaultTonalButton(text = "Add card number", onClick = onEdit)
                    }
                    Spacer(Modifier.height(14.dp))
                }

                // 2. Due & Limit Bento Grid (Credit cards)
                if (c.isCredit) {
                    DueAndLimitBentoGrid(
                        cw = cw,
                        minDue = minDue,
                        archived = archived,
                        onPay = { payDialog = true },
                        onEdit = onEdit,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                // 3. Compact Card Specs & Reminder Strip
                val leads = remember(c.reminderLeads) { Billing.parseLeads(c.reminderLeads) }
                VaultCardContainer(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (c.isCredit) "Billing cycle" else "Card type",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (c.isCredit) {
                                    if (c.hasDues) "${ordinal(c.statementDay)} · +${c.dueOffsetDays}d" else "Not set"
                                } else CardKind.label(c.kind),
                                style = MaterialTheme.typography.titleSmall.tabular,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (c.isCredit) "Synced" else "Network",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (c.isCredit) "${stmts.size} ${if (stmts.size == 1) "statement" else "statements"}" else c.network,
                                style = MaterialTheme.typography.titleSmall.tabular,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(
                            Modifier
                                .weight(0.9f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onEdit),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                "Reminders",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val remOn = c.isCredit && c.billingSet && leads.isNotEmpty()
                            val remTime = ReminderTime.format(c.reminderHour, c.reminderMinute)
                            Text(
                                if (!c.isCredit) "N/A" else if (remOn) "On (${leads.size}) · $remTime" else "Off",
                                style = MaterialTheme.typography.titleSmall.tabular,
                                color = if (remOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 4. Statements List (Email & Manual — all uploaded, billing date title)
                if (c.isCredit && stmts.isNotEmpty()) {
                    SectionHeader("Statements", trailing = "Tap to inspect spend")
                    Panel(padded = false) {
                        stmts.forEachIndexed { i, st ->
                            if (i > 0) RowDivider(inset = false)
                            val ok = st.status == Ledger.STATUS_OK || (st.openingPaise == null && st.totalDuePaise != null && st.dueEpochDay != null)
                            val fromEmail = st.sourceMsgId.isNotBlank()
                            val stmtDate = LocalDate.ofEpochDay(st.statementEpochDay)
                            val billingTitle = Dates.long(stmtDate)
                            val stDuePaise = Repo.effectiveStatementDuePaise(st, c.limitPaise) ?: 0L
                            val paidForStmtPaise = st.dueEpochDay?.let { dueDay ->
                                payments.filter { it.cardId == c.id && abs(it.dueEpochDay - dueDay) <= 10L }.sumOf { it.amountPaise }
                            } ?: if (d.lastCyclePaid && i == 0) stDuePaise else 0L
                            val stmtPaySummary = Billing.evaluatePayment(
                                totalBillPaise = stDuePaise,
                                paidPaise = paidForStmtPaise,
                                statementMinDuePaise = st.minDuePaise,
                                issuer = c.issuer,
                            )
                            val paidForStmt = stmtPaySummary.isPaid || (d.lastCyclePaid && i == 0 && stDuePaise <= 0L)

                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenStatement(st.id) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        billingTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            if (fromEmail) Icons.Outlined.MailOutline else Icons.Outlined.UploadFile,
                                            null,
                                            tint = if (!ok) Amber else if (fromEmail) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            when {
                                                !ok -> "Needs review"
                                                fromEmail -> "Fetched from email"
                                                else -> "Manually uploaded"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (!ok) Amber else if (fromEmail) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        st.totalDuePaise?.let { Money.inr(it, true) } ?: "—",
                                        style = MaterialTheme.typography.titleSmall.tabular,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        when {
                                            paidForStmt -> "Paid"
                                            stmtPaySummary.isMinimumDuePaid -> "Minimum Due paid"
                                            stmtPaySummary.isPartiallyPaid -> "Part paid"
                                            st.dueEpochDay != null -> "Due ${Dates.short(LocalDate.ofEpochDay(st.dueEpochDay))}"
                                            else -> Dates.short(stmtDate)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when {
                                            paidForStmt || stmtPaySummary.isMinimumDuePaid -> Good
                                            stmtPaySummary.isPartiallyPaid -> Amber
                                            i == 0 && d.overdue -> Danger
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 7. Payments History
                val mine = remember(payments, c.id) { payments.filter { it.cardId == c.id } }
                if (mine.isNotEmpty()) {
                    SectionHeader("Payments")
                    Panel(padded = false) {
                        mine.forEachIndexed { i, p ->
                            if (i > 0) RowDivider()
                            ListRow(
                                icon = Icons.Outlined.CheckCircle,
                                iconTint = Good,
                                title = if (p.amountPaise > 0) Money.inr(p.amountPaise, true) else "Paid (₹0 due)",
                                subtitle = "Paid ${Dates.short(LocalDate.ofEpochDay(p.paidOnEpochDay))} · for due ${Dates.short(LocalDate.ofEpochDay(p.dueEpochDay))}",
                                trailing = null,
                                action = {
                                    IconButton(onClick = { confirmDeletePayment = p }) {
                                        Icon(Icons.Outlined.Delete, "Delete payment", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                            )
                        }
                    }
                }

                if (c.notes.isNotBlank()) {
                    SectionHeader("Notes")
                    VaultCardContainer {
                        Text(c.notes, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete ${c.nickname}?",
            body = "The card, its stored number and CVV, statements and payment history are removed from this phone. This can't be undone.",
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; scope.launch { repo.delete(c.id); onBack() } },
        )
    }

    confirmDeletePayment?.let { p ->
        ConfirmDialog(
            title = "Delete this payment?",
            body = "The ${if (p.amountPaise > 0) Money.inr(p.amountPaise, true) + " " else ""}payment for the due on ${Dates.short(LocalDate.ofEpochDay(p.dueEpochDay))} is removed from this phone, and its reminders may come back. This can't be undone.",
            onDismiss = { confirmDeletePayment = null },
            onConfirm = { confirmDeletePayment = null; scope.launch { repo.deletePayment(p) } },
        )
    }

    if (payDialog) {
        val dueDay = d.dueDate.toEpochDay()
        val paidForDue = payments.filter { it.cardId == c.id && abs(it.dueEpochDay - dueDay) <= 10L }.sumOf { it.amountPaise }
        val stmtLeft = latest?.takeIf {
            val stDue = it.dueEpochDay ?: (it.statementEpochDay + c.dueOffsetDays.toLong())
            abs(stDue - dueDay) <= 10L
        }
            ?.let { Repo.effectiveStatementDuePaise(it, c.limitPaise) }
            ?.let { (it - paidForDue).coerceAtLeast(0L) }
        val effectiveTotal = (stmtLeft?.let { minOf(it, c.outstandingPaise) } ?: c.outstandingPaise).takeIf { it > 0L } ?: c.outstandingPaise
        val effectiveMin = Billing.effectiveMinimumDuePaise(
            totalDuePaise = (latest?.let { Repo.effectiveStatementDuePaise(it, c.limitPaise) } ?: (effectiveTotal + paidForDue)).coerceAtLeast(effectiveTotal),
            statementMinDuePaise = latest?.takeIf { latestMatchesCycle }?.minDuePaise,
            issuer = c.issuer,
        ).takeIf { it > 0L && it < effectiveTotal }
        MarkPaidSheet(
            dueLabel = if (c.billingSet) Dates.weekday(d.dueDate) else c.nickname,
            total = effectiveTotal,
            minimum = effectiveMin,
            onDismiss = { payDialog = false },
            onConfirm = { paise ->
                payDialog = false
                scope.launch {
                    if (c.billingSet) repo.markPaid(c.id, dueDay, paise)
                    else repo.setOutstanding(c.id, (c.outstandingPaise - paise).coerceAtLeast(0L))
                }
            },
        )
    }

    if (showStatementsSheet) {
        StatementsListSheet(
            cardNickname = c.nickname,
            cardIssuer = c.issuer,
            cardLimitPaise = c.limitPaise,
            statements = stmts,
            payments = payments,
            cardId = c.id,
            lastCyclePaid = d.lastCyclePaid,
            overdue = d.overdue,
            onDismiss = { showStatementsSheet = false },
            onSelect = { id ->
                showStatementsSheet = false
                onOpenStatement(id)
            },
            onImport = if (!archived && onImport != null) {
                {
                    showStatementsSheet = false
                    onImport()
                }
            } else null,
        )
    }

    if (balanceDialog) {
        AmountSheet(
            title = "Outstanding balance",
            note = "What the card owes right now. Statements update this automatically.",
            initialPaise = c.outstandingPaise,
            onDismiss = { balanceDialog = false },
            onConfirm = { paise ->
                balanceDialog = false
                scope.launch { repo.setOutstanding(c.id, paise) }
            },
        )
    }

    tiltPromptDir?.let { dir ->
        ConfirmDialog(
            title = "Do you want to flip this card?",
            body = if (revealed == null)
                "You tilted your phone $dir. Flip the card now to unlock and view your card details."
            else
                "You slanted your phone steeply $dir. Flip the card back to hide sensitive details.",
            confirmLabel = "Flip card",
            destructive = false,
            onDismiss = {
                tiltPromptDir = null
                tiltDetector.onDismissed(android.os.SystemClock.elapsedRealtime())
            },
            onConfirm = {
                tiltPromptDir = null
                if (revealed == null) reveal() else revealed = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatementsListSheet(
    cardNickname: String,
    cardIssuer: String,
    cardLimitPaise: Long,
    statements: List<Statement>,
    payments: List<Payment>,
    cardId: Long,
    lastCyclePaid: Boolean,
    overdue: Boolean,
    onDismiss: () -> Unit,
    onSelect: (Long) -> Unit,
    onImport: (() -> Unit)?,
) {
    if (LocalLocked.current) return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SecureDialogWindow()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Statements", style = MaterialTheme.typography.headlineMedium)
            Text(
                if (statements.isEmpty()) "No statements uploaded for $cardNickname yet."
                else "${statements.size} ${if (statements.size == 1) "statement" else "statements"} for $cardNickname · sorted by billing date",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (statements.isEmpty()) {
                if (onImport != null) {
                    Button(
                        onClick = onImport,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(52.dp),
                    ) {
                        Icon(Icons.Outlined.UploadFile, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Import statement PDF", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                Panel(padded = false) {
                    statements.forEachIndexed { i, st ->
                        if (i > 0) RowDivider(inset = false)
                        val ok = st.status == Ledger.STATUS_OK || (st.openingPaise == null && st.totalDuePaise != null && st.dueEpochDay != null)
                        val fromEmail = st.sourceMsgId.isNotBlank()
                        val stmtDate = LocalDate.ofEpochDay(st.statementEpochDay)
                        val billingTitle = Dates.long(stmtDate)
                        val stDuePaise = Repo.effectiveStatementDuePaise(st, cardLimitPaise) ?: 0L
                        val paidForStmtPaise = st.dueEpochDay?.let { dueDay ->
                            payments.filter { it.cardId == cardId && abs(it.dueEpochDay - dueDay) <= 10L }.sumOf { it.amountPaise }
                        } ?: if (lastCyclePaid && i == 0) stDuePaise else 0L
                        val stmtPaySummary = Billing.evaluatePayment(
                            totalBillPaise = stDuePaise,
                            paidPaise = paidForStmtPaise,
                            statementMinDuePaise = st.minDuePaise,
                            issuer = cardIssuer,
                        )
                        val paidForStmt = stmtPaySummary.isPaid || (lastCyclePaid && i == 0 && stDuePaise <= 0L)

                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(st.id) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    billingTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        if (fromEmail) Icons.Outlined.MailOutline else Icons.Outlined.UploadFile,
                                        null,
                                        tint = if (!ok) Amber else if (fromEmail) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        when {
                                            !ok -> "Needs review"
                                            fromEmail -> "Fetched from email"
                                            else -> "Manually uploaded"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (!ok) Amber else if (fromEmail) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    st.totalDuePaise?.let { Money.inr(it, true) } ?: "—",
                                    style = MaterialTheme.typography.titleSmall.tabular,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    when {
                                        paidForStmt -> "Paid"
                                        stmtPaySummary.isMinimumDuePaid -> "Minimum Due paid"
                                        stmtPaySummary.isPartiallyPaid -> "Part paid"
                                        st.dueEpochDay != null -> "Due ${Dates.short(LocalDate.ofEpochDay(st.dueEpochDay))}"
                                        else -> Dates.short(stmtDate)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        paidForStmt || stmtPaySummary.isMinimumDuePaid -> Good
                                        stmtPaySummary.isPartiallyPaid -> Amber
                                        i == 0 && overdue -> Danger
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DueAndLimitBentoGrid(
    cw: CardWithDue,
    minDue: Long?,
    archived: Boolean,
    onPay: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = cw.card
    val d = cw.due
    val paySum = cw.paymentSummary
    val paid = c.outstandingPaise <= 0L
    val minDuePaid = !paid && paySum?.isMinimumDuePaid == true
    val partPaid = !paid && paySum?.isPartiallyPaid == true
    val accent = when {
        paid || minDuePaid -> Good
        d.overdue || (c.hasDues && d.daysLeft <= 2) -> Danger
        (c.hasDues && d.daysLeft <= 5) || partPaid -> Amber
        else -> MaterialTheme.colorScheme.primary
    }

    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Left Tile: Statement Due
        val dueEyebrow = when {
            !c.hasDues && c.outstandingPaise > 0L -> if (minDuePaid) "MINIMUM DUE PAID" else "PENDING DUE"
            !c.hasDues -> "BILLING DUE"
            paid -> "PAID"
            minDuePaid -> "MINIMUM DUE PAID"
            d.overdue -> "OVERDUE"
            else -> "DUE ${Dates.short(d.dueDate).uppercase()}"
        }
        val dueValue = when {
            !c.hasDues && c.outstandingPaise <= 0L -> "No due date"
            else -> Money.inr(c.outstandingPaise, true)
        }
        val dueSub = when {
            !c.hasDues && c.outstandingPaise > 0L -> if (minDuePaid) "Minimum Due paid" else "Add due date for alerts"
            !c.hasDues -> "Set cycle or import PDF"
            paid -> "Next ${Dates.short(d.dueDate)}"
            minDuePaid -> "Min due paid · ${Dates.relative(d.daysLeft)}"
            else -> buildString {
                if (partPaid) append("Part paid · ")
                append(Dates.relative(d.daysLeft).replaceFirstChar { it.uppercase() })
                if (minDue != null && c.outstandingPaise > 0L && minDue <= c.outstandingPaise) {
                    append(" · Min ${Money.inr(minDue, true)}")
                }
            }
        }
        VaultBentoTile(
            eyebrow = dueEyebrow,
            value = dueValue,
            subtitle = dueSub,
            subtitleColor = if (c.hasDues) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            if (!archived && (c.hasDues || c.outstandingPaise > 0L)) {
                if (paid) {
                    VaultTonalButton(
                        text = "Paid",
                        icon = Icons.Outlined.CheckCircle,
                        onClick = onPay,
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().height(40.dp),
                    )
                } else {
                    Button(
                        onClick = onPay,
                        shape = CircleShape,
                        colors = if (d.overdue) {
                            ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White)
                        } else {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Mark as paid",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            } else if (!archived) {
                VaultTonalButton(
                    text = "Add due date",
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                )
            }
        }

        // Right Tile: Credit Limit & Utilization
        val hasLimit = c.limitPaise > 0L
        val freePaise = (c.limitPaise - c.outstandingPaise).coerceAtLeast(0L)
        val utilFrac = if (hasLimit) (c.outstandingPaise.toFloat() / c.limitPaise.toFloat()).coerceIn(0f, 1f) else 0f
        val utilPct = (utilFrac * 100f).toInt()
        val barColor = when {
            utilFrac >= 0.85f -> Danger
            utilFrac >= 0.60f -> Amber
            else -> MaterialTheme.colorScheme.primary
        }

        VaultBentoTile(
            eyebrow = "CREDIT LIMIT",
            value = if (hasLimit) Money.inr(c.limitPaise, true) else "Not set",
            subtitle = if (hasLimit) "${Money.inr(freePaise, true)} free" else "Tap Edit to set limit",
            onClick = if (!hasLimit) onEdit else null,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) {
            if (hasLimit) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { utilFrac },
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round,
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    )
                    Text(
                        "$utilPct% used",
                        style = MaterialTheme.typography.bodySmall.tabular,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                VaultTonalButton(
                    text = "Set limit",
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                )
            }
        }
    }
}

@Composable
private fun ActionDockTile(
    icon: ImageVector,
    label: String,
    sub: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val isDark = LocalIsDark.current
    val alpha = if (enabled) 1f else 0.42f
    val bg = when {
        active -> MaterialTheme.colorScheme.primary
        isDark -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val fg = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
    val subColor = if (active) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
    val border = if (active) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.45f else 0.48f)
    val shape = MaterialTheme.shapes.large
    Surface(
        shape = shape,
        color = bg,
        modifier = modifier
            .clip(shape)
            .border(0.75.dp, border, shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (active) Color.White.copy(alpha = 0.18f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 0.14f else 0.06f),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    null,
                    tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                color = fg,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                sub,
                style = MaterialTheme.typography.bodySmall,
                color = subColor,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun DetailScreenPreview() {
    CardsTheme {
        val context = LocalContext.current
        val cardDaoProxy = java.lang.reflect.Proxy.newProxyInstance(
            CardDao::class.java.classLoader,
            arrayOf(CardDao::class.java),
        ) { _, _, _ -> null } as CardDao
        val ledgerDaoProxy = java.lang.reflect.Proxy.newProxyInstance(
            LedgerDao::class.java.classLoader,
            arrayOf(LedgerDao::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                Flow::class.java -> flowOf(emptyList<Any>())
                List::class.java -> emptyList<Any>()
                else -> null
            }
        } as LedgerDao
        val dummyRepo = Repo(cardDaoProxy, ledgerDaoProxy, context)

        val sampleCard = Card(
            id = 1L,
            nickname = "Regalia",
            issuer = "HDFC",
            network = "Visa",
            last4 = "4321",
            limitPaise = 10000000L,
            outstandingPaise = 150000L,
            color = 0xFF1E3A8A,
        )
        val sampleCardWithDue = CardWithDue(
            card = sampleCard,
            due = Billing.dueInfo(sampleCard, emptyList()),
        )
        DetailScreen(
            cw = sampleCardWithDue,
            payments = emptyList(),
            repo = dummyRepo,
            statements = emptyList(),
            onOpenStatement = {},
            onImport = {},
            onBack = {},
            onEdit = {},
        )
    }
}
