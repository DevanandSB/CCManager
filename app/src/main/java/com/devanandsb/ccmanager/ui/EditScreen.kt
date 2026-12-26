package com.devanandsb.ccmanager.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Contactless
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.devanandsb.ccmanager.CardsApp
import com.devanandsb.ccmanager.data.Card
import com.devanandsb.ccmanager.data.CardKind
import com.devanandsb.ccmanager.data.CardSecret
import com.devanandsb.ccmanager.data.Prefs
import com.devanandsb.ccmanager.data.Repo
import com.devanandsb.ccmanager.data.isCredit
import com.devanandsb.ccmanager.domain.Billing
import com.devanandsb.ccmanager.domain.BinLookup
import com.devanandsb.ccmanager.domain.CardNumbers
import com.devanandsb.ccmanager.domain.Dates
import com.devanandsb.ccmanager.domain.Issuers
import com.devanandsb.ccmanager.domain.Money
import com.devanandsb.ccmanager.ingest.StatementSync
import com.devanandsb.ccmanager.security.Auth
import com.devanandsb.ccmanager.security.SecretDraft
import com.devanandsb.ccmanager.security.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

private val TOP_FIELDS = setOf("number", "last4", "expiry", "cvv", "nickname")

@Composable
fun EditScreen(
    cardId: Long,
    repo: Repo,
    defaultLeads: String,
    onDone: () -> Unit,
    startWith: String? = null,
    prefill: StatementSync.CardPrefillData? = null,
    prefillVersion: Int = 0,
    importError: String? = null,
    importErrorVersion: Int = 0,
    onCardSaved: ((Long) -> Unit)? = null,
    onOpenCard: (Long) -> Unit = {},
    onImportRequest: ((Long?, String?, String?) -> Unit)? = null,
    prefs: Prefs? = null,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val resolvedPrefs = prefs ?: remember(appContext) { (appContext as? CardsApp)?.prefs }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val isNew = cardId == 0L
    val activePrefill = if (isNew) prefill else null
    val prefillIssuer = activePrefill?.issuer?.let { Issuers.canonical(it) ?: it }?.takeIf { it.isNotBlank() }
        ?: Issuers.all.last().name
    val prefillStmtDate = activePrefill?.statementEpochDay?.let(LocalDate::ofEpochDay)
    val prefillDueDate = activePrefill?.dueEpochDay?.let(LocalDate::ofEpochDay)
    val prefillOffset = activePrefill?.dueOffsetDays?.takeIf { it in 0..60 }
        ?: Issuers.byName(prefillIssuer).dueOffset
    val prefillStmtDayStr = (prefillStmtDate?.dayOfMonth ?: prefillDueDate?.minusDays(prefillOffset.toLong())?.dayOfMonth)
        ?.toString().orEmpty()
    val prefillBillingKnown = activePrefill != null && (
        prefillStmtDayStr.isNotEmpty() || prefillDueDate != null ||
            (activePrefill.limitPaise ?: 0L) > 0L || (activePrefill.totalDuePaise ?: 0L) > 0L
    )

    var loaded by rememberSaveable { mutableStateOf(isNew) }
    var original by rememberSaveable { mutableStateOf<Long?>(null) }

    var nickname by rememberEncryptedSaveable("edit_nickname", cardId) { activePrefill?.nickname.orEmpty() }
    var issuer by rememberSaveable { mutableStateOf(prefillIssuer) }
    var network by rememberSaveable {
        mutableStateOf(activePrefill?.network ?: if (prefillIssuer == "Amex") "Amex" else "Visa")
    }
    var last4 by rememberEncryptedSaveable("edit_last4", cardId) { activePrefill?.last4.orEmpty() }
    var limit by rememberEncryptedSaveable("edit_limit", cardId) { activePrefill?.limitPaise?.let(Money::toInput).orEmpty() }

    // Pending bill amount (goes into outstandingPaise)
    var pendingAmount by rememberEncryptedSaveable("edit_pending", cardId) {
        activePrefill?.totalDuePaise?.takeIf { it > 0L }?.let(Money::toInput).orEmpty()
    }
    var pendingPaymentStatus by rememberSaveable {
        mutableStateOf(
            when {
                (activePrefill?.totalDuePaise ?: 0L) > 0L -> "NOT_PAID"
                activePrefill != null -> "FULLY_PAID"
                else -> "NOT_PAID"
            }
        )
    }
    var hasPending by rememberSaveable { mutableStateOf(pendingPaymentStatus != "FULLY_PAID") }

    // Billing cycle & due date
    var knowBillingDetails by rememberSaveable { mutableStateOf(prefillBillingKnown) }
    var statementDay by rememberSaveable { mutableStateOf(prefillStmtDayStr) }
    var dueOffset by rememberSaveable { mutableStateOf(prefillOffset.toString()) }
    var billingSet by rememberSaveable {
        mutableStateOf(activePrefill != null && (prefillStmtDayStr.isNotEmpty() || prefillDueDate != null))
    }
    var loadedDue by rememberSaveable { mutableStateOf(activePrefill?.dueEpochDay) }

    var leads by rememberSaveable { mutableStateOf(defaultLeads) }
    var reminderHour by rememberSaveable { mutableIntStateOf(resolvedPrefs?.defaultReminderHour ?: 9) }
    var reminderMinute by rememberSaveable { mutableIntStateOf(resolvedPrefs?.defaultReminderMinute ?: 0) }
    var useDefaultTime by rememberSaveable { mutableStateOf(true) }
    var reminderTimeSelected by rememberSaveable { mutableStateOf(true) }
    var notes by rememberEncryptedSaveable("edit_notes", cardId) { "" }
    var art by rememberSaveable { mutableStateOf<String?>(null) }

    // Vaulted credentials (encrypted at rest)
    var number by rememberEncryptedSaveable("edit_number", cardId) { activePrefill?.cardNumber.orEmpty() }
    var manualLast4Mode by rememberSaveable {
        mutableStateOf(activePrefill?.cardNumber == null && activePrefill?.last4 != null)
    }
    var numberAutoFilledLast4 by rememberSaveable { mutableStateOf(activePrefill?.cardNumber != null) }
    var expiry by rememberEncryptedSaveable("edit_expiry", cardId) { activePrefill?.expiry.orEmpty() }
    var cvv by rememberEncryptedSaveable("edit_cvv", cardId) { activePrefill?.cvv.orEmpty() }
    var stored by rememberSaveable { mutableStateOf(listOf(false, false, false, false)) }

    var networkManual by rememberSaveable { mutableStateOf(activePrefill?.network != null) }
    var issuerManual by rememberSaveable { mutableStateOf(activePrefill != null && prefillIssuer != "Other") }
    var issuerFromCard by rememberSaveable { mutableStateOf(false) }
    var cardIssuer by remember { mutableStateOf<String?>(null) }
    var dueOffsetManual by rememberSaveable { mutableStateOf(activePrefill?.dueOffsetDays != null) }
    var pendingStatusManual by rememberSaveable { mutableStateOf(false) }

    var baselineIssuer by rememberSaveable { mutableStateOf(prefillIssuer) }
    var baselineNetwork by rememberSaveable {
        mutableStateOf(activePrefill?.network ?: if (prefillIssuer == "Amex") "Amex" else "Visa")
    }
    var baselineArt by rememberSaveable { mutableStateOf<String?>(null) }

    var currentStep by rememberSaveable { mutableIntStateOf(1) }
    var openExtras by rememberSaveable { mutableStateOf(false) }
    var showDesign by rememberSaveable { mutableStateOf(false) }
    var showBank by rememberSaveable { mutableStateOf(false) }
    var netOpen by remember { mutableStateOf(false) }
    var pickingDue by rememberSaveable { mutableStateOf(false) }

    var errors by remember { mutableStateOf(mapOf<String, String>()) }
    fun clear(key: String) { if (key in errors) errors -= key }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val canTap = nfcAvailable()
    var tapping by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val locked = LocalLocked.current

    var started by rememberSaveable { mutableStateOf(false) }
    var invalidCardError by rememberSaveable { mutableStateOf<String?>(null) }
    var autoFillNote by rememberSaveable { mutableStateOf<String?>(null) }
    var consumedPrefillVersion by rememberSaveable {
        mutableIntStateOf(
            if (activePrefill != null && !((activePrefill.limitPaise ?: 0L) > 0L && (limit.isBlank() || (Money.parse(limit) ?: 0L) == 0L))) {
                prefillVersion
            } else {
                -1
            },
        )
    }
    var consumedImportErrorVersion by rememberSaveable {
        mutableIntStateOf(if (importError != null) importErrorVersion else -1)
    }

    LaunchedEffect(importErrorVersion, importError) {
        if (importError != null && importErrorVersion != consumedImportErrorVersion) {
            consumedImportErrorVersion = importErrorVersion
            autoFillNote = null
            error = importError
        }
    }

    fun applyStatementPrefillData(p: StatementSync.CardPrefillData, forceOverwrite: Boolean) {
        error = null
        val filledParts = mutableListOf<String>()
        val keptFields = mutableListOf<String>()

        val canSetIssuer = forceOverwrite || (!issuerManual && (issuer.isBlank() || issuer == "Other"))
        p.issuer.takeIf { it.isNotBlank() && (it != "Other" || forceOverwrite) }?.let {
            val can = Issuers.canonical(it) ?: it
            if (canSetIssuer) {
                issuer = can
                cardIssuer = can
                issuerManual = can != "Other"
                if (can != "Other") filledParts += can
            } else if (can != "Other") {
                keptFields += "bank"
            }
        }
        val currentUserLast4 = StatementSync.extractLast4FromCardInput(number, last4, manualLast4Mode)
        val isLast4Set = currentUserLast4 != null
        p.cardNumber?.let {
            if (forceOverwrite || (number.isBlank() && !isLast4Set)) {
                number = it
                last4 = it.takeLast(4)
                manualLast4Mode = false
                numberAutoFilledLast4 = true
                filledParts += "•• ${it.takeLast(4)}"
            } else {
                keptFields += "card number"
            }
        } ?: p.last4?.let {
            if (forceOverwrite || (!isLast4Set && number.isBlank())) {
                if (forceOverwrite) number = ""
                last4 = it
                manualLast4Mode = true
                numberAutoFilledLast4 = false
                filledParts += "•• $it"
            } else {
                keptFields += "last 4"
            }
        }
        p.expiry?.let { if (forceOverwrite || expiry.isBlank()) expiry = it }
        p.cvv?.let { if (forceOverwrite || cvv.isBlank()) cvv = it }
        p.network?.let {
            if (forceOverwrite || !networkManual) {
                network = it
                networkManual = true
            }
        }
        p.nickname?.let {
            if (forceOverwrite || nickname.isBlank()) {
                nickname = it
            }
        }
        val effectiveOffset = p.dueOffsetDays?.takeIf { it in 0..60 }
            ?: dueOffset.toIntOrNull()?.takeIf { it in 0..60 }
            ?: Issuers.byName(issuer).dueOffset
        val derivedStmtDay = p.statementEpochDay?.let { LocalDate.ofEpochDay(it).dayOfMonth }
            ?: p.dueEpochDay?.let { LocalDate.ofEpochDay(it).minusDays(effectiveOffset.toLong()).dayOfMonth }
        derivedStmtDay?.let { day ->
            if (forceOverwrite || statementDay.isBlank()) {
                statementDay = day.toString()
                filledParts += "Bill day $day"
            } else {
                keptFields += "bill day"
            }
        }
        p.dueEpochDay?.let {
            if (forceOverwrite || loadedDue == null) {
                loadedDue = it
                filledParts += "Due ${Dates.short(LocalDate.ofEpochDay(it))}"
            } else {
                keptFields += "due date"
            }
        }
        p.dueOffsetDays?.takeIf { it in 0..60 }?.let {
            if (forceOverwrite || !dueOffsetManual) {
                dueOffset = it.toString()
                dueOffsetManual = true
            }
        }
        p.limitPaise?.takeIf { it > 0L }?.let {
            val currentLimitPaise = Money.parse(limit) ?: 0L
            if (forceOverwrite || limit.isBlank() || currentLimitPaise == 0L) {
                limit = Money.toInput(it)
                filledParts += "Limit ${Money.inr(it, false)}"
            } else {
                keptFields += "limit"
            }
        }
        p.totalDuePaise?.let {
            val userEnteredPending = pendingAmount.isNotBlank() || pendingStatusManual
            if (forceOverwrite || !userEnteredPending) {
                if (it > 0L) {
                    hasPending = true
                    pendingPaymentStatus = "NOT_PAID"
                    pendingAmount = Money.toInput(it)
                    filledParts += "Pending ${Money.inr(it, true)}"
                } else {
                    hasPending = false
                    pendingPaymentStatus = "FULLY_PAID"
                    pendingAmount = ""
                    filledParts += "No pending due"
                }
            } else {
                keptFields += "pending"
            }
        }
        if (derivedStmtDay != null || p.dueEpochDay != null || (p.limitPaise ?: 0L) > 0L || p.totalDuePaise != null || statementDay.isNotBlank() || limit.isNotBlank()) {
            knowBillingDetails = true
        }
        if (derivedStmtDay != null || p.dueEpochDay != null || statementDay.isNotBlank() || loadedDue != null) {
            billingSet = true
        }
        errors = errors - "issuer" - "last4" - "number" - "network" - "statementDay" - "dueOffset" - "limit" - "pendingAmount"
        val summary = when {
            filledParts.isNotEmpty() && keptFields.isNotEmpty() ->
                "Auto-filled: ${filledParts.joinToString(" · ")} (kept your existing entries)"
            filledParts.isNotEmpty() ->
                "Auto-filled: ${filledParts.joinToString(" · ")}"
            keptFields.isNotEmpty() ->
                "Statement matched — kept your existing entries."
            else ->
                "Statement read successfully."
        }
        autoFillNote = summary
        android.widget.Toast.makeText(context, summary, android.widget.Toast.LENGTH_LONG).show()
    }

    fun handleIncomingPrefill(
        p: StatementSync.CardPrefillData?,
        detectedIssuer: String? = p?.issuer,
        detectedLast4: String? = p?.last4 ?: p?.cardNumber,
        pendingKey: String? = null,
    ) {
        val userIssuer = issuer.trim().takeIf { it.isNotBlank() && it != "Other" }
        val userLast4 = StatementSync.extractLast4FromCardInput(number, last4, manualLast4Mode)

        val isUserIssuerSet = userIssuer != null
        val isUserLast4Set = userLast4 != null

        val pdfIssuer = (p?.issuer?.takeIf { it.isNotBlank() && it != "Other" } ?: detectedIssuer)
            ?.takeIf { it.isNotBlank() && it != "Other" }
            ?.let { Issuers.canonical(it) ?: it }
        val pdfLast4 = StatementSync.normalizeCardLast4(p?.last4)
            ?: StatementSync.normalizeCardLast4(p?.cardNumber)
            ?: StatementSync.normalizeCardLast4(detectedLast4)

        val bankMatches = if (isUserIssuerSet) {
            pdfIssuer != null && Issuers.matchesWithCobrand(
                userIssuer,
                pdfIssuer,
                listOfNotNull(p?.nickname, userIssuer, pdfIssuer).joinToString(" "),
            )
        } else {
            true
        }
        val last4Matches = if (isUserLast4Set) {
            pdfLast4 != null && pdfLast4 == userLast4
        } else {
            true
        }

        val rejected = (isUserIssuerSet && !bankMatches) || (isUserLast4Set && !last4Matches)
        if (rejected) {
            val detectedDesc = listOfNotNull(
                pdfIssuer,
                pdfLast4?.let { "•• $it" },
            ).joinToString(" ").ifBlank { "unknown card" }
            val currentDesc = listOfNotNull(
                userIssuer,
                userLast4?.let { "•• $it" },
            ).joinToString(" ").ifBlank { "this card" }
            autoFillNote = null
            error = "This statement doesn't belong to this card. Statement shows $detectedDesc, expected $currentDesc."
            if (!pendingKey.isNullOrBlank()) {
                scope.launch { StatementSync.discardPending(context, pendingKey) }
            }
        } else if (p != null) {
            applyStatementPrefillData(p, forceOverwrite = false)
        }
    }

    LaunchedEffect(prefillVersion, prefill) {
        val p = prefill ?: return@LaunchedEffect
        if (prefillVersion == consumedPrefillVersion) return@LaunchedEffect
        consumedPrefillVersion = prefillVersion
        handleIncomingPrefill(p)
    }
    LaunchedEffect(locked) {
        if (locked) {
            number = ""
            expiry = ""
            cvv = ""
            return@LaunchedEffect
        }
        if (started || startWith == null) return@LaunchedEffect
        started = true
        val lockdown = runCatching { com.devanandsb.ccmanager.CardsApp.from(appContext).prefs.completeDataLockdown }.getOrDefault(false)
        if (lockdown) {
            android.widget.Toast.makeText(
                context,
                "Camera scan and NFC tap are blocked by Complete Data Lockdown.",
                android.widget.Toast.LENGTH_LONG,
            ).show()
        } else if (startWith == "scan") {
            scanning = true
        } else if (startWith == "tap") {
            if (canTap) tapping = true
            else android.widget.Toast.makeText(context, "This phone can't read cards by tap. Scan it or type the details.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    if (tapping && !locked) TapCardSheet(
        onRead = { c ->
            tapping = false
            number = c.number
            last4 = c.number.takeLast(4)
            manualLast4Mode = false
            numberAutoFilledLast4 = true
            (c.network ?: CardNumbers.detectNetwork(c.number))?.let { if (!networkManual) network = it }
            c.expiry?.let { expiry = it }
            c.issuer?.let { cardIssuer = it }
            errors = errors - "number" - "last4" - "expiry"
        },
        onDismiss = { tapping = false },
    )

    if (scanning && !locked) ScanCardScreen(
        onResult = { s ->
            scanning = false
            s.number?.let { n ->
                number = n
                last4 = n.takeLast(4)
                manualLast4Mode = false
                numberAutoFilledLast4 = true
                CardNumbers.detectNetwork(n)?.let { if (!networkManual) network = it }
            }
            s.expiry?.let { expiry = it }
            s.issuer?.let { cardIssuer = it }
            errors = errors - "number" - "last4" - "expiry"
        },
        onDismiss = { scanning = false },
    )

    LaunchedEffect(cardId) {
        if (loaded) return@LaunchedEffect
        val cw = repo.cardWithDue(cardId) ?: return@LaunchedEffect onDone()
        val c = cw.card
        if (!c.isCredit) {
            invalidCardError = "This is a ${CardKind.label(c.kind)} card. Only Credit Cards are allowed in CC Manager."
            return@LaunchedEffect
        }
        nickname = c.nickname; issuer = c.issuer; network = c.network; last4 = c.last4
        limit = Money.toInput(c.limitPaise)
        hasPending = c.outstandingPaise > 0L
        pendingAmount = if (c.outstandingPaise > 0L) Money.toInput(c.outstandingPaise) else ""
        pendingPaymentStatus = if (c.outstandingPaise > 0L) "NOT_PAID" else "FULLY_PAID"
        statementDay = c.statementDay.toString(); dueOffset = c.dueOffsetDays.toString()
        billingSet = c.billingSet
        knowBillingDetails = c.billingSet || c.limitPaise > 0L || c.outstandingPaise > 0L
        dueOffsetManual = c.billingSet
        loadedDue = cw.due.dueDate.toEpochDay().takeIf { c.billingSet }
        leads = c.reminderLeads
        reminderHour = c.reminderHour.coerceIn(0, 23)
        reminderMinute = c.reminderMinute.coerceIn(0, 59)
        val defH = resolvedPrefs?.defaultReminderHour ?: 9
        val defM = resolvedPrefs?.defaultReminderMinute ?: 0
        val isCustom = resolvedPrefs != null && (
            cardId.toString() in resolvedPrefs.customReminderCardIds ||
                (resolvedPrefs.reminderTimeConfigured && (reminderHour != defH || reminderMinute != defM))
            )
        useDefaultTime = !isCustom
        reminderTimeSelected = true
        notes = c.notes; original = c.createdAt; art = c.art
        baselineIssuer = c.issuer
        baselineNetwork = c.network
        baselineArt = c.art
        val sec = repo.secret(cardId)
        sec?.let { stored = listOf(it.numberEnc != null, it.expiryEnc != null, it.cvvEnc != null, it.holderEnc != null) }
        val hasFullStored = sec?.let { it.numberEnc != null || it.expiryEnc != null || it.cvvEnc != null } ?: false
        manualLast4Mode = !hasFullStored
        loaded = true
    }

    fun cycleDue(): LocalDate? {
        val d = statementDay.toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        val o = dueOffset.toIntOrNull()?.takeIf { it in 0..60 } ?: return null
        return nextDue(d, o)
    }

    fun pickDue(due: LocalDate) {
        val existingDay = statementDay.toIntOrNull()?.takeIf { it in 1..31 }
        if (existingDay != null) {
            val ymPrev = YearMonth.from(due).minusMonths(1)
            val sCurr = Billing.statementDate(YearMonth.from(due), existingDay)
            val sPrev = Billing.statementDate(ymPrev, existingDay)
            val stmt = if (!sCurr.isAfter(due) && ChronoUnit.DAYS.between(sCurr, due) > 0) sCurr else sPrev
            val diff = ChronoUnit.DAYS.between(stmt, due).toInt()
            if (diff in 1..60) {
                dueOffset = diff.toString()
                dueOffsetManual = true
            } else {
                val rawDiff = ChronoUnit.DAYS.between(sCurr, due).toInt()
                if (rawDiff == 0) {
                    dueOffset = "0"
                    dueOffsetManual = true
                } else {
                    val off = dueOffset.toIntOrNull()?.takeIf { dueOffsetManual && it in 0..60 } ?: Issuers.byName(issuer).dueOffset
                    dueOffset = off.toString()
                    statementDay = due.minusDays(off.toLong()).dayOfMonth.toString()
                }
            }
        } else {
            val off = dueOffset.toIntOrNull()?.takeIf { dueOffsetManual && it in 0..60 } ?: Issuers.byName(issuer).dueOffset
            dueOffset = off.toString()
            statementDay = due.minusDays(off.toLong()).dayOfMonth.toString()
        }
        knowBillingDetails = true
        billingSet = true; loadedDue = due.toEpochDay()
        errors = errors - "statementDay" - "dueOffset"
    }

    fun changeIssuer(name: String) {
        if (issuer == name) return
        val keepDue = if (billingSet) cycleDue() else null
        issuer = name
        if (isNew && !dueOffsetManual) {
            val off = Issuers.byName(name).dueOffset
            dueOffset = off.toString()
            keepDue?.let { statementDay = it.minusDays(off.toLong()).dayOfMonth.toString() }
        }
    }

    LaunchedEffect(cardIssuer) {
        val name = cardIssuer ?: return@LaunchedEffect
        if (!issuerManual) { changeIssuer(name); issuerFromCard = true }
        cardIssuer = null
    }

    val digits = number.filter(Char::isDigit)
    LaunchedEffect(digits.take(6)) {
        if (digits.length < 6) return@LaunchedEffect
        val info = withContext(Dispatchers.IO) { BinLookup.find(appContext, digits) } ?: return@LaunchedEffect
        if (info.kind != null && info.kind != CardKind.CREDIT) {
            val label = CardKind.label(info.kind)
            invalidCardError = "This is a $label card. Only Credit Cards are allowed in CC Manager."
            return@LaunchedEffect
        }
        val resolved = info.issuer?.let { raw ->
            val canon = Issuers.canonical(raw)
            Issuers.all.firstOrNull { it.name.equals(canon, ignoreCase = true) }
                ?: Issuers.detect(raw)?.let { detected -> Issuers.all.firstOrNull { it.name == detected } }
        }
        resolved?.let { iss ->
            if (!issuerManual && !issuerFromCard) changeIssuer(iss.name)
        }
    }
    val isAmex = network.equals("Amex", ignoreCase = true) || network.equals("American Express", ignoreCase = true)
    val reqLen = if (isAmex) 15 else 16
    val numberWarning = when {
        manualLast4Mode || digits.isEmpty() -> null
        digits.length >= reqLen && !CardNumbers.luhnValid(digits) -> "Doesn't look like a valid card number"
        else -> null
    }

    var duplicate by remember { mutableStateOf<PendingSave?>(null) }
    var savedPostSpendP by remember { mutableLongStateOf(0L) }

    suspend fun commit(
        card: Card,
        draft: SecretDraft,
        manualLast4Only: Boolean,
        requireAuth: Boolean,
        clearSecrets: Boolean = false,
    ) {
        val savedId = repo.saveWithCardId(card, clearSecrets = clearSecrets) { resolvedId ->
            if (draft.isEmpty || manualLast4Only) null
            else Vault.encrypt(resolvedId, draft, requireAuth = requireAuth)
        }
        resolvedPrefs?.let { p ->
            val current = p.customReminderCardIds.toMutableSet()
            if (useDefaultTime) {
                current.remove(savedId.toString())
            } else {
                current.add(savedId.toString())
            }
            p.customReminderCardIds = current
        }
        setPostSpendPaise(appContext, savedId, savedPostSpendP)
        number = ""
        expiry = ""
        cvv = ""
        if (onCardSaved != null) onCardSaved(savedId) else onDone()
    }

    fun validateExpiry(expiryStr: String, isSaveCheck: Boolean = false): String? {
        val clean = expiryStr.filter(Char::isDigit)
        if (clean.isEmpty()) return null
        if (clean.length < 4) {
            if (clean.length >= 2) {
                val month = clean.take(2).toIntOrNull() ?: 0
                if (month !in 1..12) return "Invalid month (01-12)"
            }
            return if (isSaveCheck) "Enter full expiry (MM/YY)" else null
        }
        val month = clean.take(2).toIntOrNull() ?: 0
        val year2 = clean.drop(2).take(2).toIntOrNull() ?: 0
        if (month !in 1..12) return "Invalid month (01-12)"

        val now = java.time.YearMonth.now()
        val fullYear = 2000 + year2
        if (fullYear < now.year || (fullYear == now.year && month < now.monthValue)) {
            return "Card has expired"
        }
        if (fullYear > now.year + 30) {
            return "Invalid expiry year"
        }
        return null
    }

    fun validateCvv(cvvStr: String, netName: String, isSaveCheck: Boolean = false): String? {
        val clean = cvvStr.filter(Char::isDigit)
        if (clean.isEmpty()) return null
        val isAmexNet = netName.equals("Amex", ignoreCase = true) || netName.equals("American Express", ignoreCase = true)
        if (isAmexNet) {
            if (clean.length != 4) {
                return if (isSaveCheck || clean.length > 4) "Amex CID must be 4 digits" else null
            }
        } else {
            if (clean.length != 3) {
                return if (isSaveCheck || clean.length > 3) "CVV must be 3 digits" else null
            }
        }
        return null
    }

    fun save() {
        error = null
        val effectiveDigits = if (manualLast4Mode) "" else digits
        val effectiveExpiry = if (manualLast4Mode) "" else expiry.trim()
        val effectiveCvv = if (manualLast4Mode) "" else cvv.trim()
        val l4 = if (effectiveDigits.length >= 12) effectiveDigits.takeLast(4) else last4.trim()
        val effectiveBilling = knowBillingDetails && billingSet
        val day = statementDay.trim().toIntOrNull().let { if (effectiveBilling) it else it?.takeIf { d -> d in 1..31 } ?: 1 }
        val offset = dueOffset.trim().toIntOrNull().let { if (effectiveBilling) it else it?.takeIf { o -> o in 0..60 } ?: Issuers.byName(issuer).dueOffset }
        val limitP = if (knowBillingDetails) Money.parse(limit) else 0L
        val pendingP = if (knowBillingDetails && hasPending && pendingAmount.isNotBlank()) Money.parse(pendingAmount) else 0L

        errors = buildMap {
            if (!manualLast4Mode) {
                if (effectiveDigits.isEmpty() && (isNew || !stored[0])) {
                    put("number", "Enter card number, or switch to Last 4 only")
                } else if (effectiveDigits.isNotEmpty()) {
                    if (effectiveDigits.length != reqLen) {
                        put("number", if (isAmex) "Amex card number must be 15 digits" else "Card number must be 16 digits")
                    } else if (!CardNumbers.luhnValid(effectiveDigits)) {
                        put("number", "Check the card number" + if (stored[0]) ", or clear it to keep the stored one" else ", or clear it")
                    }
                }
                if (!Regex("\\d{4}").matches(l4)) put("number", "Enter a complete card number, or switch to Last 4 only")
                if (effectiveExpiry.isNotBlank()) {
                    validateExpiry(effectiveExpiry, isSaveCheck = true)?.let { put("expiry", it) }
                }
                if (effectiveCvv.isNotBlank()) {
                    validateCvv(effectiveCvv, network, isSaveCheck = true)?.let { put("cvv", it) }
                }
            } else {
                if (!Regex("\\d{4}").matches(l4)) put("last4", "Enter the last 4 digits")
            }
            if (day == null || day !in 1..31) put("statementDay", "Pick the bill generated day")
            if (offset == null || offset !in 0..60) put("dueOffset", "Invalid due date offset")
            if (limitP == null) put("limit", "Not a valid amount")
            if (knowBillingDetails && hasPending && pendingAmount.isNotBlank() && pendingP == null) put("pendingAmount", "Not a valid amount")
            if (Billing.parseLeads(leads).isNotEmpty() && !useDefaultTime && !reminderTimeSelected) {
                put("reminderTime", "Select your notification time")
            }
        }
        if (errors.isNotEmpty()) {
            val top = errors.keys.any { it in TOP_FIELDS }
            val bottom = errors.keys.any { it == "pendingAmount" || it == "reminderTime" }
            if ("reminderTime" in errors) currentStep = 3
            scope.launch {
                val target = when {
                    top -> 0
                    bottom -> scroll.maxValue
                    else -> scroll.maxValue / 2
                }
                scroll.animateScrollTo(target)
            }
            return
        }

        val resolvedNickname = nickname.trim().ifBlank { "$issuer Credit Card" }
        val card = Card(
            id = cardId,
            nickname = resolvedNickname,
            issuer = issuer,
            network = network,
            last4 = l4,
            limitPaise = limitP ?: 0L,
            outstandingPaise = pendingP ?: 0L,
            statementDay = day!!,
            dueOffsetDays = offset!!,
            color = Issuers.byName(issuer).color,
            reminderLeads = Billing.parseLeads(leads).joinToString(","),
            reminderHour = (if (useDefaultTime) (resolvedPrefs?.defaultReminderHour ?: 9) else reminderHour).coerceIn(0, 23),
            reminderMinute = (if (useDefaultTime) (resolvedPrefs?.defaultReminderMinute ?: 0) else reminderMinute).coerceIn(0, 59),
            notes = notes.trim(),
            createdAt = original ?: System.currentTimeMillis(),
            kind = CardKind.CREDIT,
            art = art,
            billingSet = effectiveBilling,
        )
        val draft = SecretDraft(effectiveDigits, effectiveExpiry, effectiveCvv, "")
        val shouldClearSecrets = !isNew && manualLast4Mode && stored.any { it }
        val networkKnown = !isNew || networkManual || CardNumbers.detectNetwork(effectiveDigits) != null

        val activity = context as? FragmentActivity
        val secureDevice = Auth.deviceSecure(appContext)
        val needsVaultWrite = !draft.isEmpty && !manualLast4Mode

        scope.launch {
            saving = true
            try {
                if (needsVaultWrite && secureDevice && activity != null) {
                    val check = Auth.withVault(activity, "Save card details") {
                        val found = withContext(Dispatchers.IO) {
                            val full = effectiveDigits.takeIf { it.length >= 12 }
                            if (isNew || effectiveDigits.length >= 12) {
                                findDuplicate(repo, card, full, networkKnown, secureDevice = true)
                            } else null
                        }
                        if (found == null) {
                            withContext(Dispatchers.IO) {
                                commit(card, draft, manualLast4Mode, requireAuth = true, clearSecrets = shouldClearSecrets)
                            }
                            emptyList()
                        } else {
                            listOf(found)
                        }
                    }
                    if (check == null) {
                        error = "Verify your lock screen to save card details securely."
                        scroll.animateScrollTo(0)
                    } else if (check.isNotEmpty()) {
                        duplicate = PendingSave(card, draft, manualLast4Mode, requireAuth = true, shouldClearSecrets, check.first())
                    }
                } else {
                    val dup = withContext(Dispatchers.IO) {
                        val full = effectiveDigits.takeIf { it.length >= 12 }
                        if (isNew || effectiveDigits.length >= 12) {
                            findDuplicate(repo, card, full, networkKnown, secureDevice)
                        } else null
                    }
                    if (dup != null) {
                        duplicate = PendingSave(card, draft, manualLast4Mode, requireAuth = secureDevice, shouldClearSecrets, dup)
                    } else {
                        withContext(Dispatchers.IO) {
                            commit(card, draft, manualLast4Mode, requireAuth = secureDevice, clearSecrets = shouldClearSecrets)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = if (e is Vault.KeyLost) e.message
                else "Couldn't save your card details right now. Nothing was saved."
                scroll.animateScrollTo(0)
            } finally {
                saving = false
            }
        }
    }

    fun snapshot() = listOf(
        manualLast4Mode, nickname, issuer, network, last4, limit, knowBillingDetails, hasPending, pendingAmount, pendingPaymentStatus,
        statementDay, dueOffset, billingSet, leads, reminderHour, reminderMinute, useDefaultTime, reminderTimeSelected, notes, art.orEmpty(),
    ).joinToString("\u0000")
    var baselineSealed by rememberEncryptedSaveable("edit_baseline", cardId) { "" }
    val baseline = baselineSealed.takeIf { it.isNotEmpty() }
    LaunchedEffect(loaded) { if (loaded && baselineSealed.isEmpty()) baselineSealed = snapshot() }
    val dirty = loaded && (
        (baseline != null && snapshot() != baseline) ||
            (!manualLast4Mode && (number.isNotEmpty() || expiry.isNotEmpty() || cvv.isNotEmpty()))
        )
    fun close() { if (dirty && !saving) confirmDiscard = true else onDone() }
    BackHandler(enabled = dirty && !saving) { confirmDiscard = true }
    if (confirmDiscard) {
        ConfirmDialog(
            title = "Discard changes?",
            body = if (isNew) "This card hasn't been added yet. What you've typed will be lost." else "Your edits to this card haven't been saved.",
            confirmLabel = "Discard",
            onDismiss = { confirmDiscard = false },
            onConfirm = { confirmDiscard = false; onDone() },
        )
    }

    invalidCardError?.takeIf { !locked }?.let { errorMessage ->
        AlertDialog(
            onDismissRequest = {
                invalidCardError = null
                onDone()
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                SecureDialogWindow()
                Text("Card Not Supported", style = MaterialTheme.typography.titleLarge)
            },
            text = {
                Text(errorMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        invalidCardError = null
                        onDone()
                    },
                ) {
                    Text("OK", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    if (showDesign) DesignSheet(issuer, nickname, art, onSelect = { art = it }, onDismiss = { showDesign = false })

    val shownDue = if (!billingSet || !knowBillingDetails) null else loadedDue?.let(LocalDate::ofEpochDay) ?: cycleDue()
    if (pickingDue && !locked) DueDateDialog(
        initial = shownDue,
        removable = billingSet,
        onPick = { pickingDue = false; pickDue(it) },
        onRemove = { pickingDue = false; billingSet = false; loadedDue = null },
        onDismiss = { pickingDue = false },
    )

    duplicate?.takeIf { !locked }?.let { p ->
        val d = p.match
        AlertDialog(
            onDismissRequest = { duplicate = null },
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                SecureDialogWindow()
                Text("You already have this card")
            },
            text = {
                Text("${d.nickname} (${d.issuer} ending ${d.last4}) " + if (d.archivedAt != null) "is in Archived cards." else "is already saved.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicate = null
                        val activity = context as? FragmentActivity
                        scope.launch {
                            saving = true
                            try {
                                val needsAuth = !p.draft.isEmpty && !p.manualLast4Only && p.requireAuth && activity != null
                                if (needsAuth) {
                                    val committed = Auth.withVault(activity, "Save card details") {
                                        withContext(Dispatchers.IO) {
                                            commit(p.card, p.draft, p.manualLast4Only, p.requireAuth, p.clearSecrets)
                                        }
                                        true
                                    }
                                    if (committed == null) {
                                        error = "Verify your lock screen to save card details securely."
                                        scroll.animateScrollTo(0)
                                    }
                                } else {
                                    withContext(Dispatchers.IO) {
                                        commit(p.card, p.draft, p.manualLast4Only, p.requireAuth, p.clearSecrets)
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = if (e is Vault.KeyLost) e.message else "Couldn't save the card. Please try again."
                                scroll.animateScrollTo(0)
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text("Add anyway") }
            },
            dismissButton = { TextButton(onClick = { duplicate = null; onOpenCard(d.id) }) { Text("Open existing") } },
        )
    }

    if (showBank) BankSheet(issuer, onSelect = { issuerManual = true; changeIssuer(it) }, onDismiss = { showBank = false })

    val isDark = LocalIsDark.current
    val focusManager = LocalFocusManager.current
    val matched = CardArts.match(issuer, nickname)
    val chosen = CardArts.byId(art)
    val shownArt = when (art) { null -> matched; BANK_COLOURS -> null; else -> chosen }
    val useThemeDefault = shownArt == null && art != BANK_COLOURS
    val previewColor = Issuers.byName(issuer).color
    val themePrimary = MaterialTheme.colorScheme.primary
    val ambientColor = remember(shownArt, previewColor, useThemeDefault, isDark) {
        if (useThemeDefault) {
            if (isDark) Color(0xFF9AA0AA) else Color(0xFF14161B)
        } else {
            Color(shownArt?.accent?.firstOrNull() ?: shownArt?.colors?.firstOrNull() ?: previewColor)
        }
    }
    val previewInk = when {
        useThemeDefault -> if (isDark) Color.White else Color(0xFF111318)
        shownArt != null -> if (shownArt.light) Color(0xFF15171C) else Color.White
        else -> cardInk(previewColor)
    }
    val previewL4 = if (!manualLast4Mode && digits.length >= 12) digits.takeLast(4) else last4.ifBlank { "••••" }
    val fieldColors = editFieldColors()

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(280.dp)
                .background(
                    Brush.verticalGradient(
                        0f to ambientColor.copy(alpha = if (isDark) 0.22f else 0.10f),
                        0.6f to ambientColor.copy(alpha = if (isDark) 0.07f else 0.03f),
                        1f to Color.Transparent,
                    ),
                ),
        )

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                VaultTopAppBar(
                    title = if (isNew) "Add credit card" else "Edit credit card",
                    subtitle = when (currentStep) {
                        1 -> "Step 1 of 3 · Card identity"
                        2 -> "Step 2 of 3 · Billing cycle"
                        else -> "Step 3 of 3 · Bill reminders"
                    },
                    onBack = ::close,
                    backIcon = Icons.Filled.Close,
                    backDescription = "Cancel",
                    actions = {
                        if (loaded) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                            ) {
                                Text(
                                    "$currentStep / 3",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                )
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (loaded) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                                .padding(horizontal = Gutter, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (currentStep > 1) {
                                OutlinedButton(
                                    onClick = {
                                        focusManager.clearFocus()
                                        currentStep = (currentStep - 1).coerceAtLeast(1)
                                    },
                                    shape = CircleShape,
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    Text("Back", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (currentStep < 3) {
                                        currentStep++
                                    } else {
                                        save()
                                    }
                                },
                                enabled = !saving,
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        if (currentStep == 3) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        when (currentStep) {
                                            1 -> "Next: Billing"
                                            2 -> "Next: Alerts"
                                            else -> if (isNew) "Save card" else "Save"
                                        },
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { pad ->
            if (!loaded) return@Scaffold
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .consumeWindowInsets(pad)
                    .verticalScroll(scroll)
                    .padding(horizontal = Gutter)
                    .padding(top = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                error?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                it,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                autoFillNote?.takeIf { error == null }?.let { note ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            note,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                // Card Preview + 3-Shortcut Dock
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    shadowElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LiveCardPreviewHero(
                            issuer = issuer,
                            nickname = nickname,
                            network = network,
                            digits = if (manualLast4Mode) "" else digits,
                            last4 = previewL4,
                            expiry = if (manualLast4Mode) "" else expiry,
                            cvv = if (manualLast4Mode) "" else cvv,
                            last4Only = manualLast4Mode,
                            stored = stored,
                            shownArt = shownArt,
                            previewColor = previewColor,
                            previewInk = previewInk,
                            useThemeDefault = useThemeDefault,
                            onClickDesign = { showDesign = true },
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CaptureActionTile(Icons.Outlined.PhotoCamera, "Scan", Modifier.weight(1f)) {
                                val lockdown = runCatching { com.devanandsb.ccmanager.CardsApp.from(appContext).prefs.completeDataLockdown }.getOrDefault(false)
                                if (lockdown) {
                                    android.widget.Toast.makeText(context, "Camera scan is blocked by Complete Data Lockdown.", android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    scanning = true
                                }
                            }
                            if (canTap) CaptureActionTile(Icons.Outlined.Contactless, "NFC Tap", Modifier.weight(1f)) {
                                val lockdown = runCatching { com.devanandsb.ccmanager.CardsApp.from(appContext).prefs.completeDataLockdown }.getOrDefault(false)
                                if (lockdown) {
                                    android.widget.Toast.makeText(context, "NFC tap is blocked by Complete Data Lockdown.", android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    tapping = true
                                }
                            }
                            CaptureActionTile(Icons.Outlined.Palette, "Design", Modifier.weight(1f)) {
                                showDesign = true
                            }
                        }
                    }
                }

                // 3-Step Studio Switcher (Step Tabs)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val steps = listOf(1 to "1. Card", 2 to "2. Billing", 3 to "3. Alerts")
                        steps.forEach { (stepNum, stepLabel) ->
                            val selected = currentStep == stepNum
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = { currentStep = stepNum },
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        stepLabel,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                // Step Panels: Active Step Panel Only
                when (currentStep) {
                    1 -> {
                        // Section 1: Card Details
                        VaultCardContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionEyebrow("Card identity")

                                CardEntryModeSelector(
                                    last4Only = manualLast4Mode,
                                    onSelect = { wantLast4Only ->
                                        if (wantLast4Only == manualLast4Mode) return@CardEntryModeSelector
                                        if (wantLast4Only) {
                                            if (digits.length >= 4 && last4.isBlank()) {
                                                last4 = digits.takeLast(4)
                                            }
                                            number = ""
                                            expiry = ""
                                            cvv = ""
                                            numberAutoFilledLast4 = false
                                            manualLast4Mode = true
                                            errors = errors - "number" - "expiry" - "cvv"
                                        } else {
                                            manualLast4Mode = false
                                            errors = errors - "last4"
                                        }
                                    },
                                )

                                val maxNumDigits = if (isAmex) 15 else 16
                                if (!manualLast4Mode) {
                                    val numberState = rememberTextFieldState(initialText = number)
                                    LaunchedEffect(number) {
                                        if (numberState.text.toString() != number) {
                                            numberState.setTextAndPlaceCursorAtEnd(number)
                                        }
                                    }
                                    val currentNumberText = numberState.text.toString()
                                    LaunchedEffect(currentNumberText, maxNumDigits) {
                                        val clean = currentNumberText.filter(Char::isDigit).take(maxNumDigits)
                                        if (clean != number) {
                                            if (clean.take(6) != digits.take(6)) {
                                                issuerFromCard = false
                                            }
                                            number = clean
                                            val detectedNet = CardNumbers.detectNetwork(clean)
                                            if (detectedNet != null) {
                                                if (!networkManual) network = detectedNet
                                            }
                                            if (clean.length >= 12) {
                                                last4 = clean.takeLast(4)
                                                numberAutoFilledLast4 = true
                                            } else if (clean.isEmpty()) {
                                                issuer = baselineIssuer
                                                network = baselineNetwork
                                                art = baselineArt
                                                issuerManual = isNew && baselineIssuer != "Other"
                                                networkManual = isNew && activePrefill?.network != null
                                                issuerFromCard = false
                                                last4 = if (isNew) activePrefill?.last4.orEmpty() else ""
                                                numberAutoFilledLast4 = false
                                            }
                                            clear("number"); clear("last4")
                                        }
                                    }
                                    OutlinedTextField(
                                        state = numberState,
                                        label = { Text("Card number") },
                                        placeholder = { Text(if (stored[0]) "Stored (•••• ${last4.ifBlank { "••••" }}). Type to replace." else if (isAmex) "0000 000000 00000" else "0000 0000 0000 0000") },
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                        shape = MaterialTheme.shapes.small,
                                        colors = fieldColors,
                                        textStyle = MonoMedium,
                                        isError = errors["number"] != null || numberWarning != null,
                                        supportingText = (errors["number"] ?: numberWarning)?.let { { Text(it) } },
                                        inputTransformation = remember(maxNumDigits) { digitsOnlyInputTransformation(maxNumDigits) },
                                        outputTransformation = remember(isAmex) { cardNumberOutputTransformation(isAmex) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    OutlinedTextField(
                                        value = last4,
                                        onValueChange = { v ->
                                            val clean = v.filter(Char::isDigit).take(4)
                                            last4 = clean
                                            numberAutoFilledLast4 = false
                                            clear("last4"); clear("number")
                                        },
                                        label = { Text("Last 4 digits") },
                                        placeholder = { Text("1234") },
                                        prefix = { Text("••••  ", style = MonoMedium) },
                                        singleLine = true,
                                        shape = MaterialTheme.shapes.small,
                                        colors = fieldColors,
                                        textStyle = MonoMedium,
                                        isError = errors["last4"] != null,
                                        supportingText = (errors["last4"] ?: "Enough to track bills, statements & reminders")
                                            .let { msg -> { Text(msg) } },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                AnimatedVisibility(visible = !manualLast4Mode) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                                        val expiryErr = errors["expiry"] ?: validateExpiry(expiry, isSaveCheck = false)
                                        val targetExpiry = expiry.filter(Char::isDigit).take(4)
                                        val expiryState = rememberTextFieldState(initialText = targetExpiry)
                                        LaunchedEffect(targetExpiry) {
                                            if (expiryState.text.toString() != targetExpiry) {
                                                expiryState.setTextAndPlaceCursorAtEnd(targetExpiry)
                                            }
                                        }
                                        val currentExpiryDigits = expiryState.text.toString()
                                        LaunchedEffect(currentExpiryDigits) {
                                            val d = currentExpiryDigits.filter(Char::isDigit).take(4)
                                            val formatted = if (d.length > 2) d.take(2) + "/" + d.drop(2) else d
                                            if (formatted != expiry) {
                                                expiry = formatted
                                                clear("expiry")
                                            }
                                        }
                                        OutlinedTextField(
                                            state = expiryState,
                                            label = { Text("Expiry") },
                                            placeholder = {
                                                Text(if (stored[1]) "••/••" else "MM/YY")
                                            },
                                            lineLimits = TextFieldLineLimits.SingleLine,
                                            shape = MaterialTheme.shapes.small,
                                            colors = fieldColors,
                                            textStyle = MonoMedium,
                                            isError = expiryErr != null,
                                            supportingText = expiryErr?.let { { Text(it) } },
                                            inputTransformation = remember { digitsOnlyInputTransformation(4) },
                                            outputTransformation = ExpirySlashOutputTransformation,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                                            modifier = Modifier.weight(1f),
                                        )
                                        val cvvErr = errors["cvv"] ?: validateCvv(cvv, network, isSaveCheck = false)
                                        val maxCvvDigits = if (isAmex) 4 else 3
                                        val cvvState = rememberTextFieldState(initialText = cvv)
                                        LaunchedEffect(cvv) {
                                            if (cvvState.text.toString() != cvv) {
                                                cvvState.setTextAndPlaceCursorAtEnd(cvv)
                                            }
                                        }
                                        val currentCvv = cvvState.text.toString()
                                        LaunchedEffect(currentCvv, maxCvvDigits) {
                                            val clean = currentCvv.filter(Char::isDigit).take(maxCvvDigits)
                                            if (clean != cvv) {
                                                cvv = clean
                                                clear("cvv")
                                            }
                                        }
                                        OutlinedSecureTextField(
                                            state = cvvState,
                                            label = { Text(if (isAmex) "CID" else "CVV") },
                                            placeholder = {
                                                Text(
                                                    when {
                                                        stored[2] -> if (isAmex) "••••" else "•••"
                                                        else -> if (isAmex) "1234" else "123"
                                                    },
                                                )
                                            },
                                            shape = MaterialTheme.shapes.small,
                                            colors = fieldColors,
                                            textStyle = MonoMedium,
                                            isError = cvvErr != null,
                                            supportingText = cvvErr?.let { { Text(it) } },
                                            inputTransformation = remember(maxCvvDigits) { digitsOnlyInputTransformation(maxCvvDigits) },
                                            textObfuscationMode = TextObfuscationMode.Hidden,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false, imeAction = ImeAction.Next),
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }

                                AnimatedVisibility(visible = manualLast4Mode) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), MaterialTheme.shapes.small),
                                    ) {
                                        Row(
                                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                Icons.Outlined.Lock,
                                                null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Text(
                                                "Checkout suggestions in other apps are disabled.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SelectField(
                                        "Bank", issuer, open = showBank, onClick = { showBank = true; clear("issuer") }, modifier = Modifier.weight(1.4f),
                                        leadingIcon = { BankBadge(issuer, size = 24.dp) },
                                        isError = errors["issuer"] != null,
                                        supportingText = errors["issuer"],
                                        colors = fieldColors,
                                    )
                                    SelectField(
                                        "Network", network, open = netOpen, onClick = { netOpen = true }, modifier = Modifier.weight(1f),
                                        inline = { NetworkMark(network) },
                                        colors = fieldColors,
                                    ) {
                                        DropdownMenu(expanded = netOpen, onDismissRequest = { netOpen = false }) {
                                            Issuers.networks.forEach { n ->
                                                DropdownMenuItem(
                                                    text = { Text(n) },
                                                    leadingIcon = { Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) { NetworkMark(n) } },
                                                    trailingIcon = if (n == network) { { Icon(Icons.Filled.Check, null) } } else null,
                                                    onClick = { network = n; networkManual = true; netOpen = false },
                                                )
                                            }
                                        }
                                    }
                                }

                                Field(
                                    nickname, { nickname = it; clear("nickname") },
                                    "Card nickname",
                                    hint = "e.g. $issuer Credit Card",
                                    caps = KeyboardCapitalization.Words,
                                    imeAction = ImeAction.Next,
                                    keyboardActions = KeyboardActions(
                                        onNext = {
                                            focusManager.clearFocus()
                                            currentStep = 2
                                        },
                                    ),
                                    colors = fieldColors,
                                )
                            }
                        }
                    }
                    2 -> {
                        // Section 2: Billing Cycle
                        VaultCardContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val localImporter = rememberPdfImporterWithExpected(
                                    prefillOnly = isNew,
                                    onOutcome = { outcome, _, _, _ ->
                                        if (outcome.code in setOf("statement_mismatch", "not_statement_bank_doc", "not_valid_statement")) {
                                            autoFillNote = null
                                            error = outcome.message
                                        } else if (outcome.code == "prefill_ready" && outcome.prefill != null) {
                                            handleIncomingPrefill(
                                                p = outcome.prefill,
                                                detectedIssuer = outcome.detectedIssuer,
                                                detectedLast4 = outcome.detectedLast4,
                                                pendingKey = outcome.key,
                                            )
                                        } else if (outcome.code != "imported" && outcome.code != "needs_review") {
                                            error = outcome.message
                                        }
                                    },
                                )
                                
                                val dashColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                val dashEffect = remember { androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(20f, 10f), 0f) }
                                
                                Surface(
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.04f),
                                    onClick = {
                                        error = null
                                        val expIssuer = issuer.trim().takeIf { it.isNotBlank() && it != "Other" }
                                        val expLast4 = StatementSync.extractLast4FromCardInput(number, last4, manualLast4Mode)
                                        if (expIssuer == null || expLast4 == null) {
                                            val newErrors = buildMap {
                                                putAll(errors)
                                                if (expIssuer == null) put("issuer", "Select the bank name")
                                                if (expLast4 == null) {
                                                    if (manualLast4Mode) {
                                                        put("last4", "Enter the last 4 digits")
                                                    } else {
                                                        put(
                                                            "number",
                                                            if (isAmex) "Enter a 15-digit card number, or switch to Last 4 only"
                                                            else "Enter a 16-digit card number, or switch to Last 4 only",
                                                        )
                                                    }
                                                }
                                            }
                                            errors = newErrors
                                            autoFillNote = null
                                            error = when {
                                                expIssuer == null && expLast4 == null ->
                                                    "Select the bank name and enter the card number (or last 4 digits) to validate the statement PDF."
                                                expIssuer == null ->
                                                    "Select the bank name to validate the statement PDF."
                                                else ->
                                                    "Enter the card number (or last 4 digits) to validate the statement PDF."
                                            }
                                            currentStep = 1
                                            scope.launch { scroll.animateScrollTo(0) }
                                        } else if (onImportRequest != null) {
                                            onImportRequest(if (isNew) null else cardId, expIssuer, expLast4)
                                        } else {
                                            localImporter(if (isNew) null else cardId, expIssuer, expLast4)
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .drawBehind {
                                            drawRoundRect(
                                                color = dashColor,
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                    width = 1.2f.dp.toPx(),
                                                    pathEffect = dashEffect
                                                ),
                                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx())
                                            )
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(16.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        ) {
                                            Icon(
                                                Icons.Outlined.UploadFile,
                                                contentDescription = "Upload",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(24.dp),
                                            )
                                            Text(
                                                "Auto-fill from Statement PDF",
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }

                                autoFillNote?.takeIf { error == null }?.let { note ->
                                    Surface(
                                        color = VaultStatus.goodContainer,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            note,
                                            color = VaultStatus.onGoodContainer,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        )
                                    }
                                }

                                val sd = statementDay.toIntOrNull()?.takeIf { it in 1..31 }
                                val off = dueOffset.toIntOrNull()

                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    DayPickerField(
                                        label = "Statement day",
                                        day = sd?.takeIf { billingSet || statementDay.isNotEmpty() },
                                        onPick = {
                                            statementDay = it.toString()
                                            billingSet = true
                                            loadedDue = null
                                            clear("statementDay")
                                        },
                                        colors = fieldColors,
                                        placeholder = "Pick day",
                                        modifier = Modifier.weight(1f),
                                    )

                                    Box(Modifier.weight(1f)) {
                                        OutlinedTextField(
                                            value = shownDue?.let { Dates.short(it) } ?: "",
                                            onValueChange = {},
                                            readOnly = true,
                                            singleLine = true,
                                            shape = MaterialTheme.shapes.small,
                                            colors = fieldColors,
                                            label = { Text("Due date", maxLines = 1) },
                                            placeholder = { Text("Pick due") },
                                            trailingIcon = {
                                                Icon(
                                                    Icons.Outlined.Event,
                                                    null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Box(
                                            Modifier
                                                .matchParentSize()
                                                .padding(top = 8.dp)
                                                .clip(MaterialTheme.shapes.small)
                                                .clickable(role = Role.Button, onClickLabel = "Choose due date") { pickingDue = true },
                                        )
                                    }
                                }
                                errors["statementDay"]?.let { ErrorLine(it) }

                                Field(
                                    limit,
                                    { limit = it; clear("limit") },
                                    "Credit limit (INR)",
                                    hint = "e.g. 3,50,000",
                                    keyboard = KeyboardType.Decimal,
                                    prefix = "₹ ",
                                    support = errors["limit"],
                                    colors = fieldColors,
                                )

                                HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                                Text("Any amount is pending to pay?", style = MaterialTheme.typography.titleSmall)
                                PendingPaymentStatusSelector(
                                    selectedStatus = pendingPaymentStatus,
                                    onSelect = { status ->
                                        pendingPaymentStatus = status
                                        pendingStatusManual = true
                                        when (status) {
                                            "NOT_PAID" -> {
                                                hasPending = true
                                                clear("pendingAmount")
                                            }
                                            "PARTIALLY_PAID" -> {
                                                hasPending = true
                                                clear("pendingAmount")
                                            }
                                            "FULLY_PAID" -> {
                                                hasPending = false
                                                pendingAmount = ""
                                                clear("pendingAmount")
                                            }
                                        }
                                    }
                                )
                                AnimatedVisibility(visible = pendingPaymentStatus != "FULLY_PAID") {
                                    Field(
                                        pendingAmount,
                                        { pendingAmount = it; clear("pendingAmount") },
                                        if (pendingPaymentStatus == "PARTIALLY_PAID") "Remaining pending bill amount" else "Pending bill amount",
                                        keyboard = KeyboardType.Decimal,
                                        prefix = "₹ ",
                                        support = errors["pendingAmount"],
                                        colors = fieldColors,
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        // Section 3: Bill Reminders & Notification Time Clock
                        VaultCardContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                val chosenLeads = Billing.parseLeads(leads).toSet()
                                Text("Due date reminders", style = MaterialTheme.typography.labelLarge)
                                val opts = (listOf(7, 5, 3, 2, 0) + chosenLeads).distinct().sortedDescending()
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    opts.forEach { dDay ->
                                        val on = dDay in chosenLeads
                                        VaultFilterChip(
                                            label = reminderLeadLabel(dDay),
                                            selected = on,
                                            onClick = {
                                                val next = if (on) chosenLeads - dDay else chosenLeads + dDay
                                                leads = next.sortedDescending().joinToString(",")
                                                if (next.isEmpty()) clear("reminderTime")
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        val defaultHour = resolvedPrefs?.defaultReminderHour ?: 9
                        val defaultMinute = resolvedPrefs?.defaultReminderMinute ?: 0
                        val defaultLabel = com.devanandsb.ccmanager.domain.ReminderTime.format(defaultHour, defaultMinute)

                        VaultCardContainer {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val next = !useDefaultTime
                                        useDefaultTime = next
                                        if (next) {
                                            reminderHour = defaultHour
                                            reminderMinute = defaultMinute
                                            reminderTimeSelected = true
                                            clear("reminderTime")
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "Use default notification time",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        if (useDefaultTime) "$defaultLabel · Change in Settings" else "Custom time enabled for this card",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = useDefaultTime,
                                    onCheckedChange = { checked ->
                                        useDefaultTime = checked
                                        if (checked) {
                                            reminderHour = defaultHour
                                            reminderMinute = defaultMinute
                                            reminderTimeSelected = true
                                            clear("reminderTime")
                                        }
                                    },
                                )
                            }
                        }

                        AnimatedVisibility(visible = !useDefaultTime) {
                            VaultReminderClock(
                                hour24 = reminderHour,
                                minute = reminderMinute,
                                isSelected = reminderTimeSelected,
                                onTimeChange = { h, m ->
                                    reminderHour = h
                                    reminderMinute = m
                                    reminderTimeSelected = true
                                    clear("reminderTime")
                                },
                                title = "Custom time for this card",
                                subtitle = if (Billing.parseLeads(leads).isEmpty()) {
                                    "Select a reminder day above to enable alerts"
                                } else {
                                    "Overrides the default time ($defaultLabel)"
                                },
                                errorText = errors["reminderTime"],
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingPaymentStatusSelector(
    selectedStatus: String,
    onSelect: (String) -> Unit,
) {
    val isDark = LocalIsDark.current
    val trackShape = RoundedCornerShape(14.dp)
    val thumbShape = RoundedCornerShape(11.dp)
    val trackColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer
    val thumbSelected = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest
    val options = listOf(
        "NOT_PAID" to "Not paid",
        "PARTIALLY_PAID" to "Partially paid",
        "FULLY_PAID" to "Fully paid",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(trackColor)
            .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), trackShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (statusKey, label) ->
            val sel = statusKey == selectedStatus
            val bg by animateColorAsState(
                if (sel) thumbSelected else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "pendingStatusBg",
            )
            val fg by animateColorAsState(
                if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "pendingStatusFg",
            )
            Row(
                Modifier
                    .weight(1f)
                    .then(
                        if (sel && !isDark) Modifier.shadow(2.dp, thumbShape, ambientColor = Color.Black.copy(alpha = 0.08f))
                        else Modifier,
                    )
                    .clip(thumbShape)
                    .background(bg)
                    .then(
                        if (sel) Modifier.border(
                            0.7.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.45f else 0.30f),
                            thumbShape,
                        ) else Modifier,
                    )
                    .selectable(selected = sel, role = Role.Tab) { onSelect(statusKey) }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (sel) MaterialTheme.colorScheme.onSurface else fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CardEntryModeSelector(
    last4Only: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    val isDark = LocalIsDark.current
    val trackShape = RoundedCornerShape(14.dp)
    val thumbShape = RoundedCornerShape(11.dp)
    val trackColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer
    val thumbSelected = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest
    val options = listOf(
        false to ("Full number" to Icons.Outlined.CreditCard),
        true to ("Last 4 only" to Icons.Outlined.Shield),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(trackColor)
            .border(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f), trackShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (isLast4, meta) ->
            val (label, icon) = meta
            val sel = isLast4 == last4Only
            val bg by animateColorAsState(
                if (sel) thumbSelected else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "entryModeBg",
            )
            val fg by animateColorAsState(
                if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "entryModeFg",
            )
            Row(
                Modifier
                    .weight(1f)
                    .then(
                        if (sel && !isDark) Modifier.shadow(2.dp, thumbShape, ambientColor = Color.Black.copy(alpha = 0.08f))
                        else Modifier,
                    )
                    .clip(thumbShape)
                    .background(bg)
                    .then(
                        if (sel) Modifier.border(
                            0.7.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.45f else 0.30f),
                            thumbShape,
                        ) else Modifier,
                    )
                    .selectable(selected = sel, role = Role.Tab) { onSelect(isLast4) }
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = fg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                    ),
                    color = if (sel) MaterialTheme.colorScheme.onSurface else fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveCardPreviewHero(
    issuer: String,
    nickname: String,
    network: String,
    digits: String,
    last4: String,
    expiry: String,
    cvv: String,
    last4Only: Boolean,
    stored: List<Boolean>,
    shownArt: CardArt?,
    previewColor: Long,
    previewInk: Color,
    useThemeDefault: Boolean = false,
    onClickDesign: () -> Unit,
) {
    val isDark = LocalIsDark.current
    val isLightSurface = previewInk != Color.White
    val dim = previewInk.copy(alpha = if (isLightSurface) 0.62f else 0.70f)
    val rim = if (useThemeDefault) {
        remember(isDark) {
            Brush.linearGradient(
                if (isDark) {
                    listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.08f),
                        Color.White.copy(alpha = 0.22f),
                    )
                } else {
                    listOf(
                        Color.Black.copy(alpha = 0.14f),
                        Color.White.copy(alpha = 0.72f),
                        Color.Black.copy(alpha = 0.12f),
                    )
                },
            )
        }
    } else {
        remember(isLightSurface, isDark) {
            Brush.linearGradient(
                if (isLightSurface) {
                    listOf(
                        Color.Black.copy(alpha = 0.10f),
                        Color.White.copy(alpha = 0.55f),
                        Color.Black.copy(alpha = 0.08f),
                    )
                } else {
                    listOf(
                        Color.White.copy(alpha = if (isDark) 0.28f else 0.22f),
                        Color.White.copy(alpha = 0.06f),
                        Color.White.copy(alpha = 0.14f),
                    )
                },
            )
        }
    }
    val finishBrush = if (isLightSurface) {
        remember {
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.28f),
                0.42f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.05f),
            )
        }
    } else {
        remember {
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.12f),
                0.42f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.24f),
            )
        }
    }
    val cleanDigits = remember(digits) { digits.filter(Char::isDigit) }
    val cleanLast4 = remember(last4) { last4.filter(Char::isDigit).takeLast(4).padStart(4, '•') }
    val hasFullPan = cleanDigits.length >= 12
    val panShown = remember(cleanDigits, cleanLast4, hasFullPan) {
        when {
            hasFullPan -> cleanDigits.chunked(4).joinToString(" ")
            cleanDigits.isNotEmpty() -> cleanDigits.take(16).padEnd(16, '•').chunked(4).joinToString(" ")
            else -> "••••  $cleanLast4"
        }
    }
    val expiryShown = remember(expiry, stored, last4Only) {
        if (last4Only) return@remember "••/••"
        val clean = expiry.filter(Char::isDigit)
        when {
            clean.isNotEmpty() -> {
                val padded = clean.padEnd(4, '•')
                "${padded.take(2)}/${padded.drop(2).take(2)}"
            }
            stored.getOrNull(1) == true -> "••/••"
            else -> "MM/YY"
        }
    }
    val cvvShown = remember(cvv, stored, last4Only) {
        if (last4Only) return@remember "•••"
        when {
            cvv.isNotEmpty() -> "•".repeat(cvv.length)
            stored.getOrNull(2) == true -> "•••"
            else -> "•••"
        }
    }
    val shadowAmbient = Color.Black.copy(alpha = if (isDark) 0.45f else 0.14f)
    val shadowSpot = Color.Black.copy(alpha = if (isDark) 0.56f else 0.20f)
    val labelStyle = remember {
        TextStyle(
            fontFamily = InstrumentSans,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.85.sp,
        )
    }
    val valueStyle = remember {
        TextStyle(
            fontFamily = SourceCodePro,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        ).tabular
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(CARD_RATIO)
            .shadow(12.dp, CardShape, ambientColor = shadowAmbient, spotColor = shadowSpot)
            .clip(CardShape)
            .border(0.75.dp, rim, CardShape)
            .clickable(role = Role.Button, onClickLabel = "Customise card design", onClick = onClickDesign),
    ) {
        if (useThemeDefault) {
            MonochromeRibbonBackdrop(isDark = isDark, modifier = Modifier.matchParentSize())
        } else {
            DesignSwatch(shownArt, previewColor, Modifier.matchParentSize())
        }
        Box(Modifier.matchParentSize().background(finishBrush))
        CappedFontScale {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 17.dp),
            ) {
                // Zone 1: Identity & Contactless Cue (matches Wallet CardFace rhythm)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    BankBadge(issuer, size = 32.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            nickname.ifBlank { if (issuer == "Other") "New Credit Card" else "$issuer Card" },
                            color = previewInk,
                            style = TextStyle(
                                fontFamily = Mulish,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.2).sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (issuer == "Other") "Credit Card" else "$issuer · Credit",
                            color = dim,
                            style = TextStyle(
                                fontFamily = InstrumentSans,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.Contactless,
                        contentDescription = null,
                        tint = previewInk.copy(alpha = if (isLightSurface) 0.45f else 0.56f),
                        modifier = Modifier.size(20.dp),
                    )
                }

                Spacer(Modifier.weight(1f))

                // Zone 2: EMV Chip & Clean PAN / Quiet Last-4 Anchor
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (!hasFullPan) {
                        Chip(platinum = isLightSurface)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            panShown,
                            color = previewInk.copy(alpha = 0.92f),
                            style = TextStyle(
                                fontFamily = SourceCodePro,
                                fontSize = 14.5.sp,
                                letterSpacing = 1.6.sp,
                                fontWeight = FontWeight.Medium,
                            ).tabular,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Chip(platinum = isLightSurface)
                            Text(
                                panShown,
                                color = previewInk.copy(alpha = 0.95f),
                                style = TextStyle(
                                    fontFamily = SourceCodePro,
                                    fontSize = 15.sp,
                                    letterSpacing = 1.4.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ).tabular,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                // Zone 3: Expiry / CVV & Real Network Logo (baseline-aligned)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = if (last4Only) Arrangement.End else Arrangement.SpaceBetween,
                ) {
                    if (!last4Only) {
                        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text("EXPIRY", color = dim, style = labelStyle, maxLines = 1)
                                Text(expiryShown, color = previewInk, style = valueStyle, maxLines = 1)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text("CVV", color = dim, style = labelStyle, maxLines = 1)
                                Text(cvvShown, color = previewInk, style = valueStyle, maxLines = 1)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    if (!(issuer == "Amex" && network == "Amex")) {
                        NetworkMark(network, onDark = true, cardInk = previewInk)
                    }
                }
            }
        }
    }
}

/**
 * Original monochrome sculptural ribbon art for the Add Card page default face only.
 * Inspired by sweeping ribbon card aesthetics in pure black, charcoal, silver, and ivory
 * (distinct double-fold geometry) so it stays razor-sharp in both dark and light themes.
 */
@Composable
private fun MonochromeRibbonBackdrop(isDark: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.drawWithCache {
            val w = size.width
            val h = size.height

            val baseBrush = if (isDark) {
                Brush.linearGradient(
                    0f to Color(0xFF0A0B0E),
                    0.50f to Color(0xFF17191F),
                    1f to Color(0xFF0D0E12),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                )
            } else {
                Brush.linearGradient(
                    0f to Color(0xFFFCFCFE),
                    0.52f to Color(0xFFF0F1F5),
                    1f to Color(0xFFE3E5EB),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                )
            }

            // Soft tonal halo tucked behind the right-side ribbon crest
            val haloBrush = Brush.radialGradient(
                colors = if (isDark) {
                    listOf(Color.White.copy(alpha = 0.14f), Color.Transparent)
                } else {
                    listOf(Color.Black.copy(alpha = 0.08f), Color.Transparent)
                },
                center = Offset(w * 0.72f, h * 0.44f),
                radius = w * 0.48f,
            )

            // Back sweeping fold (wider, softer tone)
            val backRibbon = Path().apply {
                moveTo(w * 0.30f, h * 1.06f)
                cubicTo(w * 0.34f, h * 0.62f, w * 0.56f, h * 0.24f, w * 0.88f, h * 0.02f)
                lineTo(w * 1.06f, h * 0.12f)
                cubicTo(w * 0.78f, h * 0.34f, w * 0.60f, h * 0.68f, w * 0.52f, h * 1.06f)
                close()
            }
            val backBrush = if (isDark) {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF1E2027).copy(alpha = 0.35f),
                        Color(0xFF4A4E5A).copy(alpha = 0.52f),
                        Color(0xFF23262E).copy(alpha = 0.28f),
                    ),
                    start = Offset(w * 0.30f, h),
                    end = Offset(w, 0f),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFB8BDC8).copy(alpha = 0.22f),
                        Color(0xFF6B707C).copy(alpha = 0.26f),
                        Color(0xFFD6DAE2).copy(alpha = 0.18f),
                    ),
                    start = Offset(w * 0.30f, h),
                    end = Offset(w, 0f),
                )
            }

            // Primary sculpted twisting ribbon band (crisp contrasting B&W silk ribbon)
            val primaryRibbon = Path().apply {
                moveTo(w * 0.44f, h * 1.06f)
                cubicTo(w * 0.50f, h * 0.66f, w * 0.42f, h * 0.28f, w * 0.76f, h * -0.06f)
                lineTo(w * 0.90f, h * -0.06f)
                cubicTo(w * 0.66f, h * 0.28f, w * 0.90f, h * 0.62f, w * 0.68f, h * 1.06f)
                close()
            }
            val primaryBrush = if (isDark) {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF2C2F38).copy(alpha = 0.32f),
                        Color(0xFFCFD4DE).copy(alpha = 0.50f),
                        Color(0xFFFFFFFF).copy(alpha = 0.68f),
                        Color(0xFF6E7380).copy(alpha = 0.30f),
                    ),
                    start = Offset(w * 0.40f, h),
                    end = Offset(w * 0.92f, 0f),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF3A3E47).copy(alpha = 0.12f),
                        Color(0xFF1E2026).copy(alpha = 0.24f),
                        Color(0xFF0E1015).copy(alpha = 0.32f),
                        Color(0xFF5A5F6B).copy(alpha = 0.14f),
                    ),
                    start = Offset(w * 0.40f, h),
                    end = Offset(w * 0.92f, 0f),
                )
            }

            // Counter-arc ribbon blade crossing upper-right to lower-right
            val crossRibbon = Path().apply {
                moveTo(w * 1.05f, h * 0.34f)
                cubicTo(w * 0.80f, h * 0.36f, w * 0.58f, h * 0.56f, w * 0.54f, h * 0.94f)
                lineTo(w * 0.63f, h * 0.98f)
                cubicTo(w * 0.68f, h * 0.66f, w * 0.84f, h * 0.48f, w * 1.05f, h * 0.48f)
                close()
            }
            val crossBrush = if (isDark) {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFFFFFF).copy(alpha = 0.48f),
                        Color(0xFF9EA4B0).copy(alpha = 0.22f),
                        Color(0xFF20222A).copy(alpha = 0.08f),
                    ),
                    start = Offset(w, h * 0.36f),
                    end = Offset(w * 0.52f, h * 0.96f),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF121419).copy(alpha = 0.26f),
                        Color(0xFF454A54).copy(alpha = 0.16f),
                        Color(0xFFB5BAC4).copy(alpha = 0.06f),
                    ),
                    start = Offset(w, h * 0.36f),
                    end = Offset(w * 0.52f, h * 0.96f),
                )
            }

            // Hairline specular crest trace along the main S-fold
            val crestLine = Path().apply {
                moveTo(w * 0.44f, h * 1.06f)
                cubicTo(w * 0.50f, h * 0.66f, w * 0.42f, h * 0.28f, w * 0.76f, h * -0.06f)
            }
            val crestBrush = if (isDark) {
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.15f)),
                    start = Offset(w * 0.44f, h),
                    end = Offset(w * 0.76f, 0f),
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f), Color.Black.copy(alpha = 0.08f)),
                    start = Offset(w * 0.44f, h),
                    end = Offset(w * 0.76f, 0f),
                )
            }
            val crestStroke = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)

            // Subtle architectural pinstripe diagonal (top-left quiet corner depth)
            val subtleStripe = Path().apply {
                moveTo(w * -0.04f, h * 0.80f)
                cubicTo(w * 0.16f, h * 0.54f, w * 0.28f, h * 0.34f, w * 0.50f, h * -0.06f)
            }
            val stripeColor = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)
            val stripeStroke = Stroke(width = 0.75.dp.toPx())

            // Right-edge protective vignette so white/black text on the left stays effortless to read
            val readScrim = Brush.horizontalGradient(
                0f to (if (isDark) Color(0xFF0A0B0E).copy(alpha = 0.45f) else Color(0xFFFCFCFE).copy(alpha = 0.55f)),
                0.48f to Color.Transparent,
                1f to Color.Transparent,
            )

            onDrawBehind {
                drawRect(brush = baseBrush)
                drawRect(brush = haloBrush)
                drawPath(path = subtleStripe, color = stripeColor, style = stripeStroke)
                drawPath(path = backRibbon, brush = backBrush)
                drawPath(path = primaryRibbon, brush = primaryBrush)
                drawPath(path = crossRibbon, brush = crossBrush)
                drawPath(path = crestLine, brush = crestBrush, style = crestStroke)
                drawRect(brush = readScrim)
            }
        },
    )
}

@Composable
private fun SectionEyebrow(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun YesNoToggle(value: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedPillBar(
        items = listOf(false, true),
        selected = value,
        label = { if (it) "Yes" else "No" },
        onSelect = onChange,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CaptureActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val isDark = LocalIsDark.current
    val bg = if (isDark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest
    val border = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.55f else 0.60f)
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = bg,
        modifier = modifier.height(52.dp).border(0.75.dp, border, MaterialTheme.shapes.large),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private class PendingSave(
    val card: Card,
    val draft: SecretDraft,
    val manualLast4Only: Boolean,
    val requireAuth: Boolean,
    val clearSecrets: Boolean,
    val match: Card,
)

private suspend fun findDuplicate(
    repo: Repo,
    card: Card,
    full: String?,
    networkKnown: Boolean,
    secureDevice: Boolean,
): Card? {
    val candidates = repo.allCards().filter { it.id != card.id && it.last4 == card.last4 }.sortedBy { it.archivedAt != null }
    for (c in candidates) {
        val blob = if (full != null) repo.secret(c.id)?.numberEnc else null
        val matchesFull = blob?.let { b ->
            withContext(Dispatchers.IO) {
                runCatching {
                    val draft = Vault.decryptSensitive(c.id, CardSecret(c.id, b, null, null, null), deviceSecure = secureDevice)
                    try {
                        val sb = StringBuilder(full?.length ?: 0)
                        for (ch in draft.number) if (ch.isDigit()) sb.append(ch)
                        val eq = sb.toString() == full
                        for (i in 0 until sb.length) sb.setCharAt(i, '\u0000')
                        eq
                    } finally {
                        draft.wipe()
                    }
                }.getOrNull()
            }
        }
        if (matchesFull != null) {
            if (matchesFull) return c
            continue
        }
        if (c.issuer == card.issuer && (!networkKnown || c.network == card.network)) return c
    }
    return null
}

private fun nextDue(day: Int, offset: Int, today: LocalDate = LocalDate.now()): LocalDate {
    var ym = YearMonth.from(today).minusMonths(3)
    while (true) {
        val due = Billing.statementDate(ym, day).plusDays(offset.toLong())
        if (!due.isBefore(today)) return due
        ym = ym.plusMonths(1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DueDateDialog(initial: LocalDate?, removable: Boolean, onPick: (LocalDate) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
        initialDisplayedMonthMillis = (initial ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = { state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } },
            ) { Text("OK") }
        },
        dismissButton = {
            if (removable) TextButton(onClick = onRemove) { Text("Remove") }
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    ) {
        SecureDialogWindow()
        DatePicker(
            state,
            title = { Text("Next payment due date", Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) },
        )
    }
}

private val TILE = 36.dp
private val TileShape = RoundedCornerShape(11.dp)

@Composable
private fun IconTile(icon: ImageVector) = Box(
    Modifier.size(TILE).clip(TileShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
    contentAlignment = Alignment.Center,
) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp)) }

@Composable
private fun editFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f),
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    disabledBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
)

@Composable
private fun SelectField(
    label: String,
    value: String,
    open: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    inline: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    colors: TextFieldColors = editFieldColors(),
    menu: @Composable () -> Unit = {},
) {
    Box(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            colors = colors,
            label = { Text(label, maxLines = 1) },
            leadingIcon = leadingIcon,
            trailingIcon = { Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null) },
            isError = isError,
            supportingText = supportingText?.let { { Text(it) } },
            textStyle = if (inline != null) LocalTextStyle.current.copy(color = Color.Transparent) else LocalTextStyle.current,
            modifier = Modifier.fillMaxWidth(),
        )
        if (inline != null) Box(Modifier.matchParentSize().padding(top = 8.dp, start = 16.dp), contentAlignment = Alignment.CenterStart) { inline() }
        Box(
            Modifier.matchParentSize().padding(top = 8.dp).clip(MaterialTheme.shapes.small)
                .semantics { contentDescription = "$label: $value" }
                .clickable(role = Role.DropdownList, onClickLabel = "Choose $label", onClick = onClick),
        )
        menu()
    }
}

@Composable
private fun ExpandRow(
    icon: ImageVector, title: String, subtitle: String, open: Boolean, onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ListRow(
        icon = null, title = title, subtitle = subtitle, onClick = onToggle,
        leading = { IconTile(icon) },
        action = {
            Icon(
                if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                if (open) "Collapse $title" else "Expand $title",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
    val progressState = animateFloatAsState(if (open) 1f else 0f, tween(260, easing = FastOutSlowInEasing), label = "expand")
    val showContent by remember(open) {
        androidx.compose.runtime.derivedStateOf { open || progressState.value > 0f }
    }
    if (showContent) {
        Column(
            Modifier.fillMaxWidth().clipToBounds()
                .layout { measurable, constraints ->
                    val p = measurable.measure(constraints)
                    val h = (p.height * progressState.value).roundToInt()
                    layout(p.width, h) { p.placeRelative(0, 0) }
                }
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun ErrorLine(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
    modifier = Modifier.padding(start = 16.dp, top = 4.dp),
)

private fun digitsOnlyInputTransformation(maxLength: Int) = InputTransformation {
    var i = length - 1
    while (i >= 0) {
        if (!asCharSequence()[i].isDigit()) delete(i, i + 1)
        i--
    }
    if (length > maxLength) delete(maxLength, length)
}

private fun cardNumberOutputTransformation(isAmex: Boolean) = OutputTransformation {
    if (isAmex) {
        if (length > 10) insert(10, " ")
        if (length > 4) insert(4, " ")
    } else {
        var pos = ((length - 1) / 4) * 4
        while (pos >= 4) {
            insert(pos, " ")
            pos -= 4
        }
    }
}

private val ExpirySlashOutputTransformation = OutputTransformation {
    if (length > 2) insert(2, "/")
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    caps: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    single: Boolean = true,
    support: String? = null,
    info: String? = null,
    prefix: String? = null,
    colors: TextFieldColors = editFieldColors(),
    imeAction: ImeAction = ImeAction.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = hint?.let { { Text(it) } },
        prefix = prefix?.let { { Text(it) } },
        trailingIcon = trailing,
        singleLine = single,
        minLines = if (single) 1 else 3,
        shape = MaterialTheme.shapes.small,
        colors = colors,
        isError = support != null,
        supportingText = (support ?: info)?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            capitalization = caps,
            autoCorrectEnabled = keyboard == KeyboardType.Text,
            imeAction = imeAction,
        ),
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth(),
    )
}

@Preview(showBackground = true)
@Composable
fun EditScreenPreview() {
    CardsTheme {
        val context = LocalContext.current
        val cardDaoProxy = java.lang.reflect.Proxy.newProxyInstance(
            com.devanandsb.ccmanager.data.CardDao::class.java.classLoader,
            arrayOf(com.devanandsb.ccmanager.data.CardDao::class.java),
        ) { _, _, _ -> null } as com.devanandsb.ccmanager.data.CardDao
        val ledgerDaoProxy = java.lang.reflect.Proxy.newProxyInstance(
            com.devanandsb.ccmanager.data.LedgerDao::class.java.classLoader,
            arrayOf(com.devanandsb.ccmanager.data.LedgerDao::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                kotlinx.coroutines.flow.Flow::class.java -> kotlinx.coroutines.flow.flowOf(emptyList<Any>())
                List::class.java -> emptyList<Any>()
                else -> null
            }
        } as com.devanandsb.ccmanager.data.LedgerDao
        val dummyRepo = Repo(cardDaoProxy, ledgerDaoProxy, context)

        EditScreen(
            cardId = 0L,
            repo = dummyRepo,
            defaultLeads = "5,2,0",
            onDone = {},
        )
    }
}

@Preview(name = "Add Card Default Hero (Dark)", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AddCardDefaultHeroDarkPreview() {
    CardsTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            LiveCardPreviewHero(
                issuer = "Other",
                nickname = "",
                network = "Visa",
                digits = "",
                last4 = "••••",
                expiry = "",
                cvv = "",
                last4Only = false,
                stored = listOf(false, false, false),
                shownArt = null,
                previewColor = 0xFF1A1C22,
                previewInk = Color.White,
                useThemeDefault = true,
                onClickDesign = {},
            )
        }
    }
}

@Preview(name = "Add Card Default Hero (Light)", showBackground = true)
@Composable
private fun AddCardDefaultHeroLightPreview() {
    CardsTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            LiveCardPreviewHero(
                issuer = "Other",
                nickname = "",
                network = "Visa",
                digits = "",
                last4 = "••••",
                expiry = "",
                cvv = "",
                last4Only = false,
                stored = listOf(false, false, false),
                shownArt = null,
                previewColor = 0xFF1A1C22,
                previewInk = Color(0xFF111318),
                useThemeDefault = true,
                onClickDesign = {},
            )
        }
    }
}
